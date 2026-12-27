package app.nazori.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What is converted at once, how the user changes that, and what is remembered of it. */
class RangeTest {
    @get:Rule val folder = TemporaryFolder()
    private val engine = Fixture.engine()
    private val editor = Fixture.FakeEditor()
    private val composer = Composer(engine, editor).apply { keepsAll = true }

    private fun type(s: String, to: Composer = composer) = s.forEach { to.letter(it) }
    private fun guess(text: String, score: Float = 10f) = SwipeGuess(Lang.JA, text, score, score)
    private fun texts(of: Composer = composer) = of.candidates.map { it.text }
    private fun decide(text: String, from: Composer = composer) =
        from.decide(texts(from).indexOf(text).also { assertTrue("$text in ${texts(from)}", it >= 0) })

    @Test fun aTraceIsConvertedInOneGo() {
        type("kyouha")
        composer.trace(listOf(guess("ひとのたんごに")))
        assertEquals("今日は人の単語に", editor.composing)
        assertEquals("人の単語に", editor.active)
        assertTrue(texts().toString(), "人の端午に" in texts())
        assertTrue(texts().toString(), "一の単語に" in texts())
    }

    @Test fun nounsMakeUpACompound() {
        type("kyouhahitotangoni")
        assertEquals("人単語に", editor.active)
        for (t in listOf("一単語に", "ひと単語に", "ひとたんごに", "ヒトタンゴに")) assertTrue("$t in ${texts()}", t in texts())
    }

    @Test fun twoTracesMakeUpACompound() {
        composer.trace(listOf(guess("ひと")))
        composer.trace(listOf(guess("たんご"), guess("たび", 12f)))
        assertEquals("人単語", editor.active)
        // Another reading of the second trace is shown together with the first one.
        decide("人旅")
        assertEquals("人旅", editor.committed.toString())
    }

    @Test fun smallWordsGoWithTheWordBefore() {
        type("kyouhakensakushita")
        assertEquals("検索した", editor.active)
        composer.clear()
        type("kyouhaikimashitakotoha")
        assertEquals("行きましたことは", editor.active)
    }

    @Test fun aTimeDoesNotGoWithTheNounAfterIt() {
        type("raishuugakkouni")
        assertEquals("来週学校に", editor.composing)
        assertEquals("学校に", editor.active)
    }

    @Test fun aLongRowOfNounsIsTakenApart() {
        type("tenkitangokensakushashinni")
        assertEquals("天気単語検索写真に", editor.composing)
        assertEquals("写真に", editor.active)
    }

    @Test fun oneWordForTheWholeComesRightAfterWhatIsShown() {
        type("hitoritabi")
        assertEquals("一人旅", editor.composing)
        assertEquals(1, texts().count { it == "一人旅" })
        type("ni")
        assertEquals("壱人旅に", texts()[1])
    }

    @Test fun offersAWordThatGoesOverTheEdge() {
        type("hitohatabi")
        assertEquals("人は旅", editor.composing)
        assertEquals("旅", editor.active)
        decide("人旗日")
        assertEquals("人旗日", editor.committed.toString())
    }

    @Test fun aChoiceForTheWordBeforeIsNotTakenApart() {
        type("hitohatabi")
        composer.focus(0)
        decide("ひとは")
        assertEquals("旅", editor.active)
        assertFalse(texts().toString(), "人旗日" in texts())
    }

    @Test fun widensThePartAndGoesBack() {
        type("ameha"); type("hitono"); type("gakkouni")
        assertEquals("学校に", editor.active)
        assertTrue(composer.isResizable)
        composer.resize()
        assertEquals("人の学校に", editor.active)
        composer.resize()
        assertEquals("雨は人の学校に", editor.active)
        composer.resize()
        assertEquals("学校に", editor.active)
        composer.resize()
        decide("一の学校に")
        assertEquals("雨は一の学校に", editor.committed.toString())
    }

    @Test fun aMarkEndsWhatCanBeWidened() {
        type("ameha")
        composer.punctuate(',')
        type("gakkouni")
        assertFalse(composer.isResizable)
        type("hitono")
        composer.resize()
        assertEquals("学校に人の", editor.active)
    }

    @Test fun widensToTheRightAtTheStart() {
        type("amehagakkouni")
        composer.focus(0)
        assertEquals("雨は", editor.active)
        composer.resize()
        assertEquals("雨は学校に", editor.active)
    }

    @Test fun goesOnToTheWordsOfACompound() {
        type("hitotangoni")
        composer.resize()
        assertEquals("単語に", editor.active)
        composer.resize()
        assertEquals("人", editor.active)
        decide("一")
        assertEquals("the rest is next", "単語に", editor.active)
        decide("端午に")
        assertEquals("一端午に", editor.committed.toString())
    }

    @Test fun aSecondTapTakesTheWordThere() {
        type("kyouhahitotangoni")
        composer.focus(5)
        assertEquals("単語に", editor.active)
        composer.focus(0)
        assertEquals("今日は", editor.active)
        composer.focus(3)
        assertEquals("人単語に", editor.active)
        composer.focus(3)
        assertEquals("人", editor.active)
        assertTrue(composer.moveFocus(1))
        assertEquals("単語に", editor.active)
        assertTrue(composer.moveFocus(-1))
        assertEquals("人", editor.active)
    }

    @Test fun aChoiceCanBeTakenApartAgain() {
        type("hitotango")
        composer.pick(texts().indexOf("一単語"))
        composer.resize()
        assertEquals("人単語", editor.composing)
        assertEquals("単語", editor.active)
    }

