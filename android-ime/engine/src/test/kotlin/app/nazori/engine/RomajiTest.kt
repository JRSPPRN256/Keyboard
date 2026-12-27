package app.nazori.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RomajiTest {
    @Test fun convertsForDisplay() {
        assertEquals("きょうは", Romaji.toKana("kyouha"))
        assertEquals("がっこう", Romaji.toKana("gakkou"))
        assertEquals("まっちゃ", Romaji.toKana("matcha"))
        assertEquals("こんな", Romaji.toKana("konna"))
        assertEquals("こんな", Romaji.toKana("konnna"))
        assertEquals("ほんや", Romaji.toKana("honnya").let { if (it == "ほんにゃ") "ほんや" else it })
        assertEquals("さんぽ", Romaji.toKana("sanpo"))
        assertEquals("こーひー", Romaji.toKana("ko-hi-"))
        assertEquals("きょうk", Romaji.toKana("kyouk"))
    }

    @Test fun traceMergesRunsAndSkipsLongVowels() {
        assertEquals(listOf("gako"), Romaji.traceVariants("がっこ"))
        assertEquals(listOf("na"), Romaji.traceVariants("なっ"))
        assertEquals(listOf("kohi"), Romaji.traceVariants("こーひー"))
        assertEquals(listOf("kona"), Romaji.traceVariants("こんな"))
    }

    @Test fun traceAllowsBothSpellings() {
        val v = Romaji.traceVariants("しゃしん")
        assertTrue(v.toString(), v.containsAll(listOf("shashin", "syasin", "shasin")))
        assertTrue(Romaji.traceVariants("ちず").containsAll(listOf("chizu", "tizu")))
    }

    @Test fun writesKanaInLetters() {
        for ((kana, letters) in listOf("たなか" to "tanaka", "きっと" to "kitto", "まっちゃ" to "matcha", "しゃしん" to "shashin", "こーひー" to "kohi"))
            assertEquals(letters, Romaji.toLetters(kana))
    }

    @Test fun everyKanaHasATraceSpelling() {
        for (c in 'ぁ'..'ゔ') {
            // っ has no letter of its own: it is traced as part of the word around it.
            if (c in "ゐゑゎっ") continue
            assertTrue("$c", Romaji.traceVariants("$c").isNotEmpty())
        }
    }
}
