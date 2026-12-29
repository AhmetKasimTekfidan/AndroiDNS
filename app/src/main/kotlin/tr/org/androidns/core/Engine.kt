package tr.org.androidns.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

const val DECOY_HOST = "www.w3.org"

/**
 * Bir isteğin nasıl gönderileceği.
 * @property pieces bir veya iki parça
 * @property decoy ilk parçanın yerine önden gönderilecek, aynı boydaki sahte veri
 * @property reverse ikinci parça sunucuya önce ulaşsın
 * @property pause parçalar arasında bir gidiş dönüş süresi beklensin
 */
class Plan(
    val host: String,
    val protocol: String,
    val touched: Boolean,
    val pieces: List<ByteArray>,
    val decoy: ByteArray? = null,
    val reverse: Boolean = false,
    val pause: Boolean = false,
    val repeatable: Boolean = true,
)

/** Hangi isteğin nasıl bölüneceğine karar verir. Ağa doğrudan erişmez. */
class Engine(val settings: Settings) {
    private val httpsPorts = settings.extraPorts.toSet() + 443
    private val httpPorts = settings.extraPorts.toSet() + 80
    private val customDecoys = settings.fakeHex.map(::hexBytes)
    private val decoyHosts = settings.fakeSni.ifEmpty { listOf(DECOY_HOST) }

    /** Ayar -> daha güçlü -> daha uyumlu -> hiç dokunma. Bir deneme kesilirse sıradakine geçilir. */
    private val levels = listOf(
        settings,
        settings.copy(splitName = true, tlsRecord = true, reverseFrag = true, setTtl = 0, autoTtl = false),
        settings.copy(splitName = true, tlsRecord = false, reverseFrag = true, setTtl = 0, autoTtl = false,
            hostReplace = false, hostRemoveSpace = false, hostMixCase = false, additionalSpace = false),
        Settings(blacklist = settings.blacklist, allowNoSni = settings.allowNoSni, hosts = settings.hosts),
    ).distinctBy { it.copy(preset = "") }

    private val learned = ConcurrentHashMap<String, Int>()
    private val decoyFailures = AtomicInteger()
    private val decoySuccesses = AtomicInteger()

    fun inspects(port: Int) = port in httpsPorts || port in httpPorts || settings.httpAllPorts
    fun nextLevel(level: Int) = (level + 1).takeIf { settings.blockPassive && it < levels.size }
    fun levelFor(host: String) = learned[host] ?: 0

    /** Bir düzeyin sonucu. Çalışan düzey hatırlanır, sonraki bağlantı oradan başlar. */
    fun report(host: String, level: Int, usedDecoy: Boolean, success: Boolean) {
        if (usedDecoy) (if (success) decoySuccesses else decoyFailures).incrementAndGet()
        if (success && level > 0) {
            if (learned.size > 500) learned.clear()
            learned[host] = level
        }
    }

    /** Sahte paketler bu ağda üst üste sorun çıkarıyorsa kullanılmaz. */
    private val decoysWork get() = decoyFailures.get() < 3 || decoySuccesses.get() > decoyFailures.get()

    fun usesDecoys(level: Int) = levels[level].sendsFakes && decoysWork

    /** İlk isteğin durumu. */
    enum class First { WAIT, READY, OTHER }

    fun classify(data: ByteArray, port: Int): First {
        val https = port in httpsPorts
        return when {
            data.isEmpty() -> First.WAIT
            https && data.u8(0) == 0x16 && data.size < 6 -> First.WAIT
            https && Tls.isClientHello(data) -> if (Tls.isComplete(data)) First.READY else First.WAIT
            (port in httpPorts || settings.httpAllPorts) && HttpRequest.mayStart(data) ->
                if (HttpRequest.isComplete(data)) First.READY else First.WAIT
            else -> First.OTHER
        }
    }

    fun hostOf(data: ByteArray): String = Tls.findSni(data)?.let { String(data, it.start, it.end - it.start, Charsets.ISO_8859_1) }
        ?: HttpRequest.parse(data)?.host ?: ""

    /** İlk istek için gönderim planı; tanınmayan veride null. */
    fun first(data: ByteArray, level: Int, decoys: Boolean): Plan? {
        val current = levels[level]
        return if (Tls.isClientHello(data)) https(data, current, decoys) else http(data, current, decoys)
    }

    private fun https(data: ByteArray, settings: Settings, decoys: Boolean): Plan {
        val sni = Tls.findSni(data)
        val host = sni?.let { String(data, it.start, it.end - it.start, Charsets.ISO_8859_1) } ?: ""
        if (!settings.matches(host)) return Plan(host, "HTTPS", false, listOf(data))

        val useDecoy = decoys && settings.sendsFakes
        var position = when {
            sni != null && settings.splitName -> sni.middle
            sni != null && settings.fragBySni -> sni.start
            // Sahte paket ilk parçayla aynı boydadır; birkaç bayta anlamlı bir sahte istek sığmaz.
            sni != null && useDecoy && settings.httpsFrag in 1..99 -> sni.middle
            settings.httpsFrag == 0 && useDecoy -> data.size - 1
            else -> settings.httpsFrag
        }
        var stream = data
        if (settings.tlsRecord) {
            val record = if (sni != null) sni.middle else 6
            stream = Tls.splitRecord(data, record)
            position = if (position == 0 || position == record) record else if (position > record) position + 5 else position
        }
        val decoy = if (useDecoy) decoy(position) { Tls.decoy(decoyHosts.random(), it) } else null
        return Plan(host, "HTTPS", true, cut(stream, position), decoy, settings.reverseFrag)
    }

    private fun http(data: ByteArray, settings: Settings, decoys: Boolean): Plan? {
        val request = HttpRequest.parse(data) ?: return null
        if (!settings.matches(request.host)) {
            return Plan(request.host, "HTTP", false, listOf(data), repeatable = request.isRepeatable)
        }
        var stream = request.disguised(settings)
        var position = if (settings.splitName) HttpRequest.nameMiddle(stream) else settings.httpFrag
        var decoy: ByteArray? = null
        if (decoys && settings.sendsFakes) {
            stream = HttpRequest.withHostLast(stream)
            val middle = HttpRequest.nameMiddle(stream)
            decoy = decoy(middle) { HttpRequest.decoy(decoyHosts.random(), it) }
            if (decoy != null || settings.splitName) position = middle
        }
        return Plan(request.host, "HTTP", true, cut(stream, position), decoy, settings.reverseFrag,
            repeatable = request.isRepeatable)
    }

    /** Aynı bağlantıdaki sonraki HTTP isteği; değişmeyecekse null. */
    fun next(data: ByteArray): Plan? {
        if (settings.maxPayload in 1 until data.size) return null
        val request = HttpRequest.parse(data) ?: return null
        if (!settings.matches(request.host)) return null
        val stream = request.disguised(settings)
        val pieces = cut(stream, settings.httpPersistentFrag)
        if (pieces.size == 1 && stream.contentEquals(data)) return null
        return Plan(request.host, "HTTP", true, pieces, pause = !settings.httpPersistentNowait)
    }

    private fun decoy(size: Int, standard: (Int) -> ByteArray?): ByteArray? = when {
        size <= 0 -> null
        customDecoys.isNotEmpty() -> customDecoys.random().let { ByteArray(size) { i -> it[i % it.size] } }
        settings.fakeRandom -> Random.nextBytes(size)
        else -> standard(size)
    }

    private fun cut(data: ByteArray, position: Int) =
        if (position in 1 until data.size) listOf(data.copyOfRange(0, position), data.copyOfRange(position, data.size))
        else listOf(data)
}
