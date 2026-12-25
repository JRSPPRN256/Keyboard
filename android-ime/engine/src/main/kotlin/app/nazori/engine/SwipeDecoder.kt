package app.nazori.engine

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One guess at what a trace means. [text] is a reading for Japanese and a word for English. Lower [score] is better. */
class SwipeGuess(val lang: Lang, val text: String, val score: Float, val shape: Float)

class SwipeWeights(
    /** Spread of the finger around a key it aims at, in key widths. */
    val keySigma: Float = 0.5f,
    val endSigma: Float = 0.6f,
    /** Spread of the trace around the straight line between two keys. */
    val lineSigma: Float = 0.45f,
    val lineWeight: Float = 0.3f,
    val lineCap: Float = 4f,
    /** How much the trace length may differ from the word's own path. */
    val lengthSigma: Float = 0.6f,
    val lengthSlack: Float = 0.12f,
    /** Weight of the word costs against the shape. */
    val language: Float = 0.8f,
    val otherLanguage: Float = 2f,
    val englishAtStart: Float = 0.5f,
)

/**
 * Matches a trace against every word in a letter trie.
 *
 * For each trie node it keeps, for every point of the trace, the lowest cost of having drawn the letters
 * so far and being at that node's key at that point. Going to a child needs one pass over the points,
 * and a branch ends when even its cheapest point is worse than the limit.
 */
