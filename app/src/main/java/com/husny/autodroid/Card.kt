package com.husny.autodroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.os.Handler
import android.os.Looper
import android.util.Log

// Android Auto's media card: what it shows beside Google Maps (or any other app), and the service that lets it sound.

/** Letters of a lyric line that fit the card's title on an 800 px wide car screen. */
// ponytail: measured on a photo of the card ("Tap to open" is 11 letters in 40% of it); retune if lines get cut in the car
private const val CARD_LETTERS = 24

// The song itself while a lyric line takes its place in the title, for the phone remote.
internal const val SONG_TITLE = "com.husny.autodroid.TITLE"
internal const val SONG_ARTIST = "com.husny.autodroid.ARTIST"

/**
 * The card's two lines for the lyric [line] being sung: the line, going on in the second one when it is long, else over
 * the song's name. Between lines (blank) the song's title and artist.
 */
internal fun cardText(line: String, title: String, artist: String): Pair<String, String> {
    if (line.isBlank()) return title to artist
    if (line.length <= CARD_LETTERS) return line to listOf(title, artist).filter { it.isNotEmpty() }.joinToString(" · ")
    val cut = line.lastIndexOf(' ', CARD_LETTERS).takeIf { it > 0 } ?: return line to ""
    return line.substring(0, cut) to line.substring(cut + 1)
}

// The page reports its position twice a second and the car takes a moment to draw: a line goes up this much early.
private const val CARD_LEAD_MS = 300L

/** The line of [words] sung at [ms], blank without times. */
internal fun cardLine(words: List<LyricLine>?, ms: Long): String =
    if (words == null || !isTimed(words)) "" else words.getOrNull(lineAt(words, ms + CARD_LEAD_MS))?.text.orEmpty()

/** The shared session's metadata: a video or song, and the lyric line over its title. Main thread only. */
internal object Card {
    private var song: MediaMetadata? = null
    private var line = ""

    fun show(meta: MediaMetadata?) {
        if (meta?.getString(MediaMetadata.METADATA_KEY_TITLE) != song?.getString(MediaMetadata.METADATA_KEY_TITLE)) line = ""
        song = meta
        push()
    }

    fun line(text: String) {
        if (text == line) return
        line = text
        push()
    }

    private fun push() {
        val m = song
        if (m == null || line.isBlank()) return Car.session?.setMetadata(m) ?: Unit
        val title = m.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        val (first, second) = cardText(line, title, artist)
        Car.session?.setMetadata(
            MediaMetadata.Builder(m).putString(MediaMetadata.METADATA_KEY_TITLE, first).putString(MediaMetadata.METADATA_KEY_ARTIST, second)
                .putString(SONG_TITLE, title).putString(SONG_ARTIST, artist).build(),
        )
    }
}

/**
 * Keeps MediaService in the foreground while something plays. Android 17 mutes an app that plays behind another one
 * without such a service ("background audio hardening"), though the player goes on: that was silence beside Maps.
 */
internal object Sound {
    private const val NOTE = 7
    private const val CHANNEL = "playback"
    private const val PAUSED_MS = 10 * 60_000L // a call or a short stop: playing on needs no new start
    private val ui by lazy { Handler(Looper.getMainLooper()) }
    private val idle = Runnable { stop() }
    private var wanted = false
    var service: MediaService? = null

    fun playing(ctx: Context, on: Boolean) {
        ui.removeCallbacks(idle)
        if (!on) { if (wanted) ui.postDelayed(idle, PAUSED_MS); return }
        wanted = true
        // Refused when nothing visible or no media command came just before: it plays on as long as Android lets it.
        runCatching { ctx.startForegroundService(Intent(ctx, MediaService::class.java)) }.onFailure { Log.w("Autodroid", "playback service", it) }
    }

    fun stop() {
        ui.removeCallbacks(idle)
        wanted = false
        service?.stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE)
        service?.stopSelf()
    }

    fun started(s: MediaService) {
        s.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, s.getString(R.string.player_title), NotificationManager.IMPORTANCE_LOW),
        )
        s.startForeground(
            NOTE,
            Notification.Builder(s, CHANNEL).setSmallIcon(R.drawable.ic_headphones).setContentTitle(s.getString(R.string.player_title))
                .setContentIntent(s.opens(LoginActivity::class.java)).setStyle(Notification.MediaStyle().setMediaSession(Car.session(s).sessionToken)).build(),
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        if (!wanted) stop() // stopped while it was starting; Android still wants the notification first
    }
}
