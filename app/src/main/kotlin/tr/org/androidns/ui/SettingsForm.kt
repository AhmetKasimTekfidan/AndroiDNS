package tr.org.androidns.ui

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import tr.org.androidns.core.DNS_CHOICES
import tr.org.androidns.core.HOSTS_OPTION
import tr.org.androidns.core.Number
import tr.org.androidns.core.OPTION_GROUPS
import tr.org.androidns.core.Option
import tr.org.androidns.core.PRESETS
import tr.org.androidns.core.SITE_OPTIONS
import tr.org.androidns.core.Settings
import tr.org.androidns.core.Text
import tr.org.androidns.core.Toggle
import tr.org.androidns.core.dnsChoice
import tr.org.androidns.core.withPreset

private const val CUSTOM_LABEL = "Özel (Gelişmiş sekmesi)"

/**
 * Yöntem, Site listesi ve Gelişmiş sayfalarındaki ayar alanları.
 * Değişiklikler "Uygula"ya basılana kadar yalnızca ekrandadır.
 */
class SettingsForm(private val context: Context, private val onChange: () -> Unit) {
    /** Bir ayarı ekranda gösterir ve ekrandan okur. */
    private class Field(val show: (Settings) -> Unit, val read: (Settings) -> Settings)

    private val fields = mutableListOf<Field>()
    private var loading = false

    val preset: ChoiceField = ChoiceField(context, "Yöntem", PRESETS.map { it.label } + CUSTOM_LABEL, ::choosePreset)
    val dns: ChoiceField = ChoiceField(context, "DNS", DNS_CHOICES.map { it.label } + CUSTOM_LABEL, ::chooseDns)
    val siteOptions = SITE_OPTIONS.map(::field)
    val hosts = hostsField()
    val advanced = OPTION_GROUPS.map { (title, options) -> title to options.map(::field) }

    /** Kayıtlı ayarlar. */
    var saved = Settings()
        set(value) {
            field = value
            show(value)
        }

    /** Geçersiz giriş de değişiklik sayılır; hata "Uygula"ya basınca gösterilir. */
    val isChanged get() = readOrNull() != saved

    /** Ekrandaki değerler; geçersiz girişte IllegalArgumentException. */
    fun read(): Settings {
        val id = PRESETS.getOrNull(preset.selected)?.id ?: Settings.CUSTOM
        return fields.fold(Settings(preset = id)) { settings, field -> field.read(settings) }
    }

    fun readOrNull() = try {
        read()
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun show(settings: Settings) {
        loading = true
        fields.forEach { it.show(settings) }
        preset.selected = PRESETS.indexOfFirst { it.id == settings.preset }.takeIf { it >= 0 } ?: PRESETS.size
        dns.selected = settings.dnsChoice()?.let(DNS_CHOICES::indexOf) ?: DNS_CHOICES.size
        loading = false
        onChange()
    }

    private fun choosePreset(index: Int) {
        val chosen = PRESETS.getOrNull(index)
        if (chosen != null) show((readOrNull() ?: saved).withPreset(chosen)) else {
            preset.selected = index
            onChange()
        }
    }

    private fun chooseDns(index: Int) {
        DNS_CHOICES.getOrNull(index)?.let { show(it.applyTo(readOrNull() ?: saved)) }
    }

    private fun edited(option: Option) {
        if (loading) return
        if (!option.independent) preset.selected = PRESETS.size
        else if (option.key.startsWith("dns")) dns.selected = DNS_CHOICES.size
        onChange()
    }

    // --- Alanlar ---

    private fun field(option: Option): View = when (option) {
        is Toggle -> toggleField(option)
        is Number -> numberField(option)
        is Text -> textField(option)
    }

    private fun caption(option: Option) = context.stack {
        add(context.label(option.label))
        add(context.label("GoodbyeDPI: ${option.flag}", 11.5f, Palette.DIM))
    }

    private fun toggleField(option: Toggle): View {
        val switch = context.toggle()
        fields += Field({ switch.isChecked = option.get(it) }, { option.set(it, switch.isChecked) })
        switch.setOnCheckedChangeListener { _, _ -> edited(option) }
        switch.contentDescription = option.label
        return row(caption(option), switch, WRAP_CONTENT).apply { setOnClickListener { switch.toggle() } }
    }

    private fun numberField(option: Number): View {
        val input = context.field().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            setSingleLine()
        }
        fields += Field({ input.setText(option.get(it).toString()) }, {
            val value = input.text.toString().trim().toIntOrNull()
            require(value != null && value in option.range) { "${option.label}: ${option.range.first}-${option.range.last} arasında olmalı" }
            option.set(it, value)
        })
        watch(input, option)
        return row(caption(option), input, context.dp(84))
    }

    private fun textField(option: Text): View {
        val input = context.field(if (option.key == "dns_addr" || option.key == "dnsv6_addr") "boş: kapalı" else "virgülle ayırın").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine()
        }
        bind(input, option)
        return context.stack {
            setPadding(0, dp(6), 0, dp(6))
            add(caption(option))
            add(input, top = 6)
        }
    }

    private fun hostsField() = context.field("ornek.com").apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_URI
        typeface = Typeface.MONOSPACE
        gravity = Gravity.TOP
        minLines = 10
        contentDescription = "Site listesi"
        bind(this, HOSTS_OPTION)
    }

    private fun bind(input: EditText, option: Text) {
        fields += Field({ input.setText(option.get(it)) }, { option.set(it, input.text.toString()) })
        watch(input, option)
    }

    private fun watch(input: EditText, option: Option) {
        input.contentDescription = option.label
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable) = edited(option)
        })
    }

    private fun row(caption: View, control: View, width: Int): LinearLayout = context.stack(vertical = false) {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        add(caption, 0, weight = 1f)
        add(control, width, start = 12)
    }
}
