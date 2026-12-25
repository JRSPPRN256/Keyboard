package app.nazori.engine

import java.nio.ByteBuffer

/** A word that can be traced. [letters] is what the finger draws; [text] is a reading or an English word. */
class TraceWord(val letters: String, val text: String, val lid: Int, val rid: Int, val cost: Int) {
    fun reversed() = TraceWord(letters.reversed(), text, lid, rid, cost)
}

/** Static trie over the letters a–z. The children of a node are next to each other. */
class LetterTrie(private val buf: ByteBuffer) {
    val nodes: Int
    val words: Int
    private val firstChildAt: Int
    private val wordStartAt: Int
    private val textAt: Int
    private val minCostAt: Int
    private val lidAt: Int
    private val ridAt: Int
    private val costAt: Int
    private val letterAt: Int
    private val blobAt: Int

    init {
        require(buf.getInt(0) == MAGIC) { "not a trie file" }
        nodes = buf.getInt(4)
        words = buf.getInt(8)
        firstChildAt = 16
        wordStartAt = firstChildAt + (nodes + 1) * 4
        textAt = wordStartAt + (nodes + 1) * 4
        minCostAt = textAt + words * 4
        lidAt = minCostAt + nodes * 2
        ridAt = lidAt + words * 2
        costAt = ridAt + words * 2
        letterAt = costAt + words * 2
        blobAt = letterAt + nodes
    }

    /** Children of [node] are `firstChild(node)` until `firstChild(node + 1)`. The root is node 0. */
    fun firstChild(node: Int): Int = buf.getInt(firstChildAt + node * 4)

    /** 0 for `a` to 25 for `z`. */
    fun letter(node: Int): Int = buf.get(letterAt + node).toInt()

    /** Lowest word cost at or below [node]. */
    fun minCost(node: Int): Int = buf.u16(minCostAt + node * 2)

    fun wordStart(node: Int): Int = buf.getInt(wordStartAt + node * 4)
    fun lid(w: Int): Int = buf.u16(lidAt + w * 2)
    fun rid(w: Int): Int = buf.u16(ridAt + w * 2)
    fun cost(w: Int): Int = buf.u16(costAt + w * 2)

    fun text(w: Int): String {
        val at = blobAt + buf.getInt(textAt + w * 4)
        val n = buf.get(at).toInt() and 0xFF
        return String(ByteArray(n) { buf.get(at + 1 + it) }, Charsets.UTF_8)
    }

    companion object {
        private const val MAGIC = 0x31544E4E // "NNT1"

        fun build(source: Collection<TraceWord>): ByteBuffer {
            val words = source
                .filter { w -> w.letters.isNotEmpty() && w.letters.all { it in 'a'..'z' } && w.text.toByteArray().size <= 255 }
                .sortedWith(compareBy<TraceWord> { it.letters }.thenBy { it.cost })

            // Breadth first, so that siblings get consecutive numbers. A node is a range of words and a depth.
            val from = IntList(); val to = IntList(); val depth = IntList(); val letter = IntList()
            val firstChild = IntList(); val wordStart = IntList(); val order = IntList()
            from.add(0); to.add(words.size); depth.add(0); letter.add(0)
            var n = 0
            while (n < from.size) {
                var i = from[n]
                val end = to[n]
                val d = depth[n]
                wordStart.add(order.size)
                while (i < end && words[i].letters.length == d) { order.add(i); i++ }
                firstChild.add(from.size)
                while (i < end) {
                    val c = words[i].letters[d]
                    var j = i + 1
                    while (j < end && words[j].letters[d] == c) j++
                    from.add(i); to.add(j); depth.add(d + 1); letter.add(c - 'a')
                    i = j
                }
                n++
            }
            firstChild.add(n); wordStart.add(order.size)

            val min = IntArray(n) { 65535 }
            for (i in n - 1 downTo 0) {
                for (w in wordStart[i] until wordStart[i + 1]) min[i] = minOf(min[i], words[order[w]].cost)
                for (c in firstChild[i] until firstChild[i + 1]) min[i] = minOf(min[i], min[c])
            }
            val blob = BinaryOut()
            val pool = HashMap<String, Int>()
            val out = BinaryOut(n * 11 + words.size * 20 + 64)
            out.int(MAGIC); out.int(n); out.int(words.size); out.int(0)
            for (i in 0..n) out.int(firstChild[i])
            for (i in 0..n) out.int(wordStart[i])
            for (k in 0 until order.size) out.int(
                pool.getOrPut(words[order[k]].text) {
                    val b = words[order[k]].text.toByteArray()
                    blob.size.also { blob.byte(b.size); blob.bytes(b) }
                }
            )
            for (i in 0 until n) out.u16(min[i])
            for (k in 0 until order.size) out.u16(words[order[k]].lid)
            for (k in 0 until order.size) out.u16(words[order[k]].rid)
            for (k in 0 until order.size) out.u16(words[order[k]].cost)
            for (i in 0 until n) out.byte(letter[i])
            val b = blob.toBuffer()
            out.bytes(b.array(), b.limit())
            return out.toBuffer()
        }
    }
}

internal class IntList {
    private var data = IntArray(1024)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    operator fun get(i: Int): Int = data[i]
}
