package tr.org.pardusdpi.vpn

import android.content.Context
import tr.org.pardusdpi.core.Settings
import tr.org.pardusdpi.core.settingsFrom
import tr.org.pardusdpi.core.toMap

/** Ayarların telefondaki kaydı. Site geçmişi burada tutulmaz. */
class SettingsStore(context: Context) {
    private val options = context.getSharedPreferences("ayarlar", Context.MODE_PRIVATE)
    private val state = context.getSharedPreferences("durum", Context.MODE_PRIVATE)

    fun load(): Settings = settingsFrom(options.all.mapValues { it.value.toString() })

    fun save(settings: Settings) {
        val editor = options.edit()
        settings.toMap().forEach { (key, value) -> editor.putString(key, value) }
        editor.apply()
    }

    /** Kullanıcı servisi açık mı bıraktı? Telefon açılınca buna göre başlatılır. */
    var enabled: Boolean
        get() = state.getBoolean("acik", false)
        set(value) = state.edit().putBoolean("acik", value).apply()
}
