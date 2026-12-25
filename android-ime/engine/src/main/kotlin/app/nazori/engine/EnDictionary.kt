package app.nazori.engine

import java.nio.ByteBuffer

/** [text] keeps its capitals and apostrophes; [key] is its letters in lower case. */
class EnWord(val text: String, val cost: Int) {
    val key: String = buildString { for (c in text) if (c.isLetter()) append(c.lowercaseChar()) }
}

/** English words, stored as a letter trie so that a prefix walk finds every word starting at a position. */
class EnDictionary(buf: ByteBuffer) {
    val trie = LetterTrie(buf)

    fun child(node: Int, letter: Char): Int {
        val want = letter.lowercaseChar() - 'a'
        for (c in trie.firstChild(node) until trie.firstChild(node + 1)) if (trie.letter(c) == want) return c
        return -1
    }

    /** Best word for exactly [letters], or -1. */
    fun find(letters: String): Int {
        var node = 0
        for (c in letters) {
            node = child(node, c)
            if (node < 0) return -1
        }
        val w = trie.wordStart(node)
        return if (w < trie.wordStart(node + 1)) w else -1
    }

    companion object {
        /** For tapped text: letters as spelled. */
        fun build(words: Collection<EnWord>, partOfSpeech: Int): ByteBuffer =
            LetterTrie.build(words.map { TraceWord(it.key, it.text, partOfSpeech, partOfSpeech, it.cost) })

        /** For traced text: runs of the same letter merged. */
        fun buildTrace(words: Collection<EnWord>, partOfSpeech: Int): ByteBuffer =
            LetterTrie.build(words.map { TraceWord(mergeRuns(it.key), it.text, partOfSpeech, partOfSpeech, it.cost) })

        fun mergeRuns(s: String): String = buildString { for (c in s) if (isEmpty() || last() != c) append(c) }
    }
}
