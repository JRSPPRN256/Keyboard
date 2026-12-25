package app.nazori.dicttool

import app.nazori.engine.KeyLayout
import app.nazori.engine.Lang
import java.io.File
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
        for (lang in listOf(Lang.JA, Lang.EN)) {
            val s = e.score(KeyLayout.SWIPE, 0.2f, e.targets(lang, 200, 5))
            assertTrue("$lang ${s.first} ${s.top5}", s.first >= 0.7 && s.top5 >= 0.88)
        }
    }
}
