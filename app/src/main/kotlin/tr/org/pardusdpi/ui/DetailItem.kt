package tr.org.pardusdpi.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.ImageView
import android.widget.LinearLayout

/** Renkli simge, küçük başlık, kalın değer ve açıklama. */
@SuppressLint("ViewConstructor")
class DetailItem(context: Context, title: String, icon: Int, color: Int) : LinearLayout(context) {
    private val value = context.label(bold = true)
    private val detail = context.label("", 13f, Palette.DIM)

    init {
        orientation = HORIZONTAL
        add(ImageView(context).apply {
            setImageResource(icon)
            setColorFilter(color)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = box(color.withAlpha(0.2f), Color.TRANSPARENT, dp(7).toFloat())
        }, dp(46), dp(46), gravity = Gravity.TOP)
        add(context.stack {
            add(context.label(title, 13f, Palette.DIM))
            add(value)
            add(detail)
        }, MATCH_PARENT, start = 14)
    }

    fun set(text: String, description: String) {
        value.text = text
        detail.text = description
        detail.show(description.isNotEmpty())
    }
}
