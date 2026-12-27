package app.nazori.engine

/** Punctuation written after Japanese text. English text always gets half-width marks. */
enum class PunctuationStyle(val comma: Char, val period: Char) {
    FULL_LATIN('，', '．'),
    JAPANESE('、', '。'),
    MIXED('，', '。'),
    HALF(',', '.');

    val label: String get() = "$comma $period"

    fun next(): PunctuationStyle = entries[(ordinal + 1) % entries.size]
}

/** The text field the composer writes to. */
interface Editor {
    fun commit(text: String)

    /** Shows [text] as not yet final. Characters [from, to) are the part being chosen. */
    fun compose(text: String, from: Int, to: Int)

    /** Up to [n] characters before the text being composed. */
    fun before(n: Int): String
}

/** One entry of the candidate bar. */
class Choice internal constructor(val text: String, internal val pick: Pick) {
    /** A fill-in prediction while typing: the current word plus what may follow it. */
    val isFill: Boolean get() = pick is Pick.Fill
}

internal sealed interface Pick {
    /** Another way to write [range]. */
    class Write(val candidate: Candidate, val range: Range) : Pick

    /** Another reading of the trace that is piece [piece], written as [candidate]. */
    class Retrace(val piece: Int, val guess: SwipeGuess, val candidate: Candidate) : Pick

    /** A word predicted after a commit. Picking it writes it and predicts again. */
    class Predict(val prediction: Engine.Prediction) : Pick

    /** While typing: commit the current word ([candidate]) together with [prediction], then predict again. */
    class Fill(val candidate: Candidate, val prediction: Engine.Prediction) : Pick
}

/**
 * Holds the text that is being typed, from the first key to the commit.
 * Everything is kept as the letters or readings that were entered, and converted again after each change.
 */
class Composer(private val engine: Engine, private val editor: Editor) {
    /** One piece of input. A trace is one piece, so that backspace removes it at once. */
    internal class Piece(var text: String, val kind: SpanKind, val guesses: List<SwipeGuess> = emptyList(), val shift: Boolean = false)

    /** The composing state before a commit, so that one commit can be taken back. */
    class Snapshot internal constructor(
        internal val pieces: List<Piece>, internal val pins: List<Pin>,
        internal val active: Range, internal val home: Range, internal val selected: Int,
    ) {
        val isEmpty: Boolean get() = pieces.isEmpty()
    }

    var punctuation = PunctuationStyle.FULL_LATIN

    /** Off for fields that ask not to be learned from. */
    var learns = true

    /** On for a field that takes the reading of a word: kana stay kana, and the letters as typed are the only other choice. */
    var readingOnly = false

    /** On for fields that hold web or mail addresses: `tanaka` before `@` and `co` after a dot stay letters. */
    var address = false

    /**
     * On: everything since the last commit stays open to conversion, however long it gets, with the marks in it.
     * Off: a mark commits what is before it, and long text is committed from the front.
     */
    var keepsAll = false

    /** Addresses have rules of their own for marks, and a reading has none. */
    private val keepsMarks: Boolean get() = keepsAll && !address && !readingOnly

    private val pieces = ArrayList<Piece>()
    private val pins = ArrayList<Pin>()
    private var input = ConverterInput(emptyList())
    private var conversion = Conversion(emptyList(), 0)
    /** The part being chosen: a segment, or what the user made of it with [resize]. */
    private var active = NOTHING
    /** The segment that [active] was before that. */
    private var home = NOTHING
    private var choices: List<Choice> = emptyList()

    /** The end of the last text that was written from here, its last words, and the part of speech at its end. */
    private var written = ""
    private var writtenParts: List<Part> = emptyList()
    private var rightmost = 0

    /** Index of the highlighted choice, or -1 while the best conversion is shown. */
    var selected = -1
        private set

    val isEmpty: Boolean get() = pieces.isEmpty()
    val candidates: List<Choice> get() = choices
    val composing: String get() = conversion.surface

