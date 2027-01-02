package com.husny.autodroid

import android.app.Presentation
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.os.Message
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import org.json.JSONObject

/**
 * YouTube's page on the car's screen, with what the app draws over it, from a screen's first [Surface] to its end. It is a window on a display
 * of its own that ends on that surface; without one it plays on unseen. [screen] has the car's buttons.
 */
internal class CarPage(private val ctx: CarContext, private val screen: CarScreen, val width: Int, val height: Int, val dpi: Int, surface: Surface, var area: HostArea) {
    private val ui = Handler(Looper.getMainLooper())
    private val settings = Settings.store(ctx)
    private val display = ctx.getSystemService(DisplayManager::class.java).createVirtualDisplay("autodroid", width, height, dpi, surface, 0)
    // Dark, so the page is too, whatever the phone and the car's day or night are.
    private val window = Presentation(ctx, display.display, android.R.style.Theme_DeviceDefault_NoActionBar)
    private val view = window.context

    /** All of the page and what is over it, where the car leaves it room. */
    private val stack = FrameLayout(view)
    private val web = WebView(view)
    private val noNet = noNetwork(view, car = true)
    private val flash = SkipFlash(view)
    private val seek = SeekPanel(view)
    private val tips = Tips(view)
    private val cover = DriveCover(view)
    private val bubble = SongBubble(view)
    private val home = HomePanel(view)
    private val menu = Menu(view)
    private val lyrics: LyricsPanel = LyricsPanel(view, object : LyricsPanel.Act {
        override fun previous() = tell("previous()")
        override fun toggle() = chosen.let { if (it != null && lyrics.failed) choose(it) else tell(Page.TOGGLE) }
        override fun next() = tell("next()")
        override fun close() = closeSong()
        override fun to(ms: Long) { if (chosen == null) tell(Page.to(ms / 1000.0)) }
    })
    private val lists = MusicLists(view, object : MusicLists.Act {
        override fun ask(n: Int, what: String) = tell("list($n, $what)")
        override fun play(song: Entry) = choose(song)
    })
    private val strip = VideoStrip(view)
    /** The phone's trackpad moves it. */
    val pointer = Pointer(view, stack)
    private val glide = Glide(view, web)
    private val speed = Speed(ctx) { showCover() }
    private val offline = OfflineSite.of(ctx)
    private val words = SongWords(ctx) { lyrics.lyrics(it) }
    private val late = Page.forCar(web)
    private var filling: Pair<View, WebChromeClient.CustomViewCallback>? = null // a video that the page made full screen itself

    var seen = true
        private set
    val url get() = Car.url
    val music get() = Links.isMusic(url)
    /** A website that isn't YouTube's, and its video. */
    val onSite get() = Links.isSite(url)
    private val site = SiteVideo(web, { adsOut }, ::heard, { played(false); screen.refresh() }, ::asked)
    /** There is a video for the car's buttons. */
    val siteVideo get() = onSite && site.any
    /** A video has the screen, and the fingers are for it. */
    val watching get() = if (onSite) siteVideo && filling != null else musicVideo || Links.isWatch(url)
    /** A song's video on YouTube Music: it works as one on YouTube. */
    val musicVideo get() = music && songOpen && songVideo
    private val agent = web.settings.userAgentString

    private fun build() {
        Page.setUp(web, Bridge())
        web.settings.textZoom = Settings.pick(settings, Settings.TEXT).toInt()
        web.webViewClient = client
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(v: View, done: CustomViewCallback) {
                filling = v to done
                stack.addView(v, stack.indexOfChild(web) + 1)
                filled()
            }

            override fun onHideCustomView() {
                stack.removeView(filling?.first)
                filling = null
                filled()
            }

            override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, result: Message) = siteWindow(view, gesture, result, { address, link -> adsOut && Ads.unwanted(address, url, link) }, ::go)