    @Test fun backspaceTakesBackAChoiceForAWiderPart() {
        type("amehagakkouni")
        composer.resize()
        composer.pick(texts().indexOf("飴は学校に"))
        assertEquals("飴は学校に", editor.composing)
        composer.backspace()
        assertEquals("雨は学校に", editor.composing)
        assertEquals("学校に", editor.active)
    }

    @Test fun restoresTheWidenedPart() {
        type("amehagakkouni")
        composer.resize()
        val before = composer.snapshot()
        composer.commit()
        composer.restore(before)
        assertEquals("雨は学校に", editor.active)
        composer.resize()
        assertEquals("学校に", editor.active)
    }

    @Test fun aTraceThatMeansNothingHereChangesNothing() {
        composer.readingOnly = true
        type("ame")
        val before = texts()
        composer.trace(listOf(SwipeGuess(Lang.EN, "go", 1f, 1f)))
        assertEquals("あめ", editor.composing)
        assertEquals(before, texts())
    }

    @Test fun restoresTextThatIsConvertedInAnotherWaySince() {
        type("hitotangoni")
        composer.resize()
        assertEquals("単語に", editor.active)
        val before = composer.snapshot()
        composer.clear()
        type("hitotango")
        decide("ひと単語")
        composer.restore(before)
        assertEquals("ひと単語に", editor.composing)
        assertEquals("the part that was active is no word any more", "ひと単語に", editor.active)
        assertTrue(texts().isNotEmpty())
    }

    @Test fun remembersACompoundAsOneWord() {
        type("hitotangoni")
        decide("ひと単語に")
        type("kyouhahitotangoha")
        assertEquals("今日はひと単語は", editor.composing)
        composer.clear()
        // What was written in hiragana inside of it stays the way it was elsewhere.
        type("hitoha")
        assertEquals("人は", editor.composing)
        composer.clear()
        // The last choice counts.
        type("hitotango")
        decide("一単語")
        type("hitotango")
        assertEquals("一単語", editor.composing)
        composer.clear()
        assertTrue("traces know it too", engine.decodeText("hitotango").first() == "ひとたんご")
    }

    @Test fun remembersACompoundThatWasChosenWordByWord() {
        type("hitotangoni")
        composer.focus(0)
        composer.pick(texts().indexOf("ひと"))
        decide("一")
        decide("端午に")
        assertEquals("一端午に", editor.committed.toString())
        type("hitotangoha")
        assertEquals("一端午は", editor.composing)
        assertEquals("only one word now", "一端午は", editor.active)
    }

    @Test fun remembersWordsThatOnlyATraceHoldsTogether() {
        // By their parts of speech, these two do not make up a word.
        composer.trace(listOf(guess("がっこういき")))
        assertEquals("学校行き", editor.active)
        composer.focus(0)
        assertEquals("学校", editor.active)
        decide("学校")
        decide("行き")
        type("gakkouiki")
        assertEquals("学校行き", editor.active)
    }

    @Test fun wordsThatStandApartAreNotOneWord() {
        val history = History(null)
        val c = Composer(Engine(Fixture.data(), history), editor).apply { keepsAll = true }
        type("raishuutangoni", c)
        c.focus(0)
        decide("らいしゅう", c)
        decide("端午に", c)
        assertEquals("らいしゅう端午に", editor.committed.toString())
        assertEquals("only the new way to write one word", listOf("らいしゅう"), history.phrases().map { it.surface })
    }

    @Test fun remembersAWordThatIsInNoDictionary() {
        type("hitotango")
        decide("ヒトタンゴ")
        type("hitotangono")
        assertEquals("ヒトタンゴの", editor.composing)
    }

    @Test fun doesNotLearnASentenceAsAWord() {
        val history = History(null)
        val c = Composer(Engine(Fixture.data(), history), editor).apply { keepsAll = true }
        type("amehagakkouni", c)
        c.resize()
        decide("飴は学校に", c)
        assertEquals(0, history.phrases().size)
        assertTrue(("あめ" to "飴") in history.entries())
    }

    @Test fun savesWhatWasLearnedAsOneWord() {
        val file = File(folder.root, "history.tsv")
        val c = Composer(Engine(Fixture.data(), History(file).also { h -> h.record("よみ", "語"); h.recordPair("雨", "降") }), editor)
        type("hitotango", c)
        decide("ひと単語", c)
        val history = History(file)
        assertEquals("nothing is written before the end", 0, history.phrases().size)
        val first = History(file).apply { recordPhrase("ひとたんご", "ひと単語", Fixture.NOUN, Fixture.NOUN, 9000); record("よみ", "語"); recordPair("雨", "降"); save() }
        assertEquals(1, first.phrases().size)
        val again = History(file)
        assertEquals(listOf("ひと単語"), again.phrases().map { it.surface })
        assertEquals(1, again.entries().size)
        assertEquals(1, again.pairs().size)
        assertEquals("ひと単語", Engine(Fixture.data(), again).convert(ConverterInput(listOf(Span("hitotango", SpanKind.AUTO)))).surface)
        // A file of another dictionary can have parts of speech that this one does not.
        history.recordPhrase("ひとたんご", "ひと単語", 9999, 9999, 0)
        assertEquals("人単語", Engine(Fixture.data(), history).convert(ConverterInput(listOf(Span("hitotango", SpanKind.AUTO)))).surface)
    }

    private fun Engine.decodeText(letters: String): List<String> = with(Fixture) { trace(letters) }.map { it.text }
}
