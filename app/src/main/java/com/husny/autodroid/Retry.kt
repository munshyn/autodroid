package com.husny.autodroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/** Covers a page that found no network with [cover], and tries again every 5 s and as soon as there is one. [release] it with its WebView. */
internal open class Retry(ctx: Context, private val cover: View) : WebViewClient() {
    private val ui = Handler(Looper.getMainLooper())
    private val net = ctx.getSystemService(ConnectivityManager::class.java)
    private var stuck: WebView? = null // the page that found no network
    private val again = Runnable { stuck?.reload() }
    private val online = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { ui.post { if (stuck != null) { ui.removeCallbacks(again); again.run() } } }
    }

    init { net.registerDefaultNetworkCallback(online) }

    open fun release() {
        net.unregisterNetworkCallback(online)
        ui.removeCallbacksAndMessages(null)
        stuck = null
    }

    /** The page is there. */
    open fun loaded() {}

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        ui.removeCallbacks(again)
        stuck = null
    }

    override fun onPageFinished(view: WebView, url: String?) {
        if (stuck != null) return // the WebView's own page about the error, under the cover
        cover.visibility = View.GONE
        loaded()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame || error.errorCode !in NETWORK) return
        stuck = view
        cover.visibility = View.VISIBLE
        ui.removeCallbacks(again)
        ui.postDelayed(again, 5000)
    }

    companion object {
        /** What another try may cure. Some WebViews call it unknown when there is no network at all. */
        val NETWORK = setOf(ERROR_CONNECT, ERROR_HOST_LOOKUP, ERROR_IO, ERROR_TIMEOUT, ERROR_UNKNOWN)
    }
}

/** The cover for Retry. In the car it offers the downloads, which need no network. */
internal fun noNetwork(ctx: Context, car: Boolean): View {
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(24), dp(8), dp(24), dp(8))
        addView(glyph(ctx, R.drawable.ic_wifi_off), LinearLayout.LayoutParams(dp(56), dp(56)).apply { bottomMargin = dp(16) })
        if (!car) addView(ProgressBar(ctx).apply { indeterminateTintList = tint(Color.WHITE) })
        addView(words(ctx, 22f, R.string.no_network), wrap(top = dp(16)))
        addView(words(ctx, if (car) 20f else 16f, R.string.no_network_hint, DIM), wrap(top = dp(8)))
        if (car) addView(words(ctx, 20f, R.string.to_downloads).apply {
            setPadding(dp(24), dp(12), dp(24), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(32).toFloat(); setStroke(dp(2), Color.WHITE) }
        }, wrap(top = dp(24)))
    }
    return ScrollView(ctx).apply { // a phone lying on its side is lower than this
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        isClickable = true
        isFillViewport = true
        addView(box, FrameLayout.LayoutParams(-1, -2))
    }
}

private fun wrap(top: Int) = LinearLayout.LayoutParams(-2, -2).apply { topMargin = top }