    /** Reading of the part being chosen, as it would be registered for a new word. */
    val activeReading: String get() {
        if (isEmpty) return ""
        val typed = input.text.substring(active.start, active.end).lowercase()
        // A Japanese name that is in no dictionary is also taken for English, so that alone does not decide it.
        if (tokens(active).firstOrNull { it.lang != Lang.OTHER }?.lang == Lang.EN && engine.isEnglish(typed)) return typed
        return Romaji.toKana(typed).takeIf { it.all(Kana::isKana) } ?: typed
    }

    /** Language of the text just before the next input. */
    fun context(): Lang {
        conversion.segments.lastOrNull { it.lang != Lang.OTHER }?.let { return it.lang }
        return editorContext()
    }

    private fun editorContext(): Lang {
        for (c in editor.before(12).reversed()) {
            if (c == '\n') return Lang.OTHER
            if (Kana.isJapanese(c)) return Lang.JA
            if (c in 'a'..'z' || c in 'A'..'Z') return Lang.EN
        }
        return Lang.OTHER
    }

    /** What the next trace goes on from. */
    fun traceContext(): TraceContext {
        val segments = conversion.segments
        if (segments.isEmpty() || readingOnly) return TraceContext(editorContext(), writtenRid())
        val last = pieces.last()
        val lastStart = input.text.length - last.text.length
        var from = maxOf(0, segments.size - CONTEXT_SEGMENTS)
        while (segments[from].start > lastStart) from--
        val lang = segments.subList(0, from).lastOrNull { it.lang != Lang.OTHER }?.lang ?: input.context
        val rid = if (from > 0) segments[from - 1].tokens.last().rid else input.leftRid
        val near = input.from(segments[from].start, lang, rid, (input.written + parts(segments.subList(0, from))).takeLast(REMEMBERED))
        // A trace that was not touched since can still turn out to mean something else.
        val open = last.kind == SpanKind.JA && last.guesses.firstOrNull()?.text == last.text && pins.none { it.end > lastStart }
        return TraceContext(
            context(), segments.last().tokens.last().rid, near,
            if (open) last.guesses else null, if (open) near.withoutLast() else null,
        )
    }

    private fun parts(segments: List<Segment>): List<Part> = segments.flatMap { s -> s.tokens.flatMap { it.parts } }

    /** Remembers the end of [text], which is about to be written. [parts] are the last words, up to its end. */
    private fun wrote(text: String, rid: Int, parts: List<Part>) {
        written = text.takeLast(REMEMBERED)
        writtenParts = parts.takeLast(REMEMBERED)
        rightmost = rid
    }

    /** The words before the text being typed, or none when something else was written since. */
    private fun partsBefore(): List<Part> =
        if (written.isNotEmpty() && editor.before(written.length) == written) writtenParts else emptyList()

    /** Part of speech of the word before the text being typed, or 0 when it is not known. */
    private fun writtenRid(): Int {
        if (written.isNotEmpty() && editor.before(written.length) == written) return rightmost
        // Text that was there before: a word in kanji or katakana is most likely a noun.
        val last = editor.before(1).lastOrNull() ?: return 0
        return if (Kana.isJapanese(last) && last !in 'ぁ'..'ゟ') engine.noun else 0
    }

    /** Whether the text before the cursor is an address that goes on, so that everything is taken as typed. */
    private fun inAddress(): Boolean {
        if (!address) return false
        val last = editor.before(ADDRESS_LOOKBACK).takeLastWhile { !it.isWhitespace() }
        return last.all { it.code < 128 } && (last.any { it in ADDRESS_MARKS } || last.length == ADDRESS_LOOKBACK)
    }

    /** Adds a tapped key. `-` is the long vowel mark. Digits and symbols are kept as they are. */
    fun letter(c: Char) {
        if (inAddress() && isEmpty) { choices = emptyList(); editor.commit(c.toString()); return }
        choices = emptyList()
        val last = pieces.lastOrNull()
        when {
            last != null && last.kind == SpanKind.EN && inAddress() -> pieces[pieces.lastIndex] = Piece(last.text + c, SpanKind.EN)
            !Converter.isLetter(c) && c != '-' -> pieces.add(Piece(c.toString(), SpanKind.LITERAL))
            last != null && last.kind == SpanKind.AUTO -> last.text += c
            else -> pieces.add(Piece(c.toString(), SpanKind.AUTO))
        }
        update()
    }

