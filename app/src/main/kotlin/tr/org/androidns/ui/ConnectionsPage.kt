package tr.org.androidns.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.ListView
import tr.org.androidns.R
import tr.org.androidns.core.Metric
import tr.org.androidns.core.Monitor
import tr.org.androidns.core.PRESETS
import tr.org.androidns.core.Settings
import tr.org.androidns.core.dnsChoice

/** Özet kartlar, "Bu telefon" paneli ve site tablosu. */
@SuppressLint("ViewConstructor")
class ConnectionsPage(context: Context, onProbe: (String) -> Unit) : ListView(context) {
    private val cards = Metric.entries.map { MetricCard(context, it, large = false) }
    private val phone = PhonePanel(context)
    private val sites = SiteAdapter(context, onProbe)
    private val header = SiteHeader(context) { sites.sortBy(it); refresh() }
    private val empty = context.label("", 14f, Palette.DIM).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(28), dp(16), dp(28))
    }
    private var monitor: Monitor? = null
    private var query = ""

    init {
        divider = null
        isVerticalScrollBarEnabled = false
        setSelector(android.R.color.transparent)
        addHeaderView(context.stack {
            setPadding(0, 0, 0, dp(12))
            add(cardGrid())
            add(phone, top = 10)
        }, null, false)
        addHeaderView(context.stack {
            setBackgroundColor(Palette.PANEL)
            add(header)
            add(empty)
        }, null, false)
        adapter = sites
        setOnItemClickListener { _, _, position, _ -> sites.toggle(position - headerViewsCount) }
    }

    /** İlk kart tam satır, diğerleri ikişerli. */
    private fun cardGrid() = context.stack {
        panel()
        fun line(vertical: Boolean) = View(context).apply { setBackgroundColor(Palette.BORDER) }.also {
            it.minimumHeight = if (vertical) 0 else 1
        }
        add(cards[0])
        for (pair in cards.drop(1).chunked(2)) {
            add(line(false), height = 1)
            add(context.stack(vertical = false) {
                add(pair[0], 0, MATCH_PARENT, 1f)
                add(line(true), 1, MATCH_PARENT)
                add(pair[1], 0, MATCH_PARENT, 1f)
            })
        }
    }

    fun search(text: String) {
        query = text.trim().lowercase()
        refresh()
    }

    fun update(monitor: Monitor) {
        this.monitor = monitor
        cards.forEach { it.update(monitor) }
        refresh()
    }

    fun describe(settings: Settings, running: Boolean) = phone.update(settings, running)

    private fun refresh() {
        val snapshot = monitor?.snapshot
        val shown = snapshot?.sites.orEmpty().filter { query in it.host }
        header.update(shown, sites.sort, sites.descending)
        sites.update(shown)
        empty.show(shown.isEmpty())
        empty.text = emptyMessage(snapshot != null, snapshot?.sites.orEmpty().isNotEmpty())
    }
}

/** Pardus'taki yan panelin telefondaki karşılığı; dokununca açılır. */
@SuppressLint("ViewConstructor")
private class PhonePanel(context: Context) : android.widget.LinearLayout(context) {
    private val summary = context.label("", 13f, Palette.DIM)
    private val arrow = ImageView(context).apply { setImageResource(R.drawable.ic_expand); setColorFilter(Palette.DIM) }
    private val service = DetailItem(context, "Servis", R.drawable.ic_power, Palette.CYAN)
    private val method = DetailItem(context, "Yöntem", R.drawable.ic_tune, Palette.PURPLE)
    private val dns = DetailItem(context, "DNS", R.drawable.ic_dns, Palette.ORANGE)
    private val scope = DetailItem(context, "Kapsam", R.drawable.ic_list, Palette.GREEN)
    private val system = DetailItem(context, "Sistem", R.drawable.ic_phone, Palette.PINK)
    private val details = context.stack(padding = 14) {
        add(context.label("Ayrıntılarını görmek için tablodan bir site seçin. Site adları yalnızca bellekte tutulur ve servis kapanınca silinir.",
            13f, Palette.DIM).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = box(0, Palette.FIELD_BORDER, dp(6).toFloat(), 1, dp(4).toFloat())
        })
        listOf(service, method, dns, scope, system).forEach { add(it, top = 16) }
        show(false)
    }

    init {
        orientation = VERTICAL
        panel()
        val head = context.stack(vertical = false) {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            add(ImageView(context).apply { setImageResource(R.drawable.ic_phone) }, dp(24), dp(24))
            add(context.stack {
                add(context.label("Bu telefon", 16f))
                add(summary)
            }, 0, weight = 1f, start = 12)
            add(arrow, dp(24), dp(24))
        }
        head.setOnClickListener { setOpen(details.visibility != VISIBLE) }
        add(head)
        add(details)
        system.set("Android ${Build.VERSION.RELEASE}", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
        setOpen(false)
    }

    private fun setOpen(open: Boolean) {
        details.show(open)
        arrow.rotation = if (open) 180f else 0f
        arrow.contentDescription = if (open) "Ayrıntıları gizle" else "Ayrıntıları göster"
    }

    fun update(settings: Settings, running: Boolean) {
        val preset = PRESETS.firstOrNull { it.id == settings.preset }?.label ?: "Özel"
        val resolver = settings.dnsChoice()?.label ?: "Özel DNS"
        summary.text = "${if (running) "Çalışıyor" else "Kapalı"} · $preset · $resolver"
        service.set(if (running) "Çalışıyor" else "Kapalı", if (running) "Telefon her açıldığında kendiliğinden çalışır."
            else "Bağlantılar değiştirilmeden gidiyor.")
        val steps = listOfNotNull(
            "paketi böler".takeIf { settings.httpsFrag > 0 || settings.splitName || settings.fragBySni || settings.tlsRecord },
            "ters sırada gönderir".takeIf { settings.reverseFrag },
            "sahte paket ekler".takeIf { settings.sendsFakes },
            "QUIC'i kapatır".takeIf { settings.blockQuic },
            "engeli atlatmayı yeniden dener".takeIf { settings.blockPassive })
        method.set(preset, steps.joinToString().replaceFirstChar { it.uppercase() })
        dns.set(resolver, if (settings.dnsAddr.isEmpty()) "Sistem ayarı kullanılır" else "${settings.dnsAddr}:${settings.dnsPort} · şifresiz")
        scope.set(if (settings.blacklist) "${settings.hosts.size} site" else "Tüm siteler",
            if (settings.blacklist) "Yalnızca listedekiler" else "Liste kullanılmıyor")
    }
}
