package tr.org.pardusdpi.core

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.CancelledKeyException
import java.nio.channels.ClosedChannelException
import java.nio.channels.SelectableChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class FlowKey(val app: InetSocketAddress, val server: InetSocketAddress)

/** Seçici iş parçacığında ağ olaylarını alan taraf. */
internal interface Listener {
    fun onReady(key: SelectionKey)
}

/**
 * Uygulamaların paketlerini karşılar ve gerçek ağa aktarır.
 * @property cache sahte paketlerin geçici dosyaları için klasör
 */
class Tunnel(internal val network: Network, internal val stats: Stats, val engine: Engine, internal val cache: File) {
    internal val distance = Distance(network, engine.settings)
    private val selector = Selector.open()
    private val tasks = ConcurrentLinkedQueue<() -> Unit>()
    private val tcp = ConcurrentHashMap<FlowKey, TcpFlow>()
    private val udp = ConcurrentHashMap<FlowKey, UdpFlow>()
    @Volatile private var running = true

    // Bölme işlemleri kısa süre bekleyebilir; bu yüzden ağ döngüsünün dışında yapılır.
    private val workers = ThreadPoolExecutor(0, 64, 20, TimeUnit.SECONDS, SynchronousQueue()) { Thread(it, "dpi-gonderici") }
    private val threads = listOf(Thread(::readPackets, "dpi-paket"), Thread(::watchSockets, "dpi-ag"))

    fun start() = threads.forEach { it.start() }

    /** [Network.read] ayrıca -1 döndürmelidir. */
    fun stop() {
        running = false
        selector.wakeup()
    }

    /** Okuma iş parçacığı bitene kadar bekler; ardından aygıt güvenle kapatılabilir. */
    fun awaitReader() = threads[0].join(1000)

    // --- Uygulamalardan gelen paketler ---

    private fun readPackets() {
        val buffer = ByteArray(65536)
        while (running) {
            val size = network.read(buffer)
            if (size < 0) break
            val packet = Packet.parse(buffer, size) ?: continue
            if (packet.protocol == TCP) onTcp(packet) else onUdp(packet)
        }
    }

    private fun onTcp(packet: Packet) {
        val key = FlowKey(packet.source, packet.target)
        val flow = tcp[key]
        val isNew = packet.has(Packet.SYN) && !packet.has(Packet.ACK)
        when {
            flow != null && !(isNew && flow.isReplacedBy(packet)) -> flow.onPacket(packet)
            packet.has(Packet.RST) -> flow?.close()
            isNew -> {
                flow?.close()
                val server = destination(packet)
                if (server == null) reject(packet) else {
                    if (tcp.size >= MAX_TCP) tcp.values.minByOrNull { it.lastActivity }?.reset()
                    TcpFlow(this, key, server, packet).also { tcp[key] = it }.connect()
                }
            }
            else -> reject(packet)
        }
    }

    /** Asıl bağlanılacak adres; bağlantı reddedilecekse null. */
    private fun destination(packet: Packet): InetSocketAddress? = when (packet.target.port) {
        53 -> resolver(packet) ?: packet.target
        // Şifreli DNS sanal sunucuda yoktur; Android hemen normal DNS'e döner.
        853 -> packet.target.takeIf { packet.target.address != DNS_V4 && packet.target.address != DNS_V6 }
        else -> packet.target
    }

    private fun resolver(packet: Packet): InetSocketAddress? = with(engine.settings) {
        if (packet.version == 4) resolve(dnsAddr, dnsPort) else resolve(dnsv6Addr, dnsv6Port)
    }

    private fun resolve(address: String, port: Int) = if (address.isEmpty()) null else InetSocketAddress(address, port)

    private fun reject(packet: Packet) {
        if (packet.has(Packet.RST)) return
        val length = packet.payloadSize + (if (packet.has(Packet.SYN)) 1 else 0) + if (packet.has(Packet.FIN)) 1 else 0
        write(Packet.tcp(packet.target, packet.source, if (packet.has(Packet.ACK)) packet.acknowledgment else 0,
            packet.sequence + length, Packet.RST or Packet.ACK, 0))
    }

