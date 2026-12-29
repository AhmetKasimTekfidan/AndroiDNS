package tr.org.pardusdpi.core

const val UNKNOWN_HOST = "(adı okunamadı)"
private const val MAX_SITES = 300
private const val ANSWER_TIMEOUT = 6_000L

enum class Status(val label: String) {
    WAITING("Bekliyor"), ANSWERED("Yanıt verdi"), CUT("Kesildi"), SILENT("Yanıt yok")
}

/** @property age son görülmeden bu yana geçen milisaniye */
data class Site(val host: String, val protocol: String, val touched: Boolean, val status: Status,
                val connections: Long, val pieces: Long, val fakes: Long, val ms: Long, val age: Long)

data class Totals(val connections: Long = 0, val pieces: Long = 0, val fakes: Long = 0, val untouched: Long = 0,
                  val passive: Long = 0, val dns: Long = 0, val quic: Long = 0,
                  val download: Long = 0, val upload: Long = 0)

data class Snapshot(val uptime: Long, val totals: Totals, val sites: List<Site>)

/** Canlı istatistikler. Yalnızca bellekte tutulur, diske yazılmaz. */
class Stats(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /** Tek bir sitenin toplamları. */
    private class Entry(val host: String) {
        var protocol = ""; var touched = true; var status = Status.WAITING; var last = 0L
        var connections = 0L; var pieces = 0L; var fakes = 0L; var ms = 0L
    }

    /** Yanıtı beklenen bir bağlantı. */
    inner class Connection internal constructor(host: String, protocol: String, touched: Boolean) {
        private val started = clock()
        private var answered = false
        private val entry: Entry

        init {
            val name = host.ifEmpty { UNKNOWN_HOST }
            entry = sites.remove(name) ?: Entry(name)
            sites[name] = entry
            entry.protocol = protocol; entry.touched = touched; entry.status = Status.WAITING; entry.last = started
            entry.connections++
        }

        fun sent(pieces: Int, fakes: Int) = synchronized(this@Stats) {
            entry.pieces += pieces; entry.fakes += fakes
            totals = totals.copy(pieces = totals.pieces + pieces, fakes = totals.fakes + fakes)
        }

        /** Sunucudan gelen ilk yanıt: veri (başarılı) veya bağlantı kesme. */
        fun reply(success: Boolean) = synchronized(this@Stats) {
            if (!answered) {
                answered = true
                entry.status = if (success) Status.ANSWERED else Status.CUT
                if (success) entry.ms = clock() - started
            }
        }
    }

    private val started = clock()
    private var totals = Totals()
    private val sites = object : LinkedHashMap<String, Entry>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Entry>) = size > MAX_SITES
    }

    @Synchronized
    fun open(host: String, protocol: String, touched: Boolean): Connection {
        totals = totals.copy(connections = totals.connections + 1, untouched = totals.untouched + if (touched) 0 else 1)
        return Connection(host, protocol, touched)
    }

    @Synchronized fun passiveDrop() { totals = totals.copy(passive = totals.passive + 1) }
    @Synchronized fun dns() { totals = totals.copy(dns = totals.dns + 1) }
    @Synchronized fun quic() { totals = totals.copy(quic = totals.quic + 1) }

    // Her pakette çağrılır; bu yüzden ayrı ve ucuz tutulur.
    private val received = java.util.concurrent.atomic.AtomicLong()
    private val sent = java.util.concurrent.atomic.AtomicLong()
    fun received(bytes: Int) { received.addAndGet(bytes.toLong()) }
    fun sent(bytes: Int) { sent.addAndGet(bytes.toLong()) }

    @Synchronized
    fun snapshot(): Snapshot {
        val now = clock()
        return Snapshot((now - started) / 1000, totals.copy(download = received.get(), upload = sent.get()),
            sites.values.map {
                val age = now - it.last
                val status = if (it.status == Status.WAITING && age >= ANSWER_TIMEOUT) Status.SILENT else it.status
                Site(it.host, it.protocol, it.touched, status, it.connections, it.pieces, it.fakes, it.ms, age)
            })
    }
}
