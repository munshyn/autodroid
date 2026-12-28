package com.husny.autodroid

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.session.MediaController
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

// The phone as a trackpad for a website on the car's screen. Android Auto tells the app too little of a finger there: a site's menus, sliders and
// lists don't move with it. Here all of the finger is known, and the page gets it as touches of its own.

/** What fingers on the trackpad mean. Distances in dp, moments in ms. */
internal class PadTouch(private val slop: Float, private val hand: Hand) {
    interface Hand {
        fun move(dx: Float, dy: Float)
        fun tap()
        /** The finger has rested: from now on it is on the page, until [lift]. */
        fun hold()
        fun lift()
        fun scroll(dx: Float, dy: Float)
    }

    private enum class Is { UP, DOWN, MOVING, HOLDING, SCROLLING }

    private var now = Is.UP
    private var fingers = 0
    private var x = 0f
    private var y = 0f
    private var at = 0L

    fun down(x: Float, y: Float, at: Long) { now = Is.DOWN; fingers = 1; rest(x, y, at) }

    /** There are [count] fingers now, their middle at [x], [y]. */
    fun count(count: Int, x: Float, y: Float, at: Long) {
        fingers = count
        if (count > 1 && now != Is.HOLDING) now = Is.SCROLLING
        rest(x, y, at)
    }

    fun move(x: Float, y: Float, at: Long) {
        val dx = x - this.x
        val dy = y - this.y
        val far = hypot(dx, dy)
        when (now) {
            Is.UP -> return
            // From here on, not from where it came down: the pointer doesn't jump.
            Is.DOWN -> if (far < slop) return else now = Is.MOVING
            Is.MOVING, Is.HOLDING -> gain(far, at - this.at).let { hand.move(dx * it, dy * it) }
            Is.SCROLLING -> if (fingers > 1) hand.scroll(dx, dy) // the last finger to leave moves nothing
        }
        rest(x, y, at)
    }

    /** The finger has been there for a while; true if it hasn't moved, and holds now. */
    fun held(): Boolean {
        if (now != Is.DOWN) return false
        now = Is.HOLDING
        hand.hold()
        return true
    }

    fun up() {
        val was = now
        now = Is.UP
        if (was == Is.DOWN) hand.tap() else if (was == Is.HOLDING) hand.lift()
    }

    fun cancel() { if (now == Is.HOLDING) hand.lift(); now = Is.UP }

    private fun rest(x: Float, y: Float, at: Long) { this.x = x; this.y = y; this.at = at }

    companion object {
        /** A slow finger is exact, a fast one crosses the car's screen at once. */
        fun gain(way: Float, ms: Long) = 1.2f + (way / ms.coerceAtLeast(1) * 1.3f).coerceAtMost(2.4f)
    }
}

