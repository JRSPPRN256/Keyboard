package app.nazori.dicttool

import app.nazori.engine.EngineData
import app.nazori.engine.Pairs
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

object Dictionaries {
    private fun pairs(file: File): Pairs = if (file.exists()) file.useLines { Pairs.parse(it) } else Pairs()

    fun load(dir: File): EngineData {
        fun map(name: String): ByteBuffer = RandomAccessFile(File(dir, "$name.bin"), "r").use {
            it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()).order(ByteOrder.LITTLE_ENDIAN)
        }
        return EngineData(map("grammar"), map("ja"), map("en"), map("trace-ja"), map("trace-fn"), map("trace-en"), pairs(File(dir.absoluteFile.parentFile, "pairs.tsv")))
    }
}
