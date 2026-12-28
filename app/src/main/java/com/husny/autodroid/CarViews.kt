package com.husny.autodroid

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

// What the app draws over the page in the car: white on dark boxes with round corners, no text smaller than 20 sp.
// None of it takes a touch: those come through CarPage.

internal const val DIM = 0xB3FFFFFF.toInt()
private const val DARK = 0xCC000000.toInt()

internal fun words(ctx: Context, size: Float, text: Int = 0, color: Int = Color.WHITE, bold: Boolean = false, lines: Int = 2) = TextView(ctx).apply {
    if (text != 0) setText(text)
    textSize = size
    setTextColor(color)
    typeface = resources.getFont((if (bold) Face.BOLD else Face.LIGHT).font)
    gravity = Gravity.CENTER
    maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
}

/** Digits that change without the text getting wider. */
private fun TextView.steady() = apply { fontFeatureSettings = "tnum" }

internal fun glyph(ctx: Context, icon: Int = 0) = ImageView(ctx).apply { if (icon != 0) setImageResource(icon); imageTintList = tint(Color.WHITE) }

private fun oval(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

/** A layer over the whole page that comes and goes. */
internal abstract class Layer(ctx: Context) : FrameLayout(ctx) {
    init { visibility = GONE }

    val shown get() = visibility == VISIBLE

    protected fun box(vertical: Boolean = true) = LinearLayout(context).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(24), dp(16), dp(24), dp(18))
        background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(DARK) }
    }

    protected fun appear(ms: Long = 180) {
        animate().cancel()
        if (!shown) alpha = 0f
        visibility = VISIBLE
        animate().alpha(1f).setDuration(ms).start()
    }

    open fun leave() { if (shown) animate().alpha(0f).setDuration(180).withEndAction { visibility = GONE }.start() }

    // Of the view itself, so it ends with it.
    private val later = Runnable { leave() }
    protected fun leaveAfter(ms: Long) { removeCallbacks(later); postDelayed(later, ms) }
}

/** A thin bar, [part] of it full. */
private class Meter(ctx: Context) : FrameLayout(ctx) {
    private val full = View(ctx).apply { setBackgroundColor(Color.WHITE) }

    init {
        setBackgroundColor(0x4DFFFFFF)
        addView(full, LayoutParams(-1, -1))
    }

    fun show(part: Float) {
        full.animate().cancel()
        full.pivotX = if (layoutDirection == LAYOUT_DIRECTION_RTL) dp(WIDTH).toFloat() else 0f
        full.scaleX = part
    }

    fun empty(ms: Long) {
        show(1f)
        full.animate().scaleX(0f).setDuration(ms).setInterpolator(LinearInterpolator()).start()
    }

    fun into(box: LinearLayout) = box.addView(this, LinearLayout.LayoutParams(dp(WIDTH), dp(6)).apply { topMargin = dp(12) })

    private companion object { const val WIDTH = 240 }
}

/** The seconds that double taps skipped, in a half circle on the side they were on. Taps within a second add up. */
internal class SkipFlash(ctx: Context) : Layer(ctx) {
    private val moon = View(ctx).apply { background = oval(0x99000000.toInt()) }
    private val arrow = glyph(ctx)
    private val count = words(ctx, 20f, bold = true)
    private val label = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(arrow, LinearLayout.LayoutParams(dp(56), dp(56)))
        addView(count)
    }
    private var sum = 0
    private var last = 0L

    init {
        addView(moon)
        addView(label)
    }

    /** [covered]: how much of the page the car's buttons cover on that side. */
    fun show(seconds: Int, covered: Int, now: Long) {
        sum = sum(sum, last, seconds, now)
        last = now
        // The side of the finger, in every language.
        val left = sum < 0
        val side = Gravity.CENTER_VERTICAL or if (left) Gravity.LEFT else Gravity.RIGHT
        fun at(w: Int, h: Int, margin: Int) = LayoutParams(w, h, side).apply { if (left) leftMargin = margin else rightMargin = margin }
        val page = parent as View // this has no size before it was seen once
        val wide = page.width * 2 / 5
        val out = page.width / 8
        val clear = covered.coerceIn(0, page.width / 4)
        moon.layoutParams = at(wide, page.height * 8 / 5, -out)
        label.layoutParams = at(wide - out - clear, -2, clear)
        arrow.setImageResource(if (left) R.drawable.ic_rewind else R.drawable.ic_fast_forward)
        count.text = context.getString(R.string.seconds, abs(sum))
        appear(120)
        if (sum != seconds) {
            label.scaleX = 1.15f
            label.scaleY = 1.15f
            label.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        leaveAfter(600)
    }

    companion object {
        fun sum(before: Int, at: Long, seconds: Int, now: Long) = if (now - at <= 1000 && before.compareTo(0) == seconds.compareTo(0)) before + seconds else seconds
    }
}

