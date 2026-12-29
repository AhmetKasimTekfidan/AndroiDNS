package tr.org.pardusdpi.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.TextView
import tr.org.pardusdpi.R
import tr.org.pardusdpi.core.Site
import tr.org.pardusdpi.core.Status
import java.util.zip.CRC32
import kotlin.math.max

/** Tablonun sayısal sütunları. */
enum class Column(val title: String, val value: (Site) -> Long, val format: (Long) -> String) {
    CONNECTIONS("Bağlantı", Site::connections, ::number),
    PIECES("Parça", Site::pieces, ::number),
    FAKES("Sahte", Site::fakes, ::number),
    MS("Süre", Site::ms, { if (it > 0) "${number(it)} ms" else "–" }),
    AGE("Görülme", Site::age, ::age),
}

private enum class Group(val title: String, val color: Int) {
    ANSWERED("Yanıt veren siteler", Palette.CYAN),
    TROUBLED("Sorunlu siteler", Palette.PINK),
    UNTOUCHED("Dokunulmayan siteler", Palette.GRAY),
}

private fun groupOf(site: Site) = when {
    site.status == Status.CUT || site.status == Status.SILENT -> Group.TROUBLED
    site.touched -> Group.ANSWERED
    else -> Group.UNTOUCHED
}

/** Sayı sütunlarını eşit genişlikte dizer. */
private fun Context.columns(size: Float, color: Int, bold: Boolean = false) = Column.entries.map {
    label("", size, color, bold).apply {
        gravity = Gravity.CENTER
        maxLines = 1
    }
}

/** Sütun başlıkları: üstte toplam, altta sıralama düğmesi. */
class SiteHeader(context: Context, private val onSort: (Column) -> Unit) : LinearLayout(context) {
    private val count = context.label("0 site", 15f)
    private val totals = context.columns(14f, Color.WHITE)
    private val titles = context.columns(12f, Palette.DIM, bold = true)

    init {
        orientation = VERTICAL
        setPadding(dp(12), dp(10), dp(12), 0)
        add(count)
        add(context.stack(vertical = false) {
            for ((index, column) in Column.entries.withIndex()) {
                add(context.stack {
                    minimumHeight = dp(48)
                    gravity = Gravity.CENTER
                    add(totals[index]); add(titles[index])
                    isFocusable = true
                    setOnClickListener { onSort(column) }
                }, 0, weight = 1f)
            }
        })
    }

    fun update(sites: List<Site>, sort: Column, descending: Boolean) {
        count.text = "${sites.size} site"
        for ((index, column) in Column.entries.withIndex()) {
            val answered = sites.filter { it.ms > 0 }
            totals[index].text = when (column) {
                Column.MS -> if (answered.isEmpty()) "" else "ort. ${answered.sumOf { it.ms } / answered.size}"
                Column.AGE -> ""
                else -> column.format(sites.sumOf(column.value))
            }
            titles[index].text = column.title + if (column != sort) "" else if (descending) " ▾" else " ▴"
            (titles[index].parent as View).contentDescription = "${column.title} sütununa göre sırala, toplam ${totals[index].text}"
        }
    }
}

/** Siteleri duruma göre gruplayan liste. Seçilen satırın altında ayrıntıları açılır. */
class SiteAdapter(private val context: Context, private val onProbe: (String) -> Unit) : BaseAdapter() {
    private class GroupRow(val group: Group, val sites: List<Site>)

    private var rows = emptyList<Any>()
    private var highest = emptyMap<Column, Long>()
    private var selected: String? = null
    var sort = Column.AGE
        private set
    var descending = false
        private set

    fun sortBy(column: Column) {
        descending = if (column == sort) !descending else column != Column.AGE
        sort = column
    }

    fun toggle(position: Int) {
        val site = rows.getOrNull(position) as? Site ?: return
        selected = if (selected == site.host) null else site.host
        notifyDataSetChanged()
    }

    fun update(sites: List<Site>) {
        highest = Column.entries.associateWith { column -> sites.maxOfOrNull(column.value) ?: 0 }
        val order = compareBy<Site> { if (descending) -sort.value(it) else sort.value(it) }.thenBy { it.host }
        val grouped = sites.sortedWith(order).groupBy(::groupOf)
        rows = if (sites.isEmpty()) emptyList() else Group.entries.flatMap { group ->
            val members = grouped[group].orEmpty()
            listOf(GroupRow(group, members)) + members
        }
        notifyDataSetChanged()
    }

    override fun getCount() = rows.size
    override fun getItem(position: Int) = rows[position]
    override fun hasStableIds() = true
    override fun getItemId(position: Int) = when (val row = rows[position]) {
        is Site -> row.host.hashCode().toLong() + 10
        else -> (row as GroupRow).group.ordinal.toLong() - 10_000_000_000
    }
    override fun getViewTypeCount() = 2
    override fun getItemViewType(position: Int) = if (rows[position] is Site) 0 else 1
    override fun isEnabled(position: Int) = rows[position] is Site

