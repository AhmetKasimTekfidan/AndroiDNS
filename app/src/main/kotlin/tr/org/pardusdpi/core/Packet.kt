package tr.org.pardusdpi.core

import java.net.InetAddress
import java.net.InetSocketAddress

const val TCP = 6
const val UDP = 17

/** Telefondaki uygulamalardan gelen bir IP paketi. */
class Packet private constructor(val data: ByteArray, val size: Int, val version: Int, val protocol: Int, val transport: Int) {
    val source = endpoint(if (version == 4) 12 else 8, transport)
    val target = endpoint(if (version == 4) 16 else 24, transport + 2)

    val sequence get() = int(transport + 4)
    val acknowledgment get() = int(transport + 8)
    val flags get() = data.u8(transport + 13)
    val window get() = data.u16(transport + 14)
    val payloadStart = transport + if (protocol == TCP) (data.u8(transport + 12) shr 4) * 4 else 8
    val payloadSize get() = size - payloadStart

    fun has(flag: Int) = flags and flag != 0

    /** SYN paketindeki seçenek değeri; yoksa null. */
    fun option(kind: Int, bytes: Int): Int? {
        var at = transport + 20
        while (at + 1 < payloadStart && data.u8(at) != 0) {
            if (data.u8(at) == 1) { at++; continue }
            val length = data.u8(at + 1)
            if (data.u8(at) == kind && length == bytes + 2) return if (bytes == 1) data.u8(at + 2) else data.u16(at + 2)
            if (length < 2) return null
            at += length
        }
        return null
    }

    private fun int(at: Int) = (data.u16(at) shl 16) or data.u16(at + 2)

    private fun endpoint(address: Int, port: Int): InetSocketAddress {
        val length = if (version == 4) 4 else 16
        return InetSocketAddress(InetAddress.getByAddress(data.copyOfRange(address, address + length)), data.u16(port))
    }

    companion object {
        const val FIN = 1; const val SYN = 2; const val RST = 4; const val PSH = 8; const val ACK = 16

        /** Tam bir TCP/UDP paketi değilse (ör. ICMP, IP parçası) null. */
        fun parse(data: ByteArray, size: Int): Packet? {
            if (size < 28) return null
            val version = data.u8(0) shr 4
            val (header, protocol, total) = when (version) {
                4 -> {
                    if (data.u16(6) and 0x3FFF != 0) return null   // parçalanmış
                    Triple((data.u8(0) and 15) * 4, data.u8(9), data.u16(2))
                }
                6 -> Triple(40, if (size > 48) data.u8(6) else return null, 40 + data.u16(4))
                else -> return null
            }
            val minimum = header + when (protocol) { TCP -> 20; UDP -> 8; else -> return null }
            if (total > size || total < minimum) return null
            return Packet(data, total, version, protocol, header).takeIf { it.payloadStart in minimum..total }
        }

        fun tcp(from: InetSocketAddress, to: InetSocketAddress, sequence: Int, acknowledgment: Int, flags: Int, window: Int,
                payloadSize: Int = 0, options: ByteArray = ByteArray(0), fill: (ByteArray, Int) -> Unit = { _, _ -> }): ByteArray {
            val header = 20 + options.size
            return build(from.address, to.address, TCP, header + payloadSize) { out, at ->
                out.put16(at, from.port); out.put16(at + 2, to.port)
                out.put32(at + 4, sequence); out.put32(at + 8, acknowledgment)
                out[at + 12] = (header / 4 shl 4).toByte(); out[at + 13] = flags.toByte()
                out.put16(at + 14, window)
                options.copyInto(out, at + 20)
                fill(out, at + header)
                at + 16
            }
        }

        fun udp(from: InetSocketAddress, to: InetSocketAddress, payload: ByteArray, payloadSize: Int): ByteArray =
            build(from.address, to.address, UDP, 8 + payloadSize) { out, at ->
                out.put16(at, from.port); out.put16(at + 2, to.port); out.put16(at + 4, 8 + payloadSize)
                payload.copyInto(out, at + 8, 0, payloadSize)
                at + 6
            }

        /** "Bu porta ulaşılamıyor" yanıtı: uygulama beklemeden başka yol (ör. TCP) dener. */
        fun portUnreachable(packet: Packet): ByteArray {
            val quoted = minOf(packet.size, 512)
            val v4 = packet.version == 4
            return build(packet.target.address, packet.source.address, if (v4) 1 else 58, 8 + quoted) { out, at ->
                out[at] = if (v4) 3 else 1
                out[at + 1] = if (v4) 3 else 4
                packet.data.copyInto(out, at + 8, 0, quoted)
                at + 2
            }
        }

        /** [body] taşıma katmanını yazar ve sağlama toplamının konumunu döndürür. */
        private fun build(from: InetAddress, to: InetAddress, protocol: Int, length: Int, body: (ByteArray, Int) -> Int): ByteArray {
            val source = from.address
            val target = to.address
            val header = if (source.size == 4) 20 else 40
            val out = ByteArray(header + length)
            if (header == 20) {
                out[0] = 0x45; out.put16(2, out.size); out[6] = 0x40; out[8] = 64; out[9] = protocol.toByte()
                source.copyInto(out, 12); target.copyInto(out, 16)
                out.put16(10, fold(sum(out, 0, 20)))
            } else {
                out[0] = 0x60; out.put16(4, length); out[6] = protocol.toByte(); out[7] = 64
                source.copyInto(out, 8); target.copyInto(out, 24)
            }
            val checksum = body(out, header)
            val pseudo = if (protocol == 1) 0L else sum(source, 0, source.size) + sum(target, 0, target.size) + protocol + length
            val value = fold(pseudo + sum(out, header, out.size))
            out.put16(checksum, if (value == 0 && protocol == UDP) 0xFFFF else value)
            return out
        }

        private fun sum(data: ByteArray, start: Int, end: Int): Long {
            var total = 0L
            var at = start
            while (at + 1 < end) { total += data.u16(at); at += 2 }
            if (at < end) total += data.u8(at) shl 8
            return total
        }

        private fun fold(total: Long): Int {
            var value = total
            while (value > 0xFFFF) value = (value and 0xFFFF) + (value shr 16)
            return value.toInt().inv() and 0xFFFF
        }

        private fun ByteArray.put16(at: Int, value: Int) { this[at] = (value shr 8).toByte(); this[at + 1] = value.toByte() }
        private fun ByteArray.put32(at: Int, value: Int) { put16(at, value ushr 16); put16(at + 2, value) }
    }
}
