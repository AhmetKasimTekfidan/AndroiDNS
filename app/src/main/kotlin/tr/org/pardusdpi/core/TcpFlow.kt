package tr.org.pardusdpi.core

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.SocketChannel
import kotlin.random.Random

/**
 * Bir uygulama bağlantısı. Uygulamayla küçük bir TCP yığını üzerinden konuşur, veriyi gerçek
 * sunucuya ayrı bir soketle iletir. İlk istek [Engine]'in planına göre bölünerek gönderilir.
 *
 * Paket, ağ ve gönderici iş parçacıklarından çağrılır; durum nesnenin kilidiyle korunur.
 */
internal class TcpFlow(private val tunnel: Tunnel, val key: FlowKey, private val server: InetSocketAddress, syn: Packet) : Listener {
    /** INSPECTING: ilk istek toplanıyor. SENDING: bir gönderici yazıyor. STREAMING: veri doğrudan akıyor. */
    private enum class Phase { CONNECTING, INSPECTING, SENDING, STREAMING, CLOSED }

    private val engine = tunnel.engine
    private var phase = Phase.CONNECTING
    @Volatile var lastActivity = Tunnel.now()
        private set

    // --- Uygulama tarafı ---
    private val firstSequence = syn.sequence
    private var expected = syn.sequence + 1            // uygulamadan beklenen sıradaki bayt
    private var unacked = Random.nextInt()             // uygulamanın onayladığı yer
    private var next = unacked                         // gönderilecek sıradaki bayt
    private var highest = unacked                      // şimdiye dek gönderilen en ileri yer
    private val peerScale = syn.option(3, 1)?.coerceAtMost(14)
    private var peerWindow = syn.window
    private val mss = minOf(syn.option(2, 2) ?: 536, Tunnel.MTU - if (syn.version == 4) 40 else 60)
    private val toApp = ByteRing(BUFFER)               // onaylanana kadar burada kalır
    private var handshaken = false
    private var appClosed = false
    private var finSent = false
    private var finAcknowledged = false
    private var advertised = 0
    private var progressAt = lastActivity
    private var retransmissions = 0

    // --- Sunucu tarafı ---
    private val toServer = ByteRing(BUFFER)
    private var channel: SocketChannel? = null
    private var selection: SelectionKey? = null
    private var connectStarted = 0L
    private var roundTrip = 0L
    private var serverClosed = false
    private var outputClosed = false

    // --- İlk istek ve yeniden deneme ---
    private var level = 0
    private var probe: Distance.Probe? = null
    private var inspectingSince = 0L
    private var request: ByteArray? = null             // yanıt gelene kadar saklanır
    private val replay = ByteRing(REPLAY_LIMIT)        // istekten sonra, yanıttan önce gönderilenler
    private var plan: Plan? = null
    private var record: Stats.Connection? = null
    private var sentAt = 0L
    private var answered = false
    private var failed = false                         // gönderici çalışırken bağlantı koptu

    fun isReplacedBy(syn: Packet) = syn.sequence != firstSequence

    // --- Bağlanma ---

    fun connect(): Unit = synchronized(this) {
        phase = Phase.CONNECTING
        try {
            val socket = SocketChannel.open()
            channel = socket
            socket.configureBlocking(false)
            socket.setOption(StandardSocketOptions.TCP_NODELAY, true)
            tunnel.network.protect(socket)
            connectStarted = Tunnel.now()
            if (engine.inspects(server.port) && engine.usesDecoys(level)) probe = tunnel.distance.probe(server)
            val ready = socket.connect(server)
            tunnel.register(socket, if (ready) 0 else SelectionKey.OP_CONNECT, this) {
                synchronized(this) {
                    selection = it
                    if (ready && channel === socket) onConnected()
                }
            }
        } catch (_: IOException) {
            reset()
        }
    }

    override fun onReady(key: SelectionKey): Unit = synchronized(this) {
        if (phase == Phase.CLOSED || key !== selection) return
        try {
            if (key.isConnectable) {
                if (channel!!.finishConnect()) onConnected()
                return
            }
            if (key.isReadable) readServer()
            if (key === selection && key.isValid && key.isWritable) flush()
        } catch (_: IOException) {
            onServerFailure()
        }
    }

