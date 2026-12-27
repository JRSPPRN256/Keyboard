package app.nazori.dicttool

import app.nazori.engine.ConverterInput
import app.nazori.engine.Engine
import app.nazori.engine.EngineData
import app.nazori.engine.Genre
import app.nazori.engine.Span
import app.nazori.engine.SpanKind
import app.nazori.engine.UserWord
import java.io.File

/** Splits typed text into the pieces the composer would make: letters, and single symbols, digits and spaces. */
fun typed(text: String): ConverterInput {
    val spans = ArrayList<Span>()
    var i = 0
    while (i < text.length) {
        var j = i
        while (j < text.length && (text[j] in 'a'..'z' || text[j] in 'A'..'Z' || text[j] == '-')) j++
        if (j > i) spans.add(Span(text.substring(i, j), SpanKind.AUTO)) else { j = i + 1; spans.add(Span(text.substring(i, j), SpanKind.LITERAL)) }
        i = j
    }
    return ConverterInput(spans)
}

/** Checks typed text against the expected result: `group<TAB>typed<TAB>expected`, with `/` between accepted answers. */
class ConversionEvaluation(data: EngineData) {
    class Result(val group: String, val typed: String, val expected: List<String>, val got: String, val inCandidates: Boolean) {
        val ok: Boolean get() = got in expected
        /** Right language for every word, whatever the kanji. */
        val sameLanguage: Boolean get() = expected.any { latin(it) == latin(got) }
        private fun latin(s: String) = Regex("[A-Za-z]+").findAll(s).map { it.value }.toList()
    }

    class Results(val list: List<Result>) {
        fun report(): String = buildString {
            appendLine("| 種類 | 件数 | 1位が正解 | 日英の判定が正解 |")
            appendLine("|---|---|---|---|")
            for ((g, r) in list.groupBy { it.group } + mapOf("合計" to list)) {
                appendLine("| $g | ${r.size} | ${r.count { it.ok }} (%.0f%%) | ${r.count { it.sameLanguage }} (%.0f%%) |".format(r.count { it.ok } * 100.0 / r.size, r.count { it.sameLanguage } * 100.0 / r.size))
            }
            appendLine()
            for (r in list) if (!r.ok) appendLine("- `${r.typed}` → ${r.got}（正解：${r.expected.joinToString("／")}${if (r.inCandidates) "，候補にあり" else ""}）")
        }
    }

    private val engine = Engine(data)

    fun run(lines: List<String>): Results = Results(lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
        val (group, text, expected) = line.split('\t')
        val input = typed(text)
        val got = engine.convert(input)
        val answers = expected.split('/')
        // Only checked for one segment: with more, each one is chosen separately.
        val listed = got.segments.size == 1 && engine.candidates(input, got, 0).any { it.surface in answers }
        Result(group, text, answers, got.surface, listed)
    })
}

/** The genre files in [folder]. */
fun genres(folder: File?): List<Genre> = folder?.listFiles().orEmpty().filter { it.extension == "tsv" && it.name != "index.tsv" }
    .map { f -> f.useLines { Genre.parse(f.nameWithoutExtension, it) } }

/**
 * Reads lines from standard input and prints how each one is converted, with the words of all genres in [genres]
 * and the user's [words].
 */
fun tryLines(data: EngineData, genres: File?, words: List<UserWord> = emptyList()) {
    val engine = Engine(data)
    engine.configure(words, genres(genres))
    generateSequence(::readLine).filter { it.isNotBlank() }.forEach { line ->
        val input = typed(line.trim())
        val c = engine.convert(input)
        println("$line → " + c.segments.joinToString("|") { it.surface } + "  (${c.cost})")
        println("    " + engine.candidates(input, c, c.segments.lastIndex).take(12).joinToString(" ") { it.surface })
    }
}
