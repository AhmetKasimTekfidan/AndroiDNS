package tr.org.pardusdpi.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import tr.org.pardusdpi.R
import tr.org.pardusdpi.core.Engine
import tr.org.pardusdpi.core.PRESETS
import tr.org.pardusdpi.core.Settings
import tr.org.pardusdpi.core.Stats
import tr.org.pardusdpi.core.Tunnel
import tr.org.pardusdpi.ui.MainActivity
import java.net.Inet6Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

/** Telefonun trafiğini karşılayan servis. Tüm işlevleri ana iş parçacığında çağrılır. */
class DpiService : VpnService() {
    private class Session(val network: VpnNetwork, val tunnel: Tunnel, val hasIpv6: Boolean)

    private val store by lazy { SettingsStore(this) }
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())
    private val checkNetwork = Runnable { if (session != null && session?.hasIpv6 != hasIpv6()) open(store.load()) }
    private var session: Session? = null
    val stats = Stats()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: android.net.Network, properties: LinkProperties) = schedule()
        override fun onLost(network: android.net.Network) = schedule()

        // Ağ değişirken art arda bildirim gelir; sonuncusundan sonra bir kez bakılır.
        private fun schedule() {
            handler.removeCallbacks(checkNetwork)
            handler.postDelayed(checkNetwork, 1000)
        }
    }

    /** Android'in kullanıma aldığı VPN ağları ve aygıt adları. */
    private val vpnDevices = ConcurrentHashMap<android.net.Network, String>()
    private val vpnCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: android.net.Network, properties: LinkProperties) {
            properties.interfaceName?.let { vpnDevices[network] = it }
        }

        override fun onLost(network: android.net.Network) {
            vpnDevices.remove(network)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val vpn = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        connectivity.registerNetworkCallback(vpn, vpnCallback)
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        connectivity.registerNetworkCallback(request, networkCallback)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            turnOff()
            return START_NOT_STICKY
        }
        val settings = store.load()
        showNotification(settings)
        if (session == null && !open(settings)) {
            Toast.makeText(this, "VPN başlatılamadı. Başka bir VPN açıksa kapatıp yeniden deneyin.", Toast.LENGTH_LONG).show()
            turnOff()
            return START_NOT_STICKY
        }
        store.enabled = true
        return START_STICKY
    }

    /** Sanal ağı verilen ayarlarla kurar; açıksa kesinti olmadan yenisiyle değiştirir. */
    fun open(settings: Settings): Boolean {
        val ipv6 = hasIpv6()
        val builder = Builder().setSession(getString(R.string.app_name)).setMtu(Tunnel.MTU)
            .addAddress(Tunnel.ADDRESS_V4, 30).addRoute("0.0.0.0", 0)
            .setConfigureIntent(openApp())
        if (ipv6) builder.addAddress(Tunnel.ADDRESS_V6, 126).addRoute("::", 0)
        if (settings.dnsAddr.isNotEmpty()) builder.addDnsServer(Tunnel.DNS_V4)
        if (settings.dnsv6Addr.isNotEmpty() && ipv6) builder.addDnsServer(Tunnel.DNS_V6)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        val device = try {
            builder.establish() ?: return false
        } catch (error: RuntimeException) { // Sistem aygıtı kuramazsa uygulama çökmesin.
            Log.e("PardusDPI", "VPN kurulamadı", error)
            return false
        }

        val previous = session
        val network = VpnNetwork(this, device)
        session = Session(network, Tunnel(network, stats, Engine(settings), cacheDir).also { it.start() }, ipv6)
        previous?.let(::close)
        current = this
        showNotification(settings)
        listener?.invoke()
        return true
    }

    /** Son kurulan sanal ağ; Android trafiği henüz ona geçirmediyse null. */
    fun activeNetwork(): android.net.Network? {
        val device = NetworkInterface.getByInetAddress(Tunnel.ADDRESS_V4)?.name ?: return null
        return vpnDevices.entries.firstOrNull { it.value == device }?.key
    }

    private fun close(session: Session) {
        session.tunnel.stop()
        session.network.interrupt()
        session.tunnel.awaitReader()
        session.network.close()
    }

    private fun turnOff() {
        store.enabled = false
        shutDown()
        stopSelf()
    }

    private fun shutDown() {
        session?.let(::close)
        session = null
        current = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        listener?.invoke()
    }

    /** Kullanıcı başka bir VPN açtı veya izni kaldırdı. Ana iş parçacığında çağrılmayabilir. */
    override fun onRevoke() {
        handler.post(::turnOff)
    }

    override fun onDestroy() {
        handler.removeCallbacks(checkNetwork)
        connectivity.unregisterNetworkCallback(networkCallback)
        connectivity.unregisterNetworkCallback(vpnCallback)
        shutDown()
        super.onDestroy()
    }

    @Suppress("DEPRECATION") // Yerine geçen işlev VPN'in altındaki ağları vermiyor.
    private fun hasIpv6() = connectivity.allNetworks.any { network ->
        val isReal = connectivity.getNetworkCapabilities(network)?.run {
            hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) && hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } ?: false
        isReal && connectivity.getLinkProperties(network)?.run {
            routes.any { it.isDefaultRoute && it.destination.address is Inet6Address } &&
                linkAddresses.any { it.address is Inet6Address && !it.address.isLinkLocalAddress }
        } ?: false
    }

    // --- Bildirim ---

    private fun openApp() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun showNotification(settings: Settings) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Çalışma durumu", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, DpiService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PardusDPI çalışıyor")
            .setContentText(PRESETS.firstOrNull { it.id == settings.preset }?.label ?: "Özel yöntem")
            .setContentIntent(openApp())
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Kapat", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        else startForeground(1, notification)
    }

    companion object {
        private const val CHANNEL = "durum"
        private const val ACTION_STOP = "tr.org.pardusdpi.KAPAT"

        /** Çalışan servis; kapalıyken null. Servis kapanırken temizlenir. */
        var current: DpiService? = null
            private set

        /** Açılıp kapanınca haber verilen arayüz. */
        var listener: (() -> Unit)? = null

        fun start(context: Context) {
            context.startForegroundService(Intent(context, DpiService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, DpiService::class.java).setAction(ACTION_STOP))
        }
    }
}