/** Where a drag on a video would take it. */
internal class SeekPanel(ctx: Context) : Layer(ctx) {
    private val time = words(ctx, 32f, bold = true, lines = 1).steady()
    private val jump = words(ctx, 20f, color = DIM, lines = 1).steady()
    private val meter = Meter(ctx)

    init { addView(box().apply { addView(time); addView(jump); meter.into(this) }, LayoutParams(-2, -2, Gravity.CENTER)) }

    fun show(to: Long, from: Long, length: Long) {
        val (a, b) = text(to, from, length)
        time.text = a
        jump.text = b
        meter.show(to.toFloat() / length)
        visibility = VISIBLE
    }

    override fun leave() { visibility = GONE }

    companion object {
        fun text(to: Long, from: Long, length: Long): Pair<String, String> {
            val seconds = to / 1000 - from / 1000
            return "${clock(to / 1000)} / ${clock(length / 1000)}" to (if (seconds < 0) "-" else "+") + clock(abs(seconds))
        }
    }
}

/** A video has ended: [MS] until the start page comes. */
internal class HomePanel(ctx: Context) : Layer(ctx) {
    private val where = words(ctx, 24f, bold = true).apply { maxWidth = dp(420) }
    private val meter = Meter(ctx)
    private val box = box().apply {
        addView(where)
        addView(words(ctx, 20f, R.string.now_tap, DIM).apply { maxWidth = dp(420) })
        meter.into(this)
    }

    init { addView(box); place(false) }

    fun show(page: String) {
        where.text = context.getString(R.string.back_to, page)
        meter.empty(MS)
        appear()
    }

    override fun leave() { visibility = GONE }

    /** At the bottom ([low]) while the drive cover's words are in the middle. */
    fun place(low: Boolean) {
        box.layoutParams = LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or if (low) Gravity.BOTTOM else Gravity.CENTER_VERTICAL).apply { bottomMargin = if (low) dp(8) else 0 }
    }

    companion object { const val MS = 5000L }
}

/** What a finger can do to a video, for which there are no buttons: what, how, and an icon. */
internal val GESTURES = listOf(
    Triple(R.string.tip_tap, R.string.tip_tap_how, R.drawable.ic_pause),
    Triple(R.string.tip_skip, R.string.tip_skip_how, R.drawable.ic_forward_10),
    Triple(R.string.tip_drag, R.string.tip_drag_how, R.drawable.ic_fast_forward),
)

/** Tells of the gestures at the first videos, until somebody touches the screen. */
internal class Tips(ctx: Context) : Layer(ctx) {
    init {
        addView(box().apply {
            for ((what, how, icon) in GESTURES) addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
                addView(glyph(ctx, icon), LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(16) })
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    for (line in listOf(words(ctx, 20f, what, bold = true, lines = 1), words(ctx, 20f, how, DIM, lines = 1))) addView(line.apply { gravity = Gravity.START })
                })
            }, LinearLayout.LayoutParams(-1, -2))
        }, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(16), 0, dp(16), dp(16)) })
    }

    fun show() {
        appear(240)
        leaveAfter(8000)
    }

    companion object {
        /** Whether it is time for them: once with each of the first three car screens, since passengers and drivers change. */
        fun due(s: android.content.SharedPreferences): Boolean {
            val before = s.getInt("gestureHints", if (s.getBoolean("gestureHintShown", false)) 1 else 0)
            if (before < 3) s.edit().putInt("gestureHints", before + 1).apply()
            return before < 3
        }
    }
}

