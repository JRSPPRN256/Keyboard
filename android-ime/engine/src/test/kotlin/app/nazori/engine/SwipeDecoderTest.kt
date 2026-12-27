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

    @Test fun joinsTwoWordsInOneTrace() {
        assertEquals("てんきついか", engine.trace("tenkitsuika").first().text)
        assertEquals("しゃしんけんさくは", engine.trace("shashinkensakuha").first().text)
    }

    @Test fun readsEndingsAloneAfterAWordTheyFit() {
        assertEquals("ました", engine.trace("mashita", TraceContext(Lang.JA, Fixture.VERB)).first().text)
    }

    @Test fun contextPrefersTheSameLanguage() {
        assertEquals(Lang.EN, engine.trace("same", Lang.EN).first().lang)
        assertEquals(Lang.JA, engine.trace("same", Lang.JA).first().lang)
    }

    @Test fun ignoresTaps() {
        val g = KeyLayout.SWIPE.geometry(108f, 150f)
        assertEquals(0, engine.decode(floatArrayOf(5f), floatArrayOf(5f), 1, g).size)
        assertTrue(engine.decode(FloatArray(5) { 5f }, FloatArray(5) { 5f }, 5, g).size <= 12)
    }

    @Test fun commaKeyInTraceMeansLongVowel() {
        // Trace "ko", dip to the comma key, "hi", dip again: こーひー.
        val g = KeyLayout.SWIPE.geometry(108f, 150f).apply {
            longVowelX = 2.0f * 108f
            longVowelY = 3.5f * 150f
        }
        val stops = listOf('k', 'o', null, 'h', 'i', null)
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        for (stop in stops) {
            val x = if (stop == null) g.longVowelX else g.x[stop - 'a']
            val y = if (stop == null) g.longVowelY else g.y[stop - 'a']
            if (xs.isNotEmpty()) {
                val px = xs.last()
                val py = ys.last()
                for (k in 1..9) {
                    xs.add(px + (x - px) * k / 10)
                    ys.add(py + (y - py) * k / 10)
                }
            }
            xs.add(x); ys.add(y)
        }
        val guesses = engine.decode(xs.toFloatArray(), ys.toFloatArray(), xs.size, g, TraceContext(Lang.JA))
        assertEquals("こーひー", guesses.first().text)
    }

    @Test fun layoutHasEveryLetterOnce() {
        for (l in listOf(KeyLayout.SWIPE, KeyLayout.QWERTY)) assertEquals(('a'..'z').toList(), l.rows.joinToString("").toList().sorted())
    }
}
