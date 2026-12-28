package com.husny.autodroid

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

// The phone as the car's remote: what plays there, through the media session (Car).

/** What the car plays, as the phone shows it; [title] null: nothing. [pending]: a video waits for the car screen. */
internal class Playing(
    val title: String?, val artist: String, val art: Bitmap?, val on: Boolean, val pending: Boolean,
    val seconds: Long, val duration: Long, val carOpen: Boolean,
)

/** [m]: the session's metadata, read once per change (CarWatch). The cover is Now's own: the card's may have words in it. */
internal fun MediaController.playing(m: MediaMetadata?): Playing {
    val s = playbackState
    val on = s?.state == PlaybackState.STATE_PLAYING
    val duration = (m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000
    // Extrapolated from the car's last report. Clamped: the state stays "playing" through ads, while the reports stop.
    val ms = if (s == null || s.position < 0) 0L else s.position + if (on) ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else 0L
    return Playing(
        m?.run { getString(SONG_TITLE) ?: getString(MediaMetadata.METADATA_KEY_TITLE) }, m?.run { getString(SONG_ARTIST) ?: getString(MediaMetadata.METADATA_KEY_ARTIST) }.orEmpty(), // a lyric line may be over them (Card)
        if (m == null) null else Now.art, on, s?.state == PlaybackState.STATE_ERROR,
        (ms / 1000).let { if (duration > 0) it.coerceAtMost(duration) else it }, duration, Car.open,
    )
}

/** Calls [show] with the car's state twice a second between [start] and [stop]. */
internal class CarWatch(private val car: MediaController, private val show: (Playing) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var meta: MediaMetadata? = null
    private val tick = object : Runnable {
        override fun run() { show(car.playing(meta)); handler.postDelayed(this, 500) }
    }
    // At once on a change, so a button answers without waiting for the next tick.
    private val changes = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) { meta = m; now() }
        override fun onPlaybackStateChanged(s: PlaybackState?) = now()
    }

    private fun now() { handler.removeCallbacks(tick); tick.run() }

    fun start() {
        stop()
        car.registerCallback(changes, handler)
        meta = car.metadata
        tick.run()
    }

    fun stop() {
        car.unregisterCallback(changes)
        handler.removeCallbacks(tick)
    }
}

internal fun TextView.show(s: CharSequence) { if (text.toString() != s.toString()) text = s }

private fun ImageButton.showPlaying(on: Boolean) {
    if (tag == on) return
    tag = on
    setImageResource(if (on) R.drawable.p_pause else R.drawable.p_play)
    contentDescription = context.getString(if (on) R.string.pause else R.string.play)
}

/** Seek bar with its times, and back 10 s, previous, play, next, forward 10 s. */
internal class Transport(a: Activity, private val car: MediaController) {
    private val at = a.label("0:00", 16f, SOFT, Face.NUMBER)
    private val total = a.label("0:00", 16f, SOFT, Face.NUMBER)
    private var dragging = false
    private val seek = SeekBar(a).apply {
        progressDrawable = LayerDrawable(arrayOf(box(0x38FFFFFF, 2), ClipDrawable(box(android.graphics.Color.WHITE, 2), Gravity.START, ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            for (i in 0..1) { setLayerHeight(i, 4.px); setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL) }
        }
        thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(android.graphics.Color.WHITE); setSize(16.px, 16.px) }
        thumbOffset = 8.px
        splitTrack = false
        background = null
        setPadding(8.px, 0, 8.px, 0)
        contentDescription = a.getString(R.string.tip_bar)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) at.text = clock(p.toLong()) }
            override fun onStartTrackingTouch(b: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(b: SeekBar) { dragging = false; car.transportControls.seekTo(b.progress * 1000L) }
        })
    }
    private val play: ImageButton = a.iconButton(R.drawable.p_play, R.string.play, 76, 36, android.graphics.Color.WHITE, android.graphics.Color.BLACK) {
        if (car.playbackState?.state == PlaybackState.STATE_PLAYING) car.transportControls.pause() else car.transportControls.play()
    }
    private val buttons = listOf(
        a.iconButton(R.drawable.ic_replay_10, R.string.back_10, 48, 30) { car.transportControls.sendCustomAction(Car.REWIND, null) },
        a.iconButton(R.drawable.p_prev, R.string.previous, 60, 34) { car.transportControls.skipToPrevious() },
        play,
        a.iconButton(R.drawable.p_next, R.string.next, 60, 34) { car.transportControls.skipToNext() },
        a.iconButton(R.drawable.ic_forward_10, R.string.ahead_10, 48, 30) { car.transportControls.sendCustomAction(Car.FORWARD, null) },
    )
    val view = a.column(
        seek.sized(-1, 32).apply { (layoutParams as LinearLayout.LayoutParams).run { marginStart = -8.px; marginEnd = -8.px } },
        a.row(at, View(a).sized(0, 1, 1f), total),
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            buttons.forEachIndexed { i, b -> if (i > 0) addView(View(a).sized(0, 1, 1f)); addView(b) }
        }.sized(-1, -2, top = 14),
    )

    fun show(p: Playing) {
        play.showPlaying(p.on)
        view.alpha = if (p.carOpen) 1f else 0.4f // no car player: nothing would answer
        buttons.forEach { it.isEnabled = p.carOpen }
        // Until the length is known, every place on the bar would mean the start.
        seek.isEnabled = p.carOpen && p.duration > 0
        if (dragging) return
        seek.max = p.duration.toInt().coerceAtLeast(1)
        seek.progress = p.seconds.toInt()
        at.show(clock(p.seconds))
        total.show(clock(p.duration))
    }
}

