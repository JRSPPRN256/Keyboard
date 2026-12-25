package app.nazori.ime

import android.content.Intent
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import app.nazori.engine.Composer
import app.nazori.engine.Editor
import app.nazori.engine.KeyGeometry
import app.nazori.engine.SwipeGuess
import app.nazori.engine.UserWord
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future

class NazoriService : InputMethodService(), KeyboardView.Listener, Editor {
    private lateinit var prefs: Prefs
    private var composer: Composer? = null
    private var board: KeyboardView? = null
    private var bar: CandidateBar? = null
    private var register: View? = null

    /** Text goes in as typed: passwords, addresses, numbers. */
    private var raw = false
    private var secret = false
    private var learns = true
    private var readingOnly = false

    /** Text before the one being typed. Read once, because asking the app is slow. */
    private var textBefore = ""

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private class Pending(val guesses: Future<List<SwipeGuess>>, val shift: Boolean)
    private var pending: Pending? = null

    private val onChange = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> applySettings() }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        prefs.store.registerOnSharedPreferenceChangeListener(onChange)
        Engines.load(this) {
            Engines.ready?.let { composer = Composer(it, this) }
            applyField()
            applySettings()
            refreshBar()
        }
    }

    override fun onDestroy() {
        prefs.store.unregisterOnSharedPreferenceChangeListener(onChange)
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val board = KeyboardView(this, this).also { this.board = it }
        val bar = CandidateBar(this) { i -> act { it.pick(i) } }.also { this.bar = it }
        val register = TextView(this).apply {
            setText(R.string.bar_register)
            contentDescription = getString(R.string.bar_register_description)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(getColor(R.color.key_accent))
            minWidth = (48 * resources.displayMetrics.density).toInt()
            setOnClickListener { registerWord() }
        }.also { this.register = it }
        val top = LinearLayout(this).apply {
            addView(bar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(register, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.board))
            addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(board, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                val bottom = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars()).bottom
                else insets.systemWindowInsetBottom
                v.setPadding(0, 0, 0, bottom)
                insets
            }
        }
        applySettings()
        refreshBar()
        return root
    }

    // The keys stay below the text instead of covering the whole screen in landscape.
    override fun onEvaluateFullscreenMode(): Boolean = false

    private fun applySettings() {
        composer?.punctuation = prefs.punctuation
        board?.apply {
            punctuation = prefs.punctuation
            haptics = prefs.haptics
            keyHeightDp = prefs.keyHeight
        }
        refreshBar()
    }

    override fun onStartInput(info: EditorInfo, restarting: Boolean) {
        super.onStartInput(info, restarting)
        pending = null
        composer?.clear()
        val type = info.inputType
        val kind = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        secret = kind == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        ) || kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        raw = secret || kind != InputType.TYPE_CLASS_TEXT || variation in setOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_URI,
        )
        learns = !secret && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
        readingOnly = info.privateImeOptions == WordsActivity.READING_FIELD
        if (readingOnly) learns = false
        applyField()
    }

    private fun applyField() {
        composer?.learns = learns
        composer?.readingOnly = readingOnly
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val kind = info.inputType and InputType.TYPE_MASK_CLASS
        val digits = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE || kind == InputType.TYPE_CLASS_DATETIME
        board?.reset(if (digits) KeyboardView.Page.SYMBOLS else KeyboardView.Page.LETTERS)
        board?.tracing = !raw
        refreshBar()
    }

    override fun onFinishInput() {
        pending = null
        composer?.clear()
        if (learns) Engines.ready?.saveHistory()
        super.onFinishInput()
    }

    override fun onUpdateSelection(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int, from: Int, to: Int) {
        super.onUpdateSelection(oldStart, oldEnd, newStart, newEnd, from, to)
        val c = composer ?: return
        if (c.isEmpty || pending != null) return
        when {
            from >= 0 && newStart == newEnd && newStart in from until to -> { c.focus(newStart - from); refreshBar() }
            from >= 0 && newStart == newEnd && newStart == to -> Unit
            // The app moved the cursor or removed the text. An older report can arrive late, so look before giving up.
            else -> {
                val shown = c.composing
                val now = currentInputConnection?.getTextBeforeCursor(shown.length, 0)?.toString()
                if (now != shown) {
                    currentInputConnection?.finishComposingText()
                    c.clear()
                    refreshBar()
                }
            }
        }
    }

    // Editor

    override fun commit(text: String) {
        currentInputConnection?.commitText(text, 1)
        textBefore = (textBefore + text).takeLast(KEEP_BEFORE)
    }

    override fun compose(text: String, from: Int, to: Int) {
        val shown = SpannableString(text)
        shown.setSpan(UnderlineSpan(), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (from > 0 || to < text.length || (composer?.selected ?: -1) >= 0) {
            shown.setSpan(BackgroundColorSpan(getColor(R.color.chosen)), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        currentInputConnection?.setComposingText(shown, 1)
    }

    override fun before(n: Int): String = textBefore.takeLast(n)

    // Keys

    /** Runs one step of typing, after any trace that is still being read. */
    private fun act(step: (Composer) -> Unit) {
        finishTrace()
        val c = composer ?: return
        if (c.isEmpty) textBefore = currentInputConnection?.getTextBeforeCursor(KEEP_BEFORE, 0)?.toString().orEmpty()
        step(c)
        refreshBar()
    }

    private fun finishTrace() {
        val p = pending ?: return
        pending = null
        val guesses = p.guesses.get()
        composer?.trace(guesses, p.shift)
        refreshBar()
    }

    override fun onTrace(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry, shift: Boolean) {
        val engine = Engines.ready ?: return
        act { c ->
            val context = c.context()
            val future = worker.submit(Callable { engine.decode(xs, ys, count, keys, context) })
            val mine = Pending(future, shift)
            pending = mine
            worker.execute { main.post { if (pending === mine) finishTrace() } }
        }
    }

    override fun onChar(c: Char) {
        if (raw || composer == null) { act {}; currentInputConnection?.commitText(c.toString(), 1); return }
        act {
            when {
                c == 'ー' -> it.letter('-')
                c.isDigit() || c in 'a'..'z' || c in 'A'..'Z' -> it.letter(c)
                else -> { it.commit(); commit(c.toString()) }
            }
        }
    }

    override fun onPunctuation(mark: Char) {
        if (raw || composer == null) currentInputConnection?.commitText(mark.toString(), 1) else act { it.punctuate(mark) }
    }

    override fun onSpace() {
        if (raw || composer == null) { currentInputConnection?.commitText(" ", 1); return }
        act { if (!it.space()) commit(" ") }
    }

    override fun onEnter() {
        var done = false
        act { if (!it.isEmpty) { it.commit(); done = true } }
        if (done) return
        // Runs the field's own action, or breaks the line when it has none.
        if (!sendDefaultEditorAction(true)) currentInputConnection?.commitText("\n", 1)
    }

    override fun onBackspace() {
        var done = false
        act { done = it.backspace() }
        if (!done) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    override fun onSwitchKeyboard(choose: Boolean) {
        act { it.commit() }
        // Without another keyboard to go to, the list shows what there is.
        if (choose || !switchToNext()) getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }

    private fun switchToNext(): Boolean {
        if (Build.VERSION.SDK_INT >= 28) return switchToNextInputMethod(false)
        val token = window?.window?.attributes?.token ?: return false
        @Suppress("DEPRECATION")
        return getSystemService(InputMethodManager::class.java).switchToNextInputMethod(token, false)
    }

    // The row above the keys

    private fun refreshBar() {
        val bar = bar ?: return
        val c = composer
        val typing = c != null && !c.isEmpty
        register?.visibility = if (typing && !readingOnly) View.VISIBLE else View.GONE
        when {
            typing -> bar.showCandidates(c!!.candidates.map { it.text }, c.selected)
            Engines.state == Engines.State.Loading -> bar.showMessage(getString(R.string.bar_loading))
            Engines.state == Engines.State.Failed -> bar.showMessage(getString(R.string.bar_failed))
            else -> bar.showShortcuts(listOf(
                CandidateBar.Shortcut(prefs.punctuation.label, getString(R.string.bar_punctuation)) { prefs.punctuation = prefs.punctuation.next() },
                CandidateBar.Shortcut(getString(R.string.words_title), getString(R.string.words_open)) { open(Intent(this, WordsActivity::class.java)) },
                CandidateBar.Shortcut(getString(R.string.bar_settings), getString(R.string.bar_settings)) { open(Intent(this, SettingsActivity::class.java)) },
            ))
        }
        board?.spaceLabel = getString(if (typing) R.string.key_convert else R.string.key_space)
        board?.enterLabel = if (typing) getString(R.string.key_commit) else enterLabel()
    }

    private fun enterLabel(): String {
        val info = currentInputEditorInfo ?: return getString(R.string.key_enter)
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return getString(R.string.key_enter)
        return getString(
            when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_GO -> R.string.key_go
                EditorInfo.IME_ACTION_SEARCH -> R.string.key_search
                EditorInfo.IME_ACTION_SEND -> R.string.key_send
                EditorInfo.IME_ACTION_NEXT -> R.string.key_next
                EditorInfo.IME_ACTION_DONE -> R.string.key_done
                else -> R.string.key_enter
            }
        )
    }

    /** Opens the user dictionary with the reading of the part being chosen filled in. */
    private fun registerWord() {
        finishTrace()
        val typed = composer?.activeReading.orEmpty()
        act { it.commit() }
        val reading = if (UserWord.of(typed, typed) != null) typed else ""
        open(Intent(this, WordsActivity::class.java).putExtra(WordsActivity.READING, reading))
    }

    private fun open(screen: Intent) {
        requestHideSelf(0)
        // Without CLEAR_TOP, a screen that is still open would not get the new reading.
        startActivity(screen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    private companion object { const val KEEP_BEFORE = 24 }
}
