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

    /** Everything since the last commit stays open to conversion, whatever is typed. */
    var keepsAll: Boolean
        get() = store.getBoolean(KEEPS_ALL, true)
        set(v) = store.edit().putBoolean(KEEPS_ALL, v).apply()

    /** Only matters without [keepsAll]. Successive traces stay in one conversion instead of committing between traces. */
    var continuousTrace: Boolean
        get() = store.getBoolean(CONTINUOUS_TRACE, true)
        set(v) = store.edit().putBoolean(CONTINUOUS_TRACE, v).apply()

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
        const val KEEPS_ALL = "keepsAll"
        const val CONTINUOUS_TRACE = "continuousTrace"
        const val KEY_HEIGHT = "keyHeight"
        const val GENRE = "genre."
    }
}