    /** Adds the best of [guesses], which come from [Engine.decode]. [shift] capitalises an English word. */
    fun trace(guesses: List<SwipeGuess>, shift: Boolean = false) {
        // A trace that means nothing here changes nothing.
        if (isEmpty) choices = emptyList()
        if (readingOnly) {
            pieces.add(piece(guesses.firstOrNull { it.lang == Lang.JA } ?: return, guesses.filter { it.lang == Lang.JA }, false))
            update()
            return
        }
        if (inAddress()) {
            val letters = asLetters(guesses)
            pieces.add(piece(letters.firstOrNull() ?: return, letters, shift))
            update()
            return
        }
        val g = guesses.firstOrNull() ?: return
        g.before?.let { changed ->
            val last = pieces.removeAt(pieces.lastIndex)
            pieces.add(piece(changed, listOf(changed) + last.guesses.filter { it !== changed }, last.shift))
        }
        if (g.lang == Lang.EN && needsSpace()) pieces.add(Piece(" ", SpanKind.LITERAL))
        pieces.add(piece(g, guesses, shift))
        update()
    }

    private fun piece(g: SwipeGuess, guesses: List<SwipeGuess>, shift: Boolean): Piece {
        if (g.lang == Lang.JA) return Piece(g.text, SpanKind.JA, guesses, shift)
        return Piece(if (shift) g.text.replaceFirstChar { it.uppercaseChar() } else g.text, SpanKind.EN, guesses, shift)
    }

    /** Two English words in a row get a space between them. */
    private fun needsSpace(): Boolean {
        val before = if (isEmpty) editor.before(1).lastOrNull() else composing.lastOrNull()
        return before != null && (Converter.isLetter(before) || before in ",.!?;:" && (isEmpty || context() == Lang.EN))
    }

    /** Returns false when there is nothing being typed, so the caller writes the space itself. */
    fun space(): Boolean {
        if (isEmpty) { choices = emptyList(); return false }
        if (selected < 0 && endsInEnglish()) {
            pieces.add(Piece(" ", SpanKind.LITERAL))
            update()
        } else if (choices.count { !it.isFill } > 1) {
            // Space cycles the conversion candidates only, never the fill-in predictions.
            var next = selected
            do { next = (next + 1) % choices.size } while (choices[next].isFill)
            select(next)
        } else if (keepsMarks) {
            pieces.add(Piece(" ", SpanKind.LITERAL))
            update()
        } else {
            commit()
        }
        return true
    }

    private fun endsInEnglish(): Boolean {
        val last = conversion.segments.lastOrNull() ?: return false
        return when (last.lang) {
            Lang.EN -> last.tokens.last().lang != Lang.JA
            Lang.JA -> false
            // Digits and letters of an unfinished syllable follow the text before them.
            Lang.OTHER -> context() != Lang.JA
        }
    }

    /** Writes [mark] (`,` or `.`) in the style that fits the text, like [insert]. Other marks are written as they are. */
    fun punctuate(mark: Char) {
        choices = emptyList()
        if (address && (mark == '.' || inAddress()) && (if (isEmpty) context() != Lang.JA else pins.isEmpty())) { symbol(mark); return }
        val style = if (context() == Lang.EN) PunctuationStyle.HALF else punctuation
        val c = when (mark) { ',' -> style.comma; '.' -> style.period; else -> mark }
        insert(c.toString())
    }

    /** Writes [c] as it is, like [insert]. In an address, what was typed before a mark stays as typed too. */
    fun symbol(c: Char) {
        if (address && c in ADDRESS_MARKS && !isEmpty && pins.isEmpty()) {
            val text = pieces.joinToString("") { if (it.kind == SpanKind.JA) Romaji.toLetters(it.text) else it.text }
            clear()
            editor.commit(text)
        }
        insert(c.toString())
    }

