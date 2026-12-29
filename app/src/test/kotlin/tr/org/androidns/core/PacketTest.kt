package tr.org.androidns.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetSocketAddress
import kotlin.random.Random

/** Bağımsız, yavaş ama açık sağlama toplamı. */
private fun checksum(data: ByteArray): Int {
    val total = (data + if (data.size % 2 == 1) byteArrayOf(0) else ByteArray(0)).toList().chunked(2)
        .sumOf { (a, b) -> ((a.toInt() and 255) shl 8) + (b.toInt() and 255) }
    return generateSequence(total) { (it and 0xFFFF) + (it shr 16) }.first { it <= 0xFFFF }
}

private fun transportSum(packet: ByteArray, protocol: Int): Int {
    val v4 = packet.u8(0) shr 4 == 4
    val header = if (v4) 20 else 40
    val addresses = if (v4) packet.copyOfRange(12, 20) else packet.copyOfRange(8, 40)
    val length = packet.size - header
    return checksum(addresses + byteArrayOf(0, protocol.toByte(), (length shr 8).toByte(), length.toByte()) + packet.copyOfRange(header, packet.size))
}

class PacketTest {
    private val pairs = listOf("10.0.0.1" to "1.2.3.4", "fd00::1" to "2001:db8::2")
        .map { InetSocketAddress(it.first, 40000) to InetSocketAddress(it.second, 443) }

    @Test fun `TCP paketi yazılıp okunur`() {
        for ((from, to) in pairs) for (size in listOf(0, 1, 777)) {
            val payload = Random.nextBytes(size)
            val raw = Packet.tcp(from, to, -5, 7, Packet.ACK or Packet.PSH, 1000, size, byteArrayOf(2, 4, 5, 100, 1, 3, 3, 7)) { out, at -> payload.copyInto(out, at) }
            val packet = Packet.parse(raw, raw.size)!!
            assertEquals(from, packet.source); assertEquals(to, packet.target)
            assertEquals(-5, packet.sequence); assertEquals(7, packet.acknowledgment); assertEquals(1000, packet.window)
            assertEquals(1380, packet.option(2, 2)); assertEquals(7, packet.option(3, 1)); assertNull(packet.option(8, 8))
            assertArrayEquals(payload, raw.copyOfRange(packet.payloadStart, packet.payloadStart + packet.payloadSize))
            assertEquals(0xFFFF, transportSum(raw, TCP))
            if (packet.version == 4) assertEquals(0xFFFF, checksum(raw.copyOf(20)))
        }
    }

    @Test fun `UDP ve ICMP paketleri doğru sağlama taşır`() {
        for ((from, to) in pairs) {
            val raw = Packet.udp(from, to, Random.nextBytes(101), 101)
            assertEquals(0xFFFF, transportSum(raw, UDP))
            val reply = Packet.portUnreachable(Packet.parse(raw, raw.size)!!)
            val v4 = reply.u8(0) shr 4 == 4
            if (v4) assertEquals(0xFFFF, checksum(reply.copyOfRange(20, reply.size))) else assertEquals(0xFFFF, transportSum(reply, 58))
            assertEquals(if (v4) 0x0303 else 0x0104, reply.u16(if (v4) 20 else 40))
        }
    }

    @Test fun `bozuk paketler hata vermez`() {
        val raw = Packet.tcp(pairs[0].first, pairs[0].second, 1, 1, Packet.ACK, 1, 10)
        for (size in 0 until raw.size) assertNull(Packet.parse(raw, size))
        repeat(20_000) {
            val data = raw.copyOf(60).also { bytes -> repeat(4) { bytes[Random.nextInt(60)] = Random.nextInt().toByte() } }
            Packet.parse(data, 60)?.run { option(2, 2); payloadSize }
        }
    }

    @Test fun `halka tampon sırayı korur`() {
        val ring = ByteRing(10_000)
        val expected = java.util.ArrayDeque<Byte>()
        repeat(3_000) {
            val data = Random.nextBytes(Random.nextInt(0, minOf(ring.free, 3000) + 1))
            ring.write(data, 0, data.size); data.forEach(expected::add)
            assertArrayEquals(expected.toByteArray(), ring.toByteArray())
            ring.drop(Random.nextInt(0, ring.size + 1)); while (expected.size > ring.size) expected.poll()
        }
    }
}
