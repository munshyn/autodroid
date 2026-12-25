package com.husny.autodroid

import android.content.Context
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONObject

// A finger on the car's screen. Android Auto tells little of it: a tap with its place, a double tap (as a zoom by 2), and how far a drag went.
// It doesn't say where the drag is nor when the finger leaves, so that is worked out here.

/** Seconds as people read them: 1:05, or 1:02:03 from an hour on. */
internal fun clock(seconds: Long): String {
    val s = maxOf(0, seconds)
    val minutes = if (s < 3600) "${s / 60}" else "%d:%02d".format(s / 3600, s / 60 % 60)
    return "%s:%02d".format(minutes, s % 60)
}

/** Where the page has its player and the progress bar on the car's screen, and where in the video it is, in ms. */
internal class Place(private val player: Box?, private val bar: Box?, val length: Long, val at: Long) {
    /** What a double tap skips: back on the player's left half, ahead on its right one, 0 beside it. */
    fun skip(x: Float, y: Float): Int = if (player == null || !player.has(x, y)) 0 else if (x < (player.left + player.right) / 2f) -10 else 10

    /** The moment that a tap on the progress bar means; null if it isn't on it. */
    fun moment(x: Float, y: Float): Long? = if (bar == null || length <= 0 || !bar.has(x, y)) null else ((x - bar.left) / bar.width * length).toLong()

    private fun Box.has(x: Float, y: Float) = x >= left && x <= right && y >= top && y <= bottom

    companion object {
        /** A video that has all of the page, with a bar of nobody knows where. */
        fun whole(width: Int, height: Int, at: Long, length: Long, left: Int, top: Int) = Place(Box(left, top, left + width, top + height), null, length, at.coerceAtLeast(0))

        /** From what the page script's `place()` answers, in the page's own pixels: [density] of the screen's each, from the page's corner. */
        fun of(json: String?, density: Float, left: Int, top: Int): Place {
            val o = runCatching { JSONObject(json!!) }.getOrDefault(JSONObject())
            fun box(name: String) = o.optJSONArray(name)?.let { a ->
                fun side(i: Int, from: Int) = from + (a.optDouble(i) * density).roundToInt()
                Box(side(0, left), side(1, top), side(2, left), side(3, top))
            }
            fun ms(name: String) = (o.optDouble(name, 0.0) * 1000).toLong()
            return Place(box("player"), box("bar"), ms("length"), ms("at"))
        }
    }
}

/** One drag, from its first move until the finger is gone. What it does is settled by how it begins. */
internal class Drag(watching: Boolean, length: Long, dx: Float, dy: Float) {
    enum class Does { SEEK, CHIPS, SCROLL }

    /** Sideways on a video: seeks. Sideways elsewhere: moves the filters above the feed, the only thing on those pages that goes sideways. */
    val does = when {
        abs(dx) <= abs(dy) -> Does.SCROLL
        !watching -> Does.CHIPS
        length > 0 -> Does.SEEK
        else -> Does.SCROLL
    }

    private class Step(val at: Long, val dy: Float)
    private val steps = ArrayDeque<Step>()
    private var sideways = 0f
    private var upright = 0f
    private var way = 0f // where it went lately, the last moves counting most: a jitter as the finger lifts doesn't turn it around

    /** How far the finger is to the right of where it began. */
    var across = 0f
        private set

    /** The host's numbers: how far the page has to go, which is against the finger. */
    fun move(dx: Float, dy: Float, now: Long) {
        across -= dx
        sideways += abs(dx)
        upright += abs(dy)
        way = way / 2 + dy
        steps += Step(now, dy)
        if (steps.size > 20) steps.removeFirst()
    }

    /** With the whole video as wide as the screen, [width]: where in it the finger is, from [start]. */
    fun moment(start: Long, width: Int, length: Long) = (start + across / width * length).toLong().coerceIn(0, length)

    /**
     * How long no move means that the finger is gone. The driver sees this as a stop between drag and fling, so it is as short as this host
     * allows: half as long again as its longest pause. Some send their moves in bundles, which look like no pause at all.
     */
    val patience: Long get() {
        val pause = if (steps.size < 3) 0 else steps.toList().takeLast(10).zipWithNext { a, b -> b.at - a.at }.max()
        return if (pause < 5) MOST_PATIENCE else (pause * 3 / 2).coerceIn(40, MOST_PATIENCE)
    }