/** Cover or thumbnail: wide for a video, square for a song. */
internal fun ImageView.showArt(b: Bitmap?, height: Int, wide: Int) {
    if (tag === b && b != null) return
    tag = b
    setImageBitmap(b)
    val w = if (b != null && b.width > b.height * 1.2) wide else height
    if (layoutParams.width != w.px) { layoutParams.width = w.px; requestLayout() }
}

internal fun Activity.artView(size: Int) = ImageView(this).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    background = box(0xFF3A4044.toInt(), 6)
    clipToOutline = true
    layoutParams = LinearLayout.LayoutParams(size.px, size.px)
}

/** The player's cover, as wide as it gets (340 dp at most): square for a song, 16:9 for a video. */
internal class CoverView(ctx: android.content.Context) : ImageView(ctx) {
    private var wide = false

    init {
        scaleType = ScaleType.CENTER_CROP
        background = box(FAINT, 12)
        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(-1, -2)
    }

    fun show(b: Bitmap?) {
        if (tag === b && b != null) return
        tag = b
        setImageBitmap(b)
        val w = b != null && b.width > b.height * 1.2
        if (w != wide) { wide = w; requestLayout() }
    }

    override fun onMeasure(w: Int, h: Int) {
        val across = View.MeasureSpec.getSize(w).coerceAtMost(340.px)
        setMeasuredDimension(across, if (wide) across * 9 / 16 else across)
    }
}

/** This install can't show in the car (InstallCheck): what to do about it, above everything else until the car shows it anyway. */
internal class InstallWarning(private val a: Activity) {
    private val title = a.label("", 22f, face = Face.HEAD)
    private val text = a.label("", 15f, INK, Face.LIGHT)
    private val button = FrameLayout(a)
    val view = a.column(
        a.row(a.icon(R.drawable.p_warn, 24, WARN), title.sized(0, -2, 1f, start = 10), a.iconButton(R.drawable.p_x, R.string.install_ignore, 48, 20) { Install.ignore(a) }),
        text.sized(-1, -2, top = 4), button.sized(-1, -2, top = 12),
    ).pad(16, 4, 4, 14).apply { setBackgroundColor(PANEL); text.setPaddingRelative(0, 0, 12.px, 0); button.setPaddingRelative(0, 0, 12.px, 0); visibility = View.GONE }

    // KingInstaller may have just been installed or removed: its button follows.
    private var king: Boolean? = null

    fun show(on: Boolean) {
        view.visibility = if (on) View.VISIBLE else View.GONE
        val has = on && Install.hasKing(a)
        if (!on || has == king) return
        king = has
        val (head, how) = Install.texts(a)
        title.setText(head)
        text.setText(how)
        button.removeAllViews()
        button.addView(PhoneButton(a, a.getString(if (has) R.string.install_open_king else R.string.install_get_king)) { a.startActivity(Install.king(a)) }.apply { paint(true) }, FrameLayout.LayoutParams(-1, 52.px))
    }
}

/** YouTube Music's own grey and red. */
private const val BAR = 0xFF212121.toInt()
private const val RED = 0xFFFF0033.toInt()

/** What the car plays, in one bar over the tabs, as YouTube Music has it; a tap opens the player. */
internal class MiniPlayer(private val a: Activity, private val car: MediaController) {
    private val art = a.artView(46)
    private val title = a.label("", 16f, android.graphics.Color.WHITE, lines = 1)
    private val artist = a.label("", 13f, SOFT, Face.BODY, 1)
    private val previous = a.iconButton(R.drawable.p_prev, R.string.previous, 44) { car.transportControls.skipToPrevious() }
    private val next = a.iconButton(R.drawable.p_next, R.string.next, 44) { car.transportControls.skipToNext() }
    private val play = a.iconButton(R.drawable.p_play, R.string.play, 48, 32, 0, android.graphics.Color.WHITE) {
        if (car.playbackState?.state == PlaybackState.STATE_PLAYING) car.transportControls.pause() else car.transportControls.play()
    }
    private val done = View(a).apply { setBackgroundColor(RED) }
    private val left = View(a)
    val view = a.column(
        a.row(art, a.column(title, artist.sized(-1, -2, top = 3)).sized(0, -2, 1f, start = 12), previous, play, next).pad(12, 0, 6, 0).sized(-1, 64),
        a.row(done, left).sized(-1, 2),
    ).apply {
        setBackgroundColor(BAR)
        setOnClickListener { a.startActivity(Intent(a, PlayerActivity::class.java)) }
    }

