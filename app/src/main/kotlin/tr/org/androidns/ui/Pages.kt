package tr.org.androidns.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.provider.Settings.ACTION_VPN_SETTINGS
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import tr.org.androidns.BuildConfig
import tr.org.androidns.core.Metric
import tr.org.androidns.core.Monitor

/** Kaydırılabilen sayfa; içerik geniş ekranda ortalanır. */
private fun Context.page(build: LinearLayout.() -> Unit) = ScrollView(this).apply {
    isVerticalScrollBarEnabled = false
    addView(stack(build = build))
}

/** Pardus'taki gibi çerçeveli form sayfası. */
private fun Context.formPage(build: LinearLayout.() -> Unit) = page {
    add(stack(padding = 16) { panel(); build() })
}

private fun Context.heading(title: String) = label(title, 15f, bold = true)

/** Son beş dakikanın büyük grafikleri. */
@SuppressLint("ViewConstructor")
class PerformancePage(context: Context) : ScrollView(context) {
    private val cards = Metric.entries.map { MetricCard(context, it, large = true).panel() }

    init {
        isVerticalScrollBarEnabled = false
        addView(context.stack { cards.forEachIndexed { index, card -> add(card, top = if (index == 0) 0 else 10) } })
    }

    fun update(monitor: Monitor) = cards.forEach { it.update(monitor) }
}

/** Yöntem, DNS ve site denemesi. */
class MethodPage(context: Context, form: SettingsForm, onTest: () -> Unit, onFind: () -> Unit) {
    val site = context.field("ornek.com").apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO
        setSingleLine()
        contentDescription = "Site denemesi"
        setOnEditorActionListener { _, _, _ -> onTest(); true }
    }
    private val test = context.button("Siteyi dene", action = onTest)
    private val find = context.button("Çalışan yöntemi bul", action = onFind)
    val output = context.label().apply { setTextIsSelectable(true); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

    val view: View = context.formPage {
        add(context.heading("Yöntem"))
        add(form.preset, top = 8)
        add(context.heading("DNS"), top = 16)
        add(form.dns, top = 8)
        add(context.label("DNS seçiliyken site adı sorguları şifresiz olarak o sağlayıcıya gider.", 13f, Palette.DIM), top = 8)
        add(context.heading("Site denemesi"), top = 16)
        add(site, top = 8)
        add(test, top = 12)
        add(find, top = 8)
        add(output, top = 14)
    }

    fun setBusy(busy: Boolean) {
        test.enable(!busy)
        find.enable(!busy)
    }
}

fun sitesPage(context: Context, form: SettingsForm): View = context.formPage {
    form.siteOptions.forEach { add(it) }
    add(context.label("Her satıra bir site yazın. Alt alan adları kendiliğinden eklenir.", 13f, Palette.DIM), top = 8)
    add(form.hosts, top = 10)
}

fun advancedPage(context: Context, form: SettingsForm): View = context.formPage {
    form.advanced.forEachIndexed { index, (title, views) ->
        add(context.heading(title), top = if (index == 0) 0 else 18)
        views.forEach { add(it) }
    }
}

fun aboutPage(context: Context): View = context.formPage {
    fun paragraph(text: String) = add(context.label(text), top = 10)

    add(context.heading("AndroiDNS ${BuildConfig.VERSION_NAME}"))
    add(context.label("by Ahmetkasim"), top = 2)
    paragraph("GoodbyeDPI yöntemlerinin telefon için yeniden yazımı. Eğitim ve test amaçlıdır.")
    paragraph("AndroiDNS bir VPN hizmeti değildir. Android root olmadan paketlere yalnızca VPN izniyle erişim verir; bu izin bunun için istenir. " +
        "Trafik telefonda işlenip doğrudan siteye gider, IP adresiniz değişmez ve IP düzeyindeki engeller aşılmaz.")
    paragraph("Şifreli içerik çözülmez. Bağlantı kayıtları diske yazılmaz.")

    add(context.heading("Pardus sürümünden farkı"), top = 18)
    paragraph("Android, root yetkisi olmadan yanlış sıra numaralı veya yanlış sağlamalı paket göndermeye izin vermez. " +
        "Bunların yerine TLS kaydı ikiye bölünür ve kesilen bağlantı daha güçlü yöntemle kendiliğinden yeniden denenir.")
    paragraph("Aynı anda yalnızca bir VPN çalışabilir. Başka bir VPN açarsanız AndroiDNS kapanır.")

    add(context.heading("Her zaman açık tutma"), top = 18)
    paragraph("Açık bırakırsanız telefon yeniden başladığında kendiliğinden çalışır. Sistem ayarlarından " +
        "\"Her zaman açık VPN\" seçeneğini de etkinleştirebilirsiniz.")
    add(context.button("Sistem VPN ayarları") { context.startActivity(Intent(ACTION_VPN_SETTINGS)) }, top = 12)
}
