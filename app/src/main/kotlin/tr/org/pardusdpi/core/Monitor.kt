package tr.org.pardusdpi.core

/** Grafiklerdeki ölçümler. */
enum class Metric(val title: String) {
    NETWORK("Ağ"), CONNECTIONS("Bağlantı"), PIECES("Parça"), FAKES("Sahte paket"), DNS("DNS")
}

/** Ardışık durumlardan saniyelik hızları ve son beş dakikanın geçmişini çıkarır. */
class Monitor {
    var snapshot: Snapshot? = null
        private set
    var download = 0f
        private set
    var upload = 0f
        private set
    private val history = Metric.entries.associateWith { FloatArray(HISTORY) }
    private var sampledAt = 0L

    fun history(metric: Metric) = history.getValue(metric)
    fun rate(metric: Metric) = history(metric).last()

    /** @param current servis kapalıysa null */
    fun sample(current: Snapshot?, now: Long) {
        val seconds = (now - sampledAt).coerceAtLeast(1) / 1000f
        val before = snapshot?.totals
        // Servis yeniden başlamışsa sayaçlar geriler; o örnekte hız sıfır sayılır.
        val after = current?.totals?.takeIf { before != null && it.download >= before.download && it.connections >= before.connections }
        fun rate(value: (Totals) -> Long) = if (after == null) 0f else (value(after) - value(before!!)) / seconds
        download = rate { it.download }
        upload = rate { it.upload }
        push(Metric.NETWORK, download + upload)
        push(Metric.CONNECTIONS, rate { it.connections })
        push(Metric.PIECES, rate { it.pieces })
        push(Metric.FAKES, rate { it.fakes })
        push(Metric.DNS, rate { it.dns })
        snapshot = current
        sampledAt = now
    }

    private fun push(metric: Metric, value: Float) = with(history(metric)) {
        copyInto(this, 0, 1)
        this[lastIndex] = value.coerceAtLeast(0f)
    }

    companion object {
        const val HISTORY = 300
    }
}
