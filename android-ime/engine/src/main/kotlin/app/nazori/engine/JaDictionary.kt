package app.nazori.engine

import java.nio.ByteBuffer

class JaWord(val reading: String, val lid: Int, val rid: Int, val cost: Int, val surface: String)

/**
 * Japanese words sorted by reading. A prefix search narrows a range of readings one kana at a time.
 * The buffer can be a memory-mapped asset, so nothing is copied to the heap.
 */
class JaDictionary(private val buf: ByteBuffer) {
    val readings: Int
    val entries: Int
    private val readingOffsets: Int
    private val entryStarts: Int
    private val lids: Int
    private val rids: Int
    private val costs: Int
    private val surfaces: Int
    private val readingBytes: Int
    private val surfaceBytes: Int

    init {
        require(buf.getInt(0) == MAGIC) { "not a dictionary file" }
        readings = buf.getInt(4)
        entries = buf.getInt(8)
        val readingLength = buf.getInt(12)
        readingOffsets = HEADER
        entryStarts = readingOffsets + (readings + 1) * 4
        surfaces = entryStarts + (readings + 1) * 4
        lids = surfaces + entries * 4
        rids = lids + entries * 2
        costs = rids + entries * 2
        readingBytes = costs + entries * 2
        surfaceBytes = readingBytes + readingLength
    }

    private fun readingAt(r: Int): Int = buf.getInt(readingOffsets + r * 4)
    fun readingLength(r: Int): Int = readingAt(r + 1) - readingAt(r)

    /** The kana at [depth], or 0 past the end, which sorts first. */
    private fun kanaAt(r: Int, depth: Int): Int {
        val at = readingAt(r) + depth
        return if (at < readingAt(r + 1)) buf.get(readingBytes + at).toInt() else 0
    }

    fun reading(r: Int): String {
        val from = readingAt(r)
        return String(CharArray(readingLength(r)) { Kana.char(buf.get(readingBytes + from + it)) })
    }

    /** First reading in [lo, hi) whose kana at [depth] is at least [kana]. The range shares its first [depth] kana. */
    private fun lowerBound(lo: Int, hi: Int, depth: Int, kana: Int): Int {
        var a = lo
        var b = hi
        while (a < b) {
            val m = (a + b) ushr 1
            if (kanaAt(m, depth) < kana) a = m + 1 else b = m
        }
        return a
    }

    /** Packs the readings in [lo, hi) that have [kana] at [depth], or returns [NONE]. */
    fun narrow(lo: Int, hi: Int, depth: Int, kana: Byte): Long {
        val a = lowerBound(lo, hi, depth, kana.toInt())
        if (a == hi || kanaAt(a, depth) != kana.toInt()) return NONE
        val b = lowerBound(a, hi, depth, kana + 1)
        return (a.toLong() shl 32) or b.toLong()
    }

    /** Index of the reading that is exactly the [depth] kana shared by [lo, hi), or -1. */
    fun exact(lo: Int, hi: Int, depth: Int): Int = if (lo < hi && readingLength(lo) == depth) lo else -1

    fun find(reading: String): Int {
        val kana = Kana.encode(reading) ?: return -1
        var lo = 0
        var hi = readings
        for (d in kana.indices) {
            val n = narrow(lo, hi, d, kana[d])
            if (n == NONE) return -1
            lo = (n ushr 32).toInt(); hi = n.toInt()
        }
        return exact(lo, hi, kana.size)
    }

    /** Entries of reading [r] are [entryStart] until `entryStart(r + 1)`, cheapest first. */
    fun entryStart(r: Int): Int = buf.getInt(entryStarts + r * 4)
    fun lid(e: Int): Int = buf.u16(lids + e * 2)
    fun rid(e: Int): Int = buf.u16(rids + e * 2)
    fun cost(e: Int): Int = buf.u16(costs + e * 2)

    /** [r] is the reading that owns entry [e]. */
    fun surface(r: Int, e: Int): String = when (val at = buf.getInt(surfaces + e * 4)) {
        SAME -> reading(r)
        KATAKANA -> Kana.toKatakana(reading(r))
        else -> {
            val n = buf.get(surfaceBytes + at).toInt() and 0xFF
            String(ByteArray(n) { buf.get(surfaceBytes + at + 1 + it) }, Charsets.UTF_8)
        }
    }

    companion object {
        const val NONE = -1L
        private const val MAGIC = 0x314A4E4E // "NNJ1"
        private const val HEADER = 16
        private const val SAME = -1
        private const val KATAKANA = -2

        /** Words whose reading is not kana, or whose surface is too long, are left out. */
        fun build(words: Iterable<JaWord>): ByteBuffer {
            class Row(val key: ByteArray, val word: JaWord)

            val rows = ArrayList<Row>()
            for (w in words) {
                val key = Kana.encode(w.reading) ?: continue
                if (key.isEmpty() || w.surface.toByteArray().size > 255) continue
                rows.add(Row(key, w))
            }
            rows.sortWith { a, b ->
                val n = minOf(a.key.size, b.key.size)
                var c = 0
                for (i in 0 until n) { c = a.key[i] - b.key[i]; if (c != 0) break }
                if (c == 0) c = a.key.size - b.key.size
                if (c == 0) c = a.word.cost - b.word.cost
                c
            }
            val offsets = BinaryOut()
            val starts = BinaryOut()
            val readingOut = BinaryOut()
            val surfaceAt = BinaryOut()
            val lid = BinaryOut()
            val rid = BinaryOut()
            val cost = BinaryOut()
            val surfaceOut = BinaryOut()
            val pool = HashMap<String, Int>()
            var count = 0
            var previous: ByteArray? = null
            for ((i, row) in rows.withIndex()) {
                if (previous == null || !previous.contentEquals(row.key)) {
                    offsets.int(readingOut.size)
                    starts.int(i)
                    readingOut.bytes(row.key)
                    previous = row.key
                    count++
                }
                val w = row.word
                val reading = Kana.decode(row.key)
                surfaceAt.int(
                    when (w.surface) {
                        reading -> SAME
                        Kana.toKatakana(reading) -> KATAKANA
                        else -> pool.getOrPut(w.surface) {
                            val b = w.surface.toByteArray()
                            surfaceOut.size.also { surfaceOut.byte(b.size); surfaceOut.bytes(b) }
                        }
                    }
                )
                lid.u16(w.lid); rid.u16(w.rid); cost.u16(w.cost)
            }
            offsets.int(readingOut.size)
            starts.int(rows.size)
            val out = BinaryOut(readingOut.size + surfaceOut.size + rows.size * 10 + count * 8 + 64)
            out.int(MAGIC); out.int(count); out.int(rows.size); out.int(readingOut.size)
            for (part in listOf(offsets, starts, surfaceAt, lid, rid, cost, readingOut, surfaceOut)) {
                val b = part.toBuffer()
                out.bytes(b.array(), b.limit())
            }
            return out.toBuffer()
        }
    }
}
