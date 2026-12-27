package app.nazori.engine

/** Rows of letter keys. Each row is centred, as on a phone keyboard. */
class KeyLayout(val name: String, vararg val rows: String) {
    val columns: Int = rows.maxOf { it.length }

    /** Key centres for a keyboard whose keys are [keyWidth] wide and [keyHeight] high, from the top left. */
    fun geometry(keyWidth: Float, keyHeight: Float): KeyGeometry {
        val x = FloatArray(26) { Float.NaN }
        val y = FloatArray(26) { Float.NaN }
        for ((r, row) in rows.withIndex()) {
            val left = (columns - row.length) / 2f
            for ((c, ch) in row.withIndex()) {
                x[ch - 'a'] = (left + c + 0.5f) * keyWidth
                y[ch - 'a'] = (r + 0.5f) * keyHeight
            }
        }
        return KeyGeometry(x, y, keyWidth)
    }

    companion object {
        val SWIPE = KeyLayout("swipe", "xpymrouwfz", "vbleaksjq", "gdnihtc")
        val QWERTY = KeyLayout("qwerty", "qwertyuiop", "asdfghjkl", "zxcvbnm")
    }
}

/** Centres of the 26 letter keys in any unit. [unit] is the width of one key. */
class KeyGeometry(val x: FloatArray, val y: FloatArray, val unit: Float) {
    init { require(x.size == 26 && y.size == 26 && unit > 0) }

    /**
     * Centre of the comma key below the letters, in the same unit, or NaN when there is none.
     * A trace through it means the long vowel mark, which is that key's long-press character.
     */
    var longVowelX = Float.NaN
    var longVowelY = Float.NaN
}