    /** Writes a mark or an emoji as it is: into the text being typed when that stays open, or else after committing it. */
    fun insert(text: String) {
        if (keepsMarks && !isEmpty) {
            pieces.add(Piece(text, SpanKind.LITERAL))
            update()
            return
        }
        commit()
        choices = emptyList()
        editor.commit(text)
    }

    /** Returns false when there is nothing to delete here. */
    fun backspace(): Boolean {
        val last = pieces.lastOrNull()
        if (last == null) { choices = emptyList(); return false }
        val chosen = selected >= 0
        if (chosen) {
            // First undo the choice.
            pins.removeAll(active::touches)
        } else if (last.kind == SpanKind.AUTO && last.text.length > 1) {
            last.text = last.text.dropLast(1)
        } else {
            pieces.removeAt(pieces.lastIndex)
        }
        update(atEnd = !chosen)
        return true
    }

    /** Remembers what the user chose in the first [end] characters: the words, and those they stand next to. */
    private fun learn(end: Int = input.text.length) {
        val chosen = pins.filter { it.end <= end }
        if (!learns || chosen.isEmpty()) return
        for (p in chosen) engine.record(p.choice)
        // Words of one segment that were chosen one by one still belong together.
        var row = emptyList<Pin>()
        fun together() { if (row.size > 1) engine.recordTogether(row.map { it.choice }) }
        for (p in chosen.sortedBy { it.start }) {
            val last = row.lastOrNull()
            if (last != null && last.end == p.start && (p.end <= last.segment.end || last.start >= p.segment.start)) row = row + p
            else { together(); row = listOf(p) }
        }
        together()
        var first: Part? = null
        var firstChosen = false
        fun next(p: Part, isChosen: Boolean) {
            if (p.functional) return
            if (p.lang == Lang.OTHER) { if (p.surface.isNotBlank()) first = null; return }
            first?.let { if (isChosen || firstChosen) engine.recordPair(it.surface, p.surface) }
            first = p; firstChosen = isChosen
        }
        for (p in input.written) next(p, false)
        for (s in conversion.segments) for (t in s.tokens) {
            if (t.end > end) return
            for (p in t.parts) next(p, chosen.any { it.start <= t.start && t.end <= it.end })
        }
    }

    /** The app has taken the text the way it is shown, for example to send it. */
    fun leave() {
        learn()
        clear()
    }

    fun commit() {
        if (isEmpty) return
        learn()
        val text = composing
        val predicts = !readingOnly && !inAddress() && conversion.segments.lastOrNull { it.surface.isNotBlank() }?.isMark == false
        val last = conversion.segments.lastOrNull { it.lang != Lang.OTHER }
            ?.tokens?.lastOrNull { it.lang != Lang.OTHER }
        if (readingOnly) wrote(text, 0, emptyList())
        else wrote(text, conversion.segments.last().tokens.last().rid, input.written + parts(conversion.segments))
        clear()
        editor.commit(text)
        if (last != null && predicts) showPredictions(last.rid, last.lang)
    }

    /** After a commit, offers what may come next. Typing anything replaces these. */
    private fun showPredictions(rid: Int, lang: Lang) {
        val predicted = engine.predict(rid, lang).map { Choice(it.surface, Pick.Predict(it)) }
        choices = if (lang == Lang.JA && predicted.isNotEmpty()) {
            // Punctuation belongs among the choices, a little way in.
            val marks = listOf(punctuation.period, punctuation.comma).map { mark ->
                Choice(mark.toString(), Pick.Predict(Engine.Prediction(mark.toString(), "", 0, Lang.OTHER)))
            }
            predicted.take(4) + marks + predicted.drop(4)
        } else predicted
        selected = -1
    }

    /** Whether the predictions still fit when [text] is before the cursor. */
    fun follows(text: String): Boolean = written.isNotEmpty() && text.endsWith(written)

