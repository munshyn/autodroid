package dev.begati.youtubeauto

import org.json.JSONObject

// Car video gestures. Points and rects (left, top, right, bottom) are in car surface pixels.

// The host turns a double tap into onScale with factor 2 (a map zoom) and drops both taps: seconds to skip, 0 for none.
internal fun doubleTapSkip(onWatch: Boolean, scale: Float, x: Float, y: Float, player: List<Float>?): Int {
    if (!onWatch || scale != 2f || player == null) return 0
    val (l, t, r, b) = player
    if (x !in l..r || y !in t..b) return 0
    return if (x < (l + r) / 2) -10 else 10
}

// Total the bubble shows: double taps on the same side within 1 s add up.
internal fun addSkip(total: Int, at: Long, skip: Int, now: Long) =
    if (total != 0 && (total > 0) == (skip > 0) && now - at <= 1000) total + skip else skip

// Tap on YouTube's progress bar (null while its controls are hidden): where to seek, or null to pass the tap on.
internal fun barTapMs(x: Float, y: Float, bar: List<Float>?, durationMs: Long): Long? {
    if (bar == null || durationMs <= 0) return null
    val (l, t, r, b) = bar
    if (x !in l..r || y !in t..b) return null
    return ((x - l) / (r - l) * durationMs).toLong()
}

// A drag seeks when it starts mostly sideways on a video with a known duration; otherwise it scrolls the page.
internal fun dragSeeks(onWatch: Boolean, durationMs: Long, dx: Float, dy: Float) =
    onWatch && durationMs > 0 && kotlin.math.abs(dx) > kotlin.math.abs(dy)

// Off a video a sideways drag scrolls the feed's filter chips (the host gives no finger position, and the chip bar is
// the page's one sideways strip worth reaching); any other drag scrolls the page.
internal fun dragScrollsChips(onWatch: Boolean, dx: Float, dy: Float) = !onWatch && kotlin.math.abs(dx) > kotlin.math.abs(dy)

// Scrolls the feed's chip bar by [dx] CSS px (positive shows chips further right); nothing on pages without one.
internal fun jsScrollChips(dx: Int) = "(e=>e&&e.scrollBy($dx,0))(document.querySelector('.chip-bar-contents'))"

// The player's width is the whole video; [fingerDx] is positive to the right.
internal fun dragTargetMs(startMs: Long, fingerDx: Float, width: Float, durationMs: Long) =
    (startMs + fingerDx / width * durationMs).toLong().coerceIn(0L, durationMs)

// "target / duration" and the signed difference from where the drag started.
internal fun dragLabel(targetMs: Long, durationMs: Long, startMs: Long): Pair<String, String> {
    val diff = targetMs / 1000 - startMs / 1000
    return "${clock(targetMs / 1000)} / ${clock(durationMs / 1000)}" to (if (diff < 0) "-" else "+") + clock(kotlin.math.abs(diff))
}

// Player and progress bar in surface px, the main video's duration and time; read from the page when a gesture lands.
internal class Geometry(val player: List<Float>?, val bar: List<Float>?, val durationMs: Long, val positionMs: Long)

/** [json] from JS_GEOMETRY (page px) in surface px: times [density], from the WebView's corner [left], [top]. */
internal fun parseGeometry(json: String?, density: Float, left: Int, top: Int): Geometry {
    // Unreadable page: no player, no bar, no duration, so the gesture falls back to what it did before.
    val o = runCatching { JSONObject(json) }.getOrNull() ?: JSONObject()
    fun rect(k: String) = o.optJSONArray(k)?.let { a -> List(4) { (a.getDouble(it) * density).toFloat() + if (it % 2 == 0) left else top } }
    return Geometry(rect("p"), rect("b"), (o.optDouble("d", 0.0) * 1000).toLong(), (o.optDouble("t", 0.0) * 1000).toLong())
}

// Calibration knob for the page's fling after a drag: 1 is the host's own speed.
internal const val FLING_GAIN = 1f

// After a drag the host sends the finger's speed (onFling, px/s): the page's vertical fling speed (positive goes down the
// page), 0 for none. [lastDy] is the drag's recent onScroll distanceY (see recentDy), positive when the page went down; its
// sign picks the direction, as on the emulator the host's sign flipped for the same upward swipe (+2222, -6562). [sumX] and
// [sumY] are the drag's total sideways and vertical movement: a mostly sideways drag does not fling. No fling after a
// drag that sought the video or scrolled the chips; sideways speed is dropped, the pages scroll vertically.
internal fun pageFlingY(dragSeeking: Boolean?, dragChips: Boolean, sumX: Float, sumY: Float, lastDy: Float, velocityY: Float): Int =
    if (dragSeeking == true || dragChips || sumY <= sumX) 0
    else (kotlin.math.abs(velocityY) * FLING_GAIN * kotlin.math.sign(lastDy)).toInt()

