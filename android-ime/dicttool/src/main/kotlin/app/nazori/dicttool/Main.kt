package app.nazori.dicttool

import app.nazori.engine.WordFile
import java.io.File
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "build" -> DictionaryBuilder(File(args[1]), args.getOrNull(3)?.let(::File), args.getOrNull(4)?.let(::File)).writeTo(File(args[2]))
        "swipe" -> SwipeEvaluation(Dictionaries.load(File(args[1]))).run(args.getOrNull(2)?.toInt() ?: 200, args.getOrNull(3)?.toLong() ?: 1, "misses" in args, args.drop(4).firstOrNull { it != "misses" }?.let(::File))
        "trace" -> SwipeEvaluation(Dictionaries.load(File(args[1]))).show(args.drop(2))
        "tune" -> SwipeTuning(Dictionaries.load(File(args[1])), args[2].toInt(), args[3].toLong()).run(args[4].toInt())
        "convert" -> println(ConversionEvaluation(Dictionaries.load(File(args[1]))).run(File(args[2]).readLines()).report())
        "corpus" -> CorpusEvaluation(Dictionaries.load(File(args[1])), File(args[2]), userWords(args))
            .run(args.drop(3).firstOrNull { it != "dev" && !it.startsWith("words=") }?.let(::File), "dev" in args)
        "sentences" -> SentenceEvaluation(Dictionaries.load(File(args[1])), File(args[2]))
            .run("dev" in args, option(args, "spread=")?.toFloat() ?: 0.25f, genres(option(args, "genres=")?.let(::File)), option(args, "misses=")?.let(::File))
        "words" -> UserWordsEvaluation(Dictionaries.load(File(args[1])), wordFile(args[2])).run()
        "genre" -> GenreBuilder(Dictionaries.load(File(args[1]))).build(File(args[2]), File(args[3]))
        "try" -> tryLines(Dictionaries.load(File(args[1])), args.drop(2).firstOrNull { !it.startsWith("words=") }?.let(::File), userWords(args))
        else -> {
            System.err.println("usage: build <sources> <out> [extra-en.tsv] [extra-ja.tsv] | swipe <dict> [words] [seed] [corpus] [misses] | trace <dict> <letters>... | tune <dict> <words> <seed> <seconds> | convert <dict> <cases.tsv> | corpus <dict> <corpus> [misses.tsv] [dev] [words=file] | sentences <dict> <corpus> [dev] [spread=0.25] [genres=dir] [misses=file] | words <dict> <file> | genre <dict> <corpus> <out> | try <dict> [genres] [words=file]")
            exitProcess(2)
        }
    }
}

private fun option(args: Array<String>, name: String): String? = args.firstOrNull { it.startsWith(name) }?.substring(name.length)

private fun userWords(args: Array<String>) = args.firstOrNull { it.startsWith("words=") }?.let { wordFile(it.substring(6)) }.orEmpty()

private fun wordFile(path: String) = WordFile.parse(File(path).readBytes()).words