    /** Forgets the text being typed without writing it. */
    fun clear() {
        pieces.clear(); pins.clear()
        input = ConverterInput(emptyList()); conversion = Conversion(emptyList(), 0)
        choices = emptyList(); selected = -1; activate(NOTHING)
    }

    fun pick(index: Int) = select(index)

    /** Takes choice [index] for good. While words after it are open, the next one is up. After the last word, everything is committed. */
    fun decide(index: Int) {
        val isFill = choices.getOrNull(index)?.isFill
        select(index)
        val next = if (keepsAll && isFill == false) after() else null
        if (next == null) commit() else { activate(next); reopen() }
    }

    /** A space, a symbol or an emoji: there is nothing to choose. */
    private val Segment.isMark: Boolean get() = tokens.all { it.lang == Lang.OTHER && it.rid == 0 }

    private fun activate(range: Range) { active = range; home = range }

    /** Offers choices for a part that has become the active one. */
    private fun reopen() { selected = -1; refreshChoices(); show() }

    private val Segment.range: Range get() = Range(start, end)

    /** The segment with character [at] of the input. */
    private fun segmentAt(at: Int): Range = (conversion.segments.firstOrNull { it.end > at } ?: conversion.segments.last()).range

    private fun tokens(range: Range): List<Token> = conversion.tokens.filter { it.start >= range.start && it.end <= range.end }

    /** Whether [range] starts and ends where words do. */
    private fun isWhole(range: Range): Boolean =
        conversion.tokens.any { it.start == range.start } && conversion.tokens.any { it.end == range.end }

    /** What can be chosen after the active part: the rest of its segment, or the next one. */
    private fun after(): Range? =
        conversion.segments.firstOrNull { it.end > active.end && !it.isMark }?.let { Range(maxOf(it.start, active.end), it.end) }

    private fun before(): Range? =
        conversion.segments.lastOrNull { it.start < active.start && !it.isMark }?.let { Range(it.start, minOf(it.end, active.start)) }

    fun snapshot(): Snapshot = Snapshot(
        pieces.map { Piece(it.text, it.kind, it.guesses, it.shift) }, pins.toList(), active, home, selected,
    )

    fun restore(snapshot: Snapshot) {
        pieces.clear()
        pieces.addAll(snapshot.pieces.map { Piece(it.text, it.kind, it.guesses, it.shift) })
        pins.clear()
        pins.addAll(snapshot.pins)
        if (isEmpty) {
            clear()
            editor.compose("", 0, 0)
            return
        }
        convert()
        if (isWhole(snapshot.active) && isWhole(snapshot.home)) {
            active = snapshot.active
            home = snapshot.home
            selected = snapshot.selected
        } else {
            // What was learned since has put other words there.
            activate(segmentAt(snapshot.active.start))
            selected = -1
        }
        refreshChoices()
        show()
    }

    /**
     * Moves the choice to the segment at character [offset] of the composed text.
     * In a segment that is up already, it moves to the word there.
     */
    fun focus(offset: Int) {
        if (isEmpty) return
        var at = 0
        val token = conversion.tokens.firstOrNull { at += it.surface.length; offset < at } ?: conversion.tokens.last()
        val segment = segmentAt(token.start)
        val next = if (active != segment) segment else pieces(segment).firstOrNull { token.start < it.end } ?: segment
        if (next == active) return
        activate(next)
        reopen()
    }

    private fun pieces(range: Range): List<Range> = if (readingOnly) listOf(range) else engine.pieces(conversion, range)

    /** Moves the segment being chosen left or right. Returns false at either end. */
    fun moveFocus(delta: Int): Boolean {
        if (delta == 0 || isEmpty) return false
        val from = active
        repeat(kotlin.math.abs(delta)) { (if (delta > 0) after() else before())?.let(::activate) }
        if (active == from) return false
        reopen()
        return true
    }

