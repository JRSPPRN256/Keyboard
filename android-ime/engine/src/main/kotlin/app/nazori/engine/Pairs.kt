package app.nazori.engine

/**
 * Words that belong together, such as 写真 and 撮る: they decide between words that sound the same.
 * The second one is kept without the kana at its end, so that one pair covers every form of a verb.
 */
class Pairs {
    /** Second word to first word to the particles that may stand between them, or [ANY]. */
    private val firsts = HashMap<String, HashMap<String, String>>()

    fun add(first: String, second: String, particles: String = ANY) {
        firsts.getOrPut(stem(second)) { HashMap() }.merge(if (particles == ANY) stem(first) else first, particles) { a, b -> if (a == ANY || b == ANY) ANY else a + b }
    }

    /** Whether [word] is the second word of any pair. */
    fun isSecond(word: String): Boolean {
        val s = stem(word)
        return s in firsts || head(s) in firsts
    }

    /** Whether [first] and [second] belong together with [particles] after the first one. */
    fun joins(first: String, second: String, particles: String): Boolean {
        val a = stem(first)
        val b = stem(second)
        val noun = second.length == 1 && second[0] !in BARE
        if (find(first, b) { fits(it, particles) && (it == ANY || 'の' in it || !noun) }) return true
        // 早く寝る and 走るのが: here the first word is a verb or an adjective too.
        if (a != first && find(a, b) { it == ANY || 'の' in it && particles.startsWith("の") || particles.isEmpty() }) return true
        // The same two words the other way round: 撮った写真, 降る雨.
        val describes = if (particles.isEmpty()) first != a && first.last() in ADNOMINAL else ENDINGS.any { particles.startsWith(it) } && particles.last() !in "てで"
        return describes && second == b && find(b, a) { 'を' in it || 'が' in it }
    }

    /** Looks for the pair, also as the end of a longer noun (集合写真) and the start of a longer verb (撮り直す). */
    private inline fun find(first: String, second: String, test: (String) -> Boolean): Boolean {
        for (key in if (head(second) == second) listOf(second) else listOf(second, head(second))) {
            val pairs = firsts[key] ?: continue
            for (from in 0..maxOf(0, first.length - 2)) pairs[first.substring(from)]?.let { if (test(it)) return true }
        }
        return false
    }

    private fun fits(allowed: String, particles: String): Boolean =
        allowed == ANY || particles.isEmpty() || particles[0] in allowed ||
            // は and も take the place of を and が.
            ('を' in allowed || 'が' in allowed) && TOPICS.any { particles.startsWith(it) }

    companion object {
        const val ANY = "*"
        private val TOPICS = listOf("は", "も", "だけ", "しか", "とか", "でも", "さえ", "って", "なんて", "ばかり")
        private val ENDINGS = listOf("た", "だ", "てい", "でい", "てる", "でる", "てた", "でた", "ない", "れ", "られ", "せ", "させ")

        /** How a verb or an adjective ends when a noun follows it. */
        private const val ADNOMINAL = "うくぐすつぬぶむるいた"

        /** Verbs that can stand without kana of their own, as in 着た. Any other single kanji is a noun. */
        private const val BARE = "着見得経寝煮似出診観"

        private fun isHiragana(c: Char) = c in 'ぁ'..'ゟ'

        /** [word] without the kana at its end. A word in kana stays whole. */
        internal fun stem(word: String): String = word.trimEnd(::isHiragana).ifEmpty { word }

        private fun head(stem: String): String = stem.takeWhile { !isHiragana(it) }.ifEmpty { stem }

        /** Lines of `second<TAB>particles<TAB>firsts`, with spaces between the first words. */
        fun parse(lines: Sequence<String>): Pairs = Pairs().apply {
            for (line in lines) {
                val p = line.split('\t')
                if (line.startsWith("#") || p.size != 3) continue
                for (first in p[2].split(' ')) {
                    if (first.isEmpty()) continue
                    add(first, p[0], p[1])
                    // お茶 is one word or two, depending on the dictionary.
                    if (first.length > 1 && first[0] in "おご" && !isHiragana(first[1])) add(first.substring(1), p[0], p[1])
                }
            }
        }
    }
}