/** The ring on the car's page that the trackpad moves, and its finger there: [stack] is what it touches. */
internal class Pointer(ctx: Context, private val stack: ViewGroup) : View(ctx) {
    private fun oval(fill: Int, edge: Int, width: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill); setStroke(dp(width), edge) }
    // Dark around cream: it is seen on a white page and on a black one.
    private fun ring(fill: Int) = LayerDrawable(arrayOf(oval(0, 0x99000000.toInt(), 2), oval(fill, ACCENT, 3))).apply { setLayerInset(1, dp(2), dp(2), dp(2), dp(2)) }
    private val open = ring(0x40F6EBD8)
    private val pressed = ring(ACCENT)
    private val size = dp(30)
    private var x = -1f
    private var y = 0f
    private var downAt = 0L // 0: its finger isn't on the page
    private val hide = Runnable { if (downAt == 0L) animate().alpha(0f).setDuration(200) }
    private val release = Runnable { background = open }

    init {
        background = open
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = FrameLayout.LayoutParams(size, size)
    }

    fun show(on: Boolean) {
        if (on == (visibility == VISIBLE)) return
        lift()
        visibility = if (on) VISIBLE else GONE
        if (on) { if (x < 0 && stack.width > 0) { x = stack.width / 2f; y = stack.height / 2f }; place() } else { removeCallbacks(hide); animate().cancel() }
    }

    /** Seen again, and for a few seconds more: it isn't to stay on a video. */
    private fun place() {
        // The page may have become smaller, beside another app.
        x = x.coerceIn(0f, maxOf(1f, stack.width - 1f))
        y = y.coerceIn(0f, maxOf(1f, stack.height - 1f))
        translationX = x - size / 2
        translationY = y - size / 2
        animate().cancel()
        alpha = 1f
        removeCallbacks(hide)
        postDelayed(hide, SEEN_MS)
    }

    fun move(dx: Float, dy: Float) {
        x += dp(1) * dx
        y += dp(1) * dy
        place()
        if (downAt != 0L) touch(MotionEvent.ACTION_MOVE)
    }

    fun tap() { hold(); lift() }

    fun hold() {
        place()
        removeCallbacks(release)
        background = pressed
        downAt = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN)
    }

    fun lift() {
        if (downAt == 0L) return
        touch(MotionEvent.ACTION_UP)
        downAt = 0
        postDelayed(release, 140)
    }

    private fun touch(what: Int) = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), what, x, y, 0).run { stack.dispatchTouchEvent(this); recycle() }

    /** As the wheel of a mouse: it moves whatever is under the ring, a list or a menu too. The content goes with the fingers. */
    fun scroll(dx: Float, dy: Float) {
        place()
        val wheel = ViewConfiguration.get(context)
        val now = SystemClock.uptimeMillis()
        val finger = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val at = arrayOf(MotionEvent.PointerCoords().apply {
            x = this@Pointer.x
            y = this@Pointer.y
            setAxisValue(MotionEvent.AXIS_VSCROLL, dp(1) * dy * SCROLL / wheel.scaledVerticalScrollFactor)
            setAxisValue(MotionEvent.AXIS_HSCROLL, -dp(1) * dx * SCROLL / wheel.scaledHorizontalScrollFactor)
        })
        MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, finger, at, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0).run { stack.dispatchGenericMotionEvent(this); recycle() }
    }

    private companion object {
        const val SEEN_MS = 4000L
        const val SCROLL = 2.2f
    }
}

/** The pad itself, with what fingers can do on it written there. */
private class Pad(ctx: Context, private val touch: PadTouch) : FrameLayout(ctx) {
    private val density = resources.displayMetrics.density
    private val holds = Runnable { if (touch.held()) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

    init {
        background = box(RAISED, 24)
        contentDescription = context.getString(R.string.trackpad)
        val hints = listOf(R.string.pad_move, R.string.pad_tap, R.string.pad_scroll, R.string.pad_drag).map { ctx.label(ctx.getString(it), 15f, INK2, Face.LIGHT).apply { gravity = Gravity.CENTER }.sized(-1, -2, top = 10) }
        addView(ctx.column(*hints.toTypedArray()).pad(24, 0), LayoutParams(-1, -2, Gravity.CENTER))
    }

    // At the edges Android would take the finger for "back".
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); systemGestureExclusionRects = listOf(Rect(0, 0, width, height)) }

    override fun onInterceptTouchEvent(e: MotionEvent) = true

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // The middle of all fingers that stay.
        val gone = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
        val all = (0 until e.pointerCount).filter { it != gone }
        val x = all.map(e::getX).average().toFloat() / density
        val y = all.map(e::getY).average().toFloat() / density
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touch.down(x, y, e.eventTime); postDelayed(holds, HOLD_MS) }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> { removeCallbacks(holds); touch.count(all.size, x, y, e.eventTime) }
            MotionEvent.ACTION_MOVE -> touch.move(x, y, e.eventTime)
            MotionEvent.ACTION_UP -> { removeCallbacks(holds); touch.up() }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(holds); touch.cancel() }
        }
        return true
    }

    private companion object { const val HOLD_MS = 350L }
}

/** The trackpad's screen. It closes by itself once the car has no website any more. */
class TrackpadActivity : Activity() {
    private lateinit var watch: CarWatch
    private lateinit var about: TextView
    private lateinit var field: EditText
    private lateinit var line: View
    private var fill: ((String) -> Unit)? = null // the page's text box that was touched last
    private var begun = 0L
    private var found = false // the car has had a website since the trackpad opened

