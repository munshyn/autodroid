package com.husny.autodroid

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/** What a frame of a website tells of its video, see assets/site.js. Nothing in it is to be trusted: it is text to show and numbers. */
internal class SiteNews(val frame: String, val hello: Boolean, val video: Boolean, val on: Boolean, val at: Double, val length: Double, val rate: Float, val title: String, val art: String, val names: List<String>? = null, val field: String? = null, val words: String = "", val tall: Boolean = false) {
    companion object {
        fun of(json: String?): SiteNews? = runCatching {
            val o = JSONObject(json!!)
            fun number(key: String) = o.optDouble(key, 0.0).takeIf { it in 0.0..1e7 } ?: 0.0
            SiteNews(
                o.getString("frame"), o.optBoolean("hello"), o.optBoolean("video"), o.optBoolean("on"), number("at"), number("length"), number("rate").toFloat().takeIf { it > 0 } ?: 1f,
                o.optString("title").trim().take(200), o.optString("art").takeIf { it.startsWith("https://") }.orEmpty(),
                o.optJSONArray("names")?.let { a -> List(a.length(), a::getString) },
                if (o.has("field")) o.getString("field").trim().take(80) else null, o.optString("words").take(500), o.optBoolean("tall"),
            )
        }.getOrNull()
    }
}

/**
 * The video of the website in [web], in whichever of its frames that is. [heard] gets what it does, [gone] tells that there is none any more.
 * [asked]: a text box was touched; it gets what the box is for, what is in it, and how to fill it.
 */
internal class SiteVideo(private val web: WebView, private val adsOut: () -> Boolean, private val heard: (SiteNews) -> Unit, private val gone: () -> Unit, private val asked: (String, String, (String) -> Unit) -> Unit = { _, _, _ -> }) {
    private val ui = Handler(Looper.getMainLooper())
    private var frame = ""
    private var line: JavaScriptReplyProxy? = null
    private var on = false
    private val silent = Runnable { forget(); gone() }
    val any get() = line != null

    init {
        // An old WebView can't: then a site has only its own buttons.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addWebMessageListener(web, "carSite", setOf("*")) { _, message, from, _, back -> SiteNews.of(message.data)?.let { news(it, from.toString(), back) } }
            WebViewCompat.addDocumentStartJavaScript(web, web.context.asset("site.js"), setOf("*"))
        }
    }

    private fun news(n: SiteNews, from: String, back: JavaScriptReplyProxy) {
        // The page may be gone by the time the answer is there.
        fun hide(what: (AdRules) -> String) { if (adsOut()) Ads.look(web.context, what) { runCatching { back.postMessage("hide(${JSONObject.quote(it)})") } } }
        val host = AdRules.hostOf(from.lowercase())
        if (n.hello) return hide { it.hidden("$from/", host) }
        if (n.names != null) return hide { it.named("$from/", host, n.names) }
        // The page may be gone by the time the words are there.
        if (n.field != null) return asked(n.field, n.words) { runCatching { back.postMessage("type(${JSONObject.quote(it)})") } }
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
