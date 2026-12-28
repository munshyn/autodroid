package com.husny.autodroid

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONTokener

/** The sites that the user keeps with the star, latest first: a line each, its start page and its name. */
internal object KeptSites {
    class Kept(val url: String, val name: String)

    private const val KEY = "keptSites"
    fun load(a: Activity) = Settings.store(a).getString(KEY, null)
    fun save(a: Activity, all: String) = Settings.store(a).edit().putString(KEY, all).apply()

    fun read(all: String?) = all.orEmpty().lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 && Links.isSite(it[0]) }?.let { Kept(it[0], it[1]) } }
    fun has(all: String?, url: String) = read(all).any { Links.site(it.url) == Links.site(url) }
    fun without(all: String?, url: String) = write(read(all).filter { Links.site(it.url) != Links.site(url) })
    fun with(all: String?, url: String, name: String): String {
        val plain = name.trim().replace(Regex("\\s+"), " ").take(60).ifEmpty { Links.site(url) }
        return write(listOf(Kept(Links.start(url), plain)) + read(without(all, url)))
    }

    private fun write(all: List<Kept>) = all.joinToString("\n") { "${it.url}\t${it.name}" }
}

/**
 * Browse > Websites: a browser of its own, whose pages go to the car. It shares its logins with the car's page, as all WebViews of an app do.
 * [changed]: another page, or none, has the place.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class Websites(private val a: Activity, private val changed: () -> Unit) {
    /** The open page; empty: none. The WebView's threads read it too. */
    @Volatile var address = ""
    private var sent = "" // the page that went to the car
    private var typing = false
    private var fresh = false // opened from the list: the way back leads there
    private var web: WebView? = null
    private var video: SiteVideo? = null
    private var client: Retry? = null

    private val back = a.iconButton(R.drawable.p_back, R.string.back) { back() }
    private val star = a.iconButton(R.drawable.p_star, R.string.keep_site, color = ACCENT) { keep() }
    private val clear = a.iconButton(R.drawable.p_x, R.string.clear, 48, 20, color = INK2) { field.setText("") }
    private val field: EditText = EditText(a).apply {
        background = null
        textSize = 16f
        setTextColor(INK)
        setHintTextColor(INK2)
        setHint(R.string.address_hint)
        typeface = resources.getFont(Face.BODY.font)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setPadding(0, 0, 0, 0)
        setOnFocusChangeListener { _, on -> type(on) }
        setOnEditorActionListener { _, _, _ -> true.also { if (text.isNotBlank()) open(Links.typedSite(text.toString()) ?: Links.searchWeb(text.toString())) } }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { if (typing) fill() }
        })
    }
    private val bar = a.row(
        back, a.row(a.icon(R.drawable.p_globe, 22, INK2), field.sized(0, -1, 1f, start = 12), clear).pad(14, 0, 2, 0).apply { background = box(RAISED) }.sized(0, 52, 1f), star,
    ).apply { isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false } // takes the focus when the field gives it up

    private val list = a.column().pad(16, 0, 16, 16)
    private val start = ScrollView(a).apply { setBackgroundColor(BG); addView(list, FrameLayout.LayoutParams(-1, -2)) }
    private val noNet = noNetwork(a, car = false)
    private val loading = View(a).apply { setBackgroundColor(ACCENT); pivotX = 0f; visibility = View.GONE }
    private val stack = FrameLayout(a).apply { addView(noNet); addView(loading, FrameLayout.LayoutParams(-1, 3.px)); addView(start) }
    private val toCar = PhoneButton(a, a.getString(R.string.open_in_car), R.drawable.p_car) { send() }.apply { paint(true) }
        .sized(-1, 56).apply { (layoutParams as LinearLayout.LayoutParams).run { setMargins(0, 8.px, 0, 8.px); marginStart = 8.px; marginEnd = 8.px } }
    private val trackpad = PhoneButton(a, a.getString(R.string.trackpad), R.drawable.p_pad) { a.startActivity(Intent(a, TrackpadActivity::class.java)) }
        .sized(-1, 52).apply { (layoutParams as LinearLayout.LayoutParams).run { setMargins(0, 8.px, 0, 8.px); marginStart = 8.px; marginEnd = 8.px } }
    val view = a.column(bar.sized(-1, 60), stack.sized(-1, 0, 1f), toCar, trackpad).apply { visibility = View.GONE }

    private val adsOut get() = Links.isSite(address) && Settings.on(a, "skipAds")

    // ---- the page

    private fun page() = web ?: WebView(a).also { w ->
        web = w
        w.settings.run {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true // see siteWindow
            userAgentString = userAgentString.replace("; wv", "") // the car's page says the same, or a login wouldn't hold there
        }
        video = SiteVideo(w, { adsOut }, { tall = it.tall }, {})
        w.webViewClient = Pages().also { client = it }
        w.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(v: View, done: CustomViewCallback) { fill(v, done) }
            override fun onHideCustomView() = unfill()

            override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, result: Message) = siteWindow(view, gesture, result, { address, link -> adsOut && Ads.unwanted(address, this@Websites.address, link) }, ::go)
            override fun onProgressChanged(view: WebView, percent: Int) {
                loading.visibility = if (percent < 100) View.VISIBLE else View.GONE
                loading.scaleX = percent / 100f
            }
        }
        stack.addView(w, 0, FrameLayout.LayoutParams(-1, -1))
    }

    // ---- a video on the whole screen

    private var filling: Pair<View, WebChromeClient.CustomViewCallback>? = null
    private var tall = false

    private fun fill(v: View, done: WebChromeClient.CustomViewCallback) {
        if (filling != null) return done.onCustomViewHidden()
        filling = v to done
        v.setBackgroundColor(Color.BLACK)
        (a.window.decorView as ViewGroup).addView(v, ViewGroup.LayoutParams(-1, -1))
        a.requestedOrientation = if (tall) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        bars(false)
    }

    private fun unfill() {
        val (v, _) = filling ?: return
        filling = null
        (v.parent as? ViewGroup)?.removeView(v)
        a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        bars(true)
    }

    private fun bars(on: Boolean) = WindowCompat.getInsetsController(a.window, a.window.decorView)?.run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
    }

    private inner class Pages : Retry(a, noNet) {
        private val net = a.getSystemService(ConnectivityManager::class.java)

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            video?.forget()
        }

        // With a network it is the address that is wrong, and the WebView's own page says so.
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) { if (net.activeNetwork == null) super.onReceivedError(view, request, error) }

        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? = if (adsOut) Ads.answer(a, r, address) else null

        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
            adsOut && r.isForMainFrame && Ads.unwanted(r.url.toString(), address, null) || r.url.scheme !in setOf("http", "https", "about", "data", "blob")

        override fun doUpdateVisitedHistory(v: WebView, url: String?, reload: Boolean) {
            if (address.isEmpty() || url == null || !Links.isWeb(url)) return
            if (fresh) { fresh = false; v.clearHistory() }
            address = url
            refresh()
        }
    }

    /** A site that was chosen: in the car it opens there at once, or as soon as Autodroid is open there, and the phone is its trackpad. Else it opens here. */
    private fun open(url: String) {
        val what = wanted(url)
        if (what == null || !Car.open && Car.connected != true) return go(url)
        leaveField()
        if (address.isNotEmpty()) leave()
        if (!what.startsWith(Links.SITE)) return a.sendToCar(what)
        if (Car.behind) a.toast(R.string.tap_card) else if (!Car.open) a.toast(R.string.waiting)
        a.car().playFromMediaId(what, null)
        a.startActivity(Intent(a, TrackpadActivity::class.java))
    }

    private fun go(url: String) {
        fresh = fresh || address.isEmpty()
        address = url
        if (Links.isSite(url)) Ads.prepare(a)
        page().loadUrl(url)
        leaveField()
        refresh()
    }

    /** One step back; false if there is none. */
    fun back(): Boolean {
        val w = web
        when {
            filling != null -> filling?.second?.onCustomViewHidden()
            typing -> leaveField()
            address.isEmpty() -> return false
            !fresh && w?.canGoBack() == true -> w.goBack()
            else -> leave()
        }
        return true
    }

    /** Back to the list; nothing of the page goes on. */
    private fun leave() {
        address = ""
        web?.loadUrl("about:blank")
        refresh()
    }

    /** Stops what plays here: site.js reaches into frames, but leaves YouTube alone. */
    private fun hush() {
        video?.tell(Page.PAUSE)
        web?.evaluateJavascript("document.querySelectorAll('video').forEach(v=>v.pause())", null)
    }

    private fun send() {
        val what = wanted(address) ?: return
        hush()
        sent = address
        a.sendToCar(what)
        changed()
    }

    // ---- the address and the list

    private fun type(on: Boolean) {
        typing = on
        field.setText(if (on) address else Links.short(address))
        val keys = a.getSystemService(InputMethodManager::class.java)
        if (on) field.post { field.selectAll(); keys.showSoftInput(field, 0) } else { field.setSelection(0); keys.hideSoftInputFromWindow(field.windowToken, 0) }
        refresh()
    }

    private fun leaveField() { if (field.hasFocus()) bar.requestFocus() }

    private fun refresh() {
        val open = address.isNotEmpty() && !typing
        for (v in listOf(back, star)) v.visibility = if (open) View.VISIBLE else View.GONE
        bar.pad(if (open) 0 else 16, 0)
        start.visibility = if (open) View.GONE else View.VISIBLE
        if (open) {
            val kept = KeptSites.has(KeptSites.load(a), address)
            star.setImageResource(if (kept) R.drawable.p_star_on else R.drawable.p_star)
            star.contentDescription = a.getString(if (kept) R.string.drop_site else R.string.keep_site)
            star.visibility = if (Links.isSite(address)) View.VISIBLE else View.INVISIBLE
        }
        if (!typing) field.show(Links.short(address))
        fill()
        changed()
    }

    private fun fill() {
        val text = if (typing) field.text.toString().trim() else ""
        clear.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        if (start.visibility == View.GONE) return
        list.removeAllViews()
        // The address of the open page, untouched, is nothing to look for.
        if (text.isEmpty() || text == address) return sites()
        Links.typedSite(text)?.let { url -> list.addView(offer(R.drawable.p_globe, a.getString(R.string.open_site, Links.site(url)), a.getString(R.string.website)) { open(url) }) }
        list.addView(offer(R.drawable.p_browse, a.getString(R.string.search_web), text) { open(Links.searchWeb(text)) })
    }

    private fun offer(icon: Int, title: String, about: String, act: () -> Unit) =
        a.row(a.icon(icon), a.column(a.label(title, face = Face.BOLD, lines = 1), a.label(about, 14f, INK2, lines = 1).sized(-1, -2, top = 3)).sized(0, -2, 1f, start = 14), a.icon(R.drawable.p_right, 20, INK2)).pad(16, 0).sized(-1, 68, top = 8).apply {
            background = pressable(box(RAISED))
            setOnClickListener { act() }
        }

    private fun sites() {
        list.addView(a.label(a.getString(R.string.your_sites), 20f, face = Face.HEAD).sized(-1, -2, top = 16))
        val all = KeptSites.read(KeptSites.load(a))
        if (all.isEmpty()) list.addView(a.label(a.getString(R.string.your_sites_none), 15f, INK2, Face.LIGHT).sized(-1, -2, top = 8))
        for (s in all) {
            val letter = a.label(s.name.take(1).uppercase(), 22f, ACCENT, Face.HEAD).apply { gravity = Gravity.CENTER; background = box(RAISED, 8) }.sized(40, 40)
            val drop = a.iconButton(R.drawable.p_x, R.string.drop_site, 48, 20, color = INK2) { KeptSites.save(a, KeptSites.without(KeptSites.load(a), s.url)); fill() }
            list.addView(a.row(letter, a.column(a.label(s.name, lines = 1), a.label(Links.site(s.url), 14f, INK2, lines = 1).sized(-1, -2, top = 3)).sized(0, -2, 1f, start = 14), drop).sized(-1, 64).apply {
                background = pressable(null, 0)
                setOnClickListener { fresh = true; open(s.url) }
            })
            list.addView(a.divider())
        }
    }

    private fun keep() {
        val url = address
        val all = KeptSites.load(a)
        if (KeptSites.has(all, url)) { KeptSites.save(a, KeptSites.without(all, url)); return refresh() }
        // What the site calls itself, if it says so.
        web?.evaluateJavascript("document.querySelector('meta[property=\"og:site_name\"]')?.content||''") { json ->
            KeptSites.save(a, KeptSites.with(KeptSites.load(a), url, runCatching { JSONTokener(json).nextValue() as? String }.getOrNull().orEmpty()))
            refresh()
        }
    }

    // ---- for the Browse tab

    /** [rest]: nobody sees it, and it leaves the phone's time to the car's page. */
    fun show(on: Boolean, rest: Boolean) {
        view.visibility = if (on) View.VISIBLE else View.GONE
        if (rest) { hush(); web?.onPause(); leaveField(); return }
        if (address.isNotEmpty() && web == null) go(address) else refresh()
        web?.onResume()
    }

    /** Whether the small player gives way: to the keyboard, or to the button for the car until the car has this page. */
    fun covers(p: Playing): Boolean {
        val there = sent == address && (p.pending || Car.upcoming != null || p.title != null && Links.site(Car.url) == Links.site(address))
        val button = address.isNotEmpty() && !typing && !there && wanted(address) != null
        toCar.visibility = if (button) View.VISIBLE else View.GONE
        trackpad.visibility = if (!button && !typing && (Car.screen?.site != null || Car.upcoming?.let(Links::isSite) == true)) View.VISIBLE else View.GONE
        return button || typing
    }

    fun end() {
        client?.release()
        video?.forget()
        web?.destroy()
    }
}

/**
 * Sites open windows for ads at any touch. What the touched link itself leads to opens in the page with [go], as do the site's own pages;
 * [unwanted] gets the address and what the finger is on. For WebChromeClient.onCreateWindow.
 */
internal fun siteWindow(view: WebView, gesture: Boolean, result: Message, unwanted: (String, String?) -> Boolean, go: (String) -> Unit): Boolean {
    if (!gesture) return false
    val hit = view.hitTestResult
    val link = if (hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE) hit.extra.orEmpty() else if (hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) null else ""
    val catcher = WebView(view.context)
    catcher.webViewClient = object : WebViewClient() {
        private var done = false

        private fun wants(address: String) {
            if (done || !Links.isWeb(address)) return
            done = true
            if (!unwanted(address, link)) go(address)
        }

        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true.also { wants(r.url.toString()) }

        // Not every window asks first.
        override fun onPageStarted(v: WebView, address: String, icon: Bitmap?) { if (address != "about:blank") { v.stopLoading(); wants(address) } }
    }
    (result.obj as WebView.WebViewTransport).webView = catcher
    result.sendToTarget()
    Handler(Looper.getMainLooper()).postDelayed({ catcher.destroy() }, 10_000)
    return true
}
