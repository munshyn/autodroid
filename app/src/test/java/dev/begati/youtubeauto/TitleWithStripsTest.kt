package dev.begati.youtubeauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Spec title-with-strips, AC 5: the car's strips are up when the visible area shrinks into the stable one and the page
// still fills the surface. Areas as the DHU 800x400 reports them.
class TitleWithStripsTest {
    private val stable = listOf(12, 88, 712, 388)
    private val idle = listOf(12, 12, 788, 388) // the DHU's area with no strips, the widest it sends

    @Test
    fun `TWS-05 a visible area inside the stable one means the car strips are up`() {
        assertTrue(stripsShown(800, 400, listOf(12, 88, 712, 388), stable, idle))
        assertTrue(stripsShown(800, 400, listOf(20, 90, 700, 380), stable, idle)) // inside, not equal
    }

    @Test
    fun `TWS-05 an area past the stable one, no area or a split view mean no strips`() {
        assertFalse(stripsShown(800, 400, listOf(12, 12, 788, 388), stable, idle)) // strips hidden: only the host's margin
        assertFalse(stripsShown(800, 400, listOf(12, 88, 788, 388), stable, idle)) // one strip gone
        assertFalse(stripsShown(800, 400, listOf(0, 88, 712, 388), stable, idle)) // past the left edge (rail on the left)
        assertFalse(stripsShown(800, 400, listOf(12, 88, 712, 400), stable, idle)) // past the bottom edge
        assertFalse(stripsShown(800, 400, listOf(12, 88, 712, 388), null, idle))
        assertFalse(stripsShown(800, 400, null, stable, idle))
        assertFalse(stripsShown(800, 400, listOf(336, 88, 712, 388), listOf(336, 88, 712, 388), idle)) // media card beside the app
    }

    @Test
    fun `TWS-05 the page hears the strips state`() {
        assertTrue(stripsJs(true).contains("toggle('yta-strips',true)"))
        assertTrue(stripsJs(false).contains("toggle('yta-strips',false)"))
        // The page shows the title only under that class, over YouTube's own hiding of its controls.
        assertTrue(PAGE_JS.contains("html.yta-watch.yta-strips .yta-title{visibility:visible}"))
    }

    // Spec strips-stuck (issue #17): a car that never sends a wider area when its strips hide.
    @Test
    fun `STUCK-01 an area inside the stable one and smaller than the widest means the strips are up`() {
        assertTrue(stripsShown(800, 400, listOf(12, 88, 712, 388), stable, idle))
        assertTrue(stripsShown(800, 400, listOf(0, 80, 800, 400), listOf(0, 0, 800, 400), listOf(0, 0, 800, 400)))
    }

    @Test
    fun `STUCK-02 the widest area means no strips even inside the stable one`() {
        // The #17 car: one area, as wide as the stable one, for the whole video.
        assertFalse(stripsShown(800, 400, listOf(0, 0, 800, 400), listOf(0, 0, 800, 400), listOf(0, 0, 800, 400)))
        assertFalse(stripsShown(800, 400, stable, stable, stable))
        // A stable area over the whole screen and an idle area inside it: idle is the widest, so no strips.
        assertFalse(stripsShown(800, 400, idle, listOf(0, 0, 800, 400), idle))
        assertFalse(stripsShown(800, 400, stable, stable, null))
    }

    @Test
    fun `STUCK-03 a new surface takes its first area as the widest and only a wider one replaces it`() {
        assertEquals(stable, widerArea(null, stable))
        assertEquals(idle, widerArea(stable, idle))
        assertEquals(idle, widerArea(idle, stable))
        assertEquals(idle, widerArea(idle, listOf(336, 88, 712, 388))) // a media card does not replace it
        assertEquals(idle, widerArea(idle, null))
        assertEquals(null, widerArea(null, null))
    }

    @Test
    fun `STUCK-05 pinned strips count on a car whose areas never said strips, not on one whose areas work`() {
        // The #17 car, paused on a video: pinned strips are up, the areas never said so.
        assertTrue(stripsUp(byArea = false, pinned = true, areaEverUp = false, fills = true))
        // The DHU, paused: its areas worked before, and they say the host let the strips hide.
        assertFalse(stripsUp(byArea = false, pinned = true, areaEverUp = true, fills = true))
        // A media card beside the app: no strips, pinned or not.
        assertFalse(stripsUp(byArea = false, pinned = true, areaEverUp = false, fills = false))
        // Playing on the #17 car: nothing pins the strips.
        assertFalse(stripsUp(byArea = false, pinned = false, areaEverUp = false, fills = true))
        // The areas say strips up: up.
        assertTrue(stripsUp(byArea = true, pinned = false, areaEverUp = true, fills = true))
    }
}
