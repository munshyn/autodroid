package com.husny.autodroid

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

// The phone app's look (approved design, December 2026): black, the player as YouTube Music has it,
// one cream accent for what is live or primary, Roboto as in YouTube's own pages. Built from plain views; sizes in dp.
internal const val BG = 0xFF000000.toInt()
internal const val PANEL = 0xFF0B0C0D.toInt()
internal const val RAISED = 0xFF1A1D20.toInt()
internal const val LINE = 0xFF2C3034.toInt()
internal const val INK = 0xFFECE6DA.toInt()
internal const val INK2 = 0xFFA8A49B.toInt()
internal const val ACCENT = 0xFFF6EBD8.toInt()
internal const val ON_ACCENT = 0xFF0B0C0D.toInt()
internal const val SOFT = 0xB8FFFFFF.toInt() // second line on a cover's colour
internal const val FAINT = 0x1FFFFFFF // buttons on it
internal const val WARN = 0xFFE8B86D.toInt()

internal val Int.px get() = (this * Resources.getSystem().displayMetrics.density).toInt()

internal enum class Face(val font: Int) {
    BODY(R.font.roboto_medium), LIGHT(R.font.roboto_regular), BOLD(R.font.roboto_bold), HEAD(R.font.roboto_bold), NUMBER(R.font.roboto_medium),
}

internal fun Context.label(text: CharSequence, size: Float = 16f, color: Int = INK, face: Face = Face.BODY, lines: Int = 0) = TextView(this).apply {
    this.text = text
    textSize = size
    setTextColor(color)
    typeface = resources.getFont(face.font)
    includeFontPadding = false
    if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    if (face == Face.NUMBER) fontFeatureSettings = "tnum"
    if (face == Face.LIGHT) setLineSpacing(0f, 1.15f)
}

internal fun tint(color: Int) = ColorStateList.valueOf(color)

internal fun box(color: Int, radius: Int = 10) = GradientDrawable().apply { setColor(color); cornerRadius = radius.px.toFloat() }

/** [content] with the system's press feedback, clipped to [radius]. */
internal fun pressable(content: Drawable?, radius: Int = 10): Drawable = RippleDrawable(tint(0x33ECE6DA), content, box(-1, radius))

internal fun Context.icon(res: Int, size: Int = 24, color: Int = INK) = ImageView(this).apply {
    setImageResource(res)
    imageTintList = tint(color)
    layoutParams = LinearLayout.LayoutParams(size.px, size.px)
}

/** A round icon button: [size] across, the icon [glyph], on [fill] (0: none). */
internal fun Context.iconButton(res: Int, name: Int, size: Int = 48, glyph: Int = 24, fill: Int = 0, color: Int = INK, act: () -> Unit) = ImageButton(this).apply {
    setImageResource(res)
    imageTintList = tint(color)
    contentDescription = getString(name)
    background = pressable(if (fill == 0) null else box(fill, size / 2), size / 2)
    scaleType = ImageView.ScaleType.FIT_CENTER
    val pad = (size - glyph).px / 2
    setPadding(pad, pad, pad, pad)
    layoutParams = LinearLayout.LayoutParams(size.px, size.px)
    setOnClickListener { act() }
}

/** A filled button with a label, an icon or both. [paint] switches it between plain and primary. */
internal class PhoneButton(ctx: Context, text: CharSequence?, icon: Int = 0, size: Float = 16f, act: () -> Unit) : LinearLayout(ctx) {
    private val glyph = if (icon == 0) null else ctx.icon(icon, if (text == null) (if (size > 16f) 30 else 24) else if (size > 16f) 24 else 20)
    private val words = text?.let { ctx.label(it, size, face = Face.BOLD, lines = 1) }

    init {
        gravity = Gravity.CENTER
        isFocusable = true
        glyph?.let { addView(it) }
        words?.let { addView(it, LayoutParams(-2, -2).apply { if (glyph != null) marginStart = 8.px }) }
        contentDescription = text
        paint(false)
        setOnClickListener { act() }
    }

    private var painted: Boolean? = null
    fun paint(primary: Boolean) {
        if (painted == primary) return // a new background would cut the press effect short
        painted = primary
        background = pressable(box(if (primary) ACCENT else RAISED))
        val c = if (primary) ON_ACCENT else INK
        glyph?.imageTintList = tint(c)
        words?.setTextColor(c)
    }

    override fun setEnabled(on: Boolean) { super.setEnabled(on); alpha = if (on) 1f else 0.4f }
}

internal fun Context.toggle(on: Boolean, name: CharSequence, changed: (Boolean) -> Unit) = Switch(this).apply {
    fun states(off: Drawable, on: Drawable) = StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_checked), on); addState(intArrayOf(), off) }
    // The clear stroke keeps the knob 4 dp off the track; an InsetDrawable's insets are padding, which Switch adds back.
    fun thumb(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c); setSize(32.px, 32.px); setStroke(8.px, 0) }
    fun track(c: Int) = box(c, 16).apply { setSize(52.px, 32.px) }
    thumbDrawable = states(thumb(INK), thumb(ON_ACCENT))
    trackDrawable = states(track(0xFF3A3E42.toInt()), track(ACCENT))
    thumbTintList = null
    trackTintList = null
    switchMinWidth = 52.px
    thumbTextPadding = 0
    showText = false
    background = null
    contentDescription = name
    minHeight = 48.px
    isChecked = on
    setOnCheckedChangeListener { _, v -> changed(v) }
}

