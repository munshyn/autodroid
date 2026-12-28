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
 * An open song in the car: its cover and its lyrics moving along, with the title, the time and the buttons as YouTube Music's own app for Android
 * Auto draws them, in the colours of the cover. All of YouTube Music's page is under it.
 */
internal class LyricsPanel(ctx: Context, private val act: Act) {
    interface Act {
        fun previous()
        fun toggle()
        fun next()
        fun close()
        fun to(ms: Long)
    }

    private val ui = Handler(Looper.getMainLooper())
    private var narrow: Boolean? = null
    private var lines: List<LyricLine>? = null // null: still looking
    private var baseMs = 0L
    private var baseAt = 0L
    private var playing = false
    private var title = ""
    private var artist = ""
    private var art: Bitmap? = null
    private var at = NONE

    private var cover: ImageView? = null
    private var name: TextView? = null
    private var who: TextView? = null
    private var toggle: ImageButton? = null
    private var line: TimeLine? = null
    private var time: TextView? = null
    private var length = 0L
    private var accent = PLAIN
    private val blur = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setColorFilter(SCRIM) }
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
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        isClickable = true // nothing of the page is under it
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

    fun song(title: String, artist: String) {
        this.title = title
        this.artist = artist
        lines = null
        failed = false
        starting = false
        fill()
        words()
    }

    /** It didn't start; the large button tries again. */
    var failed = false
        private set
    fun fail() { failed = true; starting = false; playing = false; fill(); words() }

    /** Its button is that of a song that plays before the first sound comes. */
    private var starting = false
    fun starts() { starting = true; fill() }

    fun art(bmp: Bitmap?) {
        if (bmp === art) return
        art = bmp
        accent = accentOf(bmp)
        cover?.setImageBitmap(bmp)
        color()
    }

    fun lyrics(found: List<LyricLine>) { lines = found; words() }

    /** A drag on the car screen: moves lyrics that have no times. */
    fun scroll(dy: Float) { if (untimed) scroller?.scrollBy(0, dy.toInt()) }

    private fun color() {
        blur.setImageBitmap(art?.let { listOf(64, 24, 9, 5).fold(it, ::tiny) })
        toggle?.let { (it.background as GradientDrawable).setColor(accent.light); it.imageTintList = tint(accent.dark) }
        line?.color = accent.light
    }

    fun position(ms: Long, length: Long, playing: Boolean) {
        this.length = length
        baseMs = ms
        baseAt = SystemClock.elapsedRealtime()
        if (playing != this.playing) { this.playing = playing; if (playing) starting = false; fill() }
    }

    fun release() { ui.removeCallbacksAndMessages(null); move?.cancel() }

    private val untimed get() = lines.let { !it.isNullOrEmpty() && !isTimed(it) }

    /** The line being sung, white and in the middle. */
    private fun draw() {
        val ms = baseMs + if (playing) SystemClock.elapsedRealtime() - baseAt else 0L
        line?.at(ms, length)
        times(ms, length).let { if (time?.text?.toString() != it) time?.text = it }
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
            l.isNullOrEmpty() -> add(view.context.getString(if (failed) R.string.song_failed else if (l == null) R.string.lyrics_finding else R.string.lyrics_none), if (n) 22f else 26f, SOFT, 0)
            untimed -> l.forEach { add(it.text, if (n) 21f else 26f, 0xF0FFFFFF.toInt(), if (n) 3 else 4) }
            else -> l.forEach { add(it.text.ifEmpty { "\u266A" }, if (n) 26f else 32f, NEXT, if (n) 6 else 8) }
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
        toggle?.setImageResource(if (playing || starting) R.drawable.p_pause else R.drawable.p_play)
        toggle?.contentDescription = view.context.getString(if (playing || starting) R.string.pause else R.string.play)
        draw()
    }

    private fun text(size: Float, color: Int, max: Int, face: Face) = TextView(view.context).apply {
        textSize = size
        setTextColor(color)
        maxLines = max
        ellipsize = TextUtils.TruncateAt.END
        typeface = resources.getFont(face.font)
        includeFontPadding = false
    }

    private fun button(icon: Int, name: Int, pad: Int, act: () -> Unit) = ImageButton(view.context).apply {
        setImageResource(icon)
        contentDescription = context.getString(name)
        imageTintList = tint(Color.WHITE)
        background = null
        scaleType = ImageView.ScaleType.FIT_CENTER
        view.dp(pad).let { setPadding(it, it, it, it) }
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
        val t = text(if (n) 24f else 26f, Color.WHITE, 1, Face.BODY).also { name = it }
        val a = text(if (n) 18f else 20f, SOFT, 1, Face.BODY).also { who = it }
        val back = button(R.drawable.ic_arrow_back, R.string.back, 18, act::close)
        val progress = LinearLayout(view.context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TimeLine(context, act::to).also { line = it }, LinearLayout.LayoutParams(0, -1, 1f))
            addView(text(19f, SOFT, 1, Face.BODY).also { time = it; it.fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        }
        val buttons = LinearLayout(view.context).apply {
            addView(button(R.drawable.p_play, R.string.play, 17, act::toggle).also { toggle = it; it.background = rounded(32, Color.WHITE) }, LinearLayout.LayoutParams(dp(124), dp(64)))
            addView(button(R.drawable.p_prev, R.string.previous, 17, act::previous), LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginStart = dp(16) })
            addView(button(R.drawable.p_next, R.string.next, 17, act::next), LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginStart = dp(16) })
        }
        // Drags come through scroll(): a tap on the words goes on to the panel.
        val words = object : ScrollView(view.context) {
            override fun onInterceptTouchEvent(e: MotionEvent) = false
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent) = false
        }.apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(if (n) 24 else 36))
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
            setPadding(dp(18), dp(16), dp(18), dp(12))
            addView(LinearLayout(context).apply {
                addView(back, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginStart = -dp(14) })
                addView(art, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginStart = dp(4) })
            })
            addView(t, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(a, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            addView(words, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6) })
            addView(progress, LinearLayout.LayoutParams(-1, dp(48)))
            addView(buttons, LinearLayout.LayoutParams(-2, -2))
        } else column.apply {
            setPadding(dp(16), 0, dp(24), 0)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(16), 0, dp(16))
                // The cover is as large as the height leaves it, but a square.
                addView(LinearLayout(context).apply {
                    addView(back, LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(16) })
                    addView(art, LinearLayout.LayoutParams(0, -1))
                    addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
                        val side = minOf(bottom - top, dp(220))
                        if (art.layoutParams.width != side) post { art.layoutParams = LinearLayout.LayoutParams(side, side).apply { gravity = Gravity.BOTTOM } }
                    }
                }, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(t, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); marginStart = dp(8) })
                addView(a, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2); marginStart = dp(8) })
                addView(progress, LinearLayout.LayoutParams(-1, dp(48)).apply { marginStart = dp(8) })
                addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(8) })
            }, LinearLayout.LayoutParams(dp(300), -1))
            // Below Android Auto's buttons.
            addView(words, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(28); topMargin = dp(84) })
        }
        view.addView(blur, FrameLayout.LayoutParams(-1, -1))
        view.addView(column, FrameLayout.LayoutParams(-1, -1))
        art.setImageBitmap(this.art)
        color()
        fill()
        words()
    }

    private companion object {
        const val SCRIM = 0xBE17181A.toInt()
        const val NONE = Int.MIN_VALUE
        const val PAST = 0x6BFFFFFF
        const val NEXT = 0x8CFFFFFF.toInt()
        const val SOFT = 0xB3FFFFFF.toInt()
    }
}