    /** Speed over the last tenth of a second, in pixels a second down the page. */
    fun speed(): Float {
        if (steps.size < 2) return 0f
        val end = steps.last().at
        var from = steps.indexOfFirst { end - it.at <= 100 }.coerceAtMost(steps.size - 2)
        while (from > 0 && end - steps[from].at < 30) from-- // two moves of one bundle would seem endlessly fast
        val ms = end - steps[from].at
        return if (ms <= 0) 0f else (steps.drop(from + 1).sumOf { it.dy.toDouble() } * 1000 / ms).toFloat().coerceIn(-FASTEST, FASTEST)
    }

    /** The finger seems to be gone. Should it go on after all, its speed counts from there. */
    fun rest() = steps.clear()

    /** The speed the page goes on with, from the finger's [speed]; 0 if this drag didn't scroll it. The direction is the drag's: the host's is not to be trusted. */
    fun fling(speed: Float): Int = when {
        does != Does.SCROLL || upright <= sideways || way == 0f -> 0
        way > 0 -> abs(speed).toInt()
        else -> -abs(speed).toInt()
    }

    companion object {
        const val MOST_PATIENCE = 100L
        const val FASTEST = 8000f
        /** Slower than this the page stays where the finger left it. */
        const val SLOWEST = 500f
    }
}

/** Lets the page run on after a drag. The WebView could too, but nothing stops that again. */
internal class Glide(ctx: Context, private val web: WebView) {
    private val easing = OverScroller(ctx, DecelerateInterpolator())
    private val free = OverScroller(ctx)
    private var run = free
    private var turn = 0
    private var asking = false

    /** Moving, or about to: the start page is still being asked for its rows. */
    val moving get() = asking || !run.isFinished

    fun stop() {
        turn++
        asking = false
        run.forceFinished(true)
    }

    /** From [speed] down the page. On the start page ([rows]) it ends where a row of videos begins. */
    fun start(speed: Int, rows: Boolean) {
        stop()
        if (speed == 0) return
        free.fling(0, 0, 0, speed, 0, 0, -FAR, FAR)
        run = free
        if (!rows) return web.postOnAnimation(step)
        val far = free.finalY
        free.forceFinished(true)
        asking = true
        val mine = turn
        // The last move of the drag reaches the page a frame or two later: only then it knows where it is.
        web.postOnAnimation { web.postOnAnimation {
            if (mine == turn) web.evaluateJavascript(Page.call("rows()")) { json ->
                if (mine != turn) return@evaluateJavascript
                asking = false
                val stop = rowAt(json, far, web.resources.displayMetrics.density)
                if (stop == null) free.fling(0, 0, 0, speed, 0, 0, -FAR, FAR) else { easing.startScroll(0, 0, 0, stop, duration(stop, speed)); run = easing }
                web.postOnAnimation(step)
            }
        } }
    }

    // A run that loses its speed evenly takes twice as long as one that keeps it.
    private fun duration(way: Int, speed: Int) = (abs(way) * 2000L / abs(speed)).toInt().coerceIn(250, 2000)

    private val step = object : Runnable {
        override fun run() {
            val before = run.currY
            if (!run.computeScrollOffset()) return
            val dy = run.currY - before
            // At the end of the page: over, or the next tap would stop a run that nobody sees.
            if (dy != 0 && !web.canScrollVertically(dy)) return run.forceFinished(true)
            web.scrollBy(0, dy)
            web.postOnAnimation(this)
        }
    }

    companion object {
        private const val FAR = 1_000_000

        /**
         * How far to run instead of [far], so that a row is where the first one is at the top of the page: the nearest one in that direction. Null
         * if there is none. [json] is the script's `rows()`.
         */
        fun rowAt(json: String?, far: Int, density: Float): Int? {
            val o = runCatching { JSONObject(json!!) }.getOrNull() ?: return null
            val at = o.optDouble("at")
            val tops = o.optJSONArray("tops")?.let { a -> List(a.length(), a::optDouble) }.orEmpty().filterNot(Double::isNaN).sorted()
            if (at.isNaN() || tops.isEmpty()) return null
            val stop = tops.map { it - tops.first() }.filter { if (far > 0) it - at > 1 else at - it > 1 }.minByOrNull { abs(it - at - far / density) } ?: return null
            val run = ((stop.coerceAtMost(maxOf(0.0, o.optDouble("end", 0.0))) - at) * density).roundToInt()
            return run.takeIf { far > 0 && it > 0 || far < 0 && it < 0 }
        }
    }
}
