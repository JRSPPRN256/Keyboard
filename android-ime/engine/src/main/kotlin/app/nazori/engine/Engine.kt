package app.nazori.engine

import java.nio.ByteBuffer

/** The dictionary files, as made by `dicttool`. */
class EngineData(
    val grammar: ByteBuffer,
    val japanese: ByteBuffer,
    val english: ByteBuffer,
    val traceJapanese: ByteBuffer,
    /** Letters last to first. */
    val traceFunctional: ByteBuffer,
    val traceEnglish: ByteBuffer,
)

/** Conversion and trace decoding with the user's words, history and genres mixed in. */
class Engine(data: EngineData, private val history: History = History(null)) {
    private val grammar = Grammar(data.grammar)
    private val system = JaDictionary(data.japanese)
    private val english = EnDictionary(data.english)
    private val traceJapanese = LetterTrie(data.traceJapanese)
    private val traceFunctional = LetterTrie(data.traceFunctional)
    private val traceEnglish = LetterTrie(data.traceEnglish)

    private var user: List<UserWord> = emptyList()
    private var genres: List<Genre> = emptyList()

    private var japaneseBonus = IntIntMap()
    private var englishBonus = HashMap<String, Int>()
    private var traceBonus = HashMap<String, Int>()

    private lateinit var converter: Converter
    private lateinit var decoder: SwipeDecoder

    init { rebuild() }

    fun configure(user: List<UserWord>, genres: List<Genre>) {
        this.user = user
        this.genres = genres
        rebuild()
    }

    private fun rebuild() {
        japaneseBonus = IntIntMap()
        englishBonus = HashMap()
        traceBonus = HashMap()
        val extraJa = ArrayList<JaWord>()
        val extraEn = ArrayList<TraceWord>()
        val traceJa = ArrayList<TraceWord>()
        val traceEn = ArrayList<TraceWord>()

        fun japanese(reading: String, surface: String, cost: Int) {
            extraJa.add(JaWord(reading, grammar.noun, grammar.noun, cost, surface))
            for (v in Romaji.traceVariants(reading)) traceJa.add(TraceWord(v, reading, grammar.noun, grammar.noun, cost))
        }
        fun english(letters: String, surface: String, cost: Int) {
            extraEn.add(TraceWord(letters, surface, grammar.english, grammar.english, cost))
            traceEn.add(TraceWord(EnDictionary.mergeRuns(letters), surface, grammar.english, grammar.english, cost))
        }
        for (w in user) {
            if (w.isEnglish) english(w.reading, w.surface, USER_COST) else japanese(w.reading, w.surface, USER_COST)
        }
        for (g in genres) for (w in g.words) {
            if (w.isEnglish) {
                if (this.english.find(w.reading) >= 0) englishBonus.merge(w.reading, w.bonus, ::maxOf)
                else english(w.reading, w.surface, NEW_WORD_COST - w.bonus)
                traceBonus.merge(w.surface, w.bonus, ::maxOf)
            } else {
                val e = entry(w.reading, w.surface)
                if (e >= 0) japaneseBonus[e] = maxOf(japaneseBonus[e], w.bonus)
                else japanese(w.reading, w.surface, NEW_WORD_COST - w.bonus)
                traceBonus.merge(w.reading, w.bonus, ::maxOf)
            }
        }
        for ((k, n) in history.entries()) learn(k.first, k.second, n)

        val ja = listOf(system) + if (extraJa.isEmpty()) emptyList() else listOf(JaDictionary(JaDictionary.build(extraJa)))
        val en = listOf(english) + if (extraEn.isEmpty()) emptyList() else listOf(EnDictionary(LetterTrie.build(extraEn)))
        converter = Converter(grammar, ja, en, object : Converter.Bonus {
            override fun japanese(dictionary: Int, entry: Int) = if (dictionary == 0) japaneseBonus[entry] else 0
            override fun english(key: String) = englishBonus[key] ?: 0
        })
        decoder = SwipeDecoder(
            grammar,
            listOf(traceJapanese) + if (traceJa.isEmpty()) emptyList() else listOf(LetterTrie(LetterTrie.build(traceJa))),
            traceFunctional,
            listOf(traceEnglish) + if (traceEn.isEmpty()) emptyList() else listOf(LetterTrie(LetterTrie.build(traceEn))),
        )
    }

    /** Entry of the system dictionary for this reading and surface, or -1. */
    private fun entry(reading: String, surface: String): Int {
        val r = system.find(reading)
        if (r < 0) return -1
        for (e in system.entryStart(r) until system.entryStart(r + 1)) if (system.surface(r, e) == surface) return e
        return -1
    }

    private fun learn(reading: String, surface: String, count: Int) {
        val bonus = History.bonus(count)
        if (reading.isNotEmpty() && reading.all { it in 'a'..'z' || it in 'A'..'Z' }) {
            englishBonus.merge(reading.lowercase(), bonus, ::maxOf)
            traceBonus.merge(surface, bonus, ::maxOf)
            return
        }
        val e = entry(reading, surface)
        if (e >= 0) japaneseBonus[e] = maxOf(japaneseBonus[e], bonus)
        traceBonus.merge(reading, bonus, ::maxOf)
    }

    /** Remembers a choice, and uses it from now on. */
    fun record(token: Token) {
        if (token.lang == Lang.OTHER || token.reading.isEmpty()) return
        history.record(token.reading, token.surface)
        learn(token.reading, token.surface, history.entries()[token.reading to token.surface] ?: 1)
    }

    fun saveHistory() = history.save()

    fun clearHistory() { history.clear(); rebuild() }

    fun convert(input: ConverterInput): Conversion = converter.convert(input)

    fun candidates(input: ConverterInput, conversion: Conversion, segment: Int): List<Candidate> =
        converter.candidates(input, conversion, segment)

    fun decode(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry, context: Lang): List<SwipeGuess> =
        decoder.decode(xs, ys, count, keys, context) { _, text -> (traceBonus[text] ?: 0) / 500f * 0.8f }

    companion object {
        private const val USER_COST = 2500
        private const val NEW_WORD_COST = 8000
    }
}
