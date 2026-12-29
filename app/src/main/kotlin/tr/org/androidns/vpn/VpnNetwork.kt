package tr.org.androidns.vpn

import android.annotation.SuppressLint
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import tr.org.androidns.core.Network
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.Socket
import java.nio.channels.DatagramChannel
import java.nio.channels.SocketChannel

/** Android'in sanal ağ aygıtı ve soket işlevleri. */
class VpnNetwork(private val service: VpnService, private val device: ParcelFileDescriptor) : Network {
    private val input = FileInputStream(device.fileDescriptor)
    private val output = FileOutputStream(device.fileDescriptor)
    private val stop = ParcelFileDescriptor.createPipe()
    private val polled = arrayOf(watch(device), watch(stop[0]))

    private fun watch(descriptor: ParcelFileDescriptor) = StructPollfd().apply {
        fd = descriptor.fileDescriptor
        events = OsConstants.POLLIN.toShort()
    }

    override fun read(buffer: ByteArray): Int {
        while (true) {
            try {
                Os.poll(polled, -1)
                if (polled[1].revents.toInt() != 0) return -1
                val size = input.read(buffer)
                if (size > 0) return size
            } catch (error: ErrnoException) {
                if (error.errno != OsConstants.EINTR) return -1
            } catch (_: IOException) {
                return -1
            }
        }
    }

    override fun write(packet: ByteArray) = try {
        output.write(packet)
    } catch (_: IOException) {
        // Ağ kapanıyor ya da kuyruk dolu; TCP kaybolan paketi yeniden gönderir.
    }

    override fun protect(channel: SocketChannel) {
        if (!service.protect(channel.socket())) throw IOException("soket VPN dışına alınamadı")
    }

    override fun protect(channel: DatagramChannel) {
        if (!service.protect(channel.socket())) throw IOException("soket VPN dışına alınamadı")
    }

    override fun setTtl(channel: SocketChannel, ttl: Int) {
        val socket = channel.socket()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ParcelFileDescriptor.fromSocket(socket).use { setTtl(it.fileDescriptor, ttl) }
        } else {
            setTtl(descriptorOf(socket), ttl)
        }
    }

    /** Soket IPv6 türünde olup IPv4 taşıyabilir; bu yüzden iki ayar da yapılır, biri yeterlidir. */
    private fun setTtl(socket: FileDescriptor, ttl: Int) {
        val v4 = set(socket, OsConstants.IPPROTO_IP, OsConstants.IP_TTL, ttl)
        val v6 = set(socket, OsConstants.IPPROTO_IPV6, OsConstants.IPV6_UNICAST_HOPS, ttl)
        if (!v4 && !v6) throw IOException("TTL ayarlanamadı")
    }

    private fun set(socket: FileDescriptor, level: Int, option: Int, value: Int) = try {
        Os.setsockoptInt(socket, level, option, value)
        true
    } catch (_: ErrnoException) {
        false
    }

    /**
     * Android 10'dan önce [ParcelFileDescriptor.fromSocket] kopya değil soketin kendisini verir; onu
     * kapatmak bağlantıyı koparır. Bu işlev Android 8'de serbest, Android 9'un izinli listesindedir.
     */
    @SuppressLint("DiscouragedPrivateApi")
    private fun descriptorOf(socket: Socket) = try {
        Socket::class.java.getMethod("getFileDescriptor$").invoke(socket) as FileDescriptor
    } catch (error: ReflectiveOperationException) {
        throw IOException(error)
    }

    /** Bekleyen okumayı sonlandırır. */
    fun interrupt() = stop[1].close()

    fun close() {
        device.close()
        stop[0].close()
    }
}
