package app.nazori.dicttool

import java.io.File
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "build" -> DictionaryBuilder(File(args[1])).writeTo(File(args[2]))
        "swipe" -> SwipeEvaluation(Dictionaries.load(File(args[1]))).run(args.getOrNull(2)?.toInt() ?: 400)
        "convert" -> println(ConversionEvaluation(Dictionaries.load(File(args[1]))).run(File(args[2]).readLines()).report())
        "genre" -> GenreBuilder(Dictionaries.load(File(args[1]))).build(File(args[2]), File(args[3]))
        "try" -> tryLines(Dictionaries.load(File(args[1])))
        else -> {
            System.err.println("usage: build <sources> <out> | swipe <dict> [words] | convert <dict> <cases.tsv> | genre <dict> <corpus> <out> | try <dict>")
            exitProcess(2)
        }
    }
}
