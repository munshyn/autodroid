package dev.begati.youtubeauto

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.webkit.WebView
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.connection.CarConnection
import androidx.car.app.validation.HostValidator
import kotlin.concurrent.thread

class YoutubeCarAppService : CarAppService() {
    // ponytail: accepts any host, fine for a sideloaded personal app; restrict to Google's hosts if ever published
    override fun createHostValidator() = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreate() {
        super.onCreate()
        if (!watchingConnection) CarConnection(applicationContext).type.observeForever { onCarConnection(it, flag(applicationContext, "resumeOnReconnect")) }
        watchingConnection = true
    }

    // Android Auto opening a car session: the same notification as the media card's (spec install-check, INST-07).
    override fun onCreateSession() = object : Session() {
        init { if (notifyOnSession(applicationContext.installWarningNow())) applicationContext.notifyWrongInstall() }

        override fun onCreateScreen(intent: Intent): Screen = YoutubeScreen(carContext)
    }
}

// One MediaSession per process: the car screen drives it, MediaService exposes it to Android Auto's
// media UI (now-playing card, wheel keys, browse list). Main thread only, all callers run there.
internal var sharedSession: MediaSession? = null

// Last page shown in the car, SPA navigations included. Process-wide so it also survives the car
// screen being recreated (e.g. a host that ends the session while the reverse camera is up).
internal var pageUrl = ""

// Android Auto disconnected: the next car screen opens on the home page, not the last video (spec reconnect-home),
// unless the driver turned on [resume] (spec reconnect-resume). A car screen recreated while still connected
// (reverse camera) keeps both.
internal fun onCarConnection(type: Int, resume: Boolean = false) {
    if (type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED || resume) return
    pageUrl = ""
    resumeAt = null
    // No video is left, so the car's media card and the phone bar stop offering the last one. A video asked for
    // with no car screen (pendingUrl) still opens on the next screen, so the phone bar keeps its message.
    sharedSession?.setMetadata(null)
    sharedSession?.setPlaybackState(if (pendingUrl != null) waitingForCar() else playbackState(false))
}

// One connection observer per process: the car service is created again on every connection.
private var watchingConnection = false

// Video picked from the car's media list while the navigation screen was closed; it opens it on start.
internal var pendingUrl: String? = null

// Last watch position reported by the page (videoId to seconds); process-wide like pageUrl.
internal var resumeAt: Pair<String, Int>? = null

// The live car screen, for what the phone remote controls beyond the media session; null while there's none.
internal var carLink: YoutubeScreen? = null

// Next aspect (phone remote), saved; returns its label. The page picks it up on its next poll.
internal fun cycleAspect(ctx: Context) = ctx.label(ASPECT, nextAspect(prefs(ctx)))

/** [url] with `t=` set to the saved position when it is a watch page of that same video, else [url]. */
internal fun withResume(url: String, at: Pair<String, Int>?): String {
    if (at == null || at.second < 5) return url
    val id = Regex("[?&]v=([^&#]+)").find(url)?.groupValues?.get(1)
    if (id != at.first || !url.contains("/watch?")) return url
    return url.replace(Regex("&t=[^&#]*"), "") + "&t=${at.second}s"
}

/**
 * WebView bounds (left, top, right, bottom) on a [w] x [h] surface, from the host's visible area.
 * A side the host insets by a third of the surface or less (its margin, the auto-hiding action strips) is
 * covered, so the buttons float over the page; a deeper inset is a media card beside the app, and the page
 * stops at it. No area yet: the whole surface.
 * On Android Auto's [redesign] (spec aa-redesign) its app bar floats over the surface and the page stays out of it: an
 * inset over h/10 at the bottom or w/20 on the left is the bar, and a right inset over w/4 is a media card (420 of 1280
 * on the DHU 1280x720; the strips inset 92 at most).
 */
// ponytail: one-third threshold from DHU measures (strips inset 88 of 400/800, the card 336 of 800); retune per host if a card gets covered
internal fun webViewBounds(w: Int, h: Int, area: List<Int>?, redesign: Boolean = false): List<Int> {
    val full = listOf(0, 0, w, h)
    val (l, t, r, b) = area ?: return full
    val bounds = listOf(
        if (l > if (redesign) w / 20 else w / 3) l.coerceAtMost(w) else 0,
        if (t > h / 3) t.coerceAtMost(h) else 0,
        if (w - r > if (redesign) w / 4 else w / 3) r.coerceAtLeast(0) else w,
        if (h - b > if (redesign) h / 10 else h / 3) b.coerceAtLeast(0) else h,
    )
    // An empty, inverted or stale rect (from before a surface resize) leaves nothing: show the whole page instead.
    return if (bounds[0] < bounds[2] && bounds[1] < bounds[3]) bounds else full
}

