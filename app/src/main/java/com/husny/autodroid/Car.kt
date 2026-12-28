package com.husny.autodroid

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.car.app.connection.CarConnection
import kotlin.concurrent.thread

/** Whatever plays in the car: its screen, or CardPlayer when that is closed. */
internal interface CarPlayer {
    fun open(url: String)
    fun play()
    /** One of the page script's functions, see Page. */
    fun tell(what: String)
}

/** The car, for all of the app: one media session, the connection, and what has to outlive a car screen. Main thread only. */
internal object Car {
    lateinit var app: Context
        private set
    var session: MediaSession? = null
        private set

    /** The car's screen while there is one. */
    var screen: CarScreen? = null
    /** Null until Android Auto has told. */
    var connected: Boolean? = null
    /** The page the car showed last: Android Auto may close our screen and open it again, for the rear camera, say. */
    var url = ""
    /** Asked for while the car could not show it. */
    var waiting: String? = null
    /** Where a video was left: its name and the second. */
    var left: Pair<String, Int>? = null

    /** The phone's trackpad while it is open: a website's text box asks there for its words. */
    var typing: ((what: String, words: String, fill: (String) -> Unit) -> Unit)? = null

    private var watching = false

    /** The session of the app, made at the first use. */
    fun session(ctx: Context): MediaSession = session ?: run {
        app = ctx.applicationContext
        MediaSession(app, "autodroid").also {
            session = it
            it.setCallback(Buttons())
            it.setPlaybackState(playbackState(false))
            it.isActive = true
        }
    }

    val player: CarPlayer get() = screen?.takeIf { it.hasPage } ?: CardPlayer
    /** The app has a player in the car. Its screen may still be there after it was closed, without one. */
    val open get() = screen?.hasPage == true || CardPlayer.live

    /** Whether what is asked for now plays at once: a video needs the car's screen, a song only the car. */
    fun ready(music: Boolean) = screen?.hasPage == true || music && (CardPlayer.live || connected == true)

    /** The app is behind another one in the car, where it can't come forward by itself: somebody taps its media card there. */
    val behind get() = screen?.takeIf { it.hasPage }?.let { !it.seen } ?: CardPlayer.live
    /** The page that comes once the app is seen in the car. */
    val upcoming get() = screen?.later ?: waiting

    /** The song whose video was chosen on the phone while the app was behind. */
    var turning: String? = null

    /** Somebody chose [page]: whatever still waited is out of date. */
    private fun choose(page: String) { waiting = null; turning = null; player.open(page) }

    /** Whether the song's video is on, for the phone's switch; null for a song that has none. */
    fun version(): Boolean? = if (CardPlayer.live) CardPlayer.version() else screen?.music?.version()

    /** The song's video, or the song again. */
    fun turn(video: Boolean) {
        turning = null
        if (CardPlayer.live) { waiting = null; if (video) turning = CardPlayer.song } else screen?.turn(video)
    }

    /** Keeps [page] for the car's screen, and says so on the media card and the phone. */
    fun wait(page: String) {
        waiting = page
        session?.setPlaybackState(waitingState())
    }

    fun waitingState(): PlaybackState = PlaybackState.Builder().setState(PlaybackState.STATE_ERROR, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
        .setErrorMessage(app.getString(if (connected == true) R.string.open_to_watch else R.string.waiting_how)).build()

    /** The page to begin with: the one asked for, else the last one, else the user's start page. */
    fun first(ctx: Context): String {
        url = waiting ?: url.ifEmpty { Settings.pick(ctx, Settings.HOME) }
        waiting = null
        return url
    }

    fun watch(ctx: Context) {
        if (watching) return
        watching = true
        app = ctx.applicationContext // the car may answer before there is a session
        CarConnection(app).type.observeForever { connection(it != CarConnection.CONNECTION_TYPE_NOT_CONNECTED, Settings.on(app, "resumeOnReconnect")) }
    }

    /** For the lab, which has no car: nobody tells whether one is connected. */
    fun pretend() { watching = true; connected = true }

    /** The car came or went. Next time it begins at the start page, unless the user wants to go on where it stopped ([keep]). */
    fun connection(on: Boolean, keep: Boolean) {
        connected = on
        if (on) return Ads.renew(app)
        val stopped = CardPlayer.live
        CardPlayer.release() // nothing plays on the phone itself
        if (session != null) Sound.stop()
        if (keep) {
            if (stopped) session?.setPlaybackState(playbackState(false))
            return
        }
        url = ""
        left = null
        turning = null
        if (session == null) return
        Now.clear()
        if (waiting != null) session?.setPlaybackState(waitingState())
    }

    /** Finds a video for the spoken [words] and opens it, or the results if there is none. */
    private fun find(words: String) {
        thread {
            val page = YouTubeData.first(words)?.let(Links::page) ?: Links.search(words)
            app.mainExecutor.execute { choose(page) }
        }
    }

    /** The buttons of the media card, the steering wheel, the assistant and the phone. */
    private class Buttons : MediaSession.Callback() {
        private val ui = Handler(Looper.getMainLooper())
        private val tick = Runnable { wheel.tick() }
        private val wheel: Wheel = Wheel(
            { ms -> if (ms == null) ui.removeCallbacks(tick) else ui.postDelayed(tick, ms) },
            { way -> if (way > 0) onSkipToNext() else onSkipToPrevious() }, { way -> player.tell(Page.by(way * 10)) },
        )

        override fun onMediaButtonEvent(intent: Intent): Boolean {
            @Suppress("DEPRECATION") val e: KeyEvent? = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            return e != null && wheel.key(e.keyCode, e.action == KeyEvent.ACTION_DOWN, e.repeatCount > 0 || e.isLongPress) || super.onMediaButtonEvent(intent)
        }

        override fun onPlay() = player.play()
        override fun onPause() = player.tell(Page.PAUSE)
        override fun onSkipToNext() = player.tell("next()")
        override fun onSkipToPrevious() = player.tell("previous()")
        override fun onSeekTo(pos: Long) = player.tell(Page.to(pos / 1000.0))
        override fun onCustomAction(action: String, extras: Bundle?) = player.tell(Page.by(if (action == REWIND) -10 else 10))
        override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) = choose(Links.page(mediaId))
        override fun onPlayFromSearch(query: String?, extras: Bundle?) { if (query.isNullOrBlank()) player.play() else find(query) }
    }

    const val REWIND = "rewind"
    const val FORWARD = "forward"
}

/** The session's state, at [ms] with [speed]; what shows it counts on from there. */
internal fun playbackState(playing: Boolean, ms: Long = PlaybackState.PLAYBACK_POSITION_UNKNOWN, speed: Float = 1f): PlaybackState = PlaybackState.Builder().run {
    // Without ACTION_SEEK_TO, though it can: Android Auto would give up its next and previous for it. The 10 s steps are buttons of our own.
    setActions(
        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_PLAY_FROM_SEARCH or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID,
    )
    addCustomAction(Car.REWIND, Car.app.getString(R.string.back_10), R.drawable.ic_rewind)
    addCustomAction(Car.FORWARD, Car.app.getString(R.string.ahead_10), R.drawable.ic_forward)
    setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, ms, speed)
    build()
}
