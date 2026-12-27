package app.nazori.engine

import java.util.PriorityQueue
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One guess at what a trace means. [text] is a reading for Japanese and a word for English. Lower [score] is better. */
class SwipeGuess(val lang: Lang, val text: String, val score: Float, val shape: Float)

class SwipeWeights(
    /** Spread of the finger around a key it aims at, in key widths. */
    val keySigma: Float = 0.5f,
    val endSigma: Float = 0.45f,
    /** Spread of the trace around the straight line between two keys. */
    val lineSigma: Float = 0.35f,
    val lineWeight: Float = 0.22f,
    val lineCap: Float = 7f,
    /** How much the trace length may differ from the word's own path. */
    val lengthSigma: Float = 0.4f,
    val lengthSlack: Float = 0.08f,
    /** Weight of the word costs against the shape. */
    val language: Float = 0.5f,
    val otherLanguage: Float = 2f,
    val englishAtStart: Float = 0.5f,
)

/**
 * Matches a trace against every word in a letter trie.
 *
 * The points of the trace are read one by one. Every trie node that could still be right has a token with
 * the lowest cost of having drawn its letters. After each point, tokens that are much worse than the best
 * one at that point are dropped, so the work depends on the length of the trace and not on the dictionary.
 *
 * Particles and endings after a Japanese word are matched from the end of the trace backwards, once.
 * A word is then joined with every ending at the point where they meet.
 */
