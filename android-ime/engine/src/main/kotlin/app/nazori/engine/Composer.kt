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
    /** Another way to write the active segment. */
    class Write(val candidate: Candidate) : Pick

    /** Another reading of the last trace. */
    class Retrace(val guess: SwipeGuess) : Pick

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
        internal val active: Int, internal val selected: Int,
    ) {
        val isEmpty: Boolean get() = pieces.isEmpty()
    }

    var punctuation = PunctuationStyle.FULL_LATIN

    /** Off for fields that ask not to be learned from. */
    var learns = true

    /** On for a field that takes the reading of a word: kana stay kana, and the letters as typed are the only other choice. */
    var readingOnly = false

    private val pieces = ArrayList<Piece>()
    private val pins = ArrayList<Pin>()
    private var input = ConverterInput(emptyList())
    private var conversion = Conversion(emptyList(), 0)
    private var active = 0
    private var choices: List<Choice> = emptyList()

    /** Index of the highlighted choice, or -1 while the best conversion is shown. */
    var selected = -1
        private set

    val isEmpty: Boolean get() = pieces.isEmpty()
    val candidates: List<Choice> get() = choices
    val composing: String get() = conversion.surface

    /** Reading of the part being chosen, as it would be registered for a new word. */
    val activeReading: String get() {
        val s = conversion.segments.getOrNull(active) ?: return ""
        val typed = input.text.substring(s.start, s.end).lowercase()
        // A Japanese name that is in no dictionary is also taken for English, so that alone does not decide it.
        if (s.lang == Lang.EN && engine.isEnglish(typed)) return typed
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

    /** Adds a tapped key. `-` is the long vowel mark. Digits and symbols are kept as they are. */
    fun letter(c: Char) {
        choices = emptyList()
        val last = pieces.lastOrNull()
        when {
            !Converter.isLetter(c) && c != '-' -> pieces.add(Piece(c.toString(), SpanKind.LITERAL))
            last != null && last.kind == SpanKind.AUTO -> last.text += c
            else -> pieces.add(Piece(c.toString(), SpanKind.AUTO))
        }
        update()
    }

    /** Adds the best of [guesses], which come from [Engine.decode]. [shift] capitalises an English word. */
    fun trace(guesses: List<SwipeGuess>, shift: Boolean = false) {
        choices = emptyList()
        if (readingOnly) {
            pieces.add(piece(guesses.firstOrNull { it.lang == Lang.JA } ?: return, guesses.filter { it.lang == Lang.JA }, false))
            update()
            return
        }
        val g = guesses.firstOrNull() ?: return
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

    /** Writes [mark] (`,` or `.`) in the style that fits the text, and commits. Other marks are written as they are. */
    fun punctuate(mark: Char) {
        choices = emptyList()
        val style = if (context() == Lang.EN) PunctuationStyle.HALF else punctuation
        val c = when (mark) { ',' -> style.comma; '.' -> style.period; else -> mark }
        commit()
        choices = emptyList()
        editor.commit(c.toString())
    }

    /** Returns false when there is nothing to delete here. */
    fun backspace(): Boolean {
        val last = pieces.lastOrNull()
        if (last == null) { choices = emptyList(); return false }
        if (selected >= 0) {
            // First undo the choice.
            pins.removeAll { it.start < activeEnd() && it.end > activeStart() }
        } else if (last.kind == SpanKind.AUTO && last.text.length > 1) {
            last.text = last.text.dropLast(1)
        } else {
            pieces.removeAt(pieces.lastIndex)
        }
        update()
        return true
    }

    fun commit() {
        if (isEmpty) return
        if (learns) for (p in pins) {
            engine.record(Token(p.start, p.end, p.choice.surface, p.choice.reading, p.choice.lang, 0, 0))
        }
        val text = composing
        val last = conversion.segments.lastOrNull { it.lang != Lang.OTHER }
            ?.tokens?.lastOrNull { it.lang != Lang.OTHER }
        clear()
        editor.commit(text)
        if (last != null && !readingOnly) showPredictions(last.rid, last.lang)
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

    /** Forgets the text being typed without writing it. */
    fun clear() {
        pieces.clear(); pins.clear()
        input = ConverterInput(emptyList()); conversion = Conversion(emptyList(), 0)
        choices = emptyList(); selected = -1; active = 0
    }

    fun pick(index: Int) = select(index)

    fun snapshot(): Snapshot = Snapshot(
        pieces.map { Piece(it.text, it.kind, it.guesses, it.shift) }, pins.toList(), active, selected,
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
        active = snapshot.active.coerceIn(0, conversion.segments.lastIndex)
        selected = snapshot.selected
        refreshChoices()
        show()
    }

    /** Moves the choice to the segment at character [offset] of the composed text. */
    fun focus(offset: Int) {
        var at = 0
        for ((i, s) in conversion.segments.withIndex()) {
            at += s.surface.length
            if (offset < at || i == conversion.segments.lastIndex) {
                if (i != active) { active = i; selected = -1; refreshChoices(); show() }
                return
            }
        }
    }

    /** Moves the segment being chosen left or right. Returns false at either end. */
    fun moveFocus(delta: Int): Boolean {
        if (delta == 0 || conversion.segments.isEmpty()) return false
        var next = active
        repeat(kotlin.math.abs(delta)) {
            var candidate = next + if (delta > 0) 1 else -1
            while (candidate in conversion.segments.indices && conversion.segments[candidate].surface.isBlank()) {
                candidate += if (delta > 0) 1 else -1
            }
            if (candidate !in conversion.segments.indices) return next != active
            next = candidate
        }
        if (next == active) return false
        active = next
        selected = -1
        refreshChoices()
        show()
        return true
    }

    private fun activeStart() = conversion.segments.getOrNull(active)?.start ?: 0
    private fun activeEnd() = conversion.segments.getOrNull(active)?.end ?: 0

    private fun select(index: Int) {
        val choice = choices.getOrNull(index) ?: return
        when (val p = choice.pick) {
            is Pick.Write -> {
                val start = activeStart()
                val end = activeEnd()
                pins.removeAll { it.start < end && it.end > start }
                pins.add(Pin(start, end, p.candidate))
                convert()
                active = conversion.segments.indexOfFirst { it.start <= start && start < it.end }.coerceAtLeast(0)
                selected = index
                show()
            }
            is Pick.Predict -> {
                if (!isEmpty) return
                val prediction = p.prediction
                choices = emptyList()
                editor.commit(prediction.surface)
                if (prediction.lang != Lang.OTHER) showPredictions(prediction.rid, prediction.lang)
            }
            is Pick.Fill -> {
                if (isEmpty) return
                val segment = conversion.segments.getOrNull(active) ?: return
                val prefix = conversion.segments.take(active).joinToString("") { it.surface }
                val joiner = if (p.candidate.lang == Lang.EN) " " else ""
                val text = prefix + p.candidate.surface + joiner + p.prediction.surface
                if (learns) engine.record(
                    Token(segment.start, segment.end, p.candidate.surface, p.candidate.reading, p.candidate.lang, 0, 0),
                )
                clear()
                editor.commit(text)
                if (!readingOnly) showPredictions(p.prediction.rid, p.prediction.lang)
            }
            is Pick.Retrace -> {
                val last = pieces.removeAt(pieces.lastIndex)
                if (last.guesses.isEmpty()) { pieces.add(last); return }
                pieces.add(piece(p.guess, last.guesses, last.shift))
                if (learns) engine.record(Token(0, 0, p.guess.text, p.guess.text, p.guess.lang, 0, 0))
                update()
            }
        }
    }

    private fun convert() {
        input = ConverterInput(pieces.map { Span(it.text, it.kind) }, pins.toList(), editorContext())
        conversion = if (readingOnly) asReading() else engine.convert(input)
    }

    private fun asReading(): Conversion {
        val c = pins.lastOrNull()?.choice?.takeIf { it.lang == Lang.EN }?.let { letters() } ?: kana()
        return Conversion(listOf(Segment(listOf(Token(0, input.text.length, c.surface, c.reading, c.lang, 0, 0)))), 0)
    }

    private fun kana() = Romaji.toKana(input.text.lowercase()).let { Candidate(it, it, Lang.JA) }
    private fun letters() = input.text.lowercase().let { Candidate(it, it, Lang.EN) }

    /** After the input changed: convert again and offer choices for the last segment. */
    private fun update() {
        val length = pieces.sumOf { it.text.length }
        pins.removeAll { it.end > length }
        if (isEmpty) {
            clear()
            editor.compose("", 0, 0)
            return
        }
        convert()
        commitOldest()
        active = conversion.segments.lastIndex
        while (active > 0 && conversion.segments[active].surface.isBlank()) active--
        selected = -1
        refreshChoices()
        show()
    }

    /** Keeps the text being typed short by committing whole pieces from the front. */
    private fun commitOldest() {
        if (input.text.length <= MAX_INPUT) return
        var cut = 0
        var surface = 0
        for (s in conversion.segments) {
            if (input.text.length - s.end < KEEP_INPUT) break
            cut = s.end
            surface += s.surface.length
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
        val moved = pins.filter { it.start >= cut }.map { Pin(it.start - cut, it.end - cut, it.choice) }
        pins.clear(); pins.addAll(moved)
        editor.commit(text)
        convert()
    }

    private fun refreshChoices() {
        val segment = conversion.segments.getOrNull(active)
        if (segment == null) { choices = emptyList(); return }
        val ways = if (readingOnly) listOf(kana(), letters()) else engine.candidates(input, conversion, active)
        val writes = ways.map { Choice(it.surface, Pick.Write(it)) }
        val last = pieces.last()
        val retraces = if (active == conversion.segments.lastIndex || segment.end == input.text.length) {
            last.guesses.filter { !it.text.equals(last.text, ignoreCase = true) }
                .take(MAX_RETRACES).map { Choice(preview(it), Pick.Retrace(it)) }
        } else emptyList()
        // Right after a trace, a wrong word is more likely than a wrong spelling of the right word.
        // Fill-in predictions (current word + what may follow) sit after the leading candidates,
        // marked with ▸ so they are not mistaken for conversions of what was typed.
        val seen = HashSet<String>()
        choices = (writes.take(LEADING_WRITES) + fills(segment, ways) + retraces + writes.drop(LEADING_WRITES))
            .filter { seen.add(it.text) }
    }

    /**
     * Predictions that fill in what follows the word being typed, based on its best candidate.
     * Only for the last segment, which is where typing continues.
     */
    private fun fills(segment: Segment, ways: List<Candidate>): List<Choice> {
        if (readingOnly || active != conversion.segments.lastIndex) return emptyList()
        val base = ways.firstOrNull() ?: return emptyList()
        if (base.surface.isBlank() || base.lang == Lang.OTHER) return emptyList()
        val rid = if (base.rid > 0) base.rid
            else segment.tokens.lastOrNull { it.lang != Lang.OTHER }?.rid ?: return emptyList()
        val joiner = if (base.lang == Lang.EN) " " else ""
        return engine.predict(rid, base.lang, MAX_FILLS)
            .filter { it.surface.isNotBlank() }
            .map { Choice("▸" + base.surface + joiner + it.surface, Pick.Fill(base, it)) }
    }

    /** How a guess would look when converted on its own. */
    private fun preview(g: SwipeGuess): String =
        if (g.lang == Lang.EN || readingOnly) g.text
        else engine.convert(ConverterInput(listOf(Span(g.text, SpanKind.JA)))).surface

    private fun show() {
        var from = 0
        for (i in 0 until active) from += conversion.segments[i].surface.length
        val to = from + (conversion.segments.getOrNull(active)?.surface?.length ?: 0)
        editor.compose(composing, from, to)
    }

    companion object {
        private const val MAX_INPUT = 60
        private const val KEEP_INPUT = 30
        private const val MAX_RETRACES = 6
        private const val LEADING_WRITES = 2
        private const val MAX_FILLS = 6
    }
}
