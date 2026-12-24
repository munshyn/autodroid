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
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

// The phone as the car's remote: what plays there and its map, all through the shared media session and carLink.

// Playback time: m:ss, or h:mm:ss from one hour on.
internal fun clock(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** What the car plays, as the phone shows it; [title] null: nothing. [pending]: a video waits for the car screen. */
internal class Playing(
    val title: String?, val artist: String, val art: Bitmap?, val on: Boolean, val pending: Boolean,
    val seconds: Long, val duration: Long, val carOpen: Boolean,
)

internal fun MediaController.playing(): Playing {
    val m = metadata
    val s = playbackState
    val on = s?.state == PlaybackState.STATE_PLAYING
    val duration = (m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000
    // Extrapolated from the car's last report. Clamped: the state stays "playing" through ads, while the reports stop.
    val ms = if (s == null || s.position < 0) 0L else s.position + if (on) ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else 0L
    return Playing(
        m?.getString(MediaMetadata.METADATA_KEY_TITLE), m?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
        m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART), on, s?.state == PlaybackState.STATE_ERROR,
        (ms / 1000).let { if (duration > 0) it.coerceAtMost(duration) else it }, duration, carPlaying(),
    )
}

/** Calls [show] with the car's state twice a second between [start] and [stop]. */
internal class CarWatch(private val car: MediaController, private val show: (Playing) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { show(car.playing()); handler.postDelayed(this, 500) }
    }

    fun start() { stop(); tick.run() }
    fun stop() = handler.removeCallbacks(tick)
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
    private val at = a.label("0:00", 16f, INK2, Face.NUMBER)
    private val total = a.label("0:00", 16f, INK2, Face.NUMBER)
    private var dragging = false
    private val seek = SeekBar(a).apply {
        progressDrawable = LayerDrawable(arrayOf(box(LINE, 2), ClipDrawable(box(ICE, 2), Gravity.START, ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            for (i in 0..1) { setLayerHeight(i, 4.px); setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL) }
        }
        thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ICE); setSize(16.px, 16.px) }
        thumbOffset = 8.px
        splitTrack = false
        background = null
        setPadding(8.px, 0, 8.px, 0)
        contentDescription = a.getString(R.string.gesture_bar)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) at.text = clock(p.toLong()) }
            override fun onStartTrackingTouch(b: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(b: SeekBar) { dragging = false; car.transportControls.seekTo(b.progress * 1000L) }
        })
    }
    private val play: ImageButton = a.iconButton(R.drawable.p_play, R.string.play, if (big) 88 else 80, 34, ICE, ON_ICE) {
        if (car.playbackState?.state == PlaybackState.STATE_PLAYING) car.transportControls.pause() else car.transportControls.play()
    }
    private val side = if (big) 72 else 64
    private val buttons = listOf(
        a.iconButton(R.drawable.ic_replay_10, R.string.rewind_10, 48, 30) { car.transportControls.sendCustomAction(REWIND, null) },
        a.iconButton(R.drawable.p_prev, R.string.previous, side, 28, RAISED) { car.transportControls.skipToPrevious() },
        play,
        a.iconButton(R.drawable.p_next, R.string.next, side, 28, RAISED) { car.transportControls.skipToNext() },
        a.iconButton(R.drawable.ic_forward_10, R.string.forward_10, 48, 30) { car.transportControls.sendCustomAction(FORWARD, null) },
    )
    val view = a.column(
        seek.sized(-1, 32).apply { (layoutParams as LinearLayout.LayoutParams).run { marginStart = -8.px; marginEnd = -8.px } },
        a.row(at, View(a).sized(0, 1, 1f), total),
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            buttons.forEachIndexed { i, b -> if (i > 0) addView(View(a).sized(0, 1, 1f)); addView(b) }
        }.sized(-1, -2, top = 10),
    )

    fun show(p: Playing) {
        play.showPlaying(p.on)
        view.alpha = if (p.carOpen) 1f else 0.4f // no car player: nothing would answer
        buttons.forEach { it.isEnabled = p.carOpen }
        // No duration yet (new video, ad, live): a touch would seek the car to 0.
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

/** The Remote tab's top half: the player, or a short word on what to do when nothing plays. */
internal class PlayerSection(private val a: Activity, car: MediaController, browse: () -> Unit) {
    private val transport = Transport(a, car, big = false)
    private val art = a.artView(88)
    private val title = a.label("", 24f, face = Face.HEAD, lines = 2)
    private val artist = a.label("", 14f, INK2, Face.LIGHT, 2)
    private val open = { a.startActivity(Intent(a, PlayerActivity::class.java)) }
    private val player = a.column(
        a.row(art, a.column(title, artist.sized(-1, -2, top = 4)).sized(0, -2, 1f, start = 12), a.iconButton(R.drawable.p_tune, R.string.playback_options) { open() }).apply {
            minimumHeight = 88.px
            background = pressable(null)
            setOnClickListener { open() }
        },
        transport.view.sized(-1, -2, top = 6),
    ).pad(16, 10, 16, 14)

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
            prefs(a).edit().putLong("installIgnoredAt", a.installedAt()).apply()
        }),
        warnText.sized(-1, -2, top = 8), warnButton.sized(-1, -2, top = 14),
    ).pad(16, 4, 4, 16).apply { warnText.setPaddingRelative(0, 0, 12.px, 0); warnButton.setPaddingRelative(0, 0, 12.px, 0) }

    val view = FrameLayout(a).apply { listOf(player, quiet, warning).forEach { addView(it, FrameLayout.LayoutParams(-1, -2)) } }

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
                art.showArt(p.art, 88, 128)
                title.show(p.title!!)
                artist.show(if (p.carOpen) p.artist else a.getString(R.string.open_car_to_control))
                transport.show(p)
            }
            else -> {
                val (head, text) = when {
                    p.pending -> R.string.video_saved to R.string.open_car_to_play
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
        val has = a.kingInstalled()
        if (has == king) return
        king = has
        val (head, text) = a.installTextsNow()
        warnTitle.setText(head)
        warnText.setText(text)
        warnButton.removeAllViews()
        warnButton.addView(PhoneButton(a, a.getString(if (has) R.string.install_open_king else R.string.install_get_king)) {
            a.startActivity(if (has) a.packageManager.getLaunchIntentForPackage(KING_PACKAGE) else Intent(Intent.ACTION_VIEW, android.net.Uri.parse(KING_RELEASES)))
        }.apply { paint(true) }, FrameLayout.LayoutParams(-1, 56.px))
    }
}

