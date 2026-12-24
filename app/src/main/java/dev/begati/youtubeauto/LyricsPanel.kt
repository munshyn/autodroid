package dev.begati.youtubeauto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The song's cover, title and buttons with its lyrics moving along, over YouTube Music's page. Wide: cover on the left,
 * lyrics on the right; narrow (beside the map): a small header over the lyrics. A tap off the buttons calls [onTap].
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
    private var playing = false
    private var title = ""
    private var artist = ""
    private var art: Bitmap? = null
    private var at = Int.MIN_VALUE

    private var cover: ImageView? = null
    private var name: TextView? = null
    private var who: TextView? = null
    private var toggle: ImageButton? = null
    private var before: TextView? = null
    private var now: TextView? = null
    private var after: TextView? = null
    private var plain: android.widget.ScrollView? = null
    private var plainText: TextView? = null
    private var timedBox: View? = null

    val view: FrameLayout = object : FrameLayout(ctx) {
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val n = w < dp(600)
            if (n != narrow) post { build(n) }
        }
    }.apply {
        setBackgroundColor(Color.BLACK)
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

    fun song(title: String, artist: String) {
        this.title = title
        this.artist = artist
        art = null
        lines = null
        at = Int.MIN_VALUE
        fill()
    }

    fun art(bmp: Bitmap?) { art = bmp; cover?.setImageBitmap(bmp) }

    fun lyrics(found: List<LyricLine>) { lines = found; at = Int.MIN_VALUE; plain?.scrollTo(0, 0); draw() }

    /** A drag on the car screen: moves lyrics that have no times. */
    fun scroll(dy: Float) { plain?.scrollBy(0, dy.toInt()) }

    fun position(ms: Long, playing: Boolean) {
        baseMs = ms
        baseAt = SystemClock.elapsedRealtime()
        if (playing != this.playing) { this.playing = playing; fill() }
    }

    fun release() = ui.removeCallbacksAndMessages(null)

    private fun draw() {
        val l = lines
        val untimed = !l.isNullOrEmpty() && !isTimed(l)
        plain?.visibility = if (untimed) View.VISIBLE else View.GONE
        timedBox?.visibility = if (untimed) View.GONE else View.VISIBLE
        if (untimed) {
            if (at != PLAIN) { at = PLAIN; plainText?.text = l!!.joinToString("\n") { it.text } }
            return
        }
        val i = if (l.isNullOrEmpty()) -1 else lineAt(l, baseMs + if (playing) SystemClock.elapsedRealtime() - baseAt else 0L)
        if (i == at) return
        at = i
        if (l.isNullOrEmpty()) {
            before?.text = ""
            now?.setText(if (l == null) R.string.lyrics_finding else R.string.lyrics_none)
            now?.alpha = 0.6f
            after?.text = ""
            return
        }
        now?.alpha = 1f
        before?.text = l.getOrNull(i - 1)?.text.orEmpty()
        now?.text = l.getOrNull(i)?.text.orEmpty().ifEmpty { "\u266A" }
        after?.text = l.drop(i + 1).filter { it.text.isNotEmpty() }.take(3).joinToString("\n") { it.text }
    }

    private fun fill() {
        name?.text = title
        who?.text = artist
        cover?.setImageBitmap(art)
        toggle?.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow)
        draw()
    }

    private fun text(size: Float, color: Int, max: Int, bold: Boolean = false) = TextView(view.context).apply {
        textSize = size
        setTextColor(color)
        maxLines = max
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(icon: Int, main: Boolean, act: () -> Unit) = ImageButton(view.context).apply {
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(if (main) Color.BLACK else Color.WHITE)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (main) ICE else 0xFF26282B.toInt()) }
        scaleType = ImageView.ScaleType.CENTER
        setOnClickListener { act() }
    }

    private fun build(n: Boolean) {
        narrow = n
        view.removeAllViews()
        val dp = view::dp
        val art = ImageView(view.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF1E2023.toInt()) }.also { cover = it }
        val t = text(if (n) 17f else 20f, Color.WHITE, if (n) 1 else 2, true).also { name = it }
        val a = text(if (n) 14f else 16f, MUTED, 1).also { who = it }
        val buttons = LinearLayout(view.context).apply {
            gravity = Gravity.CENTER_VERTICAL
            fun add(b: ImageButton, first: Boolean = false) = addView(b, LinearLayout.LayoutParams(dp(54), dp(54)).apply { if (!first) marginStart = dp(12) })
            add(button(R.drawable.ic_skip_previous, false, onPrevious), true)
            add(button(R.drawable.ic_play_arrow, true, onToggle).also { toggle = it })
            add(button(R.drawable.ic_skip_next, false, onNext))
        }
        val words = LinearLayout(view.context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(if (n) 16f else 19f, 0xFF6B6E72.toInt(), 1).also { before = it })
            addView(text(if (n) 27f else 34f, Color.WHITE, 3, true).also { now = it }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(10) })
            addView(text(if (n) 17f else 21f, 0xFFA3A6AA.toInt(), if (n) 3 else 4).also { after = it; it.setLineSpacing(0f, 1.25f) })
        }
        timedBox = words
        val lyricsBox = FrameLayout(view.context).apply {
            addView(words, FrameLayout.LayoutParams(-1, -1))
            addView(android.widget.ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                isVerticalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(40))
                visibility = View.GONE
                addView(text(if (n) 19f else 23f, 0xFFE4E6E8.toInt(), Int.MAX_VALUE).also { plainText = it; it.setLineSpacing(0f, 1.35f); it.setPadding(0, dp(12), 0, dp(40)) })
            }.also { plain = it }, FrameLayout.LayoutParams(-1, -1))
        }
        val column = LinearLayout(view.context)
        if (n) column.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(art, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0); addView(t); addView(a) })
            })
            addView(lyricsBox, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(buttons, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        } else column.apply {
            setPadding(dp(24), dp(20), dp(24), dp(20))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                addView(art, LinearLayout.LayoutParams(dp(170), dp(170)))
                addView(t, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
                addView(a)
                addView(buttons, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
            }, LinearLayout.LayoutParams(dp(210), -1))
            addView(lyricsBox, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(28) })
        }
        view.addView(column, FrameLayout.LayoutParams(-1, -1))
        at = Int.MIN_VALUE
        fill()
    }

    private companion object {
        const val ICE = 0xFFCFE3EA.toInt()
        const val PLAIN = -2
        const val MUTED = 0xFF9A9DA1.toInt()
    }
}
