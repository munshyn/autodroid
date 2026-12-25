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

/** [m]: the session's metadata, read once per change (CarWatch): every read copies the cover across processes. */
internal fun MediaController.playing(m: MediaMetadata?): Playing {
    val s = playbackState
    val on = s?.state == PlaybackState.STATE_PLAYING
    val duration = (m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000
    // Extrapolated from the car's last report. Clamped: the state stays "playing" through ads, while the reports stop.
    val ms = if (s == null || s.position < 0) 0L else s.position + if (on) ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else 0L
    return Playing(
        m?.run { getString(SONG_TITLE) ?: getString(MediaMetadata.METADATA_KEY_TITLE) }, m?.run { getString(SONG_ARTIST) ?: getString(MediaMetadata.METADATA_KEY_ARTIST) }.orEmpty(), // a lyric line may be over them (Card)
        m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART), on, s?.state == PlaybackState.STATE_ERROR,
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
internal class Transport(a: Activity, private val car: MediaController, big: Boolean) {
    private val at = a.label("0:00", 16f, SOFT, Face.NUMBER)
    private val total = a.label("0:00", 16f, SOFT, Face.NUMBER)
    private var dragging = false
    private val seek = SeekBar(a).apply {
        progressDrawable = LayerDrawable(arrayOf(box(0x38FFFFFF, 2), ClipDrawable(box(ACCENT, 2), Gravity.START, ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            for (i in 0..1) { setLayerHeight(i, 4.px); setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL) }
        }
        thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ACCENT); setSize(16.px, 16.px) }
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
    private val play: ImageButton = a.iconButton(R.drawable.p_play, R.string.play, if (big) 84 else 76, 34, ACCENT, ON_ACCENT) {
        if (car.playbackState?.state == PlaybackState.STATE_PLAYING) car.transportControls.pause() else car.transportControls.play()
    }
    private val side = if (big) 64 else 56
    private val buttons = listOf(
        a.iconButton(R.drawable.ic_replay_10, R.string.back_10, 48, 30) { car.transportControls.sendCustomAction(Car.REWIND, null) },
        a.iconButton(R.drawable.p_prev, R.string.previous, side, 28, FAINT) { car.transportControls.skipToPrevious() },
        play,
        a.iconButton(R.drawable.p_next, R.string.next, side, 28, FAINT) { car.transportControls.skipToNext() },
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

/** The Remote tab: the player, or a short word on what to do when nothing plays. */
internal class PlayerSection(private val a: Activity, car: MediaController, browse: () -> Unit) {
    private val transport = Transport(a, car, big = false)
    private val art = CoverView(a)
    private val title = a.label("", 29f, android.graphics.Color.WHITE, Face.HEAD, 2)
    private val artist = a.label("", 16f, SOFT, Face.BODY, 2)
    private val open = { a.startActivity(Intent(a, PlayerActivity::class.java)) }
    private val player = a.column(
        View(a).sized(-1, 0, 1f),
        art.apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL; setOnClickListener { open() } },
        a.row(a.column(title, artist.sized(-1, -2, top = 5)).sized(0, -2, 1f), a.iconButton(R.drawable.p_tune, R.string.playback_options) { open() }).apply {
            background = pressable(null)
            setOnClickListener { open() }
        }.sized(-1, -2, top = 20),
        View(a).sized(-1, 0, 1f),
        transport.view.sized(-1, -2, top = 8),
    ).pad(24, 12, 24, 20)

    private val quietIcon = a.icon(R.drawable.p_car, 32, INK2)
    private val quietTitle = a.label("", 24f, face = Face.HEAD)
    private val quietText = a.label("", 15f, INK2, Face.LIGHT)
    private val quietButton = PhoneButton(a, a.getString(R.string.tab_browse)) { browse() }.apply { pad(32, 0) }.sized(-2, 56, top = 12)
    private val quiet = a.column(quietIcon, quietTitle.sized(-1, -2, top = 10), quietText.sized(-1, -2, top = 6), quietButton).pad(24, 16, 24, 20)

    private val warnTitle = a.label("", 24f, face = Face.HEAD)
    private val warnText = a.label("", 15f, INK, Face.LIGHT)
    private val warnButton = FrameLayout(a)
    private val warning = a.column(
        a.row(a.icon(R.drawable.p_warn, 24, WARN), warnTitle.sized(0, -2, 1f, start = 10), a.iconButton(R.drawable.p_x, R.string.install_ignore, 48, 20) {
            Install.ignore(a)
        }),
        warnText.sized(-1, -2, top = 8), warnButton.sized(-1, -2, top = 14),
    ).pad(16, 4, 4, 16).apply { warnText.setPaddingRelative(0, 0, 12.px, 0); warnButton.setPaddingRelative(0, 0, 12.px, 0) }

    val view = FrameLayout(a).apply { listOf(player, quiet, warning).forEach { addView(it, FrameLayout.LayoutParams(-1, if (it === player) -1 else -2)) } }

    /** Whether the player shows, on its cover's colour. */
    val playing get() = player.visibility == View.VISIBLE

    /** [wrong]: this install can't show in the car (InstallCheck); its fix comes first, unless the car shows it anyway. */
    fun show(p: Playing, wrong: Boolean) {
        val warn = wrong && !p.carOpen
        val play = !warn && !p.pending && p.title != null
        warning.visibility = if (warn) View.VISIBLE else View.GONE
        player.visibility = if (play) View.VISIBLE else View.GONE
        quiet.visibility = if (!warn && !play) View.VISIBLE else View.GONE
        when {
            warn -> fillWarning()
            play -> {
                art.show(p.art)
                title.show(p.title!!)
                artist.show(if (p.carOpen) p.artist else a.getString(R.string.open_car_to_control))
                transport.show(p)
            }
            else -> {
                val (head, text) = when {
                    p.pending -> R.string.waiting to R.string.waiting_how
                    p.carOpen -> R.string.idle_title to R.string.idle_text
                    else -> R.string.no_car_title to R.string.no_car_text
                }
                quietTitle.show(a.getString(head))
                quietText.show(a.getString(text))
                quietButton.visibility = if (p.pending) View.GONE else View.VISIBLE
            }
        }
    }

    // KingInstaller may have just been installed or removed: its button follows.
    private var king: Boolean? = null
    private fun fillWarning() {
        val has = Install.hasKing(a)
        if (has == king) return
        king = has
        val (head, text) = Install.texts(a)
        warnTitle.setText(head)
        warnText.setText(text)
        warnButton.removeAllViews()
        warnButton.addView(PhoneButton(a, a.getString(if (has) R.string.install_open_king else R.string.install_get_king)) {
            a.startActivity(Install.king(a))
        }.apply { paint(true) }, FrameLayout.LayoutParams(-1, 56.px))
    }
}

/** [screen] and the system bars on [wash]; null: black again. */
internal fun Activity.paintScreen(screen: View, wash: Wash?) {
    if (wash == null) screen.setBackgroundColor(BG) else screen.background = wash.gradient(GradientDrawable.Orientation.TOP_BOTTOM)
    window.statusBarColor = wash?.top ?: BG
    window.navigationBarColor = wash?.low ?: BG
}

/** The compact remote under the pages in Browse; a tap opens the player. */
internal class MiniPlayer(private val a: Activity, private val car: MediaController) {
    private val art = a.artView(44)
    private val title = a.label("", 16f, lines = 1)
    private val artist = a.label("", 14f, SOFT, Face.BODY, 1)
    private val previous = a.iconButton(R.drawable.p_prev, R.string.previous) { car.transportControls.skipToPrevious() }
    private val next = a.iconButton(R.drawable.p_next, R.string.next) { car.transportControls.skipToNext() }
    private val play = a.iconButton(R.drawable.p_play, R.string.play, 56, 28, ACCENT, ON_ACCENT) {
        if (car.playbackState?.state == PlaybackState.STATE_PLAYING) car.transportControls.pause() else car.transportControls.play()
    }
    private val done = View(a).apply { setBackgroundColor(ACCENT) }
    private val left = View(a).apply { setBackgroundColor(0x38FFFFFF) }
    val view = a.column(
        a.row(art, a.column(title, artist.sized(-1, -2, top = 3)).sized(0, -2, 1f, start = 10), previous, play, next).pad(12, 0, 6, 0).sized(-1, 73),
        a.row(done, left).sized(-1, 3),
    ).apply {
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(8.px, 8.px, 8.px, 8.px) }
        clipToOutline = true
        background = box(PLAIN_WASH.mid, 12)
    }.apply { setOnClickListener { a.startActivity(Intent(a, PlayerActivity::class.java)) } }

    private var shown = -1f

    fun paint(wash: Wash) { view.background = box(wash.mid, 12) }

    fun show(p: Playing) {
        view.visibility = if (p.title == null && !p.pending) View.GONE else View.VISIBLE
        title.show(if (p.pending) a.getString(R.string.waiting) else p.title.orEmpty())
        title.maxLines = if (p.pending) 3 else 1
        artist.visibility = if (p.pending) View.GONE else View.VISIBLE
        artist.show(if (p.carOpen) p.artist else a.getString(R.string.open_car_to_control))
        art.showArt(p.art, 44, 72)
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

/** The player full screen, with quality, speed and aspect in sight. */
class PlayerActivity : Activity() {
    private lateinit var watch: CarWatch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val car = MediaController(this, Car.session(this).sessionToken)
        val transport = Transport(this, car, big = true)
        val art = CoverView(this)
        val title = label("", 29f, android.graphics.Color.WHITE, Face.HEAD, 3)
        val artist = label("", 16f, SOFT, Face.BODY, 1)
        val cells = listOf(Settings.QUALITY, Settings.SPEED, Settings.ASPECT).map { c ->
            val value = label("", 22f, face = Face.HEAD, lines = 1).sized(-2, -2)
            fun fill() { value.text = chosen(c) }
            fill()
            column(value, label(getString(if (c === Settings.ASPECT) R.string.aspect_short else if (c === Settings.QUALITY) R.string.quality_short else c.title), 13f, SOFT).sized(-2, -2, top = 3)).apply {
                gravity = Gravity.CENTER
                background = pressable(null)
                setOnClickListener {
                    if (c === Settings.ASPECT) { Settings.next(Settings.store(context), c); fill() } else choose(c, ::fill)
                }
            }.sized(0, 64, 1f)
        }
        phoneScreen(R.string.player_title, column(
            View(this).sized(-1, 0, 1f),
            art.apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL },
            title.sized(-1, -2, top = 20), artist.sized(-1, -2, top = 5),
            View(this).sized(-1, 0, 1f),
            transport.view.sized(-1, -2, top = 10),
            divider().apply { setBackgroundColor(FAINT); (layoutParams as LinearLayout.LayoutParams).topMargin = 18.px }, row(*cells.toTypedArray()).sized(-1, -2, top = 8),
        ).pad(24, 0, 24, 12), back = R.drawable.p_down)
        val screen = findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
        watch = CarWatch(car) { p ->
            title.show(p.title ?: getString(R.string.idle_title))
            artist.show(if (p.carOpen) p.artist else getString(R.string.open_car_to_control))
            if (art.tag !== p.art || screen.tag == null) { screen.tag = true; paintScreen(screen, washOf(p.art)) }
            art.show(p.art)
            transport.show(p)
        }
    }

    override fun onResume() { super.onResume(); watch.start() }
    override fun onPause() { super.onPause(); watch.stop() }
}
