package com.husny.autodroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.SystemClock
import kotlin.concurrent.thread
import kotlin.math.abs

/** What plays in the car, for the media card and the phone, whichever of the app's players it comes from. Main thread only. */
internal object Now {
    private const val NOWHERE = PlaybackState.PLAYBACK_POSITION_UNKNOWN

    var playing = false
        private set
    var ms = NOWHERE
        private set
    var length = 0L
        private set
    var title = ""
        private set
    var art: Bitmap? = null
        private set
    private var artist = ""
    private var picture = ""
    private var speed = 1f
    private var since = 0L

    fun plays(on: Boolean) {
        playing = on
        since = SystemClock.elapsedRealtime()
        Sound.playing(Car.app, on)
        Card.plays(on)
        tell()
    }

    private fun tell() { Car.session?.setPlaybackState(playbackState(playing, ms, speed)) }

    /** The page's clock. Whoever shows it counts on by itself, so only a jump, a stop or another speed is news. */
    fun at(now: Long, all: Long, rate: Float = 1f) {
        val clock = SystemClock.elapsedRealtime()
        val counted = if (playing) ms + ((clock - since) * speed).toLong() else ms
        since = clock
        val jump = ms < 0 || rate != speed || abs(now - counted) > 1500
        ms = if (jump) now else counted
        speed = rate
        if (jump) tell()
        if (all > 0 && all != length) { length = all; show() }
    }

    /** Names it. [load] gets its picture, known by [from], on a thread of its own. [then] runs when that is there. */
    fun about(name: String, by: String, from: String, load: () -> Bitmap?, then: (Bitmap) -> Unit = {}) {
        val other = name != title || by != artist
        if (!other && from == picture) return
        picture = from
        if (other) {
            title = name
            artist = by
            art = null
            length = 0
            show()
        }
        thread {
            val small = runCatching { load()?.let(::small) }.getOrNull() ?: return@thread
            Car.app.mainExecutor.execute {
                if (picture != from || title != name) return@execute
                art = small
                show()
                then(small)
            }
        }
    }

    private fun show() {
        if (title.isEmpty()) return
        Card.show(MediaMetadata.Builder().run {
            putString(MediaMetadata.METADATA_KEY_TITLE, title)
            putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            if (length > 0) putLong(MediaMetadata.METADATA_KEY_DURATION, length)
            art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
            build()
        })
    }

    /** The picture in [file] at about [width], or null. */
    fun file(file: java.io.File, width: Int): Bitmap? = BitmapFactory.decodeFile(file.path)?.let { Bitmap.createScaledBitmap(it, width, width * it.height / it.width, true) }
    fun picture(url: String): Bitmap? = connect(url).inputStream.use(BitmapFactory::decodeStream)

    /** Nothing plays any more, and nothing is left to go on with. */
    fun clear() {
        title = ""
        artist = ""
        picture = ""
        art = null
        length = 0
        ms = NOWHERE
        speed = 1f
        playing = false
        Card.show(null)
        tell()
    }

    // Between two apps there is room for about 1 MB.
    private fun small(b: Bitmap): Bitmap {
        val (w, h) = fit(b.width, b.height)
        return if (w == b.width) b else Bitmap.createScaledBitmap(b, w, h, true)
    }

    /** A picture's size with its longer side no more than 320. */
    fun fit(w: Int, h: Int): Pair<Int, Int> = maxOf(w, h).let { if (it <= 320) w to h else (w * 320f / it).toInt().coerceAtLeast(1) to (h * 320f / it).toInt().coerceAtLeast(1) }
}

/** The words of the song that plays. The page tells them and the song's name and length in either order. */
internal class SongWords(private val ctx: Context, private val found: (List<LyricLine>) -> Unit) {
    private data class Song(val id: String, val title: String, val artist: String, val seconds: Int)

    @Volatile private var song: Song? = null
    private var page: Pair<String, List<LyricLine>>? = null
    var lines: List<LyricLine>? = null
        private set
    val any get() = song != null

    /** True if it is another song than before. */
    fun song(id: String, title: String, artist: String, ms: Long): Boolean {
        val new = Song(id, title, artist, (ms / 1000).toInt())
        val old = song
        if (new.seconds <= 0) return false
        // The same song: its words stay. The page corrects the length while it loads, which only a search by it needs to know.
        if (old != null && new.copy(seconds = old.seconds) == old) {
            if (abs(new.seconds - old.seconds) > 2) { song = new; if (lines?.let(::isTimed) != true) look() }
            return false
        }
        song = new
        lines = null
        look()
        return true
    }

    fun page(id: String, own: List<LyricLine>) {
        page = id to own
        look()
    }

    fun clear() {
        song = null
        lines = null
    }

    // YouTube Music's own words; only if they come without times LRCLIB is asked, unless the user doesn't want that.
    private fun look() {
        val s = song ?: return
        val own = page?.takeIf { it.first == s.id }?.second ?: return
        fun show(words: List<LyricLine>) { if (song?.id == s.id) { lines = words; found(words) } }
        if (isTimed(own) || !Settings.on(ctx, "lyricsLrclib")) return show(own)
        thread {
            // A car is often without a signal just then: it asks again while the song lasts.
            for (wait in listOf(3, 10, 30, 0)) {
                val timed = runCatching { lrclibLyrics(s.title, s.artist, s.seconds) }.getOrNull()
                ctx.mainExecutor.execute { if (timed != null || lines == null) show(timed.orEmpty().ifEmpty { own }) }
                if (timed != null || wait == 0) break
                Thread.sleep(wait * 1000L)
                if (song != s) break
            }
        }
    }
}
