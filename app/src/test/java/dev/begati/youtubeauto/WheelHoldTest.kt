package dev.begati.youtubeauto

import android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
import android.view.KeyEvent.KEYCODE_MEDIA_NEXT
import android.view.KeyEvent.KEYCODE_MEDIA_PLAY
import android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
import android.view.KeyEvent.KEYCODE_MEDIA_REWIND
import dev.begati.youtubeauto.Wheel.BACK
import dev.begati.youtubeauto.Wheel.FORWARD
import dev.begati.youtubeauto.Wheel.NEXT
import dev.begati.youtubeauto.Wheel.PREVIOUS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** WH-01..11 and the edge cases (spec wheel-hold). Time only moves through [after]. */
class WheelHoldTest {
    private val acts = mutableListOf<Wheel>()
    private var pending: Long? = null // ms until the scheduled tick, null when none
    private val wheel = WheelKeys({ pending = it }, { pending = null }, { acts += it })

    private fun down(code: Int, repeat: Int = 0, long: Boolean = false) = wheel.key(true, code, repeat, long)
    private fun up(code: Int) = wheel.key(false, code, 0, false)

    private fun after(ms: Long) {
        var left = ms
        while (true) {
            val p = pending ?: return
            if (p > left) { pending = p - left; return }
            left -= p
            pending = null
            wheel.tick()
        }
    }

    @Test
    fun `WH-01 a quick next tap skips once and never seeks`() {
        down(KEYCODE_MEDIA_NEXT)
        up(KEYCODE_MEDIA_NEXT)
        after(10_000)
        assertEquals(listOf(NEXT), acts)
    }

    @Test
    fun `WH-02 a quick previous tap goes back once`() {
        down(KEYCODE_MEDIA_PREVIOUS)
        after(499)
        up(KEYCODE_MEDIA_PREVIOUS)
        after(10_000)
        assertEquals(listOf(PREVIOUS), acts)
    }

    @Test
    fun `WH-03 holding next seeks forward every 500 ms`() {
        down(KEYCODE_MEDIA_NEXT)
        after(499)
        assertEquals(emptyList<Wheel>(), acts)
        after(1)
        assertEquals(listOf(FORWARD), acts)
        after(500)
        assertEquals(listOf(FORWARD, FORWARD), acts)
        after(1000)
        assertEquals(List(4) { FORWARD }, acts)
    }

    @Test
    fun `WH-04 holding previous seeks back every 500 ms`() {
        down(KEYCODE_MEDIA_PREVIOUS)
        after(1000)
        assertEquals(listOf(BACK, BACK), acts)
    }

    @Test
    fun `WH-05 releasing after a hold stops without skipping`() {
        down(KEYCODE_MEDIA_NEXT)
        after(1200)
        up(KEYCODE_MEDIA_NEXT)
        after(10_000)
        assertEquals(listOf(FORWARD, FORWARD), acts)
    }

    @Test
    fun `WH-06 a repeat or long-press down starts the hold at once`() {
        down(KEYCODE_MEDIA_NEXT)
        down(KEYCODE_MEDIA_NEXT, repeat = 1)
        assertEquals(listOf(FORWARD), acts)
        // The unit's own repeats (~every 50 ms) do not add seeks of their own.
        for (r in 2..9) { after(50); down(KEYCODE_MEDIA_NEXT, repeat = r) }
        assertEquals(listOf(FORWARD), acts)
        up(KEYCODE_MEDIA_NEXT)

        acts.clear()
        down(KEYCODE_MEDIA_PREVIOUS)
        down(KEYCODE_MEDIA_PREVIOUS, long = true)
        assertEquals(listOf(BACK), acts)
        up(KEYCODE_MEDIA_PREVIOUS)
        assertEquals(listOf(BACK), acts)
    }