    private var shown = -1f

    fun show(p: Playing) {
        view.visibility = if (p.title == null && !p.pending) View.GONE else View.VISIBLE
        title.show(if (p.pending) a.getString(R.string.waiting) else p.title.orEmpty())
        title.maxLines = if (p.pending) 3 else 1
        artist.visibility = if (p.pending) View.GONE else View.VISIBLE
        artist.show(if (p.carOpen) listOf(a.getString(R.string.player_title), p.artist).filter(String::isNotEmpty).joinToString(" • ") else a.getString(R.string.open_car_to_control))
        art.showArt(p.art, 46, 74)
        play.showPlaying(p.on)
        for (b in listOf(previous, play, next)) { b.isEnabled = p.carOpen; b.alpha = if (p.carOpen) 1f else 0.4f; b.visibility = if (p.pending) View.GONE else View.VISIBLE }
        art.visibility = if (p.pending) View.GONE else View.VISIBLE
        val f = if (p.duration > 0) p.seconds.toFloat() / p.duration else 0f
        if (f == shown) return
        shown = f
        done.layoutParams = LinearLayout.LayoutParams(0, -1, f)
        left.layoutParams = LinearLayout.LayoutParams(0, -1, 1f - f)
    }
}

/** Offers [c]'s values; [then] runs once one is chosen. */
internal fun Activity.choose(c: Choice, then: () -> Unit) =
    choose(getString(c.title), c.names(this), c.values.indexOf(Settings.pick(this, c))) { Settings.put(this, c, c.values[it]); then() }

/** What [c] is set to, without a remark after it. */
internal fun Activity.chosen(c: Choice) = c.name(this, Settings.pick(this, c)).substringBefore(" (")

/** The player full screen, on YouTube Music's black, with quality, speed and aspect behind the button at the top. */
class PlayerActivity : Activity() {
    private lateinit var watch: CarWatch

    override fun finish() { super.finish(); slides(false) }

    // ---- the song, or its video

    private var turning: Boolean? = null // asked for, until the car has it
    private var turnedAt = 0L

    private fun version(): Boolean? {
        val now = Car.version()
        if (now == turning || SystemClock.uptimeMillis() - turnedAt > 10_000) turning = null
        return turning ?: now
    }

    private fun turn(video: Boolean) {
        if (video && Car.behind) toast(R.string.tap_card) else {
            turning = video
            turnedAt = SystemClock.uptimeMillis()
        }
        Car.turn(video)
    }

    private fun options() = listOf(Settings.QUALITY, Settings.SPEED, Settings.ASPECT).let { all ->
        choose(getString(R.string.playback_options), all.map { getString(it.title) + ": " + chosen(it) }, -1) { choose(all[it]) {} }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        slides()
        val car = MediaController(this, Car.session(this).sessionToken)
        val transport = Transport(this, car)
        val art = CoverView(this)
        val title = label("", 26f, android.graphics.Color.WHITE, Face.BOLD, 2)
        val artist = label("", 16f, SOFT, Face.BODY, 1)
        val name = label(getString(R.string.player_title), 24f, face = Face.HEAD, lines = 1)
        val versions = Segments(this, listOf(getString(R.string.songs_song), getString(R.string.songs_video)), 0, 40, 14f, android.graphics.Color.WHITE) { turn(it == 1) }
        val head = FrameLayout(this).apply { addView(name, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL)); addView(versions, FrameLayout.LayoutParams(208.px, 40.px, Gravity.CENTER)) }
        phoneScreen(R.string.player_title, column(
            View(this).sized(-1, 0, 1f),
            art.apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL },
            title.sized(-1, -2, top = 26), artist.sized(-1, -2, top = 6),
            transport.view.sized(-1, -2, top = 22),
            View(this).sized(-1, 0, 1f),
        ).pad(24, 0, 24, 24), back = R.drawable.p_down, end = iconButton(R.drawable.p_tune, R.string.playback_options, act = ::options), head = head)
        watch = CarWatch(car) { p ->
            val video = version()
            versions.visibility = if (video == null) View.GONE else View.VISIBLE
            name.visibility = if (video == null) View.VISIBLE else View.GONE
            versions.select(if (video == true) 1 else 0)
            title.show(p.title ?: getString(R.string.idle_title))
            artist.show(if (p.carOpen) p.artist else getString(R.string.open_car_to_control))
            art.show(p.art)
            transport.show(p)
        }
    }

    override fun onResume() { super.onResume(); watch.start() }
    override fun onPause() { super.onPause(); watch.stop() }
}