    private fun onConnected() {
        roundTrip = Tunnel.now() - connectStarted
        if (handshaken) {
            send()                                     // yeniden deneme: istek zaten elimizde
        } else {
            phase = if (engine.inspects(server.port)) Phase.INSPECTING else Phase.STREAMING
            sendSynAck()
        }
        updateInterest()
    }

    // --- Uygulamadan gelenler ---

    fun onPacket(packet: Packet): Unit = synchronized(this) {
        if (phase == Phase.CLOSED) return
        lastActivity = Tunnel.now()
        if (packet.has(Packet.RST)) {
            if (packet.sequence - expected in 0..BUFFER) close()
            return
        }
        if (next == unacked && !handshaken) return     // sunucuya henüz bağlanılmadı
        if (packet.has(Packet.SYN)) {
            if (!handshaken) sendSynAck()
            return
        }
        if (packet.has(Packet.ACK)) onAcknowledged(packet)
        if (phase == Phase.CLOSED) return
        if (packet.payloadSize > 0 || packet.has(Packet.FIN)) onData(packet)
        else if (packet.sequence - expected < 0) acknowledge()     // canlılık yoklaması
    }

    private fun onAcknowledged(packet: Packet) {
        val count = packet.acknowledgment - unacked
        if (count < 0 || count > highest - unacked) return
        peerWindow = packet.window shl (peerScale ?: 0)
        if (count > 0) {
            retransmissions = 0
            progressAt = lastActivity
            var bytes = count
            if (!handshaken) { handshaken = true; bytes-- }
            if (finSent && !finAcknowledged && bytes > toApp.size) { finAcknowledged = true; bytes-- }
            toApp.drop(bytes)
            unacked = packet.acknowledgment
            if (next - unacked < 0) next = unacked
        }
        pump()
        updateInterest()
        closeIfFinished()
    }

    private fun onData(packet: Packet) {
        val seen = expected - packet.sequence          // paketin daha önce alınmış kısmı
        val fresh = packet.payloadSize - seen
        if (seen >= 0 && fresh >= 0 && !appClosed) {
            val wasEmpty = toServer.size == 0
            val taken = minOf(fresh, toServer.free)
            toServer.write(packet.data, packet.payloadStart + seen, taken)
            expected += taken
            tunnel.stats.sent(taken)
            if (taken == fresh && packet.has(Packet.FIN)) { expected++; appClosed = true }
            forward(wasEmpty)
        }
        // Eksik veya yinelenen veride de beklenen yer bildirilir; uygulama kalanı yeniden gönderir.
        if (phase != Phase.CLOSED) acknowledge()
    }

    private fun forward(isWholeChunk: Boolean) {
        when (phase) {
            Phase.INSPECTING -> inspect(false)
            Phase.STREAMING -> {
                val following = if (isWholeChunk && answered && plan?.protocol == "HTTP") engine.next(toServer.toByteArray()) else null
                if (following == null) flush() else {
                    toServer.clear()
                    plan = following
                    phase = Phase.SENDING
                    tunnel.work { transmit(following) }
                }
            }
            else -> Unit                               // gönderici bitince iletilir
        }
    }

    /** İlk isteğin tamamı gelince gönderimi başlatır. */
    private fun inspect(force: Boolean) {
        val data = toServer.toByteArray()
        val state = if (appClosed && data.isEmpty()) Engine.First.OTHER else engine.classify(data, server.port)
        if (state == Engine.First.WAIT && !force && !appClosed && data.size < FIRST_LIMIT) {
            if (inspectingSince == 0L && data.isNotEmpty()) inspectingSince = Tunnel.now()
            return
        }
        if (state == Engine.First.OTHER) {
            probe?.close()
            phase = Phase.STREAMING
            flush()
            return
        }
        request = data
        toServer.clear()
        level = engine.levelFor(engine.hostOf(data))
        send()
    }

    private fun send() {
        phase = Phase.SENDING
        tunnel.work { transmit(null) }
    }

    // --- Gönderici ---

