package dev.begati.youtubeauto

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

// No network (DNS, connection, timeout, I/O; UNKNOWN covers ERR_INTERNET_DISCONNECTED on some WebView builds).
// Anything else (an intent:// or app link, a bad URL, SSL) is not cured by retrying, so it keeps the WebView's page.
/** Google's sign-in host: its forms need a keyboard, which the car's virtual display doesn't have. */
internal fun isCarSignIn(url: String?) =
    runCatching { java.net.URL(url).host.equals("accounts.google.com", ignoreCase = true) }.getOrDefault(false)

internal fun isNetworkError(code: Int) = code in setOf(
    WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT,
    WebViewClient.ERROR_IO, WebViewClient.ERROR_UNKNOWN,
)

/**
 * WebViewClient that covers the page with [overlay] while its main frame can't load (no network), and reloads it
 * every 5 s and as soon as a network with internet comes up, until it loads. Call [release] when the WebView goes.
 * Shared by the car screen and the phone's login screen.
 */
internal open class OfflineRetry(ctx: Context, private val overlay: View) : WebViewClient() {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var web: WebView? = null
    // Set when the main frame fails, cleared when a new load starts, so the error page's onPageFinished keeps the overlay.
    private var failed = false
    // After release the WebView is gone or going: nothing may reload it any more.
    private var released = false
    private val retry = Runnable { if (!released) web?.reload() } // reload, not loadUrl: no error entries in the back history
    private val connectivity = ctx.getSystemService(android.net.ConnectivityManager::class.java)
    private val network = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: android.net.Network) {
            handler.post {
                // Only while the current load is the failed one: a new navigation (Início, search) must not be replaced.
                if (released || !failed) return@post
                handler.removeCallbacks(retry)
                retry.run()
            }
        }
    }

    init {
        connectivity.registerNetworkCallback(
            android.net.NetworkRequest.Builder()
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                .build(),
            network,
        )
    }

    fun release() {
        released = true
        web = null
        handler.removeCallbacks(retry)
        connectivity.unregisterNetworkCallback(network)
    }

    /** The page loaded without a network error. */
    open fun onLoaded(view: WebView) {}

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        if (released) return
        web = view
        failed = false
        handler.removeCallbacks(retry) // a new load (or the retry itself) is under way
    }

    // HTTP errors come through onReceivedHttpError; this one is every other load error, network or not.
    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (released || !request.isForMainFrame || !isNetworkError(error.errorCode)) return
        web = view
        failed = true
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, 5000)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        if (failed) return // WebView's own error page under the overlay
        overlay.visibility = View.GONE
        handler.removeCallbacks(retry)
        onLoaded(view)
    }
}

/**
 * Black loading screen: wifi_off icon, spinner (phone only), "Sem conexão. Tentando de novo…", "Verifique a internet do celular"
 * and, in the car, "Ver baixados"; hidden until a page fails. Sizes in dp of [ctx]'s display (the car's virtual display on the car); [car] sets the
 * 20 sp text floor of the car overlays.
 */
internal fun offlineView(ctx: Context, car: Boolean = false): View = FrameLayout(ctx).apply {
    val dp = ctx.resources.displayMetrics.density
    setBackgroundColor(android.graphics.Color.BLACK)
    visibility = View.GONE
    isClickable = true // taps don't reach the error page underneath
    // Scrolls when the window is shorter than the content (a phone in landscape under a banner); centered otherwise.
    addView(android.widget.ScrollView(ctx).apply {
        isFillViewport = true
        addView(android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), (8 * dp).toInt())
            addView(android.widget.ImageView(ctx).apply {
                setImageResource(R.drawable.ic_wifi_off)
                imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
                setPadding(0, 0, 0, (16 * dp).toInt())
            }, if (car) android.widget.LinearLayout.LayoutParams((72 * dp).toInt(), (88 * dp).toInt())
            else android.widget.LinearLayout.LayoutParams((56 * dp).toInt(), (72 * dp).toInt())) // phone: fits in landscape
            // Car: no spinner. At the car's low density it draws as a stray dash and competes with the icon; the title
            // already says it is retrying.
            if (!car) addView(android.widget.ProgressBar(ctx).apply { // 48 dp: the column fits a phone in landscape
                isIndeterminate = true
                indeterminateTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
            })
            addView(android.widget.TextView(ctx).apply {
                setText(R.string.offline_retrying)
                setTextColor(android.graphics.Color.WHITE)
                textSize = if (car) 24f else 20f
                gravity = android.view.Gravity.CENTER
                setPadding(0, (24 * dp).toInt(), 0, 0)
            }, android.widget.LinearLayout.LayoutParams(-2, -2))
            addView(android.widget.TextView(ctx).apply {
                setText(R.string.offline_hint)
                setTextColor(0xB3FFFFFF.toInt())
                textSize = if (car) 20f else 16f
                gravity = android.view.Gravity.CENTER
                setPadding(0, (8 * dp).toInt(), 0, 0)
            }, android.widget.LinearLayout.LayoutParams(-2, -2))
            // Car: the way to the downloads, which play with no network (spec offline-download, DL-17). Panels take no
            // touches: the car screen's onClick opens the list on any tap while this screen shows.
            if (car) addView(android.widget.TextView(ctx).apply {
                setText(R.string.dl_see)
                setTextColor(android.graphics.Color.WHITE)
                textSize = 20f
                setPadding((24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt(), (12 * dp).toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 32 * dp
                    setStroke((2 * dp).toInt(), android.graphics.Color.WHITE)
                }
            }, android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = (24 * dp).toInt() })
        }, FrameLayout.LayoutParams(-1, -2))
    }, FrameLayout.LayoutParams(-1, -1))
}
