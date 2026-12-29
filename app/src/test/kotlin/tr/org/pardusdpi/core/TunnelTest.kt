package tr.org.pardusdpi.core

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.DatagramChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/** Paketleri bellekte taşıyan ağ. İsteğe bağlı olarak uygulamaya giden paketlerin bir kısmını kaybeder. */
private class MemoryNetwork(private val loss: Double = 0.0) : Network {
    val fromApp = LinkedBlockingQueue<ByteArray>()
    val toApp = LinkedBlockingQueue<ByteArray>()
    private val random = Random(7)

    override fun read(buffer: ByteArray): Int = fromApp.take().let { it.copyInto(buffer); if (it.isEmpty()) -1 else it.size }
    override fun write(packet: ByteArray) { if (synchronized(random) { random.nextDouble() } >= loss) toApp.add(packet) }
    override fun protect(channel: SocketChannel) = Unit
    override fun protect(channel: DatagramChannel) = Unit
    override fun setTtl(channel: SocketChannel, ttl: Int) = Unit
}

/** Telefondaki uygulamanın yerine geçen, sıralı gönderen küçük bir TCP istemcisi. */
private class App(private val network: MemoryNetwork, port: Int, private val server: InetSocketAddress) {
    private val address = InetSocketAddress("10.111.222.1", port)
    private var sequence = 1000
    private var expected = 0
    val received = ByteArrayOutputStream()
    var wasReset = false; var wasClosed = false

    private fun send(flags: Int, data: ByteArray = ByteArray(0), options: ByteArray = ByteArray(0)) =
        network.fromApp.add(Packet.tcp(address, server, sequence, expected, flags, 8000, data.size, options) { out, at -> data.copyInto(out, at) })

    fun connect(): App {
        send(Packet.SYN, options = byteArrayOf(2, 4, 5, 180.toByte(), 1, 3, 3, 3))
        sequence++
        pump { expected != 0 || wasReset }
        return this
    }

    /** Onaylanmayan parçayı yeniden göndererek tüm veriyi iletir. */
    fun write(data: ByteArray) {
        var sent = 0
        while (sent < data.size) {
            val part = data.copyOfRange(sent, minOf(sent + 1400, data.size))
            val before = sequence
            send(Packet.ACK, part)
            pump(400) { acknowledged - (before + part.size) >= 0 || wasReset }
            if (wasReset) return
            sent += acknowledged - before
            sequence = acknowledged
        }
    }

    fun close() { send(Packet.ACK or Packet.FIN); sequence++ }

    private var acknowledged = 0

    fun pump(limit: Long = 15_000, done: () -> Boolean) {
        val end = System.currentTimeMillis() + limit
        while (!done() && System.currentTimeMillis() < end) {
            val raw = network.toApp.poll(20, TimeUnit.MILLISECONDS) ?: continue
            val packet = Packet.parse(raw, raw.size) ?: continue
            if (packet.target != address) continue
            if (packet.has(Packet.RST)) { wasReset = true; continue }
            if (packet.has(Packet.ACK)) acknowledged = packet.acknowledgment
            if (packet.has(Packet.SYN)) { expected = packet.sequence + 1; send(Packet.ACK); continue }
            val fresh = packet.sequence == expected
            if (fresh && packet.payloadSize > 0) { received.write(raw, packet.payloadStart, packet.payloadSize); expected += packet.payloadSize }
            if (fresh && packet.has(Packet.FIN)) { expected++; wasClosed = true }
            if (packet.payloadSize > 0 || packet.has(Packet.FIN)) send(Packet.ACK)
        }
    }
}

class TunnelTest {
    private val local = InetAddress.getByName("127.0.0.1")
    private val cache = Files.createTempDirectory("dpi").toFile()
    private val cleanup = mutableListOf<() -> Unit>()

    @After fun close() { cleanup.forEach { it() }; cache.deleteRecursively() }

    private fun tunnel(settings: Settings, network: MemoryNetwork): Tunnel {
        val tunnel = Tunnel(network, Stats(), Engine(settings), cache)
        tunnel.start()
        cleanup += { tunnel.stop(); network.fromApp.add(ByteArray(0)) }
        return tunnel
    }

    /** @param serve bağlantının sırası ve soketi */
    private fun server(serve: (Int, Socket) -> Unit): InetSocketAddress {
        val socket = ServerSocket(0, 50, local)
        cleanup += { socket.close() }
        thread(isDaemon = true) {
            var index = 0
            while (true) {
                val client = try { socket.accept() } catch (_: java.io.IOException) { return@thread }
                val number = index++
                thread(isDaemon = true) { try { client.use { serve(number, it) } } catch (_: java.io.IOException) { } }
            }
        }
        return InetSocketAddress(local, socket.localPort)
    }

    private fun Socket.readRequest(size: Int) = ByteArray(size).also { java.io.DataInputStream(getInputStream()).readFully(it) }
    private fun Socket.abort() { setSoLinger(true, 0); close() }

    @Test fun `veri iki yönde eksiksiz taşınır`() {
        for ((loss, size) in listOf(0.0 to 600_000, 0.05 to 100_000)) {
            val upload = Random.nextBytes(size / 3)
            val download = Random.nextBytes(size)
            var seen: ByteArray? = null
            val target = server { _, socket ->
                seen = socket.readRequest(upload.size)
                socket.getOutputStream().write(download)
                socket.shutdownOutput()
                socket.getInputStream().read()
            }
            val network = MemoryNetwork(loss)
            tunnel(Settings(), network)
            val app = App(network, 5000, target).connect()
            app.write(upload)
            app.pump(40_000) { app.wasClosed || app.wasReset }
            app.close()
            assertArrayEquals(upload, seen)
            assertArrayEquals(download, app.received.toByteArray())
        }
    }

