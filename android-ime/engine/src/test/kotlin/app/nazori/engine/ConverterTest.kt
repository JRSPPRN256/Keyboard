package app.nazori.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConverterTest {
    private val engine = Fixture.engine()

    private fun input(s: String, context: Lang = Lang.OTHER) =
        ConverterInput(s.split(Regex("(?<= )|(?= )|(?<=\\d)(?=\\D)|(?<=\\D)(?=\\d)")).filter { it.isNotEmpty() }
            .map { Span(it, if (it[0].isLetter()) SpanKind.AUTO else SpanKind.LITERAL) }, context = context)

    private fun convert(s: String, context: Lang = Lang.OTHER) = engine.convert(input(s, context)).surface

    @Test fun mixesLanguages() {
        assertEquals("今日はgoogleで検索", convert("kyouhagoogledekensaku"))
        assertEquals("明日のmeetingを追加", convert("ashitanomeetingwotsuika"))
        assertEquals("I want to go to the park", convert("I want to go to the park"))
    }

    @Test fun keepsUnknownNames() = assertEquals("今日はkubectlで検索", convert("kyouhakubectldekensaku"))

    @Test fun showsUnfinishedSyllables() = assertEquals("今日k", convert("kyouk"))

    @Test fun joinsNumbersAndCounters() = assertEquals("3月", convert("3gatsu"))

    @Test fun groupsParticlesWithTheirWord() {
        val c = engine.convert(input("kyouhagakkouniikimashita"))
        assertEquals(listOf("今日は", "学校に", "行きました"), c.segments.map { it.surface })
        assertEquals("いきました", c.segments[2].reading)
    }

    @Test fun offersOtherSpellings() {
        val i = input("kyouha")
        val all = engine.candidates(i, engine.convert(i), 0).map { it.surface }
        assertEquals("今日は", all[0])
        assertTrue(all.toString(), all.containsAll(listOf("京は", "きょうは", "キョウハ", "kyouha")))
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun writesAbbreviationsInCapitals() {
        assertEquals("今日のGPS", convert("kyounogps"))
        assertEquals("Gpsを追加", convert("Gpswotsuika"))
        val i = input("gps")
        assertTrue("gps" in engine.candidates(i, engine.convert(i), 0).map { it.surface })
    }

    @Test fun leavesOutPatchwork() {
        // つ胃か is made of a word and loose kana. The rare word 京 stays, however much worse it is than 今日.
        for ((typed, surfaces) in listOf(
            "tsuika" to listOf("追加", "ついか", "ツイカ"), "kyou" to listOf("今日", "京", "きょう", "キョウ"),
        )) {
            val i = input(typed)
            val all = engine.candidates(i, engine.convert(i), 0).map { it.surface }
            assertEquals(surfaces, all.filter { it[0] !in 'A'..'z' })
        }
    }

    @Test fun contextDecidesAmbiguousWords() {
        assertEquals("same", convert("same", Lang.EN))
        assertEquals("鮫", convert("same", Lang.JA))
    }

    @Test fun pinsHold() {
        val i = input("kyouha")
        val other = engine.candidates(i, engine.convert(i), 0).first { it.surface == "京は" }
        val pinned = ConverterInput(i.spans + Span("gakkouni", SpanKind.AUTO), listOf(Pin(0, 6, other)))
        assertEquals("京は学校に", engine.convert(pinned).surface)
    }

    @Test fun neverFailsOnOddInput() {
        for (s in listOf("xq", "nnn", "ltu", "qqqqqqqq", "a", "-", "---", "kkkk", "AbCd", "んん")) {
            val i = ConverterInput(listOf(Span(s, SpanKind.AUTO)))
            val c = engine.convert(i)
            assertTrue(s, c.surface.isNotEmpty())
            assertTrue(s, engine.candidates(i, c, 0).isNotEmpty())
        }
    }
}
