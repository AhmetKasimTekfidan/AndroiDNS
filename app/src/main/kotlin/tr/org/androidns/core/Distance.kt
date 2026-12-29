package tr.org.androidns.core

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.channels.SocketChannel

/**
 * Sunucuya varmayan en büyük TTL'i bulur.
 *
 * Asıl bağlantıyla aynı anda, düşük TTL'li deneme bağlantıları açılır. Asıl bağlantı kurulduğu
 * halde kurulamayan deneme, o TTL'in sunucuya yetmediğini gösterir. Hepsi kurulursa sunucu
 * yakındır ve sahte paket gönderilmez; yoksa sahte veri sunucuya ulaşıp bağlantıyı bozardı.
 */
internal class Distance(private val network: Network, settings: Settings) {
    private val candidates = candidates(settings)
    private val known = object : LinkedHashMap<InetAddress, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<InetAddress, Int>) = size > 1000
    }

    inner class Probe internal constructor(private val address: InetAddress, private val channels: List<Pair<Int, SocketChannel>>) {
        private val started = System.nanoTime()

        /** [roundTrip] asıl bağlantının kurulma süresidir (ms). Sahte paket gönderilmeyecekse 0 döner. */
        fun result(roundTrip: Long): Int {
            synchronized(known) { known[address] }?.let { close(); return it }
            val wait = roundTrip + roundTrip / 4 + 20 - (System.nanoTime() - started) / 1_000_000
            if (wait > 0) Thread.sleep(wait)
            val ttl = channels.filterNot { (_, channel) -> reached(channel) }.maxOfOrNull { it.first } ?: 0
            close()
            synchronized(known) { known[address] = ttl }
            return ttl
        }

        fun close() = channels.forEach { it.second.closeQuietly() }

        private fun reached(channel: SocketChannel) = try {
            channel.finishConnect()
        } catch (_: IOException) {
            false
        }
    }

    fun probe(target: InetSocketAddress): Probe {
        val needed = if (synchronized(known) { target.address in known }) emptyList() else candidates
        return Probe(target.address, needed.mapNotNull { ttl -> open(target, ttl)?.let { ttl to it } })
    }

    private fun open(target: InetSocketAddress, ttl: Int): SocketChannel? {
        val channel = SocketChannel.open()
        return try {
            channel.configureBlocking(false)
            network.protect(channel)
            network.setTtl(channel, ttl)
            channel.connect(target)
            channel
        } catch (_: IOException) {
            channel.closeQuietly()
            null
        }
    }

    companion object {
        fun candidates(settings: Settings): List<Int> {
            val largest = if (settings.setTtl > 0) settings.setTtl else settings.autoTtlMax
            val smallest = settings.minTtl.coerceAtMost(largest)
            // Dört denemeyle aralığı tarar: ör. 10 → 10, 7, 5, 3
            return generateSequence(largest) { it * 7 / 10 }.takeWhile { it >= smallest }.take(4).toList()
        }
    }
}

internal fun java.io.Closeable.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // Kapanan bağlantıda yapılacak bir şey yok.
    }
}