// Watch page the car opens for a media id (from the phone, the media list or a short): "<video>" or, for a video
// of a playlist in the media list, "<video>@<playlist>", opened in that playlist so YouTube plays its next item
// (spec next-video). An invalid playlist id opens the video alone. A download ("dl:<video>") opens its local page.
internal fun watchUrl(mediaId: String): String {
    // A download from the media list's Baixados: its local page (spec offline-download).
    mediaId.removePrefix(DL_PREFIX).takeIf { mediaId.startsWith(DL_PREFIX) && isVideoId(it) }?.let { return offlineUrl(it) }
    mediaId.removePrefix(MUSIC_PREFIX).takeIf { mediaId.startsWith(MUSIC_PREFIX) && isVideoId(it) }?.let { return musicUrl(it) }
    val videoId = mediaId.substringBefore('@')
    val list = mediaId.substringAfter('@', "").takeIf { PLAYLIST_ID.matches(it) }
    return "https://m.youtube.com/watch?v=" + java.net.URLEncoder.encode(videoId, "UTF-8") + (list?.let { "&list=$it" } ?: "")
}

// Callback while no car screen is alive: the WebView (the actual player) only exists in that screen.
internal val idleCallback = object : MediaSession.Callback() {
    override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) = waitForCar(watchUrl(mediaId))
    override fun onPlayFromSearch(query: String?, extras: Bundle?) = searchToPlay(query, ::waitForCar)
}

internal fun waitForCar(url: String) {
    pendingUrl = url
    sharedSession?.setPlaybackState(waitingForCar())
}

// Search results page the car opens for [query].
internal fun searchUrl(query: String) = "https://m.youtube.com/results?search_query=" + java.net.URLEncoder.encode(query, "UTF-8")

/**
 * Voice ("Ok Google, play X on Autodroid"): looks up [query] and calls [open] on the main thread with the first
 * result's watch page, or the results page when the lookup finds nothing or fails. A blank query does nothing.
 */
internal fun searchToPlay(query: String?, open: (String) -> Unit) {
    if (query.isNullOrBlank()) return
    thread {
        val id = runCatching {
            parseFeed(fetchHtml("https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode(query, "UTF-8"))).firstOrNull()?.id
        }.getOrNull()
        android.os.Handler(android.os.Looper.getMainLooper()).post { open(id?.let(::watchUrl) ?: searchUrl(query)) }
    }
}

// Set by mediaSession(), which runs before anything can ask for waitingForCar().
private lateinit var appContext: Context

// Session state while a video waits for the car screen to be opened; the phone bar shows its message.
// Built per call so the message follows a language change.
internal fun waitingForCar() = PlaybackState.Builder()
    .setState(PlaybackState.STATE_ERROR, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
    .setErrorMessage(appContext.getString(R.string.open_car_to_play))
    .build()

// The car player exists, so the car app is open or playing in the background. Android Auto keeps the car service
// and its screen alive after the app is closed, so a screen alone doesn't mean that.
internal fun carPlaying() = carLink?.hasPlayer == true

internal fun mediaSession(ctx: Context) = sharedSession
    ?: MediaSession(ctx.applicationContext.also { appContext = it }, "yt-auto").also {
        it.setCallback(idleCallback)
        it.setPlaybackState(playbackState(false))
        it.isActive = true
        sharedSession = it
    }

// Custom actions of the session: 10 s back and forward.
internal const val REWIND = "rewind"
internal const val FORWARD = "forward"

// [positionMs] is extrapolated by readers (car media card, phone bar) while playing, so a report every 500 ms is enough.
internal fun playbackState(playing: Boolean, positionMs: Long = PlaybackState.PLAYBACK_POSITION_UNKNOWN, rate: Float = 1f): PlaybackState =
    PlaybackState.Builder()
        .setActions(
            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH
            // No ACTION_SEEK_TO: with it Android Auto swaps previous/next for -10/+10 s on its media card (session
            // extras don't stop it). onSeekTo still runs for the phone bar, which calls seekTo directly.
            // -10/+10 s come as custom actions instead, beside previous/next.
        )
        .addCustomAction(PlaybackState.CustomAction.Builder(REWIND, appContext.getString(R.string.rewind_10), R.drawable.ic_rewind).build())
        .addCustomAction(PlaybackState.CustomAction.Builder(FORWARD, appContext.getString(R.string.forward_10), R.drawable.ic_forward).build())
        .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, positionMs, rate)
        .build()