    @Test fun `ulaşılamayan sunucu hemen reddedilir`() {
        val closed = ServerSocket(0, 1, local).use { it.localPort }
        val network = MemoryNetwork()
        tunnel(Settings(), network)
        assertTrue(App(network, 5000, InetSocketAddress(local, closed)).connect().wasReset)
    }

    @Test fun `kesilen bağlantı sezdirilmeden yeniden denenir`() {
        val hello = Tls.decoy("engelli.test", 517)!!
        val requests = java.util.Collections.synchronizedList(mutableListOf<ByteArray>())
        val target = server { index, socket ->
            requests += socket.readRequest(517)
            if (index < 2) socket.abort() else { socket.getOutputStream().write(byteArrayOf(0x16, 3, 3, 0, 1, 2)); Thread.sleep(300) }
        }
        val network = MemoryNetwork()
        val settings = Settings(extraPorts = listOf(target.port), blockPassive = true, httpsFrag = 2, reverseFrag = true)
        val tunnel = tunnel(settings, network)
        val app = App(network, 5000, target).connect()
        app.write(hello)
        app.pump { app.received.size() == 6 || app.wasReset }
        assertEquals(6, app.received.size())
        assertArrayEquals(hello, requests[0])
        assertEquals(3, requests.size)
        assertEquals(2, tunnel.engine.levelFor("engelli.test"))
        with(tunnel.stats.snapshot()) {
            assertEquals(1, totals.connections); assertEquals(2, totals.passive); assertEquals(6, totals.pieces)
            assertEquals(Status.ANSWERED, sites.single().status)
        }
    }

    @Test fun `yeniden deneme kapalıysa kesinti uygulamaya iletilir`() {
        val target = server { _, socket -> socket.readRequest(517); socket.abort() }
        val network = MemoryNetwork()
        val tunnel = tunnel(Settings(extraPorts = listOf(target.port), httpsFrag = 2), network)
        val app = App(network, 5000, target).connect()
        app.write(Tls.decoy("engelli.test", 517)!!)
        app.pump { app.wasReset }
        assertTrue(app.wasReset)
        assertEquals(Status.CUT, tunnel.stats.snapshot().sites.single().status)
    }

    @Test fun `POST isteği iki kez gönderilmez`() {
        var count = 0
        val target = server { _, socket -> count++; socket.getInputStream().read(ByteArray(100)); socket.abort() }
        val network = MemoryNetwork()
        tunnel(Settings(extraPorts = listOf(target.port), blockPassive = true, httpFrag = 2), network)
        val app = App(network, 5000, target).connect()
        app.write("POST / HTTP/1.1\r\nHost: a.test\r\nContent-Length: 0\r\n\r\n".toByteArray())
        app.pump { app.wasReset }
        assertEquals(1, count)
    }

    @Test fun `DNS sorgusu seçilen sunucuya yönlenir, QUIC reddedilir`() {
        DatagramSocket(0, local).use { resolver ->
            thread(isDaemon = true) {
                val query = DatagramPacket(ByteArray(100), 100)
                resolver.receive(query)
                resolver.send(DatagramPacket("yanit".toByteArray(), 5, query.socketAddress))
            }
            val network = MemoryNetwork()
            val tunnel = tunnel(Settings(dnsAddr = "127.0.0.1", dnsPort = resolver.localPort, blockQuic = true), network)
            val app = InetSocketAddress("10.111.222.1", 6000)
            val asked = InetSocketAddress(Tunnel.DNS_V4, 53)
            network.fromApp.add(Packet.udp(app, asked, "soru".toByteArray(), 4))
            val raw = network.toApp.poll(5, TimeUnit.SECONDS)!!
            val reply = Packet.parse(raw, raw.size)!!
            assertEquals(asked, reply.source); assertEquals(app, reply.target)
            assertEquals("yanit", String(raw, reply.payloadStart, reply.payloadSize))

            network.fromApp.add(Packet.udp(app, InetSocketAddress("1.2.3.4", 443), ByteArray(50), 50))
            assertEquals(1, network.toApp.poll(5, TimeUnit.SECONDS)!![9].toInt())
            with(tunnel.stats.snapshot().totals) { assertEquals(1, dns); assertEquals(1, quic) }
        }
    }

    @Test fun `bilinmeyen bağlantının paketi ve sanal DoT reddedilir`() {
        val network = MemoryNetwork()
        tunnel(DEFAULT_SETTINGS, network)
        val app = InetSocketAddress("10.111.222.1", 7000)
        for ((target, flags) in listOf(InetSocketAddress("1.2.3.4", 80) to Packet.ACK, InetSocketAddress(Tunnel.DNS_V4, 853) to Packet.SYN)) {
            network.fromApp.add(Packet.tcp(app, target, 5, 9, flags, 100))
            val raw = network.toApp.poll(5, TimeUnit.SECONDS)!!
            assertTrue(Packet.parse(raw, raw.size)!!.has(Packet.RST))
        }
    }
}