    /** What [resize] goes through: the segment, wider and wider parts around it, and the words in it. */
    private fun sizes(): List<Range> {
        val segments = conversion.segments
        val at = segments.indexOfFirst { it.end > home.start }
        if (readingOnly || at < 0) return listOf(home)
        val first = (at - 1 downTo maxOf(0, at - WIDER)).takeWhile { !segments[it].isMark }.map { Range(segments[it].start, home.end) }
        val start = first.lastOrNull()?.start ?: home.start
        val last = segments.drop(at + 1).takeWhile { !it.isMark }.take(1).map { Range(start, it.end) }
        return (listOf(home) + first + last + pieces(home).reversed()).distinct()
    }

    /** Whether [resize] has anything to do. */
    val isResizable: Boolean get() = !isEmpty && sizes().size > 1

    /** Takes one more segment into the part being chosen. When there are no more, goes on with the single words, and then from the start. */
    fun resize() {
        if (isEmpty) return
        if (selected >= 0) {
            // A choice holds its words together. Without it, they can be taken apart again.
            pins.removeAll(active::touches)
            val start = active.start
            convert()
            activate(segmentAt(start))
        }
        val sizes = sizes()
        active = sizes[(sizes.indexOf(active) + 1) % sizes.size]
        reopen()
    }

    private fun select(index: Int) {
        val choice = choices.getOrNull(index) ?: return
        when (val p = choice.pick) {
            is Pick.Write -> {
                val segment = pins.find { it.start == p.range.start && it.end == p.range.end }?.segment
                    ?: segmentAt(p.range.start).takeIf { it.end >= p.range.end } ?: p.range
                pins.removeAll { active.touches(it) || p.range.touches(it) }
                pins.add(Pin(p.range.start, p.range.end, p.candidate, segment))
                convert()
                active = p.range
                selected = index
                show()
            }
            is Pick.Predict -> {
                if (!isEmpty) return
                val prediction = p.prediction
                choices = emptyList()
                wrote(prediction.surface, prediction.rid, partsBefore() + prediction.part)
                editor.commit(prediction.surface)
                if (prediction.lang != Lang.OTHER) showPredictions(prediction.rid, prediction.lang)
            }
            is Pick.Fill -> {
                if (isEmpty) return
                val prefix = conversion.tokens.takeWhile { it.end <= active.start }.joinToString("") { it.surface }
                val joiner = if (p.candidate.lang == Lang.EN) " " else ""
                val text = prefix + p.candidate.surface + joiner + p.prediction.surface
                pins.removeAll(active::touches)
                pins.add(Pin(active.start, active.end, p.candidate))
                convert()
                learn()
                val parts = input.written + parts(conversion.segments) + p.prediction.part
                clear()
                wrote(text, p.prediction.rid, parts)
                editor.commit(text)
                if (!readingOnly) showPredictions(p.prediction.rid, p.prediction.lang)
            }
            is Pick.Retrace -> {
                val old = pieces[p.piece]
                val start = pieces.take(p.piece).sumOf { it.text.length }
                val end = start + old.text.length
                val changed = piece(p.guess, old.guesses, old.shift)
                pieces[p.piece] = changed
                val moved = changed.text.length - old.text.length
                val others = pins.filter { it.end <= start } + pins.filter { it.start >= end }.map { it.movedBy(moved) }
                pins.clear()
                pins.addAll(others)
                // What was offered is what gets written, also when the text around it would make another word more likely.
                pins.add(Pin(start, start + changed.text.length, p.candidate))
                update(atEnd = false)
                if (p.piece < pieces.lastIndex) { activate(segmentAt(start)); reopen() }
            }
        }
    }

    private fun convert() {
        input = ConverterInput(pieces.map { Span(it.text, it.kind) }, pins.toList(), editorContext(), writtenRid(), partsBefore())
        conversion = if (readingOnly) asReading() else engine.convert(input)
    }

