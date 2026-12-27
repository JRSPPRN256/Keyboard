package app.nazori.engine

import java.util.PriorityQueue

enum class Lang { JA, EN, OTHER }

/** How one stretch of the input may be read. */
enum class SpanKind {
    /** Tapped letters: Japanese or English is decided by the lattice. */
    AUTO,

    /** Kana from a traced Japanese word. */
    JA,

    /** One English word, kept as it is. */
    EN,

    /** Digits, symbols and spaces, kept as they are. */
    LITERAL,
}

class Span(val text: String, val kind: SpanKind)

/** A surface the user chose for the characters [start, end) of the input. */
class Pin(val start: Int, val end: Int, val choice: Candidate)

class ConverterInput(
    val spans: List<Span>, val pins: List<Pin> = emptyList(), val context: Lang = Lang.OTHER,
    /** Part of speech of the word before the input, or 0 when it is not known. */
    val leftRid: Int = 0,
    /** The last words before the input, as far as they are known. */
    val written: List<Part> = emptyList(),
) {
    val text: String = spans.joinToString("") { it.text }
    internal val kinds = Array(text.length) { SpanKind.AUTO }
    /** Words may not cross a wall. `walls[i]` is true when there is one just before character i. */
    internal val walls = BooleanArray(text.length + 1)
    internal val pinAt = arrayOfNulls<Pin>(text.length + 1)
    internal val spanEnd = IntArray(text.length)

    init {
        var at = 0
        for (s in spans) {
            val end = at + s.text.length
            for (i in at until end) { kinds[i] = s.kind; spanEnd[i] = end }
            if (s.kind == SpanKind.EN || s.kind == SpanKind.LITERAL) { walls[at] = true; walls[end] = true }
            at = end
        }
        for (p in pins) { walls[p.start] = true; walls[p.end] = true; pinAt[p.start] = p }
    }

    /** The input with [more] at its end. */
    internal operator fun plus(more: Span) = ConverterInput(spans + more, pins, context, leftRid, written)

    internal fun withoutLast(): ConverterInput {
        val end = text.length - spans.last().text.length
        return ConverterInput(spans.dropLast(1), pins.filter { it.end <= end }, context, leftRid, written)
    }

    /** The input from character [start], which comes after the words in [written] and a word with the given language and part of speech. */
    internal fun from(start: Int, context: Lang, leftRid: Int, written: List<Part>): ConverterInput {
        val rest = ArrayList<Span>()
        var at = 0
        for (s in spans) {
            if (at >= start) rest.add(s) else if (at + s.text.length > start) rest.add(Span(s.text.substring(start - at), s.kind))
            at += s.text.length
        }
        return ConverterInput(rest, pins.filter { it.start >= start }.map { Pin(it.start - start, it.end - start, it.choice) }, context, leftRid, written)
    }
}

class Token(
    val start: Int,
    val end: Int,
    val surface: String,
    val reading: String,
    val lang: Lang,
    val lid: Int,
    val rid: Int,
    /** The words it is made of. There is more than one when the user chose a whole phrase. */
    val parts: List<Part> = emptyList(),
)

/** A phrase: one content word and the particles after it. Candidates are offered per segment. */
class Segment(val tokens: List<Token>) {
    val start = tokens.first().start
    val end = tokens.last().end
    val surface = tokens.joinToString("") { it.surface }
    val reading = tokens.joinToString("") { it.reading }
    val lang = tokens.firstOrNull { it.lang != Lang.OTHER }?.lang ?: Lang.OTHER

    /** The same words, [by] characters further on in the input. */
    internal fun movedBy(by: Int) =
        Segment(tokens.map { Token(it.start + by, it.end + by, it.surface, it.reading, it.lang, it.lid, it.rid, it.parts) })
}

class Conversion(val segments: List<Segment>, val cost: Int) {
    val surface: String = segments.joinToString("") { it.surface }
}