/** The compact remote under the pages in Browse; a tap opens the player. */
internal class MiniPlayer(private val a: Activity, private val car: MediaController) {
    private val art = a.artView(44)
    private val title = a.label("", 16f, lines = 1)
    private val artist = a.label("", 14f, INK2, Face.LIGHT, 1)
    private val previous = a.iconButton(R.drawable.p_prev, R.string.previous) { car.transportControls.skipToPrevious() }
    private val next = a.iconButton(R.drawable.p_next, R.string.next) { car.transportControls.skipToNext() }
    private val play = a.iconButton(R.drawable.p_play, R.string.play, 64, 30, ICE, ON_ICE) {
        if (car.playbackState?.state == PlaybackState.STATE_PLAYING) car.transportControls.pause() else car.transportControls.play()
    }
    private val done = View(a).apply { setBackgroundColor(ICE) }
    private val left = View(a).apply { setBackgroundColor(LINE) }
    val view = a.column(
        a.row(done, left).sized(-1, 3),
        a.row(art, a.column(title, artist.sized(-1, -2, top = 3)).sized(0, -2, 1f, start = 10), previous, play, next).pad(12, 0, 6, 0).sized(-1, 77),
    ).apply { setBackgroundColor(PANEL); setOnClickListener { a.startActivity(Intent(a, PlayerActivity::class.java)) } }

    private var shown = -1f