class SwipeDecoder(
    private val grammar: Grammar,
    private val japanese: List<LetterTrie>,
    /** Particles, auxiliary verbs and suffixes, which can follow a Japanese word in the same trace. */
    private val functional: LetterTrie?,
    private val english: List<LetterTrie>,
    private val weights: SwipeWeights = SwipeWeights(),
) {
    fun decode(
        xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry,
        context: Lang = Lang.OTHER, leftRid: Int = 0, max: Int = 12,
        bonus: (Lang, String) -> Float = { _, _ -> 0f },
    ): List<SwipeGuess> {
        if (count < 2) return emptyList()
        val trace = Trace.of(xs, ys, count, keys)
        if (trace.size < 2) return emptyList()
        var found: Search
        var limit = FIRST_LIMIT
        while (true) {
            found = Search(trace, limit, context, leftRid, max * 3)
            found.run()
            // Every word whose shape cost is under the limit has been seen, so these are the best ones.
            if (found.count >= max || limit >= LAST_LIMIT) break
            limit *= 2
        }
        return found.guesses()
            .map { SwipeGuess(it.lang, it.text, it.score - bonus(it.lang, it.text), it.shape) }
            .sortedBy { it.score }.take(max)
    }

    /** The trace as evenly spaced points, with the cost tables that depend only on the trace and the keys. */
    private class Trace(val x: FloatArray, val y: FloatArray, val length: Float, val keys: KeyGeometry) {
        val size = x.size
        val keyX = FloatArray(26) { keys.x[it] / keys.unit }
        val keyY = FloatArray(26) { keys.y[it] / keys.unit }
        val keyDistance = FloatArray(26 * 26) { hypot(keyX[it / 26] - keyX[it % 26], keyY[it / 26] - keyY[it % 26]) }
        private val hits = arrayOfNulls<FloatArray>(26)
        private val lines = arrayOfNulls<FloatArray>(26 * 26)

        fun hit(key: Int, w: SwipeWeights): FloatArray = hits[key] ?: FloatArray(size) { t ->
            val dx = x[t] - keyX[key]
            val dy = y[t] - keyY[key]
            val s = if (t == 0 || t == size - 1) w.endSigma else w.keySigma
            (dx * dx + dy * dy) / (2 * s * s)
        }.also { hits[key] = it }

        /** Running total: entry t is the cost of points 0 until t for lying off the line from [a] to [b]. */
        fun line(a: Int, b: Int, w: SwipeWeights): FloatArray = lines[a * 26 + b] ?: FloatArray(size + 1).also { sum ->
            val vx = keyX[b] - keyX[a]
            val vy = keyY[b] - keyY[a]
            val len2 = max(vx * vx + vy * vy, 1e-6f)
            for (t in 0 until size) {
                val px = x[t] - keyX[a]
                val py = y[t] - keyY[a]
                val u = min(1f, max(0f, (px * vx + py * vy) / len2))
                val dx = px - u * vx
                val dy = py - u * vy
                val c = (dx * dx + dy * dy) / (2 * w.lineSigma * w.lineSigma)
                sum[t + 1] = sum[t] + w.lineWeight * min(c, w.lineCap)
            }
            lines[a * 26 + b] = sum
        }

        companion object {
            private const val SPACING = 0.3f
            private const val MAX_POINTS = 96

            fun of(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry): Trace {
                val along = FloatArray(count)
                for (i in 1 until count) along[i] = along[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]) / keys.unit
                val length = along[count - 1]
                val n = min(MAX_POINTS, max(2, ceil(length / SPACING).toInt() + 1))
                val x = FloatArray(n)
                val y = FloatArray(n)
                var j = 0
                for (i in 0 until n) {
                    val at = length * i / (n - 1)
                    while (j < count - 2 && along[j + 1] < at) j++
                    val step = along[j + 1] - along[j]
                    val u = if (step > 0) min(1f, max(0f, (at - along[j]) / step)) else 0f
                    x[i] = (xs[j] + u * (xs[j + 1] - xs[j])) / keys.unit
                    y[i] = (ys[j] + u * (ys[j + 1] - ys[j])) / keys.unit
                }
                return Trace(x, y, length, keys)
            }
        }
    }

    private inner class Search(
        val trace: Trace, val limit: Float, val context: Lang, val leftRid: Int, val keep: Int,
    ) {
        private val size = trace.size
        private val rows = Array(MAX_DEPTH + 1) { FloatArray(size) }
        private val best = HashMap<String, SwipeGuess>()
        private val texts = arrayOfNulls<String>(MAX_CHAIN + 1)
        val count: Int get() = best.size

        fun guesses(): Collection<SwipeGuess> = best.values

        fun run() {
            val w = weights
            val ja = if (context == Lang.EN) w.otherLanguage else 0f
            val en = when (context) { Lang.JA -> w.otherLanguage; Lang.EN -> 0f; Lang.OTHER -> w.englishAtStart }
            for (t in japanese) start(t, Lang.JA, ja)
            for (t in english) start(t, Lang.EN, en)
        }

        private fun start(trie: LetterTrie, lang: Lang, prior: Float) {
            for (c in trie.firstChild(0) until trie.firstChild(1)) {
                val key = trie.letter(c)
                if (trace.keyX[key].isNaN()) continue
                val row = rows[1]
                row.fill(INFINITE)
                row[0] = trace.hit(key, weights)[0]
                if (row[0] > limit) continue
                visit(trie, c, 1, key, 0f, lang, 0, prior, leftRid)
            }
        }

        /** Fills rows[depth + 1] for going from key [a] to key [b]. Returns its lowest value. */
        private fun step(depth: Int, a: Int, b: Int): Float {
            val from = rows[depth]
            val into = rows[depth + 1]
            val hit = trace.hit(b, weights)
            val line = trace.line(a, b, weights)
            var arrive = INFINITE
            var lowest = INFINITE
            for (t in 0 until size) {
                // Two neighbouring keys can share one point when the trace is short.
                val v = min(arrive + line[t], from[t]) + hit[t]
                into[t] = v
                if (v < lowest) lowest = v
                val leave = from[t] - line[t + 1]
                if (leave < arrive) arrive = leave
            }
            return lowest
        }

        private fun visit(
            trie: LetterTrie, node: Int, depth: Int, key: Int, path: Float,
            lang: Lang, chain: Int, prior: Float, rid: Int,
        ) {
            val first = trie.wordStart(node)
            val last = trie.wordStart(node + 1)
            if (first < last) words(trie, first, last, depth, key, path, lang, chain, prior, rid)
            if (depth >= MAX_DEPTH) return
            for (c in trie.firstChild(node) until trie.firstChild(node + 1)) {
                val next = trie.letter(c)
                if (trace.keyX[next].isNaN()) continue
                if (step(depth, key, next) > limit) continue
                visit(trie, c, depth + 1, next, path + trace.keyDistance[key * 26 + next], lang, chain, prior, rid)
            }
        }

        private fun words(
            trie: LetterTrie, first: Int, last: Int, depth: Int, key: Int, path: Float,
            lang: Lang, chain: Int, prior: Float, rid: Int,
        ) {
            val w = weights
            val sigma = w.lengthSigma + w.lengthSlack * path
            val off = (trace.length - path) / sigma
            val shape = rows[depth][size - 1] + off * off / 2
            var followed = 0
            for (i in first until min(last, first + MAX_WORDS)) {
                val lid = trie.lid(i)
                val wordRid = trie.rid(i)
                val sofar = prior + w.language * (trie.cost(i) + grammar.cost(rid, lid)) / NAT
                if (shape <= limit) {
                    texts[chain] = trie.text(i)
                    val end = w.language * grammar.cost(wordRid, 0) / NAT
                    offer(lang, chain, sofar + end + shape, shape)
                }
                if (lang == Lang.JA && functional != null && chain < MAX_CHAIN && followed < MAX_FOLLOWED && depth < MAX_DEPTH) {
                    followed++
                    texts[chain] = trie.text(i)
                    follow(functional, depth, key, path, chain + 1, sofar, wordRid)
                }
            }
        }

        private fun follow(trie: LetterTrie, depth: Int, key: Int, path: Float, chain: Int, prior: Float, rid: Int) {
            for (c in trie.firstChild(0) until trie.firstChild(1)) {
                val next = trie.letter(c)
                if (trace.keyX[next].isNaN()) continue
                if (next == key) {
                    // The same key ends one word and starts the next: the finger does not move.
                    rows[depth].copyInto(rows[depth + 1])
                } else if (step(depth, key, next) > limit) continue
                visit(trie, c, depth + 1, next, path + trace.keyDistance[key * 26 + next], Lang.JA, chain, prior, rid)
            }
        }

        private fun offer(lang: Lang, chain: Int, score: Float, shape: Float) {
            val text = if (chain == 0) texts[0]!! else buildString { for (i in 0..chain) append(texts[i]) }
            val old = best[text]
            if (old != null && old.score <= score) return
            best[text] = SwipeGuess(lang, text, score, shape)
            if (best.size > keep * 8) {
                val cut = best.values.map { it.score }.sorted()[keep]
                best.values.removeAll { it.score > cut }
            }
        }
    }

    companion object {
        private const val NAT = 500f
        private const val INFINITE = 1e9f
        private const val FIRST_LIMIT = 4f
        private const val LAST_LIMIT = 40f
        private const val MAX_DEPTH = 40
        private const val MAX_CHAIN = 4
        private const val MAX_WORDS = 4
        private const val MAX_FOLLOWED = 2
    }
}
