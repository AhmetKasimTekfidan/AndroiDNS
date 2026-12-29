package tr.org.androidns.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** Pardus sürümündeki renkler. */
object Palette {
    val BACKGROUND = Color.parseColor("#1D2023")
    val PANEL = Color.parseColor("#25282C")
    val BORDER = Color.parseColor("#3A3E44")
    val FIELD = Color.parseColor("#2A2D31")
    val FIELD_BORDER = Color.parseColor("#44484E")
    val TEXT = Color.parseColor("#E9EAEC")
    val DIM = Color.parseColor("#A0A4AB")
    val ACTION = Color.parseColor("#1B7AA8")
    val CYAN = Color.parseColor("#41C7F5")
    val PURPLE = Color.parseColor("#A08BF7")
    val ORANGE = Color.parseColor("#F6B13D")
    val GREEN = Color.parseColor("#43D17C")
    val PINK = Color.parseColor("#F576A0")
    val GRAY = Color.parseColor("#8A8F97")
}

fun Int.withAlpha(alpha: Float) = Color.argb((alpha * 255).toInt(), Color.red(this), Color.green(this), Color.blue(this))

fun Context.dp(value: Number) = (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
fun View.dp(value: Number) = context.dp(value)

private val LIGHT: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)

fun Context.label(content: CharSequence = "", size: Float = 14f, color: Int = Palette.TEXT, bold: Boolean = false, light: Boolean = false) =
    TextView(this).apply {
        text = content
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD else if (light) typeface = LIGHT
    }

fun Context.stack(vertical: Boolean = true, padding: Int = 0, build: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply {
    orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    isBaselineAligned = false
    setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    build()
}

fun LinearLayout.add(view: View, width: Int = MATCH_PARENT, height: Int = WRAP_CONTENT, weight: Float = 0f, top: Int = 0, start: Int = 0, gravity: Int = -1) {
    addView(view, LinearLayout.LayoutParams(width, height, weight).also {
        it.topMargin = dp(top)
        it.marginStart = dp(start)
        it.gravity = gravity
    })
}

fun box(fill: Int, border: Int, radius: Float, strokeWidth: Int = 1, dash: Float = 0f) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = radius
    if (dash > 0) setStroke(strokeWidth, border, dash, dash * 0.75f) else setStroke(strokeWidth, border)
}

fun <T : View> T.panel(): T = apply {
    background = box(Palette.PANEL, Palette.BORDER, dp(9).toFloat())
    clipToOutline = true
}

private fun View.pressable(fill: Int, border: Int) {
    val shape = box(fill, border, dp(5).toFloat())
    background = RippleDrawable(ColorStateList.valueOf(Palette.TEXT.withAlpha(0.2f)), shape, null)
}

/** @param primary vurgulu (mavi) düğme */
fun Context.button(title: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
    text = title
    isAllCaps = false
    textSize = 14f
    stateListAnimator = null
    minHeight = dp(48)
    minWidth = dp(48)
    minimumWidth = 0
    setPadding(dp(14), 0, dp(14), 0)
    val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())
    setTextColor(ColorStateList(states, intArrayOf(Palette.GRAY, Palette.TEXT)))
    fun paint() = pressable(if (primary && isEnabled) Palette.ACTION else Palette.FIELD, if (primary && isEnabled) Palette.ACTION else Palette.FIELD_BORDER)
    paint()
    tag = ::paint
    setOnClickListener { action() }
}

/** Düğmeyi rengiyle birlikte etkinleştirir veya kapatır. */
fun Button.enable(enabled: Boolean) {
    if (isEnabled == enabled) return
    isEnabled = enabled
    @Suppress("UNCHECKED_CAST") (tag as? () -> Unit)?.invoke()
}

fun Context.field(placeholder: String = "") = EditText(this).apply {
    hint = placeholder
    textSize = 14f
    setTextColor(Palette.TEXT)
    setHintTextColor(Palette.GRAY)
    background = box(Palette.FIELD, Palette.FIELD_BORDER, dp(5).toFloat())
    minHeight = dp(48)
    setPadding(dp(12), dp(8), dp(12), dp(8))
}

fun Context.toggle() = Switch(this).apply {
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    trackTintList = ColorStateList(states, intArrayOf(Palette.CYAN, Palette.GRAY))
    thumbTintList = ColorStateList(states, intArrayOf(Palette.CYAN, Color.parseColor("#D5D8DC")))
    minHeight = dp(48)
    minWidth = dp(48)
}

fun View.show(visible: Boolean) {
    visibility = if (visible) View.VISIBLE else View.GONE
}

val ViewGroup.children get() = (0 until childCount).map(::getChildAt)
