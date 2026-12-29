package tr.org.pardusdpi.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Seçili sekmenin altındaki çizgi. */
class Underline(color: Int, private val thickness: Int) : Drawable() {
    private val paint = Paint().apply { this.color = color }

    override fun draw(canvas: Canvas) = bounds.run {
        canvas.drawRect(left.toFloat(), (bottom - thickness).toFloat(), right.toFloat(), bottom.toFloat(), paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Sistem artık kullanmıyor") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
