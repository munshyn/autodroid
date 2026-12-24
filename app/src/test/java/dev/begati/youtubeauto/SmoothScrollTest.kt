package dev.begati.youtubeauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Fling after a drag on the car screen (spec smooth-scroll). Positive fling goes down the page. */
class SmoothScrollTest {
    @Test
    fun `SS-01 a fast swipe up off a video keeps the page going down at the host's speed`() {
        // Finger up: onScroll distances positive (page goes down). The host's sign is not trusted.
        assertEquals(3000, pageFlingY(false, false, sumX = 0f, sumY = 270f, lastDy = 108f, velocityY = 3000f))
        assertEquals(3000, pageFlingY(false, false, sumX = 0f, sumY = 270f, lastDy = 108f, velocityY = -3000f))
    }

    @Test
    fun `SS-01 a fast swipe down keeps the page going up`() {
        assertEquals(-4500, pageFlingY(false, false, sumX = 0f, sumY = 300f, lastDy = -90f, velocityY = 4500f))
        assertEquals(-4500, pageFlingY(false, false, sumX = 0f, sumY = 300f, lastDy = -90f, velocityY = -4500f))
    }

    @Test
    fun `SS-01 a drag that turns back flings the way the finger went last`() {
        // Down 200 px, then a flick up 80 px: the page keeps going down (the flick), not up (the sum).
        assertEquals(4000, pageFlingY(false, false, sumX = 0f, sumY = 280f, lastDy = 40f, velocityY = 4000f))
        // Up 200 px, then a flick down: the page keeps going up.
        assertEquals(-4000, pageFlingY(false, false, sumX = 0f, sumY = 280f, lastDy = -40f, velocityY = 4000f))
        // From onScroll events: down 50 px a step, then two flick steps up of 40 px.
        val turned = listOf(50f, 50f, 50f, -40f, -40f).fold(0f, ::recentDy)
        assertEquals(-4000, pageFlingY(false, false, sumX = 0f, sumY = 230f, lastDy = turned, velocityY = 4000f))
    }

    @Test
    fun `SS-01 a small jitter as the finger lifts does not flip the fling`() {
        val jittered = listOf(60f, 60f, 60f, -2f).fold(0f, ::recentDy)
        assertEquals(5000, pageFlingY(false, false, sumX = 0f, sumY = 182f, lastDy = jittered, velocityY = 5000f))
    }

    @Test
    fun `SS-02 a vertical swipe on the video page flings too`() {
        // On a video with a known duration a vertical drag is not a seek, so the page scrolls and flings.
        assertFalse(dragSeeks(onWatch = true, durationMs = 600_000, dx = 3f, dy = 40f))
        assertEquals(2000, pageFlingY(false, false, sumX = 3f, sumY = 120f, lastDy = 40f, velocityY = 2000f))
    }

    @Test
    fun `SS-05 no fling after a drag that sought the video`() {
        assertEquals(0, pageFlingY(dragSeeking = true, dragChips = false, sumX = 300f, sumY = 5f, lastDy = 5f, velocityY = 6000f))
    }

    @Test
    fun `SS-06 no fling after a drag that scrolled the chips`() {
        assertEquals(0, pageFlingY(dragSeeking = false, dragChips = true, sumX = 300f, sumY = 5f, lastDy = 5f, velocityY = 6000f))
    }

    @Test
    fun `edge no fling when the drag never moved the page vertically`() {
        assertEquals(0, pageFlingY(dragSeeking = null, dragChips = false, sumX = 0f, sumY = 0f, lastDy = 0f, velocityY = 5000f))
    }

    @Test
    fun `edge no fling after a mostly sideways drag with a little vertical jitter`() {
        assertEquals(0, pageFlingY(false, false, sumX = 300f, sumY = 2f, lastDy = 2f, velocityY = 800f))
    }

    // A host with no onFling (a real car): the speed comes from the drag's own events.
    @Test
    fun `no onFling the drag's last 100 ms give its speed`() {
        // 16 ms frames, 30 px each, page going down: 30 px / 16 ms = 1875 px/s.
        val t = List(10) { it * 16L }
        assertEquals(1875f, dragVelocity(t, List(10) { 30f }), 1f)
        assertEquals(-1875f, dragVelocity(t, List(10) { -30f }), 1f)
    }

    @Test
    fun `no onFling a finger that slowed down before lifting gives a slow fling`() {
        // Fast early, then 2 px frames over the last 100 ms+.
        val t = List(20) { it * 16L }
        val dy = List(20) { if (it < 12) 60f else 2f }
        assertEquals(125f, dragVelocity(t, dy), 1f)
    }

    @Test
    fun `no onFling one event or none gives no speed`() {
        assertEquals(0f, dragVelocity(emptyList(), emptyList()), 0f)
        assertEquals(0f, dragVelocity(listOf(5L), listOf(40f)), 0f)
    }

    @Test
    fun `no onFling events far apart still give a speed from the last two`() {
        assertEquals(500f, dragVelocity(listOf(0L, 400L), listOf(10f, 200f)), 1f)
    }

    @Test
    fun `no onFling a burst of two events a few ms apart does not read as a huge speed`() {
        // Frames to 160 ms, a 150 ms gap, then two events 2 ms apart: the window reaches back to 160 ms, 20 px in 152 ms.
        val t = List(11) { it * 16L } + listOf(310L, 312L)
        val dy = List(11) { 5f } + listOf(10f, 10f)
        assertEquals(131.6f, dragVelocity(t, dy), 1f)
        // Two events only, 1 ms apart: capped.
        assertEquals(LIFT_MAX_SPEED, dragVelocity(listOf(0L, 1L), listOf(5f, 30f)), 0f)
        assertEquals(-LIFT_MAX_SPEED, dragVelocity(listOf(0L, 1L), listOf(-5f, -30f)), 0f)
    }

    @Test
    fun `no onFling a steady drag lifts after a short wait, not 100 ms`() {
        // 60 Hz events, 16 ms apart: 1.5 x 16 = 24, raised to the 40 ms floor.
        assertEquals(40L, liftDelay(List(10) { it * 16L }))
    }

    @Test
    fun `no onFling a host that delivers in bursts waits past its gaps`() {
        // Pairs of events with 50 ms between bursts: a wait shorter than 50 would fling mid-drag.
        assertEquals(75L, liftDelay(listOf(0L, 1L, 51L, 52L, 102L, 103L)))
        // The first burst of three, 1 ms apart, is not a 1 ms cadence: the full wait until a real gap shows up.
        assertEquals(100L, liftDelay(listOf(0L, 1L, 2L)))
        assertEquals(75L, liftDelay(listOf(0L, 1L, 2L, 52L, 53L, 54L)))
        // Gaps over 66 ms keep the 100 ms ceiling.
        assertEquals(100L, liftDelay(listOf(0L, 80L, 160L)))
    }

    @Test
    fun `no onFling a drag of fewer than three events waits the full 100 ms`() {
        assertEquals(100L, liftDelay(listOf(0L, 16L)))
        assertEquals(100L, liftDelay(emptyList()))
    }
}
