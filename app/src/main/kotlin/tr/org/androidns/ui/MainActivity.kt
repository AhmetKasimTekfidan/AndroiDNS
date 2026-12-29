package tr.org.androidns.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Network
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import tr.org.androidns.BuildConfig
import tr.org.androidns.R
import tr.org.androidns.core.Monitor
import tr.org.androidns.core.PRESETS
import tr.org.androidns.core.Settings
import tr.org.androidns.core.siteName
import tr.org.androidns.core.testSite
import tr.org.androidns.core.withPreset
import tr.org.androidns.vpn.DpiService
import tr.org.androidns.vpn.SettingsStore
import java.util.concurrent.FutureTask

/** Tek ekran: başlık, sekmeler, sayfalar ve alt çubuk. */
class MainActivity : Activity() {
    private enum class Tab(val title: String, val isForm: Boolean = false) {
        CONNECTIONS("Bağlantılar"), PERFORMANCE("Performans"), METHOD("Yöntem", true),
        SITES("Site listesi", true), ADVANCED("Gelişmiş", true), ABOUT("Hakkında")
    }

    private val store by lazy { SettingsStore(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val monitor = Monitor()
    private var tab = Tab.CONNECTIONS
    private var paused = false
    private var busy = false
    private var afterConsent: (() -> Unit)? = null

    private val form: SettingsForm by lazy { SettingsForm(this, ::refreshApply) }
    private val connections by lazy { ConnectionsPage(this, ::probe) }
    private val performance by lazy { PerformancePage(this) }
    private val method by lazy { MethodPage(this, form, ::test, ::find) }
    private val pages by lazy {
        mapOf(Tab.CONNECTIONS to connections, Tab.PERFORMANCE to performance, Tab.METHOD to method.view,
            Tab.SITES to sitesPage(this, form), Tab.ADVANCED to advancedPage(this, form), Tab.ABOUT to aboutPage(this))
    }

    private val status by lazy { label("", 13f) }
    private val switch by lazy { toggle() }
    private val search by lazy { searchField() }
    private val tabs = mutableMapOf<Tab, TextView>()
    private val summary by lazy { label("", 12f, Palette.DIM) }
    private val live by lazy { label("", 12f, Palette.DIM) }
    private val pause by lazy { button("Duraklat", action = ::togglePause) }
    private val statusBar by lazy { statusBar() }
    private val message by lazy { label("", 13f, Palette.DIM).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE } }
    private val applyButton: Button by lazy { button("Uygula", primary = true, action = ::applySettings) }
    private val applyBar by lazy { applyBar() }

    private val sampler = object : Runnable {
        override fun run() {
            handler.postDelayed(this, 1000)
            if (paused) return
            val stats = DpiService.current?.stats
            monitor.sample(stats?.snapshot(), SystemClock.elapsedRealtime())
            connections.update(monitor)
            performance.update(monitor)
            summary.text = "Çalışma süresi ${monitor.snapshot?.let { duration(it.uptime) } ?: "–"}"
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(content())
        form.saved = store.load()
        select(state?.getString("sekme")?.let(Tab::valueOf) ?: Tab.CONNECTIONS)
        showLive()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString("sekme", tab.name)
    }

    override fun onStart() {
        super.onStart()
        DpiService.listener = ::refreshState
        // Android servisi kapatmış olabilir; açık bırakıldıysa geri gelir.
        if (DpiService.current == null && store.enabled && VpnService.prepare(this) == null) DpiService.start(this)
        refreshState()
        sampler.run()
    }

    override fun onStop() {
        DpiService.listener = null
        handler.removeCallbacks(sampler)
        super.onStop()
    }

    // --- Yerleşim ---

    private fun content() = stack {
        setBackgroundColor(Palette.BACKGROUND)
        setOnApplyWindowInsetsListener { view, insets -> fitTo(view, insets); insets }
        add(header())
        add(tabStrip())
        add(search, top = 8)
        add(FrameLayout(context).apply { pages.values.forEach { addView(it, MATCH_PARENT, MATCH_PARENT) } }, height = 0, weight = 1f, top = 10)
        add(statusBar)
        add(applyBar)
        listOf(search, getChildAt(3), statusBar, applyBar).forEach { view ->
            (view.layoutParams as LinearLayout.LayoutParams).run { marginStart = dp(12); marginEnd = dp(12) }
        }
    }

    /** Durum çubuğu, çentik ve klavyenin altında içerik kalmasın. */
    @Suppress("DEPRECATION")
    private fun fitTo(view: View, insets: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val area = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(area.left, area.top, area.right, area.bottom)
        } else {
            view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
        }
    }

    private fun header() = stack(vertical = false) {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(4), dp(14), dp(4))
        add(ImageView(context).apply { setImageResource(R.drawable.logo) }, dp(32), dp(32))
        add(label("AndroiDNS", 16f, bold = true), 0, weight = 1f, start = 10)
        add(status, WRAP_CONTENT)
        add(switch, WRAP_CONTENT, start = 8)
        switch.contentDescription = "AndroiDNS servisi"
        switch.setOnClickListener {
            val wanted = switch.isChecked
            refreshState()                             // görünen durumu her zaman gerçek servis durumu belirler
            if (wanted) turnOn() else DpiService.stop(this@MainActivity)
        }
    }

