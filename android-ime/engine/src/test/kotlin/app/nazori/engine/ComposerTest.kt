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
    private fun swipe(letters: String, shift: Boolean = false) = composer.trace(engine.trace(letters, composer.context()), shift)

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
        History(h).apply { record("よみ", "語"); record("よみ", "語"); save() }
        assertEquals(2, History(h).entries()["よみ" to "語"])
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