    /** [following] doluysa bağlantıdaki sonraki istek, değilse ilk istek gönderilir. */
    private fun transmit(following: Plan?) {
        val socket: SocketChannel
        val data: ByteArray?
        val probe: Distance.Probe?
        synchronized(this) {
            if (phase != Phase.SENDING) return
            socket = channel!!
            data = request
            probe = this.probe
            this.probe = null
        }
        try {
            if (following != null) {
                synchronized(this) { record?.sent(following.pieces.size, 0) }
                write(socket, following, 0)
            } else {
                val wantsDecoy = engine.usesDecoys(level) && engine.settings.matches(engine.hostOf(data!!))
                val ttl = if (wantsDecoy) probe?.result(roundTrip) ?: 0 else 0
                val first = engine.first(data!!, level, ttl > 0)
                synchronized(this) {
                    plan = first
                    if (first != null) {
                        if (record == null) record = tunnel.stats.open(first.host, first.protocol, first.touched)
                        if (first.touched) record!!.sent(first.pieces.size, if (first.decoy != null) 1 else 0)
                    }
                    sentAt = Tunnel.now()
                }
                if (first == null) write(socket, data) else write(socket, first, ttl)
            }
        } catch (_: IOException) {
            synchronized(this) { failed = true }
        } finally {
            probe?.close()
        }
        synchronized(this) {
            if (phase != Phase.SENDING || channel !== socket) return
            phase = Phase.STREAMING
            if (failed) onServerFailure() else flush()
        }
    }

    private fun write(socket: SocketChannel, plan: Plan, ttl: Int) {
        val first = plan.pieces[0]
        val second = plan.pieces.getOrNull(1)
        val decoy = plan.decoy
        when {
            second == null -> write(socket, first)
            decoy != null -> {
                writeDecoy(socket, decoy, first, ttl)
                write(socket, second)
            }
            plan.reverse -> {
                // Yolda ölen ilk parçayı, ikincisi sunucuya vardıktan sonra çekirdek yeniden iletir.
                tunnel.network.setTtl(socket, 1)
                write(socket, first)
                tunnel.network.setTtl(socket, DEFAULT_TTL)
                write(socket, second)
            }
            else -> {
                write(socket, first)
                if (plan.pause) Thread.sleep(roundTrip.coerceIn(10, 500))
                write(socket, second)
            }
        }
    }

    /**
     * Sahte veriyi sunucuya varmayacak TTL ile gönderir. Veri dosyadan kopyalanmadan gönderildiği
     * için, dosyaya sonradan yazılan gerçek veri çekirdeğin yeniden iletiminde yola çıkar.
     */
    private fun writeDecoy(socket: SocketChannel, decoy: ByteArray, real: ByteArray, ttl: Int) {
        val file = File.createTempFile("sahte", null, tunnel.cache)
        try {
            RandomAccessFile(file, "rw").use { access ->
                access.setLength(DECOY_FILE_SIZE)      // küçük dosyalar bazı telefonlarda ayrı yerde tutulur
                access.write(decoy)
                tunnel.network.setTtl(socket, ttl)
                var sent = 0L
                while (sent < decoy.size) {
                    val count = access.channel.transferTo(sent, decoy.size - sent, socket)
                    if (count == 0L) Thread.sleep(1)
                    sent += count
                }
                Thread.sleep(DECOY_DELAY)              // paket ağ kartından çıkmadan içerik değişmemeli
                access.seek(0)
                access.write(real)
                tunnel.network.setTtl(socket, DEFAULT_TTL)
            }
        } finally {
            file.delete()
        }
    }

    private fun write(socket: SocketChannel, data: ByteArray) {
        val buffer = ByteBuffer.wrap(data)
        val limit = Tunnel.now() + 10_000
        while (buffer.hasRemaining()) {
            if (socket.write(buffer) == 0) {
                if (Tunnel.now() > limit) throw IOException("sunucu veri kabul etmiyor")
                Thread.sleep(2)
            }
        }
    }

    // --- Sunucu ---

