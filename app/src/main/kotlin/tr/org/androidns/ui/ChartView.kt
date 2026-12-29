package tr.org.androidns.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import tr.org.androidns.core.Metric

val Metric.color get() = when (this) {
    Metric.NETWORK -> Palette.GREEN
    Metric.CONNECTIONS -> Palette.CYAN
    Metric.PIECES -> Palette.PURPLE
    Metric.FAKES -> Palette.ORANGE
    Metric.DNS -> Palette.PINK
}

/** Alanı dolgulu, yumuşatılmış canlı çizgi grafik. */
@SuppressLint("ViewConstructor")
class ChartView(context: Context, private val metric: Metric, private val points: Int, private val grid: Boolean) : View(context) {
    private var values = FloatArray(points)
    private var limit = 1f
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat() }
    private val rule = Paint().apply { color = Palette.BORDER; strokeWidth = 1f }
    private val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.DIM
        textSize = 10f * resources.displayMetrics.density * resources.configuration.fontScale
    }
    private val top get() = caption.textSize * 1.7f

    fun update(history: FloatArray) {
        history.copyInto(values, 0, history.size - points)
        limit = niceLimit(values.max())
        contentDescription = "${metric.title} grafiği, son değer ${rate(metric, values.last()).joined()}"
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        val color = metric.color
        fill.shader = LinearGradient(0f, top, 0f, height.toFloat(), color.withAlpha(0.28f), color.withAlpha(0.02f), Shader.TileMode.CLAMP)
        line.shader = LinearGradient(0f, 0f, width * 0.4f, 0f, color.withAlpha(if (grid) 1f else 0.15f), color, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val bottom = height - dp(3).toFloat()
        val right = width.toFloat()
        for (part in 0 until if (grid) 5 else 1) {
            val y = top + (bottom - top) * part / 4
            canvas.drawLine(0f, y, right, y, rule)
        }
        val maximum = rate(metric, limit).joined()
        canvas.drawText(maximum, right - caption.measureText(maximum) - dp(4), caption.textSize * 1.15f, caption)
        if (grid) canvas.drawText("${points / 60} dakika", dp(4).toFloat(), caption.textSize * 1.15f, caption)

        val step = right / (points - 1)
        fun y(index: Int) = bottom - (bottom - top) * values[index] / limit
        path.rewind()
        path.moveTo(0f, y(0))
        for (index in 1 until points) {
            val middle = (index - 0.5f) * step
            path.cubicTo(middle, y(index - 1), middle, y(index), index * step, y(index))
        }
        canvas.drawPath(path, line)
        path.lineTo(right, height.toFloat())
        path.lineTo(0f, height.toFloat())
        path.close()
        canvas.drawPath(path, fill)
    }
}
