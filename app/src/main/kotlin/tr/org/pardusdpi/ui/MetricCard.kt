package tr.org.pardusdpi.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import tr.org.pardusdpi.core.Metric
import tr.org.pardusdpi.core.Monitor

/** Bir ölçümün değeri, ayrıntısı ve grafiği. */
@SuppressLint("ViewConstructor")
class MetricCard(context: Context, private val metric: Metric, large: Boolean) : LinearLayout(context) {
    private val value = context.label("0", if (large) 30f else 26f, light = true)
    private val unit = context.label("", 13f, Palette.DIM)
    private val detail = context.label("", 11.5f, Palette.DIM)
    private val chart = ChartView(context, metric, if (large) Monitor.HISTORY else 60, large)

    init {
        orientation = if (large) VERTICAL else HORIZONTAL
        val texts = context.stack {
            add(context.label(dotted(metric.color, metric.title)))
            add(context.stack(vertical = false) {
                add(value, WRAP_CONTENT)
                add(unit, WRAP_CONTENT, start = 4, gravity = Gravity.BOTTOM)
                unit.setPadding(0, 0, 0, dp(4))
            })
            add(detail)
        }
        setPadding(dp(12), dp(10), 0, 0)
        if (large) {
            add(texts)
            add(chart, height = dp(150), top = 6)
            setPadding(dp(12), dp(10), dp(12), dp(8))
        } else {
            // Grafik, metinden kalan yeri doldurur.
            add(texts, WRAP_CONTENT)
            add(chart, 0, MATCH_PARENT, 1f, start = 6)
            texts.setPadding(0, 0, 0, dp(10))
            detail.minLines = 2                        // Kartların boyu değer gelince değişmez.
        }
    }

    fun update(monitor: Monitor) {
        val (amount, name) = rate(metric, monitor.rate(metric))
        value.text = amount
        unit.text = name
        detail.text = detail(metric, monitor)
        chart.update(monitor.history(metric))
    }
}

/** Başında renkli nokta olan başlık. */
fun dotted(color: Int, title: String, mark: Char = '●') = SpannableString("$mark  $title").apply {
    setSpan(ForegroundColorSpan(color), 0, 1, 0)
}