    /**
     * Converts after a change at the end only. In a long text, the words far before the end stay as they are.
     * So a key takes no longer the more there is.
     */
    private fun convertEnd() {
        val before = conversion.segments
        val length = pieces.sumOf { it.text.length }
        val settled = if (length <= LONG || readingOnly) emptyList() else before.takeWhile { it.end <= length - OPEN }
        if (settled.isEmpty()) return convert()
        input = ConverterInput(pieces.map { Span(it.text, it.kind) }, pins.toList(), editorContext(), writtenRid(), partsBefore())
        val last = settled.last()
        val lang = settled.lastOrNull { it.lang != Lang.OTHER }?.lang ?: input.context
        val rest = engine.convert(input.from(last.end, lang, last.tokens.last().rid, (input.written + parts(settled)).takeLast(REMEMBERED)))
        conversion = Conversion(settled + rest.segments.map { it.movedBy(last.end) }, rest.cost)
    }

    private fun asReading(): Conversion {
        val c = pins.lastOrNull()?.choice?.takeIf { it.lang == Lang.EN }?.let { letters() } ?: kana()
        return Conversion(listOf(Segment(listOf(Token(0, input.text.length, c.surface, c.reading, c.lang, 0, 0)))), 0)
    }

    private fun kana() = Romaji.toKana(input.text.lowercase()).let { Candidate(it, it, Lang.JA) }
    private fun letters() = input.text.lowercase().let { Candidate(it, it, Lang.EN) }

    /** After the input changed: convert again and offer choices for the last segment. [atEnd] tells that only its end changed. */
    private fun update(atEnd: Boolean = true) {
        val length = pieces.sumOf { it.text.length }
        pins.removeAll { it.end > length }
        if (isEmpty) {
            clear()
            editor.compose("", 0, 0)
            return
        }
        if (atEnd) convertEnd() else convert()
        if (!keepsAll) commitOldest()
        activate((conversion.segments.lastOrNull { !it.isMark } ?: conversion.segments.first()).range)
        reopen()
    }

    /** Keeps the text being typed short by committing whole pieces from the front. */
    private fun commitOldest() {
        if (input.text.length <= MAX_INPUT) return
        var cut = 0
        var surface = 0
        var rid = 0
        for (s in conversion.segments) {
            if (input.text.length - s.end < KEEP_INPUT) break
            cut = s.end
            surface += s.surface.length
            rid = s.tokens.last().rid
        }
        if (cut == 0) return
        val text = composing.substring(0, surface)
        var left = cut
        while (left > 0) {
            val p = pieces.first()
            if (p.text.length <= left) { left -= p.text.length; pieces.removeAt(0) } else {
                // An English trace is one segment, so only letters and kana are ever split.
                pieces[0] = Piece(p.text.substring(left), p.kind)
                left = 0
            }
        }
        learn(cut)
        val parts = input.written + parts(conversion.segments.filter { it.end <= cut })
        val moved = pins.filter { it.start >= cut }.map { it.movedBy(-cut) }
        pins.clear(); pins.addAll(moved)
        wrote(text, rid, parts)
        editor.commit(text)
        convert()
    }

    private fun refreshChoices() {
        if (isEmpty) { choices = emptyList(); return }
        val ways = if (readingOnly) listOf(kana(), letters()) else engine.candidates(input, conversion, active.start, active.end)
        val writes = ways.map { Choice(it.surface, Pick.Write(it, active)) }
        val traced = traceIn(active)
        val retraces = if (traced < 0) emptyList() else pieces[traced].let { t ->
            val start = pieces.take(traced).sumOf { it.text.length }
            // The words around the trace are shown with it, as in all the other choices.
            val before = tokens(Range(active.start, start)).joinToString("") { it.surface }
            val after = tokens(Range(start + t.text.length, active.end)).joinToString("") { it.surface }
            t.guesses.filter { !it.text.equals(t.text, ignoreCase = true) }
                .take(MAX_RETRACES).map { g -> preview(g, t.shift).let { Choice(before + it.surface + after, Pick.Retrace(traced, g, it)) } }
        }
        // Right after a trace, a wrong word is more likely than a wrong spelling of the right word, so other readings
        // come first. Fill-in predictions (current word + what may follow) sit after the leading candidates,
        // marked with ▸ so they are not mistaken for conversions of what was typed.
        val seen = HashSet<String>()
        // Several words have more ways to be written.
        val leading = if (pieces(active).size > 1) LEADING_WRITES * 2 else LEADING_WRITES
        choices = (writes.take(leading) + retraces.take(LEADING_RETRACES) + spanning() + fills(ways) +
            retraces.drop(LEADING_RETRACES) + writes.drop(leading))
            .filter { seen.add(it.text) }
    }

