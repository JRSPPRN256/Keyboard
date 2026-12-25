package app.nazori.dicttool

import app.nazori.engine.EnDictionary
import app.nazori.engine.EngineData
import app.nazori.engine.Grammar
import app.nazori.engine.JaDictionary
import app.nazori.engine.Kana
import java.io.File
import kotlin.math.ln

/**
 * Finds the words each genre uses more than the others, from plain text files named `<genre>.txt`.
 * The result only raises words inside the app; the general dictionary stays as it is.
 */
class GenreBuilder(data: EngineData) {
    private class Word(val reading: String, val surface: String)
    private class Entry(val word: Word, val cost: Int, val content: Boolean)

    private val grammar = Grammar(data.grammar)
    private val english = EnDictionary(data.english)
    private val bySurface = HashMap<String, Entry>()
    private var longest = 1

    init {
        val dict = JaDictionary(data.japanese)
        for (r in 0 until dict.readings) {
            val reading = dict.reading(r)
            for (e in dict.entryStart(r) until dict.entryStart(r + 1)) {
                val surface = dict.surface(r, e)
                val old = bySurface[surface]
                if (old != null && old.cost <= dict.cost(e)) continue
                // Short kana words are mostly particles and pieces of verbs.
                val content = !grammar.isFunctional(dict.lid(e)) && (Kana.hasKanji(surface) || surface.length >= 3)
                bySurface[surface] = Entry(Word(reading, surface), dict.cost(e), content)
                longest = maxOf(longest, surface.length)
            }
        }
    }

    fun build(corpus: File, out: File) {
        val files = corpus.listFiles { f -> f.extension == "txt" }.orEmpty().sortedBy { it.name }
        require(files.size >= 2) { "need at least two genre files in $corpus" }
        val counts = files.associate { it.nameWithoutExtension to count(it.readText()) }
        out.mkdirs()
        for ((genre, lines) in score(counts)) {
            File(out, "$genre.tsv").writeText(lines.joinToString("") { "$it\n" })
            println("$genre: ${lines.size} words")
        }
    }

    /** Counts words, keyed by `reading<TAB>surface`. */
    fun count(text: String): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (m in LATIN.findAll(text)) {
            val key = m.value.filter { it != '\'' }.lowercase()
            if (key.length < 2) continue
            val known = english.find(key)
            // A capital can come from the start of a sentence, so the dictionary's own form wins.
            counts.merge("$key\t${if (known >= 0) english.trie.text(known) else m.value.lowercase()}", 1, Int::plus)
        }
        for (m in JAPANESE.findAll(text)) for (e in segment(m.value)) {
            if (e.content) counts.merge("${e.word.reading}\t${e.word.surface}", 1, Int::plus)
        }
        return counts
    }

    /** Cheapest split into dictionary words, by word cost alone. */
    private fun segment(s: String): List<Entry> {
        val cost = IntArray(s.length + 1) { Int.MAX_VALUE }
        val from = IntArray(s.length + 1)
        val used = arrayOfNulls<Entry>(s.length + 1)
        cost[0] = 0
        for (i in s.indices) {
            for (j in i + 1..minOf(s.length, i + longest)) {
                val e = bySurface[s.substring(i, j)]
                if (e == null && j > i + 1) continue
                val c = cost[i] + (e?.cost ?: UNKNOWN) + PER_WORD
                if (c < cost[j]) { cost[j] = c; from[j] = i; used[j] = e }
            }
        }
        val out = ArrayList<Entry>()
        var at = s.length
        while (at > 0) { used[at]?.let(out::add); at = from[at] }
        return out.reversed()
    }

    fun score(counts: Map<String, Map<String, Int>>): Map<String, List<String>> {
        val all = HashMap<String, Int>()
        for (c in counts.values) for ((w, n) in c) all.merge(w, n, Int::plus)
        val total = all.values.sum().toDouble()
        return counts.mapValues { (_, c) ->
            val size = c.values.sum().toDouble()
            c.entries.filter { it.value >= MIN_COUNT }.mapNotNull { (w, n) ->
                // Compared with all genres together, with one imaginary use so that rare words do not run away.
                val ratio = ln((n / size) / ((all.getValue(w) + 1) / (total + 1)))
                val bonus = (ratio * 500).toInt().coerceAtMost(MAX_BONUS)
                if (bonus < MIN_BONUS) null else w to bonus
            }.sortedByDescending { it.second }.take(MAX_WORDS).map { (w, b) -> "$w\t$b" }
        }
    }

    private companion object {
        val LATIN = Regex("[A-Za-z][A-Za-z']*")
        val JAPANESE = Regex("[ぁ-ゖァ-ヶー一-鿿々]+")
        const val UNKNOWN = 15000
        const val PER_WORD = 1500
        const val MIN_COUNT = 3
        const val MIN_BONUS = 150
        const val MAX_BONUS = 2000
        const val MAX_WORDS = 3000
    }
}