    private val page get() = Car.screen?.site
    /** The page while somebody sees it: nothing is touched behind another app. */
    private val shown get() = page?.takeIf { it.seen }

    override fun finish() { super.finish(); slides(false) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        slides()
        about = label("", 13f, SOFT, lines = 2)
        val pad = Pad(this, PadTouch(ViewConfiguration.get(this).scaledTouchSlop / resources.displayMetrics.density, object : PadTouch.Hand {
            override fun move(dx: Float, dy: Float) { shown?.pointer?.move(dx, dy) }
            override fun tap() { shown?.padTap() }
            override fun hold() { shown?.pointer?.hold() }
            override fun lift() { page?.pointer?.lift() }
            override fun scroll(dx: Float, dy: Float) { shown?.pointer?.scroll(dx, dy) }
        }))
        field = EditText(this).apply {
            background = null
            textSize = 16f
            setTextColor(INK)
            setHintTextColor(INK2)
            typeface = resources.getFont(Face.BODY.font)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(0, 0, 0, 0)
            setOnEditorActionListener { _, _, _ -> true.also { fill?.invoke(text.toString()); write(false) } }
        }
        line = row(field.sized(0, -1, 1f), iconButton(R.drawable.p_x, R.string.close, 48, 20, color = INK2) { write(false) }).pad(16, 0, 2, 0).apply { background = box(RAISED); visibility = View.GONE }
        begun = SystemClock.uptimeMillis()
        setContentView(column(
            row(iconButton(R.drawable.p_down, R.string.back) { finish() }, column(label(getString(R.string.trackpad), 22f, face = Face.HEAD, lines = 1), about.sized(-2, -2, top = 2)).sized(0, -2, 1f, start = 4)).pad(4, 0).sized(-1, 56),
            column(
                pad.sized(-1, 0, 1f, top = 8), line.sized(-1, 52, top = 8),
                row(
                    key(R.drawable.p_back, R.string.back) { shown?.back() }, key(R.drawable.p_home, R.string.home) { shown?.home() }, key(R.drawable.p_retry, R.string.refresh) { shown?.reload() },
                ).sized(-1, 64, top = 8),
            ).pad(16, 0, 16, 12).sized(-1, 0, 1f),
        ).apply { setBackgroundColor(BG) })
        watch = CarWatch(MediaController(this, Car.session(this).sessionToken)) { show() }
    }

    private fun key(icon: Int, name: Int, act: () -> Unit): ViewGroup = column(icon(icon), label(getString(name), 13f, lines = 1).sized(-2, -2, top = 4)).apply {
        gravity = Gravity.CENTER
        isFocusable = true
        contentDescription = getString(name)
        background = pressable(null)
        setOnClickListener { act() }
    }.sized(0, -1, 1f)

    private fun show() {
        // It opens along with the website that was chosen on the phone, which the car may not have yet.
        val waits = Car.upcoming?.let(Links::isSite) == true
        if (waits) about.show(getString(if (Car.behind) R.string.tap_card else R.string.waiting))
        val p = page ?: return if (waits) Unit else if (found || SystemClock.uptimeMillis() - begun > 5000) finish() else Unit
        found = true
        about.show(if (p.seen) getString(R.string.pad_on, Links.site(p.url)) else getString(R.string.tap_card))
        p.pointer.show(p.seen)
    }

    /** A text box of the page was touched: the phone's keyboard is for it. */
    private fun asked(what: String, words: String, fill: (String) -> Unit) {
        this.fill = fill
        field.hint = what.ifEmpty { getString(R.string.pad_text) }
        field.setText(words)
        field.setSelection(field.length())
        write(true)
    }

    private fun write(on: Boolean) {
        val keys = getSystemService(InputMethodManager::class.java)
        line.visibility = if (on) View.VISIBLE else View.GONE
        if (on) { field.requestFocus(); field.post { keys.showSoftInput(field, 0) } } else { keys.hideSoftInputFromWindow(field.windowToken, 0); field.clearFocus() }
    }

    override fun onResume() {
        super.onResume()
        Car.typing = ::asked
        watch.start()
    }

    override fun onPause() {
        super.onPause()
        Car.typing = null
        watch.stop()
        page?.pointer?.show(false)
    }
}
