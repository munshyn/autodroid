package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The areas are those that real hosts sent. */
class HostAreaTest {
    private fun host(w: Int, h: Int, stable: Box? = null, vararg visible: Box) = HostArea(w, h).apply { stable?.let(::stable); visible.forEach { visible(it, 0) } }

    private val bar = Box(8, 8, 788, 384) // Android Auto 18.3 at 800x480: its bar at the bottom
    private val barStable = Box(8, 84, 712, 384)
    private val side = Box(180, 8, 1272, 712) // at 1280x720: the bar on the left

    @Test fun theOlderHostCoversThePageWithItsButtons() {
        val a = host(800, 400, Box(12, 88, 712, 388), Box(12, 12, 788, 388), Box(12, 88, 712, 388))
        assertFalse(a.floating)
        assertEquals(Box(0, 0, 800, 400), a.page)
        assertTrue(a.buttons(0, pinned = false, one = false))
        a.visible(Box(12, 12, 788, 388), 0)
        assertTrue(a.hidden)
        assertFalse(a.buttons(0, pinned = false, one = false))
    }

    @Test fun theAreasMayComeBeforeTheScreen() {
        val a = host(0, 0, Box(12, 88, 712, 388), Box(12, 88, 712, 388)).again(800, 400)
        assertEquals(Box(0, 0, 800, 400), a.page)
        assertTrue(a.buttons(0, pinned = false, one = false))
    }

    @Test fun aCardBesideTheAppMakesThePageNarrower() {
        assertEquals(Box(336, 0, 800, 400), host(800, 400, null, Box(12, 12, 788, 388), Box(336, 12, 788, 388)).page)
        val a = host(800, 480, null, bar, Box(8, 20, 468, 372))
        assertEquals(Box(0, 0, 468, 372), a.page)
        assertFalse(a.full)
    }

    @Test fun thePageStaysClearOfTheNewBar() {
        val below = host(800, 480, barStable, bar)
        assertTrue(below.floating && below.barBelow && below.full)
        assertEquals(Box(0, 0, 800, 384), below.page)
        below.visible(barStable, 0)
        assertEquals("the buttons don't move it", Box(0, 0, 800, 384), below.page)
        val left = host(1280, 720, null, side)
        assertTrue(left.floating && !left.barBelow)
        assertEquals(Box(180, 0, 1280, 720), left.page)
    }

    @Test fun aWideColumnOfButtonsIsNotTheNewBar() = assertFalse(host(1190, 700, null, Box(100, 16, 1174, 684)).floating)

    @Test fun theOldSplitAreaAfterItEndedIsAskedAgain() {
        val a = host(800, 480, null, bar)
        assertTrue(a.visible(Box(8, 20, 476, 372), 1).ask)
        assertFalse("still the same", a.visible(Box(8, 20, 476, 372), 2).ask)
        assertFalse(a.visible(bar, 3).ask)
    }

    @Test fun aHostThatNeverTellsKeepsOneButton() {
        val a = host(1280, 720, Box(180, 8, 1188, 712), side)
        assertFalse(a.moves)
        assertTrue(a.buttons(0, pinned = false, one = false))
        assertFalse(a.buttons(0, pinned = false, one = true))
        assertFalse("no longer than any host leaves them up", a.buttons(HostArea.STAY_MS, pinned = false, one = false))
        assertTrue(a.buttons(0, pinned = true, one = true))
    }

    @Test fun onTheNewBarTheButtonsAreGoneAfterTenSeconds() {
        val a = host(800, 480, barStable, bar, barStable).apply { shown(1000) }
        assertTrue(a.buttons(10_999, pinned = false, one = false))
        assertFalse(a.buttons(11_000, pinned = false, one = false))
        assertTrue(a.buttons(11_000, pinned = true, one = false))
    }

    @Test fun nonsenseShowsTheWholePage() = assertEquals(Box(0, 0, 800, 480), host(800, 480, null, Box(700, 400, 300, 100)).page)
}
