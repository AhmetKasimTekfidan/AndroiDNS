package tr.org.pardusdpi.core

import java.io.IOException
import java.net.InetSocketAddress
import java.net.StandardProtocolFamily
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey

/**
 * Bir uygulama soketinin UDP trafiği.
 * @property resolver doluysa bu bir DNS sorgusudur: buraya gider, yanıt özgün sunucudan gelmiş gibi iletilir
 */
internal class UdpFlow(private val tunnel: Tunnel, val key: FlowKey, version: Int, private val resolver: InetSocketAddress?) : Listener {
    private val channel = DatagramChannel.open(if (version == 4) StandardProtocolFamily.INET else StandardProtocolFamily.INET6)
    @Volatile var lastActivity = Tunnel.now()
        private set

    init {
        try {
            channel.configureBlocking(false)
            tunnel.network.protect(channel)
            if (resolver != null) channel.connect(resolver)
            tunnel.register(channel, SelectionKey.OP_READ, this) {}
        } catch (error: IOException) {
            channel.closeQuietly()
            throw error
        }
    }

    fun send(packet: Packet) {
        lastActivity = Tunnel.now()
        val data = ByteBuffer.wrap(packet.data, packet.payloadStart, packet.payloadSize)
        try {
            if (resolver != null) channel.write(data) else channel.send(data, packet.target)
            tunnel.stats.sent(packet.payloadSize)
        } catch (_: IOException) {
            // UDP'de kayıp olağandır; uygulama gerekirse yeniden gönderir.
        }
    }

    override fun onReady(key: SelectionKey) {
        val buffer = tunnel.readBuffer
        try {
            while (true) {
                buffer.clear()
                val from = channel.receive(buffer) as InetSocketAddress? ?: return
                lastActivity = Tunnel.now()
                tunnel.stats.received(buffer.position())
                tunnel.write(Packet.udp(if (resolver != null) this.key.server else from, this.key.app, buffer.array(), buffer.position()))
            }
        } catch (_: IOException) {
            close()
        }
    }

    fun tick(now: Long) {
        if (now - lastActivity > if (resolver != null) 15_000 else 120_000) close()
    }

    fun close() {
        channel.closeQuietly()
        tunnel.remove(this)
    }
}
