package tr.org.androidns.core

import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** Verinin [start, end) aralığı. */
data class Span(val start: Int, val end: Int) {
    val middle get() = (start + end) / 2
}

internal fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF
internal fun ByteArray.u16(at: Int) = (u8(at) shl 8) or u8(at + 1)

object Tls {
    const val ALERT = 0x15
    private const val RECORD_HEADER = 5
    private const val PADDING = 21

    fun isClientHello(data: ByteArray) =
        data.size >= 6 && data.u8(0) == 0x16 && data.u8(1) == 3 && data.u8(5) == 1

    fun isComplete(hello: ByteArray) = hello.size >= RECORD_HEADER + hello.u16(3)

    /** ClientHello içindeki alan adının konumu; yoksa null. */
    fun findSni(data: ByteArray): Span? {
        if (!isClientHello(data)) return null
        try {
            var at = RECORD_HEADER + 4 + 2 + 32       // başlıklar, sürüm, random
            at += 1 + data.u8(at)                     // session id
            at += 2 + data.u16(at)                    // cipher suites
            at += 1 + data.u8(at)                     // compression
            val end = at + 2 + data.u16(at)
            at += 2
            while (at + 4 <= end) {
                val type = data.u16(at)
                val length = data.u16(at + 2)
                at += 4
                if (type == 0) {                      // liste boyu(2) tür(1) ad boyu(2) ad
                    val size = data.u16(at + 3)
                    val start = at + 5
                    return if (size > 0 && start + size <= data.size) Span(start, start + size) else null
                }
                at += length
            }
        } catch (_: IndexOutOfBoundsException) {
            // Eksik veya bozuk ClientHello: ad okunamaz.
        }
        return null
    }

    /** Tek TLS kaydını [position] konumundan iki kayda böler. Sunucu ikisini birleştirir. */
    fun splitRecord(hello: ByteArray, position: Int): ByteArray {
        val end = RECORD_HEADER + hello.u16(3)
        if (position <= RECORD_HEADER || position >= end || end > hello.size) return hello
        val head = hello.copyOfRange(0, 3)
        return head + short(position - RECORD_HEADER) + hello.copyOfRange(RECORD_HEADER, position) +
            head + short(end - position) + hello.copyOfRange(position, hello.size)
    }

    /** Tam [size] bayt tutan, gerçek görünümlü bir ClientHello; sığmıyorsa null. */
    fun decoy(host: String, size: Int): ByteArray? = build(host, size, true) ?: build(host, size, false)

    private fun build(host: String, size: Int, full: Boolean): ByteArray? {
        val name = host.toByteArray(Charsets.US_ASCII)
        val extensions = ByteArrayOutputStream()
        extensions.extension(0, short(name.size + 3) + 0 + short(name.size) + name)
        if (full) {
            extensions.extension(10, short(4) + short(0x1D) + short(0x17))                     // gruplar
            extensions.extension(13, short(8) + short(0x403) + short(0x804) + short(0x401) + short(0x503))
            extensions.extension(16, short(12) + 2 + "h2".toByteArray() + 8 + "http/1.1".toByteArray())
            extensions.extension(43, byteArrayOf(4, 3, 4, 3, 3))                               // TLS 1.3, 1.2
            extensions.extension(51, short(36) + short(0x1D) + short(32) + Random.nextBytes(32))
        }
        val session = if (full) Random.nextBytes(32) else ByteArray(0)
        val ciphers = short(0x1301) + short(0x1302) + short(0xC02B) + short(0xC02F)
        val body = short(0x303) + Random.nextBytes(32) + session.size.toByte() + session +
            short(ciphers.size) + ciphers + 1 + 0
        val missing = size - (RECORD_HEADER + 4 + body.size + 2 + extensions.size())
        if (missing < 0) return null
        // Dolgu uzantısının kendi başlığı 4 bayttır; daha küçük açık kaydın sonuna eklenir.
        if (missing >= 4) extensions.extension(PADDING, ByteArray(missing - 4))
        val message = body + short(extensions.size()) + extensions.toByteArray()
        val record = byteArrayOf(0x16, 3, 1) + short(message.size + 4) + 1 + 0 + short(message.size) + message
        return record.copyOf(size)
    }

    private fun short(value: Int) = byteArrayOf((value shr 8).toByte(), value.toByte())

    private fun ByteArrayOutputStream.extension(type: Int, content: ByteArray) =
        write(short(type) + short(content.size) + content)
}
