package app.nazori.engine

import app.nazori.engine.Fixture.trace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ComposerTest {
    @get:Rule val folder = TemporaryFolder()
    private val engine = Fixture.engine()
    private val editor = Fixture.FakeEditor()
    private val composer = Composer(engine, editor)

    private fun type(s: String) = s.forEach { if (it == ' ') composer.space() else composer.letter(it) }
    private fun swipe(letters: String, shift: Boolean = false) = composer.trace(engine.trace(letters, composer.traceContext()), shift)
    private fun pick(text: String) = composer.pick(composer.candidates.indexOfFirst { it.text == text }.also { assertTrue("$text in ${composer.candidates.map { c -> c.text }}", it >= 0) })

    @Test fun convertsWhileTyping() {
        type("kyouha")
        assertEquals("今日は", editor.composing)
        composer.commit()
        assertEquals("今日は", editor.committed.toString())
        assertTrue(composer.isEmpty)
    }

    @Test fun spaceStaysASpaceInEnglish() {
        type("I want to go")
        assertEquals("I want to go", editor.composing)
    }

    @Test fun digitsFollowTheTextAroundThem() {
        type("I want 3 ")
        assertEquals("I want 3 ", editor.composing)
        composer.commit()
        type("kyouha3gatsu")
        assertEquals("今日は3月", editor.composing)
    }

    @Test fun spaceChoosesTheNextCandidateInJapanese() {
        type("kyou ")
        assertEquals("今日", editor.composing)
        type(" ")
        assertEquals(composer.candidates[1].text, editor.composing)
        composer.backspace()
        assertEquals("今日", editor.composing)
    }

    @Test fun tracesJoinIntoOneSentence() {
        swipe("kyouha"); swipe("gakoni".replace("gako", "gakou")); swipe("ikimashita")
        assertEquals("今日は学校に行きました", editor.composing)
        composer.backspace()
        assertEquals("今日は学校に", editor.composing)
    }

    @Test fun englishTracesGetSpaces() {
        swipe("helo", shift = true); swipe("park")
        assertEquals("Hello park", editor.composing)
        composer.commit()
        swipe("meting")
        assertEquals(" meeting", editor.composing)
    }

    @Test fun punctuationFollowsStyleAndLanguage() {
        type("kyou"); composer.punctuate(',')
        composer.punctuation = PunctuationStyle.JAPANESE
        type("kyou"); composer.punctuate('.')
        assertEquals("今日，今日。", editor.committed.toString())
        type("hello"); composer.punctuate('.')
        assertEquals("今日，今日。hello.", editor.committed.toString())
    }

    @Test fun learnsPickedWords() {
        type("kyou")
        composer.pick(composer.candidates.indexOfFirst { it.text == "京" })
        assertEquals("京", editor.composing)
        composer.commit()
        repeat(2) { type("kyou"); composer.pick(composer.candidates.indexOfFirst { it.text == "京" }); composer.commit() }
        type("kyou")
        assertEquals("京", editor.composing)
    }

    @Test fun doesNotLearnWhenAskedNotTo() {
        composer.learns = false
        repeat(5) { type("kyou"); composer.pick(composer.candidates.indexOfFirst { it.text == "京" }); composer.commit() }
        type("kyou")
        assertEquals("今日", editor.composing)
    }

    @Test fun otherReadingsOfATraceAreOffered() {
        swipe("same")
        val now = editor.composing
        val other = composer.candidates.indexOfFirst { it.text != now && (it.text == "same" || it.text == "鮫") }
        assertTrue(composer.candidates.map { it.text }.toString(), other >= 0)
        val text = composer.candidates[other].text
        composer.pick(other)
        assertEquals(text, editor.composing)
    }

    @Test fun aPhraseTeachesTheWordsInIt() {
        type("futta")
        assertEquals("振った", editor.composing)
        pick("降った")
        composer.commit()
        type("futtaha")
        assertTrue(editor.composing, editor.composing.startsWith("降った"))
    }

    @Test fun learnsFromTextThatTheAppTook() {
        repeat(3) { type("kyouha"); pick("京は"); composer.leave() }
        assertTrue(composer.isEmpty)
        assertEquals("", editor.committed.toString())
        type("kyou")
        assertEquals("京", editor.composing)
    }

    @Test fun learnsWhichWordsBelongTogether() {
        type("tenkihafutta")
        assertEquals("天気は振った", editor.composing)
        engine.recordPair("天気", "降っ")
        composer.clear()
        type("tenkihafutta")
        assertEquals("天気は降った", editor.composing)
        composer.clear()
        type("kyouhafutta")
        assertEquals("elsewhere it stays", "今日は振った", editor.composing)
    }

    @Test fun writesTheReadingThatWasOffered() {
        type("ameha")
        composer.commit()
        composer.trace(listOf(guess("いき", 10f), guess("ふった", 11f)))
        // After 雨は, the same reading would become 降った. What the bar shows is what is written.
        pick("振った")
        composer.commit()
        assertEquals("雨は振った", editor.committed.toString())
        type("ameha")
        composer.commit()
        type("futta")
        assertEquals("and it is remembered", "振った", editor.composing)
    }

    private fun guess(text: String, score: Float) = SwipeGuess(Lang.JA, text, score, score)

    @Test fun theNextTraceCorrectsTheOneBefore() {
        // 行き is a little closer to the trace, but の goes better with a noun.
        val guesses = listOf(guess("いき", 10f), guess("がっこう", 10.1f))
        composer.trace(guesses)
        assertEquals("行き", editor.composing)
        swipe("no")
        assertEquals("学校の", editor.composing)
        composer.clear()
        // What the user picked stays.
        composer.trace(guesses)
        pick("行き")
        swipe("no")
        assertTrue(editor.composing, editor.composing.startsWith("行き"))
    }

    @Test fun tracesGoOnFromCommittedText() {
        type("iki")
        composer.commit()
        assertEquals(Fixture.VERB, composer.traceContext().rid)
        swipe("mashita")
        assertEquals("ました", editor.composing)
        composer.commit()
        // Text that was written elsewhere says nothing about the last word.
        editor.committed.append("ね")
        assertEquals(0, composer.traceContext().rid)
        assertFalse(composer.follows(editor.committed.toString()))
    }

    @Test fun addressesStayAsTyped() {
        composer.address = true
        type("kyou")
        assertEquals("今日", editor.composing)
        composer.symbol('@')
        type("same")
        composer.punctuate('.')
        type("no")
        assertEquals("kyou@same.no", editor.committed.toString())
        assertTrue(composer.isEmpty)
        composer.symbol('/')
        swipe("kyou")
        type("ha")
        assertEquals("kyouha", editor.composing)
        composer.commit()
        assertTrue("no predictions inside an address", composer.candidates.isEmpty())
        assertEquals("kyou@same.no/kyouha", editor.committed.toString())
        // After a space, ordinary text goes on.
        editor.committed.append(" ")
        type("kyouha")
        assertEquals("今日は", editor.composing)
    }

    @Test fun otherReadingsComeBeforeFillIns() {
        swipe("same")
        val kinds = composer.candidates.map { it.pick }
        val reading = kinds.indexOfFirst { it is Pick.Retrace }
        val fill = kinds.indexOfFirst { it is Pick.Fill }
        assertTrue(composer.candidates.map { it.text }.toString(), reading in 0 until fill)
    }

    @Test fun userWordsWorkForTypingAndTracing() {
        engine.configure(listOf(UserWord.of("ナゾリ", "なぞりIME")!!, UserWord.of("addr", "a@example.com")!!), emptyList())
        type("nazori")
        assertEquals("なぞりIME", editor.composing)
        composer.commit()
        type("addr")
        assertEquals("a@example.com", editor.composing)
        composer.commit()
        assertEquals("なぞり", engine.trace("nazori").first().text)
        assertEquals("a@example.com", engine.trace("adr").first().text)
        engine.configure(emptyList(), emptyList())
        type("nazori")
        assertFalse(editor.composing == "なぞりIME")
    }

    @Test fun everydayWordsStayAheadOfUserWords() {
        val word = UserWord.of("きょう", "KYO☆")!!
        engine.configure(listOf(word), emptyList())
        type("kyou")
        assertEquals("今日", editor.composing)
        assertEquals("KYO☆", composer.candidates[1].text)
        composer.pick(1)
        composer.commit()
        type("kyou")
        assertEquals("after picking it once", "KYO☆", editor.composing)
    }

    @Test fun wordsRegisteredByHandComeFirst() {
        val word = UserWord.of("きょう", "KYO☆")!!
        engine.prefer(word)
        engine.configure(listOf(word), emptyList())
        type("kyou")
        assertEquals("KYO☆", editor.composing)
    }

    @Test fun readingFieldsAreNotConverted() {
        composer.readingOnly = true
        type("kyouha")
        assertEquals("きょうは", editor.composing)
        assertEquals(listOf("きょうは", "kyouha"), composer.candidates.map { it.text })
        type(" ")
        composer.space()
        assertEquals("kyouha", editor.composing)
        composer.commit()
        type("gakkou")
        composer.commit()
        swipe("ikimashita")
        assertEquals("いきました", editor.composing)
        composer.commit()
        assertEquals("kyouhaがっこういきました", editor.committed.toString())
    }

    @Test fun tellsTheReadingToRegister() {
        type("kyouhagakkou")
        assertEquals("がっこう", composer.activeReading)
        composer.clear()
        type("nazori")
        assertEquals("なぞり", composer.activeReading)
        composer.clear()
        type("hello")
        assertEquals("hello", composer.activeReading)
        composer.clear()
        swipe("park")
        assertEquals("park", composer.activeReading)
    }

    @Test fun genresChangeTheChoice() {
        engine.configure(emptyList(), listOf(Genre.parse("test", sequenceOf("# note", "きょう\t京\t4000", "ほげ\tHOGE\t1000", "bad"))))
        type("kyou")
        assertEquals("京", editor.composing)
        composer.commit()
        type("hoge")
        assertEquals("HOGE", editor.composing)
    }

    @Test fun longInputIsCommittedFromTheFront() {
        repeat(8) { type("kyouhagakkouni") }
        assertTrue(editor.committed.isNotEmpty())
        composer.commit()
        assertEquals("今日は学校に".repeat(8), editor.committed.toString())
    }

    @Test fun keepsEverythingOpenUntilTheCommit() {
        composer.keepsAll = true
        repeat(8) { type("kyouhagakkouni") }
        assertEquals("", editor.committed.toString())
        assertEquals("今日は学校に".repeat(8), editor.composing)
        composer.focus(0)
        pick("京は")
        composer.commit()
        assertEquals("京は学校に" + "今日は学校に".repeat(7), editor.committed.toString())
    }

    @Test fun longTextCanStillBeChangedAnywhere() {
        composer.keepsAll = true
        type("kyouhagakkouni")
        composer.focus(0)
        pick("京は")
        repeat(30) { type("kyouhagakkouni") }
        val rest = "今日は学校に"
        assertEquals("京は学校に" + rest.repeat(30), editor.composing)
        repeat("gakkouni".length) { composer.backspace() }
        assertEquals("京は学校に" + rest.repeat(29) + "今日は", editor.composing)
        // Far before the end: choose, undo the choice, and go on typing.
        composer.focus("京は学校に".length + rest.length * 5)
        assertEquals("今日は", editor.active)
        pick("京は")
        val changed = "京は学校に" + rest.repeat(5) + "京は学校に" + rest.repeat(23) + "今日は"
        assertEquals(changed, editor.composing)
        type("gakkouni")
        assertEquals(changed + "学校に", editor.composing)
        composer.focus("京は学校に".length + rest.length * 5)
        composer.space()
        composer.backspace()
        assertEquals("京は学校に" + rest.repeat(30), editor.composing)
        composer.commit()
        assertEquals("京は学校に" + rest.repeat(30), editor.committed.toString())
    }

    @Test fun marksStayInTheConversion() {
        composer.keepsAll = true
        type("kyou"); composer.punctuate(','); type("ameha"); composer.symbol('？'); composer.insert("0️⃣"); composer.insert("😊")
        assertEquals("", editor.committed.toString())
        assertEquals("今日，雨は？0️⃣😊", editor.composing)
        assertEquals("the word before the marks can still be changed", "雨は", editor.active)
        composer.backspace()
        composer.backspace()
        assertEquals("今日，雨は？", editor.composing)
        assertTrue(composer.moveFocus(-1))
        assertEquals("今日", editor.active)
        pick("京")
        composer.commit()
        assertEquals("京，雨は？", editor.committed.toString())
        assertTrue("nothing follows a mark", composer.candidates.isEmpty())
        composer.punctuate('.')
        assertEquals("a mark alone is written at once", "京，雨は？．", editor.committed.toString())
        assertTrue(composer.isEmpty)
    }

    @Test fun marksFollowTheLanguageInsideAConversion() {
        composer.keepsAll = true
        type("hello"); composer.punctuate(','); type(" go"); composer.punctuate('.')
        assertEquals("hello, go.", editor.composing)
        composer.clear()
        swipe("helo"); composer.punctuate(','); swipe("park")
        assertEquals("hello, park", editor.composing)
        composer.clear()
        type("hon"); composer.punctuate('.'); type("kyouha")
        assertEquals("本．今日は", editor.composing)
    }

    @Test fun decidesOneWordAtATimeBeforeTheLast() {
        composer.keepsAll = true
        type("kyouha"); composer.punctuate(','); type("gakkouni"); composer.punctuate('.')
        composer.focus(0)
        composer.decide(composer.candidates.indexOfFirst { it.text == "京は" })
        assertEquals("京は，学校に．", editor.composing)
        assertEquals("学校に", editor.active)
        composer.decide(0)
        assertEquals("京は，学校に．", editor.committed.toString())
        composer.keepsAll = false
        type("kyouhagakkouni")
        composer.focus(0)
        composer.decide(0)
        assertEquals("京は，学校に．今日は学校に", editor.committed.toString())
    }

    @Test fun anEarlierTraceCanBeReadAnotherWay() {
        composer.keepsAll = true
        composer.trace(listOf(guess("いき", 10f), guess("がっこう", 14f)))
        type("no")
        composer.trace(listOf(guess("あめ", 10f), guess("うで", 14f)))
        type("ha")
        assertEquals("行きの雨は", editor.composing)
        composer.focus(0)
        composer.decide(composer.candidates.indexOfFirst { it.text == "学校の" })
        assertEquals("学校の雨は", editor.composing)
        assertEquals("雨は", editor.active)
        composer.decide(composer.candidates.indexOfFirst { it.text == "腕は" })
        assertEquals("学校の腕は", editor.committed.toString())
    }

    @Test fun focusMovesToAnotherSegment() {
        type("kyouhagakkouni")
        assertEquals("学校に", editor.active)
        composer.focus(0)
        assertEquals("今日は", editor.active)
        composer.pick(composer.candidates.indexOfFirst { it.text == "京は" })
        assertEquals("京は学校に", editor.composing)
    }

    @Test fun moveFocusMovesTheChosenSegment() {
        type("kyouhagakkouni")
        assertEquals("学校に", editor.active)
        assertTrue(composer.moveFocus(-1))
        assertEquals("今日は", editor.active)
        assertFalse(composer.moveFocus(-1))
        assertTrue(composer.moveFocus(1))
        assertEquals("学校に", editor.active)
    }

    @Test fun snapshotRestoresComposingAfterCommit() {
        type("kyouha")
        val snapshot = composer.snapshot()
        composer.commit()
        assertEquals("今日は", editor.committed.toString())
        composer.restore(snapshot)
        assertEquals("今日は", editor.composing)
        assertTrue(composer.candidates.isNotEmpty())
    }

    @Test fun userWordsAndHistoryAreSaved() {
        val f = folder.newFile("user.tsv")
        UserWords(f).apply { add(UserWord.of("よみ", "語")!!); add(UserWord.of("けす", "消")!!); remove(UserWord.of("けす", "消")!!) }
        assertEquals(listOf(UserWord("よみ", "語")), UserWords(f).all())
        val h = folder.newFile("history.tsv")
        History(h).apply { record("よみ", "語"); record("よみ", "語"); recordPair("雨", "降"); save() }
        assertEquals(2, History(h).entries()["よみ" to "語"])
        assertEquals(setOf("雨" to "降"), History(h).pairs())
        assertEquals(1, History(h).entries().size)
    }

    @Test fun changesUserWords() {
        val f = folder.newFile("changed.tsv")
        val words = UserWords(f)
        val a = UserWord.of("えー", "A")!!
        val b = UserWord.of("びー", "B")!!
        assertEquals(2, words.addAll(listOf(a, b)))
        assertEquals("only new words count", 1, words.addAll(listOf(b, UserWord.of("しー", "C")!!)))
        words.replace(a, UserWord.of("えー", "AA")!!)
        assertEquals(listOf("AA", "C", "B"), UserWords(f).all().map { it.surface })
        words.clear()
        assertTrue(UserWords(f).all().isEmpty())
    }

    @Test fun predictionsFollowCommit() {
        type("kyou")
        composer.commit()
        assertEquals("今日", editor.committed.toString())
        val predicted = composer.candidates.map { it.text }
        assertTrue(predicted.toString(), "は" in predicted)
        // Picking a prediction writes it at once.
        composer.pick(predicted.indexOf("は"))
        assertEquals("今日は", editor.committed.toString())
        // Typing replaces predictions.
        composer.letter('a')
        assertTrue(composer.candidates.none { it.text == "。" })
    }

    @Test fun fillPredictionsWhileTyping() {
        type("gakkou")
        val texts = composer.candidates.map { it.text }
        // Current candidates come first, fill-in predictions after them, marked with ▸.
        assertEquals("学校", texts.first())
        val fill = composer.candidates.indexOfFirst { it.text == "▸学校に" }
        assertTrue(texts.toString(), fill >= 2)
        assertTrue(composer.candidates[fill].isFill)
        // Picking a fill commits the current word and the prediction together,
        // and post-commit predictions follow.
        composer.pick(fill)
        assertEquals("学校に", editor.committed.toString())
        assertTrue(composer.isEmpty)
        assertTrue(composer.candidates.isNotEmpty())
    }

    @Test fun fillPredictionsUpdateAndClearWithInput() {
        type("kyou")
        assertTrue(composer.candidates.any { it.isFill && it.text.startsWith("▸今日") })
        type("ha")
        assertTrue(composer.candidates.none { it.text.startsWith("▸今日は") && it.text.length == 4 })
        repeat(6) { composer.backspace() }
        assertTrue(composer.isEmpty)
        assertTrue(composer.candidates.isEmpty())
    }

    @Test fun spaceNeverPicksFillPrediction() {
        type("gakkou")
        repeat(10) { composer.space() }
        // Space only cycles conversion candidates; nothing is committed by a fill.
        assertEquals("", editor.committed.toString())
        assertFalse(composer.isEmpty)
    }

    @Test fun rejectsBadUserWords() {
        assertEquals(null, UserWord.of("", "x"))
        assertEquals(null, UserWord.of("漢字", "x"))
        assertEquals(null, UserWord.of("よみ", " "))
    }
}
