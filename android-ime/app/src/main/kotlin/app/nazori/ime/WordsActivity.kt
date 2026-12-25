package app.nazori.ime

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import app.nazori.engine.UserWord

/** Lists, adds and deletes the user's own words. */
class WordsActivity : Activity() {
    private lateinit var adapter: ArrayAdapter<String>
    private var shown: List<UserWord> = emptyList()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val reading = EditText(this).apply { setHint(R.string.words_reading); inputType = InputType.TYPE_CLASS_TEXT }
        val surface = EditText(this).apply { setHint(R.string.words_surface); inputType = InputType.TYPE_CLASS_TEXT }
        val add = Button(this).apply {
            setText(R.string.words_add)
            setOnClickListener {
                val word = UserWord.of(reading.text.toString(), surface.text.toString())
                when {
                    word == null -> toast(R.string.words_bad)
                    !Engines.words(this@WordsActivity).add(word) -> toast(R.string.words_exists)
                    else -> { reading.text.clear(); surface.text.clear(); reading.requestFocus(); changed() }
                }
            }
        }
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        val empty = TextView(this).apply { setText(R.string.words_empty); setPadding(0, dp(24), 0, 0) }
        val list = ListView(this).apply {
            adapter = this@WordsActivity.adapter
            emptyView = empty
            setOnItemClickListener { _, _, i, _ -> confirmDelete(shown[i]) }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            title(getString(R.string.words_title))
            addView(reading); addView(surface); addView(add); addView(empty)
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        padForBars(root)
        setContentView(root)
        // The word list is shared with the keyboard, so wait until the keyboard's copy exists.
        Engines.load(this) { refresh() }
    }

    private fun confirmDelete(word: UserWord) {
        AlertDialog.Builder(this).setMessage(getString(R.string.words_delete, word.surface))
            .setPositiveButton(R.string.delete) { _, _ -> Engines.words(this).remove(word); changed() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun changed() {
        Engines.reconfigure(this)
        refresh()
    }

    private fun refresh() {
        shown = Engines.words(this).all()
        adapter.clear()
        adapter.addAll(shown.map { "${it.surface}　（${it.reading}）" })
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
