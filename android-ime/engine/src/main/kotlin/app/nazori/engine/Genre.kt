package app.nazori.engine

/**
 * Words that a genre uses more than general text does.
 *
 * Each line is `reading<TAB>surface<TAB>bonus`. The bonus is in cost units: 500 makes a word e times
 * as likely. For an English word the reading is the word in lower case.
 */
class Genre(val id: String, val words: List<GenreWord>) {
    companion object {
        fun parse(id: String, lines: Sequence<String>): Genre = Genre(id, lines.mapNotNull { line ->
            val p = line.trimEnd().split('\t')
            val n = p.getOrNull(2)?.toIntOrNull()
            if (line.startsWith("#") || p.size != 3 || n == null) null else GenreWord(p[0], p[1], n)
        }.toList())
    }
}

class GenreWord(val reading: String, val surface: String, val bonus: Int) {
    val isEnglish: Boolean get() = reading.all { it in 'a'..'z' }
}