    private fun flush() {
        try {
            if (phase == Phase.STREAMING) {
                while (toServer.size > 0) {
                    val head = toServer.head()
                    val from = head.position()
                    val count = channel!!.write(head)
                    if (count <= 0) break
                    if (request != null) {
                        if (count <= replay.free) replay.write(head.array(), from, count) else request = null
                    }
                    toServer.drop(count)
                }
                if (toServer.size == 0 && appClosed && !outputClosed) {
                    outputClosed = true
                    channel!!.shutdownOutput()
                }
            }
        } catch (_: IOException) {
            onServerFailure()
            return
        }
        updateInterest()
        if (handshaken && toServer.free - advertised >= BUFFER / 2) acknowledge()
        closeIfFinished()
    }

    private fun readServer() {
        val buffer = tunnel.readBuffer
        buffer.clear()
        buffer.limit(minOf(buffer.capacity(), toApp.free))
        if (!buffer.hasRemaining()) return updateInterest()
        val count = channel!!.read(buffer)
        if (count == 0) return
        lastActivity = Tunnel.now()
        if (!answered && record != null) {
            if (!acceptAnswer(buffer.array().copyOf(maxOf(count, 0)))) return
        }
        if (count < 0) serverClosed = true else {
            tunnel.stats.received(count)
            toApp.write(buffer.array(), 0, count)
        }
        pump()
        updateInterest()
        closeIfFinished()
    }

    /** İlk yanıtı değerlendirir. Araya sokulmuş görünüyorsa isteği yeniden dener ve false döndürür. */
    private fun acceptAnswer(data: ByteArray): Boolean {
        val plan = plan ?: return true
        val alert = data.isNotEmpty() && plan.protocol == "HTTPS" && data.u8(0) == Tls.ALERT
        val redirect = plan.protocol == "HTTP" && HttpRequest.isBlockRedirect(data)
        val suspicious = data.isEmpty() || redirect || (alert && plan.decoy != null)
        if (suspicious && canRetry()) {
            if (phase == Phase.SENDING) failWhileSending() else retry()
            return false
        }
        val success = data.isNotEmpty() && !alert && !redirect
        answered = true
        request = null
        record!!.reply(success)
        if (plan.touched) engine.report(plan.host, level, plan.decoy != null, success)
        return true
    }

    private fun onServerFailure() {
        when {
            phase == Phase.CLOSED -> Unit
            phase == Phase.SENDING -> failWhileSending()
            !answered && canRetry() -> retry()
            else -> {
                if (!answered) record?.reply(false)
                reset()
            }
        }
    }

    /** Göndericinin işi bitince sonuç [transmit] içinde değerlendirilir. */
    private fun failWhileSending() {
        failed = true
        updateInterest()
    }

    private fun canRetry(): Boolean {
        val plan = plan ?: return false
        return request != null && plan.touched && plan.repeatable && engine.nextLevel(level) != null &&
            replay.size + toServer.size <= BUFFER
    }

    /** Uygulamaya sezdirmeden yeniden bağlanır ve isteği sıradaki yöntemle gönderir. */
    private fun retry() {
        val previous = plan!!
        engine.report(previous.host, level, previous.decoy != null, false)
        tunnel.stats.passiveDrop()
        level = engine.nextLevel(level)!!
        closeServer()
        plan = null
        failed = false
        outputClosed = false
        val pending = toServer.toByteArray()
        toServer.clear()
        toServer.write(replay.toByteArray(), 0, replay.size)
        toServer.write(pending, 0, pending.size)
        replay.clear()
        connect()
    }

    private fun updateInterest() {
        val selection = selection ?: return
        if (phase == Phase.CONNECTING || phase == Phase.CLOSED || !selection.isValid) return
        var operations = 0
        if (!serverClosed && !failed && toApp.free >= BUFFER / 4) operations = SelectionKey.OP_READ
        if (phase == Phase.STREAMING && toServer.size > 0) operations = operations or SelectionKey.OP_WRITE
        if (selection.interestOps() != operations) {
            selection.interestOps(operations)
            tunnel.wakeup()
        }
    }

    // --- Uygulamaya gidenler ---

