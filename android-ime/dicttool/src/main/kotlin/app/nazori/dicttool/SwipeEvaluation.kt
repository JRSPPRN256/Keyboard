package app.nazori.dicttool

import app.nazori.engine.EnDictionary
import app.nazori.engine.EngineData
import app.nazori.engine.Grammar
import app.nazori.engine.KeyLayout
import app.nazori.engine.Lang
import app.nazori.engine.LetterTrie
import app.nazori.engine.SwipeDecoder
import app.nazori.engine.SwipeWeights
import java.util.Random
import java.util.stream.IntStream
import kotlin.math.exp

/** How often the traced word comes first, over simulated traces of words drawn by frequency. */
class SwipeEvaluation(private val data: EngineData) {
    class Target(val letters: String, val text: String, val lang: Lang)

    class Score(val cases: Int, val first: Double, val top3: Double, val top5: Double, val milliseconds: Double, val slowest: Double)

    fun run(count: Int) {
        val targets = targets(Lang.JA, count, 1) + targets(Lang.EN, count, 2)
        println("| 配列 | ばらつき | 言語 | 1位 | 3位以内 | 5位以内 | 平均ms | 最大ms |")
        println("|---|---|---|---|---|---|---|---|")
        for (layout in listOf(KeyLayout.SWIPE, KeyLayout.QWERTY)) for (spread in listOf(0.15f, 0.25f, 0.35f)) for (lang in listOf(Lang.JA, Lang.EN)) {
            val s = score(layout, spread, targets.filter { it.lang == lang })
            println("| ${layout.name} | $spread | $lang | %.1f%% | %.1f%% | %.1f%% | %.1f | %.1f |".format(s.first * 100, s.top3 * 100, s.top5 * 100, s.milliseconds, s.slowest))
        }
    }

    fun score(layout: KeyLayout, spread: Float, targets: List<Target>, weights: SwipeWeights = SwipeWeights()): Score {
        val keys = layout.geometry(108f, 150f)
        val ranks = IntArray(targets.size)
        val times = LongArray(targets.size)
        IntStream.range(0, targets.size).parallel().forEach { i ->
            val t = targets[i]
            val decoder = decoder(weights)
            val trace = SwipeSimulator(keys, spread, 1000L + i).draw(t.letters)
            val start = System.nanoTime()
            // The language of the sentence so far is not given: this is the hardest case.
            val guesses = decoder.decode(trace.x, trace.y, trace.x.size, keys)
            times[i] = System.nanoTime() - start
            val rank = guesses.indexOfFirst { it.text.equals(t.text, ignoreCase = true) }
            ranks[i] = if (rank < 0) 99 else rank
        }
        val n = targets.size.toDouble()
        return Score(targets.size, ranks.count { it == 0 } / n, ranks.count { it < 3 } / n, ranks.count { it < 5 } / n, times.average() / 1e6, times.max() / 1e6)
    }

    private fun decoder(weights: SwipeWeights) = SwipeDecoder(
        Grammar(data.grammar), listOf(LetterTrie(data.traceJapanese)), LetterTrie(data.traceFunctional), listOf(LetterTrie(data.traceEnglish)), weights,
    )

    /** Words of three letters or more, drawn in proportion to how common they are. */
    fun targets(lang: Lang, count: Int, seed: Long): List<Target> {
        val trie = LetterTrie(if (lang == Lang.JA) data.traceJapanese else data.traceEnglish)
        val letters = ArrayList<String>()
        val words = ArrayList<Int>()
        val cumulative = ArrayList<Double>()
        var total = 0.0
        val path = StringBuilder()
        fun walk(node: Int) {
            if (path.length >= 3) for (w in trie.wordStart(node) until trie.wordStart(node + 1)) {
                total += exp(-trie.cost(w) / 500.0)
                letters.add(path.toString()); words.add(w); cumulative.add(total)
            }
            for (c in trie.firstChild(node) until trie.firstChild(node + 1)) {
                path.append('a' + trie.letter(c)); walk(c); path.setLength(path.length - 1)
            }
        }
        walk(0)
        val random = Random(seed)
        return List(count) {
            val at = random.nextDouble() * total
            var i = cumulative.binarySearch(at)
            if (i < 0) i = -i - 1
            Target(EnDictionary.mergeRuns(letters[i]), trie.text(words[i]), lang)
        }
    }
}
