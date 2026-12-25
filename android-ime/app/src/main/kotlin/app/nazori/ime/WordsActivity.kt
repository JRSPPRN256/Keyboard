package app.nazori.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import app.nazori.engine.UserWord
import app.nazori.engine.WordFile
import java.io.IOException
import kotlin.concurrent.thread

/** Lists the user's own words, and adds, changes, deletes and imports them. */
class WordsActivity : Activity() {
    private lateinit var reading: EditText
    private lateinit var surface: EditText
    private lateinit var count: TextView
    private lateinit var adapter: ArrayAdapter<String>
    private var shown: List<UserWord> = emptyList()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        reading = readingField()
        surface = surfaceField()
        for (field in listOf(reading, surface)) field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) = refresh()
        })
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        count = TextView(this).apply { setTextColor(getColor(R.color.text_dim)); setPadding(0, dp(12), 0, dp(4)) }
        val list = ListView(this).apply {
            adapter = this@WordsActivity.adapter
            setOnItemClickListener { _, _, i, _ -> edit(shown[i]) }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            title(getString(R.string.words_title))
            addView(reading); addView(surface)
            addView(button(R.string.words_add) { Engines.load(context) { register() } })
            addView(LinearLayout(context).apply {
                addView(button(R.string.words_import) { chooseFile() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(button(R.string.words_clear) { confirmClear() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            })
            addView(count)
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        padForBars(root)
        setContentView(root)
        fillIn(intent)
        // The word list is shared with the keyboard, so wait until the keyboard's copy exists.
        Engines.load(this) { refresh() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        fillIn(intent)
    }

    private val fromKeyboard: Boolean get() = intent.hasExtra(READING)

    /** Opened from the keyboard while typing: the reading is known, and only the word is missing. */
    private fun fillIn(intent: Intent) {
        val given = intent.getStringExtra(READING) ?: return
        reading.setText(given)
        surface.text.clear()
        (if (given.isEmpty()) reading else surface).requestFocus()
        val resize = window.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
        window.setSoftInputMode(resize or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun button(label: Int, action: () -> Unit) =
        Button(this).apply { setText(label); isAllCaps = false; setOnClickListener { action() } }

    private fun readingField() = EditText(this).apply {
        setHint(R.string.words_reading)
        inputType = InputType.TYPE_CLASS_TEXT
        privateImeOptions = READING_FIELD
    }

    private fun surfaceField() = EditText(this).apply { setHint(R.string.words_surface); inputType = InputType.TYPE_CLASS_TEXT }

    private fun register() {
        val word = UserWord.of(reading.text.toString(), surface.text.toString())
        when {
            word == null -> toast(getString(R.string.words_bad))
            !Engines.words(this).add(word) -> toast(getString(R.string.words_exists))
            else -> {
                Engines.ready?.prefer(word)
                toast(getString(R.string.words_added, word.surface))
                reading.text.clear(); surface.text.clear(); reading.requestFocus()
                changed()
                // Back to the text that was being typed.
                if (fromKeyboard) finish()
            }
        }
    }

    private fun edit(word: UserWord) {
        val newReading = readingField().apply { setText(word.reading) }
        val newSurface = surfaceField().apply { setText(word.surface) }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(newReading); addView(newSurface)
        }
        AlertDialog.Builder(this).setTitle(R.string.words_edit).setView(fields)
            .setPositiveButton(R.string.save) { _, _ ->
                val new = UserWord.of(newReading.text.toString(), newSurface.text.toString())
                if (new == null) toast(getString(R.string.words_bad)) else if (new != word) {
                    Engines.words(this).replace(word, new)
                    Engines.ready?.prefer(new)
                    changed()
                }
            }
            .setNeutralButton(R.string.delete) { _, _ -> Engines.words(this).remove(word); changed() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun confirmClear() {
        val n = Engines.words(this).all().size
        if (n == 0) return
        AlertDialog.Builder(this).setMessage(getString(R.string.words_clear_confirm, n))
            .setPositiveButton(R.string.delete) { _, _ -> Engines.words(this).clear(); changed() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    // Import

    private fun chooseFile() {
        // Files with exported words come with all kinds of types, so every file can be picked.
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, PICK_FILE)
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.words_import_failed))
        }
    }

    @Deprecated("The replacement needs AndroidX")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(request, result, data)
        val uri = data?.data
        if (request == PICK_FILE && result == RESULT_OK && uri != null) Engines.load(this) { import(uri) }
    }

    private fun import(uri: Uri) {
        toast(getString(R.string.words_importing))
        val app = applicationContext
        thread {
            val file = read(app, uri)
            if (file != null) Engines.ready?.prepare(file.words)
            runOnUiThread {
                val added = if (file == null) 0 else Engines.words(app).addAll(file.words)
                if (added > 0) Engines.reconfigure(app)
                if (!isDestroyed) { refresh(); report(file, added) }
            }
        }
    }

    private fun read(context: Context, uri: Uri): WordFile? = try {
        context.contentResolver.openInputStream(uri)?.use { s ->
            val bytes = s.readNBytesUpTo(MAX_FILE + 1)
            if (bytes.size > MAX_FILE) null else WordFile.parse(bytes)
        }
    } catch (e: IOException) { null } catch (e: SecurityException) { null }

    private fun report(file: WordFile?, added: Int) {
        val message = when {
            file == null -> getString(R.string.words_import_failed)
            file.words.isEmpty() -> getString(R.string.words_import_empty)
            else -> buildString {
                append(getString(R.string.words_imported, added))
                if (added < file.words.size) append(getString(R.string.words_imported_known, file.words.size - added))
                if (file.skipped.isNotEmpty()) {
                    append("\n\n").append(getString(R.string.words_imported_skipped, file.skipped.size))
                    file.skipped.take(SHOW_SKIPPED).forEach { append("\n").append(it.take(40)) }
                }
            }
        }
        AlertDialog.Builder(this).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
    }

    // The list

    private fun changed() {
        Engines.reconfigure(this)
        refresh()
    }

    /** Shows the words that contain what is in the two fields, so that they also work as a search. */
    private fun refresh() {
        // Before that, there is only a copy of the list, and changes to it would be lost.
        if (Engines.state == Engines.State.Loading) return
        val all = Engines.words(this).all()
        val r = reading.text.toString().trim()
        val s = surface.text.toString().trim()
        shown = all.filter { r in it.reading && s in it.surface }
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.addAll(shown.map { "${it.surface}　（${it.reading}）" })
        adapter.notifyDataSetChanged()
        count.text = when {
            all.isEmpty() -> getString(R.string.words_empty)
            shown.size == all.size -> getString(R.string.words_count, all.size)
            else -> getString(R.string.words_found, all.size, shown.size)
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        /** Extra: the reading to register, given by the keyboard. */
        const val READING = "reading"

        /** Marks a field where the keyboard leaves kana as they are. */
        const val READING_FIELD = "app.nazori.ime.reading"

        private const val PICK_FILE = 1
        private const val MAX_FILE = 8 shl 20
        private const val SHOW_SKIPPED = 5
    }
}

/** `InputStream.readNBytes` needs Android 13. */
private fun java.io.InputStream.readNBytesUpTo(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val part = ByteArray(1 shl 16)
    while (out.size() < max) {
        val n = read(part, 0, minOf(part.size, max - out.size()))
        if (n < 0) break
        out.write(part, 0, n)
    }
    return out.toByteArray()
}