// The drag's recent vertical motion: each onScroll counts double the one before, so a turn back wins within a few events
// and a 1-2 px jitter as the finger lifts does not flip the fling.
internal fun recentDy(recent: Float, distanceY: Float) = recent / 2 + distanceY

// The drag's vertical speed as the finger lifts (px/s, positive down the page), for a host that sends no onFling (a real
// car's did not): [times] (ms) and [dys] are the drag's onScroll events, oldest first. Only the last 100 ms count, so a
// finger that slows down before lifting gives a slow fling; fewer than two events give 0. The window spans at least 30 ms
// when the drag has it, so a burst of two events 1-2 ms apart does not read as a huge speed; capped at LIFT_MAX_SPEED.
// Calibration knob: a drag slower than this (px/s) as the finger lifts does not fling, as the host's own flings on the
// emulator started at about 1700 px/s; a slow drag stays where the finger left it.
internal const val LIFT_MIN_SPEED = 500f
// ...and none faster than this: event times are when the phone got them, and projection delivers in bursts.
internal const val LIFT_MAX_SPEED = 8000f

// How long without an onScroll counts as the finger lifting (ms): 1.5 times the longest of the drag's last gaps, so a
// steady 60 Hz drag lifts after LIFT_MIN_DELAY and a host that delivers in bursts waits past its own gaps (a first burst
// alone, gaps under 5 ms, waits LIFT_MAX_DELAY). Waiting is
// the freeze the driver sees between the finger and the fling (a flat 100 ms was felt in the car, 2026-12-11).
// Calibration knobs: shorter waits risk a fling starting mid-drag (the next onScroll stops it).
internal const val LIFT_MIN_DELAY = 40L
internal const val LIFT_MAX_DELAY = 100L

internal fun liftDelay(times: List<Long>): Long {
    if (times.size < 3) return LIFT_MAX_DELAY
    val gap = times.takeLast(10).zipWithNext { a, b -> b - a }.max()
    // Gaps of a few ms are one burst, not the host's cadence: wait the full time until a real gap shows up.
    return if (gap < 5) LIFT_MAX_DELAY else (gap * 3 / 2).coerceIn(LIFT_MIN_DELAY, LIFT_MAX_DELAY)
}

internal fun dragVelocity(times: List<Long>, dys: List<Float>): Float {
    if (times.size < 2) return 0f
    var first = times.indexOfFirst { it >= times.last() - 100 }.coerceAtMost(times.size - 2)
    while (first > 0 && times.last() - times[first] < 30) first--
    val ms = times.last() - times[first]
    return if (ms <= 0) 0f
    else (dys.subList(first + 1, dys.size).sum() * 1000 / ms).coerceIn(-LIFT_MAX_SPEED, LIFT_MAX_SPEED)
}

// How far the fling goes on YouTube's home (surface px, positive down the page) so it stops with a whole row where the
// first row sits at the top of the page; null to fling freely (another page, rows unreadable, or no row that way).
// [json] is JS_ROWS' answer, [freePx] where the free fling would stop. The stop is the row nearest [freePx] among those
// past the current position, so a weak fling still shows the next row; never past the page's ends, never backwards.
// Rows with no height are skipped: the ad cells the app hides (FEED_ADS) read as top 0.
internal fun rowSnap(json: String?, freePx: Int, density: Float): Int? {
    if (freePx == 0) return null
    val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
    if (o.optString("p") != "/") return null
    val r = o.optJSONArray("r") ?: return null
    val tops = List(r.length()) { r.optJSONArray(it) }
        .filter { it != null && it.optDouble(1, 0.0) > 0 }.map { it!!.optDouble(0) }.filter { !it.isNaN() }.distinct().sorted()
    if (tops.isEmpty()) return null
    val y = o.optDouble("y", Double.NaN).takeIf { !it.isNaN() } ?: return null
    val max = o.optDouble("m", 0.0).coerceAtLeast(0.0)
    val end = y + freePx / density
    val stops = tops.map { it - tops[0] }.filter { if (freePx > 0) it > y + 1 else it < y - 1 }
    val stop = stops.minByOrNull { kotlin.math.abs(it - end) }?.coerceIn(0.0, max) ?: return null
    return kotlin.math.round((stop - y) * density).toInt().takeIf { it != 0 && (it > 0) == (freePx > 0) }
}

// YouTube's home, where a fling stops at a row (rowSnap); elsewhere the fling starts at once, without reading rows.
internal fun isHomeUrl(url: String) =
    runCatching { java.net.URI(url).path.let { it.isNullOrEmpty() || it == "/" } }.getOrDefault(false)