    fun show(p: Playing) {
        view.visibility = if (p.title == null && !p.pending) View.GONE else View.VISIBLE
        title.show(if (p.pending) a.getString(R.string.video_saved) else p.title.orEmpty())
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

// Whether a route was sent from the phone and not started yet: Start is then the thing to press.
internal var routeReady = false

/** The car map's controls: in the Remote tab, and [big] on their own screen with the look. */
internal class MapControls(private val a: Activity, private val big: Boolean) {
    private val p = prefs(a)
    private val size = if (big) 18f else 16f
    private val showSwitch = a.toggle(p.getBoolean("mapSplit", false), a.getString(R.string.map_show)) { p.edit().putBoolean("mapSplit", it).apply() }
    private val note = a.label("", 14f, INK2, Face.LIGHT)
    private val clear = a.iconButton(R.drawable.p_x, R.string.map_clear, 48, 18, color = INK2) { where.setText("") }
    private val where: EditText = EditText(a).apply {
        setHint(R.string.map_where)
        setHintTextColor(INK2)
        setTextColor(INK)
        textSize = 16f
        typeface = resources.getFont(Face.BODY.font)
        background = null
        setPadding(14.px, 0, 0, 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        imeOptions = EditorInfo.IME_ACTION_GO
        setOnEditorActionListener { _, _, _ -> go(); true }
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) { clear.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE }
            override fun beforeTextChanged(s: CharSequence, i: Int, c: Int, n: Int) {}
            override fun onTextChanged(s: CharSequence, i: Int, b: Int, c: Int) {}
        })
    }
    private val start = button(R.string.map_start, R.drawable.p_nav) { drive(true); routeReady = false }
    private val stop = button(R.string.map_stop, R.drawable.p_stop) { drive(false) }
    private val out = button(null, R.drawable.p_minus) { zoom(0.5f) }.apply { contentDescription = a.getString(R.string.map_zoom_out) }
    private val center = button(R.string.map_center, R.drawable.p_loc) { recenter() }
    private val zoomIn = button(null, R.drawable.p_plus) { zoom(2f) }.apply { contentDescription = a.getString(R.string.map_zoom_in) }

    private fun button(text: Int?, icon: Int, act: MapPane.() -> Unit) = PhoneButton(a, text?.let(a::getString), icon, size) { carLink?.shownMap?.act() }

    private fun go() {
        val to = where.text.toString().trim()
        if (to.isEmpty()) { where.requestFocus(); return }
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(where.windowToken, 0)
        where.clearFocus()
        sendPlace(a, to)
        android.widget.Toast.makeText(a, if (carPlaying()) R.string.map_sent else R.string.map_saved, android.widget.Toast.LENGTH_SHORT).show()
        show()
    }

    private val field = a.row(
        a.row(where.sized(0, -1, 1f), clear.apply { visibility = View.GONE }).apply { background = box(RAISED) }.sized(0, 56, 1f),
        PhoneButton(a, a.getString(R.string.map_go)) { go() }.sized(80, 56, start = 8),
    )
    private val zoomRow = { h: Int -> a.row(out.sized(0, h, 1f), center.sized(0, h, 2f, start = 8), zoomIn.sized(0, h, 1f, start = 8)) }

    val view: LinearLayout = if (big) a.column(
        a.row(a.label(a.getString(R.string.map_show)).sized(0, -2, 1f), showSwitch).sized(-1, 56),
        field.sized(-1, -2, top = 6), note.sized(-1, -2, top = 10),
        a.label(a.getString(R.string.map_look), 14f, INK2).sized(-1, -2, top = 22),
        choiceSegments(a, MAP_LOOK).sized(-1, 56, top = 8),
        View(a).sized(-1, 0, 1f),
        zoomRow(72).sized(-1, -2, top = 20),
        a.row(stop.sized(0, 80, 1f), start.sized(0, 80, 2f, start = 8)).sized(-1, -2, top = 8),
    ).pad(16, 4, 16, 16) else a.column(
        a.row(
            a.row(a.label(a.getString(R.string.map_title), 22f, face = Face.HEAD), a.icon(R.drawable.p_right, 20, INK2).sized(20, 20, start = 4)).apply {
                background = pressable(null)
                setOnClickListener { a.startActivity(Intent(a, MapRemoteActivity::class.java)) }
            }.sized(0, 48, 1f),
            a.label(a.getString(R.string.map_show_short), 14f, INK2, Face.LIGHT), showSwitch.sized(-2, -2, start = 10),
        ),
        field.sized(-1, -2, top = 8), note.sized(-1, -2, top = 8),
        a.row(start.sized(0, 56, 1f), stop.sized(0, 56, 1f, start = 8)).sized(-1, -2, top = 8),
        zoomRow(56).sized(-1, -2, top = 8),
    ).pad(16, 4, 16, 12)