    override fun getView(position: Int, recycled: View?, parent: ViewGroup): View = when (val row = rows[position]) {
        is Site -> (recycled as? SiteRow ?: SiteRow(context, onProbe)).also { it.bind(row, highest, row.host == selected) }
        else -> (recycled as? GroupView ?: GroupView(context)).also { (row as GroupRow).run { it.bind(group, sites) } }
    }

    private class GroupView(context: Context) : LinearLayout(context) {
        private val title = context.label(bold = true)

        init {
            setPadding(dp(12), dp(9), dp(12), dp(9))
            add(title)
        }

        fun bind(group: Group, sites: List<Site>) {
            setBackgroundColor(group.color.withAlpha(0.13f))
            title.text = SpannableStringBuilder(dotted(group.color, group.title, '■')).append("   ${sites.size}").apply {
                setSpan(ForegroundColorSpan(group.color), length - sites.size.toString().length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }
}

private class SiteRow(context: Context, onProbe: (String) -> Unit) : LinearLayout(context) {
    private val letter = context.label("", 12f, Color.WHITE, bold = true).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val host = context.label().apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }
    private val note = context.label("", 12.5f, Palette.GRAY).apply { maxLines = 1 }
    private val cells = context.columns(13f, Color.WHITE)
    private val state = DetailItem(context, "Durum", R.drawable.ic_swap, Palette.CYAN)
    private val usage = DetailItem(context, "Bağlantı", R.drawable.ic_dns, Palette.PURPLE)
    private val packets = DetailItem(context, "Paketler", R.drawable.ic_list, Palette.ORANGE)
    private val details = context.stack(padding = 14) {
        add(state); add(usage, top = 14); add(packets, top = 14)
        add(context.button("Bu siteyi dene") { onProbe(host.text.toString()) }.apply { isFocusable = false }, top = 14)
    }

    init {
        orientation = VERTICAL
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        add(context.stack(vertical = false) {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(2))
            add(letter, dp(20), dp(20))
            add(host, 0, weight = 1f, start = 10)
            add(note, WRAP_CONTENT, start = 8)
        })
        add(context.stack(vertical = false) {
            setPadding(dp(12), 0, dp(12), dp(6))
            cells.forEach {
                it.setPadding(0, dp(3), 0, dp(3))
                add(it, 0, MATCH_PARENT, 1f)
            }
        })
        add(details)
    }

    fun bind(site: Site, highest: Map<Column, Long>, open: Boolean) {
        host.text = site.host
        note.text = site.protocol + if (site.status == Status.ANSWERED) "" else " · ${site.status.label}"
        letter.text = (site.host.removePrefix("www.").firstOrNull { it.isLetterOrDigit() } ?: '?').uppercase()
        letter.background = box(siteColor(site.host), Color.TRANSPARENT, dp(5).toFloat())
        for ((index, column) in Column.entries.withIndex()) {
            val value = column.value(site)
            val top = highest[column] ?: 0
            cells[index].text = column.format(value)
            cells[index].setTextColor(if (value > 0) Color.WHITE else Palette.GRAY)
            // Yüksek değerler sıcak renkle vurgulanır.
            val share = if (column != Column.AGE && top > 0 && value >= top * 0.6) value.toFloat() / top else 0f
            cells[index].setBackgroundColor(Palette.ORANGE.withAlpha(0.4f * share * share))
        }
        contentDescription = "${site.host}, ${note.text}, ${number(site.connections)} bağlantı, ${number(site.pieces)} parça"
        setBackgroundColor(if (open) Palette.CYAN.withAlpha(0.08f) else Color.TRANSPARENT)
        details.show(open)
        if (open) bindDetails(site)
    }

    private fun bindDetails(site: Site) {
        state.set(site.status.label, if (site.ms > 0) "Son yanıt süresi ${number(site.ms)} ms" else "Henüz yanıt süresi yok")
        usage.set(number(site.connections), "${site.protocol} · son görülme: ${age(site.age)}")
        packets.set("${number(site.pieces)} parça", if (site.touched) "${number(site.fakes)} sahte paket gönderildi"
            else "Site listesinde olmadığı için değiştirilmedi")
    }

    /** Siteye özgü renk. Site simgesi indirilmez, dışarıya istek yapılmaz. */
    private fun siteColor(host: String): Int {
        val crc = CRC32().apply { update(host.toByteArray()) }.value
        return Color.HSVToColor(floatArrayOf((crc % 360).toFloat(), 0.67f, 0.57f))
    }
}

/** Boş listede gösterilecek açıklama. */
fun emptyMessage(running: Boolean, filtered: Boolean) = when {
    !running -> "PardusDPI kapalı.\nSağ üstteki anahtarla açın."
    filtered -> "Aramaya uyan site yok."
    else -> "Henüz bağlantı yok.\nBir site açtığınızda burada görünür."
}
