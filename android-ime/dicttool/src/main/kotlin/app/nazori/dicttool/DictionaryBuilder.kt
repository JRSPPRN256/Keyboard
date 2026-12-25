package app.nazori.dicttool

import app.nazori.engine.EnDictionary
import app.nazori.engine.EnWord
import app.nazori.engine.Grammar
import app.nazori.engine.JaDictionary
import app.nazori.engine.JaWord
import app.nazori.engine.LetterTrie
import app.nazori.engine.Romaji
import app.nazori.engine.TraceWord
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream

/** Turns Mozc's open source dictionary and AOSP's English word list into the app's files. */
class DictionaryBuilder(private val source: File, private val extraEnglish: File? = null) {
    private class PartOfSpeech(val id: Int, val feature: List<String>)

    private val parts: List<PartOfSpeech> = File(source, "id.def").readLines().filter { it.isNotBlank() }.map {
        val (id, feature) = it.split(' ', limit = 2)
        PartOfSpeech(id.toInt(), feature.split(','))
    }

    private fun idOf(vararg feature: String): Int =
        parts.first { p -> feature.withIndex().all { (i, f) -> p.feature[i] == f } }.id

    private val noun = idOf("名詞", "一般")
    private val english = idOf("名詞", "サ変接続")
    private val attaches = BooleanArray(parts.size)
    private val follows = BooleanArray(parts.size)
    private val suru = BooleanArray(parts.size)

    init {
        for (p in parts) {
            val (a, b) = p.feature
            attaches[p.id] = a == "助詞" || a == "助動詞" || b == "接尾" || b == "非自立" && a != "名詞"
            // "koto" and "mono" start a phrase of their own, but people trace them with the verb before.
            follows[p.id] = attaches[p.id] || a == "名詞" && b == "非自立"
            // "suru" is a verb of its own, and it is also traced with the noun before it.
            suru[p.id] = a == "動詞" && b == "自立" && p.feature[4] == "サ変・スル"
        }
    }

    fun writeTo(out: File) {
        out.mkdirs()
        val japanese = japanese()
        val words = english()
        println("japanese ${japanese.size} words, english ${words.size} words")
        write(out, "grammar", grammar())
        write(out, "ja", JaDictionary.build(japanese))
        write(out, "en", EnDictionary.build(words.map { it.word }, english))
        val (functional, content) = japanese.partition { follows[it.lid] }
        write(out, "trace-ja", LetterTrie.build(trace(content, MAX_CONTENT_COST, MAX_PARTS)))
        write(out, "trace-fn", LetterTrie.build(trace(functional + content.filter { suru[it.lid] }, MAX_FUNCTIONAL_COST, Int.MAX_VALUE).map { it.reversed() }))
        write(out, "trace-en", EnDictionary.buildTrace(words.filter { !it.offensive && it.word.key.length > 1 }.map { it.word }, english))
    }

    private fun write(dir: File, name: String, data: ByteBuffer) {
        File(dir, "$name.bin").outputStream().channel.use { c -> while (data.hasRemaining()) c.write(data) }
        println("%-9s %6.1f MB".format(name, data.limit() / 1048576.0))
    }

    private fun grammar(): ByteBuffer {
        val size = parts.size
        val costs = ShortArray(size * size)
        File(source, "connection_single_column.txt").bufferedReader().use { r ->
            check(r.readLine().trim().split(' ').first().toInt() == size) { "matrix size does not match id.def" }
            for (i in costs.indices) costs[i] = r.readLine().trim().toInt().coerceIn(0, 32767).toShort()
        }
        val flags = ByteArray(size)
        for (p in parts) {
            if (attaches[p.id]) flags[p.id] = Grammar.FUNCTIONAL.toByte()
            if (p.feature[0] == "接頭詞") flags[p.id] = Grammar.PREFIX.toByte()
        }
        return Grammar.build(size, noun, idOf("名詞", "数"), idOf("記号", "一般"), english, flags) { l, r -> costs[l * size + r].toInt() }
    }

    private fun japanese(): List<JaWord> {
        val words = ArrayList<JaWord>(1_400_000)
        for (n in 0..9) File(source, "dictionary0$n.txt").forEachLine { line ->
            val p = line.split('\t')
            // A sixth column marks misspellings that Mozc offers with a note.
            if (p.size == 5) words.add(JaWord(p[0], p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4]))
        }
        val known = HashSet<String>(words.size * 2)
        for (w in words) known.add(w.reading + "\t" + w.surface)
        // Rare characters, so that any kanji can be written from its reading.
        File(source, "single_kanji.tsv").forEachLine { line ->
            val (reading, kanji) = line.split('\t')
            kanji.codePoints().toArray().forEachIndexed { i, c ->
                val s = String(Character.toChars(c))
                if (known.add("$reading\t$s")) words.add(JaWord(reading, noun, noun, SINGLE_KANJI_COST + i, s))
            }
        }
        return words
    }

    private class English(val word: EnWord, val offensive: Boolean)

    private fun english(): List<English> {
        val best = HashMap<String, English>()
        GZIPInputStream(File(source, "en_wordlist.combined.gz").inputStream()).bufferedReader().forEachLine { line ->
            if (!line.startsWith(" word=")) return@forEachLine
            val fields = line.trim().split(',').mapNotNull { f -> f.split('=', limit = 2).takeIf { it.size == 2 } }.associate { it[0] to it[1] }
            val text = fields.getValue("word")
            val f = fields.getValue("f").toInt()
            if (f == 0 || fields["not_a_word"] == "true" || text.any { it !in 'a'..'z' && it !in 'A'..'Z' && it != '\'' }) return@forEachLine
            val word = English(EnWord(text, englishCost(f)), fields["possibly_offensive"] == "true")
            // "its" and "it's" have the same letters, and both are kept. Case variants are not.
            val old = best[text.lowercase()]
            if (old == null || old.word.cost > word.word.cost) best[text.lowercase()] = word
        }
        extraEnglish?.forEachLine { line ->
            if (line.startsWith("#") || line.isBlank()) return@forEachLine
            val (text, f) = line.split('\t')
            val word = English(EnWord(text, englishCost(f.toInt())), offensive = false)
            val old = best[text.lowercase()]
            if (old == null || old.word.cost > word.word.cost) best[text.lowercase()] = word
        }
        return best.values.toList()
    }

    /**
     * One traced form per reading and part of speech: which kanji it becomes is decided later.
     * Particles and endings need every part of speech, because only the words around them tell which one it is.
     */
    private fun trace(words: List<JaWord>, maxCost: Int, maxParts: Int): List<TraceWord> {
        val out = ArrayList<TraceWord>()
        for ((reading, group) in words.filter { it.cost <= maxCost && it.reading.length <= MAX_TRACED_KANA }.groupBy { it.reading }) {
            val variants = Romaji.traceVariants(reading)
            for (w in group.sortedBy { it.cost }.distinctBy { it.lid to it.rid }.take(maxParts)) {
                for (v in variants) out.add(TraceWord(v, reading, w.lid, w.rid, w.cost))
            }
        }
        println("trace: ${out.size} forms")
        return out
    }

    companion object {
        private const val SINGLE_KANJI_COST = 12000
        private const val MAX_CONTENT_COST = 7000
        private const val MAX_FUNCTIONAL_COST = 7000
        private const val MAX_TRACED_KANA = 12
        private const val MAX_PARTS = 3

        /** The word list gives log frequencies: 255 is certain, and each step is a factor of 1.15. */
        fun englishCost(f: Int): Int = ((255 - f) * ENGLISH_STEP).toInt()
        private const val ENGLISH_STEP = 45.0
    }
}