    /** Follows the car: buttons work only while its map shows. */
    fun show() {
        val live = carLink?.shownMap != null
        listOf(start, stop, out, center, zoomIn).forEach { if (it.isEnabled != live) it.isEnabled = live }
        start.paint(big || routeReady && live)
        p.getBoolean("mapSplit", false).let { if (showSwitch.isChecked != it) showSwitch.isChecked = it }
        val text = if (!carPlaying()) R.string.map_no_car else if (big) R.string.map_hint else null
        note.visibility = if (text == null) View.GONE else View.VISIBLE
        text?.let { note.show(a.getString(it)) }
    }
}

/** A setting with few options as segments; saved at once. */
internal fun choiceSegments(a: Activity, c: Choice): Segments {
    val keys = c.options.keys.toList()
    return Segments(a, c.options.values.map(a::getString), keys.indexOf(choice(a, c))) { setChoice(a, c, keys[it]) }
}

/** The player full screen, with quality, speed and aspect in sight. */
class PlayerActivity : Activity() {
    private lateinit var watch: CarWatch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val car = MediaController(this, mediaSession(this).sessionToken)
        val transport = Transport(this, car, big = true)
        val art = artView(264)
        val title = label("", 28f, face = Face.HEAD, lines = 3)
        val artist = label("", 16f, INK2, Face.LIGHT, 1)
        val cells = listOf(QUALITY, SPEED, ASPECT).map { c ->
            val value = label("", 22f, face = Face.HEAD, lines = 1).sized(-2, -2)
            fun fill() { value.text = label(c, choice(this, c)).substringBefore(" (") }
            fill()
            column(value, label(getString(if (c === ASPECT) R.string.aspect_short else if (c === QUALITY) R.string.quality_short else c.title), 13f, INK2).sized(-2, -2, top = 3)).apply {
                gravity = Gravity.CENTER
                background = pressable(null)
                setOnClickListener {
                    if (c === ASPECT) { cycleAspect(this@PlayerActivity); return@setOnClickListener fill() }
                    val keys = c.options.keys.toList()
                    choose(getString(c.title), c.options.values.map(::getString), keys.indexOf(choice(this@PlayerActivity, c))) {
                        setChoice(this@PlayerActivity, c, keys[it])
                        carLink?.applyPlayback()
                        fill()
                    }
                }
            }.sized(0, 64, 1f)
        }
        phoneScreen(R.string.player_title, column(
            art.apply { (layoutParams as LinearLayout.LayoutParams).run { gravity = Gravity.CENTER_HORIZONTAL; topMargin = 8.px } },
            View(this).sized(-1, 0, 1f),
            title.sized(-1, -2, top = 16), artist.sized(-1, -2, top = 4), transport.view.sized(-1, -2, top = 10),
            divider().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = 18.px }, row(*cells.toTypedArray()).sized(-1, -2, top = 8),
        ).pad(16, 0, 16, 12), back = R.drawable.p_down)
        watch = CarWatch(car) { p ->
            title.show(p.title ?: getString(R.string.idle_title))
            artist.show(if (p.carOpen) p.artist else getString(R.string.open_car_to_control))
            // A song's cover is square; a video's thumbnail takes the width.
            if (art.tag !== p.art || p.art == null) {
                art.tag = p.art
                art.setImageBitmap(p.art)
                val wide = p.art != null && p.art.width > p.art.height * 1.2
                art.layoutParams.width = if (wide) -1 else 264.px
                art.layoutParams.height = if (wide) 184.px else 264.px
                art.requestLayout()
            }
            transport.show(p)
        }
    }

    override fun onResume() { super.onResume(); watch.start() }
    override fun onPause() { super.onPause(); watch.stop() }
}
