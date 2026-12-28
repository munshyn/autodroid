package com.husny.autodroid

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.JsResult
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/** The app's scripts in YouTube's pages (assets), and what it tells them. */
internal object Page {
    private val YOUTUBE = setOf(Links.YOUTUBE)
    private val EMBEDDED = setOf("https://www.youtube.com", "https://www.youtube-nocookie.com") // YouTube's player in other websites
    private val MUSIC = setOf(Links.MUSIC.dropLast(1))

    private fun script(ctx: Context, name: String, css: String? = null, names: JSONObject? = null) = ctx.asset(name)
        .replace("//#include player.js", if (name.startsWith("phone")) "" else ctx.asset("player.js")).replace("//#include lists.js", if (name == "music.js") ctx.asset("lists.js") else "")
        .replace("'{{css}}'", JSONObject.quote(css?.let(ctx::asset).orEmpty())).replace("{{names}}", names.toString())

    /** Every page [web] opens in the car gets its script before anything of its own runs. */
    fun forCar(web: WebView, vararg only: String): () -> Unit {
        val ctx = web.context
        val music = script(ctx, "music.js", "music_page.css")
        val youtube = if (only.isEmpty()) script(ctx, "youtube.js", "youtube.css") else ""
        web.first(ctx.asset("ads.js"), if (only.isEmpty()) YOUTUBE + MUSIC + EMBEDDED else MUSIC)
        return web.first(youtube, YOUTUBE, music, MUSIC)
    }

    /** The phone's page of YouTube, or of YouTube [music]. */
    fun forPhone(web: WebView, music: Boolean): () -> Unit {
        val names = JSONObject().put("get", web.context.getString(R.string.download)).put("done", web.context.getString(R.string.clip_already))
        return if (music) web.first(script(web.context, "phone_music.js", "phone_music.css"), MUSIC) else web.first(script(web.context, "phone.js", names = names), YOUTUBE)
    }

    private fun WebView.first(script: String, sites: Set<String>, second: String = "", others: Set<String> = emptySet()): () -> Unit {
        // An old WebView can't: then the page gets them when it is there, each only on its own site.
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return {
            val site = url.orEmpty()
            if (sites.any(site::startsWith)) evaluateJavascript(script, null) else if (others.any(site::startsWith)) evaluateJavascript(second, null)
        }
        if (script.isNotEmpty()) WebViewCompat.addDocumentStartJavaScript(this, script, sites)
        if (second.isNotEmpty()) WebViewCompat.addDocumentStartJavaScript(this, second, others)
        return {}
    }

    /**
     * What the browser calls itself in the car, by the page it opens. YouTube Music gives a phone a player that covers all of a wide screen, with
     * no way out but a small arrow; a tablet, which is one without "Mobile", gets lists over a player bar. (A computer's name stops songs after a minute.) Many a site sends the WebView of an app away.
     */
    fun agent(own: String, url: String) = when {
        Links.isMusic(url) -> own.replace("Mobile ", "")
        Links.isSite(url) -> own.replace("; wv", "")
        else -> own
    }

    /** One of the script's functions, for WebView.evaluateJavascript. */
    fun call(what: String) = "window.__car&&__car.$what"
    const val PLAY = "play()"
    const val PAUSE = "pause()"
    const val TOGGLE = "toggle()"
    fun to(seconds: Double) = "to($seconds)"
    fun by(seconds: Int) = "by($seconds)"
    fun track(name: String) = "track(${JSONObject.quote(name)})"

    /** "Leave this page?", as YouTube Music asks while it plays: nobody can answer that in the car, and unanswered the next page never opens. */
    fun leave(result: JsResult) = true.also { result.confirm() }

    /** What every page of the car needs; [bridge] is `droid` to the scripts. */
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun setUp(web: WebView, bridge: Any) = web.settings.run {
        javaScriptEnabled = true
        domStorageEnabled = true
        mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(bridge, "droid")
    }

    /** YouTube keeps its autoplay switch in a cookie, as one bit of the hexadecimal `f5` (set: off). The page looks at it as it starts. */
    fun autoplay(cookie: String?, on: Boolean): String {
        val (flags, rest) = cookie.orEmpty().split('&').filter(String::isNotEmpty).partition { it.startsWith("f5=") }
        val old = flags.firstOrNull()?.drop(3)?.toLongOrNull(16) ?: 0x20000
        val off = 0x10000L
        return (rest + ("f5=" + (if (on) old and off.inv() else old or off).toString(16))).joinToString("&")
    }
}

/** dp of this view's screen: the car's, for what is drawn there. */
internal fun View.dp(n: Int) = (n * resources.displayMetrics.density).toInt()
