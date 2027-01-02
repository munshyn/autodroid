package com.husny.autodroid

import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView

// The last song: Play on the media card starts it when nothing is open.
private const val LAST_SONG = "lastSong"

/**
 * Plays songs while the car shows another app: Android Auto has room for one navigation app, so beside Google Maps only the media card is left
 * of this one. Its page is never drawn. The car's screen takes a song over from here as it opens, and hands it back when it is closed.
 * Videos need that screen: one that is asked for here waits for it.
 */
internal object CardPlayer : CarPlayer {
    private val ui by lazy { Handler(Looper.getMainLooper()) }
    private var web: WebView? = null
    private var client: Retry? = null
    private var words: SongWords? = null
    /** The one that plays. */
    var song = ""
        private set
    private var askedFor = ""
    private var hasVideo = "" // the last song that turned out to have one

    /** As in [CarPage.version]; here it is always the song that plays. */
    fun version(): Boolean? {
        if (song.isEmpty()) return null
        if (askedFor != song) { askedFor = song; tell("look()") }
        return if (hasVideo == song) false else null
    }

    val live get() = web != null

    override fun tell(what: String) { web?.evaluateJavascript(Page.call(what), null) }

    override fun play() {
        if (live) return tell(Page.PLAY)
        val last = Car.url.takeIf { Links.isMusic(it) && Links.video(it) != null } ?: Settings.store(Car.app).getString(LAST_SONG, null)?.let(Links::song)
        if (last != null && Car.connected != false) open(last)
    }

    override fun open(url: String) {
        if (Links.isMusic(url) && Car.connected != false) return start(url)
        if (live) Car.waiting = url else Car.wait(url) // the song goes on until the app is opened
        if (Car.connected != false) Car.screen?.comeForward()
    }

    private fun start(url: String) {
        Car.url = url
        Car.session?.setPlaybackState(PlaybackState.Builder(playbackState(false)).setState(PlaybackState.STATE_BUFFERING, 0, 0f).build())
        Sound.playing(Car.app, true) // at once: Android only allows it right after the car's command
        (web ?: create()).loadUrl(Links.resumed(url, Car.left))
    }

    /** The car's screen closed on a song. It goes on here, unless it closed because the car left, which is told a moment later. */
    fun takeOver() {
        ui.postDelayed({ if (Car.connected != false && !Car.open) open(Car.url) }, 1500)
    }

    fun release() {
        ui.removeCallbacksAndMessages(null)
        client?.release()
        web?.destroy()
        client = null
        web = null
        words = null
        song = ""
        askedFor = ""
    }

    private fun create() = WebView(Car.app).apply {
        Page.setUp(this, Bridge())
        settings.userAgentString = Page.agent(settings.userAgentString, Links.MUSIC)
        val late = Page.forCar(this, "music")
        words = SongWords(context) {}
        webViewClient = object : Retry(context, View(context)) {
            override fun loaded() = late()
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame && Links.isSignIn(request.url.toString())
        }.also { client = it }
        webChromeClient = object : WebChromeClient() {
            override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult) = Page.leave(result)
        }
        // The page lays its player out for a screen, though there is none.
        measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY))
        layout(0, 0, measuredWidth, measuredHeight)
        web = this
    }

    /** `droid` for the page; called on a thread of the WebView. */
    @Suppress("unused")
    private class Bridge {
        private fun main(act: () -> Unit) = Car.app.mainExecutor.execute { if (live) act() }

        @JavascriptInterface fun options() = Settings.forPage(Settings.store(Car.app), behind = true)
        @JavascriptInterface fun on(key: String) = Settings.on(Car.app, key)
        @JavascriptInterface fun words(id: String, json: String) = main { words?.page(id, pageLyrics(json)) }

        @JavascriptInterface fun view(open: Boolean, video: Boolean) {}
        @JavascriptInterface fun noOther() {}
        @JavascriptInterface fun refused(id: String, login: Boolean, reason: String) {}
        @JavascriptInterface fun video(id: String) = main { hasVideo = id }
        @JavascriptInterface fun ready() {}
        @JavascriptInterface fun list(n: Int, json: String) {}

        @JavascriptInterface fun playing(on: Boolean) = main { Now.plays(on) }

        @JavascriptInterface
        fun song(id: String, title: String, artist: String, art: String, ms: Double, length: Double, ad: Boolean) = main {
            Now.about(title, artist, art, { Now.picture(art) })
            if (id != song) {
                song = id
                if (Car.turning != id) Car.turning = null
                Car.url = Links.song(id)
                Settings.store(Car.app).edit().putString(LAST_SONG, id).apply()
            }
            if (ad) return@main Card.sing(null, 0) // its time is not the song's
            Now.at(ms.toLong(), length.toLong())
            Car.left = id to (ms / 1000).toInt()
            words?.song(id, title, artist, length.toLong())
            Card.sing(words?.lines, ms.toLong())
        }
    }
}
