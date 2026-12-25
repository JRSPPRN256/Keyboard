package app.nazori.dicttool

import app.nazori.engine.EnDictionary
import app.nazori.engine.EngineData
import app.nazori.engine.Grammar
import app.nazori.engine.JaDictionary
import app.nazori.engine.Kana
import java.io.File
import kotlin.math.ln

/**
 * Finds the words each genre uses more than the others.
 *
 * The corpus has `ja_<genre>.tsv` (text, tab, reading with spaces between phrases) and `en_<genre>.txt`.
 * Other files, such as the mixed one, do not belong to a genre and are left out.
 */
class GenreBuilder(data: EngineData) {
    private class Entry(val reading: String, val surface: String, val cost: Int, val content: Boolean)

    private val grammar = Grammar(data.grammar)
    private val english = EnDictionary(data.english)
    private val bySurface = HashMap<String, MutableList<Entry>>()
    private var longest = 1

    init {
        val dict = JaDictionary(data.japanese)
        for (r in 0 until dict.readings) {
            val reading = dict.reading(r)
            for (e in dict.entryStart(r) until dict.entryStart(r + 1)) {
                val surface = dict.surface(r, e)
                val list = bySurface.getOrPut(surface) { ArrayList(1) }
                // Entries come cheapest first, so the first one for a reading is the one to keep.
                if (list.any { it.reading == reading }) continue
                // Short kana words are mostly particles and pieces of verbs, and one kana is read in too many ways.
                val content = !grammar.isFunctional(dict.lid(e)) && reading.length >= 2 && (Kana.hasKanji(surface) || surface.length >= 3)
                list.add(Entry(reading, surface, dict.cost(e), content))
                longest = maxOf(longest, surface.length)
            }
        }
    }

    fun build(corpus: File, out: File) {
        val files = corpus.listFiles().orEmpty().mapNotNull { f -> NAME.matchEntire(f.name)?.let { it.groupValues[2] to f } }.groupBy({ it.first }, { it.second })
        require(files.size >= 2) { "need files for at least two genres in $corpus" }
        val counts = files.toSortedMap().mapValues { (_, list) ->
            HashMap<String, Int>().also { all -> for (f in list) for ((w, n) in count(f.readLines())) all.merge(w, n, Int::plus) }
        }
        out.mkdirs()
        for ((genre, lines) in score(counts)) {
            File(out, "$genre.tsv").writeText(lines.joinToString("") { "$it\n" })
            println("$genre: ${lines.size} words")
        }
    }

    /** Counts words, keyed by `reading<TAB>surface`. */
    fun count(lines: List<String>): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (line in lines) {
            val text = line.substringBefore('\t')
            for (m in LATIN.findAll(text)) {
                val key = m.value.filter { it != '\'' }.lowercase()
                if (key.length < 2) continue
                val known = english.find(key)
                // A capital can come from the start of a sentence, so the dictionary's own form wins.
                counts.merge("$key\t${if (known >= 0) english.trie.text(known) else m.value.lowercase()}", 1, Int::plus)
            }
            if ('\t' !in line) continue
            for (e in align(text.filter { it != ' ' }, line.substringAfter('\t').filter { it != ' ' })) {
                if (e.content) counts.merge("${e.reading}\t${e.surface}", 1, Int::plus)
            }
        }
        return counts
    }

    private class Step(val cost: Int, val entry: Entry?, val previous: Step?)

    /** Cheapest split of [text] into dictionary words whose readings add up to [reading]. Empty when there is none. */
    private fun align(text: String, reading: String): List<Entry> {
        val steps = Array(text.length + 1) { HashMap<Int, Step>() }
        steps[0][0] = Step(0, null, null)
        fun offer(i: Int, k: Int, s: Step) { val old = steps[i][k]; if (old == null || s.cost < old.cost) steps[i][k] = s }
        for (i in text.indices) for ((k, from) in steps[i].toList()) {
            if (k < reading.length && text[i] == reading[k]) offer(i + 1, k + 1, Step(from.cost + UNKNOWN, null, from))
            for (j in i + 1..minOf(text.length, i + longest)) {
                for (e in bySurface[text.substring(i, j)].orEmpty()) {
                    if (reading.startsWith(e.reading, k)) offer(j, k + e.reading.length, Step(from.cost + e.cost + PER_WORD, e, from))
                }
            }
        }
        return generateSequence(steps[text.length][reading.length]) { it.previous }.mapNotNull { it.entry }.toList().reversed()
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
        /** Words with a hyphen, such as Wi-Fi, are not typed as one word. */
        val LATIN = Regex("(?<![A-Za-z'-])[A-Za-z][A-Za-z']*(?![A-Za-z'-])")
        val NAME = Regex("(ja_(?=.*\\.tsv)|en_(?=.*\\.txt))(.+)\\.(tsv|txt)")
        const val UNKNOWN = 15000
        const val PER_WORD = 1500
        const val MIN_COUNT = 3
        const val MIN_BONUS = 150
        const val MAX_BONUS = 2000
        const val MAX_WORDS = 3000
    }
}
