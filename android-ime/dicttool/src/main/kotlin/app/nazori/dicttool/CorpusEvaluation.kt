package app.nazori.dicttool

import app.nazori.engine.Conversion
import app.nazori.engine.ConverterInput
import app.nazori.engine.Engine
import app.nazori.engine.EngineData
import app.nazori.engine.Genre
import app.nazori.engine.Kana
import app.nazori.engine.UserWord
import java.io.File

/**
 * Types the readings of a corpus as romaji and compares the first result with the original text.
 * The genre words come from the first four fifths of each file, and only the last fifth is scored.
 * To look for mistakes to fix, score the first four fifths instead, without genres.
 * With [words], it shows what a user dictionary does to ordinary text.
 */
class CorpusEvaluation(private val data: EngineData, private val corpus: File, private val words: List<UserWord> = emptyList()) {
    class Clause(val typed: String, val expected: String)

    private class Tally { var clauses = 0; var exact = 0; var pickable = 0; var letters = 0; var wrong = 0; var language = 0 }

    fun run(out: File?, development: Boolean) {
        val builder = GenreBuilder(data)
        val names = corpus.listFiles().orEmpty().map { it.name }.sorted()
        val genres = builder.score(names.filter { it.startsWith("ja_") || it.startsWith("en_") }
            .groupBy { it.substringAfter('_').substringBefore('.') }
            .mapValues { (_, files) ->
                HashMap<String, Int>().also { all ->
                    for (f in files) File(corpus, f).readLines().let { l -> l.take(l.size * 4 / 5) }.let(builder::count).forEach { (w, n) -> all.merge(w, n, Int::plus) }
                }
            }).map { (id, lines) -> Genre.parse(id, lines.asSequence()) }

        println("| 文章 | 節の数 | ジャンル | 節が完全一致 | 候補${SHOWN}個以内で直せる | 文字の正解率 | 日英の判定が正解 |")
        println("|---|---|---|---|---|---|---|")
        val misses = ArrayList<String>()
        for (name in names.filter { it.endsWith(".tsv") }) {
            val lines = File(corpus, name).readLines()
            val clauses = (if (development) lines.take(lines.size * 4 / 5) else lines.drop(lines.size * 4 / 5)).flatMap(::clauses)
            val own = genres.filter { name == "ja_${it.id}.tsv" }
            val setups = listOf("なし" to emptyList<Genre>()) + if (development) emptyList() else (if (own.isEmpty()) emptyList() else listOf("このジャンルだけ" to own)) + listOf("すべて" to genres)
            for ((label, chosen) in setups) {
                val engine = Engine(data).also { it.configure(words, chosen) }
                val t = Tally()
                for (c in clauses) {
                    val input = typed(c.typed)
                    val conversion = engine.convert(input)
                    val got = conversion.surface
                    t.clauses++
                    if (got == c.expected) t.exact++ else if (label == "なし") misses.add("$name\t${c.typed}\t${c.expected}\t$got")
                    if (got == c.expected || canPick(engine, input, conversion, c.expected)) t.pickable++
                    t.letters += c.expected.length
                    t.wrong += distance(got, c.expected)
                    if (latin(got) == latin(c.expected)) t.language++
                }
                println("| $name | ${t.clauses} | $label | %.1f%% | %.1f%% | %.1f%% | %.1f%% |".format(t.exact * 100.0 / t.clauses, t.pickable * 100.0 / t.clauses, 100 - t.wrong * 100.0 / t.letters, t.language * 100.0 / t.clauses))
            }
        }
        out?.writeText(misses.joinToString("") { "$it\n" })
    }

    /** Whether the right text can be made by picking among the first candidates of each segment. */
    private fun canPick(engine: Engine, input: ConverterInput, conversion: Conversion, expected: String): Boolean {
        var reached = setOf(0)
        for (i in conversion.segments.indices) {
            val offered = engine.candidates(input, conversion, i).take(SHOWN).map { it.surface }
            reached = reached.flatMapTo(HashSet()) { at -> offered.filter { expected.startsWith(it, at) }.map { at + it.length } }
        }
        return expected.length in reached
    }

