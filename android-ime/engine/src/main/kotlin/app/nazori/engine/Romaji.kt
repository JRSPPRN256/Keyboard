package app.nazori.engine

/** Romaji spellings of kana: one table for tapped input, and letter sequences for traced words. */
object Romaji {
    const val MAX_SYLLABLE = 4
    private const val CONSONANTS = "bcdfghjklmpqrstvwxyz"

    private val table = LinkedHashMap<String, String>()

    /** Spellings used when tracing, most common first. */
    private val traceSpellings = HashMap<String, MutableList<String>>()

    init {
        fun row(prefix: String, kana: String) {
            val vowels = "aiueo"
            kana.split(' ').forEachIndexed { i, k -> if (k != "_") add(prefix + vowels[i], k) }
        }
        row("", "あ い う え お")
        row("k", "か き く け こ"); row("g", "が ぎ ぐ げ ご")
        row("s", "さ _ す せ そ"); add("shi", "し"); add("si", "し"); add("ci", "し")
        row("z", "ざ _ ず ぜ ぞ"); add("ji", "じ"); add("zi", "じ")
        row("t", "た _ _ て と"); add("chi", "ち"); add("ti", "ち"); add("tsu", "つ"); add("tu", "つ")
        row("d", "だ ぢ づ で ど")
        row("n", "な に ぬ ね の")
        row("h", "は ひ _ へ ほ"); add("fu", "ふ"); add("hu", "ふ")
        row("b", "ば び ぶ べ ぼ"); row("p", "ぱ ぴ ぷ ぺ ぽ")
        row("m", "ま み む め も")
        row("y", "や _ ゆ いぇ よ")
        row("r", "ら り る れ ろ")
        add("wa", "わ"); add("wi", "うぃ"); add("we", "うぇ"); add("wo", "を")
        row("ky", "きゃ きぃ きゅ きぇ きょ"); row("gy", "ぎゃ ぎぃ ぎゅ ぎぇ ぎょ")
        add("sha", "しゃ"); add("shu", "しゅ"); add("she", "しぇ"); add("sho", "しょ")
        row("sy", "しゃ しぃ しゅ しぇ しょ")
        add("ja", "じゃ"); add("ju", "じゅ"); add("je", "じぇ"); add("jo", "じょ")
        row("jy", "じゃ じぃ じゅ じぇ じょ"); row("zy", "じゃ じぃ じゅ じぇ じょ")
        add("cha", "ちゃ"); add("chu", "ちゅ"); add("che", "ちぇ"); add("cho", "ちょ")
        row("ty", "ちゃ ちぃ ちゅ ちぇ ちょ"); row("cy", "ちゃ ちぃ ちゅ ちぇ ちょ")
        row("dy", "ぢゃ ぢぃ ぢゅ ぢぇ ぢょ")
        row("ny", "にゃ にぃ にゅ にぇ にょ"); row("hy", "ひゃ ひぃ ひゅ ひぇ ひょ")
        row("by", "びゃ びぃ びゅ びぇ びょ"); row("py", "ぴゃ ぴぃ ぴゅ ぴぇ ぴょ")
        row("my", "みゃ みぃ みゅ みぇ みょ"); row("ry", "りゃ りぃ りゅ りぇ りょ")
        add("fa", "ふぁ"); add("fi", "ふぃ"); add("fe", "ふぇ"); add("fo", "ふぉ"); add("fyu", "ふゅ")
        row("v", "ゔぁ ゔぃ ゔ ゔぇ ゔぉ")
        row("th", "てゃ てぃ てゅ てぇ てょ"); row("dh", "でゃ でぃ でゅ でぇ でょ")
        add("twu", "とぅ"); add("dwu", "どぅ")
        row("ts", "つぁ つぃ _ つぇ つぉ")
        add("kwa", "くぁ"); add("gwa", "ぐぁ"); add("qa", "くぁ"); add("qi", "くぃ"); add("qe", "くぇ"); add("qo", "くぉ")
        add("nn", "ん"); add("n'", "ん"); add("xn", "ん")
        add("-", "ー")
        for (p in listOf("x", "l")) {
            row(p, "ぁ ぃ ぅ ぇ ぉ"); add(p + "ya", "ゃ"); add(p + "yu", "ゅ"); add(p + "yo", "ょ")
            add(p + "tu", "っ"); add(p + "tsu", "っ"); add(p + "wa", "ゎ"); add(p + "ka", "ゕ"); add(p + "ke", "ゖ")
        }
        // Sounds that people trace with the plain spelling.
        traceSpellings["てぃ"] = mutableListOf("thi", "ti"); traceSpellings["でぃ"] = mutableListOf("dhi", "di")
        traceSpellings["とぅ"] = mutableListOf("twu", "tu"); traceSpellings["どぅ"] = mutableListOf("dwu", "du")
        traceSpellings["ん"] = mutableListOf("n"); traceSpellings["ー"] = mutableListOf("")
    }

    private fun add(romaji: String, kana: String) {
        table.putIfAbsent(romaji, kana)
        val list = traceSpellings.getOrPut(kana) { mutableListOf() }
        if (romaji[0] !in "xl" || list.isEmpty()) list.add(romaji)
    }