    @Test
    fun `WH-06 a repeat or long-press down with no plain down before starts the hold`() {
        down(KEYCODE_MEDIA_NEXT, long = true)
        assertEquals(listOf(FORWARD), acts)
        up(KEYCODE_MEDIA_NEXT)
        after(10_000)
        assertEquals(listOf(FORWARD), acts)

        acts.clear()
        down(KEYCODE_MEDIA_PREVIOUS, repeat = 3)
        after(1000)
        assertEquals(listOf(BACK, BACK, BACK), acts)
        up(KEYCODE_MEDIA_PREVIOUS)
        after(10_000)
        assertEquals(listOf(BACK, BACK, BACK), acts)
    }

    @Test
    fun `WH-07 a hold with no sign of life stops after 3 s`() {
        down(KEYCODE_MEDIA_NEXT)
        after(60_000)
        assertEquals(List(6) { FORWARD }, acts) // at 0.5, 1, 1.5, 2, 2.5 and 3 s
        up(KEYCODE_MEDIA_NEXT)
        assertEquals(List(6) { FORWARD }, acts)

        // Repeats are a sign of life: the hold goes on past 3 s.
        acts.clear()
        down(KEYCODE_MEDIA_NEXT)
        for (r in 1..50) { after(100); down(KEYCODE_MEDIA_NEXT, repeat = r) }
        assertEquals(10, acts.size) // 5 s of hold, one seek every 500 ms
    }

    @Test
    fun `WH-08 a second down without an up skips at once`() {
        down(KEYCODE_MEDIA_NEXT)
        down(KEYCODE_MEDIA_NEXT)
        assertEquals(listOf(NEXT), acts)
        after(10_000)
        assertEquals(listOf(NEXT), acts)
    }

    @Test
    fun `WH-08 a second down after the 3 s stop still skips at once`() {
        down(KEYCODE_MEDIA_NEXT)
        after(5000)
        assertEquals(List(6) { FORWARD }, acts)
        down(KEYCODE_MEDIA_NEXT)
        after(10_000)
        assertEquals(List(6) { FORWARD } + NEXT, acts)
    }

    @Test
    fun `WH-09 a down-only unit skips on every down`() {
        down(KEYCODE_MEDIA_NEXT)
        down(KEYCODE_MEDIA_NEXT)
        down(KEYCODE_MEDIA_PREVIOUS)
        assertEquals(listOf(NEXT, PREVIOUS), acts)
        down(KEYCODE_MEDIA_NEXT)
        after(10_000)
        up(KEYCODE_MEDIA_NEXT)
        assertEquals(listOf(NEXT, PREVIOUS, NEXT), acts)
    }

    @Test
    fun `WH-10 the fast-forward key seeks forward once per press`() {
        down(KEYCODE_MEDIA_FAST_FORWARD)
        down(KEYCODE_MEDIA_FAST_FORWARD, repeat = 1)
        down(KEYCODE_MEDIA_FAST_FORWARD, repeat = 2, long = true)
        up(KEYCODE_MEDIA_FAST_FORWARD)
        after(10_000)
        assertEquals(listOf(FORWARD), acts)
        down(KEYCODE_MEDIA_FAST_FORWARD)
        up(KEYCODE_MEDIA_FAST_FORWARD)
        assertEquals(listOf(FORWARD, FORWARD), acts)
    }

    @Test
    fun `WH-11 the rewind key seeks back once per press`() {
        down(KEYCODE_MEDIA_REWIND)
        down(KEYCODE_MEDIA_REWIND, repeat = 1)
        up(KEYCODE_MEDIA_REWIND)
        after(10_000)
        assertEquals(listOf(BACK), acts)
    }

    @Test
    fun `WH-E1 an up without a down does nothing`() {
        up(KEYCODE_MEDIA_NEXT)
        after(10_000)
        assertEquals(emptyList<Wheel>(), acts)
        // and a tap afterwards still skips normally
        down(KEYCODE_MEDIA_NEXT)
        up(KEYCODE_MEDIA_NEXT)
        assertEquals(listOf(NEXT), acts)
    }

    @Test
    fun `WH-E2 other keys are left to the session`() {
        assertFalse(down(KEYCODE_MEDIA_PLAY))
        assertFalse(wheel.key(false, KEYCODE_MEDIA_PLAY, 0, false))
        after(10_000)
        assertEquals(emptyList<Wheel>(), acts)
    }
}
