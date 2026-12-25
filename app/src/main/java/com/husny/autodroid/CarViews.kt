package com.husny.autodroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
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
    if (bold) typeface = Typeface.DEFAULT_BOLD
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
    Triple(R.string.tip_skip, R.string.tip_skip_how, R.drawable.ic_forward_10),
    Triple(R.string.tip_drag, R.string.tip_drag_how, R.drawable.ic_fast_forward),
    Triple(R.string.tip_bar, R.string.tip_bar_how, R.drawable.ic_skip_next),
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

/** The next turn of the route in Google Maps or Waze, in the corner where reading begins. */
internal class TurnCard(ctx: Context) : Layer(ctx) {
    private val arrow = ImageView(ctx)
    private val app = ImageView(ctx).apply { background = oval(Color.BLACK); setPadding(dp(2), dp(2), dp(2), dp(2)) }
    private val far = words(ctx, 32f, bold = true, lines = 1).steady().apply { includeFontPadding = false; gravity = Gravity.START }
    private val what = words(ctx, 20f, color = 0xDEFFFFFF.toInt()).apply { maxWidth = dp(290); gravity = Gravity.START }
    private val card = box(vertical = false).apply {
        setPaddingRelative(dp(14), dp(12), dp(20), dp(14))
        addView(FrameLayout(ctx).apply {
            addView(arrow, LayoutParams(-1, -1))
            addView(app, LayoutParams(dp(30), dp(30), Gravity.BOTTOM or Gravity.END))
        }, LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginEnd = dp(14) })
        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(far); addView(what) })
    }

    init { addView(card, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { topMargin = dp(12); marginStart = dp(12) }) }

    /** [from]: the icon of the app that has the route. */
    fun show(turn: Turn?, from: Drawable?) {
        turn ?: return leave()
        val new = shown && turn.what != what.text.toString()
        far.text = turn.far
        far.visibility = if (turn.far.isEmpty()) GONE else VISIBLE
        what.text = turn.what
        what.visibility = if (turn.what.isEmpty()) GONE else VISIBLE
        // Maps draws its arrow in black.
        arrow.imageTintList = tint(Color.WHITE)
        if (turn.arrow == null) arrow.setImageResource(Way.of(turn.what).icon) else arrow.setImageIcon(turn.arrow)
        app.setImageDrawable(from)
        app.visibility = if (from == null) GONE else VISIBLE
        appear()
        // Another turn, not just a few metres less: worth a look.
        if (new) card.run {
            pivotX = if (layoutDirection == LAYOUT_DIRECTION_RTL) width.toFloat() else 0f
            pivotY = 0f
            scaleX = 0.96f
            scaleY = 0.96f
            animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        }
    }
}
