package app.nazori.dicttool

import app.nazori.engine.Composer
import app.nazori.engine.Editor
import app.nazori.engine.EnDictionary
import app.nazori.engine.Engine
import app.nazori.engine.EngineData
import app.nazori.engine.Genre
import app.nazori.engine.Kana
import app.nazori.engine.KeyLayout
import app.nazori.engine.Romaji
import java.io.File
import java.util.stream.IntStream

/**
 * Traces the sentences of a corpus phrase by phrase, the way they are typed on the phone, and never corrects anything.
 * So it measures what [SwipeEvaluation] leaves out: what the text before a phrase does to it.
 */
class SentenceEvaluation(private val data: EngineData, private val corpus: File) {
    /** The phrases of one clause as they are traced, and the text that should come out. */
    class Clause(val file: String, val phrases: List<String>, val expected: String)

    private class Outcome(val clause: Clause, val got: String, val first: Int, val offered: Int, val traced: Int, val slowest: Double)

    private class FakeEditor : Editor {
        val written = StringBuilder()
        override fun commit(text: String) { written.append(text) }
        override fun compose(text: String, from: Int, to: Int) = Unit
        override fun before(n: Int): String = written.takeLast(n).toString()
    }

    fun run(development: Boolean, spread: Float, genres: List<Genre>, out: File?) {
        println("| 文章 | 文節の数 | なぞった読みが1位 | 候補に正しい読み | 節の数 | 節が完全一致 | 文字の正解率 |")
        println("|---|---|---|---|---|---|---|")
        val clauses = corpus.listFiles().orEmpty().filter { it.name.endsWith(".tsv") }.sortedBy { it.name }.flatMap { f ->
            val lines = f.readLines()
            (if (development) lines.take(lines.size * 4 / 5) else lines.drop(lines.size * 4 / 5)).flatMap { clauses(f.name, it) }
        }
        val outcomes = arrayOfNulls<Outcome>(clauses.size)
        // An engine learns from what is typed, so each thread has its own, and nothing is picked here.
        val engines = ThreadLocal.withInitial { Engine(data).also { it.configure(emptyList(), genres) } }
        IntStream.range(0, clauses.size).parallel().forEach { i -> outcomes[i] = trace(engines.get(), clauses[i], spread, 5000L + i * 31L) }
        val all = outcomes.map { it!! }
        for ((name, list) in all.groupBy { it.clause.file } + mapOf("合計" to all)) {
            val traced = list.sumOf { it.traced }.toDouble()
            val letters = list.sumOf { it.clause.expected.length }
            println("| $name | ${traced.toInt()} | %.1f%% | %.1f%% | ${list.size} | %.1f%% | %.1f%% |".format(
                list.sumOf { it.first } * 100 / traced, list.sumOf { it.offered } * 100 / traced,
                list.count { it.got == it.clause.expected } * 100.0 / list.size,
                100 - list.sumOf { CorpusEvaluation.distance(it.got, it.clause.expected) } * 100.0 / letters))
        }
        println("1筆の処理：平均の最大 %.1f ms".format(all.map { it.slowest }.average()))
        out?.writeText(all.filter { it.got != it.clause.expected }.joinToString("") { "${it.clause.file}\t${it.clause.phrases.joinToString(" ")}\t${it.clause.expected}\t${it.got}\n" })
    }

    private fun trace(engine: Engine, clause: Clause, spread: Float, seed: Long): Outcome {
        val keys = KeyLayout.SWIPE.geometry(108f, 150f)
        val editor = FakeEditor()
        val composer = Composer(engine, editor)
        composer.learns = false
        var first = 0
        var offered = 0
        var traced = 0
        var slowest = 0.0
        for ((n, phrase) in clause.phrases.withIndex()) {
            val english = !Kana.isKana(phrase[0])
            val letters = if (english) EnDictionary.mergeRuns(phrase.lowercase()) else Romaji.traceVariants(phrase).firstOrNull().orEmpty()
            if (letters.length < 2) {
                // Too short to trace: these are tapped.
                (if (english) phrase else letters).forEach(composer::letter)
                continue
            }
            val t = SwipeSimulator(keys, spread, seed + n).draw(letters)
            val start = System.nanoTime()
            val guesses = engine.decode(t.x, t.y, t.x.size, keys, composer.traceContext())
            composer.trace(guesses)
            slowest = maxOf(slowest, (System.nanoTime() - start) / 1e6)
            traced++
            val rank = guesses.indexOfFirst { it.text.equals(phrase, ignoreCase = true) }
            if (rank == 0) first++
            if (rank in 0..6) offered++
        }
        composer.commit()
        return Outcome(clause, editor.written.toString(), first, offered, traced, slowest)
    }

    private fun clauses(file: String, line: String): List<Clause> {
        val text = line.substringBefore('\t').split(CorpusEvaluation.MARKS).map { it.trim() }
        val reading = line.substringAfter('\t', "").split(CorpusEvaluation.MARKS).map { it.trim() }
        if (text.size != reading.size) return emptyList()
        return text.zip(reading).mapNotNull { (t, r) ->
            if (CorpusEvaluation.GAP in t || t.length < 2) return@mapNotNull null
            if (t.any { !Kana.isJapanese(it) && it !in 'a'..'z' && it !in 'A'..'Z' && it != ' ' }) return@mapNotNull null
            // An English word and the kana after it are two strokes.
            val phrases = r.split(' ').filter { it.isNotEmpty() }.flatMap { p -> STROKE.findAll(p).map { it.value } }
            if (phrases.isEmpty() || phrases.any { p -> p.any { !Kana.isKana(it) && it !in 'a'..'z' && it !in 'A'..'Z' } }) null
            else Clause(file, phrases, t)
        }
    }

    private companion object { val STROKE = Regex("[A-Za-z]+|[^A-Za-z]+") }
}
