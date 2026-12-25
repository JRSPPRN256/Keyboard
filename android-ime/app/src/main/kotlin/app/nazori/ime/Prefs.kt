package app.nazori.ime

import android.content.Context
import android.content.SharedPreferences
import app.nazori.engine.PunctuationStyle

/** Settings, kept in the app's own storage. */
class Prefs(context: Context) {
    val store: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var punctuation: PunctuationStyle
        get() = PunctuationStyle.entries.firstOrNull { it.name == store.getString(PUNCTUATION, null) } ?: PunctuationStyle.FULL_LATIN
        set(v) = store.edit().putString(PUNCTUATION, v.name).apply()

    var haptics: Boolean
        get() = store.getBoolean(HAPTICS, true)
        set(v) = store.edit().putBoolean(HAPTICS, v).apply()

    /** Key height in dp. */
    var keyHeight: Int
        get() = store.getInt(KEY_HEIGHT, 52)
        set(v) = store.edit().putInt(KEY_HEIGHT, v).apply()

    fun genre(id: String): Boolean = store.getBoolean(GENRE + id, true)

    fun setGenre(id: String, on: Boolean) = store.edit().putBoolean(GENRE + id, on).apply()

    companion object {
        const val PUNCTUATION = "punctuation"
        const val HAPTICS = "haptics"
        const val KEY_HEIGHT = "keyHeight"
        const val GENRE = "genre."
    }
}
