package tr.org.androidns.core

import java.nio.ByteBuffer

/** Gerektikçe büyüyen, en çok [capacity] bayt tutan halka tampon. */
class ByteRing(private val capacity: Int) {
    private var buffer = ByteArray(minOf(4096, capacity))
    private var start = 0
    var size = 0
        private set
    val free get() = capacity - size

    fun write(source: ByteArray, from: Int, count: Int) {
        require(count <= free)
        if (size + count > buffer.size) grow(size + count)
        val at = (start + size) % buffer.size
        val first = minOf(count, buffer.size - at)
        source.copyInto(buffer, at, from, from + first)
        source.copyInto(buffer, 0, from + first, from + count)
        size += count
    }

    /** [offset] konumundan [count] baytı tampondan silmeden kopyalar. */
    fun copy(offset: Int, count: Int, target: ByteArray, to: Int) {
        val at = (start + offset) % buffer.size
        val first = minOf(count, buffer.size - at)
        buffer.copyInto(target, to, at, at + first)
        buffer.copyInto(target, to + first, 0, count - first)
    }

    fun toByteArray() = ByteArray(size).also { copy(0, size, it, 0) }

    /** Baştaki kesintisiz bölüm. */
    fun head(): ByteBuffer = ByteBuffer.wrap(buffer, start, minOf(size, buffer.size - start))

    fun drop(count: Int) {
        start = (start + count) % buffer.size
        size -= count
        if (size == 0) start = 0
    }

    fun clear() = drop(size)

    private fun grow(needed: Int) {
        var length = buffer.size
        while (length < needed) length *= 2
        val larger = ByteArray(minOf(length, capacity))
        copy(0, size, larger, 0)
        buffer = larger
        start = 0
    }
}