            override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult) = Page.leave(result)

            // For films with copy protection, as every browser allows; whether they play here is up to the site.
            override fun onPermissionRequest(r: PermissionRequest) {
                val film = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                if (film in r.resources) r.grant(arrayOf(film)) else r.deny()
            }
        }
        for (v in listOf(web, strip, flash, seek, tips, lists, lyrics.view, noNet, bubble, cover, home, menu)) stack.addView(v, FrameLayout.LayoutParams(-1, -1))
        stack.addView(pointer)
        window.setContentView(FrameLayout(view).apply { addView(stack) })
        window.show()
    }

    // ---- what the app does with the page

    fun load(address: String) {
        stay()
        val there = music
        if (!Links.isMusic(address)) return go(address)
        val song = Links.video(address)
        if (song != null) {
            if (!there) go(address)
            return choose(Entry("", video = song, play = JSONObject().put("videoId", song).putOpt("playlistId", Links.list(address)).toString()), there)
        }
        // The page plays on under the app's lists.
        if (there) closeSong() else go(Links.MUSIC)
        if (!behind(address)) lists.browse(MusicPage.root(address))
    }

    /** Opens the list that [address] is; false if it is none. */
    private fun behind(address: String): Boolean {
        lists.open(MusicPage.behind(address) ?: return false, Links.query(address, "q")?.let { java.net.URLDecoder.decode(it, "UTF-8") }.orEmpty())
        return true
    }

    /** Home, explore or library of YouTube Music. */
    fun browse(n: Int) { stay(); closeSong(); lists.browse(n) }
    /** Which of them is open; -1: another list, or a song. */
    val tab get() = if (songOpen) -1 else lists.tab

    fun searchMusic(words: String) { stay(); closeSong(); lists.search(words) }

    // ---- a song that somebody chose: its screen is there at once, with what the list knows of it, and the page follows

    private var chosen: Entry? = null
    private var before = "" // what played until then

    private fun choose(song: Entry, start: Boolean = true) {
        chosen = song
        before = Links.video(url).takeIf { heardSong }.orEmpty()
        songOpen = true
        songVideo = false
        lyrics.song(song.title, song.by)
        lyrics.art(Covers.any(song.art))
        lyrics.position(0, 0, false)
        lyrics.starts()
        showLyrics()
        screen.refresh()
        ui.removeCallbacks(notThere)
        ui.postDelayed(notThere, START_MS)
        if (start) ask("start(${song.play})") { if (it != "true" && chosen === song && song.video.isNotEmpty()) go(Links.song(song.video)) }
    }

    private val notThere = Runnable { if (chosen != null && music) lyrics.fail() }

    /** The page plays [id]: is it what was chosen? */
    private fun arrived(id: String): Boolean {
        val song = chosen ?: return true
        if (id != song.video && id == before) return false
        chosen = null
        ui.removeCallbacks(notThere)
        return true
    }

    private fun closeSong() {
        chosen = null
        ui.removeCallbacks(notThere)
        songOpen = false
        tell("close()")
        showLyrics()
        screen.refresh()
    }

    /** The page is or will be at [address]: what belongs to the one before goes. */
    private fun moved(address: String) {
        val was = url
        Car.url = address
        if (!onSite) pointer.show(false) // a finger that rested on the website leaves it
        if (Links.isMusic(was) != music) { chosen = null; words.clear(); noSong() }
        showLyrics()
        if (Links.video(was) != Links.video(address)) { nextIs = false; previousIs = false }
    }

    private fun go(address: String) {
        if (Links.isSite(address)) Ads.prepare(ctx)
        web.settings.setSupportMultipleWindows(Links.isSite(address))
        web.settings.javaScriptCanOpenWindowsAutomatically = Links.isSite(address) // see onCreateWindow
        moved(address)
        val name = Page.agent(agent, address)
        if (web.settings.userAgentString != name) web.settings.userAgentString = name
        web.loadUrl(address)
    }

    private fun filled() {
        waitAlone()
        screen.refresh()
    }

    /** Begins, once [screen] knows this page. */
    fun begin() {
        build()
        autoplay()
        settings.registerOnSharedPreferenceChangeListener(changed)
        speed.watch(Settings.on(settings, "audioWhileMoving"))
        place()
        val first = Links.resumed(Car.first(ctx), Car.left)
        go(first)
        if (music) { lists.browse(MusicPage.root(first)); behind(first) }
    }

    fun end() {
        settings.unregisterOnSharedPreferenceChangeListener(changed)
        ui.removeCallbacksAndMessages(null)
        speed.watch(false)
        glide.stop()
        lyrics.release()
        client.release()
        site.forget()
        pointer.show(false)
        window.dismiss()
        (web.parent as? ViewGroup)?.removeView(web) // or WebView keeps hold of the window, and of all of this page
        web.destroy()
        display.release()
    }

    fun surface(s: Surface?) {
        display.surface = s
        seen = s != null
        if (!seen) { stay(); menu.leave() }
    }

    fun tell(what: String) = if (onSite) site.tell(what) else web.evaluateJavascript(Page.call(what), null)
    fun ask(what: String, then: (String?) -> Unit) = if (onSite) then(null) else web.evaluateJavascript(Page.call(what), then)
    fun reload() = web.reload()
    /** The website's start page. */
    fun home() { stay(); filling?.second?.onCustomViewHidden(); go(Links.start(url)) }
    fun back() { stay(); filling?.second?.onCustomViewHidden() ?: web.goBack() }

    // Changed on the phone or in the car's own list, or by the page itself: then it is told what it knows.
    private val changed = OnSharedPreferenceChangeListener { _, key ->
        if (key in Settings.FOR_PAGE) tell("options(${Settings.forPage(settings)})")
        when (key) {
            "autoplay" -> autoplay()
            "textZoom" -> web.settings.textZoom = Settings.pick(settings, Settings.TEXT).toInt()
            "audioWhileMoving", "locationGrantedAt" -> { speed.watch(Settings.on(settings, "audioWhileMoving")); showCover() }
        }
    }

    /** The page reads whether to go on by itself from this cookie, before any script can say so. */
    private fun autoplay() = CookieManager.getInstance().run {
        val now = getCookie(Links.YOUTUBE).orEmpty().split("; ").find { it.startsWith("PREF=") }?.removePrefix("PREF=")
        setCookie(Links.YOUTUBE, "PREF=${Page.autoplay(now, Settings.on(settings, "autoplay"))}; Domain=.youtube.com; Path=/; Secure; Max-Age=${2 * 365 * 86_400}")
    }

    // ---- the page itself

    private val adsOut get() = onSite && Settings.on(settings, "skipAds")

    private val client: Retry = object : Retry(ctx, noNet) {
        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            site.forget()
            noSong()
        }

        override fun loaded() {
            late()
            if (music) tell("covered(${lists.shown})")
            tell("strips($strips)")
        }

        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
            // YouTube's own ads come with its answers, see ads.js.
            if (adsOut) Ads.answer(ctx, r, url)?.let { return it }
            val address = r.url.toString()
            if (!address.startsWith(Links.YOUTUBE)) return null
            val range = r.requestHeaders.entries.find { it.key.equals("Range", ignoreCase = true) }?.value
            return offline.answer(address, range)?.let(OfflineSite::web)
        }

        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            // Google's form needs a keyboard, which the car doesn't have.
            if (r.isForMainFrame && Links.isSignIn(r.url.toString())) return true.also { screen.signIn() }
            // A click on a site may be sold to an advertiser.
            if (adsOut && r.isForMainFrame && Ads.unwanted(r.url.toString(), url, null)) return true
            return r.url.scheme !in setOf("http", "https", "about", "data", "blob") // links to apps, which this page can't open
        }

        private var at = ""

        override fun doUpdateVisitedHistory(v: WebView, address: String?, reload: Boolean) {
            address ?: return
            moved(address)
            if (!watching) alone = false
            waitAlone()
            if (onSite && !site.any && at != address) { played(false); Now.clear(); showCover() }
            at = address
            forget()
            screen.refresh()
        }
    }

    /** `droid` to the page's script (youtube.js, music.js). The WebView calls it on a thread of its own. */
    @Suppress("unused")
    private inner class Bridge {
        // A website finds it too, but it does nothing there.
        private fun main(act: () -> Unit) { ui.post { if (!onSite) act() } }

        @JavascriptInterface fun options(): String = JSONObject(Settings.forPage(settings)).put("strips", strips).toString()
        @JavascriptInterface fun on(key: String) = Settings.on(settings, key)
        @JavascriptInterface fun keep(key: String, value: String) = main { Settings.choice(key)?.let { Settings.put(settings, it, value) } }

        @JavascriptInterface fun playing(on: Boolean) = main { played(on) }
        @JavascriptInterface fun around(before: Boolean, after: Boolean) = main { previousIs = before; nextIs = after; screen.refresh() }
        @JavascriptInterface fun ended(now: Boolean, video: String) = main { hasEnded(now, video) }
        @JavascriptInterface fun about(title: String, by: String, art: String) = main { if (!music) Now.about(title, by, art, { picture(url, art) }) { showCover() }; showCover() }
        @JavascriptInterface fun time(video: String, at: Int, length: Int, rate: Double) = main { time(video, at, length, rate.toFloat()) }

        @JavascriptInterface
        fun song(id: String, title: String, artist: String, art: String, ms: Double, length: Double, ad: Boolean) = main { if (music) sung(id, title, artist, art, ms.toLong(), length.toLong(), ad) }
        @JavascriptInterface fun words(id: String, json: String) = main { words.page(id, pageLyrics(json)) }
        @JavascriptInterface fun view(open: Boolean, video: Boolean) = main { if (music) viewed(open, video) }
        @JavascriptInterface fun video(id: String) = main { hasVideo = id }
        @JavascriptInterface fun ready() = main { if (music) lists.ready() }
        @JavascriptInterface fun list(n: Int, json: String) = main { lists.answer(n, json) }
        @JavascriptInterface fun refused(id: String, login: Boolean, reason: String) = main { refused(login, reason) }
        @JavascriptInterface fun noOther() = main { CarToast.makeText(ctx, R.string.no_version, CarToast.LENGTH_LONG).show() }
    }

    /** YouTube won't play it: nothing else on the screen says so. */
    private fun refused(login: Boolean, reason: String) {
        if (music) { chosen = null; ui.removeCallbacks(notThere); lyrics.fail() }
        if (login && !YouTubeData.signedIn()) {
            Account.wanted(settings)
            screen.signIn(reason)
        } else if (reason.isNotEmpty()) CarToast.makeText(ctx, reason, CarToast.LENGTH_LONG).show()
    }

    private var tapped = 0L

    /** A website's text box: only for a finger on it, not for a page that wants the keyboard by itself. */
    private fun asked(what: String, words: String, fill: (String) -> Unit) {
        if (onSite && screen.front && SystemClock.uptimeMillis() - tapped < 2000) Car.typing?.invoke(what, words, fill) ?: screen.type(what, words, fill)
    }

    /** What a website's video does. */
    private fun heard(n: SiteNews) {
        if (!onSite) return
        if (n.on != Now.playing) played(n.on)
        val name = n.title.ifEmpty { web.title.orEmpty() }.ifEmpty { Links.site(url) }
        if (n.on || Now.title.isNotEmpty()) Now.about(name, Links.site(url), n.art, { if (n.art.isEmpty()) null else Now.picture(n.art) }) { showCover() }
        Now.at((n.at * 1000).toLong(), (n.length * 1000).toLong(), n.rate)
        screen.refresh()
    }

    private fun played(on: Boolean) {
        if (on) {
            stay()
            if (!tipped && seen && watching && !onSite && !cover.shown && screen.front && Tips.due(settings)) { tipped = true; tips.show() }
        } else alone = false
        Now.plays(on)
        waitAlone()
        forget()
        screen.played(on)
    }

    private var tipped = false

    /** The player has a video before or after this one. */
    var previousIs = false
        private set
    var nextIs = false
        private set

    private fun picture(address: String, art: String): Bitmap? {
        val id = Links.video(address)
        if (id == null || !Links.isOffline(address)) return Now.picture(art)
        return Gallery.art(id) ?: BitmapFactory.decodeFile(Shelf.file(ctx, id, "jpg").path)
    }

    private fun time(video: String, at: Int, length: Int, rate: Float) {
        val local = Links.isOffline(url)
        if (local && Gallery[video] == null && !Shelf.has(ctx, video)) return goHome() // deleted while it plays
        Car.left = video to at
        if (!local && Settings.on(settings, "sponsorBlock")) sponsors.at(video, at)
        Now.at(at * 1000L, length * 1000L, rate)
    }

    private val sponsors = Sponsors(ctx.mainExecutor) {
        tell(Page.to(it))
        CarToast.makeText(ctx, R.string.sponsor_skipped, CarToast.LENGTH_SHORT).show()
    }

    /** With no video in the page and none playing, the media card and the phone show none either. */
    private fun forget() { if (Now.title.isNotEmpty() && !Now.playing && !music && !onSite && Links.video(url) == null) { Now.clear(); showCover() } }

    // ---- a video ends: YouTube's next one, or else back to the start page

    private var endedAt = 0L
    private var nextAsked = false

    private fun hasEnded(now: Boolean, video: String) {
        // What is on the phone stops at its last picture.
        if (!now || Links.isOffline(url)) {
            endedAt = 0
            nextAsked = false
            return stay()
        }
        val time = SystemClock.uptimeMillis()
        if (endedAt == 0L) endedAt = time
        val more = Settings.on(settings, "autoplay")
        // YouTube waits 10 s before the next one, but not in a playlist. An ad's end is not the video's.
        if (more && !nextAsked && Links.query(url, "list") == null && video == Links.video(url)) { nextAsked = true; tell("next()") }
        if (!seen || !screen.front) return stay() // it may not leave the page while nobody sees that coming
        if (!home.shown && Settings.on(settings, "fullscreen") && (!more || time - endedAt >= 10_000)) {
            home.show(Settings.HOME.name(ctx, Settings.pick(settings, Settings.HOME)))
            ui.postDelayed(goingHome, HomePanel.MS)
            roomForHome()
        }
    }

    private val goingHome = Runnable { goHome() }
    /** The start page of what is open: YouTube's, YouTube Music's or the website's. */
    fun goHome() = load(Settings.start(settings, url))

    /** No going home after all. */
    fun stay() {
        if (!home.shown) return
        ui.removeCallbacks(goingHome)
        home.leave()
        roomForHome()
    }

    private fun roomForHome() {
        val both = home.shown && cover.shown
        cover.room(both)
        home.place(both)
    }

    // ---- over the page

    private fun showCover() {
        cover.show(speed.driving && Settings.on(settings, "audioWhileMoving"), Now.title, Now.art)
        roomForHome()
    }

    // ---- songs

    /** The page has a song's or a video's own page open, not the lists; and it is a video's. */
    var songOpen = false
        private set
    var songVideo = false
        private set
    val song get() = music && words.any
    private var ad = false
    private var heardSong = false // the page has a song of its own to go back to

    /** A page that begins anew has no song open; it tells only once it has one. */
    private fun noSong() {
        songOpen = chosen != null
        songVideo = false
        heardSong = false
        showLyrics()
    }

    private var pageVideo = false

    private fun viewed(open: Boolean, video: Boolean) {
        pageVideo = video
        if (chosen != null) return // it is still on the way to it
        songOpen = open
        songVideo = video
        showLyrics()
        waitAlone()
        screen.refresh()
    }

    private fun sung(id: String, title: String, artist: String, art: String, ms: Long, length: Long, ad: Boolean) {
        this.ad = ad
        val was = chosen != null
        if (was && (ad || !arrived(id))) return
        if (was) songVideo = pageVideo
        heardSong = true
        Now.about(title, artist, art, { Now.picture(art) }) { cover ->
            if (!this.ad) {
                lyrics.art(cover)
                lists.playing(Links.video(url).orEmpty(), accentOf(cover).light)
            }
            bubble.art(cover)
            showCover()
        }
        if (!ad) {
            Now.at(ms, length)
            Car.left = id to (ms / 1000).toInt()
            if (words.song(id, title, artist, length) || was) {
                Car.url = Links.song(id) // the page's own address often stays that of the list
                lyrics.song(title, artist)
                if (was) lyrics.starts()
                if (!was || Now.art != null) lyrics.art(Now.art) // until then that of the list
                words.lines?.let(lyrics::lyrics)
                lists.playing(id, accentOf(Now.art).light)
            }
            lyrics.position(ms, length, Now.playing)
            strip.song(title, artist)
            strip.position(ms, length, Now.playing)
        }
        showLyrics()
        // While another app is in front the media card has the line.
        Card.sing(if (ad || seen) null else words.lines, ms)
        if (!ad) screen.heard(id)
    }

    private var askedFor = ""
    private var hasVideo = "" // the last song that turned out to have one

    /** For the phone's switch: whether the video is on; null for a song that has none. The page is asked once for each song, and only by this. */
    fun version(): Boolean? {
        if (!heardSong || ad) return null
        if (songVideo) return true
        val id = Links.video(url) ?: return null
        if (askedFor != id) { askedFor = id; tell("look()") }
        return if (hasVideo == id) false else null
    }

    fun turn(video: Boolean) { if (chosen == null) tell("turn($video)") }

    /** The song that plays, or its video, over the lists again. */
    private fun openSong() {
        tell("open()")
        if (songVideo) return
        songOpen = true
        showLyrics()
        screen.refresh()
    }

    /** A song that is open has its own screen over the page, a video what YouTube has over one. */
    private fun showLyrics() {
        bubble.show(music && heardSong && !songOpen)
        strip.show(musicVideo && strips && !ad)
        lyrics.show(music && songOpen && !songVideo && (chosen != null || words.any))
        val on = music && !musicVideo
        if (on == lists.shown) return
        lists.visibility = if (on) View.VISIBLE else View.GONE
        if (music) tell("covered($on)")
    }

    // ---- where the page is, and the car's buttons

    private var strips = true
    /** This car never takes its buttons away: there is only one now, until somebody touches the screen. */
    var alone = false
        private set

    fun place() {
        val b = area.page
        val at = stack.layoutParams as FrameLayout.LayoutParams
        if (at.width != b.width || at.height != b.height || at.leftMargin != b.left || at.topMargin != b.top) stack.layoutParams =
            FrameLayout.LayoutParams(b.width, b.height).apply { leftMargin = b.left; topMargin = b.top }
        val now = area.buttons(SystemClock.uptimeMillis(), screen.pinned, alone)
        if (now != strips) { strips = now; tell("strips($now)"); showLyrics() }
    }

    private val placing = Runnable { place() }

    /** The host shows its buttons, with a new template or after a tap. */
    fun buttonsShown() {
        area.shown(SystemClock.uptimeMillis())
        ui.removeCallbacks(placing)
        ui.postDelayed(placing, HostArea.STAY_MS)
        place()
    }

    private val leaveAlone = Runnable {
        if (alone || !Now.playing || !watching || area.barBelow || area.moves) return@Runnable
        alone = true
        place()
        screen.refresh()
    }

    private fun waitAlone() {
        ui.removeCallbacks(leaveAlone)
        if (Now.playing && watching) ui.postDelayed(leaveAlone, HostArea.ALONE_MS)
    }

    // ---- fingers

    private var drag: Drag? = null
    private var from = 0L // where in the video the drag began
    private val dragOver = Runnable {
        drag?.let { d -> if (d.does == Drag.Does.SEEK && watching) tell(Page.to(d.moment(from, stack.width, Now.length) / 1000.0)) }
        drag = null
        seek.leave()
    }

    // A real car doesn't tell of a fling: no move for a moment means that the finger is gone. If it goes on it still is the same drag.
    private val lifted = Runnable {
        val d = drag ?: return@Runnable
        val speed = d.speed()
        d.rest()
        if (kotlin.math.abs(speed) >= Drag.SLOWEST) glide.start(d.fling(speed), Links.isHome(url))
    }

    /** The list under button [n] of [all]. */
    fun menu(n: Int, all: Int, items: List<MenuItem>) {
        touched()
        buttonsShown()
        menu.toggle(n, all, items, area.page.height)
    }

    private fun touched() {
        if (tips.shown) tips.leave()
        waitAlone()
    }

    private fun where(then: (Place) -> Unit) = if (musicVideo) then(Place(Box(area.page.left, area.page.top, area.page.right, area.page.bottom), strip.bar(area.page.left, area.page.top), Now.length, maxOf(0, Now.ms))) else if (onSite) then(Place.whole(stack.width, stack.height, Now.ms, Now.length, area.page.left, area.page.top)) else ask("place()") { then(Place.of(it, view.resources.displayMetrics.density, area.page.left, area.page.top)) }

    fun scroll(dx: Float, dy: Float) {
        touched()
        menu.leave()
        if (lyrics.shown) return lyrics.scroll(dy)
        if (lists.shown) return lists.drag(dx, dy)
        ui.removeCallbacks(dragOver)
        ui.postDelayed(dragOver, 300)
        val d = drag ?: Drag(watching, Now.length, dx, dy).also { new ->
            drag = new
            from = maxOf(0, Now.ms)
            // What the page last told is up to half a second old.
            if (new.does == Drag.Does.SEEK) where { if (drag === new && it.length > 0) { from = it.at; showSeek(new) } }
        }
        glide.stop()
        d.move(dx, dy, SystemClock.uptimeMillis())
        when (d.does) {
            Drag.Does.SEEK -> showSeek(d)
            Drag.Does.CHIPS -> tell("chips(${(dx / view.resources.displayMetrics.density).toInt()})")
            Drag.Does.SCROLL -> {
                web.scrollBy(dx.toInt(), dy.toInt())
                ui.removeCallbacks(lifted)
                ui.postDelayed(lifted, d.patience)
            }
        }
    }

    private fun showSeek(d: Drag) = seek.show(d.moment(from, stack.width, Now.length), from, Now.length)

    fun fling(x: Float, y: Float) {
        if (lists.shown && !lyrics.shown) return lists.fling(x, y)
        val d = drag ?: return
        if (lyrics.shown || d.does == Drag.Does.SEEK) return // a seek waits for its 300 ms
        ui.removeCallbacks(lifted)
        ui.removeCallbacks(dragOver)
        drag = null
        glide.start(d.fling(y), Links.isHome(url))
    }

    /** The host makes a zoom by 2 of a double tap. */
    fun doubleTap(x: Float, y: Float) {
        touched()
        ui.removeCallbacks(pausing)
        // Its first tap was taken for a single one: a slow finger, or a slow host.
        if (SystemClock.uptimeMillis() - pausedAt < 3 * DOUBLE_MS) { pausedAt = 0; tell(Page.TOGGLE) }
        if (watching) where {
            val seconds = it.skip(x, y)
            if (seconds == 0) return@where
            tell(Page.by(seconds))
            flash.show(seconds, area.covered(right = seconds > 0), SystemClock.uptimeMillis())
        }
    }

    fun tap(x: Float, y: Float) {
        touched()
        if (menu.shown) return menu.tap(x - area.page.left, y - area.page.top)
        if (!cover.shown && noNet.visibility != View.VISIBLE && bubble.at(x - area.page.left, y - area.page.top)) return openSong()
        tapped = SystemClock.uptimeMillis()
        val hidden = area.hidden
        buttonsShown()
        if (strip.onBack(x - area.page.left, y - area.page.top)) return closeSong()
        if (lyrics.shown) { // its buttons work at the first tap
            if (hidden) screen.redraw()
            return press(x, y)
        }
        if (lists.shown && !home.shown && !cover.shown && noNet.visibility != View.VISIBLE) {
            if (hidden) screen.redraw()
            return lists.tap(x - area.page.left, y - area.page.top)
        }
        when {
            glide.moving -> glide.stop()
            home.shown -> goHome()
            noNet.visibility == View.VISIBLE -> screen.downloads()
            alone -> { alone = false; place(); screen.refresh() }
            // Since 18.3 Android Auto brings its buttons back only with a new template. Over a video this tap was for them, a list takes it.
            hidden -> { screen.redraw(); if (!watching) press(x, y) }
            !watching -> press(x, y)
            // With title and time bar there: a tap on the bar goes to its moment, one on the picture stops the video or plays it again.
            else -> where { p ->
                val moment = p.moment(x, y)
                if (moment != null) tell(Page.to(moment / 1000.0)) else if (onSite || p.skip(x, y) == 0) press(x, y) else ui.postDelayed(pausing, DOUBLE_MS)
            }
        }
    }

    /** A tap on the picture: waits, as it may be the first of a double one, which skips. */
    private val pausing = Runnable { pausedAt = SystemClock.uptimeMillis(); tell(Page.TOGGLE) }
    private var pausedAt = 0L

    private fun press(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        for (what in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(now, now, what, x, y, 0).run {
            (stack.parent as View).dispatchTouchEvent(this)
            recycle()
        }
    }

    // ---- the phone's trackpad

    fun padTap() {
        touched()
        if (menu.shown) return menu.leave()
        tapped = SystemClock.uptimeMillis()
        pointer.tap()
    }

    private companion object {
        const val DOUBLE_MS = 280L
        const val START_MS = 20_000L
    }
}
