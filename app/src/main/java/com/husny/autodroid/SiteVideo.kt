package com.husny.autodroid

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/** What a frame of a website tells of its video, see assets/site.js. Nothing in it is to be trusted: it is text to show and numbers. */
internal class SiteNews(val frame: String, val hello: Boolean, val video: Boolean, val on: Boolean, val at: Double, val length: Double, val rate: Float, val title: String, val art: String) {
    companion object {
        fun of(json: String?): SiteNews? = runCatching {
            val o = JSONObject(json!!)
            fun number(key: String) = o.optDouble(key, 0.0).takeIf { it in 0.0..1e7 } ?: 0.0
            SiteNews(
                o.getString("frame"), o.optBoolean("hello"), o.optBoolean("video"), o.optBoolean("on"), number("at"), number("length"), number("rate").toFloat().takeIf { it > 0 } ?: 1f,
                o.optString("title").trim().take(200), o.optString("art").takeIf { it.startsWith("https://") }.orEmpty(),
            )
        }.getOrNull()
    }
}

/** The video of the website in [web], in whichever of its frames that is. [heard] gets what it does, [gone] tells that there is none any more. */
internal class SiteVideo(private val web: WebView, private val fullscreen: () -> Boolean, private val heard: (SiteNews) -> Unit, private val gone: () -> Unit) {
    private val ui = Handler(Looper.getMainLooper())
    private var frame = ""
    private var line: JavaScriptReplyProxy? = null
    private var on = false
    private val silent = Runnable { forget(); gone() }
    val any get() = line != null

    init {
        // An old WebView can't: then a site has only its own buttons.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addWebMessageListener(web, "carSite", setOf("*")) { _, message, _, _, back -> SiteNews.of(message.data)?.let { news(it, back) } }
            WebViewCompat.addDocumentStartJavaScript(web, web.context.asset("site.js"), setOf("*"))
        }
    }

    private fun news(n: SiteNews, back: JavaScriptReplyProxy) {
        if (n.hello) return back.postMessage("options(${fullscreen()})")
        // The one that plays, else the first one that is there.
        if (n.frame != frame && (!n.video || any && (on || !n.on))) return
        if (!n.video) return silent.run()
        frame = n.frame
        line = back
        on = n.on
        ui.removeCallbacks(silent)
        if (on) ui.postDelayed(silent, 5000)
        heard(n)
    }

    fun tell(what: String) { line?.postMessage(what) }

    /** Another page. */
    fun forget() {
        ui.removeCallbacks(silent)
        frame = ""
        line = null
        on = false
    }
}
