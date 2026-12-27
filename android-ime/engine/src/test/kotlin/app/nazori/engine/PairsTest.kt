package app.nazori.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairsTest {
    private val pairs = Pairs.parse(sequenceOf(
        "# comment", "", "撮\tをが\t写真 動画", "着\tを\t服", "暑\tが\t夏", "日\t*\t暑", "速\tの\t走", "熱\tが\tお茶", "変\tを\t味",
    ))

    @Test fun coversTheFormsOfAVerb() {
        for (verb in listOf("撮る", "撮っ", "撮り", "撮り直す")) assertTrue(verb, pairs.joins("写真", verb, "を"))
        assertFalse(pairs.joins("写真", "取る", "を"))
        assertFalse(pairs.joins("写真", "撮る", "に"))
        assertTrue("the end of a longer noun", pairs.joins("集合写真", "撮る", "を"))
    }

    @Test fun topicsAndMissingParticles() {
        for (p in listOf("", "は", "も", "だけは")) assertTrue(p, pairs.joins("写真", "撮る", p))
    }

    @Test fun verbsBeforeTheirNoun() {
        assertTrue(pairs.joins("撮っ", "写真", "た"))
        assertTrue(pairs.joins("撮る", "写真", ""))
        assertTrue(pairs.joins("着", "服", "ていた"))
        assertFalse("another clause", pairs.joins("撮っ", "写真", "て"))
        assertFalse(pairs.joins("撮り", "写真", ""))
    }

    @Test fun adjectivesAndNouns() {
        assertTrue(pairs.joins("暑い", "日", ""))
        assertTrue(pairs.joins("走る", "速い", "のが"))
        assertTrue("with and without the prefix", pairs.joins("茶", "熱い", "が") && pairs.joins("お茶", "熱い", "が"))
        // 味 and 味つけ are different words.
        assertFalse(pairs.joins("味つけ", "変え", "を"))
    }
}
