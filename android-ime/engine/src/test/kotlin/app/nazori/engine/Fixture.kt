package app.nazori.engine

/** A tiny hand-made dictionary, so that these tests do not need the real one. */
object Fixture {
    const val NOUN = 1
    const val PARTICLE = 2
    const val VERB = 3
    const val AUX = 4
    const val NUMBER = 5
    const val COUNTER = 6
    const val PREFIX = 7
    const val SURU = 8
    const val DEPENDENT = 9
    const val TIME = 10
    private const val SIZE = 11

    val grammar = Grammar.build(
        SIZE, NOUN, NUMBER, 0, NOUN,
        ByteArray(SIZE) {
            when (it) {
                PARTICLE, AUX, COUNTER -> Grammar.FUNCTIONAL.toByte()
                PREFIX -> Grammar.PREFIX.toByte()
                NOUN -> Grammar.NOUN.toByte()
                TIME -> (Grammar.NOUN or Grammar.TIME).toByte()
                SURU -> Grammar.SURU.toByte()
                DEPENDENT -> Grammar.DEPENDENT.toByte()
                else -> 0
            }
        },
    ) { l, r ->
        when {
            l == 0 && r == 0 -> 0
            l == 0 && r in setOf(PARTICLE, AUX, COUNTER) -> 6000
            (l == VERB || l == AUX) && r == AUX -> 100
            l == VERB && r == 0 -> 3000
            r == AUX -> 5000
            l == NUMBER && r == COUNTER -> 0
            r == COUNTER -> 4000
            l == NOUN && r == PARTICLE -> 200
            l == NOUN && r == NOUN -> 2500
            l == PREFIX && r == NOUN -> 300
            else -> 1000
        }
    }

    private fun noun(reading: String, surface: String, cost: Int) = JaWord(reading, NOUN, NOUN, cost, surface)

    val japanese = listOf(
        noun("きょう", "今日", 3000), noun("きょう", "京", 5500), noun("きょう", "きょう", 6000),
        noun("あした", "明日", 3500), noun("てんき", "天気", 4000), noun("けんさく", "検索", 4200),
        noun("こんな", "こんな", 3500), noun("ほん", "本", 3500), noun("こーひー", "コーヒー", 4500),
        noun("がっこう", "学校", 3800), noun("かこう", "加工", 5000), noun("しゃしん", "写真", 4000),
        noun("ついか", "追加", 4000), noun("さめ", "鮫", 5000), noun("い", "胃", 6000), noun("にわ", "庭", 5000),
        noun("あめ", "雨", 4000), noun("あめ", "飴", 5200), noun("うで", "腕", 4500),
        JaWord("ふっ", VERB, VERB, 3800, "振っ"), JaWord("ふっ", VERB, VERB, 4300, "降っ"),
        JaWord("は", PARTICLE, PARTICLE, 800, "は"), JaWord("の", PARTICLE, PARTICLE, 700, "の"),
        JaWord("で", PARTICLE, PARTICLE, 900, "で"), JaWord("を", PARTICLE, PARTICLE, 800, "を"),
        JaWord("に", PARTICLE, PARTICLE, 850, "に"), JaWord("と", PARTICLE, PARTICLE, 950, "と"),
        JaWord("いき", VERB, VERB, 4000, "行き"), JaWord("まし", AUX, AUX, 800, "まし"), JaWord("た", AUX, AUX, 500, "た"),
        JaWord("がつ", COUNTER, COUNTER, 1500, "月"), JaWord("お", PREFIX, PREFIX, 2000, "お"),
        JaWord("し", SURU, SURU, 1000, "し"), JaWord("こと", DEPENDENT, DEPENDENT, 1500, "こと"), JaWord("らいしゅう", TIME, TIME, 4000, "来週"),
        noun("ひと", "人", 3000), noun("ひと", "一", 5000), noun("たんご", "単語", 4500), noun("たんご", "端午", 5000),
        noun("ひとり", "一人", 4000), noun("たび", "旅", 3000), noun("ひとりたび", "壱人旅", 13500), noun("はたび", "旗日", 3300),
    )

    val english = listOf(
        EnWord("I", 2000), EnWord("want", 3500), EnWord("to", 2200), EnWord("go", 3500), EnWord("the", 1800),
        EnWord("park", 5000), EnWord("Google", 5000), EnWord("meeting", 5000), EnWord("same", 4000),
        EnWord("don't", 3500), EnWord("hello", 5000), EnWord("no", 3000), EnWord("GPS", 6000),
    )

    fun data(): EngineData {
        fun trace(words: List<JaWord>) =
            words.flatMap { w -> Romaji.traceVariants(w.reading).map { TraceWord(it, w.reading, w.lid, w.rid, w.cost) } }
        val functional = setOf(PARTICLE, AUX, COUNTER)
        return EngineData(
            grammar,
            JaDictionary.build(japanese),
            EnDictionary.build(english, NOUN),
            LetterTrie.build(trace(japanese.filter { it.lid !in functional })),
            LetterTrie.build(trace(japanese.filter { it.lid in functional }).map { it.reversed() }),
            EnDictionary.buildTrace(english, NOUN),
            Pairs.parse(sequenceOf("# 組", "降\tが\t雨 雪", "振\tを\t腕")),
        )
    }

    fun engine() = Engine(data())

    class FakeEditor : Editor {
        val committed = StringBuilder()
        var composing = ""
        var active = ""
        override fun commit(text: String) { committed.append(text); composing = "" }
        override fun compose(text: String, from: Int, to: Int) { composing = text; active = text.substring(from, to) }
        override fun before(n: Int) = committed.takeLast(n).toString()
    }

    /** A clean trace through the keys of [letters]. */
    fun path(letters: String, layout: KeyLayout = KeyLayout.SWIPE): Triple<FloatArray, FloatArray, KeyGeometry> {
        val g = layout.geometry(108f, 150f)
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        for ((n, c) in letters.withIndex()) {
            val x = g.x[c - 'a']
            val y = g.y[c - 'a']
            if (n > 0) {
                val px = xs.last(); val py = ys.last()
                for (k in 1..9) { xs.add(px + (x - px) * k / 10); ys.add(py + (y - py) * k / 10) }
            }
            xs.add(x); ys.add(y)
        }
        return Triple(xs.toFloatArray(), ys.toFloatArray(), g)
    }

    fun Engine.trace(letters: String, context: Lang = Lang.OTHER) = trace(letters, TraceContext(context))

    fun Engine.trace(letters: String, before: TraceContext): List<SwipeGuess> {
        val (x, y, g) = path(letters)
        return decode(x, y, x.size, g, before)
    }
}
