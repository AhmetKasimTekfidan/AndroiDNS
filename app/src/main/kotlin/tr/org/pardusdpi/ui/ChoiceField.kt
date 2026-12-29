package tr.org.pardusdpi.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.widget.TextView
import tr.org.pardusdpi.R

/** Dokununca seçenekleri pencerede gösteren alan. */
@SuppressLint("ViewConstructor")
class ChoiceField(context: Context, private val title: String, private val labels: List<String>, private val onSelect: (Int) -> Unit) : TextView(context) {
    var selected = 0
        set(value) {
            field = value
            text = labels[value]
            contentDescription = "$title: ${labels[value]}"
        }

    init {
        textSize = 14f
        setTextColor(Palette.TEXT)
        gravity = Gravity.CENTER_VERTICAL
        background = box(Palette.FIELD, Palette.FIELD_BORDER, dp(5).toFloat())
        minHeight = dp(48)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_expand, 0)
        setOnClickListener { choose() }
        selected = 0
    }

    private fun choose() {
        AlertDialog.Builder(context).setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                onSelect(index)
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }
}
