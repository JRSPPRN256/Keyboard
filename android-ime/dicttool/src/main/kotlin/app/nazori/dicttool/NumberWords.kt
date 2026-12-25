package app.nazori.dicttool

/**
 * Numbers with a counter, such as 三時 and 3時.
 *
 * Mozc puts these together from a number and a counter when it converts. Here each one is a word, so that
 * the change of sound (いっぷん, さんぼん) is right and a trace can find it.
 */
object NumberWords {
    class Word(val reading: String, val kanji: String, val digits: String, val counter: String, val cost: Int)

    /** How the end of the number changes before a counter. */
    private enum class Sound { PLAIN, K, S, H }

    /** [four], [seven] and [nine] are the readings of those digits before this counter, most common first. */
    private class Counter(
        val text: String, val reading: String, val sound: Sound, val max: Int, val cost: Int,
        val four: String = "よん", val seven: String = "なな", val nine: String = "きゅう", val irregular: Map<Int, String> = emptyMap(), val from: Int = 1,
    )

    private val COUNTERS = listOf(
        Counter("時", "じ", Sound.PLAIN, 24, 3900, "よ", "しち", "く"),
        Counter("時半", "じはん", Sound.PLAIN, 24, 4300, "よ", "しち", "く"),
        Counter("時間", "じかん", Sound.PLAIN, 48, 4200, "よ", "しち なな", "く"),
        Counter("分", "ふん", Sound.H, 59, 4100),
        Counter("分間", "ふんかん", Sound.H, 59, 4900),
        Counter("秒", "びょう", Sound.PLAIN, 59, 4600),
        Counter("回", "かい", Sound.K, 99, 4000),
        Counter("回目", "かいめ", Sound.K, 99, 4500),
        Counter("階", "かい", Sound.K, 60, 4600, irregular = mapOf(3 to "さんがい")),
        Counter("個", "こ", Sound.K, 99, 4400),
        Counter("か月", "かげつ", Sound.K, 24, 4700),
        Counter("ヶ月", "かげつ", Sound.K, 24, 4600),
        Counter("ヶ所", "かしょ", Sound.K, 20, 5200),
        Counter("件", "けん", Sound.K, 99, 4900),
        Counter("限", "げん", Sound.PLAIN, 7, 4200, "よ よん"),
        Counter("限目", "げんめ", Sound.PLAIN, 7, 4700, "よ よん"),
        Counter("年", "ねん", Sound.PLAIN, 99, 4300, "よ"),
        Counter("年生", "ねんせい", Sound.PLAIN, 6, 4500, "よ"),
        Counter("年間", "ねんかん", Sound.PLAIN, 50, 4900, "よ"),
        Counter("週間", "しゅうかん", Sound.S, 20, 4500),
        Counter("週", "しゅう", Sound.S, 20, 5200),
        Counter("周", "しゅう", Sound.S, 50, 5300),
        Counter("人", "にん", Sound.PLAIN, 99, 4000, "よ", "しち なな", irregular = mapOf(1 to "ひとり", 2 to "ふたり")),
        Counter("名", "めい", Sound.PLAIN, 99, 4900),
        Counter("歳", "さい", Sound.S, 99, 4500, irregular = mapOf(20 to "はたち")),
        Counter("冊", "さつ", Sound.S, 50, 4900),
        Counter("点", "てん", Sound.S, 99, 4700),
        Counter("本", "ほん", Sound.H, 99, 4400),
        Counter("杯", "はい", Sound.H, 50, 4800),
        Counter("匹", "ひき", Sound.H, 50, 4900),
        Counter("泊", "はく", Sound.H, 14, 5000),
        Counter("発", "はつ", Sound.H, 50, 5200),
        Counter("枚", "まい", Sound.PLAIN, 99, 4400),
        Counter("番", "ばん", Sound.PLAIN, 99, 4500),
        Counter("番目", "ばんめ", Sound.PLAIN, 50, 4600),
        Counter("台", "だい", Sound.PLAIN, 50, 4900),
        Counter("度", "ど", Sound.PLAIN, 99, 4500),
        Counter("倍", "ばい", Sound.PLAIN, 50, 4700),
        Counter("割", "わり", Sound.PLAIN, 10, 4900, nine = "きゅう く"),
        Counter("位", "い", Sound.PLAIN, 99, 4500),
        Counter("円", "えん", Sound.PLAIN, 99, 4400, "よ"),
        Counter("連勝", "れんしょう", Sound.PLAIN, 20, 5300, from = 2),
        Counter("連敗", "れんぱい", Sound.PLAIN, 20, 5300, from = 2),
        Counter("対", "たい", Sound.PLAIN, 20, 5400),
        Counter("行", "ぎょう", Sound.PLAIN, 99, 5200),
        Counter("文字", "もじ", Sound.PLAIN, 99, 5000),
        Counter("キロ", "きろ", Sound.K, 99, 4700),
        Counter("パーセント", "ぱーせんと", Sound.H, 100, 5000),
        Counter("曲", "きょく", Sound.K, 50, 5000),
        Counter("話", "わ", Sound.PLAIN, 50, 5200),
        Counter("章", "しょう", Sound.S, 20, 5300),
        Counter("セット", "せっと", Sound.S, 20, 4900),
        Counter("日間", "にちかん", Sound.PLAIN, 31, 4900, seven = "しち なな", nine = "く", irregular = DAYS.mapValues { it.value + "かん" }),
        Counter("日", "にち", Sound.PLAIN, 31, 4300, seven = "しち なな", nine = "く", irregular = DAYS + (1 to "ついたち")),
    )

