package tr.org.androidns.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/** Telefon açıldığında veya uygulama güncellendiğinde, açık bırakılmışsa servisi başlatır. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val expected = intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (expected && SettingsStore(context).enabled && VpnService.prepare(context) == null) DpiService.start(context)
    }
}