class SwipeDecoder(
    private val grammar: Grammar,
    private val japanese: List<LetterTrie>,
    /** Particles, auxiliary verbs and suffixes. Their letters are stored last to first. */
    private val endings: LetterTrie?,
    private val english: List<LetterTrie>,
    private val weights: SwipeWeights = SwipeWeights(),
) {
    fun decode(
        xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry,
        context: Lang = Lang.OTHER, leftRid: Int = 0, max: Int = 12,
        bonus: (Lang, String) -> Float = { _, _ -> 0f },
    ): List<SwipeGuess> {
        if (count < 2) return emptyList()
        // A trace through the comma key below the letters means the long vowel mark:
        // those points are taken out of the shape, and where they fell along the trace
        // decides which syllable the mark follows.
        val marks = longVowelMarks(xs, ys, count, keys)
        val kept = if (marks.isEmpty()) null else keptPoints(xs, ys, count, keys)
        val useXs = kept?.first ?: xs
        val useYs = kept?.second ?: ys
        val useCount = kept?.first?.size ?: count
        if (useCount < 2) {
            return if (marks.isEmpty()) emptyList()
            else listOf(SwipeGuess(Lang.JA, "ー".repeat(marks.size), 0f, 0f))
        }
        val trace = Trace.of(useXs, useYs, useCount, keys)
        if (trace.size < 2) return emptyList()
        // The detour to the comma key stretches the trace and bends it off the
        // lines between letters, so those two costs are loosened when it was visited.
        val w = if (marks.isEmpty()) weights else SwipeWeights(
            keySigma = 0.6f, endSigma = weights.endSigma,
            lineSigma = weights.lineSigma, lineWeight = 0.05f, lineCap = weights.lineCap,
            lengthSigma = 1.2f, lengthSlack = 0.3f,
            language = weights.language, otherLanguage = weights.otherLanguage,
            englishAtStart = weights.englishAtStart,
        )
        var guesses = Search(trace, context, leftRid, w, marks.isNotEmpty()).run()
            .map { SwipeGuess(it.lang, it.text, it.score - bonus(it.lang, it.text), it.shape) }
        if (marks.isNotEmpty()) guesses = applyLongVowels(guesses, marks)
        return guesses.sortedBy { it.score }.take(max)
    }

    /** Whether a point is on the comma key: its rectangle, a little widened sideways. */
    private fun onLongVowelKey(x: Float, y: Float, keys: KeyGeometry): Boolean {
        if (keys.longVowelX.isNaN() || keys.longVowelY.isNaN()) return false
        return kotlin.math.abs(x - keys.longVowelX) < keys.unit * 0.55f &&
            y > keys.longVowelY - keys.unit * 0.55f
    }

    /**
     * Where the trace went through the comma key, as fractions of its length, one per visit.
     * A visit must reach near the centre of the key, so brushing the bottom row does not count.
     */
    private fun longVowelMarks(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry): List<Float> {
        if (keys.longVowelX.isNaN()) return emptyList()
        val along = FloatArray(count)
        for (i in 1 until count) along[i] = along[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        val total = along[count - 1]
        if (total <= 0f) return emptyList()
        val marks = ArrayList<Float>()
        var i = 0
        while (i < count) {
            if (!onLongVowelKey(xs[i], ys[i], keys)) { i++; continue }
            var j = i
            var nearest = i
            var nearestDistance = Float.MAX_VALUE
            while (j < count && onLongVowelKey(xs[j], ys[j], keys)) {
                val d = hypot(xs[j] - keys.longVowelX, ys[j] - keys.longVowelY)
                if (d < nearestDistance) { nearestDistance = d; nearest = j }
                j++
            }
            if (nearestDistance < keys.unit * 0.45f) marks.add(along[nearest] / total)
            i = j
        }
        return marks
    }

    /** The trace with the points on the comma key removed, so the detour does not bend the shape. */
    private fun keptPoints(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry): Pair<FloatArray, FloatArray> {
        val x = ArrayList<Float>()
        val y = ArrayList<Float>()
        for (i in 0 until count) if (!onLongVowelKey(xs[i], ys[i], keys)) { x.add(xs[i]); y.add(ys[i]) }
        return x.toFloatArray() to y.toFloatArray()
    }

    /**
     * Scores guesses against the long vowel marks the finger made. A reading whose marks fall
     * after the same syllables is preferred, one without them is pushed down, and a reading
     * with the marks inserted where the finger went is offered even if no word has them there.
     */
    private fun applyLongVowels(guesses: List<SwipeGuess>, marks: List<Float>): List<SwipeGuess> {
        val out = ArrayList<SwipeGuess>()
        for (g in guesses) {
            if (g.lang != Lang.JA) {
                out.add(SwipeGuess(g.lang, g.text, g.score + 3f * marks.size, g.shape))
                continue
            }
            val syllables = syllableEnds(g.text)
            if (syllables.isEmpty()) { out.add(g); continue }
            val wanted = marks.map { (it * syllables.size).toInt().coerceIn(0, syllables.size - 1) + 1 }
            val present = longVowelAfter(g.text)
            var score = g.score
            for (w in wanted) score += if (w in present) -2.5f else 2.5f
            for (p in present) if (p !in wanted) score += 1f
            out.add(SwipeGuess(g.lang, g.text, score, g.shape))
            val missing = wanted.filter { it !in present }.distinct()
            if (missing.isNotEmpty()) {
                val text = StringBuilder(g.text)
                for (w in missing.sortedDescending()) text.insert(syllables[w - 1], 'ー')
                out.add(SwipeGuess(g.lang, text.toString(), g.score + 0.5f, g.shape))
            }
        }
        val best = HashMap<String, SwipeGuess>()
        for (g in out) {
            val old = best[g.text]
            if (old == null || g.score < old.score) best[g.text] = g
        }
        return best.values.toList()
    }

    /** End index of each syllable of a kana reading; small kana and the long vowel mark stay with theirs. */
    private fun syllableEnds(reading: String): List<Int> {
        val ends = ArrayList<Int>()
        for ((i, c) in reading.withIndex()) {
            if (c in "ぁぃぅぇぉゃゅょゎー") {
                if (ends.isNotEmpty()) ends[ends.lastIndex] = i + 1
            } else if (Kana.isKana(c)) ends.add(i + 1)
            else return emptyList()
        }
        return ends
    }

    /** Syllable numbers (from 1) that a long vowel mark follows in [reading]. */
    private fun longVowelAfter(reading: String): List<Int> {
        val out = ArrayList<Int>()
        var syllable = 0
        for (c in reading) {
            when {
                c == 'ー' -> if (syllable > 0) out.add(syllable)
                c in "ぁぃぅぇぉゃゅょゎ" -> Unit
                Kana.isKana(c) -> syllable++
            }
        }
        return out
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

    /** A run of particles and endings that fits the end of the trace. */
    private class Ending(
        val key: Int,
        /** Cost of drawing it to the end of the trace, from being at its first key at each point. */
        val row: FloatArray,
        val lid: Int, val language: Float, val text: String, val path: Float,
    ) {
        val least = row.min() + language
        /** The same, from being at the last key of the word before it. Filled when it is needed. */
        val after = arrayOfNulls<FloatArray>(26)
    }

    private inner class Search(
        val trace: Trace, val context: Lang, val leftRid: Int,
        private val w: SwipeWeights = weights,
        /** The trace visited the comma key, so it may end away from the last letter. */
        private val endAnywhere: Boolean = false,
    ) {
        private val size = trace.size
        private val best = HashMap<String, SwipeGuess>()
        private var bestScore = INFINITE
        private var runs = emptyList<Ending>()

        /** For the last key of a word and a point: the lowest cost any ending can add. */
        private val leastAfter = arrayOfNulls<FloatArray>(26)

        fun run(): List<SwipeGuess> {
            val ja = if (context == Lang.EN) w.otherLanguage else 0f
            val en = when (context) { Lang.JA -> w.otherLanguage; Lang.EN -> 0f; Lang.OTHER -> w.englishAtStart }
            if (endings != null && japanese.isNotEmpty()) runs = Endings(endings).find()
            // Both languages are searched together, so that they are dropped against each other.
            Tokens(japanese.map { Source(it, Lang.JA, ja) } + english.map { Source(it, Lang.EN, en) }).run()
            return best.values.filter { it.score <= bestScore + MARGIN }
        }

        private fun language(cost: Int): Float = w.language * cost / NAT

        /** Cost of a trace that is longer or shorter than the path between the keys. */
        private fun lengthCost(path: Float): Float {
            val off = (trace.length - path) / (w.lengthSigma + w.lengthSlack * path)
            return off * off / 2
        }

        private fun offer(lang: Lang, text: String, score: Float, shape: Float) {
            val old = best[text]
            if (old == null || old.score > score) best[text] = SwipeGuess(lang, text, score, shape)
            if (score < bestScore) bestScore = score
        }

        /** The words of one trie, and the cost of their language here. */
        private inner class Source(val trie: LetterTrie, val lang: Lang, val prior: Float)

        private inner class Tokens(private val sources: List<Source>) {
            private var count = 0
            private var node = IntArray(4096)
            private var source = ByteArray(4096)
            private var key = ByteArray(4096)
            private var parent = IntArray(4096)
            private var opened = BooleanArray(4096)
            private var path = FloatArray(4096)
            /** Lowest language cost of any word from here, with what a trace too short for the path costs. */
            private var ahead = FloatArray(4096)
            /** Lowest cost of having left the parent's key, less the line cost up to there. */
            private var left = FloatArray(4096)
            /** Cost of being at the key at the current point. */
            private var at = FloatArray(4096)

            private fun add(n: Int, s: Int, k: Int, p: Int, length: Float): Int {
                if (count == node.size) {
                    val to = count * 2
                    node = node.copyOf(to); source = source.copyOf(to); key = key.copyOf(to); parent = parent.copyOf(to)
                    opened = opened.copyOf(to); path = path.copyOf(to); ahead = ahead.copyOf(to); left = left.copyOf(to); at = at.copyOf(to)
                }
                val i = count++
                val src = sources[s]
                node[i] = n; source[i] = s.toByte(); key[i] = k.toByte(); parent[i] = p; opened[i] = false
                path[i] = length
                ahead[i] = src.prior + language(src.trie.minCost(n)) + if (length > trace.length) lengthCost(length) else 0f
                left[i] = INFINITE
                at[i] = INFINITE
                return i
            }

            private fun open(i: Int) {
                opened[i] = true
                val s = source[i].toInt()
                val trie = sources[s].trie
                val from = key[i].toInt()
                for (c in trie.firstChild(node[i]) until trie.firstChild(node[i] + 1)) {
                    val k = trie.letter(c)
                    if (!trace.keyX[k].isNaN()) add(c, s, k, i, path[i] + trace.keyDistance[from * 26 + k])
                }
            }

            fun run() {
                for ((s, src) in sources.withIndex()) for (c in src.trie.firstChild(0) until src.trie.firstChild(1)) {
                    val k = src.trie.letter(c)
                    if (!trace.keyX[k].isNaN()) add(c, s, k, -1, 0f)
                }
                var lowest = INFINITE
                for (i in 0 until count) {
                    at[i] = trace.hit(key[i].toInt(), w)[0]
                    lowest = min(lowest, at[i] + ahead[i])
                }
                for (t in 0 until size) {
                    val limit = min(lowest + BEAM, bestScore + MARGIN)
                    lowest = INFINITE
                    var i = 0
                    // Children come after their parents, and new ones are added at the end.
                    while (i < count) {
                        val p = parent[i]
                        val k = key[i].toInt()
                        if (p < 0) {
                            if (t > 0) at[i] = INFINITE
                        } else {
                            val from = at[p]
                            if (from >= INFINITE && left[i] >= INFINITE) { at[i] = INFINITE; i++; continue }
                            val line = trace.line(key[p].toInt(), k, w)
                            // Two neighbouring keys can share one point when the trace is short.
                            at[i] = min(left[i] + line[t], from) + trace.hit(k, w)[t]
                            left[i] = min(left[i], from - line[t + 1])
                            val moving = left[i] + line[t + 1] + ahead[i]
                            if (moving > limit) left[i] = INFINITE else if (moving < lowest) lowest = moving
                        }
                        val here = at[i] + ahead[i]
                        if (here > limit) at[i] = INFINITE
                        else {
                            if (here < lowest) lowest = here
                            words(i, t)
                            if (!opened[i]) open(i)
                        }
                        i++
                    }
                }
            }

            private fun words(i: Int, t: Int) {
                val src = sources[source[i].toInt()]
                val trie = src.trie
                val first = trie.wordStart(node[i])
                val last = min(trie.wordStart(node[i] + 1), first + MAX_WORDS)
                if (first == last) return
                val drawn = at[i]
                val k = key[i].toInt()
                val after = if (src.lang == Lang.JA && runs.isNotEmpty()) leastAfter(k)[t] else INFINITE
                val whole = when {
                    t == size - 1 -> drawn + lengthCost(path[i])
                    endAnywhere -> drawn + lengthCost(path[i]) + (size - 1 - t) * 0.15f
                    else -> INFINITE
                }
                if (min(whole, drawn + after) + ahead[i] > bestScore + MARGIN) return
                for (w in first until last) {
                    val rid = trie.rid(w)
                    val base = src.prior + language(trie.cost(w) + grammar.cost(leftRid, trie.lid(w)))
                    var text: String? = null
                    if (whole < INFINITE) {
                        val total = whole + base + language(grammar.cost(rid, 0))
                        if (total <= bestScore + MARGIN) {
                            text = trie.text(w)
                            offer(src.lang, text, total, whole)
                        }
                    }
                    if (drawn + base + after > bestScore + MARGIN) continue
                    for (e in runs) {
                        val shape = drawn + e.after(k)[t]
                        val soFar = shape + base + e.language
                        if (soFar > bestScore + MARGIN) continue
                        val length = lengthCost(path[i] + trace.keyDistance[k * 26 + e.key] + e.path)
                        val total = soFar + language(grammar.cost(rid, e.lid)) + length
                        if (total > bestScore + MARGIN) continue
                        if (text == null) text = trie.text(w)
                        offer(src.lang, text + e.text, total, shape + length)
                    }
                }
            }
        }

        private fun leastAfter(k: Int): FloatArray = leastAfter[k] ?: FloatArray(size) { t ->
            var least = INFINITE
            for (e in runs) least = min(least, e.after(k)[t] + e.language)
            least
        }.also { leastAfter[k] = it }

        /** A run of particles and endings that fits the end of the trace. */
        private inner class Ending(
            val key: Int,
            /** Cost of drawing it to the end of the trace, from being at its first key at each point. */
            val row: FloatArray,
            val lid: Int, val language: Float, val text: String, val path: Float,
            val letters: Int, val chain: Int,
            /** Cost against what an ending of this length may cost. Lower is better. */
            val rank: Float,
        ) {
            private val after = arrayOfNulls<FloatArray>(26)

            /** The same, from being at the last key [k] of the word before it. */
            fun after(k: Int): FloatArray = after[k] ?: FloatArray(size).also {
                if (k == key) {
                    // The same key ends the word and starts the ending: the finger does not move.
                    val hit = trace.hit(k, w)
                    for (t in 0 until size) it[t] = row[t] - hit[t]
                } else stepBack(row, it, k, key, hits = false)
                after[k] = it
            }
        }

        /** Fills [into] with the cost from being at key [a], when [from] is that from key [b]. Returns its lowest value. */
        private fun stepBack(from: FloatArray, into: FloatArray, a: Int, b: Int, hits: Boolean): Float {
            val hit = trace.hit(a, w)
            val line = trace.line(a, b, w)
            var arrive = INFINITE
            var lowest = INFINITE
            for (t in size - 1 downTo 0) {
                val v = min(arrive - line[t + 1], from[t]) + if (hits) hit[t] else 0f
                into[t] = v
                if (v < lowest) lowest = v
                val leave = from[t] + line[t]
                if (leave < arrive) arrive = leave
            }
            return lowest
        }

        /** Walks the endings backwards from the end of the trace, and then what can come before them. */
        private inner class Endings(private val trie: LetterTrie) {
            private val found = ArrayList<Ending>()
            private val open = PriorityQueue<Ending>(compareBy { it.rank })
            private val back = Array(MAX_ENDING_LETTERS + 1) { FloatArray(size) }

            fun find(): List<Ending> {
                walk(null)
                // The best endings are extended first, so that a long trace takes no more time than this allows.
                var left = MAX_EXTENDED
                while (left-- > 0) walk(open.poll() ?: break)
                return found.sortedBy { it.rank }.take(MAX_ENDINGS)
            }

            private fun walk(next: Ending?) {
                val soFar = next?.language ?: 0f
                val letters = next?.letters ?: 0
                val chain = (next?.chain ?: 0) + 1

                fun visit(node: Int, depth: Int, key: Int, path: Float, lowest: Float) {
                    // A longer ending has more letters to be off by.
                    val limit = ENDING_LIMIT + ENDING_LETTER * (letters + depth)
                    if (lowest + soFar + language(trie.minCost(node)) > limit) return
                    var row: FloatArray? = null
                    for (w in trie.wordStart(node) until trie.wordStart(node + 1)) {
                        val all = soFar + language(trie.cost(w) + grammar.cost(trie.rid(w), next?.lid ?: 0))
                        if (lowest + all > limit) continue
                        if (row == null) row = back[depth].copyOf()
                        val e = Ending(key, row, trie.lid(w), all, trie.text(w) + (next?.text ?: ""), path, letters + depth, chain, lowest + all - limit)
                        found.add(e)
                        if (chain < MAX_CHAIN) open.add(e)
                    }
                    if (depth >= MAX_ENDING_LETTERS) return
                    for (c in trie.firstChild(node) until trie.firstChild(node + 1)) {
                        val before = trie.letter(c)
                        if (trace.keyX[before].isNaN()) continue
                        val low = stepBack(back[depth], back[depth + 1], before, key, hits = true)
                        visit(c, depth + 1, before, path + trace.keyDistance[before * 26 + key], low)
                    }
                }
                for (c in trie.firstChild(0) until trie.firstChild(1)) {
                    val key = trie.letter(c)
                    if (trace.keyX[key].isNaN()) continue
                    if (next == null) {
                        back[1].fill(INFINITE)
                        back[1][size - 1] = trace.hit(key, w)[size - 1]
                        visit(c, 1, key, 0f, back[1][size - 1])
                    } else if (key == next.key) {
                        next.row.copyInto(back[1])
                        visit(c, 1, key, next.path, back[1].min())
                    } else {
                        val low = stepBack(next.row, back[1], key, next.key, hits = true)
                        visit(c, 1, key, next.path + trace.keyDistance[key * 26 + next.key], low)
                    }
                }
            }
        }
    }

    companion object {
        private const val NAT = 500f
        private const val INFINITE = 1e9f

        /** A token this much worse than the best one at the same point is dropped. */
        private const val BEAM = 11f

        /** Guesses this much worse than the best one are still offered. */
        private const val MARGIN = 5f

        /** Endings that cost more than this, and a little for each letter, are not tried. */
        private const val ENDING_LIMIT = 6f
        private const val ENDING_LETTER = 0.3f
        private const val MAX_ENDINGS = 500
        private const val MAX_EXTENDED = 150
        private const val MAX_CHAIN = 5
        private const val MAX_WORDS = 4
        private const val MAX_ENDING_LETTERS = 14
    }
}
