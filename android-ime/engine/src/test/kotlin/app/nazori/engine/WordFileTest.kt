package app.nazori.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class WordFileTest {
    private val microsoft = "!Microsoft IME Dictionary Tool\r\n!Format:WORDLIST\r\n\r\n" +
        "なぞりさん\tなぞり★さん\t名詞\r\nﾃｽﾄ\tテスト用\t名詞\r\nなぞりさん\tなぞり★さん\t名詞\r\n。\t．\t名詞\r\n"
    private val expected = listOf(UserWord("なぞりさん", "なぞり★さん"), UserWord("てすと", "テスト用"))

    private fun check(bytes: ByteArray) {
        val f = WordFile.parse(bytes)
        assertEquals(expected, f.words)
        assertEquals(listOf("。 ．"), f.skipped)
    }

    @Test fun readsMicrosoftIme() {
        check(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + microsoft.toByteArray(Charsets.UTF_16LE))
        check(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + microsoft.toByteArray(Charsets.UTF_16BE))
        check(microsoft.toByteArray(Charset.forName("windows-31j")))
        check("\uFEFF$microsoft".toByteArray())
    }

    @Test fun readsGoogleAndGboard() {
        val google = WordFile.parse("# comment\nなぞりさん\tなぞり★さん\t人名\t\nomw\ton my way\ten-US\n".toByteArray())
        assertEquals(listOf(UserWord("なぞりさん", "なぞり★さん"), UserWord("omw", "on my way")), google.words)
    }

    @Test fun reportsWhatItCannotRead() {
        assertEquals(listOf("これは辞書ではない", "漢字 読み"), WordFile.parse("これは辞書ではない\n漢字\t読み".toByteArray()).skipped)
        assertEquals(emptyList<UserWord>(), WordFile.parse(ByteArray(0)).words)
    }
}
