package app.nazori.engine

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.text.Normalizer

/** A word the user registered. A reading in kana makes a Japanese word, one in letters an English word. */
data class UserWord(val reading: String, val surface: String) {
    val isEnglish: Boolean get() = reading.all { it in 'a'..'z' }

    companion object {
        /** Cleans up what was typed, or returns null when it cannot be registered. */
        fun of(reading: String, surface: String): UserWord? {
            val s = surface.trim().replace('\t', ' ').replace('\n', ' ')
            // Half-width kana and full-width letters are read as the usual ones.
            val trimmed = Normalizer.normalize(reading.trim(), Normalizer.Form.NFKC)
            if (s.isEmpty() || trimmed.isEmpty() || s.toByteArray().size > 255) return null
            val kana = Kana.toHiragana(trimmed)
            if (Kana.encode(kana) != null) return UserWord(kana, s)
            val letters = trimmed.lowercase()
            return if (letters.all { it in 'a'..'z' }) UserWord(letters, s) else null
        }
    }
}

/**
 * Words from a file that another input method wrote: Microsoft IME, Google Japanese Input, Gboard, ATOK or Meltype.
 * All of them have one word per line, as `reading<TAB>word`, with other columns after that.
 */
class WordFile private constructor(val words: List<UserWord>, /** Lines that cannot be registered. */ val skipped: List<String>) {
    companion object {
        fun parse(bytes: ByteArray): WordFile {
            val words = LinkedHashSet<UserWord>()
            val skipped = ArrayList<String>()
            for (line in decode(bytes).lineSequence()) {
                // Notes about the file itself: "!" in Microsoft IME and ATOK, "#" in Google's.
                if (line.isBlank() || line[0] == '!' || line[0] == '#') continue
                val p = line.split('\t')
                val word = if (p.size >= 2) UserWord.of(p[0], p[1]) else null
                if (word != null) words.add(word) else skipped.add(p.take(2).joinToString(" ").trim())
            }
            return WordFile(words.toList(), skipped)
        }

        private fun decode(b: ByteArray): String {
            fun starts(vararg mark: Int) = b.size >= mark.size && mark.indices.all { b[it] == mark[it].toByte() }
            return when {
                starts(0xEF, 0xBB, 0xBF) -> String(b, 3, b.size - 3, Charsets.UTF_8)
                starts(0xFF, 0xFE) -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
                starts(0xFE, 0xFF) -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
                else -> try {
                    // Unlike String(), a decoder reports bytes that are not UTF-8.
                    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString()
                } catch (e: CharacterCodingException) {
                    String(b, Charset.forName("windows-31j"))
                }
            }
        }
    }
}

/** The user dictionary: one `reading<TAB>surface` per line. */
class UserWords(private val file: File) {
    private val words = LinkedHashSet<UserWord>()

    init {
        if (file.exists()) file.readLines().forEach { line ->
            val p = line.split('\t')
            if (p.size == 2) UserWord.of(p[0], p[1])?.let(words::add)
        }
    }

    fun all(): List<UserWord> = words.sortedBy { it.reading }

    fun add(word: UserWord): Boolean = words.add(word).also { if (it) save() }

    /** Adds the ones that are new, and returns how many. */
    fun addAll(list: Collection<UserWord>): Int {
        val before = words.size
        if (words.addAll(list)) save()
        return words.size - before
    }

    fun remove(word: UserWord): Boolean = words.remove(word).also { if (it) save() }

    fun replace(old: UserWord, new: UserWord) {
        words.remove(old)
        words.add(new)
        save()
    }

    fun clear() {
        words.clear()
        save()
    }

    private fun save() = file.writeAtomically(words.joinToString("") { "${it.reading}\t${it.surface}\n" })
}

/**
 * Several words that the user chose as one, or a word that is in no dictionary. [lid] and [rid] are the parts of speech at its edges.
 * [cost] is what its reading costs without it.
 */
class Phrase(val reading: String, val surface: String, val lid: Int, val rid: Int, val cost: Int, val count: Int)

/** What the user picked before, so that it comes first the next time. Stays on the device. */
class History(private val file: File?) {
    private val counts = LinkedHashMap<Pair<String, String>, Int>()
    private val pairs = LinkedHashSet<Pair<String, String>>()
    /** By reading. Only the last choice for a reading is kept. */
    private val phrases = LinkedHashMap<String, Phrase>()

    init {
        if (file != null && file.exists()) file.readLines().forEach { line ->
            val p = line.split('\t')
            val n = p.getOrNull(2)?.toIntOrNull()
            if (p.size == 3 && n != null) counts[p[0] to p[1]] = n
            if (p.size == 2) pairs.add(p[0] to p[1])
            if (p.size == 6) {
                val (count, lid, rid, cost) = p.drop(2).map { it.toIntOrNull() ?: return@forEach }
                phrases[p[0]] = Phrase(p[0], p[1], lid, rid, cost, count)
            }
        }
    }

    fun record(reading: String, surface: String) {
        val key = reading to surface
        val n = (counts.remove(key) ?: 0) + 1
        counts[key] = minOf(n, 100)
        // The newest is last, so the oldest goes first.
        while (counts.size > MAX) counts.remove(counts.keys.first())
    }

    /** Remembers two words that were chosen to stand together. */
    fun recordPair(first: String, second: String) {
        val pair = first to second
        pairs.remove(pair)
        pairs.add(pair)
        while (pairs.size > MAX) pairs.remove(pairs.first())
    }

    fun recordPhrase(reading: String, surface: String, lid: Int, rid: Int, cost: Int) {
        val old = phrases.remove(reading)?.takeIf { it.surface == surface }
        phrases[reading] = Phrase(reading, surface, lid, rid, cost, minOf((old?.count ?: 0) + 1, 100))
        while (phrases.size > MAX_PHRASES) phrases.remove(phrases.keys.first())
    }

    /** Returns false when there was none for [reading]. */
    fun removePhrase(reading: String): Boolean = phrases.remove(reading) != null

    fun phrases(): Collection<Phrase> = phrases.values

    fun entries(): Map<Pair<String, String>, Int> = counts

    fun pairs(): Set<Pair<String, String>> = pairs

    fun save() {
        // A word has a count after it. A pair does not. A phrase has more than a count.
        file?.writeAtomically(
            counts.entries.joinToString("") { (k, n) -> "${k.first}\t${k.second}\t$n\n" } + pairs.joinToString("") { "${it.first}\t${it.second}\n" } +
                phrases.values.joinToString("") { "${it.reading}\t${it.surface}\t${it.count}\t${it.lid}\t${it.rid}\t${it.cost}\n" },
        )
    }

    fun clear() {
        counts.clear()
        pairs.clear()
        phrases.clear()
        file?.delete()
    }

    companion object {
        private const val MAX = 3000
        private const val MAX_PHRASES = 500

        fun bonus(count: Int): Int = minOf(4000, 1500 + 500 * count)
    }
}

private fun File.writeAtomically(text: String) {
    val next = File(parentFile, "$name.tmp")
    next.writeText(text)
    if (!next.renameTo(this)) {
        // Windows does not replace an existing file on rename.
        delete()
        check(next.renameTo(this)) { "cannot write $this" }
    }
}