    private fun pump() {
        if (!handshaken || finSent) return
        while (true) {
            val inFlight = next - unacked
            val count = minOf(toApp.size - inFlight, peerWindow - inFlight, mss)
            if (count <= 0) break
            if (inFlight == 0) progressAt = Tunnel.now()
            emit(Packet.ACK or Packet.PSH, count) { out, at -> toApp.copy(inFlight, count, out, at) }
        }
        if (serverClosed && next - unacked == toApp.size) {
            finSent = true
            if (toApp.size == 0) progressAt = Tunnel.now()
            emit(Packet.ACK or Packet.FIN)
        }
    }

    private fun acknowledge() = emit(Packet.ACK)

    private fun sendSynAck() {
        next = unacked
        progressAt = Tunnel.now()
        val size = Tunnel.MTU - if (server.address.address.size == 4) 40 else 60
        var options = byteArrayOf(2, 4, (size shr 8).toByte(), size.toByte())
        if (peerScale != null) options += byteArrayOf(1, 3, 3, WINDOW_SCALE.toByte())
        emit(Packet.SYN or Packet.ACK, options = options)
    }

    private fun emit(flags: Int, size: Int = 0, options: ByteArray = NONE, fill: (ByteArray, Int) -> Unit = { _, _ -> }) {
        val isSyn = flags and Packet.SYN != 0
        val scale = if (isSyn || peerScale == null) 0 else WINDOW_SCALE
        val window = minOf(toServer.free shr scale, 65535)
        advertised = window shl scale
        tunnel.write(Packet.tcp(key.server, key.app, next, expected, flags, window, size, options, fill))
        next += size + if (isSyn || flags and Packet.FIN != 0) 1 else 0
        if (next - highest > 0) highest = next
    }

    // --- Zamanlayıcı ve kapanış ---

    fun tick(now: Long): Unit = synchronized(this) {
        when {
            phase == Phase.CLOSED -> return
            phase == Phase.CONNECTING && now - connectStarted > CONNECT_LIMIT -> return reset()
            phase == Phase.INSPECTING && inspectingSince != 0L && now - inspectingSince > 500 -> inspect(true)
            phase == Phase.STREAMING && !answered && plan?.protocol == "HTTPS" && now - sentAt > ANSWER_LIMIT && canRetry() -> retry()
        }
        if (phase == Phase.CLOSED) return
        val waiting = now - progressAt > (1000L shl minOf(retransmissions, 5))
        if (waiting && next != unacked) {
            if (retransmissions++ > 7) return reset()
            if (!handshaken) return sendSynAck()
            next = unacked
            finSent = false
            progressAt = now
            pump()
        } else if (waiting && toApp.size > 0) {
            // Uygulamanın penceresi kapalı: pencere açılınca giden bildirim kaybolmuş olabilir.
            progressAt = now
            tunnel.write(Packet.tcp(key.server, key.app, unacked - 1, expected, Packet.ACK, 65535))
        }
        val idle = now - lastActivity
        if (idle > if (appClosed || serverClosed) HALF_CLOSED_LIMIT else IDLE_LIMIT) reset()
    }

    private fun closeIfFinished() {
        if (finAcknowledged && appClosed && toServer.size == 0) close()
    }

    fun reset(): Unit = synchronized(this) {
        if (phase == Phase.CLOSED) return
        tunnel.write(Packet.tcp(key.server, key.app, next, expected, Packet.RST or Packet.ACK, 0))
        close()
    }

    fun close(): Unit = synchronized(this) {
        if (phase == Phase.CLOSED) return
        phase = Phase.CLOSED
        closeServer()
        tunnel.remove(this)
    }

    private fun closeServer() {
        probe?.close()
        probe = null
        selection = null
        channel?.closeQuietly()
        channel = null
    }

    private companion object {
        const val WINDOW_SCALE = 2
        const val BUFFER = 65535 shl WINDOW_SCALE
        const val FIRST_LIMIT = 20_000
        const val REPLAY_LIMIT = 32_768
        const val DECOY_FILE_SIZE = 16_384L
        const val DECOY_DELAY = 6L
        const val CONNECT_LIMIT = 40_000L
        const val ANSWER_LIMIT = 5_000L
        const val HALF_CLOSED_LIMIT = 120_000L
        const val IDLE_LIMIT = 7_200_000L
        val NONE = ByteArray(0)
    }
}
