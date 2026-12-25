package app.nazori.engine

/** Hiragana as one byte per character (1..86 for U+3041..U+3096, 87 for the long vowel mark). */
object Kana {
    const val LONG: Byte = 87
    const val SMALL_TSU = 'っ'
    const val N = 'ん'

    fun code(c: Char): Byte = when (c) {
        in 'ぁ'..'ゖ' -> (c.code - 0x3040).toByte()
        in 'ァ'..'ヶ' -> (c.code - 0x30A0).toByte()
        'ー' -> LONG
        else -> 0
    }

    fun char(b: Byte): Char = if (b == LONG) 'ー' else (b + 0x3040).toChar()

    fun isKana(c: Char): Boolean = code(c) != 0.toByte()

    /** Null when [s] has a character that is not kana. */
    fun encode(s: String): ByteArray? {
        val out = ByteArray(s.length)
        for (i in s.indices) {
            val b = code(s[i])
            if (b == 0.toByte()) return null
            out[i] = b
        }
        return out
    }

    fun decode(b: ByteArray, from: Int = 0, to: Int = b.size): String =
        String(CharArray(to - from) { char(b[from + it]) })

    fun toKatakana(s: String): String =
        String(CharArray(s.length) { val c = s[it]; if (c in 'ぁ'..'ゖ') c + 0x60 else c })

    fun toHiragana(s: String): String =
        String(CharArray(s.length) { val c = s[it]; if (c in 'ァ'..'ヶ') c - 0x60 else c })

    fun hasKanji(s: String): Boolean = s.any { it in '\u4E00'..'\u9FFF' || it in '\u3400'..'\u4DBF' || it == '々' }

    fun isJapanese(c: Char): Boolean =
        isKana(c) || c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || c in "々〆、。「」・"
}