    private val DAYS: Map<Int, String>
        get() = "ふつか みっか よっか いつか むいか なのか ようか ここのか とおか".split(' ').withIndex().associate { (i, s) -> i + 2 to s } +
            mapOf(14 to "じゅうよっか", 20 to "はつか", 24 to "にじゅうよっか")

    private const val DIGITS = "一二三四五六七八九"
    private val PLAIN = listOf("いち", "に", "さん", "", "ご", "ろく", "", "はち")

    fun all(): List<Word> = COUNTERS.flatMap { c -> ((c.from..c.max) + ROUND.filter { c.max >= 99 }).flatMap { n -> words(n, c) } }

    /** Hundreds and thousands, for counters that go that far. */
    private val ROUND = (1..9).map { it * 100 } + (1..9).map { it * 1000 } + 10000

    private fun words(n: Int, c: Counter): List<Word> {
        val cost = c.cost + when { n <= 12 -> 0; n % 10 == 0 -> 300; n <= 31 -> 600; else -> 1100 }
        val special = c.irregular[n]
        val readings = if (special != null) listOf(special) else readings(n, c)
        return readings.mapIndexed { i, r -> Word(r, kanji(n), n.toString(), c.text, cost + i * 800) }
    }

    private fun kanji(n: Int): String = when {
        n == 10000 -> "一万"
        n >= 1000 -> (if (n == 1000) "" else DIGITS[n / 1000 - 1].toString()) + "千"
        n >= 100 -> (if (n == 100) "" else DIGITS[n / 100 - 1].toString()) + "百"
        else -> buildString {
            if (n >= 20) append(DIGITS[n / 10 - 1])
            if (n >= 10) append('十')
            if (n % 10 > 0) append(DIGITS[n % 10 - 1])
        }
    }

    private val HUNDREDS = listOf("ひゃく", "にひゃく", "さんびゃく", "よんひゃく", "ごひゃく", "ろっぴゃく", "ななひゃく", "はっぴゃく", "きゅうひゃく")
    private val THOUSANDS = listOf("せん", "にせん", "さんぜん", "よんせん", "ごせん", "ろくせん", "ななせん", "はっせん", "きゅうせん")

    private fun readings(n: Int, c: Counter): List<String> {
        if (n == 10000) return listOf("いちまん" + nasal(c))
        if (n >= 1000) return listOf(THOUSANDS[n / 1000 - 1] + nasal(c))
        if (n >= 100) {
            val h = HUNDREDS[n / 100 - 1]
            return listOf(if (c.sound == Sound.K || c.sound == Sound.H) h.dropLast(1) + "っ" + hard(c) else h + c.reading)
        }
        val tens = n / 10
        val ones = n % 10
        val head = when (tens) { 0 -> ""; 1 -> "じゅう"; 4 -> "よんじゅう"; 7 -> "ななじゅう"; 9 -> "きゅうじゅう"; else -> PLAIN[tens - 1] + "じゅう" }
        if (ones == 0) {
            if (c.sound == Sound.PLAIN) return listOf(head + c.reading)
            // じゅっかい is what people say. じっかい is the traditional form.
            val short = head.dropLast(2)
            return listOf(short + "ゅっ" + hard(c), short + "っ" + hard(c))
        }
        return when (ones) {
            4 -> c.four.split(' ').map { head + it + c.reading }
            7 -> c.seven.split(' ').map { head + it + c.reading }
            9 -> c.nine.split(' ').map { head + it + c.reading }
            3 -> listOf(head + "さん" + if (c.sound == Sound.H) voiced(c) else c.reading)
            1, 8 -> if (c.sound == Sound.PLAIN) listOf(head + PLAIN[ones - 1] + c.reading) else listOf(head + PLAIN[ones - 1].dropLast(1) + "っ" + hard(c))
            6 -> if (c.sound == Sound.K || c.sound == Sound.H) listOf(head + "ろっ" + hard(c)) else listOf(head + "ろく" + c.reading)
            else -> listOf(head + PLAIN[ones - 1] + c.reading)
        }.let { list ->
            // よんぷん, but よんほん.
            if (ones == 4 && c.text.startsWith("分")) list.map { it.dropLast(c.reading.length) + hard(c) } else list
        }
    }

    /** After っ: ふん becomes ぷん. */
    private fun hard(c: Counter): String = if (c.sound == Sound.H) "ぱぴぷぺぽ"["はひふへほ".indexOf(c.reading[0]).coerceAtLeast(0)] + c.reading.drop(1) else c.reading

    /** After さん: ほん becomes ぼん, but ふん and はく become ぷん and ぱく. */
    private fun voiced(c: Counter): String =
        if (c.text[0] in "分泊発パ") hard(c) else "ばびぶべぼ"["はひふへほ".indexOf(c.reading[0])] + c.reading.drop(1)

    private fun nasal(c: Counter): String = if (c.sound == Sound.H) voiced(c) else c.reading
}
