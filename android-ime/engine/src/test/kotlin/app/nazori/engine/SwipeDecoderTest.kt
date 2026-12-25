package app.nazori.engine

import app.nazori.engine.Fixture.trace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeDecoderTest {
    private val engine = Fixture.engine()

    @Test fun decodesCleanTraces() {
        for ((letters, text) in listOf(
            "kyou" to "きょう", "tenki" to "てんき", "shashin" to "しゃしん", "syasin" to "しゃしん",
            "kohi" to "こーひー", "google".replace("oo", "o") to "Google", "park" to "park", "helo" to "hello", "dont" to "don't",
        )) assertEquals(letters, text, engine.trace(letters).first().text)
    }

    @Test fun followsWithParticlesAndEndings() {
        assertEquals("きょうは", engine.trace("kyouha").first().text)
        assertEquals("いきました", engine.trace("ikimashita").first().text)
        // "hon" + "no": the finger stays on n.
        assertEquals("ほんの", engine.trace("hono").first().text)
    }

    @Test fun contextPrefersTheSameLanguage() {
        assertEquals(Lang.EN, engine.trace("same", Lang.EN).first().lang)
        assertEquals(Lang.JA, engine.trace("same", Lang.JA).first().lang)
    }

    @Test fun ignoresTaps() {
        val g = KeyLayout.SWIPE.geometry(108f, 150f)
        assertEquals(0, engine.decode(floatArrayOf(5f), floatArrayOf(5f), 1, g, Lang.OTHER).size)
        assertTrue(engine.decode(FloatArray(5) { 5f }, FloatArray(5) { 5f }, 5, g, Lang.OTHER).size <= 12)
    }

    @Test fun layoutHasEveryLetterOnce() {
        for (l in listOf(KeyLayout.SWIPE, KeyLayout.QWERTY)) assertEquals(('a'..'z').toList(), l.rows.joinToString("").toList().sorted())
    }
}