    private fun pack(s: CharSequence, from: Int, to: Int): Int {
        var v = 0
        for (i in from until to) {
            val c = s[i]
            val d = when (c) {
                in 'a'..'z' -> c - 'a' + 1
                '-' -> 27
                '\'' -> 28
                else -> return -1
            }
            v = v * 32 + d
        }
        return v
    }

    private val packed: Map<Int, ByteArray> =
        table.entries.associate { (r, k) -> pack(r, 0, r.length) to Kana.encode(k)!! }

    private val TSU = byteArrayOf(Kana.code('っ'))
    private val NN = byteArrayOf(Kana.code('ん'))

    /**
     * Calls [edge] for each reading that can start at [i]: how many characters it uses, and its kana.
     * A kana character in the input stands for itself.
     */
    inline fun edges(s: CharSequence, i: Int, limit: Int, edge: (length: Int, kana: ByteArray) -> Unit) {
        val single = singleEdge(s, i, limit)
        if (single != null) edge(1, single)
        for (len in 1..MAX_SYLLABLE) {
            if (i + len > limit) break
            val k = syllable(s, i, i + len) ?: continue
            edge(len, k)
        }
    }

    fun syllable(s: CharSequence, from: Int, to: Int): ByteArray? = packed[pack(s, from, to)]

    /** Readings that use one character and depend on the next one: a kana itself, `っ`, and `ん`. */
    fun singleEdge(s: CharSequence, i: Int, limit: Int): ByteArray? {
        val c = s[i]
        val k = Kana.code(c)
        if (k != 0.toByte()) return byteArrayOf(k)
        val next = if (i + 1 < limit) s[i + 1] else '\u0000'
        if (c == 'n') return if (next in 'a'..'z' && (next in "aiueoy")) null else NN
        if (c in CONSONANTS && (next == c || (c == 't' && next == 'c'))) return TSU
        return null
    }

    /** Greedy conversion for display. Letters that do not form kana stay as they are. */
    fun toKana(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            var used = 0
            for (len in MAX_SYLLABLE downTo 1) {
                if (i + len > s.length) continue
                // "nna" is read as n + na.
                if (len == 2 && s.startsWith("nn", i) && i + 2 < s.length && s[i + 2] in "aiueoy") continue
                val k = syllable(s, i, i + len) ?: continue
                out.append(Kana.decode(k)); used = len
                break
            }
            if (used == 0) {
                val k = singleEdge(s, i, s.length)
                if (k != null) out.append(Kana.decode(k)) else out.append(s[i])
                used = 1
            }
            i += used
        }
        return out.toString()
    }

    /** The usual spelling of [reading] in letters, for places that do not take kana. */
    fun toLetters(reading: String): String {
        val out = StringBuilder()
        var double = false
        for (unit in units(reading)) {
            val letters = if (unit == "っ") null else traceSpellings[unit]?.first()
            if (letters == null) {
                if (unit == "っ") double = true else out.append(unit)
                continue
            }
            if (double && letters.isNotEmpty() && letters[0] !in "aiueo") out.append(if (letters.startsWith("ch")) 't' else letters[0])
            double = false
            out.append(letters)
        }
        return out.toString()
    }

    /** Splits [reading] into the kana that have a spelling of their own, such as しゃ. */
    private fun units(reading: String): List<String> {
        val units = ArrayList<String>()
        var i = 0
        while (i < reading.length) {
            val two = if (i + 2 <= reading.length) reading.substring(i, i + 2) else null
            if (two != null && two in traceSpellings) { units.add(two); i += 2 } else { units.add(reading.substring(i, i + 1)); i++ }
        }
        return units
    }

    /**
     * Letter sequences a person may trace for [reading], with runs of the same letter merged.
     * Long vowel marks and `っ` add no letter of their own.
     */
    fun traceVariants(reading: String, max: Int = 8): List<String> {
        val units = units(reading)
        // One choice per kind of unit: a person writes し the same way everywhere in a word.
        val kinds = LinkedHashMap<String, List<String>>()
        for (u in units) {
            if (u in kinds) continue
            kinds[u] = when {
                // Also at the end: a verb stem such as なっ is traced as part of なった.
                u == "っ" -> listOf("")
                else -> traceSpellings[u] ?: return emptyList()
            }
        }
        val names = kinds.keys.toList()
        val pick = IntArray(names.size)
        val out = LinkedHashSet<String>()
        val index = names.withIndex().associate { (n, k) -> k to n }
        while (true) {
            val sb = StringBuilder()
            for (u in units) {
                for (c in kinds.getValue(u)[pick[index.getValue(u)]]) if (sb.isEmpty() || sb.last() != c) sb.append(c)
            }
            if (sb.isNotEmpty()) out.add(sb.toString())
            if (out.size >= max) break
            var p = 0
            while (p < names.size && pick[p] == kinds.getValue(names[p]).lastIndex) { pick[p] = 0; p++ }
            if (p == names.size) break
            pick[p]++
        }
        return out.toList()
    }
}
