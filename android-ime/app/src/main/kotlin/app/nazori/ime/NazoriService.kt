package app.nazori.ime

import android.content.ClipboardManager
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
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.nazori.engine.Composer
import app.nazori.engine.Editor
import app.nazori.engine.Engine
import app.nazori.engine.KeyGeometry
import app.nazori.engine.Lang
import app.nazori.engine.SwipeGuess
import app.nazori.engine.TraceContext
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
    private var undoButton: View? = null
    private var rangeButton: View? = null
    private var pasteButton: View? = null
    private var expandButton: TextView? = null
    private var candidatePanel: ScrollView? = null
    private var candidateGrid: LinearLayout? = null
    private var expanded = false
    private var emojiPanel: EmojiPanel? = null
    private var emojiBottomBar: View? = null
    private var emojiOpen = false

    /** Text goes in as typed: passwords and numbers. Address fields convert, except for what is part of an address. */
    private var raw = false
    private var secret = false
    private var addressField = false
    private var learns = true
    private var readingOnly = false

    /** Text before the one being typed. Read once, because asking the app is slow. */
    private var textBefore = ""

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private class Pending(val guesses: Future<List<SwipeGuess>>, val shift: Boolean, val raw: Boolean)
    private var pending: Pending? = null

    /** What was typed before the dictionaries have loaded, from the first trace on. It is done in order once they are ready. */
    private val waiting = ArrayList<() -> Unit>()

    /** Puts [step] off until the dictionaries are ready. Returns false when it can be done now. */
    private fun later(step: () -> Unit): Boolean {
        // A field that takes text as typed only has to wait behind a trace.
        if (Engines.state != Engines.State.Loading || raw && waiting.isEmpty()) return false
        waiting.add(step)
        return true
    }

    private fun runWaiting() {
        val steps = waiting.toList()
        waiting.clear()
        steps.forEach { it() }
    }

    /** Candidate readings of a trace in a field that takes text as typed, such as a password field. */
    private var rawCandidates: List<String> = emptyList()

    /** One committed action that can be taken back: its text and the state before it. */
    private class Undo(val text: String, val composer: Composer.Snapshot?, val raw: List<String>)
    private var lastUndo: Undo? = null
    private var txDepth = 0
    private var txText = StringBuilder()
    private var txComposer: Composer.Snapshot? = null
    private var txRaw: List<String> = emptyList()

    private fun <T> transaction(block: () -> T): T {
        if (txDepth == 0) {
            txText = StringBuilder()
            txComposer = composer?.snapshot()
            txRaw = rawCandidates
        }
        txDepth++
        try {
            return block()
        } finally {
            txDepth--
            if (txDepth == 0 && txText.isNotEmpty()) {
                lastUndo = Undo(txText.toString(), txComposer, txRaw)
            }
        }
    }

    private fun recordCommit(text: String) {
        if (text.isEmpty()) return
        if (txDepth > 0) txText.append(text)
        else lastUndo = Undo(text, composer?.snapshot(), rawCandidates)
    }

    private fun commitDirect(text: String) {
        recordCommit(text)
        currentInputConnection?.commitText(text, 1)
        textBefore = (textBefore + text).takeLast(KEEP_BEFORE)
    }

    private val onChange = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> applySettings() }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        prefs.store.registerOnSharedPreferenceChangeListener(onChange)
        Engines.load(this) {
            Engines.ready?.let { composer = Composer(it, this) }
            applyField()
            applySettings()
            runWaiting()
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
        // Tapping a candidate decides it at once, instead of leaving it as a selection to confirm.
        val bar = CandidateBar(this) { i -> pickCandidate(i) }.also { this.bar = it }
        val register = TextView(this).apply {
            setText(R.string.bar_register)
            contentDescription = getString(R.string.bar_register_description)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(getColor(R.color.key_accent))
            minWidth = (48 * resources.displayMetrics.density).toInt()
            setOnClickListener { registerWord() }
        }.also { this.register = it }
        val undo = TextView(this).apply {
            setText(R.string.bar_undo)
            contentDescription = getString(R.string.bar_undo_description)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(getColor(R.color.key_accent))
            minWidth = (56 * resources.displayMetrics.density).toInt()
            setOnClickListener { undoLast() }
        }.also { this.undoButton = it }
        val range = TextView(this).apply {
            setText(R.string.bar_range)
            contentDescription = getString(R.string.bar_range_description)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(getColor(R.color.key_accent))
            minWidth = (48 * resources.displayMetrics.density).toInt()
            setOnClickListener { act { it.resize() } }
        }.also { this.rangeButton = it }
        // The shortcuts give way to the predictions after a commit, so this one gets a place of its own then.
        val paste = TextView(this).apply {
            text = "📋"
            contentDescription = getString(R.string.bar_paste)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            setTextColor(getColor(R.color.text))
            minWidth = (44 * resources.displayMetrics.density).toInt()
            setOnClickListener { paste() }
        }.also { this.pasteButton = it }
        val expand = TextView(this).apply {
            text = "⌄"
            contentDescription = getString(R.string.bar_expand)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
            setTextColor(getColor(R.color.text))
            minWidth = (44 * resources.displayMetrics.density).toInt()
            setOnClickListener { expanded = !expanded; refreshBar() }
        }.also { this.expandButton = it }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { this.candidateGrid = it }
        val panel = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.board))
            addView(grid, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            visibility = View.GONE
        }.also { this.candidatePanel = it }
        val emojiPanelView = EmojiPanel(this) { onText(it) }.also { this.emojiPanel = it }
        // Bottom bar under the emoji panel, Gboard-style: globe at the left,
        // then shortcut buttons like the top bar.
        fun bottomButton(label: String, desc: String, action: () -> Unit) = TextView(this).apply {
            text = label; contentDescription = desc; gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setTextColor(getColor(R.color.text))
            minHeight = (48 * resources.displayMetrics.density).toInt()
            setOnClickListener { action() }
        }
        val globe = bottomButton("🌐", "文字モードへ") {
            emojiOpen = false; board?.reset(KeyboardView.Page.LETTERS); refreshBar()
        }.apply { setOnLongClickListener { onSwitchKeyboard(true); true } }
        val emojiBottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(getColor(R.color.board))
            visibility = View.GONE
            addView(globe, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.2f))
            addView(bottomButton(getString(R.string.words_title), getString(R.string.words_open)) { open(Intent(this@NazoriService, WordsActivity::class.java)) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.2f))
            addView(bottomButton("😀", "絵文字") { }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(bottomButton(getString(R.string.bar_paste), getString(R.string.bar_paste)) { paste() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.4f))
            addView(bottomButton(getString(R.string.bar_settings), getString(R.string.bar_settings)) { open(Intent(this@NazoriService, SettingsActivity::class.java)) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.2f))
            addView(bottomButton("⌫", "削除") { onBackspace() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }.also { this.emojiBottomBar = it }
        val top = LinearLayout(this).apply {
            addView(bar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(undo, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
            addView(range, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
            addView(paste, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
            addView(register, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
            addView(expand, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.board))
            addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(panel, LinearLayout.LayoutParams(MATCH_PARENT, (340 * resources.displayMetrics.density).toInt()))
            addView(emojiPanelView, LinearLayout.LayoutParams(MATCH_PARENT, (340 * resources.displayMetrics.density).toInt()))
            addView(emojiBottom, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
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
        composer?.keepsAll = prefs.keepsAll
        board?.apply {
            punctuation = prefs.punctuation
            haptics = prefs.haptics
            keyHeightDp = prefs.keyHeight
        }
        refreshBar()
    }

    override fun onStartInput(info: EditorInfo, restarting: Boolean) {
        super.onStartInput(info, restarting)
        if (!restarting) { rawCandidates = emptyList(); lastUndo = null }
        val before = listOf(raw, secret, addressField, readingOnly)
        val type = info.inputType
        val kind = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        secret = kind == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        ) || kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        addressField = kind == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_URI,
        )
        raw = secret || kind != InputType.TYPE_CLASS_TEXT
        learns = !secret && !addressField && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
        readingOnly = info.privateImeOptions == WordsActivity.READING_FIELD
        if (readingOnly) learns = false
        // Some apps restart a field while something is being typed in it. That goes on then.
        if (!restarting || before != listOf(raw, secret, addressField, readingOnly) || !resume(info)) leave()
        applyField()
    }

    /** After the app restarted the field: whether what is being typed is still in it. If so, that is marked as open again. */
    private fun resume(info: EditorInfo): Boolean {
        val c = composer ?: return true
        val ic = currentInputConnection ?: return false
        if (c.isEmpty) {
            if (c.candidates.isNotEmpty() && !c.follows(ic.getTextBeforeCursor(KEEP_BEFORE, 0)?.toString().orEmpty())) c.clear()
            return true
        }
        val shown = c.composing
        val end = info.initialSelStart
        if (end < shown.length || end != info.initialSelEnd || ic.getTextBeforeCursor(shown.length, 0)?.toString() != shown) return false
        return ic.setComposingRegion(end - shown.length, end)
    }

    /** Stops typing. What was being typed stays with the app the way it was shown. */
    private fun leave() {
        // Nothing may be learned while a trace is being read.
        pending?.guesses?.get()
        pending = null
        composer?.leave()
    }

    private fun applyField() {
        composer?.learns = learns
        composer?.readingOnly = readingOnly
        composer?.address = addressField
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val kind = info.inputType and InputType.TYPE_MASK_CLASS
        val digits = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE || kind == InputType.TYPE_CLASS_DATETIME
        // An app can restart the same field at any time. Then the keys stay as they are.
        if (!restarting) {
            emojiOpen = false
            expanded = false
            board?.reset(if (digits) KeyboardView.Page.SYMBOLS else KeyboardView.Page.LETTERS)
        }
        refreshBar()
    }

    override fun onFinishInput() {
        leave()
        waiting.clear()
        rawCandidates = emptyList()
        lastUndo = null
        if (learns) Engines.ready?.saveHistory()
        super.onFinishInput()
    }

    override fun onUpdateSelection(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int, from: Int, to: Int) {
        super.onUpdateSelection(oldStart, oldEnd, newStart, newEnd, from, to)
        val c = composer ?: return
        if (pending != null) return
        if (c.isEmpty) {
            // Predictions belong to the text that was just written. They go when the cursor leaves it, or the app takes it away.
            if (c.candidates.isEmpty()) return
            val before = currentInputConnection?.getTextBeforeCursor(KEEP_BEFORE, 0)?.toString().orEmpty()
            if (!c.follows(before)) { c.clear(); refreshBar() }
            return
        }
        when {
            // A second tap on the same place means something else than the first, so only a cursor that moved counts.
            from >= 0 && newStart == newEnd && newStart in from until to -> if (newStart != oldStart || newEnd != oldEnd) { c.focus(newStart - from); refreshBar() }
            from >= 0 && newStart == newEnd && newStart == to -> Unit
            // The app moved the cursor or removed the text. An older report can arrive late, so look before giving up.
            else -> {
                val shown = c.composing
                // No answer means that the app was too slow, not that the text is gone.
                val now = currentInputConnection?.getTextBeforeCursor(shown.length, 0)?.toString() ?: return
                if (now != shown) {
                    currentInputConnection?.finishComposingText()
                    c.leave()
                    refreshBar()
                }
            }
        }
    }

    // Editor

    override fun commit(text: String) {
        recordCommit(text)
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
    private fun act(step: (Composer) -> Unit) = transaction {
        finishTrace()
        val c = composer
        if (c != null) {
            if (c.isEmpty) textBefore = currentInputConnection?.getTextBeforeCursor(KEEP_BEFORE, 0)?.toString().orEmpty()
            step(c)
        }
        refreshBar()
    }

    private fun finishTrace() {
        val p = pending ?: return
        pending = null
        val guesses = p.guesses.get()
        if (p.raw) {
            // Fields that take text as typed still accept a trace and show its candidates.
            // Nothing is learned, and the chosen reading goes in exactly as shown. These fields take no kana.
            rawCandidates = Composer.asLetters(guesses).map { guess ->
                if (p.shift) guess.text.replaceFirstChar { it.uppercaseChar() } else guess.text
            }.distinct().take(12)
        } else {
            composer?.trace(guesses, p.shift)
        }
        refreshBar()
    }

    private fun pickCandidate(index: Int) {
        expanded = false
        transaction {
        finishTrace()
        if (rawCandidates.isNotEmpty()) {
            commitRawCandidate(index)
            refreshBar()
        } else {
            act { it.decide(index) }
        }
        }
    }

    /** Takes back the last commit: a candidate returns to conversion, a paste is removed. */
    private fun undoLast() {
        finishTrace()
        val undo = lastUndo ?: return
        val before = currentInputConnection?.getTextBeforeCursor(undo.text.length, 0)?.toString()
        if (before != undo.text) {
            // The cursor has moved or the text has changed; do not delete something else.
            lastUndo = null
            refreshBar()
            return
        }
        lastUndo = null
        currentInputConnection?.deleteSurroundingText(undo.text.length, 0)
        textBefore = textBefore.removeSuffix(undo.text)
        rawCandidates = undo.raw
        val snapshot = undo.composer
        if (snapshot != null && !snapshot.isEmpty) composer?.restore(snapshot)
        else {
            composer?.clear()
            currentInputConnection?.finishComposingText()
        }
        refreshBar()
    }

    /** Decides a candidate shown for a raw field. Returns false when none is shown. */
    private fun commitRawCandidate(index: Int = 0): Boolean {
        val text = rawCandidates.getOrNull(index) ?: return false
        rawCandidates = emptyList()
        commitDirect(text)
        return true
    }

    override fun onTrace(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry, shift: Boolean) {
        if (raw && Engines.state == Engines.State.Loading) waiting.add { onTrace(xs, ys, count, keys, shift) }
        else if (!later { onTrace(xs, ys, count, keys, shift) }) Engines.ready?.let { trace(it, xs, ys, count, keys, shift) }
    }

    private fun trace(engine: Engine, xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry, shift: Boolean) {
        act { c ->
            commitRawCandidate()
            if (!prefs.keepsAll && !prefs.continuousTrace) c.commit()
            val before = if (raw) TraceContext(if (secret) Lang.OTHER else Lang.EN) else c.traceContext()
            val mine = Pending(worker.submit(Callable { engine.decode(xs, ys, count, keys, before) }), shift, raw)
            pending = mine
            worker.execute { main.post { if (pending === mine) finishTrace() } }
        }
    }

    override fun onChar(c: Char) {
        if (later { onChar(c) }) return
        if (raw || composer == null) { transaction { act {}; commitRawCandidate(); commitDirect(c.toString()) }; return }
        act {
            when {
                c == 'ー' -> it.letter('-')
                c.isDigit() || c in 'a'..'z' || c in 'A'..'Z' -> it.letter(c)
                else -> it.symbol(c)
            }
        }
    }

    override fun onText(text: String) {
        if (later { onText(text) }) return
        if (raw || composer == null) {
            transaction { act {}; commitRawCandidate(); commitDirect(text) }
            refreshBar()
        } else act { it.insert(text) }
    }

    override fun onPunctuation(mark: Char) {
        if (later { onPunctuation(mark) }) return
        if (raw || composer == null) {
            transaction { act {}; commitRawCandidate(); commitDirect(mark.toString()) }
        } else act { it.punctuate(mark) }
    }

    override fun onSpace() {
        if (later { onSpace() }) return
        if (raw || composer == null) {
            transaction {
                act {}
                if (!commitRawCandidate()) commitDirect(" ")
            }
            refreshBar()
            return
        }
        act { if (!it.space()) commit(" ") }
    }

    override fun onMoveSelection(delta: Int) {
        if (delta == 0 || later { onMoveSelection(delta) }) return
        if (raw || composer == null) {
            transaction { act {}; commitRawCandidate() }
            moveCursor(delta)
        } else {
            act { if (it.isEmpty) { it.clear(); moveCursor(delta) } else it.moveFocus(delta) }
        }
    }

    /** Moves the cursor like the arrow keys do, but never past the text: there, an arrow key would leave the field. */
    private fun moveCursor(delta: Int) {
        val ic = currentInputConnection ?: return
        val wanted = kotlin.math.abs(delta)
        val text = if (delta > 0) ic.getTextAfterCursor(wanted, 0) else ic.getTextBeforeCursor(wanted, 0)
        repeat(minOf(wanted, text?.length ?: wanted)) {
            sendDownUpKeyEvents(if (delta > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
        }
    }

    override fun onEnter() {
        if (later { onEnter() }) return
        var done = false
        transaction {
            act { if (!it.isEmpty) { it.commit(); done = true } }
            if (commitRawCandidate()) done = true
        }
        if (done) { refreshBar(); return }
        // Runs the field's own action, or breaks the line when it has none.
        if (!sendDefaultEditorAction(true)) commitDirect("\n")
    }

    override fun onBackspace() {
        if (later { onBackspace() }) return
        finishTrace()
        if (rawCandidates.isNotEmpty()) {
            rawCandidates = emptyList()
            refreshBar()
            return
        }
        var done = false
        act { done = it.backspace() }
        if (!done) {
            lastUndo = null
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    override fun onSwitchKeyboard(choose: Boolean) {
        transaction { act { it.commit() }; commitRawCandidate() }
        // Without another keyboard to go to, the list shows what there is.
        if (choose || !switchToNext()) getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }
    override fun onCycleMode() {
        when {
            emojiOpen -> { emojiOpen = false; board?.reset(KeyboardView.Page.LETTERS) }
            board?.page == KeyboardView.Page.LETTERS -> board?.page = KeyboardView.Page.SYMBOLS
            else -> emojiOpen = true
        }
        refreshBar()
    }

    private fun switchToNext(): Boolean {
        if (Build.VERSION.SDK_INT >= 28) return switchToNextInputMethod(false)
        val token = window?.window?.attributes?.token ?: return false
        @Suppress("DEPRECATION")
        return getSystemService(InputMethodManager::class.java).switchToNextInputMethod(token, false)
    }

    // The row above the keys

    /** The expanded candidate list: large text, packed into rows like the example. */
    private fun buildCandidateGrid(texts: List<String>, selected: Int) {
        val grid = candidateGrid ?: return
        grid.removeAllViews()
        val density = resources.displayMetrics.density
        val widthDp = resources.displayMetrics.widthPixels / density
        var row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        var used = 0f
        fun flush() { if (row.childCount > 0) grid.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        for ((i, s) in texts.withIndex()) {
            val w = (44f + s.length * 26f).coerceAtMost(widthDp)
            if (used + w > widthDp && row.childCount > 0) {
                flush()
                row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                used = 0f
            }
            val cell = TextView(this).apply {
                text = s
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 23f)
                setTextColor(getColor(R.color.text))
                setPadding((10 * density).toInt(), (14 * density).toInt(), (10 * density).toInt(), (14 * density).toInt())
                if (i == selected) background = GradientDrawable().apply {
                    setColor(getColor(R.color.chosen)); cornerRadius = 8 * density
                }
                setOnClickListener { pickCandidate(i) }
            }
            row.addView(cell, LinearLayout.LayoutParams((w * density).toInt(), WRAP_CONTENT))
            used += w
        }
        flush()
    }

    private fun refreshBar() {
        val bar = bar ?: return
        val c = composer
        val composing = c != null && !c.isEmpty
        val typing = composing || rawCandidates.isNotEmpty()
        register?.visibility = if (composing && !readingOnly && !addressField) View.VISIBLE else View.GONE
        // There is nothing to take back while something else is being typed.
        undoButton?.visibility = if (lastUndo != null && !composing) View.VISIBLE else View.GONE
        rangeButton?.visibility = if (composing && c!!.isResizable) View.VISIBLE else View.GONE
        // With nothing being typed, the candidates are predictions after the last commit.
        val predicting = !composing && c != null && c.candidates.isNotEmpty() && rawCandidates.isEmpty()
        pasteButton?.visibility = if (predicting) View.VISIBLE else View.GONE
        val texts = when {
            rawCandidates.isNotEmpty() -> rawCandidates
            composing || predicting -> c!!.candidates.map { it.text }
            else -> emptyList()
        }
        val selected = if (rawCandidates.isNotEmpty()) 0 else c?.selected ?: -1
        if (texts.isEmpty()) expanded = false
        expandButton?.visibility = if (texts.isNotEmpty()) View.VISIBLE else View.GONE
        expandButton?.text = if (expanded) "⌃" else "⌄"
        candidatePanel?.visibility = if (expanded) View.VISIBLE else View.GONE
        if (emojiOpen) emojiPanel?.fill()
        emojiPanel?.visibility = if (emojiOpen) View.VISIBLE else View.GONE
        emojiBottomBar?.visibility = if (emojiOpen) View.VISIBLE else View.GONE
        board?.visibility = if (expanded || emojiOpen) View.GONE else View.VISIBLE
        if (expanded) buildCandidateGrid(texts, selected)
        when {
            rawCandidates.isNotEmpty() -> bar.showCandidates(rawCandidates, 0)
            composing || predicting -> bar.showCandidates(c!!.candidates.map { it.text }, c.selected)
            Engines.state == Engines.State.Loading -> bar.showMessage(getString(R.string.bar_loading))
            Engines.state == Engines.State.Failed -> bar.showMessage(getString(R.string.bar_failed))
            else -> bar.showShortcuts(listOf(
                CandidateBar.Shortcut(getString(R.string.words_title), getString(R.string.words_open)) { open(Intent(this, WordsActivity::class.java)) },
                CandidateBar.Shortcut("😀", "絵文字") { emojiOpen = !emojiOpen; refreshBar() },
                CandidateBar.Shortcut(getString(R.string.bar_paste), getString(R.string.bar_paste)) { paste() },
                CandidateBar.Shortcut(getString(R.string.bar_settings), getString(R.string.bar_settings)) { open(Intent(this, SettingsActivity::class.java)) },
            ))
        }
        board?.spaceLabel = getString(if (typing) R.string.key_convert else R.string.key_space)
        board?.enterLabel = if (typing) getString(R.string.key_commit) else enterLabel()
    }

    /** Pastes the clipboard text at the cursor, after deciding anything being typed. */
    private fun paste() {
        val clipboard = getSystemService(ClipboardManager::class.java)
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString()
        if (text.isNullOrEmpty()) {
            bar?.showMessage(getString(R.string.bar_paste_empty))
            main.postDelayed({ refreshBar() }, MESSAGE_MS)
            return
        }
        transaction {
            act { it.commit() }
            commitRawCandidate()
            commitDirect(text)
        }
        refreshBar()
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

    private companion object {
        const val KEEP_BEFORE = 24
        const val MESSAGE_MS = 2000L
    }
}