    /** Words that go over the edge between the active segment and the one before it. */
    private fun spanning(): List<Choice> {
        if (readingOnly || active != home) return emptyList()
        val before = before()?.takeIf { it.end == active.start } ?: return emptyList()
        // What the user chose is not taken apart.
        val whole = Range(before.start, active.end)
        if (pins.any(whole::touches)) return emptyList()
        return engine.spanning(input, conversion, whole.start, whole.end, active.start).map { Choice(it.surface, Pick.Write(it, whole)) }
    }

    /** The last trace in [range], or -1. When only a part of a trace is being chosen, the trace itself is right. */
    private fun traceIn(range: Range): Int {
        var found = -1
        var at = 0
        for ((i, p) in pieces.withIndex()) {
            val start = at
            at += p.text.length
            if (start >= range.start && at <= range.end && p.guesses.isNotEmpty()) found = i
        }
        return found
    }

    /**
     * Predictions that fill in what follows the word being typed, based on its best candidate.
     * Only for the last segment, which is where typing continues.
     */
    private fun fills(ways: List<Candidate>): List<Choice> {
        if (readingOnly || active.end != input.text.length || inAddress()) return emptyList()
        val base = ways.firstOrNull() ?: return emptyList()
        if (base.surface.isBlank() || base.lang == Lang.OTHER) return emptyList()
        val rid = if (base.rid > 0) base.rid
            else tokens(active).lastOrNull { it.lang != Lang.OTHER }?.rid ?: return emptyList()
        val joiner = if (base.lang == Lang.EN) " " else ""
        return engine.predict(rid, base.lang, MAX_FILLS)
            .filter { it.surface.isNotBlank() }
            .map { Choice("▸" + base.surface + joiner + it.surface, Pick.Fill(base, it)) }
    }

    /** How a guess is written when it is converted on its own. */
    private fun preview(g: SwipeGuess, shift: Boolean): Candidate {
        if (g.lang == Lang.EN || readingOnly) return piece(g, emptyList(), shift).let { Candidate(it.text, it.text, g.lang) }
        val tokens = engine.convert(ConverterInput(listOf(Span(g.text, SpanKind.JA)))).segments.flatMap { it.tokens }
        return Candidate(
            tokens.joinToString("") { it.surface }, g.text, Lang.JA, tokens.first().lid, tokens.last().rid, tokens.flatMap { it.parts },
        )
    }

    private fun show() {
        val from = conversion.tokens.takeWhile { it.end <= active.start }.sumOf { it.surface.length }
        editor.compose(composing, from, from + tokens(active).sumOf { it.surface.length })
    }

    companion object {
        private val NOTHING = Range(0, 0)
        /** How many segments [resize] adds before the one being chosen. */
        private const val WIDER = 3
        private const val MAX_INPUT = 60
        private const val KEEP_INPUT = 30
        /** In text longer than [LONG], only about the last [OPEN] characters are converted again after a key. */
        private const val LONG = 240
        private const val OPEN = 120
        private const val MAX_RETRACES = 6
        /** How many segments before a trace are converted again with each guess. */
        private const val CONTEXT_SEGMENTS = 2
        private const val REMEMBERED = 12
        private const val LEADING_WRITES = 2
        private const val LEADING_RETRACES = 3
        private const val MAX_FILLS = 6
        private const val ADDRESS_LOOKBACK = 24
        private const val ADDRESS_MARKS = ".@:/"

        /** [guesses] for a field that takes letters only: kana are written the way they were traced. */
        fun asLetters(guesses: List<SwipeGuess>): List<SwipeGuess> = guesses.map {
            if (it.lang == Lang.EN) it else SwipeGuess(Lang.EN, Romaji.toLetters(it.text), it.score, it.shape)
        }.distinctBy { it.text }
    }
}
