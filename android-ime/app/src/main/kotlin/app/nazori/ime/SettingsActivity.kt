package app.nazori.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Toast
import app.nazori.engine.PunctuationStyle

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        Engines.load(this) {}
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        list.title(getString(R.string.app_name))
        list.heading(getString(R.string.setup_title))
        list.button(R.string.setup_enable) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        list.button(R.string.setup_choose) { getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
        list.addView(EditText(this).apply { hint = getString(R.string.setup_try); minLines = 2 })

        list.heading(getString(R.string.words_title))
        list.note(getString(R.string.words_note))
        list.button(R.string.words_open) { startActivity(Intent(this, WordsActivity::class.java)) }

        list.heading(getString(R.string.punctuation_title))
        val styles = RadioGroup(this)
        for (s in PunctuationStyle.entries) styles.addView(RadioButton(this).apply { id = s.ordinal + 1; text = s.label })
        styles.check(prefs.punctuation.ordinal + 1)
        styles.setOnCheckedChangeListener { _, id -> prefs.punctuation = PunctuationStyle.entries[id - 1] }
        list.addView(styles)
        list.note(getString(R.string.punctuation_note))

        val genres = Engines.genreList(this)
        if (genres.isNotEmpty()) {
            list.heading(getString(R.string.genre_title))
            list.note(getString(R.string.genre_note))
            for (g in genres) list.addView(CheckBox(this).apply {
                text = g.label
                isChecked = prefs.genre(g.id)
                setOnCheckedChangeListener { _, on -> prefs.setGenre(g.id, on); Engines.reconfigure(this@SettingsActivity) }
            })
        }

        list.heading(getString(R.string.feel_title))
        // The second choice is part of the first, so it can only be changed without it.
        val traces = CheckBox(this).apply {
            setText(R.string.continuous_trace)
            isChecked = prefs.continuousTrace
            isEnabled = !prefs.keepsAll
            setOnCheckedChangeListener { _, on -> prefs.continuousTrace = on }
        }
        list.addView(CheckBox(this).apply {
            setText(R.string.keeps_all)
            isChecked = prefs.keepsAll
            setOnCheckedChangeListener { _, on -> prefs.keepsAll = on; traces.isEnabled = !on }
        })
        list.note(getString(R.string.keeps_all_note))
        list.addView(traces)
        list.note(getString(R.string.continuous_trace_note))
        list.addView(CheckBox(this).apply {
            setText(R.string.haptics)
            isChecked = prefs.haptics
            setOnCheckedChangeListener { _, on -> prefs.haptics = on }
        })
        list.note(getString(R.string.key_height))
        list.addView(SeekBar(this).apply {
            contentDescription = getString(R.string.key_height)
            max = MAX_HEIGHT - MIN_HEIGHT
            progress = prefs.keyHeight - MIN_HEIGHT
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, byUser: Boolean) { if (byUser) prefs.keyHeight = MIN_HEIGHT + value }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        })

        list.heading(getString(R.string.data_title))
        list.button(R.string.history_clear) {
            AlertDialog.Builder(this).setMessage(R.string.history_clear_confirm)
                .setPositiveButton(R.string.delete) { _, _ ->
                    Engines.ready?.clearHistory()
                    Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.cancel, null).show()
        }
        list.note(getString(R.string.privacy))
        list.button(R.string.licenses) {
            val text = assets.open("licenses.txt").bufferedReader().use { it.readText() }
            AlertDialog.Builder(this).setTitle(R.string.licenses).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
        }

        val scroll = ScrollView(this).apply { addView(list) }
        padForBars(scroll)
        setContentView(scroll)
    }

    private fun LinearLayout.button(label: Int, action: () -> Unit) =
        addView(Button(context).apply { setText(label); isAllCaps = false; setOnClickListener { action() } })

    private companion object {
        const val MIN_HEIGHT = 40
        const val MAX_HEIGHT = 68
    }
}
