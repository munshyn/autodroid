package com.husny.autodroid

import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import org.json.JSONArray

/** The app's place on the car's screen: the car's buttons around [CarPage]. To Android Auto the page is a map. */
class CarScreen(ctx: CarContext) : Screen(ctx), SurfaceCallback, CarPlayer {
    private val ui = Handler(Looper.getMainLooper())
    private var page: CarPage? = null
    private var area = HostArea(0, 0) // the host's areas come before the surface, or after it

    val hasPage get() = page != null

    /** No list is over the page. */
    internal val front get() = screenManager.top === this
    private val alive get() = lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)

    init {
        Car.session(ctx)
        Car.screen = this
        ctx.getCarService(AppManager::class.java).setSurfaceCallback(this)
        if (!CardPlayer.live && Car.waiting == null) Now.plays(false)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                val song = Now.playing && Links.isMusic(Car.url) && Settings.on(ctx, "background")
                close()
                if (Car.screen === this@CarScreen) Car.screen = null
                if (CardPlayer.live) return
                Now.plays(false)
                if (song) CardPlayer.takeOver()
            }
        })
    }

    private fun close() {
        ui.removeCallbacksAndMessages(null)
        held = false
        page?.end()
        page = null
    }

    // ---- CarPlayer

    override fun open(url: String) {
        if (!alive) return Car.wait(url)
        val page = page ?: return Car.wait(url)
        page.load(url)
        if (!Links.isMusic(url) && !page.seen) comeForward()
    }

    override fun tell(what: String) { page?.tell(what) }

    override fun play() {
        if (!isVideo || watchable) return tell(Page.PLAY)
        held = true
        Car.session?.setPlaybackState(Car.waitingState())
        comeForward()
    }

    fun reload() { page?.reload() }

    /** Asks Android Auto to bring the app to the front. Not every one does: then the media card says what to do. */
    fun comeForward() { runCatching { carContext.startCarApp(Intent().setComponent(ComponentName(carContext, YoutubeCarAppService::class.java))) } }

    // ---- videos are for the whole screen: beside another app or behind one they stop, songs go on

    private var held = false
    private val isVideo get() = Links.isWatch(Car.url) || Links.isSite(Car.url)
    private val watchable get() = page?.run { seen && area.full } ?: false
    private val hold = Runnable { if (Now.playing && isVideo && !watchable) stopVideo() }

    private fun stopVideo() {
        held = true
        tell(Page.PAUSE)
    }

    /** After a change of what is seen. Coming back from the split screen the host first tells of the split once more: only what lasts counts. */
    private fun checkVideo() {
        ui.removeCallbacks(hold)
        if (!isVideo) return
        if (!watchable) { ui.postDelayed(hold, 2000) } else if (held) { held = false; tell(Page.PLAY) }
    }

    internal fun played(on: Boolean) {
        if (on && isVideo && !watchable) if (page?.seen == true) checkVideo() else stopVideo()
        refresh()
    }

    // ---- the surface

    override fun onSurfaceAvailable(c: SurfaceContainer) {
        val surface = c.surface ?: return
        page?.let { p ->
            if (p.width == c.width && p.height == c.height && p.dpi == c.dpi) {
                p.surface(surface)
                return checkVideo()
            }
            close() // a window doesn't outlive a change of its display
        }
        CardPlayer.release() // its song goes on here
        area = area.again(c.width, c.height)
        page = CarPage(carContext, this, c.width, c.height, c.dpi, surface, area).also { it.begin() }
        refresh()
    }

    override fun onSurfaceDestroyed(c: SurfaceContainer) {
        val page = page ?: return
        page.surface(null)
        if (!Now.playing) return
        if (isVideo) stopVideo() else if (!Settings.on(carContext, "background")) tell(Page.PAUSE)
    }

    override fun onStableAreaChanged(r: Rect) {
        area.stable(r.box())
        page?.place()
    }

    private var askedAt = 0L

    override fun onVisibleAreaChanged(r: Rect) {
        val now = SystemClock.uptimeMillis()
        val change = area.visible(r.box(), now)
        val page = page ?: return
        if (change.back) page.buttonsShown() else page.place()
        checkVideo()
        if (!change.ask || now - askedAt < 2000) return
        askedAt = now
        ui.postDelayed({ redraw() }, 500)
    }

    private fun Rect.box() = Box(left, top, right, bottom)

    override fun onScroll(distanceX: Float, distanceY: Float) { page?.scroll(distanceX, distanceY) }
    override fun onFling(velocityX: Float, velocityY: Float) { page?.fling(velocityY) }
    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) { if (scaleFactor == 2f) page?.doubleTap(focusX, focusY) }
    override fun onClick(x: Float, y: Float) { page?.tap(x, y) }

    // ---- the buttons

    /** All that the buttons depend on. */
    private data class Buttons(
        val music: Boolean, val watching: Boolean, val playing: Boolean, val canPlay: Boolean, val next: Boolean, val list: Boolean, val pinned: Boolean, val alone: Boolean,
    )

    private var shown: Buttons? = null

    private fun buttons(): Buttons {
        val url = Car.url
        val music = Links.isMusic(url)
        val photo = Links.isPhoto(url)
        val watching = Links.isWatch(url)
        return Buttons(
            music, watching, Now.playing, Now.playing || !photo && (music || watching) || page?.siteVideo == true, page?.nextIs == true, watching && Links.list(url) != null, pinned, page?.alone == true && Now.playing,
        )
    }

    /** The buttons stay while a video is stopped, on hosts that can do that. */
    internal val pinned get() = carContext.carAppApiLevel >= 4 && !Now.playing && Links.isWatch(Car.url) && !Links.isPhoto(Car.url)

    /** New buttons, if they are others. Not without need: Android Auto shows them all again. */
    internal fun refresh() { if (buttons() != shown) redraw() }
    internal fun redraw() { if (alive) invalidate() }

    override fun onGetTemplate(): Template {
        val b = buttons()
        shown = b
        page?.buttonsShown()
        fun button(icon: Int, act: () -> Unit): Action = Action.Builder().setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).build())
            .setOnClickListener(act).apply { if (b.pinned) setFlags(Action.FLAG_IS_PERSISTENT) }.build()
        fun strip(vararg actions: Action?) = ActionStrip.Builder().apply { actions.forEach { it?.let(::addAction) } }.build()

        val toggle = if (b.canPlay) button(if (b.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow) { tell(Page.TOGGLE) } else null
        // One has to stay at the top: an empty strip isn't allowed, and the one at the side shows a circle even around nothing.
        if (b.alone) return NavigationTemplate.Builder().setActionStrip(strip(toggle)).build()

        val settings = button(R.drawable.ic_settings, ::settings)
        val places = button(R.drawable.ic_video_library) { screenManager.push(PlacesScreen(carContext, ::go)) }
        return NavigationTemplate.Builder()
            .setActionStrip(strip(button(R.drawable.ic_arrow_back) { page?.back() }, button(R.drawable.ic_home) { page?.goHome() }, toggle, button(R.drawable.ic_search, ::search)))
            .setMapActionStrip(when {
                b.music -> strip(places, button(R.drawable.ic_lyrics) { page?.toggleLyrics() }, settings)
                !b.watching -> strip(places, settings)
                else -> strip(
                    button(R.drawable.ic_skip_previous) { tell("previous()") }, if (b.next) button(R.drawable.ic_skip_next) { tell("next()") } else null,
                    if (b.list) button(R.drawable.ic_video_library, ::playlist) else null, settings,
                )
            }).build()
    }

    // ---- lists over the page

    /** Opens [url], picked in one of them. */
    private fun go(url: String) {
        screenManager.popToRoot()
        open(url)
    }

    private fun search() {
        page?.stay()
        val music = Links.isMusic(Car.url)
        screenManager.push(SearchScreen(carContext) { words ->
            if (music) page?.hideLyrics() // the results come under them
            open(Links.search(words, music))
        })
    }

    private fun settings() {
        val page = page ?: return
        page.stay()
        page.ask("tracks()") { json ->
            val tracks = runCatching { JSONArray(json) }.getOrNull()?.let { a -> List(a.length(), a::getString) }.orEmpty()
            screenManager.push(SettingsScreen(carContext, Car.url, tracks, ::go, ::playlist) { tell(Page.track(it)) })
        }
    }

    private fun playlist() {
        val page = page ?: return
        page.stay()
        // What every car shows at least, should this one not tell.
        val rows = runCatching { carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST) }.getOrDefault(6)
        page.ask("list()") { json ->
            screenManager.push(PlaylistScreen(carContext, Playlist.of(json, Links.video(Car.url)), rows) { if (it == null) screenManager.popToRoot() else go(it) })
        }
    }

    internal fun downloads() = screenManager.push(DownloadsScreen(carContext, ::go))
    internal fun signIn() { if (screenManager.top !is SignInScreen) screenManager.push(SignInScreen(carContext)) }
}
