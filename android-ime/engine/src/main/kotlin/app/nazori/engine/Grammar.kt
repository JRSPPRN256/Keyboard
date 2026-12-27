package app.nazori.engine

import java.nio.ByteBuffer

/** Part-of-speech ids and the cost of putting one after another, in Mozc's units (500 per nat). */
class Grammar(private val buf: ByteBuffer) {
    val size: Int
    val noun: Int

    /** Part of speech for English words: a noun that `suru` can follow, as in "push shita". */
    val english: Int
    val number: Int
    val symbol: Int
    private val flagsAt: Int
    private val matrixAt: Int

    init {
        require(buf.getInt(0) == MAGIC) { "not a grammar file" }
        size = buf.getInt(4)
        noun = buf.getInt(8)
        number = buf.getInt(12)
        symbol = buf.getInt(16)
        english = buf.getInt(20)
        flagsAt = 24
        matrixAt = (flagsAt + size + 3) / 4 * 4
    }

    fun cost(leftRid: Int, rightLid: Int): Int = buf.u16(matrixAt + (leftRid * size + rightLid) * 2)

    private fun flags(id: Int): Int = buf.get(flagsAt + id).toInt()

    /** Particles, auxiliary verbs, suffixes: words that attach to the word before them. */
    fun isFunctional(id: Int): Boolean = flags(id) and FUNCTIONAL != 0

    /** Prefixes: words that attach to the word after them. */
    fun isPrefix(id: Int): Boolean = flags(id) and PREFIX != 0

    /** The verbs する and できる, which are converted together with a word right before them. */
    fun isSuru(id: Int): Boolean = flags(id) and SURU != 0

    /** Nouns that say little by themselves, such as こと and よう. They are converted together with what is before them. */
    fun isDependent(id: Int): Boolean = flags(id) and DEPENDENT != 0

    /** Nouns that make up longer ones, such as 予備 and 部品 in 予備部品. */
    fun isNoun(id: Int): Boolean = flags(id) and NOUN != 0

    /** Nouns that tell when or how much, such as 来週, 以内 and the counter 時. They go together only with each other. */
    fun isTime(id: Int): Boolean = flags(id) and TIME != 0

    private fun isNumber(id: Int): Boolean = flags(id) and NUMBER != 0

    /** Whether two nouns make up one, as 予備 and 部品 do. 来週 and 月曜日 are one as well, 今日 and 学校 are two. A number goes with what it counts. */
    fun compounds(leftRid: Int, rightLid: Int): Boolean =
        (isNoun(leftRid) || isNumber(leftRid)) && isNoun(rightLid) && (!isTime(leftRid) || isTime(rightLid))

    companion object {
        const val FUNCTIONAL = 1
        const val PREFIX = 2
        const val SURU = 4
        const val DEPENDENT = 8
        const val NOUN = 16
        const val TIME = 32
        const val NUMBER = 64
        private const val MAGIC = 0x3252474E // "NGR2"

        /** [cost] is asked for every (left rid, right lid) pair, left first. */
        fun build(size: Int, noun: Int, number: Int, symbol: Int, english: Int, flags: ByteArray, cost: (Int, Int) -> Int): ByteBuffer {
            require(flags.size == size)
            val out = BinaryOut(size * size * 2 + size + 64)
            out.int(MAGIC); out.int(size); out.int(noun); out.int(number); out.int(symbol); out.int(english)
            out.bytes(flags)
            out.align4()
            for (l in 0 until size) for (r in 0 until size) out.u16(cost(l, r))
            return out.toBuffer()
        }
    }
}
