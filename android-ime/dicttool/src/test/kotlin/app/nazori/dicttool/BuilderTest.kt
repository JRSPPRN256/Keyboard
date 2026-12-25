package app.nazori.dicttool

import app.nazori.engine.ConverterInput
import app.nazori.engine.Engine
import app.nazori.engine.JaDictionary
import app.nazori.engine.Span
import app.nazori.engine.SpanKind
import java.io.File
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Builds the app's files from tiny sources in the real formats. */
class BuilderTest {
    @get:Rule val folder = TemporaryFolder()

    private fun build(): File {
        val src = folder.newFolder("src")
        val features = listOf(
            "BOS/EOS,*,*,*,*,*,*", "名詞,一般,*,*,*,*,*", "助詞,格助詞,一般,*,*,*,で", "名詞,数,*,*,*,*,*", "記号,一般,*,*,*,*,*", "接頭詞,名詞接続,*,*,*,*,*",
            "名詞,サ変接続,*,*,*,*,*", "名詞,数,漢数字,*,*,*,*", "名詞,接尾,助数詞,*,*,*,*",
        ) + listOf("基本形", "連用タ接続", "連用テ接続", "仮定形", "ガル接続").map { "形容詞,自立,*,*,形容詞・アウオ段,$it,*" }
        File(src, "id.def").writeText(features.withIndex().joinToString("\n") { (i, f) -> "$i $f" })
        val n = features.size
        File(src, "connection_single_column.txt").writeText("$n\n" + (0 until n * n).joinToString("\n") { if (it / n == 1 && it % n == 2) "100" else "1000" } + "\n")
        for (i in 0..9) File(src, "dictionary0$i.txt").writeText("")
        File(src, "dictionary00.txt").writeText(
            "きょう\t1\t1\t3000\t今日\nけんさく\t1\t1\t4000\t検索\nで\t2\t2\t800\tで\nきょお\t1\t1\t1\t誤り\tSPELLING_CORRECTION\n"
        )
        File(src, "single_kanji.tsv").writeText("きょう\t今京\n")
        GZIPOutputStream(File(src, "en_wordlist.combined.gz").outputStream()).writer().use {
            it.write("dictionary=main:en,locale=en\n word=Google,f=160,flags=,originalFreq=160\n word=the,f=222,flags=\n  bigram=x,f=1\n word=bad,f=100,flags=,possibly_offensive=true\n word=zero,f=0\n")
        }
        val extra = File(src, "extra-ja.tsv").apply { writeText("# note\nさむね\tサムネ\t5000\nけんさく\t検索\t100\nめたい\tメタい\t5000\t形\n") }
        return folder.newFolder("out").also { DictionaryBuilder(src, extraJapanese = extra).writeTo(it) }
    }

    @Test fun buildsAWorkingEngine() {
        val engine = Engine(Dictionaries.load(build()))
        val input = ConverterInput(listOf(Span("googledekensaku", SpanKind.AUTO)))
        assertEquals("googleで検索", engine.convert(input).surface)
        val kyou = ConverterInput(listOf(Span("kyou", SpanKind.AUTO)))
        val all = engine.candidates(kyou, engine.convert(kyou), 0).map { it.surface }
        assertEquals("今日", all.first())
        assertTrue(all.toString(), "京" in all)
        val kyoo = ConverterInput(listOf(Span("kyoo", SpanKind.AUTO)))
        assertTrue(engine.candidates(kyoo, engine.convert(kyoo), 0).none { it.surface == "誤り" })
    }

    private fun first(engine: Engine, typed: String): String = engine.convert(ConverterInput(listOf(Span(typed, SpanKind.AUTO)))).surface

    @Test fun addsNumbersAndNewWords() {
        val data = Dictionaries.load(build())
        val engine = Engine(data)
        assertEquals("三時", first(engine, "sanji"))
        assertEquals("サムネ", first(engine, "samune"))
        val i = ConverterInput(listOf(Span("sanji", SpanKind.AUTO)))
        assertTrue(engine.candidates(i, engine.convert(i), 0).any { it.surface == "3時" })
        val dict = JaDictionary(data.japanese)
        val kensaku = dict.find("けんさく")
        assertEquals("a known word only gets the new cost", 1, dict.entryStart(kensaku + 1) - dict.entryStart(kensaku))
        assertEquals(100, dict.cost(dict.entryStart(kensaku)))
    }

    @Test fun addsTheFormsOfAWord() {
        val engine = Engine(Dictionaries.load(build()))
        for ((typed, surface) in listOf("metai" to "メタい", "metaku" to "メタく", "metakere" to "メタけれ")) assertEquals(surface, first(engine, typed))
    }

    @Test fun countersChangeTheirSound() {
        val words = NumberWords.all().groupBy({ it.kanji + it.counter }, { it.reading })
        for ((surface, reading) in listOf(
            "一分" to "いっぷん", "三分" to "さんぷん", "四分" to "よんぷん", "五分" to "ごふん", "十分" to "じゅっぷん", "三十分" to "さんじゅっぷん",
            "四時" to "よじ", "九時" to "くじ", "七時半" to "しちじはん", "一本" to "いっぽん", "三本" to "さんぼん", "六本" to "ろっぽん", "二本" to "にほん",
            "八回" to "はっかい", "三階" to "さんがい", "一歳" to "いっさい", "六歳" to "ろくさい", "四人" to "よにん", "二人" to "ふたり",
            "十四日" to "じゅうよっか", "十九日" to "じゅうくにち", "二泊" to "にはく", "三泊" to "さんぱく", "百回" to "ひゃっかい", "八百円" to "はっぴゃくえん",
            "三千円" to "さんぜんえん", "一万円" to "いちまんえん", "五パーセント" to "ごぱーせんと", "十匹" to "じゅっぴき", "二十一枚" to "にじゅういちまい",
        )) assertEquals(surface, reading, words.getValue(surface).first())
    }

    @Test fun genresKeepTheirOwnWords() {
        val g = GenreBuilder(Dictionaries.load(build()))
        val sport = g.count(List(5) { "今日で検索。今日！\tきょうで けんさく。 きょう！" } + "Rebounder rebounder google" + "今日\tこんにち")
        assertEquals(10, sport["きょう\t今日"])
        assertEquals(2, sport["rebounder\trebounder"])
        assertEquals(1, sport["google\tGoogle"])
        val scores = g.score(mapOf("a" to mapOf("x\tX" to 50, "y\tY" to 50), "b" to mapOf("y\tY" to 50, "z\tZ" to 2)))
        assertEquals(listOf("x"), scores.getValue("a").map { it.substringBefore('\t') })
        assertTrue(scores.getValue("b").none { it.startsWith("z") })
    }
}
