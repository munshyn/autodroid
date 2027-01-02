package com.husny.autodroid

import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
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
    val seen get() = page?.seen == true
    /** The page while it is a website, for the phone's trackpad. */
    internal val site get() = page?.takeIf { it.onSite }
    /** The page while it is YouTube Music, for the phone's player. */
    internal val music get() = page?.takeIf { it.music }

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
        later?.let { Car.waiting = it } // for the next page
        later = null
        ui.removeCallbacksAndMessages(null)
        held = false
        page?.end()
        page = null
    }

    // ---- CarPlayer

    override fun open(url: String) {
        if (!alive) return Car.wait(url)
        val page = page ?: return Car.wait(url)
        later = null
        // Without a media card there would be nothing to tap: loading the page makes one.
        if (page.seen || Links.isMusic(url) || Now.title.isEmpty()) page.load(url) else later = url
        if (!Links.isMusic(url) && !page.seen) comeForward()
    }

    // ---- chosen on the phone while the app is behind another one: what plays goes on, and the last choice comes once the app is seen

    /** The page that was chosen. */
    internal var later: String? = null
        private set

    /** See [Car.turn]. */
    internal fun turn(video: Boolean) {
        later = null
        if (!video || seen) { music?.turn(video); return }
        Car.turning = Links.video(Car.url)
        comeForward()
    }

    /** The page has the song [id]: its video follows if that was chosen, but not that of another song. */
    internal fun heard(id: String) {
        val song = Car.turning ?: return
        if (song == id && !seen) return
        Car.turning = null
        if (song == id) music?.turn(true)
    }

    private fun come() {
        val page = page ?: return
        val next = later ?: return
        later = null
        held = false
        page.load(next)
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
                come()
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
    override fun onFling(velocityX: Float, velocityY: Float) { page?.fling(velocityX, velocityY) }
    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) { if (scaleFactor == 2f) page?.doubleTap(focusX, focusY) }
    override fun onClick(x: Float, y: Float) { page?.tap(x, y) }

    // ---- the buttons

    /** All that the buttons depend on. */
    private data class Buttons(
        val music: Boolean, val site: Boolean, val song: Boolean, val lyrics: Boolean, val video: Boolean, val toggle: Boolean, val playing: Boolean, val pinned: Boolean, val alone: Boolean,
    )

    private var shown: Buttons? = null

    private fun buttons(): Buttons {
        val url = Car.url
        val music = Links.isMusic(url)
        val offline = Links.isOffline(url)
        val toggle = page?.siteVideo == true || offline && !Links.isPhoto(url)
        return Buttons(
            music, Links.isSite(url), page?.song == true, page?.run { songOpen && !songVideo } == true, Links.isWatch(url) && !offline, toggle, toggle && Now.playing, pinned, page?.alone == true && Now.playing,
        )
    }

    /** The buttons stay while a video is stopped, on hosts that can do that. */
    internal val pinned get() = carContext.carAppApiLevel >= 4 && !Now.playing && (page?.musicVideo == true || Links.isWatch(Car.url)) && !Links.isPhoto(Car.url)

    /** New buttons, if they are others. Not without need: Android Auto shows them all again. */
    internal fun refresh() { if (buttons() != shown) redraw() }
    internal fun redraw() { if (alive) invalidate() }

    override fun onGetTemplate(): Template {
        val b = buttons()
        shown = b
        page?.buttonsShown()
        // What each does, with its place in the row, under which its list opens.
        val row = ArrayList<Pair<Int, (Int) -> Unit>>()
        fun add(icon: Int, act: (Int) -> Unit) { row += icon to act }
        fun menu(icon: Int, items: () -> List<MenuItem>) = add(icon) { n -> page?.menu(n, row.size, items()) }

        val toggle = { if (b.toggle) add(if (b.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow) { tell(Page.TOGGLE) } }
        when {
            // One has to stay: an empty strip isn't allowed.
            b.alone && b.toggle -> toggle()
            b.alone -> menu(R.drawable.m_more, ::more)
            b.site -> {
                add(R.drawable.ic_arrow_back) { page?.back() }
                add(R.drawable.ic_home) { page?.goHome() }
                toggle()
                menu(R.drawable.m_more, ::more)
            }
            else -> {
                menu(R.drawable.m_home, ::homes)
                add(R.drawable.ic_search) { search() }
                toggle()
                if (b.video) add(R.drawable.m_player) { n -> player(n, row.size) }
                if (b.music && b.song) add(if (b.lyrics) R.drawable.ic_music_video else R.drawable.ic_lyrics) { tell("change()") }
                menu(R.drawable.m_more, ::more)
            }
        }
        val strip = ActionStrip.Builder()
        row.forEachIndexed { n, (icon, act) ->
            strip.addAction(Action.Builder().setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).build())
                .setOnClickListener { act(n) }.apply { if (b.pinned) setFlags(Action.FLAG_IS_PERSISTENT) }.build())
        }
        return NavigationTemplate.Builder().setActionStrip(strip.build()).build()
    }

    // ---- the lists under the buttons

    private fun say(id: Int) = carContext.getString(id)

    /** The pages of YouTube or YouTube Music, as their own side menus have them. */
    private fun homes(): List<MenuItem> {
        val music = Links.isMusic(Car.url)
        val pages = if (music) Settings.MUSIC_HOME else Settings.HOME
        val icons = if (music) listOf(R.drawable.ic_home, R.drawable.ic_explore, R.drawable.ic_library) else listOf(R.drawable.ic_home, R.drawable.ic_subscriptions, R.drawable.ic_history, R.drawable.ic_video_library)
        return pages.values.zip(pages.names(carContext)).mapIndexed { n, (url, name) ->
            MenuItem(icons[n], name, on = if (music) page?.tab == n else Car.url.trimEnd('/') == url.trimEnd('/')) { if (music) page?.browse(n) else open(url) }
        }
    }

    private fun more(): List<MenuItem> {
        val music = Links.isMusic(Car.url)
        val store = Settings.store(carContext)
        return listOf(
            MenuItem(R.drawable.ic_play_arrow, say(R.string.youtube), on = !music && !Links.isSite(Car.url)) { open(Settings.pick(store, Settings.HOME)) },
            MenuItem(R.drawable.ic_headphones, say(R.string.youtube_music), on = music) { if (music) page?.browse(0) else open(Settings.pick(store, Settings.MUSIC_HOME)) },
            MenuItem(R.drawable.ic_download, say(R.string.downloads)) { downloads() },
            MenuItem(R.drawable.ic_settings, say(R.string.settings)) { screenManager.push(SettingsScreen(carContext)) },
        )
    }

    /** What a video's own buttons don't have. Its spoken languages, if there are several, are known to the page. */
    private fun player(n: Int, all: Int) {
        val page = page ?: return
        page.ask("tracks()") { json ->
            val tracks = runCatching { JSONArray(json) }.getOrNull()?.let { a -> List(a.length(), a::getString) }.orEmpty()
            val store = Settings.store(carContext)
            val url = Car.url
            fun choice(c: Choice) = MenuItem(Settings.icon(c.key), say(if (c === Settings.QUALITY) R.string.quality_short else c.title), c.name(carContext, Settings.pick(store, c)).substringBefore(" (")) { screenManager.push(PickScreen(carContext, c)) }
            page.menu(n, all, listOfNotNull(
                if (Links.list(url) != null) MenuItem(R.drawable.ic_video_library, say(R.string.playlist)) { playlist() } else null,
                choice(Settings.QUALITY), choice(Settings.SPEED),
                Settings.on(store, "captions").let { on -> MenuItem(R.drawable.ic_closed_caption, say(R.string.captions), say(if (on) R.string.setting_on else R.string.setting_off)) { Settings.set(carContext, "captions", !on) } },
                if (tracks.isEmpty()) null else MenuItem(R.drawable.ic_headphones, say(R.string.audio_track)) {
                    screenManager.push(PickScreen(carContext, say(R.string.audio_track), tracks, 0) { tell(Page.track(tracks[it])) })
                },
                MenuItem(R.drawable.ic_download, say(R.string.download)) { CarToast.makeText(carContext, Shelf.ask(carContext, Links.video(url)).text, CarToast.LENGTH_LONG).show() },
            ))
        }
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
        screenManager.push(SearchScreen(carContext) { words -> page?.takeIf { music }?.searchMusic(words) ?: open(Links.search(words, music)) })
    }

    /** The car's keyboard for a text box of the page. */
    internal fun type(what: String, words: String, fill: (String) -> Unit) = screenManager.push(TypeScreen(carContext, what, words, fill))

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
    /** [why]: YouTube's own words, if it is YouTube that wants it. */
    internal fun signIn(why: String = "") { if (screenManager.top !is SignInScreen) screenManager.push(SignInScreen(carContext, why)) }
}
