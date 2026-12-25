package app.nazori.dicttool

import app.nazori.engine.KeyLayout
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Guards the quality measured in the report. Skipped until the real dictionary has been built. */
class FullDictionaryTest {
    private val dir = File(System.getProperty("nazori.dict"))

    @Before fun needsDictionary() = assumeTrue("no dictionary in $dir", File(dir, "trace-en.bin").exists())

    @Test fun conversionStaysGood() {
        val r = ConversionEvaluation(Dictionaries.load(dir)).run(File("cases/conversion.tsv").readLines())
        println(r.report())
        assertTrue(r.report(), r.list.count { it.ok } >= r.list.size * 0.85)
        assertTrue(r.report(), r.list.count { it.sameLanguage } >= r.list.size * 0.93)
    }

    @Test fun tracesStayReadable() {
        val e = SwipeEvaluation(Dictionaries.load(dir))
        for (kind in SwipeEvaluation.Kind.entries.filter { it != SwipeEvaluation.Kind.CORPUS }) {
            val s = e.score(KeyLayout.SWIPE, 0.2f, e.targets(kind, 200, 5))
            assertTrue("$kind ${s.within(1)} ${s.within(5)}", s.within(1) >= 0.7 && s.within(5) >= 0.92)
        }
    }

    @Test fun wordsAreTracedWithTheirEndings() {
        val e = SwipeEvaluation(Dictionaries.load(dir))
        for ((letters, reading) in listOf(
            "kyouha" to "きょうは", "ikimashita" to "いきました", "sagata" to "さがった", "natetakedo" to "なってたけど",
            "kakuninshite" to "かくにんして", "sekeisareta" to "せっけいされた", "benkyousuru" to "べんきょうする", "kohiwo" to "こーひーを",
        )) assertEquals(letters, reading, e.exact(letters).first().text)
    }
}
