package com.husny.autodroid

import android.app.Presentation
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URL
import kotlin.concurrent.thread

/**
 * Renders a WebView onto the car's navigation Surface through a VirtualDisplay + Presentation.
 * The WebView outlives the surface (the display just loses its surface), so audio keeps going
 * while another car app is on screen; everything is torn down only when the screen is destroyed.
 */
class YoutubeScreen(ctx: CarContext) : Screen(ctx), SurfaceCallback {
    private var display: VirtualDisplay? = null
    private var displaySize: List<Int>? = null
    private var presentation: Presentation? = null
    private var webView: WebView? = null
    private var root: FrameLayout? = null
    // Host's visible area as left, top, right, bottom (see webViewBounds).
    private var area: List<Int>? = null
    private var stable: List<Int>? = null
    // The widest visible area of this surface (see stripsShown).
    private var widest: List<Int>? = null
    // Whether the areas have said the strips are up on this surface (see stripsUp).
    private var areaEverUp = false
    // When the host last showed the strips (see stripsKept).
    private var stripsAt = 0L
    // Whether the visible area ever moved on this surface (see collapses).
    private var areaMoved = false
    private val stripsTimeout = Runnable { fitToArea() }
    // On Android Auto's redesign: the last area without the strips (spec aa-redesign, see pageArea).
    private var idle: List<Int>? = null
    // Uptime of the last template refresh asked to confirm a media card (see onVisibleAreaChanged).
    private var confirmAt = 0L
    // The WebView's client: loading screen and retries while offline (see OfflineRetry).
    private var client: OfflineRetry? = null
    // The "Sem conexão" screen over the page (offlineView): a tap on it opens the downloads (DL-17).
    private var offlineScreen: View? = null
    // Set while a video is fullscreen; calling it exits fullscreen.
    private var exitFullscreen: WebChromeClient.CustomViewCallback? = null
    private var playing = false
    // End of the video (spec video-end): uptime since the page reports it ended (0 while not), and the autoplay state
    // last seen in the page (null: never seen).
    private var endedAt = 0L
    // Whether YouTube's player has a previous and a next video (spec prev-next), as the page last reported.
    private var hasPrevious = false
    private var hasNext = false
    // Video id the neighbors above belong to.
    private var neighborsOf: String? = null
    private var autonav: Boolean? = null
    // Whether the car already started the next video for the current end (spec next-video).
    private var nextSent = false
    // Countdown panel back to the start page, and whether it is counting.
    private var end: EndPanel? = null
    private var endCounting = false
    private val offlineHtml by lazy { carContext.assets.open("offline_player.html").bufferedReader().use { it.readText() } }
    private val goHome = Runnable {
        stopEnd()
        pageUrl = choice(carContext, HOME_PAGE)
        webView?.loadUrl(pageUrl)
    }
    // Whether this car screen already showed the gesture hint (see takeGestureHint), and the panel that shows it.
    private var hintShown = false
    private var hint: GestureHint? = null
    // Whether the last template built had Tocar/Pausar: a page change that flips it rebuilds the template.
    private var toggleShown = false
    private var positionMs = PlaybackState.PLAYBACK_POSITION_UNKNOWN
    private var durationMs = 0L
    private var rate = 1f
    // elapsedRealtime of the PlaybackState last published (see setTime).
    private var published = 0L
    // Metadata last published, to add the duration once the page reports it.
    private var meta: MediaMetadata? = null
    // Title, channel and artwork URL of the metadata last published, to skip duplicate reports and stale downloads.
    private var metaKey = ""
    // Audio-only cover over the page while the car moves (flag "audioWhileMoving"), with the video's art and title.
    private var cover: AudioCover? = null
    // Double-tap bubble (see SkipBubble).
    private var skip: SkipBubble? = null
    // Drag on a video (see onScroll): the seek indicator (DragPanel), and the gesture in progress (null between gestures).
    private var drag: DragPanel? = null
    private var dragSeeking: Boolean? = null
    private var dragChips = false
    private var dragId: String? = null
    private var dragStartMs = 0L
    private var dragFingerX = 0f
    // The page drag in progress, for its fling (see pageFlingY): total sideways and vertical movement, and the recent
    // vertical motion (see recentDy, positive when the page went down).
    private var dragSumX = 0f
    private var dragSumY = 0f
    private var dragLastDy = 0f
    // The page drag's onScroll times (ms) and distanceY, for its speed when the host sends no onFling (see lift).
    private val dragTimes = ArrayList<Long>()
    private val dragDys = ArrayList<Float>()
    private var dragTargetMs = 0L
    // The host never says the finger lifted: 300 ms without a scroll ends the gesture.
    private val endDrag = Runnable {
        if (dragSeeking == true && dragId == videoIdFromUrl(pageUrl)) js(jsSeekTo(dragTargetMs / 1000.0))
        dragSeeking = null
        dragSumX = 0f
        dragSumY = 0f
        dragLastDy = 0f
        dragTimes.clear()
        dragDys.clear()
        drag?.hide()
    }
    // A real car's host sent no onFling: a pause in the scrolls (liftDelay, 40-100 ms) is the finger lifting, and the page flings at the drag's
    // own speed (dragVelocity). An onFling, which comes with the lift, cancels this. The gesture stays open until endDrag:
    // a finger that only paused and moves on stops this fling and keeps dragging the page (see onScroll), not a new
    // gesture that could seek the video.
    // ponytail: a finger held still after a fast drag still sees the page fling until it moves again; the host gives no
    // way to tell a pause from a lift
    private val lift = Runnable {
        val v = dragVelocity(dragTimes, dragDys)
        dragTimes.clear()
        dragDys.clear()
        if (kotlin.math.abs(v) < LIFT_MIN_SPEED) return@Runnable
        startFling(pageFlingY(dragSeeking, dragChips, dragSumX, dragSumY, dragLastDy, v))
    }
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    // The page's fling after a drag (see onFling), one scrollBy per frame. WebView.flingScroll is not used: on the
    // emulator neither a later scrollBy, a synthetic touch nor a JS scrollTo stopped it.
    // Its decelerate curve is for the home's run to a row (startScroll, see onFling); a free fling keeps Android's spline.
    private val fling = android.widget.OverScroller(ctx, android.view.animation.DecelerateInterpolator())
    // Counts fling starts and stops: the home's rows answer after the finger lifts, and starts nothing if this moved on.
    private var flingSeq = 0
    // Only measures a free fling's end and duration (OverScroller does not say how long it takes).
    private val flingProbe = android.widget.Scroller(ctx)
    private val flingStep = object : Runnable {
        override fun run() {
            val wv = webView ?: return
            val y = fling.currY
            if (!fling.computeScrollOffset()) return
            val dy = fling.currY - y
            // At the page's top or bottom the page stops: end the fling too, or taps keep stopping a fling nobody sees.
            // (The WebView's own scrollY is no help: on the emulator it kept going below 0 at the top.)
            if (dy != 0 && !wv.canScrollVertically(dy)) return fling.forceFinished(true)
            wv.scrollBy(0, dy)
            wv.postOnAnimation(this)
        }
    }
    // Next turn of Waze / Maps (see NavListener and NavCard), top start corner over everything.
    private var nav: NavCard? = null
    // Google Maps' page on the left half (see MapPane), whether it is on, and whether drags go to it (the last tap's side).
    private var map: MapPane? = null
    private var mapOn = prefs(ctx).getBoolean("mapSplit", false)
    private var mapTouch = false
    // YouTube Music's song view (see LyricsPanel); hidden by a tap until the strip's button brings it back.
    private var lyrics: LyricsPanel? = null
    private var lyricsOn = true
    private var songKey = ""
    private var song = "" to ""
    private var songMs = 0L
    private var words: Pair<String, List<LyricLine>>? = null // video id and its lyrics from the page
    private val navChanged = { showNav() }
    // Options changed on the phone while the car screen is up: apply them at once. Held here, prefs keep it weakly.
    // Only the keys nothing in the car writes back: quality and speed are also saved by the page itself.
    private val navPref = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "navOverlay" -> showNav()
            "mapSplit" -> showMap(prefs(carContext).getBoolean(key, false))
            "mapSide", "mapSize" -> fitToArea()
            "textZoom" -> webView?.settings?.textZoom = choice(carContext, TEXT_ZOOM).toInt()
            "audioWhileMoving", "locationGrantedAt" -> {
                listenSpeed()
                updateCover()
            }
            // Same values the page saves when the driver changes them in the player: no change, no event, no loop.
            "captions", "quality", "speed" -> applyPlayback()
            "autoplay" -> applyAutoplay() // the page's switch follows on its next tick; the cookie, on the next load
        }
    }
    // Phone GPS: whether the car is moving, for the audio-only cover (see SpeedWatch).
    private val speed = SpeedWatch(ctx) { updateCover() }

    // Steering-wheel next/previous: tap changes video, hold seeks (spec wheel-hold).
    private val wheelTick = Runnable { wheel.tick() }
    private val wheel: WheelKeys = WheelKeys({ ui.postDelayed(wheelTick, it) }, { ui.removeCallbacks(wheelTick) }) {
        when (it) {
            Wheel.NEXT -> next()
            Wheel.PREVIOUS -> previous()
            Wheel.FORWARD -> js(jsSeekBy(10))
            Wheel.BACK -> js(jsSeekBy(-10))
        }
    }

    // Steering-wheel / car media-card controls land here while this screen is alive.
    private val session = mediaSession(ctx).apply {
        setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(i: Intent): Boolean {
                @Suppress("DEPRECATION") // the typed overload is API 33+
                val k = i.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return super.onMediaButtonEvent(i)
                val down = k.action == android.view.KeyEvent.ACTION_DOWN
                val long = k.flags and android.view.KeyEvent.FLAG_LONG_PRESS != 0
                return wheel.key(down, k.keyCode, k.repeatCount, long) || super.onMediaButtonEvent(i)
            }
            override fun onPlay() { js(JS_PLAY) }
            override fun onPause() { js(JS_PAUSE) }
            override fun onSkipToNext() { next() }
            override fun onSkipToPrevious() { previous() } // same as the side strip's previous
            override fun onSeekTo(pos: Long) { js(jsSeekTo(pos / 1000.0)) }
            override fun onCustomAction(action: String, extras: Bundle?) {
                when (action) {
                    REWIND -> js(jsSeekBy(-10))
                    FORWARD -> js(jsSeekBy(10))
                }
            }
            override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) = open(watchUrl(mediaId))
            override fun onPlayFromSearch(query: String?, extras: Bundle?) {
                if (query.isNullOrBlank()) js(JS_PLAY) else searchToPlay(query, ::open)
            }
        })
    }

    init {
        carLink = this
        ctx.getCarService(AppManager::class.java).setSurfaceCallback(this)
        pendingUrl?.let { pageUrl = it }
        pendingUrl = null
        pageUrl = startUrl(prefs(ctx), pageUrl)
        setPlaying(false)
        listenSpeed()
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                stopSpeed()
                teardown()
                if (carLink === this@YoutubeScreen) carLink = null
                // Session is process-wide (MediaService holds its token): detach, don't release.
                session.setCallback(idleCallback)
                session.setPlaybackState(playbackState(false))
            }
        })
    }

    val hasPlayer get() = webView != null

    // Speed for the audio-only cover, from the phone's GPS while the flag is on. Not the car's speed sensor: Android
    // Auto only hands that to apps holding CAR_SPEED, which a sideloaded app can't get. Location access is asked on
    // the phone (LoginActivity); without it the page just stays.
    // ponytail: GPS runs while the car screen lives; fine in a car on a charger, add a lower-power source if battery shows up
    private fun listenSpeed() {
        if (!flag(carContext, "audioWhileMoving")) return stopSpeed()
        speed.start()
    }

    private fun stopSpeed() {
        speed.stop()
        updateCover()
    }

    // Shows the cover while moving with the flag on; the video keeps playing under it.
    private fun updateCover() {
        val on = speed.moving && flag(carContext, "audioWhileMoving")
        cover?.update(on, meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(), meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))
        placeEnd() // the cover came or went during a countdown
    }

    // Opens [url] in the car; with no player yet it loads pageUrl when the car shows the screen.
    private fun open(url: String) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) return waitForCar(url) // screen gone meanwhile
        stopEnd()
        pageUrl = url
        val wv = webView
        if (wv != null) wv.loadUrl(url) else sharedSession?.setPlaybackState(waitingForCar())
    }

    /** Reloads the car page (after the phone signs in, so it shows the account). */
    fun reload() { webView?.reload() }

    /** Re-applies the saved quality and speed to the current video (after the car settings or the phone change them). */
    fun applyPlayback() {
        js(JS_APPLY_QUALITY)
        js(JS_APPLY_PLAYBACK)
    }

    private fun js(code: String) { webView?.evaluateJavascript(code, null) }

    private val onMusic get() = isMusicUrl(pageUrl)
    private fun next() = js(if (onMusic) MUSIC_NEXT else JS_NEXT)
    private fun previous() = js(if (onMusic) MUSIC_PREVIOUS else previousJs(hasPrevious))

    // Song and position from YouTube Music's page, every 500 ms (MUSIC_JS). An ad has no lyrics: its own page shows.
    private fun setSong(id: String, title: String, artist: String, art: String, ms: Long, duration: Long, ad: Boolean) {
        if (!onMusic) return
        if (!ad) {
            setTime(id, (ms / 1000).toInt(), (duration / 1000).toInt(), 1f)
            setMeta(title, artist, art)
            val key = "$id|${duration / 1000}"
            if (key != songKey && duration > 0) {
                songKey = key
                pageUrl = musicUrl(id) // its page's address often stays the home one: a rebuilt car screen opens the song
                song = title to artist
                songMs = duration
                lyrics?.song(title, artist)
                words?.takeIf { it.first == id }?.let { showWords(id, it.second) } // they came before the length did
                thread {
                    val bmp = runCatching { URL(art).openStream().use(BitmapFactory::decodeStream) }.getOrNull()
                    carContext.mainExecutor.execute { if (songKey == key) lyrics?.art(bmp) }
                }
            }
            lyrics?.position(ms, playing)
        }
        lyrics?.show(lyricsOn && !ad && songKey.isNotEmpty())
    }

    // YouTube Music's own lyrics (MUSIC_LYRICS). Without times, LRCLIB may have them, if the driver allowed that service.
    private fun showWords(id: String, own: List<LyricLine>) {
        words = id to own
        if (!songKey.startsWith("$id|")) return
        val key = songKey
        if (isTimed(own) || !flag(carContext, "lyricsLrclib")) return lyrics?.lyrics(own) ?: Unit
        val (title, artist) = song
        thread {
            val timed = lrclibLyrics(title, artist, (songMs / 1000).toInt())
            carContext.mainExecutor.execute { if (songKey == key) lyrics?.lyrics(timed.ifEmpty { own }) }
        }
    }

    private fun toggleMap() {
        showMap(!mapOn)
        prefs(carContext).edit().putBoolean("mapSplit", mapOn).apply()
        if (mapOn && !hasLocation(carContext)) runCatching {
            carContext.requestPermissions(listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) { granted, _ ->
                if (granted.isNotEmpty()) map?.start()
                else CarToast.makeText(carContext, R.string.map_no_location, CarToast.LENGTH_LONG).show()
            }
        }
    }

    // From the car's button and, through the saved setting, from the phone (MapRemoteActivity).
    private fun showMap(on: Boolean) {
        if (on == mapOn) return
        mapOn = on
        mapTouch = on
        fitToArea()
    }

    /** The map, for the phone remote; null while it isn't showing. */
    internal val shownMap get() = map?.takeIf { it.shown }

    /** Opens the route the phone sent (see sendPlace), if this screen is drawing. */
    fun takePlace() {
        if (root == null) return
        showMap(true)
        val m = map ?: return // too narrow for a map now: kept for when there is room
        pendingPlace?.let { pendingPlace = null; m.directions(it) }
    }

    // The map is made on first use, and kept while hidden so its route stays.
    private fun openMap(frame: FrameLayout): MapPane = map ?: MapPane(frame.context) {
        screenManager.push(SearchScreen(carContext, "recentPlaces") { map?.directions(it) })
    }.also {
        map = it
        frame.addView(it.view, 0)
        it.start(pendingPlace?.let { p -> pendingPlace = null; if (p.startsWith("https://")) p else directionsUrl(p) })
    }

    private fun setPlaying(p: Boolean) {
        // On screen: the surface is drawn, no audio cover over it, and no list (settings, search) pushed on top.
        val visible = display?.surface != null && cover?.shown != true && screenManager.top === this
        if (p) stopEnd() // playing again: no countdown back to the start page
        if (p && takeGestureHint(prefs(carContext), onWatch, visible, hintShown)) {
            hintShown = true
            hint?.show()
        }
        playing = p
        // Stopped: the whole set comes back (pinned, spec video-title); playing: the wait to collapse starts over.
        if (!p && collapsed) { collapsed = false; fitToArea() }
        armCollapse()
        published = SystemClock.elapsedRealtime()
        session.setPlaybackState(playbackState(p, positionMs, rate))
        invalidate()
        dropVideoIfGone()
    }

    private fun setNeighbors(prev: Boolean, next: Boolean) {
        if (prev == hasPrevious && next == hasNext) return
        hasPrevious = prev
        hasNext = next
        invalidate() // the side strip shows next only when there is one
    }

    // The phone's autoplay setting into YouTube's PREF cookie before the page loads (spec autoplay-setting): YouTube's
    // switch is hidden in the fullscreen player and missing from some pages, and the page reads the cookie as it starts.
    private fun applyAutoplay() {
        val cm = CookieManager.getInstance()
        val pref = cm.getCookie("https://m.youtube.com").orEmpty().split("; ").firstOrNull { it.startsWith("PREF=") }?.substring(5)
        cm.setCookie(
            "https://m.youtube.com",
            "PREF=${prefWithAutoplay(pref, flag(carContext, "autoplay"))}; Domain=.youtube.com; Path=/; Max-Age=63072000; Secure",
        )
    }

    private fun setEnded(ended: Boolean, an: Int, video: String) {
        // A download stops on its last frame: no next video, no countdown home (DL-21).
        val e = ended && !isOfflineUrl(pageUrl)
        autonav = autonavState(an, flag(carContext, "autoplay"))
        endedAt = if (!e) 0L else endedAt.takeIf { it > 0 } ?: SystemClock.uptimeMillis()
        // Autoplay outside a playlist: start YouTube's pick now instead of after its ~10 s wait. If nothing starts,
        // the countdown below still goes home.
        if (earlyNextDue(e, autonav, pageUrl, nextSent, video)) {
            nextSent = true
            js(JS_NEXT)
        }
        if (!e) nextSent = false
        val due = flag(carContext, "fullscreen") && endCountdownDue(e, autonav, SystemClock.uptimeMillis() - endedAt)
        // Only while the video screen is in front and drawn: a countdown nobody sees must not change the page. The page
        // keeps reporting the end, so it starts once the driver is back; leaving cancels a running one.
        val seen = screenManager.top === this && display?.surface != null
        if (!e || !seen) stopEnd() else if (due && !endCounting) startEnd()
    }

    // 5 s with the bar emptying, then the chosen start page (goHome); a tap goes at once (onClick).
    private fun startEnd() {
        val panel = end ?: return
        endCounting = true
        panel.setText(carContext.getString(R.string.going_home, carContext.getString(homeLabel(prefs(carContext)))))
        placeEnd()
        panel.show()
        ui.removeCallbacks(goHome)
        ui.postDelayed(goHome, 5000)
    }

    // The video plays again or the page left it: no countdown.
    private fun stopEnd() {
        if (!endCounting) return
        endCounting = false
        ui.removeCallbacks(goHome)
        end?.hide()
        placeEnd() // the cover gets its art back
    }

    // Countdown over the audio-only cover: at the bottom, with the cover's art hidden so its title and line move up and
    // stay clear of the panel even at 800x480; without the cover, centered. Re-run when the cover shows or hides.
    private fun placeEnd() {
        val overCover = endCounting && cover?.shown == true
        cover?.hideArt(overCover)
        end?.place(overCover)
    }

    // Off a video page with nothing playing (Início, search): no video is left in the car, so the phone bar and the
    // media card stop showing the last one and its progress.
    private fun dropVideoIfGone() {
        if (metaKey.isEmpty() || playToggleShown(pageUrl, playing)) return
        meta = null
        metaKey = ""
        durationMs = 0L
        positionMs = PlaybackState.PLAYBACK_POSITION_UNKNOWN
        session.setMetadata(null)
        session.setPlaybackState(playbackState(false))
        updateCover()
    }

    // Position and duration of the URL's video, from the page every 500 ms. No invalidate(): the template doesn't show them.
    private fun setTime(id: String, seconds: Int, duration: Int, playbackRate: Float) {
        resumeAt = id to seconds
        // A download deleted while it plays (phone or car): back to the start page (DL-36).
        val offline = isOfflineUrl(pageUrl)
        if (offline && !downloadFile(carContext, id).exists()) return goHome.run()
        // No SponsorBlock lookup for a download: it plays with no network (DL-22).
        if (flag(carContext, "sponsorBlock") && !offline && !onMusic) sponsors.onTime(id, seconds)
        // Readers extrapolate from the last published state, so republish only when that drifts (seek, rate change,
        // stall), not every 500 ms.
        val now = SystemClock.elapsedRealtime()
        val expected = positionMs + if (playing) ((now - published) * rate).toLong() else 0L
        positionMs = seconds * 1000L
        if (playbackRate != rate || kotlin.math.abs(positionMs - expected) > 1500) {
            rate = playbackRate
            published = now
            session.setPlaybackState(playbackState(playing, positionMs, rate))
        } else {
            positionMs = expected // keep the published baseline
        }
        val ms = duration * 1000L
        if (ms > 0 && ms != durationMs) {
            durationMs = ms
            meta?.let { session.setMetadata(MediaMetadata.Builder(it).putLong(MediaMetadata.METADATA_KEY_DURATION, ms).build()) }
        }
    }

    // SponsorBlock jumps (see SponsorSkip), with a toast for each.
    private val sponsors = SponsorSkip(ctx.mainExecutor) { end ->
        js(jsSeekTo(end))
        CarToast.makeText(carContext, R.string.sponsor_skipped, CarToast.LENGTH_SHORT).show()
    }

    private fun setMeta(title: String, artist: String, art: String) {
        val key = "$title|$artist|$art"
        if (key == metaKey) return
        metaKey = key
        durationMs = 0L // the next time report brings the new video's duration
        fun publish(bmp: Bitmap?) {
            if (metaKey != key || !lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) return
            meta = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .apply { bmp?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
                .apply { if (durationMs > 0) putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs) }
                .build()
            session.setMetadata(meta)
            updateCover()
        }
        publish(null)
        if (!art.startsWith("https://")) return
        // A download's card shows its stored thumbnail, read from the device (DL-20, DL-22).
        val stored = videoIdFromUrl(pageUrl)?.takeIf { isOfflineUrl(pageUrl) }?.let { downloadFile(carContext, it, "jpg") }
        thread {
            val bmp = runCatching {
                val full = stored?.inputStream()?.use(BitmapFactory::decodeStream) ?: URL(art).openStream().use(BitmapFactory::decodeStream)
                // Metadata crosses Binder (~1 MB limit), so cap the artwork size.
                val (w, h) = artSize(full.width, full.height)
                if (w != full.width || h != full.height) Bitmap.createScaledBitmap(full, w, h, true) else full
            }.getOrNull()
            carContext.mainExecutor.execute { publish(bmp) }
        }
    }

    private fun icon(id: Int) = CarIcon.Builder(IconCompat.createWithResource(carContext, id)).build()

    // A page picked in Go to: open it and come back to the car screen over settings and the menu.
    private fun goTo(url: String) {
        pageUrl = url
        webView?.loadUrl(url)
        screenManager.popToRoot()
    }

    // Whether the side strip last built was a video's (with previous/next): a page change that flips it rebuilds.
    private var stripWatch = false
    // Whether it was a video's inside a list (with the playlist button, spec playlist-button).
    private var stripList = false

    // One action of the side strip (see mapStrip).
    private fun mapAction(key: String): Action = when (key) {
        // Previous video in YouTube's queue, or the start of this one when there is none (spec prev-next).
        "previous" -> Action.Builder().setIcon(icon(R.drawable.ic_skip_previous))
            .setOnClickListener { previous() }.build()
        "next" -> Action.Builder().setIcon(icon(R.drawable.ic_skip_next)).setOnClickListener { next() }.build()
        "map" -> Action.Builder().setIcon(icon(R.drawable.ic_map)).setOnClickListener { toggleMap() }.build()
        "lyrics" -> Action.Builder().setIcon(icon(R.drawable.ic_lyrics)).setOnClickListener {
            lyricsOn = !(lyrics?.shown ?: false)
            lyrics?.show(lyricsOn && songKey.isNotEmpty())
        }.build()
        // The list's videos, as the settings row "Vídeos da playlist" opens them (spec playlist-button).
        "playlist" -> Action.Builder().setIcon(icon(R.drawable.ic_video_library)).setOnClickListener {
            stopEnd() // a list over the video: the countdown would run unseen
            openPlaylist()
        }.build()
        // Go to (Início, Inscrições, Histórico, Playlists) while browsing, one tap from the page.
        "goto" -> Action.Builder().setIcon(icon(R.drawable.ic_video_library))
            .setOnClickListener { screenManager.push(HomeMenuScreen(carContext, ::goTo)) }.build()
        else -> Action.Builder()
            .setIcon(icon(R.drawable.ic_settings))
            .setOnClickListener {
                stopEnd() // a list over the video: the countdown would run unseen
                val wv = webView ?: return@setOnClickListener openSettings(emptyList())
                wv.evaluateJavascript(JS_AUDIO_TRACKS) { r ->
                    val a = runCatching { org.json.JSONArray(r) }.getOrNull()
                    openSettings(if (a == null) emptyList() else List(a.length(), a::getString))
                }
            }
            .build()
    }

    // The list the video plays in, read from the page at the tap (spec playlist-view, PLV-11). A pick opens its page
    // and goes back to the video; the playing video only goes back.
    private fun openPlaylist() {
        val limit = carContext.getCarService(androidx.car.app.constraints.ConstraintManager::class.java)
            .getContentLimit(androidx.car.app.constraints.ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        val wv = webView ?: return screenManager.push(PlaylistScreen(carContext, null, limit) {})
        wv.evaluateJavascript(JS_PLAYLIST) { r ->
            screenManager.push(PlaylistScreen(carContext, parsePlaylistPanel(r, videoIdFromUrl(pageUrl)), limit) { url ->
                if (url == null) screenManager.popToRoot() else goTo(url)
            })
        }
    }

    private fun openSettings(tracks: List<String>) {
        screenManager.push(SettingsScreen(carContext, onGo = ::goTo, tracks = tracks, onTrack = { js(jsSetAudioTrack(it)) }, pageUrl = pageUrl,
            onPlaylist = ::openPlaylist) {
            // Flags are read live by the page; zoom, quality, speed and captions need a push.
            webView?.settings?.textZoom = choice(carContext, TEXT_ZOOM).toInt()
            applyPlayback()
            listenSpeed() // the audio flag may have just been turned on
            updateCover()
            showNav() // on-screen navigation may have just been turned on or off
            invalidate()
        })
    }

    // Strips pinned while the video is stopped (spec video-title): rebuilt on every play/pause through setPlaying.
    private var pin = false

    private fun ActionStrip.Builder.add(a: Action) =
        addAction(if (pin) Action.Builder(a).setFlags(Action.FLAG_IS_PERSISTENT).build() else a)

    // Collapsed controls (see collapses): a single pause instead of the whole set; a tap brings the set back.
    private var collapsed = false
    private val collapse = Runnable {
        val (_, h) = displaySize ?: return@Runnable
        if (collapsed || !collapses(playing, onWatch, bottomBar(h, widest), areaMoved)) return@Runnable
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) return@Runnable
        collapsed = true
        fitToArea() // title and progress bar leave with the buttons
        invalidate()
    }

    // (Re)starts the wait before collapsing: on every touch, play and page change.
    private fun armCollapse() {
        ui.removeCallbacks(collapse)
        if (playing && onWatch) ui.postDelayed(collapse, COLLAPSE_AFTER_MS)
    }

    // The whole set of buttons again; true if they were collapsed.
    private fun expand(): Boolean {
        if (!collapsed) return false
        collapsed = false
        fitToArea()
        invalidate()
        return true
    }

    override fun onGetTemplate(): androidx.car.app.model.Template {
        stripsShown()
        val pinned = stripsPinned(onWatch, playing, carContext.carAppApiLevel)
        if (pinned != pin) { pin = pinned; fitToArea() }
        if (collapsed && playing && onWatch) {
            toggleShown = true
            stripWatch = onWatch
            stripList = playlistRowShown(pageUrl)
            // The top strip must keep one action, so the pause stays there alone. A pause in the bottom (map) strip
            // would leave an empty circle at the top: the host draws the button's background even for a blank icon.
            return NavigationTemplate.Builder()
                .setActionStrip(ActionStrip.Builder().addAction(
                    Action.Builder().setIcon(icon(R.drawable.ic_pause)).setOnClickListener { js(JS_TOGGLE) }.build()
                ).build())
                .build()
        }
        return NavigationTemplate.Builder()
        .setActionStrip(
            ActionStrip.Builder()
                .add(Action.Builder().setIcon(icon(R.drawable.ic_arrow_back)).setOnClickListener {
                    stopEnd() // leaving the video: no countdown landing over the page gone back to
                    exitFullscreen?.onCustomViewHidden() ?: webView?.goBack()
                }.build())
                // The configured start page, the same place the end-of-video countdown goes (spec critique-fixes).
                .add(Action.Builder().setIcon(icon(R.drawable.ic_home)).setOnClickListener {
                    stopEnd()
                    pageUrl = choice(carContext, HOME_PAGE)
                    webView?.loadUrl(pageUrl)
                }.build())
                .apply {
                    toggleShown = playToggleShown(pageUrl, playing)
                    if (toggleShown)
                        add(Action.Builder().setIcon(icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow)).setOnClickListener { js(JS_TOGGLE) }.build())
                }
                .add(Action.Builder().setIcon(icon(R.drawable.ic_search)).setOnClickListener {
                    stopEnd()
                    screenManager.push(SearchScreen(carContext) { query ->
                        pageUrl = if (onMusic) musicSearchUrl(query) else searchUrl(query)
                        if (onMusic) { lyricsOn = false; lyrics?.show(false) } // the results are under it
                        webView?.loadUrl(pageUrl)
                    })
                }.build())
                .build()
        )
        .setMapActionStrip(
            ActionStrip.Builder().apply {
                stripWatch = onWatch
                stripList = playlistRowShown(pageUrl)
                for (key in mapStrip(onWatch, hasNext, stripList, onMusic)) add(mapAction(key))
            }.build()
        )
        .build()
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        val surface = container.surface ?: return
        val size = listOf(container.width, container.height, container.dpi)
        // Same size: reattach to the live display, page and playback untouched.
        // Different size: Presentation dismisses itself on metric changes, so rebuild (reloads pageUrl).
        if (display != null && size == displaySize) {
            display?.surface = surface
            return
        }
        teardown()
        val dm = carContext.getSystemService(DisplayManager::class.java)
        val vd = dm.createVirtualDisplay("youtube", container.width, container.height, container.dpi, surface, 0)
        display = vd
        displaySize = size
        // Explicit dark theme without an action bar (AppTheme has one, a black band over the page): the WebView asks
        // YouTube for dark mode whatever the phone or the car day/night mode is.
        presentation = Presentation(carContext, vd.display, android.R.style.Theme_DeviceDefault_NoActionBar).apply {
            val frame = FrameLayout(context)
            val offline = offlineView(context, car = true)
            val wv = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                // Bigger text and tap targets for a touchscreen at arm's length.
                settings.textZoom = choice(carContext, TEXT_ZOOM).toInt()
                addJavascriptInterface(object {
                    @JavascriptInterface
                    fun playing(p: Boolean) = carContext.mainExecutor.execute { setPlaying(p) }

                    @JavascriptInterface
                    fun quality() = choice(carContext, QUALITY)

                    @JavascriptInterface
                    fun speed() = choice(carContext, SPEED)

                    @JavascriptInterface
                    fun saveQuality(q: String) = setChoice(carContext, QUALITY, q)

                    @JavascriptInterface
                    fun saveSpeed(r: String) = setChoice(carContext, SPEED, r)

                    @JavascriptInterface
                    fun time(id: String, t: Int, dur: Int, rate: Float) = carContext.mainExecutor.execute { setTime(id, t, dur, rate) }

                    @JavascriptInterface
                    fun flag(key: String) = flag(carContext, key)

                    @JavascriptInterface
                    fun words(id: String, json: String) = carContext.mainExecutor.execute { showWords(id, pageLyrics(json)) }

                    @JavascriptInterface
                    fun song(id: String, title: String, artist: String, art: String, ms: Double, duration: Double, ad: Boolean) =
                        carContext.mainExecutor.execute { setSong(id, title, artist, art, ms.toLong(), duration.toLong(), ad) }

                    @JavascriptInterface
                    fun aspect() = if (mapOn) "contain" else choice(carContext, ASPECT) // half a screen would crop too much

                    @JavascriptInterface
                    fun neighbors(prev: Boolean, next: Boolean) = carContext.mainExecutor.execute { setNeighbors(prev, next) }

                    @JavascriptInterface
                    fun ended(e: Boolean, autonav: Int, video: String) = carContext.mainExecutor.execute { setEnded(e, autonav, video) }

                    @JavascriptInterface
                    fun meta(title: String, artist: String, art: String) =
                        carContext.mainExecutor.execute { setMeta(title, artist, art) }
                }, "yta")
                webViewClient = object : OfflineRetry(carContext, offline) {
                    override fun onLoaded(view: WebView) {
                        view.evaluateJavascript(if (isMusicUrl(view.url)) MUSIC_JS else PAGE_JS, null)
                        fitToArea() // tells the new page where the strips are
                    }

                    // A download's page and file, answered from the device (see OfflinePage.kt); everything else goes on.
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val url = request.url.toString()
                        if (!url.startsWith("https://m.youtube.com/")) return null
                        // The WebView asks for the site's icon too: a download's page asks the network nothing (DL-22).
                        if (url == "https://m.youtube.com/favicon.ico" && isOfflineUrl(pageUrl))
                            return WebResourceResponse("image/x-icon", null, 404, "Not Found", emptyMap(), ByteArray(0).inputStream())
                        val range = request.requestHeaders.entries.firstOrNull { it.key.equals("Range", true) }?.value
                        val r = offlineResponse(url, range, { offlineHtml }, { id ->
                            ready(loadDownloads(carContext)) { downloadFile(carContext, it).exists() }.firstOrNull { it.id == id }
                        }, { downloadFile(carContext, it) }, choice(carContext, HOME_PAGE)) ?: return null
                        return WebResourceResponse(r.mime, "utf-8", r.status, REASONS.getValue(r.status), r.headers, r.body)
                    }

                    // The car has no keyboard for Google's sign-in form: keep the page, point to the phone.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame || !isCarSignIn(request.url.toString())) return false
                        if (screenManager.top !is SignInScreen) screenManager.push(SignInScreen(carContext))
                        return true
                    }

                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                        url ?: return
                        if (isMusicUrl(url) != onMusic) {
                            songKey = ""
                            lyricsOn = true
                            lyrics?.show(false)
                            invalidate() // the side strip has other buttons
                        }
                        pageUrl = url
                        // Another video: the last one's previous/next no longer apply until the page reports this one's.
                        if (videoIdFromUrl(url) != neighborsOf) {
                            neighborsOf = videoIdFromUrl(url)
                            setNeighbors(false, false)
                        }
                        if (playToggleShown(url, playing) != toggleShown || stripStale(url, stripWatch, stripList)) invalidate()
                        // Off a video the whole set comes back; on another one the wait to collapse starts over.
                        if (!isWatchUrl(url)) expand()
                        armCollapse()
                        dropVideoIfGone()
                    }
                }
                client = webViewClient as OfflineRetry // the object above
                webChromeClient = object : WebChromeClient() {
                    private var custom: View? = null

                    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                        custom = view
                        exitFullscreen = callback
                        frame.addView(view, frame.indexOfChild(webView) + 1) // over the page, under the offline screen and the audio cover
                        fitToArea() // the native fullscreen video also stops at a media card
                    }

                    override fun onHideCustomView() {
                        custom?.let(frame::removeView)
                        custom = null
                        exitFullscreen = null
                    }
                }
                // Ads are stripped from the player responses before the page reads them (assets/page_start.js); a
                // WebView without document-start scripts keeps only the skip in PAGE_JS.
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    val start = carContext.assets.open("page_start.js").bufferedReader().use { it.readText() }
                    WebViewCompat.addDocumentStartJavaScript(this, start, setOf("https://m.youtube.com"))
                }
                applyAutoplay()
                loadUrl(withResume(pageUrl, resumeAt))
            }
            webView = wv
            root = frame
            frame.addView(wv)
            // Gesture feedback: over the page, under the offline screen and the audio cover.
            frame.addView(SkipBubble(context, ui).also { skip = it }.view)
            frame.addView(DragPanel(context).also { drag = it }.view)
            frame.addView(GestureHint(context, ui).also { hint = it }.view)
            frame.addView(LyricsPanel(context, ::previous, { js(JS_TOGGLE) }, ::next) { lyricsOn = false; lyrics?.show(false) }.also { lyrics = it }.view)
            frame.addView(offline)
            offlineScreen = offline
            frame.addView(AudioCover(context).also { cover = it }.view)
            frame.addView(NavCard(context).also { nav = it }.view) // over the audio cover too: driving is when it matters
            frame.addView(EndPanel(context).also { end = it }.view) // over the audio cover too: same dead end under it
            onNavChanged = navChanged
            prefs(carContext).registerOnSharedPreferenceChangeListener(navPref)
            showNav()
            updateCover()
            fitToArea()
            setContentView(frame)
            show()
        }
    }

    // Keep the display, WebView and playback alive; only drop the surface we can no longer draw on.
    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        display?.surface = null
        stopEnd() // unseen: it starts again from the next ended report once the screen is back
        if (!flag(carContext, "background")) js(JS_PAUSE)
    }

    private fun teardown() {
        client?.release()
        client = null
        map?.release()
        map = null
        lyrics?.release()
        lyrics = null
        songKey = ""
        webView?.destroy()
        presentation?.dismiss()
        display?.release()
        webView = null
        root = null
        cover = null
        skip?.release()
        ui.removeCallbacks(wheelTick)
        ui.removeCallbacks(endDrag)
        ui.removeCallbacks(lift)
        ui.removeCallbacks(stripsTimeout)
        ui.removeCallbacks(collapse)
        collapsed = false
        dragSeeking = null
        drag = null
        hint?.release()
        hint = null
        ui.removeCallbacks(goHome)
        endCounting = false
        end = null
        if (onNavChanged === navChanged) onNavChanged = null
        prefs(carContext).unregisterOnSharedPreferenceChangeListener(navPref)
        nav = null
        stopFling()
        skip = null
        exitFullscreen = null
        presentation = null
        display = null
        displaySize = null
        widest = null
        areaEverUp = false
        areaMoved = false
        idle = null
    }

    // The part of the surface the strips never cover: the visible area matches it while they are up (stripsShown).
    override fun onStableAreaChanged(stableArea: android.graphics.Rect) {
        stable = stableArea.run { listOf(left, top, right, bottom) }
        fitToArea()
    }

    // Visible area: it shrinks while the action strips show and when a media card sits beside the app.
    // Going back full screen from the split view, the host sends the full area and then repeats the split one,
    // correcting it only when the strips next hide (~10 s). So an area with a card is confirmed once by a template
    // refresh, which makes the host resend the real area; the 2 s window keeps a real card from looping.
    // ponytail: host quirk seen on the DHU; drop the refresh if the host starts sending the right area on its own
    override fun onVisibleAreaChanged(visibleArea: android.graphics.Rect) {
        val before = displaySize?.let { (w, h) -> pageBounds(w, h) }
        val wasHidden = stripsHidden(area, stable)
        val old = area
        area = visibleArea.run { listOf(left, top, right, bottom) }
        if (wasHidden && !stripsHidden(area, stable)) stripsShown()
        if (widest != null && area != old) areaMoved = true // widest: an earlier area of this surface (see teardown)
        if (!insideStable(area, stable)) idle = area
        val (w, h) = displaySize ?: return
        widest = widerArea(widest, area) // after the size: an area from before teardown would be forgotten there
        fitToArea()
        val now = SystemClock.uptimeMillis()
        if (confirmCard(redesign(w, h, widest), before, pageBounds(w, h), noCardBounds(w, h)) && now - confirmAt > 2000) {
            confirmAt = now
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) invalidate()
            }, 500)
        }
    }

    // Sizes every child of the frame (the WebView, the native fullscreen video); tells the page if the strips are up.
    private fun fitToArea() {
        val frame = root ?: return
        val (w, h) = displaySize ?: return
        val byArea = stripsShown(w, h, area, stable, widest)
        areaEverUp = areaEverUp || byArea
        val onRedesign = stripsKept(stripsShownOnRedesign(area, stable, widest, h), bottomBar(h, widest), pin,
            SystemClock.uptimeMillis() - stripsAt < STRIPS_MS)
        val silent = !bottomBar(h, widest) && !areaMoved
        js(stripsJs(if (silent) stripsOnSilent(collapsed, pin) else stripsOn(redesign(w, h, widest), !onRedesign, stripsUp(byArea, pin, areaEverUp, pageBounds(w, h) == noCardBounds(w, h)))))
        val (left, page) = split(w, h)
        if (left != null) openMap(frame).shown = true else map?.shown = false
        nav?.onMap = left != null
        for (i in 0 until frame.childCount) {
            val child = frame.getChildAt(i)
            // The next turn shows on the map, as in Google Maps; without the map, over the video.
            val (l, t, r, b) = if (left != null && (child === map?.view || child === nav?.view)) left else page
            child.layoutParams = FrameLayout.LayoutParams(r - l, b - t).apply {
                leftMargin = l
                topMargin = t
            }
        }
    }

    // The page's bounds now (see webViewBounds), with the thresholds of Android Auto's redesign when it is on.
    // On the redesign the page keeps its area while the strips show (pageArea).
    private fun pageBounds(w: Int, h: Int, a: List<Int>? = pageArea(redesign(w, h, widest), area, stable, idle)) =
        webViewBounds(w, h, a, redesign(w, h, widest))

    // The map's bounds, if it shows, and what is left for the page (pageBounds without the map).
    private fun split(w: Int, h: Int) = splitBounds(pageBounds(w, h), mapOn, choice(carContext, MAP_SIZE).toInt(), choice(carContext, MAP_SIDE) == "right")

    // The page's bounds with no media card: the whole surface, or on the redesign what its app bar leaves.
    private fun noCardBounds(w: Int, h: Int) = if (redesign(w, h, widest)) pageBounds(w, h, widest) else listOf(0, 0, w, h)

    // The page's player, bar and time (see Geometry), read when a gesture lands.
    private fun geometry(then: (Geometry) -> Unit) {
        val wv = webView ?: return
        val (w, h) = displaySize ?: return
        val (l, t) = split(w, h).second
        wv.evaluateJavascript(JS_GEOMETRY) { then(parseGeometry(it, wv.resources.displayMetrics.density, l, t)) }
    }

    private val onWatch get() = isWatchUrl(pageUrl)

    // Double tap (the host's onScale with factor 2): 10 s back on the player's left half, forward on its right half.
    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        touched()
        if (onMap(focusX)) { mapTouch = true; map?.zoom(scaleFactor); return }
        if (scaleFactor != 2f || !onWatch) return // a pinch, or no video: nothing to read
        geometry { g ->
            val skip = doubleTapSkip(onWatch, scaleFactor, focusX, focusY, g.player)
            if (skip == 0) return@geometry
            js(jsSeekBy(skip))
            val (w, h) = displaySize ?: return@geometry
            this.skip?.show(skip, split(w, h).second, area) { carContext.getString(R.string.seek_seconds, it) }
        }
    }

    // Shows, updates or hides the turn card (NavCard) from navFeed, with the badge of the app that sends the route.
    private fun showNav() {
        val card = nav ?: return
        val turn = navToShow(prefs(carContext), navFeed)
        // Who sends the route: the app's own launcher icon, small, on the maneuver icon's corner.
        card.show(turn, turn?.let { runCatching { carContext.packageManager.getApplicationIcon(it.app) }.getOrNull() })
    }

    // Any touch on the car screen: the hint has done its job.
    // A new template or a tap brings the host's strips up; the title follows them for STRIPS_MS (see stripsKept).
    private fun stripsShown() {
        stripsAt = SystemClock.uptimeMillis()
        ui.removeCallbacks(stripsTimeout)
        ui.postDelayed(stripsTimeout, STRIPS_MS)
        fitToArea()
    }

    private fun touched() {
        hint?.dismiss()
        armCollapse()
    }

    // A drag on a video that starts sideways seeks, the WebView's width being the whole video; any other drag scrolls
    // the page. The seek happens once, when the drag ends (endDrag), not on every scroll.
    override fun onScroll(distanceX: Float, distanceY: Float) {
        touched()
        // The host doesn't say where a drag is: it goes to the side tapped last.
        if (mapTouch && map?.shown == true) { map?.drag(distanceX, distanceY); return }
        lyrics?.takeIf { it.shown }?.let { return it.scroll(distanceY) }
        ui.removeCallbacks(endDrag)
        ui.postDelayed(endDrag, 300)
        // distanceX is how far the content would scroll: positive when the finger moves left.
        if (dragSeeking == null) {
            dragSeeking = dragSeeks(onWatch, durationMs, -distanceX, distanceY)
            dragChips = dragScrollsChips(onWatch, distanceX, distanceY)
            dragId = videoIdFromUrl(pageUrl)
            dragStartMs = positionMs.coerceAtLeast(0)
            dragFingerX = 0f
            stopFling() // a new drag stops the fling, as a finger does on a phone
            // positionMs lags up to 500 ms: start from the page's own time as soon as it answers.
            if (dragSeeking == true) geometry { g -> if (dragSeeking == true && g.durationMs > 0) { dragStartMs = g.positionMs; showDrag() } }
        }
        if (dragChips) return js(jsScrollChips((distanceX / (webView?.resources?.displayMetrics?.density ?: 1f)).toInt()))
        if (dragSeeking != true) {
            dragSumX += kotlin.math.abs(distanceX)
            dragSumY += kotlin.math.abs(distanceY)
            dragLastDy = recentDy(dragLastDy, distanceY)
            dragTimes += android.os.SystemClock.uptimeMillis()
            dragDys += distanceY
            if (dragTimes.size > 20) { dragTimes.removeAt(0); dragDys.removeAt(0) }
            ui.removeCallbacks(lift)
            ui.postDelayed(lift, liftDelay(dragTimes))
            if (flinging) stopFling() // the finger paused, the fling began (lift), and it moves on
            webView?.scrollBy(distanceX.toInt(), distanceY.toInt())
            return
        }
        dragFingerX -= distanceX
        showDrag()
    }

    override fun onFling(velocityX: Float, velocityY: Float) {
        if (mapTouch && map?.shown == true || lyrics?.shown == true) return
        ui.removeCallbacks(lift)
        val vy = pageFlingY(dragSeeking, dragChips, dragSumX, dragSumY, dragLastDy, velocityY)
        // The fling is the finger lifting: end the drag now, so the next scroll starts a new one (and stops this fling).
        // A seek keeps its 300 ms: the page's own start time may still be on its way (see onScroll).
        if (dragSeeking != true) {
            ui.removeCallbacks(endDrag)
            endDrag.run()
        }
        startFling(vy)
    }

    // The page's fling at [vy] px/s (positive down the page), 0 for none.
    private fun startFling(vy: Int) {
        val wv = webView ?: return
        if (vy == 0) return
        // No bound here: the WebView stops at the page's ends. Off the home the fling starts at once (pageUrl follows
        // YouTube's own navigation, see doUpdateVisitedHistory).
        if (!isHomeUrl(pageUrl)) {
            fling.fling(0, 0, 0, vy, 0, 0, -1_000_000, 1_000_000)
            wv.postOnAnimation(flingStep)
            return
        }
        // Where the free fling would stop and how long it takes.
        flingProbe.fling(0, 0, 0, vy, 0, 0, -1_000_000, 1_000_000)
        val freePx = flingProbe.finalY
        val ms = flingProbe.duration.coerceAtLeast(250)
        flingProbe.forceFinished(true)
        val seq = ++flingSeq
        flingAsking = true
        // On the home the fling runs to a row instead (rowSnap). The page applies the drag's last scrollBy a frame or two
        // late (on the emulator its scrollY lagged 233 px at the lift), so the rows are read two frames on.
        wv.postOnAnimation {
            wv.postOnAnimation {
                if (seq != flingSeq || webView !== wv) return@postOnAnimation
                wv.evaluateJavascript(JS_ROWS) { json ->
                    if (seq != flingSeq || webView !== wv) return@evaluateJavascript
                    flingAsking = false
                    val snap = rowSnap(json, freePx, wv.resources.displayMetrics.density)
                    if (snap == null) fling.fling(0, 0, 0, vy, 0, 0, -1_000_000, 1_000_000) else fling.startScroll(0, 0, 0, snap, ms)
                    wv.postOnAnimation(flingStep)
                }
            }
        }
    }

    // True from the finger lifting into a fling until the page stops (the home's rows may still be on their way).
    private var flingAsking = false
    private val flinging get() = flingAsking || !fling.isFinished

    private fun stopFling() {
        flingSeq++
        flingAsking = false
        fling.forceFinished(true)
    }

    private fun showDrag() {
        val (w, h) = displaySize ?: return
        val (l, _, r) = split(w, h).second
        dragTargetMs = dragTargetMs(dragStartMs, dragFingerX, (r - l).toFloat(), durationMs)
        drag?.show(dragTargetMs, durationMs, dragStartMs)
    }

    // Called only on hosts with Car API level >= 5. On a video, a tap on YouTube's visible progress bar seeks there
    // (the player ignores a tap with no movement); any other tap goes to the page.
    override fun onClick(x: Float, y: Float) {
        touched()
        stripsShown()
        mapTouch = onMap(x)
        // The map and the song view have their own buttons: a tap there works at once, and brings the strips back too.
        if (mapTouch || lyrics?.shown == true) { if (stripsHidden(area, stable)) invalidate(); return tap(x, y) }
        if (flinging) return stopFling() // a tap during the fling only stops it, as on a phone
        if (endCounting) return goHome.run() // the countdown's tap: go now
        // "Sem conexão" shows "Ver baixados": a tap opens the list, whose videos play with no network.
        if (offlineScreen?.visibility == View.VISIBLE) return screenManager.push(DownloadsScreen(carContext, ::goTo))
        // Collapsed controls: the tap only brings the whole set back, as YouTube's own first tap does.
        if (expand()) return
        // Android Auto 18.3 (redesign or not) never brings hidden strips back on a tap: a new template does, and the tap
        // stops there. An older host shows them itself; the tap still only shows them.
        if (stripsHidden(area, stable)) return invalidate()
        if (!onWatch) return tap(x, y)
        geometry { g ->
            val ms = barTapMs(x, y, g.bar, g.durationMs)
            if (ms == null) tap(x, y) else js(jsSeekTo(ms / 1000.0))
        }
    }

    private fun onMap(x: Float): Boolean {
        val (w, h) = displaySize ?: return false
        return map?.shown == true && split(w, h).first?.let { x >= it[0] && x < it[2] } == true
    }

    private fun tap(x: Float, y: Float) {
        val target = root ?: return
        val t = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(t, t, action, x, y, 0)
            target.dispatchTouchEvent(e)
            e.recycle()
        }
    }
}
