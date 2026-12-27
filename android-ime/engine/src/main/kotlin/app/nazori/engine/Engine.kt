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
    /** Words that belong together, to choose between words that sound the same. */
    val pairs: Pairs = Pairs(),
)

/** What a trace goes on from: the language and the part of speech of the last word, and the end of the text being typed. */
class TraceContext(
    val lang: Lang = Lang.OTHER, val rid: Int = 0, internal val input: ConverterInput? = null,
    /** The guesses of the trace just before, best first, and the text without it. */
    internal val last: List<SwipeGuess>? = null, internal val beforeLast: ConverterInput? = null,
)

/** Conversion and trace decoding with the user's words, history and genres mixed in. */
class Engine(private val data: EngineData, private val history: History = History(null)) {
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
    private var learnedPairs = Pairs()

    private var japanese = listOf(system)
    private var englishWords = listOf(english)
    private var japaneseTraces = listOf(traceJapanese)
    private var englishTraces = listOf(traceEnglish)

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
        japanese = listOfNotNull(system, extra)
        for ((k, n) in history.entries()) learn(k.first, k.second, n)
        learnedPairs = Pairs().apply { for ((first, second) in history.pairs()) add(first, second) }

        englishWords = listOf(english) + if (extraEn.isEmpty()) emptyList() else listOf(EnDictionary(LetterTrie.build(extraEn)))
        japaneseTraces = listOf(traceJapanese) + if (traceJa.isEmpty()) emptyList() else listOf(LetterTrie(LetterTrie.build(traceJa)))
        englishTraces = listOf(traceEnglish) + if (traceEn.isEmpty()) emptyList() else listOf(LetterTrie(LetterTrie.build(traceEn)))
        assemble()
    }

    /** Puts the dictionaries together with what was learned as one word. */
    private fun assemble() {
        val phrases = history.phrases().filter { it.lid in 0 until grammar.size && it.rid in 0 until grammar.size && Kana.encode(it.reading) != null }
        fun cost(p: Phrase) = maxOf(0, p.cost - History.bonus(p.count))
        val learned = if (phrases.isEmpty()) emptyList()
            else listOf(JaDictionary(JaDictionary.build(phrases.map { JaWord(it.reading, it.lid, it.rid, cost(it), it.surface) })))
        val traces = phrases.flatMap { p -> Romaji.traceVariants(p.reading).map { TraceWord(it, p.reading, p.lid, p.rid, cost(p)) } }
        converter = Converter(grammar, japanese + learned, englishWords, object : Converter.Bonus {
            // The cost of a phrase has its bonus in it.
            override fun japanese(dictionary: Int, entry: Int) = if (dictionary < japanese.size) japaneseBonus[dictionary][entry] else 0
            override fun english(key: String) = englishBonus[key] ?: 0
        }, listOf(learnedPairs, data.pairs), phrases.associate { it.reading to it.surface })
        decoder = SwipeDecoder(
            grammar, japaneseTraces + if (traces.isEmpty()) emptyList() else listOf(LetterTrie(LetterTrie.build(traces))), traceFunctional, englishTraces,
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
    private fun usualCost(reading: String): Int = usual.getOrPut(reading) { usualCost(reading, grammar.noun, grammar.noun) }

    private fun usualCost(reading: String, lid: Int, rid: Int): Int =
        plain.convert(ConverterInput(listOf(Span(reading, SpanKind.JA)))).cost - grammar.cost(0, lid) - grammar.cost(rid, 0)

    private fun learn(reading: String, surface: String, count: Int) {
        val bonus = History.bonus(count)
        if (reading.isNotEmpty() && reading.all { it in 'a'..'z' || it in 'A'..'Z' }) {
            englishBonus.merge(reading.lowercase(), bonus, ::maxOf)
            traceBonus.merge(surface, bonus, ::maxOf)
            return
        }
        // For a word of the user, one choice is enough: it also makes up for what the word costs more than the usual one.
        val registered = UserWord(reading, surface) in user
        for ((d, dictionary) in japanese.withIndex()) {
            val e = entry(dictionary, reading, surface)
            if (e < 0) continue
            val all = if (registered) bonus + maxOf(0, dictionary.cost(e) - usualCost(reading)) else bonus
            japaneseBonus[d][e] = maxOf(japaneseBonus[d][e], all)
        }
        traceBonus.merge(reading, bonus, ::maxOf)
    }

    /** Remembers the words of a choice, and prefers them from now on. */
    fun record(choice: Candidate) {
        val parts = choice.parts.ifEmpty { listOf(Part(choice.surface, choice.reading, choice.lang, false)) }
        val phrase = recordPhrase(parts)
        if (phrase && parts.count { !it.functional } == 1) return
        for (w in parts) {
            if (w.functional || w.lang == Lang.OTHER || w.reading.isEmpty()) continue
            // ひと in ひと単語 does not mean that 人 is to be written like that everywhere.
            if (phrase && w.surface == w.reading) continue
            history.record(w.reading, w.surface)
            learn(w.reading, w.surface, history.entries()[w.reading to w.surface] ?: 1)
        }
    }

    /** Remembers words that were chosen one by one as one word. */
    fun recordTogether(choices: List<Candidate>) {
        recordPhrase(choices.flatMap { c -> c.parts.ifEmpty { listOf(Part(c.surface, c.reading, c.lang, false)) } })
    }

    /**
     * Remembers a compound as one word, or a word that is in no dictionary, unless it already comes out like that.
     * Without this, it would be taken apart again the next time.
     */
    private fun recordPhrase(parts: List<Part>): Boolean {
        val words = parts.dropLastWhile { it.functional || it.lid >= 0 && (grammar.isDependent(it.lid) || grammar.isSuru(it.lid)) }
        if (words.isEmpty() || words.any { it.lang != Lang.JA || it.functional && !grammar.isNoun(it.lid) }) return false
        val reading = words.joinToString("") { it.reading }
        val surface = words.joinToString("") { it.surface }
        if (reading.length !in PHRASE_LENGTH || Kana.encode(reading) == null) return false
        if (words.size == 1 && japanese.any { entry(it, reading, surface) >= 0 }) {
            // Another way to write it was learned before, and this one is wanted now.
            if (history.phrases().any { it.reading == reading } && history.removePhrase(reading)) assemble()
            return false
        }
        val known = history.phrases().any { it.reading == reading }
        val now = converter.convert(ConverterInput(listOf(Span(reading, SpanKind.AUTO))))
        if (!known && now.surface == surface && now.segments.size == 1) return false
        val lid = words.first().lid.takeIf { it >= 0 } ?: grammar.noun
        val rid = words.last().rid.takeIf { it >= 0 } ?: grammar.noun
        history.recordPhrase(reading, surface, lid, rid, usualCost(reading, lid, rid))
        assemble()
        return true
    }

    /** Remembers that [second] was chosen after [first], or the other way round. */
    fun recordPair(first: String, second: String) {
        history.recordPair(first, second)
        learnedPairs.add(first, second)
    }

    /** Puts [word] first for its reading, as if it had been picked. Used for a word that was registered by hand. */
    fun prefer(word: UserWord) {
        history.record(word.reading, word.surface)
        history.save()
    }

    fun saveHistory() = history.save()

    fun clearHistory() { history.clear(); rebuild() }

    /** Part of speech of a noun. */
    val noun: Int get() = grammar.noun

    /** Whether [word], in lower case, is in the general English dictionary. */
    fun isEnglish(word: String): Boolean = word.all { it in 'a'..'z' } && english.find(word) >= 0

    fun convert(input: ConverterInput): Conversion = converter.convert(input)

    fun candidates(input: ConverterInput, conversion: Conversion, segment: Int): List<Candidate> =
        conversion.segments[segment].let { candidates(input, conversion, it.start, it.end) }

    fun candidates(input: ConverterInput, conversion: Conversion, start: Int, end: Int): List<Candidate> =
        converter.candidates(input, conversion, start, end)

    fun spanning(input: ConverterInput, conversion: Conversion, start: Int, end: Int, at: Int): List<Candidate> =
        converter.spanning(input, conversion, start, end, at)

    fun pieces(conversion: Conversion, range: Range): List<Range> = converter.pieces(conversion, range.start, range.end)

    /**
     * What a trace means, best first. [before] is the text it goes on from.
     * Runs on a worker thread: nothing may be learned or configured until it is done.
     */
    fun decode(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry, before: TraceContext = TraceContext()): List<SwipeGuess> {
        val guesses = decoder.decode(xs, ys, count, keys, before.lang, before.rid, MAX_GUESSES) { _, text -> (traceBonus[text] ?: 0) / 500f * 0.8f }
        return inContext(guesses, before).take(SHOWN_GUESSES)
    }

    /**
     * Orders Japanese guesses by how well the whole text converts with each of them. The decoder knows one part of speech
     * before the trace, and one form of each reading. The converter knows every word that the reading can be.
     */
    private fun inContext(guesses: List<SwipeGuess>, before: TraceContext): List<SwipeGuess> {
        if (guesses.none { it.lang == Lang.JA }) return guesses
        val input = before.input ?: ConverterInput(emptyList(), emptyList(), before.lang, before.rid)
        val base = if (input.text.isEmpty()) 0 else converter.convert(input).cost
        fun together(input: ConverterInput, g: SwipeGuess) = IN_CONTEXT * decoder.language(converter.convert(input + Span(g.text, SpanKind.JA)).cost - base)
        val ordered = guesses.map { g ->
            if (g.lang != Lang.JA) g else {
                val alone = g.score - IN_CONTEXT * g.language
                SwipeGuess(g.lang, g.text, alone + together(input, g), g.shape, g.language).also { it.alone = alone }
            }
        }.sortedBy { it.score }
        val last = before.last ?: return ordered
        val current = last.first()
        val start = before.beforeLast ?: return ordered
        if (current.lang != Lang.JA || ordered[0].lang != Lang.JA) return ordered
        var best = ordered[0]
        var least = best.score - REVISE
        for (p in last.drop(1).filter { it.lang == Lang.JA }.take(REVISED)) {
            val changed = start + Span(p.text, SpanKind.JA)
            for (g in ordered.filter { it.lang == Lang.JA }.take(REVISED)) {
                val score = p.alone - current.alone + g.alone + together(changed, g)
                if (score < least) {
                    least = score
                    best = SwipeGuess(g.lang, g.text, score, g.shape, g.language).also { it.alone = g.alone; it.before = p }
                }
            }
        }
        return if (best.before == null) ordered else listOf(best) + ordered.filter { it.text != best.text }
    }

    /** A word that may follow what was just committed. [rid] is its part of speech, for the next round. */
    class Prediction(val surface: String, val reading: String, val rid: Int, val lang: Lang, internal val lid: Int = -1, internal val cost: Int = 0) {
        internal val part: Part get() = Part(surface, reading, lang, functional = lang == Lang.JA)
    }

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
        /** Kana in what is learned as one word. */
        private val PHRASE_LENGTH = 3..20

        /** Guesses that are looked at in the text before them, and those that are offered. */
        private const val MAX_GUESSES = 24
        private const val SHOWN_GUESSES = 12

        /** A trace can change the one before it to one of its next guesses, when that is better by this much. */
        private const val REVISED = 4
        private const val REVISE = 0.3f

        /** How far the converter decides between Japanese guesses, from 0 for not at all to 1. */
        private const val IN_CONTEXT = 0.7f

        private const val USER_ENGLISH_COST = 2500
        private const val USER_COST = 5000
        private const val USER_BONUS = 1000
        private const val EVERYDAY = 5500
        private const val BEHIND = 100
        private const val NEW_WORD_COST = 8000
    }
}
