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

    companion object {
        const val FUNCTIONAL = 1
        const val PREFIX = 2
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