/** In place of the picture while the car drives, for who chose that. The sound goes on. */
internal class DriveCover(ctx: Context) : Layer(ctx) {
    private val art = ImageView(ctx)
    private val title = words(ctx, 24f)

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(32), 0, dp(32), 0)
            addView(art, LinearLayout.LayoutParams(dp(320), dp(180)))
            addView(title.apply { setPadding(0, dp(24), 0, dp(8)) })
            addView(words(ctx, 20f, R.string.moving_now, DIM))
        }, LayoutParams(-1, -2, Gravity.CENTER))
    }

    fun show(on: Boolean, name: String, picture: Bitmap?) {
        visibility = if (on) VISIBLE else GONE
        title.text = name
        if (picture == null) art.setImageResource(R.drawable.ic_headphones) else art.setImageBitmap(picture)
        art.imageTintList = if (picture == null) tint(Color.WHITE) else null
    }

    /** Without the picture there is room below for HomePanel. */
    fun room(wanted: Boolean) { art.visibility = if (wanted) GONE else VISIBLE }
}

/** The song that plays while one looks through YouTube Music's lists: its cover, round, in the corner. A tap opens it. */
internal class SongBubble(ctx: Context) : FrameLayout(ctx) {
    private val art = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = oval(0xFF303134.toInt())
        clipToOutline = true
    }
    private val ring = FrameLayout(ctx).apply {
        background = oval(Color.WHITE)
        elevation = dp(8).toFloat()
        setPadding(dp(3), dp(3), dp(3), dp(3))
        addView(art, LayoutParams(-1, -1))
    }

    init {
        visibility = GONE
        addView(ring, LayoutParams(dp(SIZE), dp(SIZE), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(16); marginEnd = dp(16) })
        art(null)
    }

    fun art(cover: Bitmap?) {
        val none = cover == null
        (ring.background as GradientDrawable).setColor(accentOf(cover).light)
        val pad = if (none) dp(20) else 0
        art.setPadding(pad, pad, pad, pad)
        art.imageTintList = if (none) tint(Color.WHITE) else null
        if (none) art.setImageResource(R.drawable.ic_headphones) else art.setImageBitmap(cover)
    }

    fun show(on: Boolean) { visibility = if (on) VISIBLE else GONE }

    /** Whether [x], [y] of the page is on it, or so near that nothing else is meant. */
    fun at(x: Float, y: Float) = visibility == VISIBLE && x >= ring.left - dp(8) && x <= ring.right + dp(8) && y >= ring.top - dp(8) && y <= ring.bottom + dp(8)

    private companion object { const val SIZE = 76 }
}

/** "0:17 / 2:43". */
internal fun times(ms: Long, length: Long) = clock(ms / 1000) + " / " + clock(length / 1000)

/** How far a song is, as YouTube Music's app for Android Auto draws it; [round]: a video, as YouTube does. A finger on it tells [to] a moment. */
@SuppressLint("ViewConstructor")
internal class TimeLine(ctx: Context, private val to: (Long) -> Unit = {}, private val round: Boolean = false) : View(ctx) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var part = 0f
    private var length = 0L
    var color = Color.WHITE
        set(c) { field = c; invalidate() }

    fun at(ms: Long, length: Long) {
        this.length = length
        val now = if (length > 0) (ms.toFloat() / length).coerceIn(0f, 1f) else 0f
        // Only what moves it by a pixel is worth drawing.
        if ((now * width).toInt() != (part * width).toInt() || now == 0f) { part = now; invalidate() }
    }

    override fun onDraw(c: Canvas) {
        val y = height / 2f
        val r = dp(2).toFloat()
        val x = part * width
        fun bar(from: Float, end: Float, high: Float, color: Int) { pen.color = color; c.drawRoundRect(from, y - high, end, y + high, r, r, pen) }
        bar(0f, width.toFloat(), r, 0x4DFFFFFF)
        bar(0f, x, r, color)
        if (round) return c.drawCircle(x.coerceIn(3 * r, width - 3 * r), y, 3 * r, pen)
        bar(width - 2 * r, width.toFloat(), r, color)
        x.coerceIn(r, width - r).let { bar(it - r, it + r, dp(12).toFloat(), color) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP && length > 0) to((e.x / width * length).toLong().coerceIn(0, length))
        return true
    }
}