    private fun tabStrip() = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(stack(vertical = false) {
            setPadding(dp(6), 0, dp(6), 0)
            for (item in Tab.entries) {
                val view = label(item.title).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    setPadding(dp(13), 0, dp(13), 0)
                    setOnClickListener { select(item) }
                }
                tabs[item] = view
                add(view, WRAP_CONTENT)
            }
        })
    }

    private fun searchField() = field("Site ara").apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine()
        setCompoundDrawablesRelativeWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0)
        contentDescription = "Site ara"
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable) = connections.search(text.toString())
        })
    }

    private fun statusBar() = stack(vertical = false) {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        add(label("v${BuildConfig.VERSION_NAME}", 12f, Palette.DIM).apply {
            background = box(0, Palette.FIELD_BORDER, dp(11).toFloat())
            setPadding(dp(9), dp(2), dp(9), dp(2))
        }, WRAP_CONTENT)
        add(stack { add(summary); add(live) }, 0, weight = 1f, start = 12)
        add(pause, WRAP_CONTENT)
    }

    private fun applyBar() = stack(vertical = false) {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        add(message, 0, weight = 1f)
        add(applyButton, WRAP_CONTENT, start = 12)
    }

    private fun select(chosen: Tab) {
        tab = chosen
        pages.forEach { (item, page) -> page.show(item == chosen) }
        tabs.forEach { (item, view) ->
            view.isSelected = item == chosen
            view.setTextColor(if (item == chosen) android.graphics.Color.WHITE else Palette.DIM)
            view.background = if (item == chosen) Underline(Palette.CYAN, dp(3)) else null
        }
        tabs.getValue(chosen).run { post { requestRectangleOnScreen(android.graphics.Rect(-width, 0, 2 * width, height)) } }
        search.show(chosen == Tab.CONNECTIONS)
        statusBar.show(!chosen.isForm)
        applyBar.show(chosen.isForm)
        if (chosen == Tab.CONNECTIONS || !chosen.isForm) hideKeyboard()
    }

    private fun hideKeyboard() {
        currentFocus?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0); it.clearFocus() }
    }

    // --- Durum ---

    private fun refreshState() {
        val running = DpiService.current != null
        switch.isChecked = running
        status.text = if (running) "Açık" else "Kapalı"
        connections.describe(store.load(), running)
    }

    private fun togglePause() {
        paused = !paused
        pause.text = if (paused) "Sürdür" else "Duraklat"
        showLive()
    }

    private fun showLive() {
        live.text = if (paused) dotted(Palette.GRAY, "Duraklatıldı") else dotted(Palette.CYAN, "Her 1 sn güncellenir")
    }

    private fun refreshApply() = applyButton.enable(!busy && form.isChanged)

    private fun setBusy(value: Boolean, text: String = "") {
        busy = value
        message.text = text
        switch.isEnabled = !value
        method.setBusy(value)
        refreshApply()
    }

    // --- Açma ve kapama ---

    private fun turnOn() = withConsent {
        DpiService.start(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    /** VPN izni yoksa sistemin onay penceresini açar. */
    private fun withConsent(action: () -> Unit) {
        val request = VpnService.prepare(this)
        if (request == null) action() else {
            afterConsent = action
            @Suppress("DEPRECATION") startActivityForResult(request, CONSENT)
        }
    }

    @Deprecated("AndroidX kullanılmadığı için eski yöntem yeterlidir.")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code != CONSENT) return
        if (result == RESULT_OK) afterConsent?.invoke() else message.text = "VPN izni verilmedi."
        afterConsent = null
        refreshState()
    }

    // --- Ayarlar ---

    private fun applySettings() {
        val chosen = try {
            form.read()
        } catch (error: IllegalArgumentException) {
            message.text = "Geçersiz ayar: ${error.message}"
            return
        }
        hideKeyboard()
        store.save(chosen)
        form.saved = chosen
        val service = DpiService.current
        message.text = if (service == null || service.open(chosen)) "Ayarlar kaydedildi." else "Ayarlar kaydedildi, servis başlatılamadı."
        refreshState()
    }

    // --- Site denemesi ---

    private fun probe(host: String) {
        method.site.setText(host)
        select(Tab.METHOD)
        test()
    }

    private fun siteOrNull(): String? = try {
        siteName(method.site.text.toString())
    } catch (_: IllegalArgumentException) {
        method.output.text = "Önce geçerli bir site adı yazın."
        method.site.requestFocus()
        null
    }

    private fun test() {
        val site = siteOrNull() ?: return
        if (busy) return
        hideKeyboard()
        setBusy(true, "Deneniyor…")
        val network = DpiService.current?.activeNetwork()
        inBackground {
            val result = if (network == null) testSite(site) else testSite(site, network::openConnection)
            handler.post {
                method.output.text = "${if (result.success) "✓" else "✗"} $site: ${result.message}"
                setBusy(false)
            }
        }
    }

    /** Yöntemleri sırayla dener, siteyi açan ilkini kalıcı yapar. */
    private fun find() {
        val site = siteOrNull() ?: return
        if (busy) return
        hideKeyboard()
        withConsent {
            method.output.text = ""
            setBusy(true, "Yöntemler deneniyor, bir iki dakika sürebilir…")
            inBackground { findPreset(site) }
        }
    }

    private fun findPreset(site: String) {
        val original = store.load()
        val base = onMain { form.readOrNull() } ?: original   // Henüz uygulanmamış seçimler de denenir.
        val wasRunning = onMain { DpiService.current != null }
        var found: Settings? = null
        for (preset in PRESETS) {
            val candidate = base.withPreset(preset)
            val network = run(candidate)
            if (network == null) {
                report("Servis başlatılamadı.")
                break
            }
            val result = testSite(site, network::openConnection)
            report("${if (result.success) "✓" else "✗"} ${preset.label}: ${result.message}")
            if (result.success) {
                found = candidate
                report("Seçilen yöntem: ${preset.label}")
                break
            }
        }
        if (found == null) report("Hiçbir yöntem işe yaramadı. Site IP adresinden engelli olabilir.")
        onMain {
            store.save(found ?: original)
            found?.let { form.saved = it }
            if (found == null) if (wasRunning) DpiService.current?.open(original) else DpiService.stop(this)
            setBusy(false)
            refreshState()
        }
    }

    /** Servisi verilen ayarlarla çalıştırır ve Android trafiği yeni ağa geçirene kadar bekler. */
    private fun run(settings: Settings): Network? {
        val started = onMain {
            store.save(settings)
            DpiService.current?.open(settings) ?: run { DpiService.start(this); true }
        }
        if (!started) return null
        repeat(100) {
            onMain { DpiService.current?.activeNetwork() }?.let { return it }
            Thread.sleep(100)
        }
        return null
    }

    private fun report(line: String) {
        handler.post { method.output.append(if (method.output.text.isEmpty()) line else "\n$line") }
    }

    private fun <T> onMain(block: () -> T): T = FutureTask(block).also(handler::post).get()

    private fun inBackground(block: () -> Unit) = Thread(block, "dpi-deneme").start()

    private companion object {
        const val CONSENT = 1
    }
}
