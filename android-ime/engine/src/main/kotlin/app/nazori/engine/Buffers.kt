package app.nazori.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Growable little-endian output for the dictionary files. */
class BinaryOut(capacity: Int = 1 shl 16) {
    private var buf = newBuffer(capacity)
    val size: Int get() = buf.position()

    private fun newBuffer(n: Int): ByteBuffer = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    private fun need(n: Int) {
        if (buf.remaining() >= n) return
        val bigger = newBuffer(maxOf(buf.capacity() * 2, buf.position() + n))
        buf.flip()
        bigger.put(buf)
        buf = bigger
    }

    fun int(v: Int) { need(4); buf.putInt(v) }
    fun u16(v: Int) { need(2); buf.putShort(v.coerceIn(0, 65535).toShort()) }
    fun byte(v: Int) { need(1); buf.put(v.toByte()) }
    fun bytes(v: ByteArray, len: Int = v.size) { need(len); buf.put(v, 0, len) }
    fun align4() { while (size % 4 != 0) byte(0) }

    fun toBuffer(): ByteBuffer {
        val copy = newBuffer(size)
        val src = buf.duplicate()
        src.flip()
        copy.put(src)
        copy.flip()
        return copy
    }
}

internal fun ByteBuffer.u16(offset: Int): Int = getShort(offset).toInt() and 0xFFFF

/** Integer to integer map with open addressing. Missing keys give 0. */
class IntIntMap(expected: Int = 64) {
    private var keys = IntArray(tableSize(expected)) { EMPTY }
    private var values = IntArray(keys.size)
    var size = 0
        private set

    private fun slot(key: Int): Int {
        var i = (key * -0x61c88647) ushr 7 and (keys.size - 1)
        while (keys[i] != EMPTY && keys[i] != key) i = (i + 1) and (keys.size - 1)
        return i
    }

    operator fun get(key: Int): Int {
        if (size == 0) return 0
        val i = slot(key)
        return if (keys[i] == key) values[i] else 0
    }

    operator fun set(key: Int, value: Int) {
        require(key != EMPTY)
        if ((size + 1) * 2 > keys.size) grow()
        val i = slot(key)
        if (keys[i] == EMPTY) { keys[i] = key; size++ }
        values[i] = value
    }

    private fun grow() {
        val oldKeys = keys
        val oldValues = values
        keys = IntArray(oldKeys.size * 2) { EMPTY }
        values = IntArray(keys.size)
        size = 0
        for (i in oldKeys.indices) if (oldKeys[i] != EMPTY) set(oldKeys[i], oldValues[i])
    }

    private companion object {
        const val EMPTY = Int.MIN_VALUE
        fun tableSize(expected: Int): Int = Integer.highestOneBit(maxOf(8, expected * 2 - 1)) * 2
    }
}