/** Two or three choices side by side; the chosen one is filled. */
internal class Segments(ctx: Context, private val names: List<CharSequence>, chosen: Int, height: Int = 56, size: Float = 16f, private val fill: Int = ACCENT, private val pick: (Int) -> Unit) : LinearLayout(ctx) {
    private var at = -1

    init {
        background = box(RAISED)
        setPadding(4.px, 4.px, 4.px, 4.px)
        layoutParams = LayoutParams(-1, height.px)
        names.forEachIndexed { i, n ->
            addView(ctx.label(n, size, lines = 1).apply {
                gravity = Gravity.CENTER
                isFocusable = true
                setOnClickListener { if (at != i) { select(i); pick(i) } }
            }, LayoutParams(0, -1, 1f))
        }
        select(chosen)
    }

    fun select(i: Int) {
        if (i == at) return // the player asks twice a second
        at = i
        for (n in 0 until childCount) (getChildAt(n) as TextView).run {
            val on = n == i
            isSelected = on
            background = pressable(if (on) box(fill, 7) else null, 7)
            setTextColor(if (on) ON_ACCENT else INK2)
            typeface = resources.getFont((if (on) Face.BOLD else Face.BODY).font)
        }
    }
}

internal fun Context.column(vararg views: View?) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false; views.forEach { it?.let(::addView) } }

internal fun Context.row(vararg views: View?) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; views.forEach { it?.let(::addView) } }

internal fun <T : View> T.sized(w: Int, h: Int, weight: Float = 0f, top: Int = 0, start: Int = 0): T = apply {
    layoutParams = LinearLayout.LayoutParams(if (w > 0) w.px else w, if (h > 0) h.px else h, weight).apply { topMargin = top.px; marginStart = start.px }
}

internal fun <T : View> T.pad(l: Int, t: Int = l, r: Int = l, b: Int = t) = apply { setPaddingRelative(l.px, t.px, r.px, b.px) }

internal fun Context.divider() = View(this).apply { setBackgroundColor(LINE); layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, 1.px)) }

/** This screen comes up out of the bar that opens it, and goes back down into it: for onCreate, and for finish (not [opens]). */
internal fun Activity.slides(opens: Boolean = true) {
    if (Build.VERSION.SDK_INT >= 34) {
        if (!opens) return
        overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, R.anim.player_up, R.anim.player_stay)
        overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, R.anim.player_stay, R.anim.player_down)
    } else @Suppress("DEPRECATION") if (opens) overridePendingTransition(R.anim.player_up, R.anim.player_stay) else overridePendingTransition(R.anim.player_stay, R.anim.player_down)
}

/** A screen with a back arrow, [title] or what is in its place ([head]), and [body]; [body] scrolls when it doesn't fit, if [scroll]. */
internal fun Activity.phoneScreen(title: Int, body: View, back: Int = R.drawable.p_back, scroll: Boolean = true, end: View? = null, head: View = label(getString(title), 24f, face = Face.HEAD, lines = 1)) = setContentView(column(
    row(iconButton(back, R.string.back) { finish() }, head.sized(0, -2, 1f, start = 4), end).pad(4, 0).sized(-1, 56),
    (if (scroll) ScrollView(this).apply { isFillViewport = true; addView(body, ViewGroup.LayoutParams(-1, -2)) } else body).sized(-1, 0, 1f),
).apply { setBackgroundColor(BG) })

/** The options of a setting in a sheet at the bottom; [pick] gets the index. */
internal fun Activity.choose(title: CharSequence, names: List<CharSequence>, chosen: Int, pick: (Int) -> Unit) = sheet(title) { close ->
    names.mapIndexed { i, n ->
        row(label(n, color = if (i == chosen) ACCENT else INK).sized(0, -2, 1f), if (i == chosen) icon(R.drawable.p_check, 22, ACCENT) else null).pad(20, 0).sized(-1, 52).apply {
            background = pressable(null, 0)
            isSelected = i == chosen
            setOnClickListener { close(); pick(i) }
        }
    }
}

/** Asks before something that can't be undone. */
internal fun Activity.confirm(question: CharSequence, yes: Int, act: () -> Unit) = sheet(question) { close ->
    listOf(row(
        PhoneButton(this, getString(R.string.cancel)) { close() }.apply { background = pressable(box(LINE)) }.sized(0, 56, 1f),
        PhoneButton(this, getString(yes)) { close(); act() }.apply { paint(true) }.sized(0, 56, 1f, start = 8),
    ).pad(16, 8))
}

private fun Activity.sheet(title: CharSequence, rows: (close: () -> Unit) -> List<View>) {
    val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
    val body = column(label(title, 22f, face = Face.HEAD).pad(20, 0, 20, 10)).apply { rows(dialog::dismiss).forEach(::addView) }
    dialog.setContentView(ScrollView(this).apply { background = box(RAISED, 16); pad(0, 18, 0, 8); addView(body) })
    dialog.window?.run {
        setBackgroundDrawable(InsetDrawable(box(0, 0), 8.px))
        setGravity(Gravity.BOTTOM)
        setLayout(-1, -2)
        setDimAmount(0.72f)
        addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }
    dialog.show()
}