/** One word inside a candidate or a committed text. [functional] is true for particles and endings. */
class Part(val surface: String, val reading: String, val lang: Lang, val functional: Boolean)

/**
 * [lid] and [rid] are the parts of speech at its edges, or -1 for a plain noun.
 * [parts] are the words it is made of, or empty when it is only the kana or the letters as typed.
 */
class Candidate(
    val surface: String, val reading: String, val lang: Lang, val lid: Int = -1, val rid: Int = -1, val parts: List<Part> = emptyList(),
)

/** Weights of the lattice, in Mozc's cost units (500 per nat). */
class ConverterWeights(
    val switchToEnglish: Int = 1200,
    val switchToJapanese: Int = 700,
    val englishInEnglish: Int = -900,
    val japaneseInEnglish: Int = 2500,
    val englishAtStart: Int = 600,
    val gluedEnglish: Int = 4500,
    val unknownWord: Int = 4500,
    val unknownLetter: Int = 1700,
    val pendingLetter: Int = 2500,
    val unknownKana: Int = 9000,
    val singleLetterWord: Int = 2500,
    /** For a particle or an ending at the very start, where no Japanese comes before it. */
    val orphanEnding: Int = 2000,
    /** Spaces are only typed after English, so Japanese right before one is unlikely. */
    val japaneseBeforeSpace: Int = 3000,
    /** For one or two letters of English right after Japanese: they are more often a particle, such as と or の. */
    val shortEnglish: Int = 1000,
    /** For English that is also a particle, such as `to` and `no`, when Japanese follows without a space. */
    val particleAsEnglish: Int = 3000,
    /** Candidates with a particle or an ending are only offered up to this much above the best one. */
    val inflected: Int = 6000,
    /** The same for candidates made of several words. */
    val patchwork: Int = 3000,
    /** How much more a word may cost than another with the same sound, when it belongs to a word near it. */
    val pair: Int = 4000,
    /** How much cheaper a text is for each pair of words that belong together. */
    val paired: Int = 1500,
)

/**
 * Finds the cheapest reading of the input as a mix of Japanese and English words.
 *
 * Positions are characters of the input. Romaji is matched against the dictionary while it is still
 * letters, so where a word ends and which language it is in are decided together.
 */
