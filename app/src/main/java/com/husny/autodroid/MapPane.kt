package com.husny.autodroid

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * The map's and the page's bounds (left, top, right, bottom) inside [page], the map taking [percent] of the width on the
 * left or [right]; no map in a narrow area (a media card).
 */
internal fun splitBounds(page: List<Int>, map: Boolean, percent: Int = 45, right: Boolean = false): Pair<List<Int>?, List<Int>> {
    val (l, t, r, b) = page
    if (!map || r - l < MAP_MIN_WIDTH) return null to page
    val size = (r - l) * percent / 100
    if (right) return listOf(r - size, t, r, b) to listOf(l, t, r - size, b)
    val x = l + size
    return listOf(l, t, x, b) to listOf(x, t, r, b)
}

private const val MAP_MIN_WIDTH = 600
private const val MAPS = "https://www.google.com/maps"

internal fun directionsUrl(to: String) =
    "$MAPS/dir/?api=1&hl=en&travelmode=driving&destination=" + java.net.URLEncoder.encode(to, "UTF-8")

/** A place in text shared from Google Maps: its name and address, or the link alone; null without a Maps link. */
internal fun sharedPlace(text: String?): String? {
    val link = Regex("""https?://(?:maps\.app\.goo\.gl|goo\.gl/maps|(?:www\.|maps\.)?google\.[a-z.]+/maps)\S*""").find(text ?: return null)?.value ?: return null
    return text.replace(link, "").lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { link }
}

// A place sent from the phone while no car screen was up: the map opens on it.
internal var pendingPlace: String? = null

/** Shows the car's map with the route to [place], now or when the car screen opens. */
internal fun sendPlace(ctx: Context, place: String) {
    pendingPlace = place
    routeReady = true
    prefs(ctx).edit().putBoolean("mapSplit", true).apply()
    carLink?.takePlace()
}

internal fun hasLocation(ctx: Context) =
    ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/**
 * Google Maps' web page beside YouTube. Android Auto shows one navigation app at a time, so the real Maps app can't sit
 * next to this one. The page has traffic, search and routes and follows the phone's GPS (assets/map_start.js), but no
 * spoken directions. [onSearch] asks for a destination: the car display has no keyboard.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class MapPane(private val ctx: Context, private val onSearch: () -> Unit) {
    private val ui = Handler(Looper.getMainLooper())
    private val locations get() = ctx.getSystemService(LocationManager::class.java)
    private val listener = LocationListener(::feed)

    val view = WebView(ctx).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        addJavascriptInterface(object {
            @JavascriptInterface
            fun search() { ui.post(onSearch) }

            @JavascriptInterface
            fun home() { ui.post { start() } }

            @JavascriptInterface
            fun look() = choice(ctx, MAP_LOOK)

            @JavascriptInterface
            fun traffic() = flag(ctx, "mapTraffic")
        }, "ytaMap")
        webViewClient = object : WebViewClient() {
            // "Open app" links (intent://) stay out: they would leave the car screen.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "https"
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) WebViewCompat.addDocumentStartJavaScript(
            this, ctx.assets.open("map_start.js").bufferedReader().use { it.readText() }, setOf("https://www.google.com"),
        )
    }

    /** Starts following the GPS, if allowed; the last known position. */
    @SuppressLint("MissingPermission")
    private fun follow(): Location? {
        var at: Location? = null
        if (hasLocation(ctx)) {
            locations.removeUpdates(listener)
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) runCatching {
                locations.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
                locations.getLastKnownLocation(p)?.let { l -> if (at == null || l.time > at!!.time) at = l }
            }
        }
        return at
    }

    /** Location was just allowed on the phone: the open map follows from now on, keeping its page. */
    fun locationAllowed() { follow()?.let(::feed) }

    /** Follows the GPS and opens the map; without location access the map just doesn't follow. */
    fun start(url: String? = null) {
        val at = follow()
        view.loadUrl(url ?: at?.let { "$MAPS/@${it.latitude},${it.longitude},16z?hl=en" } ?: "$MAPS?hl=en")
        // The page asks for a position once its scripts run.
        at?.let { l -> for (ms in listOf(1500L, 4000L)) ui.postDelayed({ feed(l) }, ms) }
    }

    /** The route to [to], or the page behind a shared Maps link. */
    fun directions(to: String) = view.loadUrl(if (to.startsWith("https://")) to else directionsUrl(to))

    fun drive(on: Boolean) = view.evaluateJavascript("window.__ytaDrive&&__ytaDrive($on)", null)
    fun recenter() = view.evaluateJavascript("window.__ytaRecenter&&__ytaRecenter()", null)

    private var lastGps = 0L

    private fun feed(l: Location) {
        // The network's position is only for when the GPS is silent: it jumps around.
        val now = SystemClock.elapsedRealtime()
        if (l.provider == LocationManager.GPS_PROVIDER) lastGps = now else if (now - lastGps < 10_000 && lastGps > 0) return
        view.evaluateJavascript(
            "window.__ytaPos&&__ytaPos(${l.latitude},${l.longitude},${l.accuracy},${if (l.hasBearing()) l.bearing else "null"},${if (l.hasSpeed()) l.speed else "null"})", null,
        )
    }

    // The host reports a drag or a pinch only as distances: replayed as a finger (or two) on the map's middle.
    private var down = 0L
    private var x = 0f
    private var y = 0f
    private var spread = 0f
    private val lift = Runnable { send(MotionEvent.ACTION_UP); down = 0L; spread = 0f }

    fun drag(dx: Float, dy: Float) {
        if (spread > 0f) return
        if (down == 0L) press()
        x -= dx
        y -= dy
        move()
    }

    fun zoom(factor: Float) {
        if (down != 0L && spread == 0f) lift.run()
        if (down == 0L) { spread = 60f; press() }
        spread = (spread * factor).coerceIn(12f, minOf(view.width, view.height) / 2f - 4)
        move()
    }

    private fun press() {
        down = SystemClock.uptimeMillis()
        x = view.width / 2f
        y = view.height / 2f
        view.evaluateJavascript("window.__ytaMoved&&__ytaMoved()", null)
        send(MotionEvent.ACTION_DOWN)
    }

    private fun move() {
        send(MotionEvent.ACTION_MOVE)
        ui.removeCallbacks(lift)
        ui.postDelayed(lift, 200)
    }

    private fun send(action: Int) {
        val now = SystemClock.uptimeMillis()
        if (spread == 0f) return MotionEvent.obtain(down, now, action, x, y, 0).run { view.dispatchTouchEvent(this); recycle() }
        val props = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val at = Array(2) { i -> MotionEvent.PointerCoords().apply { this.x = this@MapPane.x + if (i == 0) -spread else spread; this.y = this@MapPane.y; pressure = 1f; size = 1f } }
        fun two(a: Int, count: Int = 2) = MotionEvent.obtain(down, now, a, count, props, at, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            .run { view.dispatchTouchEvent(this); recycle() }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        when (action) {
            MotionEvent.ACTION_DOWN -> { two(MotionEvent.ACTION_DOWN, 1); two(MotionEvent.ACTION_POINTER_DOWN or second) }
            MotionEvent.ACTION_UP -> { two(MotionEvent.ACTION_POINTER_UP or second); two(MotionEvent.ACTION_UP, 1) }
            else -> two(action)
        }
    }

    fun release() {
        ui.removeCallbacksAndMessages(null)
        locations.removeUpdates(listener)
        view.destroy()
    }

    var shown: Boolean
        get() = view.visibility == View.VISIBLE
        set(on) { view.visibility = if (on) View.VISIBLE else View.GONE }
}
