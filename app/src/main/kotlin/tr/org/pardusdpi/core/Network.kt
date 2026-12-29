package tr.org.pardusdpi.core

import java.nio.channels.DatagramChannel
import java.nio.channels.SocketChannel

const val DEFAULT_TTL = -1

/** Motorun işletim sistemine bağlandığı yer. Android'de VpnService, testlerde benzetim sağlar. */
interface Network {
    /** Uygulamalardan sıradaki paketi okur; ağ kapandıysa -1. */
    fun read(buffer: ByteArray): Int
    fun write(packet: ByteArray)

    /** Soketin trafiğini VPN'in dışından, gerçek ağdan geçirir. */
    fun protect(channel: SocketChannel)
    fun protect(channel: DatagramChannel)
    fun setTtl(channel: SocketChannel, ttl: Int)
}
