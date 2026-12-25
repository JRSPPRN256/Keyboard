package app.nazori.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DictionaryTest {
    private val dict = JaDictionary(JaDictionary.build(Fixture.japanese))

    @Test fun findsEveryWord() {
        for (w in Fixture.japanese) {
            val r = dict.find(w.reading)
            assertNotEquals(w.reading, -1, r)
            assertEquals(w.reading, dict.reading(r))
            val surfaces = (dict.entryStart(r) until dict.entryStart(r + 1)).map { dict.surface(r, it) }
            assertEquals(true, w.surface in surfaces)
        }
        assertEquals(-1, dict.find("きょ"))
        assertEquals(-1, dict.find("ん"))
    }

    @Test fun entriesAreCheapestFirst() {
        val r = dict.find("きょう")
        assertEquals("今日", dict.surface(r, dict.entryStart(r)))
        assertEquals(3000, dict.cost(dict.entryStart(r)))
    }

    @Test fun trieKeepsWordsAndLowestCosts() {
        val t = LetterTrie(LetterTrie.build(listOf(
            TraceWord("ab", "x", 1, 2, 300), TraceWord("abc", "y", 3, 4, 100), TraceWord("b", "z", 5, 6, 700),
        )))
        assertEquals(100, t.minCost(0))
        val a = t.firstChild(0)
        val ab = t.firstChild(a)
        assertEquals("x", t.text(t.wordStart(ab)))
        assertEquals(2, t.rid(t.wordStart(ab)))
        assertEquals(1, t.letter(a + 1))
        assertEquals("z", t.text(t.wordStart(a + 1)))
    }

    @Test fun intMap() {
        val m = IntIntMap(2)
        for (i in 0 until 1000) m[i * 7 - 300] = i
        for (i in 0 until 1000) assertEquals(i, m[i * 7 - 300])
        assertEquals(0, m[5])
        assertEquals(1000, m.size)
    }
}
