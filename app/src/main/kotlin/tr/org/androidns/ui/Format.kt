package tr.org.androidns.ui

import tr.org.androidns.core.Metric
import tr.org.androidns.core.Monitor
import tr.org.androidns.core.Totals
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

private val TURKISH = Locale.forLanguageTag("tr-TR")

/** Binlik ayırıcılı, küçük değerlerde tek ondalıklı sayı. */
fun number(value: Float): String =
    if (value > 0 && value < 9.95f && value != floor(value)) String.format(TURKISH, "%.1f", value) else String.format(TURKISH, "%,.0f", value)

fun number(value: Long): String = String.format(TURKISH, "%,d", value)

/** Hızın sayısı ve birimi. */
fun rate(metric: Metric, value: Float): Pair<String, String> {
    if (metric != Metric.NETWORK) return number(value) to "/sn"
    var scaled = value
    for (unit in listOf("B/sn", "KB/sn")) {
        if (scaled < 1000) return number(scaled) to unit
        scaled /= 1000
    }
    return number(scaled) to "MB/sn"
}

fun Pair<String, String>.joined() = "$first $second"

fun detail(metric: Metric, monitor: Monitor): String {
    val totals = monitor.snapshot?.totals ?: Totals()
    return when (metric) {
        Metric.NETWORK -> "İnen ${rate(metric, monitor.download).joined()}\nGiden ${rate(metric, monitor.upload).joined()}"
        Metric.CONNECTIONS -> "Toplam ${number(totals.connections)}\nDokunulmayan ${number(totals.untouched)}"
        Metric.PIECES -> "Toplam ${number(totals.pieces)}"
        Metric.FAKES -> "Toplam ${number(totals.fakes)}\nAtlatılan engel ${number(totals.passive)}"
        Metric.DNS -> "Yönlendirilen ${number(totals.dns)}\nQUIC engeli ${number(totals.quic)}"
    }
}

/** Grafiğin üst sınırı: 1, 2, 5 × 10ⁿ */
fun niceLimit(value: Float): Float {
    if (value <= 1) return 1f
    val base = 10f.pow(floor(log10(value)))
    return listOf(1f, 2f, 5f, 10f).map { it * base }.first { it >= value }
}

fun age(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return when {
        seconds < 3 -> "şimdi"
        seconds < 60 -> "$seconds sn"
        seconds < 3600 -> "${seconds / 60} dk"
        else -> "${seconds / 3600} sa"
    }
}

fun duration(seconds: Long): String {
    val days = seconds / 86400
    val hours = seconds / 3600 % 24
    val minutes = seconds / 60 % 60
    return when {
        days > 0 -> "$days gün $hours sa"
        hours > 0 -> "$hours sa $minutes dk"
        else -> "$minutes dk ${seconds % 60} sn"
    }
}
