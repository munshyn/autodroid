package com.husny.autodroid

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The song's cover, title, progress and buttons with its lyrics moving along, over YouTube Music's page, on the cover's
 * own colour (approved design, December 2026). Wide: cover on the left, lyrics on the right; narrow (beside another
 * app): a small header over the lyrics. A tap off the buttons calls [onTap].
 */
internal class LyricsPanel(
    ctx: Context, private val onPrevious: () -> Unit, private val onToggle: () -> Unit, private val onNext: () -> Unit,
    private val onTap: () -> Unit,
) {
    private val ui = Handler(Looper.getMainLooper())
    private var narrow: Boolean? = null
    private var lines: List<LyricLine>? = null // null: still looking
    private var baseMs = 0L
    private var baseAt = 0L
    private var durationMs = 0L
    private var playing = false
    private var title = ""
    private var artist = ""
    private var art: Bitmap? = null
    private var at = NONE

    private var cover: ImageView? = null
    private var name: TextView? = null
    private var who: TextView? = null
    private var toggle: ImageButton? = null
    private var done: View? = null
    private var scroller: ScrollView? = null
    private var list: LinearLayout? = null
    private var move: ObjectAnimator? = null

    val view: FrameLayout = object : FrameLayout(ctx) {
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val n = w < dp(600)
            if (n != narrow) post { build(n) }
        }
    }.apply {
        setBackgroundColor(PLAIN_WASH.low)
        visibility = View.GONE
        setOnClickListener { onTap() }
    }

    val shown get() = view.visibility == View.VISIBLE

    private val tick = object : Runnable {
        override fun run() {
            draw()
            if (shown) ui.postDelayed(this, 150)
        }
    }

    fun show(on: Boolean) {
        if (on == shown) return
        view.visibility = if (on) View.VISIBLE else View.GONE
        ui.removeCallbacks(tick)
        if (on) tick.run()
    }

    fun song(title: String, artist: String, durationMs: Long) {
        this.title = title
        this.artist = artist
        this.durationMs = durationMs
        lines = null
        fill()
        words()
    }

    fun art(bmp: Bitmap?) {
        if (bmp === art) return
        art = bmp
        paint()
    }

    fun lyrics(found: List<LyricLine>) { lines = found; words() }

    /** A drag on the car screen: moves lyrics that have no times. */
    fun scroll(dy: Float) { if (untimed) scroller?.scrollBy(0, dy.toInt()) }

    fun position(ms: Long, playing: Boolean) {
        baseMs = ms
        baseAt = SystemClock.elapsedRealtime()
        if (playing != this.playing) { this.playing = playing; fill() }
    }

    fun release() { ui.removeCallbacksAndMessages(null); move?.cancel() }

    private val untimed get() = lines.let { !it.isNullOrEmpty() && !isTimed(it) }

    /** Progress and the line being sung, white and in the middle. */
    private fun draw() {
        val ms = baseMs + if (playing) SystemClock.elapsedRealtime() - baseAt else 0L
        done?.run {
            // Only when it grows by a whole pixel: every change draws the screen again.
            val part = if (durationMs > 0) (ms.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            if (kotlin.math.abs(part - scaleX) * width >= 1f || part == 0f && scaleX != 0f) scaleX = part
        }
        val l = lines
        if (l.isNullOrEmpty() || untimed) return
        val i = lineAt(l, ms)
        if (i == at) return
        val first = at == NONE
        at = i
        val box = list ?: return
        for (n in 0 until box.childCount) (box.getChildAt(n) as TextView).setTextColor(if (n == i) Color.WHITE else if (n < i) PAST else NEXT)
        center(!first)
    }

    private fun center(smooth: Boolean) {
        val box = scroller ?: return
        val line = list?.getChildAt(at.coerceAtLeast(0)) ?: return
        if (box.height == 0 || line.height == 0) return // the layout calls this again
        val y = line.top + line.height / 2 - box.height / 2
        move?.cancel()
        if (smooth && shown) move = ObjectAnimator.ofInt(box, "scrollY", y).setDuration(350).also { it.start() } else box.scrollY = y
    }

    /** One view per line, so a new line only changes colours and scrolls. */
    private fun words() {
        val box = list ?: return
        move?.cancel()
        box.removeAllViews()
        at = NONE
        val l = lines
        val n = narrow == true
        fun add(s: CharSequence, size: Float, color: Int, gap: Int) = box.addView(
            text(size, color, 4, Face.BOLD).apply { text = s; setLineSpacing(0f, 1.05f) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = view.dp(gap); bottomMargin = view.dp(gap) })
        when {
            l.isNullOrEmpty() -> add(view.context.getString(if (l == null) R.string.lyrics_finding else R.string.lyrics_none), if (n) 22f else 26f, SOFT, 0)
            untimed -> l.forEach { add(it.text, if (n) 21f else 26f, 0xF0FFFFFF.toInt(), if (n) 3 else 4) }
            else -> l.forEach { add(it.text.ifEmpty { "\u266A" }, if (n) 25f else 32f, NEXT, if (n) 6 else 8) }
        }
        scroller?.scrollTo(0, 0)
        room()
        draw()
    }

    // Half the height above and below timed lines (and the two short messages): the first and last reach the middle.
    private fun room() {
        val h = scroller?.height ?: return
        val pad = if (untimed) view.dp(24) else h / 2
        list?.let { if (it.paddingTop != pad) it.setPadding(0, pad, 0, pad) }
    }

    private fun fill() {
        name?.text = title
        who?.text = artist
        toggle?.setImageResource(if (playing) R.drawable.p_pause else R.drawable.p_play)
        draw()
    }

    private fun paint() {
        cover?.setImageBitmap(art)
        view.background = washOf(art).gradient(GradientDrawable.Orientation.TL_BR)
    }

    private fun text(size: Float, color: Int, max: Int, face: Face) = TextView(view.context).apply {
        textSize = size
        setTextColor(color)
        maxLines = max
        ellipsize = TextUtils.TruncateAt.END
        typeface = resources.getFont(face.font)
        includeFontPadding = false
    }

    private fun button(icon: Int, main: Boolean, act: () -> Unit) = ImageButton(view.context).apply {
        setImageResource(icon)
        imageTintList = tint(if (main) ON_ACCENT else Color.WHITE)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (main) ACCENT else 0x1FFFFFFF) }
        scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = view.dp(if (main) 17 else 15)
        setPadding(pad, pad, pad, pad)
        setOnClickListener { act() }
    }

    private fun rounded(radius: Int, color: Int) = GradientDrawable().apply { cornerRadius = view.dp(radius).toFloat(); setColor(color) }

    private fun build(n: Boolean) {
        narrow = n
        view.removeAllViews()
        val dp = view::dp
        val art = ImageView(view.context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(8, 0x1FFFFFFF)
            clipToOutline = true
        }.also { cover = it }
        val t = text(if (n) 19f else 23f, Color.WHITE, if (n) 1 else 2, Face.BOLD).also { name = it }
        val a = text(if (n) 15f else 17f, SOFT, 1, Face.BODY).also { who = it; it.setPadding(0, dp(3), 0, 0) }
        val bar = FrameLayout(view.context).apply {
            background = rounded(2, 0x38FFFFFF)
            clipToOutline = true
            addView(View(context).apply { setBackgroundColor(ACCENT); pivotX = 0f; scaleX = 0f }.also { done = it }, FrameLayout.LayoutParams(-1, -1))
        }
        val buttons = LinearLayout(view.context).apply {
            gravity = Gravity.CENTER_VERTICAL
            fun add(b: ImageButton, size: Int, first: Boolean = false) = addView(b, LinearLayout.LayoutParams(dp(size), dp(size)).apply { if (!first) marginStart = dp(18) })
            add(button(R.drawable.p_prev, false, onPrevious), 56, true)
            add(button(R.drawable.p_play, true, onToggle).also { toggle = it }, 64)
            add(button(R.drawable.p_next, false, onNext), 56)
        }
        // Drags come through scroll(): a tap on the words goes on to the panel.
        val words = object : ScrollView(view.context) {
            override fun onInterceptTouchEvent(e: MotionEvent) = false
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent) = false
        }.apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(48))
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { list = it }, FrameLayout.LayoutParams(-1, -2))
            addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) post { room() }
            }
        }.also { scroller = it }
        // The lines moved (new words, new room): the one being sung goes back to the middle.
        list?.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop && !untimed) ui.post { center(false) }
        }
        val column = LinearLayout(view.context)
        if (n) column.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(art, LinearLayout.LayoutParams(dp(56), dp(56)))
                addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0); addView(t); addView(a) })
            })
            addView(words, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(8); bottomMargin = dp(12) })
            addView(buttons, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        } else column.apply {
            setPadding(dp(32), dp(12), dp(32), dp(12))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                addView(art, LinearLayout.LayoutParams(dp(176), dp(176)))
                addView(t, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
                addView(a)
                addView(bar, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(12); bottomMargin = dp(12) })
                addView(buttons)
            }, LinearLayout.LayoutParams(dp(226), -1))
            addView(words, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(38) })
        }
        view.addView(column, FrameLayout.LayoutParams(-1, -1))
        paint()
        fill()
        words()
    }

    private companion object {
        const val NONE = Int.MIN_VALUE
        const val PAST = 0x59FFFFFF
        const val NEXT = 0x73FFFFFF
        const val SOFT = 0xB3FFFFFF.toInt()
    }
}