    /** Splits a line at its punctuation. Parts with digits or other signs are left out: their reading is not typed as written. */
    private fun clauses(line: String): List<Clause> {
        val text = line.substringBefore('\t').split(MARKS).map { it.trim() }
        val reading = line.substringAfter('\t', "").split(MARKS).map { it.trim() }
        if (text.size != reading.size) return emptyList()
        return text.zip(reading).mapNotNull { (t, r) ->
            // A space is typed only between two English words. Text with a space elsewhere, such as a list of search words, is left out.
            if (GAP in t) return@mapNotNull null
            val joined = r.replace(GAP, "")
            val typed = romaji(joined.lowercase()) ?: return@mapNotNull null
            if (t.length < 2 || t.any { !Kana.isJapanese(it) && it !in 'a'..'z' && it !in 'A'..'Z' && it != ' ' }) null else Clause(typed, t)
        }
    }

    private fun romaji(reading: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < reading.length) {
            val c = reading[i]
            if (c in 'a'..'z' || c == ' ') { out.append(c); i++; continue }
            val two = if (i + 2 <= reading.length) SPELLING[reading.substring(i, i + 2)] else null
            val s = two ?: SPELLING[c.toString()]
            when {
                s != null -> {
                    if (i > 0 && reading[i - 1] == 'っ') out.append(if (s.startsWith("ch")) 't' else s[0])
                    out.append(s); i += if (two != null) 2 else 1
                }
                c == 'っ' -> { if (i + 1 >= reading.length || reading[i + 1] !in 'か'..'ろ') out.append("xtu"); i++ }
                // "n" is enough unless a vowel, y or another n follows.
                c == 'ん' -> { out.append(if (i + 1 < reading.length && reading[i + 1] in "かきくけこがぎぐげごさしすせそざじずぜぞたちつてとだぢづでどはひふへほばびぶべぼぱぴぷぺぽまみむめもらりるれろわ") "n" else "nn"); i++ }
                c == 'ー' -> { out.append('-'); i++ }
                else -> return null
            }
        }
        return out.toString()
    }

    private fun latin(s: String) = Regex("[A-Za-z]+").findAll(s).map { it.value.lowercase() }.toList()

    internal companion object {
        fun distance(a: String, b: String): Int {
            var row = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val next = IntArray(b.length + 1).also { it[0] = i + 1 }
                for (j in b.indices) next[j + 1] = minOf(row[j + 1] + 1, next[j] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
                row = next
            }
            return row[b.length]
        }

        /** About as many candidates as fit on the screen without scrolling. */
        const val SHOWN = 6
        val GAP = Regex("(?<![A-Za-z]) +| +(?![A-Za-z])")
        val MARKS = Regex("[、。？！，．,.?!「」『』（）()・…〜～]+")
        val SPELLING = HashMap<String, String>().apply {
            fun row(prefix: String, kana: String) = kana.split(' ').forEachIndexed { i, k -> if (k != "_") put(k, prefix + "aiueo"[i]) }
            row("", "あ い う え お"); row("k", "か き く け こ"); row("g", "が ぎ ぐ げ ご"); row("s", "さ _ す せ そ"); row("z", "ざ _ ず ぜ ぞ")
            row("t", "た _ _ て と"); row("d", "だ ぢ づ で ど"); row("n", "な に ぬ ね の"); row("h", "は ひ _ へ ほ"); row("b", "ば び ぶ べ ぼ")
            row("p", "ぱ ぴ ぷ ぺ ぽ"); row("m", "ま み む め も"); row("y", "や _ ゆ _ よ"); row("r", "ら り る れ ろ")
            put("し", "shi"); put("じ", "ji"); put("ち", "chi"); put("つ", "tsu"); put("ふ", "fu"); put("わ", "wa"); put("を", "wo")
            for ((p, k) in listOf("ky" to "き", "gy" to "ぎ", "sh" to "し", "j" to "じ", "ch" to "ち", "ny" to "に", "hy" to "ひ", "by" to "び", "py" to "ぴ", "my" to "み", "ry" to "り")) {
                put(k + "ゃ", p + "a"); put(k + "ゅ", p + "u"); put(k + "ょ", p + "o"); put(k + "ぇ", p + "e")
            }
            row("f", "ふぁ ふぃ _ ふぇ ふぉ"); put("うぃ", "wi"); put("うぇ", "we"); put("てぃ", "thi"); put("でぃ", "dhi"); put("でゅ", "dhu"); put("とぅ", "twu")
            row("v", "ゔぁ ゔぃ ゔ ゔぇ ゔぉ")
        }
    }
}
