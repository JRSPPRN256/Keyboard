package app.nazori.engine

import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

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

    private var user: Set<UserWord> = emptySet()
    private var genres: List<Genre> = emptyList()

    /** The conversion of the general dictionary alone. */
    private val plain = Converter(grammar, listOf(system), listOf(english))
    private val usual = ConcurrentHashMap<String, Int>()

    /** Words of the user and of the genres that the general dictionary does not have. */
    private var extra: JaDictionary? = null
    /** For the entries of [system] and of [extra]. */
    private var japaneseBonus = arrayOf(IntIntMap(), IntIntMap())
    private var englishBonus = HashMap<String, Int>()
    private var traceBonus = HashMap<String, Int>()

    private lateinit var converter: Converter
    private lateinit var decoder: SwipeDecoder

    init { rebuild() }

    fun configure(user: List<UserWord>, genres: List<Genre>) {
        this.user = user.toSet()
        this.genres = genres
        rebuild()
    }

    /** Does the slow part of [configure] for many new words. May run on another thread. */
    fun prepare(words: List<UserWord>) = words.forEach { if (!it.isEnglish) usualCost(it.reading) }

    private fun rebuild() {
        japaneseBonus = arrayOf(IntIntMap(), IntIntMap())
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
            if (w.isEnglish) { english(w.reading, w.surface, USER_ENGLISH_COST); continue }
            val e = entry(system, w.reading, w.surface)
            if (e >= 0) japaneseBonus[0][e] = USER_BONUS else japanese(w.reading, w.surface, userCost(w.reading))
        }
        for (g in genres) for (w in g.words) {
            if (w.isEnglish) {
                if (this.english.find(w.reading) >= 0) englishBonus.merge(w.reading, w.bonus, ::maxOf)
                else english(w.reading, w.surface, NEW_WORD_COST - w.bonus)
                traceBonus.merge(w.surface, w.bonus, ::maxOf)
            } else {
                val e = entry(system, w.reading, w.surface)
                if (e >= 0) japaneseBonus[0][e] = maxOf(japaneseBonus[0][e], w.bonus)
                else japanese(w.reading, w.surface, NEW_WORD_COST - w.bonus)
                traceBonus.merge(w.reading, w.bonus, ::maxOf)
            }
        }
        extra = if (extraJa.isEmpty()) null else JaDictionary(JaDictionary.build(extraJa))
        for ((k, n) in history.entries()) learn(k.first, k.second, n)

        val ja = listOfNotNull(system, extra)
        val en = listOf(english) + if (extraEn.isEmpty()) emptyList() else listOf(EnDictionary(LetterTrie.build(extraEn)))
        converter = Converter(grammar, ja, en, object : Converter.Bonus {
            override fun japanese(dictionary: Int, entry: Int) = japaneseBonus[dictionary][entry]
            override fun english(key: String) = englishBonus[key] ?: 0
        })
        decoder = SwipeDecoder(
            grammar,
            listOf(traceJapanese) + if (traceJa.isEmpty()) emptyList() else listOf(LetterTrie(LetterTrie.build(traceJa))),
            traceFunctional,
            listOf(traceEnglish) + if (traceEn.isEmpty()) emptyList() else listOf(LetterTrie(LetterTrie.build(traceEn))),
        )
    }

    /** Entry of [dictionary] for this reading and surface, or -1. */
    private fun entry(dictionary: JaDictionary, reading: String, surface: String): Int {
        val r = dictionary.find(reading)
        if (r < 0) return -1
        for (e in dictionary.entryStart(r) until dictionary.entryStart(r + 1)) if (dictionary.surface(r, e) == surface) return e
        return -1
    }

    /**
     * What a word of the user costs. When its reading is also everyday Japanese, such as くわしく, that stays first
     * and the word comes after it, until the user picks the word. Otherwise the word comes first.
     */
    private fun userCost(reading: String): Int {
        val usual = usualCost(reading)
        return if (usual < EVERYDAY) maxOf(USER_COST, usual + BEHIND) else USER_COST
    }

    /** What a noun may cost to be as likely for [reading] as the result of the general dictionary. */
    private fun usualCost(reading: String): Int = usual.getOrPut(reading) {
        plain.convert(ConverterInput(listOf(Span(reading, SpanKind.JA)))).cost - grammar.cost(0, grammar.noun) - grammar.cost(grammar.noun, 0)
    }

    private fun learn(reading: String, surface: String, count: Int) {
        val bonus = History.bonus(count)
        if (reading.isNotEmpty() && reading.all { it in 'a'..'z' || it in 'A'..'Z' }) {
            englishBonus.merge(reading.lowercase(), bonus, ::maxOf)
            traceBonus.merge(surface, bonus, ::maxOf)
            return
        }
        // For a word of the user, one choice is enough: it also makes up for what the word costs more than the usual one.
        val registered = UserWord(reading, surface) in user
        for ((d, dictionary) in listOfNotNull(system, extra).withIndex()) {
            val e = entry(dictionary, reading, surface)
            if (e < 0) continue
            val all = if (registered) bonus + maxOf(0, dictionary.cost(e) - usualCost(reading)) else bonus
            japaneseBonus[d][e] = maxOf(japaneseBonus[d][e], all)
        }
        traceBonus.merge(reading, bonus, ::maxOf)
    }

    /** Remembers a choice, and uses it from now on. */
    fun record(token: Token) {
        if (token.lang == Lang.OTHER || token.reading.isEmpty()) return
        history.record(token.reading, token.surface)
        learn(token.reading, token.surface, history.entries()[token.reading to token.surface] ?: 1)
    }

    /** Puts [word] first for its reading, as if it had been picked. Used for a word that was registered by hand. */
    fun prefer(word: UserWord) {
        history.record(word.reading, word.surface)
        history.save()
    }

    fun saveHistory() = history.save()

    fun clearHistory() { history.clear(); rebuild() }

    /** Whether [word], in lower case, is in the general English dictionary. */
    fun isEnglish(word: String): Boolean = word.all { it in 'a'..'z' } && english.find(word) >= 0

    fun convert(input: ConverterInput): Conversion = converter.convert(input)

    fun candidates(input: ConverterInput, conversion: Conversion, segment: Int): List<Candidate> =
        converter.candidates(input, conversion, segment)

    fun decode(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry, context: Lang): List<SwipeGuess> =
        decoder.decode(xs, ys, count, keys, context) { _, text -> (traceBonus[text] ?: 0) / 500f * 0.8f }

    /** A word that may follow what was just committed. [rid] is its part of speech, for the next round. */
    class Prediction(val surface: String, val reading: String, val rid: Int, val lang: Lang, internal val lid: Int = -1, internal val cost: Int = 0)

    /** Particles, auxiliary verbs and suffixes of the general dictionary, cheapest per surface. */
    private val functional: List<Prediction> by lazy {
        val best = HashMap<String, Pair<Int, Prediction>>()
        for (r in 0 until system.readings) {
            val reading = system.reading(r)
            if (reading.length > 4) continue
            for (e in system.entryStart(r) until system.entryStart(r + 1)) {
                if (!grammar.isFunctional(system.lid(e))) continue
                val surface = system.surface(r, e)
                if (surface.length > 4) continue
                val cost = system.cost(e)
                val old = best[surface]
                if (old == null || cost < old.first) {
                    best[surface] = cost to Prediction(surface, reading, system.rid(e), Lang.JA, system.lid(e), cost)
                }
            }
        }
        best.values.map { it.second }
    }


    /**
     * What is likely to come after a word whose part of speech is [rid]: the particles and
     * endings that attach to it, cheapest connection first. After English, common next words.
     */
    private val predictCache = ConcurrentHashMap<Triple<Int, Lang, Int>, List<Prediction>>()

    fun predict(rid: Int, lang: Lang, max: Int = 12): List<Prediction> =
        predictCache.getOrPut(Triple(rid, lang, max)) { predictUncached(rid, lang, max) }

    private fun predictUncached(rid: Int, lang: Lang, max: Int): List<Prediction> {
        if (lang == Lang.EN) {
            return listOf("the", "to", "and", "is", "a", "in", "of", "for", "with", "on", "I", "you")
                .filter { isEnglish(it.lowercase()) }
                .map { Prediction(it, it, grammar.english, Lang.EN) }
                .take(max)
        }
        if (lang != Lang.JA || rid <= 0) return emptyList()
        val scored = functional
            .map { p -> (grammar.cost(rid, p.lid) + p.cost) to p }
            .filter { grammar.cost(rid, it.second.lid) < 6000 }
            .sortedBy { it.first }
        if (scored.isEmpty()) return emptyList()
        val limit = scored.first().first + 3500
        val seen = HashSet<String>()
        return scored.filter { it.first <= limit && seen.add(it.second.surface) }
            .map { it.second }.take(max)
    }


    companion object {
        private const val USER_ENGLISH_COST = 2500
        private const val USER_COST = 5000
        private const val USER_BONUS = 1000
        private const val EVERYDAY = 5500
        private const val BEHIND = 100
        private const val NEW_WORD_COST = 8000
    }
}