/** Over a song's video: what YouTube has over its own, as long as the car's buttons are up. */
internal class VideoStrip(ctx: Context) : FrameLayout(ctx) {
    private val name = words(ctx, 24f, lines = 1).apply { gravity = Gravity.START; typeface = resources.getFont(Face.BODY.font) }
    private val who = words(ctx, 16f, color = DIM, lines = 1).apply { gravity = Gravity.START }
    private val time = words(ctx, 18f, lines = 1).steady()
    private val line = TimeLine(ctx, round = true).apply { color = 0xFFFF0033.toInt() }
    private val back = glyph(ctx, R.drawable.ic_arrow_back).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); background = oval(0x80000000.toInt()) }
    private var ms = 0L
    private var since = 0L
    private var length = 0L
    private var going = false
    private val tick = object : Runnable { override fun run() { draw(); if (visibility == VISIBLE) postDelayed(this, 500) } }

    init {
        visibility = GONE
        addView(back, LayoutParams(dp(56), dp(56)).apply { topMargin = dp(16); marginStart = dp(16) })
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(48), dp(12), 0)
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0xB3000000.toInt()))
            addView(name)
            addView(who)
            addView(time, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8); marginStart = dp(22) })
            addView(line, LinearLayout.LayoutParams(-1, dp(44)).apply { marginStart = dp(18); marginEnd = dp(18) })
        }, LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    fun song(title: String, artist: String) { name.text = title; who.text = artist }

    fun position(ms: Long, length: Long, playing: Boolean) { this.ms = ms; this.length = length; going = playing; since = SystemClock.elapsedRealtime() }

    private fun draw() {
        val now = ms + if (going) SystemClock.elapsedRealtime() - since else 0
        line.at(now, length)
        time.text = times(now, length)
    }

    fun show(on: Boolean) {
        if (on == (visibility == VISIBLE)) return
        visibility = if (on) VISIBLE else GONE
        removeCallbacks(tick)
        if (on) tick.run()
    }

    fun onBack(x: Float, y: Float) = visibility == VISIBLE && x <= back.right + dp(8) && y <= back.bottom + dp(8)

    /** Where a finger may be to mean a moment, from [left], [top] of the screen; null while it isn't there. */
    fun bar(left: Int, top: Int): Box? {
        if (visibility != VISIBLE || line.width == 0) return null
        val y = top + (line.parent as View).top + line.top
        return Box(left + line.left, y, left + line.right, y + line.height)
    }
}

/** A line of [Menu]: [value] is what it is set to now; [on]: one is there already. */
internal class MenuItem(val icon: Int, val name: String, val value: String? = null, val on: Boolean = false, val act: () -> Unit)

/**
 * The list under one of the car's buttons. Android Auto's own buttons open none, so it is drawn on the page, below where they are: circles of
 * 64 dp, 76 dp apart, from the end of the top edge.
 */
internal class Menu(ctx: Context) : Layer(ctx) {
    private val list = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0xFA202124.toInt()) }
        elevation = dp(8).toFloat()
    }
    private var items = emptyList<MenuItem>()
    private var of = -1

    init { addView(list) }

    /** Opens [new] under button [n] of [all], or closes it if it is that one's already. [height]: of the page. */
    fun toggle(n: Int, all: Int, new: List<MenuItem>, height: Int) {
        if (shown && of == n) return leave()
        of = n
        items = new
        list.removeAllViews()
        val room = height - dp(TOP) - dp(20)
        val high = minOf(dp(56), room / new.size)
        for (item in new) list.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            if (item.on) background = GradientDrawable().apply { cornerRadius = dp(11).toFloat(); setColor(0x24FFFFFF) }
            addView(glyph(context, item.icon), LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(14) })
            addView(words(context, 20f, lines = 1).apply { text = item.name; gravity = Gravity.START }, LinearLayout.LayoutParams(0, -2, 1f))
            if (item.value != null) addView(words(context, 18f, color = DIM, lines = 1).apply { text = item.value }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        }, LinearLayout.LayoutParams(-1, high))
        // As far to the end as its button, unless that leaves too little of it on the page.
        val wide = dp(if (new.any { it.value != null }) 300 else 250)
        val end = (dp(12) + (all - 1 - n) * dp(76)).coerceAtMost(((parent as View).width - wide - dp(8)).coerceAtLeast(0))
        list.layoutParams = LayoutParams(wide, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(TOP); marginEnd = end }
        appear(120)
        leaveAfter(12_000)
    }

    /** A finger at [x], [y] of the page: on one of its lines, or beside it, which closes it. */
    fun tap(x: Float, y: Float) {
        leave()
        if (x < list.left || x > list.right) return
        for (i in items.indices) list.getChildAt(i)?.let { if (y >= list.top + it.top && y < list.top + it.bottom) return items[i].act() }
    }

    override fun leave() { of = -1; visibility = GONE }

    private companion object { const val TOP = 84 }
}
