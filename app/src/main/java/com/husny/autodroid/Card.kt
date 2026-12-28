package com.husny.autodroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

// Android Auto's media card: what it shows beside Google Maps (or any other app), and the service that lets it sound.

/** Letters of a lyric line that fit the card's title on an 800 px wide car screen. */
// ponytail: measured on a photo of the card ("Tap to open" is 11 letters in 40% of it); retune if lines get cut in the car
private const val CARD_LETTERS = 24

// The song itself while a lyric line takes its place in the title, for the phone remote.
internal const val SONG_TITLE = "com.husny.autodroid.TITLE"
internal const val SONG_ARTIST = "com.husny.autodroid.ARTIST"

/** The card's two lines from [ms] on; none: the song's title and artist. */
internal data class CardStep(val ms: Long, val first: String, val second: String)

/**
 * All that the card shows during a song with [words]: the line being sung over the next one. A long line takes both, and if it is longer still
 * its rest follows while it is sung. Nothing for words without times.
 */
internal fun cardSteps(words: List<LyricLine>?): List<CardStep> {
    if (words == null || !isTimed(words)) return emptyList()
    return words.flatMapIndexed { n, line ->
        val next = words.getOrNull(n + 1)
        if (line.text.isBlank()) return@flatMapIndexed listOf(CardStep(line.ms, "", ""))
        val rows = rows(line.text).chunked(2)
        val letters = line.text.length
        var sung = 0
        rows.map { row ->
            // Without a next line nobody knows how long this one is sung: about 14 letters a second.
            val long = next?.let { it.ms - line.ms } ?: (letters * 70L)
            CardStep(line.ms + long * sung / letters, row[0], row.getOrNull(1) ?: next?.text.orEmpty()).also { sung += row.sumOf(String::length) }
        }
    }
}

/** [text] in rows that fit the card, broken between words. */
private fun rows(text: String): List<String> {
    val rows = ArrayList<String>()
    for (word in text.trim().split(Regex("\\s+"))) {
        val last = rows.lastOrNull()
        if (last != null && last.length + 1 + word.length <= CARD_LETTERS) rows[rows.lastIndex] = "$last $word" else rows += word
    }
    return rows
}

// The car takes a moment to draw: a line goes up this much early.
private const val CARD_LEAD_MS = 300L
// Faster than this the card only flickers.
private const val CARD_MIN_MS = 800L

/**
 * The shared session's metadata: a video or song, and its words in place of its name. Main thread only. It keeps the song's time itself between
 * the page's reports: Android slows the timers of a page that nobody sees, and the words came late or stood still.
 */
internal object Card {
    private val ui by lazy { Handler(Looper.getMainLooper()) }
    private var song: MediaMetadata? = null
    private var words: List<LyricLine>? = null
    private var steps = emptyList<CardStep>()
    private var shown: CardStep? = null
    private var ms = 0L
    private var since = 0L
    private var going = false
    private val turn = Runnable { turn() }

    private fun now() = SystemClock.elapsedRealtime()
    private fun position() = if (going) ms + now() - since else ms

    fun show(meta: MediaMetadata?) {
        if (meta?.getString(MediaMetadata.METADATA_KEY_TITLE) != song?.getString(MediaMetadata.METADATA_KEY_TITLE)) { words(null); shown = null; ui.removeCallbacks(turn) }
        song = meta
        push()
    }

    private fun words(lines: List<LyricLine>?) {
        if (lines === words) return
        words = lines
        steps = cardSteps(lines)
    }

    /** The song is at [at] now. No [lines]: its name stays. */
    fun sing(lines: List<LyricLine>?, at: Long) {
        words(lines)
        ms = at
        since = now()
        going = Now.playing
        turn()
    }

    fun plays(on: Boolean) {
        ms = position()
        since = now()
        going = on
        turn()
    }

    private var pushedAt = 0L

    private fun turn() {
        ui.removeCallbacks(turn)
        val at = position() + CARD_LEAD_MS
        val n = steps.indexOfLast { it.ms <= at }
        val step = steps.getOrNull(n)?.takeIf { it.first.isNotEmpty() }
        if (step != shown) {
            val wait = CARD_MIN_MS - (now() - pushedAt)
            if (wait > 0 && shown != null && step != null) { ui.postDelayed(turn, wait); return }
            shown = step
            pushedAt = now()
            push()
        }
        val next = steps.getOrNull(n + 1)
        if (going && next != null) ui.postDelayed(turn, (next.ms - at).coerceAtLeast(20))
    }

    private fun push() {
        val m = song
        val step = shown
        if (m == null || step == null) return Car.session?.setMetadata(m) ?: Unit
        Car.session?.setMetadata(
            MediaMetadata.Builder(m).putString(MediaMetadata.METADATA_KEY_TITLE, step.first).putString(MediaMetadata.METADATA_KEY_ARTIST, step.second)
                .putString(SONG_TITLE, m.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()).putString(SONG_ARTIST, m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()).build(),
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
