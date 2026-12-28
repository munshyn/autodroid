package com.husny.autodroid

/** A rectangle on the car's screen, in its pixels. */
internal data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val area get() = width.toLong() * height
    operator fun contains(b: Box) = b.left >= left && b.top >= top && b.right <= right && b.bottom <= bottom
}

/**
 * Where the page goes on the car's screen, and whether Android Auto shows its buttons over it. The host only tells two areas: the `visible`
 * one, which shrinks while its buttons are up or another app is beside ours, and the `stable` one, which the buttons never cover. The rest is
 * worked out here, from how the hosts were seen to behave:
 * - The older one draws its buttons over the page and takes them away after a while; a deep inset (over a third) is another app's card.
 * - Since Android Auto 18.3 its own bar floats over our screen, at the bottom or, on wide screens, on the left. The page stays clear of it.
 * - Some cars keep the buttons for good and never move the area, or take them away without a word.
 * The numbers are fractions of the screen, from Google's test host at 800x480, 1280x720 and 1920x1080 and from cars that people reported.
 */
internal class HostArea(val width: Int, val height: Int, private var visible: Box? = null, private var stable: Box? = null) {
    private val whole = Box(0, 0, width, height)
    private var widest: Box? = null // the visible area at its largest
    private var bare: Box? = null // the last one with no buttons
    private var seenUp = false // the areas have told once that the buttons are up
    private var shownAt = 0L

    /** The visible area has changed since the screen came up: this host takes its buttons away. */
    var moves = false
        private set

    /** The bar of the newer Android Auto lies at the bottom. */
    val barBelow get() = widest?.let { height - it.bottom in height / 10 + 1..height / 3 } ?: false

    /** The newer Android Auto, by the room its bar takes: more than a margin or a column of buttons, less than a card. */
    val floating: Boolean get() {
        val w = widest ?: return false
        return barBelow || w.left <= width / 4 && w.left > if (width - w.right > width / 4) width / 20 else width / 9
    }

    private val buttonsInside get() = visible.let { v -> stable.let { s -> v != null && s != null && v in s } }

    /** The newer host has taken its buttons away: the visible area has the band above the stable one, where they are. */
    val hidden get() = visible.let { v -> stable.let { s -> v != null && s != null && v.top < s.top } }

    /** Where the page goes. */
    val page: Box get() {
        val b = bare
        // On the newer host the page keeps its place while the buttons are up, unless something else came beside it.
        return fit(if (floating && b != null && buttonsInside && visible!! in b) b else visible)
    }

    /** Where it would go with no other app beside it. */
    val alone get() = if (floating) fit(widest) else whole
    val full get() = page == alone

    // An inset up to its limit is covered by the page, a deeper one is left alone.
    private fun fit(a: Box?): Box {
        a ?: return whole
        fun deep(inset: Int, of: Int, part: Int) = inset > of / if (floating) part else 3
        val b = Box(
            if (deep(a.left, width, 20)) minOf(a.left, width) else 0, if (a.top > height / 3) minOf(a.top, height) else 0,
            if (deep(width - a.right, width, 4)) maxOf(a.right, 0) else width, if (deep(height - a.bottom, height, 10)) maxOf(a.bottom, 0) else height,
        )
        return if (b.width > 0 && b.height > 0) b else whole // left from a screen of another size
    }

    /** How much of the page's left or right side lies under the car's buttons. */
    fun covered(right: Boolean): Int = visible?.let { if (right) page.right - it.right else it.left - page.left } ?: 0

    /** The areas as they are, on a new screen of this size. */
    fun again(width: Int, height: Int) = HostArea(width, height, visible, stable)

    fun stable(b: Box) { stable = b }

    /** What to do after a new visible area. [ask]: ask the host for it again, see [visible]. */
    class Change(val back: Boolean, val ask: Boolean)

    /**
     * The host's new visible area. Back from the split screen, the older host first tells the full one and then the split one once more: a card
     * beside us is only true if the host says so again, for which it needs a new template. The newer one shows its buttons with each new template,
     * so there only when the card has just come.
     */
    fun visible(b: Box, now: Long): Change {
        val before = page
        val wasHidden = hidden
        if (widest != null && b != visible) moves = true
        visible = b
        if (!buttonsInside) bare = b
        if (b.area > (widest?.area ?: 0)) widest = b
        val back = wasHidden && !hidden
        if (back) shown(now)
        return Change(back, !full && (!floating || before == alone))
    }

    /** The buttons come up now, after a tap or with a new template. */
    fun shown(now: Long) { shownAt = now }

    /** Whether the buttons are up. [pinned]: they stay, because the video has stopped; [one]: there is only the pause button left. */
    fun buttons(now: Long, pinned: Boolean, one: Boolean): Boolean {
        val shrunk = !floating && buttonsInside && fit(visible) == whole && visible!!.area < (widest?.area ?: 0) // the areas may come before the screen
        if (shrunk) seenUp = true
        // A host may take them away and say nothing, or something that reads as if they were still up: nowhere do they stay longer than this.
        if (!pinned && now - shownAt >= STAY_MS) return false
        return when {
            !barBelow && !moves -> !one || pinned
            floating -> floatingButtons
            else -> shrunk || pinned && !seenUp && full
        }
    }

    private val floatingButtons: Boolean get() {
        val v = visible ?: return true
        val s = stable ?: return true
        val w = widest ?: return true
        // Both areas alike: no buttons, unless that is all there ever was down to the bottom, or their band is missing at the top.
        return !hidden && (v != s || v == w && height - v.bottom < height / 10 || s.top - w.top > height / 20)
    }

    companion object {
        /** How long a host leaves its buttons up. */
        const val STAY_MS = 10_000L
        /** On a host that never takes its buttons away: untouched this long, a video keeps only the pause button. */
        const val ALONE_MS = 8_000L
    }
}