    private fun onUdp(packet: Packet) {
        val port = packet.target.port
        if (port == 443 && engine.settings.blockQuic) {
            stats.quic()
            write(Packet.portUnreachable(packet))
            return
        }
        val resolver = if (port == 53) resolver(packet) else null
        if (resolver != null) stats.dns()
        // Aynı uygulama soketi her hedef için aynı dış portu kullanır; görüşme ve oyunlar için gereklidir.
        val key = FlowKey(packet.source, if (resolver != null) packet.target else ANY)
        val flow = udp[key] ?: run {
            if (udp.size >= MAX_UDP) udp.values.minByOrNull { it.lastActivity }?.close()
            try {
                UdpFlow(this, key, packet.version, resolver).also { udp[key] = it }
            } catch (_: IOException) {
                return
            }
        }
        flow.send(packet)
    }

    internal fun remove(flow: TcpFlow) = tcp.remove(flow.key, flow)
    internal fun remove(flow: UdpFlow) = udp.remove(flow.key, flow)
    internal fun write(packet: ByteArray) = network.write(packet)

    // --- Gerçek ağ ---

    /** Seçiciye yalnızca kendi iş parçacığında kayıt yapılır; aksi halde kayıt select() bitene dek bekler. */
    internal fun register(channel: SelectableChannel, operations: Int, listener: Listener, done: (SelectionKey) -> Unit) = post {
        try {
            done(channel.register(selector, operations, listener))
        } catch (_: ClosedChannelException) {
            // Bağlantı kayıt sırası gelmeden kapandı.
        }
    }

    internal fun post(task: () -> Unit) {
        tasks.add(task)
        selector.wakeup()
    }

    internal fun wakeup() { selector.wakeup() }

    /** Tüm göndericiler doluysa işi ağ döngüsü yapar. */
    internal fun work(task: () -> Unit) = try {
        workers.execute(task)
    } catch (_: RejectedExecutionException) {
        post(task)
    }

    private fun watchSockets() {
        var nextTick = 0L
        while (running) {
            selector.select(if (tcp.isEmpty() && udp.isEmpty()) IDLE_WAIT else TICK)
            while (true) (tasks.poll() ?: break).invoke()
            val ready = selector.selectedKeys()
            for (key in ready) {
                try {
                    (key.attachment() as Listener).onReady(key)
                } catch (_: CancelledKeyException) {
                    // Bağlantı bu sırada başka bir iş parçacığında kapandı.
                }
            }
            ready.clear()
            val now = now()
            if (now >= nextTick) {
                nextTick = now + TICK
                tcp.values.forEach { it.tick(now) }
                udp.values.forEach { it.tick(now) }
            }
        }
        tcp.values.forEach { it.reset() }
        udp.values.forEach { it.close() }
        workers.shutdown()
        selector.close()
    }

    internal val readBuffer: ByteBuffer = ByteBuffer.allocate(65536)

    companion object {
        const val MTU = 8500
        private const val MAX_TCP = 900
        private const val MAX_UDP = 400
        private const val TICK = 500L
        private const val IDLE_WAIT = 60_000L
        private val ANY = InetSocketAddress.createUnresolved("", 0)

        // Uygulamaların gördüğü sanal ağ
        val ADDRESS_V4: InetAddress = InetAddress.getByName("10.111.222.1")
        val ADDRESS_V6: InetAddress = InetAddress.getByName("fd70:6172:6475:7300::1")
        val DNS_V4: InetAddress = InetAddress.getByName("10.111.222.2")
        val DNS_V6: InetAddress = InetAddress.getByName("fd70:6172:6475:7300::2")

        internal fun now() = System.nanoTime() / 1_000_000
    }
}
