package app.nazori.dicttool

import app.nazori.engine.EnDictionary
import app.nazori.engine.EngineData
import app.nazori.engine.Grammar
import app.nazori.engine.Kana
import app.nazori.engine.KeyLayout
import app.nazori.engine.LetterTrie
import app.nazori.engine.Romaji
import app.nazori.engine.SwipeDecoder
import app.nazori.engine.SwipeGuess
import app.nazori.engine.SwipeWeights
import java.io.File
import java.util.Random
import java.util.stream.IntStream
import kotlin.math.exp

/** How often the traced word comes first, over simulated traces of words drawn by frequency. */
class SwipeEvaluation(private val data: EngineData) {
    enum class Kind(val title: String) { WORD("日本語の単語"), PHRASE("日本語の単語＋助詞など"), ENGLISH("英単語"), CORPUS("例文の日本語の文節") }

    class Target(val letters: String, val text: String, val kind: Kind)

    class Result(val target: Target, val rank: Int, val guesses: List<SwipeGuess>, val milliseconds: Double)

    class Score(val results: List<Result>) {
        fun within(n: Int): Double = results.count { it.rank < n } / results.size.toDouble()
        val mean = results.map { it.milliseconds }.average()
        val slowest = results.maxOf { it.milliseconds }
    }

    fun run(count: Int, seed: Long, misses: Boolean, corpus: File?) {
        val targets = Kind.entries.filter { it != Kind.CORPUS }.associateWith { targets(it, count, seed) } +
            if (corpus == null) emptyMap() else mapOf(Kind.CORPUS to phrases(corpus, count, seed))
        println("| 配列 | ばらつき | 種類 | 1位 | 3位以内 | 5位以内 |")
        println("|---|---|---|---|---|---|")
        for (layout in listOf(KeyLayout.SWIPE, KeyLayout.QWERTY)) for (spread in listOf(0.15f, 0.25f, 0.35f)) for ((kind, list) in targets) {
            val s = score(layout, spread, list)
            println("| ${layout.name} | $spread | ${kind.title} | %.1f%% | %.1f%% | %.1f%% |".format(s.within(1) * 100, s.within(3) * 100, s.within(5) * 100))
            if (misses && layout == KeyLayout.SWIPE && spread == 0.25f) for (r in s.results) if (r.rank > 0) {
                println("  ${r.target.text} (${r.target.letters}) ${r.rank}: " + r.guesses.take(6).joinToString(" ") { "${it.text}=%.1f/%.1f".format(it.score, it.shape) })
            }
        }
        // One at a time, after the runs above have warmed up the code.
        val one = score(KeyLayout.SWIPE, 0.25f, targets.values.flatten(), parallel = false)
        println("1筆あたり（1スレッド）: 平均 %.1f ms，最大 %.1f ms".format(one.mean, one.slowest))
    }

    /** The guesses for a trace that goes right through the keys of [letters]. */
    fun exact(letters: String): List<SwipeGuess> {
        val keys = KeyLayout.SWIPE.geometry(108f, 150f)
        val trace = SwipeSimulator(keys, 0f, 1).draw(EnDictionary.mergeRuns(letters))
        return decoder(SwipeWeights()).decode(trace.x, trace.y, trace.x.size, keys)
    }

    fun show(letters: List<String>) {
        for (l in letters) println("$l: " + exact(l).joinToString(" ") { "${it.text}=%.1f/%.1f".format(it.score, it.shape) })
    }

    fun score(layout: KeyLayout, spread: Float, targets: List<Target>, weights: SwipeWeights = SwipeWeights(), parallel: Boolean = true): Score {
        val keys = layout.geometry(108f, 150f)
        val results = arrayOfNulls<Result>(targets.size)
        val range = IntStream.range(0, targets.size)
        (if (parallel) range.parallel() else range).forEach { i ->
            val t = targets[i]
            val trace = SwipeSimulator(keys, spread, 1000L + i).draw(t.letters)
            val start = System.nanoTime()
            // The language of the sentence so far is not given: this is the hardest case.
            val guesses = decoder(weights).decode(trace.x, trace.y, trace.x.size, keys)
            val time = (System.nanoTime() - start) / 1e6
            val rank = guesses.indexOfFirst { it.text.equals(t.text, ignoreCase = true) }
            results[i] = Result(t, if (rank < 0) 99 else rank, guesses, time)
        }
        return Score(results.map { it!! })
    }

    private fun decoder(weights: SwipeWeights) = SwipeDecoder(
        Grammar(data.grammar), listOf(LetterTrie(data.traceJapanese)), LetterTrie(data.traceFunctional), listOf(LetterTrie(data.traceEnglish)), weights,
    )

    private class Word(val letters: String, val text: String, val lid: Int, val rid: Int, val cost: Int)

    private fun words(trie: LetterTrie): List<Word> {
        val out = ArrayList<Word>()
        val path = StringBuilder()
        fun walk(node: Int) {
            for (w in trie.wordStart(node) until trie.wordStart(node + 1)) out.add(Word(path.toString(), trie.text(w), trie.lid(w), trie.rid(w), trie.cost(w)))
            for (c in trie.firstChild(node) until trie.firstChild(node + 1)) {
                path.append('a' + trie.letter(c)); walk(c); path.setLength(path.length - 1)
            }
        }
        walk(0)
        return out
    }

    private fun draw(random: Random, words: List<Word>, cost: (Word) -> Int): Word {
        val sums = DoubleArray(words.size)
        var total = 0.0
        for ((i, w) in words.withIndex()) { total += exp(-cost(w) / 500.0); sums[i] = total }
        val at = sums.binarySearch(random.nextDouble() * total)
        return words[(if (at < 0) -at - 1 else at).coerceAtMost(words.size - 1)]
    }

    /** Phrases as they are written in a corpus: the readings in its `ja_*.tsv` files have a space between them. */
    fun phrases(corpus: File, count: Int, seed: Long): List<Target> =
        corpus.listFiles().orEmpty().filter { it.name.startsWith("ja_") }.sortedBy { it.name }
            .flatMap { f -> f.readLines().flatMap { it.substringAfter('\t', "").split(Regex("[ 、。？！，．]+")) } }
            .filter { p -> p.isNotEmpty() && p.all { Kana.isKana(it) } }.distinct()
            .mapNotNull { p -> Romaji.traceVariants(p).firstOrNull()?.takeIf { it.length >= 3 }?.let { Target(it, p, Kind.CORPUS) } }
            .shuffled(Random(seed)).take(count)

    /** Words of three letters or more, drawn in proportion to how common they are. A phrase gets an ending that fits it. */
    fun targets(kind: Kind, count: Int, seed: Long): List<Target> {
        val grammar = Grammar(data.grammar)
        val all = words(LetterTrie(if (kind == Kind.ENGLISH) data.traceEnglish else data.traceJapanese)).filter { it.letters.length >= 3 }
        val random = Random(seed * 10 + kind.ordinal)
        val first = List(count) { draw(random, all) { it.cost } }
        if (kind != Kind.PHRASE) return first.map { Target(EnDictionary.mergeRuns(it.letters), it.text, kind) }
        val endings = words(LetterTrie(data.traceFunctional))
        return first.map { w ->
            val e = draw(random, endings) { grammar.cost(w.rid, it.lid) + it.cost + grammar.cost(it.rid, 0) }
            Target(EnDictionary.mergeRuns(w.letters + e.letters.reversed()), w.text + e.text, kind)
        }
    }
}