class Converter(
    private val grammar: Grammar,
    private val japanese: List<JaDictionary>,
    /** The first is the general one. The others hold the user's words, which are written as registered. */
    private val english: List<EnDictionary>,
    private val bonus: Bonus = Bonus.NONE,
    /** Pairs of words, the ones that count more first. */
    private val pairs: List<Pairs> = emptyList(),
    private val weights: ConverterWeights = ConverterWeights(),
) {
    /** Lower cost for words that the user or the chosen genres prefer. */
    interface Bonus {
        /** Entry [entry] of Japanese dictionary [dictionary]. */
        fun japanese(dictionary: Int, entry: Int): Int
        fun english(key: String): Int

        companion object {
            val NONE = object : Bonus {
                override fun japanese(dictionary: Int, entry: Int) = 0
                override fun english(key: String) = 0
            }
        }
    }

    private class Node(
        val start: Int, val end: Int, val lid: Int, val rid: Int, val cost: Int, val lang: Lang,
        val dictionary: Int, val readingId: Int, val entry: Int,
        private val fixedSurface: String?, private val fixedReading: String?,
        val functional: Boolean, val space: Boolean = false, val unknown: Boolean = false,
        private val chosen: List<Part> = emptyList(),
    ) {
        var total = Int.MAX_VALUE
        var previous: Node? = null
        val particle = lang == Lang.EN && end - start == 2 && fixedReading?.lowercase() in PARTICLES
        /** Language of the text so far: a space or a symbol keeps that of the word before it. */
        var context = lang
        fun surface(c: Converter): String = fixedSurface ?: c.japanese[dictionary].surface(readingId, entry)
        fun reading(c: Converter): String = fixedReading ?: c.japanese[dictionary].reading(readingId)
        fun parts(c: Converter): List<Part> = chosen.ifEmpty { listOf(Part(surface(c), reading(c), lang, functional)) }
        fun token(c: Converter) = Token(start, end, surface(c), reading(c), lang, lid, rid, parts(c))
        /** Whether another word of the dictionary can take its place. */
        val open get() = dictionary >= 0 && !functional
    }

    private class Lattice(val from: Int, val to: Int) {
        val ends = Array(to - from + 1) { ArrayList<Node>() }
        fun endingAt(i: Int): ArrayList<Node> = ends[i - from]
    }

    private fun boundary(at: Int, context: Lang, rid: Int = 0): Node =
        Node(at, at, rid, rid, 0, Lang.OTHER, -1, 0, 0, "", "", functional = false).also { it.total = 0; it.context = context }

    private fun link(p: Node, n: Node): Int {
        var c = grammar.cost(p.rid, n.lid)
        when (n.lang) {
            Lang.EN -> c += when {
                p.lang == Lang.EN -> weights.gluedEnglish
                p.context == Lang.EN -> weights.englishInEnglish
                p.context == Lang.JA -> if (p.space) 0 else weights.switchToEnglish + if (n.end - n.start <= 2) weights.shortEnglish else 0
                else -> weights.englishAtStart
            }
            Lang.JA -> c += when {
                p.lang == Lang.EN -> (if (n.functional) 0 else weights.switchToJapanese) + if (p.particle) weights.particleAsEnglish else 0
                p.context == Lang.EN -> weights.japaneseInEnglish
                n.functional && p.context == Lang.OTHER -> weights.orphanEnding
                else -> 0
            }
            Lang.OTHER -> if (p.lang == Lang.JA && n.space) c += weights.japaneseBeforeSpace
        }
        return c
    }

    /** Builds nodes for characters [from, to) and runs Viterbi from [left]. */
    private fun build(input: ConverterInput, from: Int, to: Int, left: Node, maxEntries: Int): Lattice {
        val lattice = Lattice(from, to)
        lattice.endingAt(from).add(left)
        // limit[i]: how far a word that starts at i can go before it meets a wall.
        val limit = IntArray(to - from + 1)
        limit[to - from] = to
        for (i in to - 1 downTo from) limit[i - from] = if (i + 1 == to || input.walls[i + 1]) i + 1 else limit[i + 1 - from]

        for (i in from until to) {
            val lefts = lattice.endingAt(i)
            if (lefts.isEmpty()) continue
            val end = limit[i - from]
            fun add(n: Node) {
                if (n.end > to) return
                for (p in lefts) {
                    val t = p.total + link(p, n) + n.cost
                    if (t < n.total) { n.total = t; n.previous = p }
                }
                if (n.lang == Lang.OTHER) n.context = n.previous!!.context
                lattice.endingAt(n.end).add(n)
            }
            val pin = input.pinAt[i]
            if (pin != null && pin.end <= to) {
                val c = pin.choice
                val lid = if (c.lid >= 0) c.lid else grammar.noun
                val rid = if (c.rid >= 0) c.rid else grammar.noun
                add(Node(pin.start, pin.end, lid, rid, 0, c.lang, -1, 0, 0, c.surface, c.reading, functional = false, chosen = c.parts))
                continue
            }
            when (input.kinds[i]) {
                SpanKind.LITERAL -> addLiteral(input, i, end, ::add)
                SpanKind.EN -> {
                    val s = input.text.substring(i, input.spanEnd[i])
                    add(Node(i, input.spanEnd[i], grammar.english, grammar.english, 0, Lang.EN, -1, 0, 0, s, s, functional = false))
                }
                SpanKind.AUTO, SpanKind.JA -> {
                    addJapanese(input, i, end, maxEntries, ::add)
                    if (input.kinds[i] == SpanKind.AUTO) addEnglish(input, i, end, ::add)
                }
            }
        }
        return lattice
    }

    private inline fun addLiteral(input: ConverterInput, i: Int, end: Int, add: (Node) -> Unit) {
        val s = input.text
        // An emoji is several characters, and some start with a digit.
        val whole = input.spanEnd[i].let { if (it - i > 1 && s[i + 1].code > 0x7f) it else i + 1 }
        if (whole == i + 1 && s[i].isDigit()) {
            var j = i
            while (j < end && s[j].isDigit()) j++
            val t = s.substring(i, j)
            add(Node(i, j, grammar.number, grammar.number, 0, Lang.OTHER, -1, 0, 0, t, t, functional = false))
        } else {
            val t = s.substring(i, whole)
            // After a space or a symbol a new sentence can start, so it connects like the edge of the text.
            add(Node(i, whole, 0, 0, 0, Lang.OTHER, -1, 0, 0, t, t, functional = false, space = s[i] == ' '))
        }
    }

    private fun addJapanese(input: ConverterInput, i: Int, end: Int, maxEntries: Int, add: (Node) -> Unit) {
        val s = input.text
        for (d in japanese.indices) {
            val dict = japanese[d]
            fun walk(at: Int, lo: Int, hi: Int, depth: Int) {
                if (at >= end || at - i > MAX_WORD) return
                Romaji.edges(s, at, end) { len, kana ->
                    var a = lo
                    var b = hi
                    var k = 0
                    while (k < kana.size) {
                        val n = dict.narrow(a, b, depth + k, kana[k])
                        if (n == JaDictionary.NONE) break
                        a = (n ushr 32).toInt(); b = n.toInt(); k++
                    }
                    if (k == kana.size) {
                        val r = dict.exact(a, b, depth + k)
                        if (r >= 0) addEntries(dict, d, r, i, at + len, maxEntries, add)
                        walk(at + len, a, b, depth + k)
                    }
                }
            }
            walk(i, 0, dict.readings, 0)
        }
        // Any kana can stand alone, so that every reading has a path.
        Romaji.edges(s, i, end) { len, kana ->
            val t = Kana.decode(kana)
            add(Node(i, i + len, grammar.noun, grammar.noun, weights.unknownKana, Lang.JA, -1, 0, 0, t, t, functional = false, unknown = true))
        }
    }

    private inline fun addEntries(dict: JaDictionary, d: Int, r: Int, start: Int, end: Int, max: Int, add: (Node) -> Unit) {
        val first = dict.entryStart(r)
        val last = minOf(dict.entryStart(r + 1), first + max)
        for (e in first until last) {
            val lid = dict.lid(e)
            val cost = dict.cost(e) - bonus.japanese(d, e)
            add(Node(start, end, lid, dict.rid(e), cost, Lang.JA, d, r, e, null, null, grammar.isFunctional(lid)))
        }
    }

    private inline fun addEnglish(input: ConverterInput, i: Int, end: Int, add: (Node) -> Unit) {
        val s = input.text
        if (!isLetter(s[i])) return
        for ((d, dict) in english.withIndex()) {
            var node = 0
            var j = i
            while (j < end && isLetter(s[j])) {
                node = dict.child(node, s[j])
                if (node < 0) break
                j++
                val w = dict.trie.wordStart(node)
                if (w == dict.trie.wordStart(node + 1)) continue
                val typed = s.substring(i, j)
                // One letter is a word only for "a" and "I", and rarely next to other letters.
                val single = if (j - i == 1) {
                    if (typed.lowercase() !in SINGLE) continue
                    weights.singleLetterWord
                } else 0
                val cost = dict.trie.cost(w) + single - bonus.english(typed.lowercase())
                val surface = if (d > 0 || isAbbreviation(dict.trie.text(w)) && typed.all { it.isLowerCase() }) dict.trie.text(w) else typed
                add(Node(i, j, grammar.english, grammar.english, cost, Lang.EN, -1, 0, 0, surface, typed, functional = false))
            }
        }
        // Letters that are in no dictionary: a new name, or a syllable that is not finished yet.
        var j = i
        while (j < end && isLetter(s[j]) && j - i < MAX_WORD) {
            j++
            val pending = j == s.length && j - i <= 2 && s.subSequence(i, j).all { it.isLowerCase() && it !in "aiueo" }
            val t = s.substring(i, j)
            if (pending) {
                add(Node(i, j, grammar.noun, grammar.noun, weights.pendingLetter * (j - i), Lang.OTHER, -1, 0, 0, t, t, functional = true))
            }
            if (j - i >= 2) {
                val cost = weights.unknownWord + weights.unknownLetter * (j - i)
                add(Node(i, j, grammar.english, grammar.english, cost, Lang.EN, -1, 0, 0, t, t, functional = false, unknown = true))
            } else if (!pending) {
                add(Node(i, j, grammar.english, grammar.english, weights.unknownWord * 2, Lang.EN, -1, 0, 0, t, t, functional = false, unknown = true))
            }
        }
    }

    fun convert(input: ConverterInput): Conversion {
        val n = input.text.length
        if (n == 0) return Conversion(emptyList(), 0)
        val lattice = build(input, 0, n, boundary(0, input.context, input.leftRid), CONVERT_ENTRIES)
        val end = boundary(n, Lang.OTHER)
        var best: Node? = null
        for (p in lattice.endingAt(n)) {
            val t = p.total + link(p, end)
            if (t < end.total || best == null) { end.total = t; best = p }
        }
        val path = ArrayList<Node>()
        var at: Node? = best
        while (at != null && at.end > 0) { path.add(at); at = at.previous }
        path.reverse()
        val pairs = pair(input, path)
        return Conversion(segments(path), end.total - pairs * weights.paired)
    }

    /** A word on the path or before it. [node] is its place on the path, or -1 when it cannot be changed. */
    private class Place(val surface: String, val functional: Boolean, val node: Int)

    /** Changes words on [path] to others with the same sound that belong to a word near them. Returns how many belong together. */
    private fun pair(input: ConverterInput, path: ArrayList<Node>): Int {
        if (pairs.isEmpty()) return 0
        var count = 0
        val places = ArrayList<Place?>()
        // Nothing belongs together across a symbol, which is null here. A space only separates English words.
        fun add(p: Part, node: Int) {
            if (p.lang != Lang.OTHER || p.functional || p.surface[0].isDigit()) places.add(Place(p.surface, p.functional, node))
            else if (p.surface.isNotBlank()) places.add(null)
        }
        for (p in input.written) add(p, -1)
        for ((i, n) in path.withIndex()) for (p in n.parts(this)) add(p, if (n.open) i else -1)
        for (j in 1 until places.size) {
            if (places[j]?.functional != false) continue
            val particles = StringBuilder()
            var near = 0
            for (i in j - 1 downTo 0) {
                val first = places[i] ?: break
                if (first.functional) { if (near == 0) particles.insert(0, first.surface); continue }
                if (++near > REACH) break
                if (near > 1) {
                    particles.clear()
                    var k = i + 1
                    while (places[k]!!.functional) particles.append(places[k++]!!.surface)
                    // Only a word with a particle after it goes on past the next word.
                    if (particles.isEmpty()) continue
                }
                if (pairs.any { join(path, places, i, j, particles.toString(), it) }) { count++; break }
            }
        }
        return count
    }

    /** Whether words [i] and [j] belong together by [pairs], if need be after a change to one or both of them. */
    private fun join(path: ArrayList<Node>, places: ArrayList<Place?>, i: Int, j: Int, particles: String, pairs: Pairs): Boolean {
        val a = places[i]!!
        val b = places[j]!!
        if (pairs.joins(a.surface, b.surface, particles)) return true
        val firsts = same(path, a)
        val seconds = same(path, b)
        if (firsts.none { pairs.isSecond(it.first?.surface(this) ?: a.surface) } && seconds.none { pairs.isSecond(it.first?.surface(this) ?: b.surface) }) return false
        var least = weights.pair + 1
        var first: Node? = null
        var second: Node? = null
        for ((n, extraN) in firsts) for ((m, extraM) in seconds) {
            if (extraN + extraM >= least) continue
            if (!pairs.joins(n?.surface(this) ?: a.surface, m?.surface(this) ?: b.surface, particles)) continue
            least = extraN + extraM; first = n; second = m
        }
        if (least > weights.pair) return false
        first?.let { path[a.node] = it; places[i] = Place(it.surface(this), false, a.node) }
        second?.let { path[b.node] = it; places[j] = Place(it.surface(this), false, b.node) }
        return true
    }

    /**
     * The word at [place] as it is (null), and the others with the same reading, each with what it costs more than that one.
     * A word in hiragana stays: it is mostly one that says little by itself, as in 人によって and 赤くなって.
     */
    private fun same(path: List<Node>, place: Place): List<Pair<Node?, Int>> {
        val out = arrayListOf<Pair<Node?, Int>>(null to 0)
        if (place.node < 0 || place.surface.all { it in 'ぁ'..'ゟ' }) return out
        val now = path[place.node]
        val left = path.getOrNull(place.node - 1)
        val right = path.getOrNull(place.node + 1)
        fun around(lid: Int, rid: Int) =
            (if (left == null) 0 else grammar.cost(left.rid, lid)) + (if (right == null) 0 else grammar.cost(rid, right.lid))
        val before = now.cost + around(now.lid, now.rid)
        val dict = japanese[now.dictionary]
        for (e in dict.entryStart(now.readingId) until dict.entryStart(now.readingId + 1)) {
            if (e == now.entry || grammar.isFunctional(dict.lid(e))) continue
            val cost = dict.cost(e) - bonus.japanese(now.dictionary, e)
            val extra = cost + around(dict.lid(e), dict.rid(e)) - before
            if (extra > weights.pair) continue
            out.add(Node(now.start, now.end, dict.lid(e), dict.rid(e), cost, Lang.JA, now.dictionary, now.readingId, e, null, null, false) to extra)
        }
        return out
    }

    private fun segments(path: Collection<Node>): List<Segment> {
        val out = ArrayList<Segment>()
        var tokens = ArrayList<Token>()
        var last: Node? = null
        for (n in path) {
            val p = last
            val joins = p != null && !p.space && !n.space &&
                (n.functional && (p.lang != Lang.OTHER || p.rid == grammar.number) ||
                    p.lang == Lang.JA && n.lang == Lang.JA && grammar.isPrefix(p.rid))
            if (!joins && tokens.isNotEmpty()) { out.add(Segment(tokens)); tokens = ArrayList() }
            tokens.add(n.token(this))
            last = n
        }
        if (tokens.isNotEmpty()) out.add(Segment(tokens))
        return out
    }

    private class Partial(val node: Node, val costAfter: Int, val next: Partial?) {
        val estimate = node.total.toLong() + costAfter
    }

    /** Other ways to write segment [index], best first. The words around it stay as they are. */
    fun candidates(input: ConverterInput, conversion: Conversion, index: Int, max: Int = 40): List<Candidate> {
        val segment = conversion.segments[index]
        // The current choice for this segment must not block the others.
        val open = ConverterInput(input.spans, input.pins.filter { it.end <= segment.start || it.start >= segment.end }, input.context, input.leftRid, input.written)
        val before = conversion.segments.getOrNull(index - 1)?.tokens?.last()
        var context = input.context
        for (s in conversion.segments.subList(0, index)) if (s.lang != Lang.OTHER) context = s.lang
        val left = boundary(segment.start, context, before?.rid ?: input.leftRid)
        val lattice = build(open, segment.start, segment.end, left, CANDIDATE_ENTRIES)
        val after = conversion.segments.getOrNull(index + 1)?.tokens?.first()
        val right = boundary(segment.end, Lang.OTHER, after?.lid ?: 0)

        val out = LinkedHashMap<String, Candidate>()
        val queue = PriorityQueue<Partial>(compareBy { it.estimate })
        for (p in lattice.endingAt(segment.end)) queue.add(Partial(p, link(p, right), null))
        val best = queue.peek()?.estimate ?: 0
        var steps = 0
        while (queue.isNotEmpty() && out.size < max && steps++ < MAX_STEPS) {
            val h = queue.poll()
            if (h.node.start == segment.start) {
                val nodes = generateSequence(h) { it.next }.map { it.node }.toList()
                if (h.estimate > best + limit(nodes)) continue
                val surface = nodes.joinToString("") { it.surface(this) }
                if (surface !in out) {
                    val lang = nodes.firstOrNull { it.lang != Lang.OTHER }?.lang ?: Lang.OTHER
                    out[surface] = Candidate(
                        surface, nodes.joinToString("") { it.reading(this) }, lang, nodes.first().lid, nodes.last().rid,
                        nodes.flatMap { it.parts(this) },
                    )
                }
                continue
            }
            for (p in lattice.endingAt(h.node.start)) {
                val longer = Partial(p, h.costAfter + h.node.cost + link(p, h.node), h)
                // Everything longer than one word has a limit, so there is no need to follow it further than that.
                if (longer.estimate <= best + maxOf(weights.inflected, weights.patchwork)) queue.add(longer)
            }
        }
        addPlainForms(open, segment, out)
        // What is shown now comes first, also when a word near it decided it.
        val shown = out.remove(segment.surface) ?: return out.values.toList()
        return listOf(shown) + out.values
    }

    /**
     * How much worse than the best candidate one may be. Words of the dictionary are always offered, however rare.
     * What is only put together from pieces is mostly nonsense, and would hide the rare words behind it.
     */
    private fun limit(nodes: List<Node>): Int = when {
        nodes.size == 1 && !nodes[0].unknown -> Int.MAX_VALUE
        nodes.none { it.unknown } && !nodes[0].functional && nodes.drop(1).all { it.functional } -> weights.inflected
        else -> weights.patchwork
    }

    /** Kana, and the letters as typed: always available, whatever the dictionaries say. */
    private fun addPlainForms(input: ConverterInput, segment: Segment, out: LinkedHashMap<String, Candidate>) {
        val typed = input.text.substring(segment.start, segment.end)
        val kana = Romaji.toKana(typed.lowercase())
        if (kana.all { Kana.isKana(it) }) {
            out.putIfAbsent(kana, Candidate(kana, kana, Lang.JA))
            val katakana = Kana.toKatakana(kana)
            out.putIfAbsent(katakana, Candidate(katakana, kana, Lang.JA))
        }
        if (typed.any { isLetter(it) } && typed.all { it.code < 128 }) {
            val listed = english.firstNotNullOfOrNull { d -> if (typed.all(::isLetter)) d.find(typed).takeIf { it >= 0 }?.let(d.trie::text) else null }
            for (t in listOfNotNull(typed, listed, typed.replaceFirstChar { it.uppercaseChar() }, typed.uppercase())) {
                out.putIfAbsent(t, Candidate(t, typed, Lang.EN))
            }
        }
    }

    companion object {
        private const val MAX_WORD = 40
        /** How many words back a pair is looked for. */
        private const val REACH = 3
        private const val CONVERT_ENTRIES = 24
        private const val CANDIDATE_ENTRIES = 160
        private const val MAX_STEPS = 6000
        private val SINGLE = setOf("a", "i")
        private val PARTICLES = setOf("to", "no", "de", "ni", "ha", "he", "ga", "mo", "ya", "ka", "ne", "yo", "na", "wo", "so")

        /** Written in capitals only, such as GPS. Other words keep the letters as they were typed. */
        private fun isAbbreviation(word: String): Boolean = word.length > 1 && word.all { it.isUpperCase() }

        internal fun isLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'
    }
}
