package app.nazori.dicttool

import app.nazori.engine.Candidate
import app.nazori.engine.ConverterInput
import app.nazori.engine.Engine
import app.nazori.engine.EngineData
import app.nazori.engine.KeyLayout
import app.nazori.engine.Lang
import app.nazori.engine.TraceContext
import app.nazori.engine.Romaji
import app.nazori.engine.Span
import app.nazori.engine.SpanKind
import app.nazori.engine.UserWord

/**
 * Shows where the words of a user dictionary come among the candidates when their reading is entered,
 * and how well they can be traced.
 */
class UserWordsEvaluation(private val data: EngineData, private val words: List<UserWord>) {
    fun run() {
        val without = Engine(data)
        val engine = Engine(data)
        val start = System.nanoTime()
        engine.configure(words, emptyList())
        val first = System.nanoTime()
        engine.configure(words, emptyList())
        System.err.println("%d words, set up in %d ms, again in %d ms".format(words.size, (first - start) / 1_000_000, (System.nanoTime() - first) / 1_000_000))
        val ranks = HashMap<Int, Int>()
        for (w in words) {
            val input = input(w.reading)
            val usual = without.convert(input)
            val rank = rank(engine, input, w)
            // Picking it once should be enough to have it first the next time.
            val picked = if (rank == 0) 0 else Engine(data).let { it.configure(words, emptyList()); it.record(Candidate(w.surface, w.reading, Lang.JA)); rank(it, input, w) }
            ranks.merge(minOf(rank, SHOWN), 1, Int::plus)
            println("${w.reading}\t${w.surface}\t${rank + 1}\t${picked + 1}\t${usual.surface}\t${usual.cost}\t${engine.convert(input).surface}")
        }
        System.err.println("position: " + ranks.toSortedMap().entries.joinToString { (r, n) -> (if (r == SHOWN) "later" else "${r + 1}") + " = $n" })

        val own = words.mapNotNull { w -> Romaji.traceVariants(w.reading).firstOrNull()?.takeIf { it.length >= 3 }?.let { Stroke(it, w.reading) } }.distinctBy { it.text }
        System.err.println("traces of these words: " + trace(engine, own))
        val swipe = SwipeEvaluation(data)
        for (kind in listOf(SwipeEvaluation.Kind.WORD, SwipeEvaluation.Kind.PHRASE, SwipeEvaluation.Kind.ENGLISH)) {
            val usual = swipe.targets(kind, 300, 21).map { Stroke(it.letters, it.text) }
            System.err.println("${kind.title}: without them ${trace(without, usual)}, with them ${trace(engine, usual)}")
        }
    }

    private class Stroke(val letters: String, val text: String)

    /** Shares of simulated traces with the right word among the first 1, 3 and 5 guesses. */
    private fun trace(engine: Engine, targets: List<Stroke>): String {
        val keys = KeyLayout.SWIPE.geometry(108f, 150f)
        val ranks = targets.withIndex().map { (i, t) ->
            val trace = SwipeSimulator(keys, 0.25f, 1000L + i).draw(t.letters)
            engine.decode(trace.x, trace.y, trace.x.size, keys, TraceContext(Lang.OTHER)).indexOfFirst { it.text.equals(t.text, ignoreCase = true) }
        }
        return listOf(1, 3, 5).joinToString(" / ") { n -> "%.1f%%".format(ranks.count { it in 0 until n } * 100.0 / ranks.size) }
    }

    private fun input(reading: String) = ConverterInput(listOf(Span(reading, if (reading[0] in 'a'..'z') SpanKind.AUTO else SpanKind.JA)))

    private fun rank(engine: Engine, input: ConverterInput, word: UserWord): Int {
        val c = engine.convert(input)
        if (c.surface == word.surface) return 0
        // With more than one segment, the whole word is not offered at once.
        if (c.segments.size > 1) return NEVER
        return engine.candidates(input, c, 0).indexOfFirst { it.surface == word.surface }.let { if (it < 0) NEVER else it }
    }

    private companion object {
        const val SHOWN = 6
        const val NEVER = 98
    }
}
