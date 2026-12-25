package app.nazori.engine

import java.io.File

/** A word the user registered. A reading in kana makes a Japanese word, one in letters an English word. */
data class UserWord(val reading: String, val surface: String) {
    val isEnglish: Boolean get() = reading.all { it in 'a'..'z' }

    companion object {
        /** Cleans up what was typed, or returns null when it cannot be registered. */
        fun of(reading: String, surface: String): UserWord? {
            val s = surface.trim().replace('\t', ' ').replace('\n', ' ')
            val trimmed = reading.trim()
            if (s.isEmpty() || trimmed.isEmpty() || s.toByteArray().size > 255) return null
            val kana = Kana.toHiragana(trimmed)
            if (Kana.encode(kana) != null) return UserWord(kana, s)
            val letters = trimmed.lowercase()
            return if (letters.all { it in 'a'..'z' }) UserWord(letters, s) else null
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

    fun remove(word: UserWord): Boolean = words.remove(word).also { if (it) save() }

    private fun save() = file.writeAtomically(words.joinToString("") { "${it.reading}\t${it.surface}\n" })
}

/** What the user picked before, so that it comes first the next time. Stays on the device. */
class History(private val file: File?) {
    private val counts = LinkedHashMap<Pair<String, String>, Int>()

    init {
        if (file != null && file.exists()) file.readLines().forEach { line ->
            val p = line.split('\t')
            val n = p.getOrNull(2)?.toIntOrNull()
            if (p.size == 3 && n != null) counts[p[0] to p[1]] = n
        }
    }

    fun record(reading: String, surface: String) {
        val key = reading to surface
        val n = (counts.remove(key) ?: 0) + 1
        counts[key] = minOf(n, 100)
        // The newest is last, so the oldest goes first.
        while (counts.size > MAX) counts.remove(counts.keys.first())
    }

    fun entries(): Map<Pair<String, String>, Int> = counts

    fun save() {
        file?.writeAtomically(counts.entries.joinToString("") { (k, n) -> "${k.first}\t${k.second}\t$n\n" })
    }

    fun clear() {
        counts.clear()
        file?.delete()
    }

    companion object {
        private const val MAX = 3000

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
