package dev.begati.youtubeauto

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** REDESIGN-01..16 (spec aa-redesign): Android Auto 18.3's redesign, rects measured on the DHU as left, top, right, bottom. */
class AaRedesignTest {
    @Test
    fun `REDESIGN-10 every car list icon uses the host's default color`() {
        val src = File("src/main/java/dev/begati/youtubeauto/CarScreens.kt").readText()
        val icons = Regex("""CarIcon\.Builder\([^\n]*""").findAll(src).map { it.value }.toList()
        assertTrue(icons.size >= 5)
        assertEquals(emptyList<String>(), icons.filterNot { ".setTint(CarColor.DEFAULT).build()" in it })
    }

    @Test
    fun `REDESIGN-04 a playing video leaves the strips unpinned`() {
        // The redesign is detected from the widest area: the bottom bar (800x480), the vertical bar (1280x720, full
        // screen and split), also when the first area is the split with the media card.
        assertTrue(redesign(800, 480, listOf(8, 8, 788, 384)))
        assertTrue(redesign(800, 480, listOf(8, 20, 468, 372)))
        assertTrue(redesign(1280, 720, listOf(180, 8, 1272, 712)))
        assertTrue(redesign(1280, 720, listOf(96, 8, 860, 712)))
        // The old host: margins only, a media card, no area yet.
        assertFalse(redesign(800, 400, listOf(12, 12, 788, 388)))
        assertFalse(redesign(800, 400, listOf(12, 12, 788, 200)))
        assertFalse(redesign(800, 400, listOf(336, 12, 788, 388)))
        assertFalse(redesign(800, 480, null))
        assertFalse(stripsPinned(onWatch = true, playing = true, carApi = 7))
        assertFalse(stripsPinned(onWatch = false, playing = true, carApi = 7))
    }

    @Test
    fun `REDESIGN-09 a stopped video keeps the strips pinned`() {
        assertTrue(stripsPinned(onWatch = true, playing = false, carApi = 7))
        assertFalse(stripsPinned(onWatch = true, playing = false, carApi = 3))
    }

    @Test
    fun `REDESIGN-01 the page ends above the floating bar`() {
        assertEquals(listOf(0, 0, 800, 384), webViewBounds(800, 480, listOf(8, 8, 788, 384), redesign = true))
        // The strips (top and right) float over the page.
        assertEquals(listOf(0, 0, 800, 384), webViewBounds(800, 480, listOf(8, 84, 712, 384), redesign = true))
    }

    @Test
    fun `REDESIGN-02 the old host keeps the whole surface`() {
        assertEquals(listOf(0, 0, 800, 400), webViewBounds(800, 400, listOf(12, 12, 788, 388)))
        assertEquals(listOf(0, 0, 800, 400), webViewBounds(800, 400, listOf(12, 88, 712, 388)))
        // An old-host inset between the redesign's and the old thresholds still floats over the page.
        assertEquals(listOf(0, 0, 800, 400), webViewBounds(800, 400, listOf(100, 12, 560, 330)))
    }

    @Test
    fun `REDESIGN-03 the media card and the bar both limit the page`() {
        assertEquals(listOf(0, 0, 468, 372), webViewBounds(800, 480, listOf(8, 20, 468, 372), redesign = true))
    }

    @Test
    fun `REDESIGN-11 the vertical bar starts the page at the visible area's left edge`() {
        assertEquals(listOf(180, 0, 1280, 720), webViewBounds(1280, 720, listOf(180, 8, 1272, 712), redesign = true))
        assertEquals(listOf(96, 0, 860, 720), webViewBounds(1280, 720, listOf(96, 8, 860, 712), redesign = true))
        // The 800x480 bar is at the bottom: its 8 px side margin stays covered.
        assertEquals(0, webViewBounds(800, 480, listOf(8, 8, 788, 384), redesign = true)[0])
    }

    // DHU 800x480 with the redesign: strips up (the stable area), then hidden by the host.
    private val stable480 = listOf(8, 84, 712, 384)
    private val idle480 = listOf(8, 8, 788, 384)

    @Test
    fun `REDESIGN-05 a tap after the host hid the strips brings them back`() {
        val hidden = stripsHidden(area = idle480, stable = stable480)
        assertTrue(hidden)
        // The same on the 1280x720 split with the media card, and on the 1920x1080 split, where the host opens it with
        // the strips already hidden (reached from full screen through the dashboard button).
        assertTrue(stripsHidden(listOf(96, 8, 860, 712), listOf(96, 88, 784, 712)))
        assertTrue(stripsHidden(listOf(144, 12, 1290, 1068), listOf(144, 132, 1176, 1068)))
        assertTrue(stripsHidden(area = listOf(8, 20, 468, 372), stable = stable480))
    }

    @Test
    fun `REDESIGN-07 a tap with the strips shown acts on the page`() {
        val hidden = stripsHidden(area = stable480, stable = stable480)
        assertFalse(hidden)
        assertTrue(stripsOn(redesign = true, hidden = hidden, byArea = false))
    }

    @Test
    fun `REDESIGN-08 a tap brings hidden strips back on the old look too`() {
        // DHU 800x480, Android Auto 18.3 without the redesign: idle area against the strips' stable one.
        assertTrue(stripsHidden(area = listOf(12, 12, 788, 388), stable = listOf(12, 88, 712, 388)))
        assertFalse(stripsHidden(area = listOf(12, 88, 712, 388), stable = listOf(12, 88, 712, 388)))
        // The title there still follows the areas (spec title-with-strips).
        assertTrue(stripsOn(redesign = false, hidden = true, byArea = true))
        assertFalse(stripsOn(redesign = false, hidden = false, byArea = false))
    }

    @Test
    fun `REDESIGN-12 the HD media card ends the page and the strips do not move it`() {
        val stable = listOf(96, 88, 784, 712)
        val idle = listOf(96, 8, 860, 712)
        assertEquals(idle, pageArea(redesign = true, area = stable, stable = stable, idle = idle))
        assertEquals(listOf(96, 0, 860, 720), webViewBounds(1280, 720, pageArea(true, stable, stable, idle), redesign = true))
        assertEquals(idle, pageArea(redesign = true, area = idle, stable = stable, idle = idle))
        // An idle area from another layout never covers the card: full screen before the split, and on 800x480 the
        // split before full screen.
        assertEquals(listOf(96, 0, 784, 720), webViewBounds(1280, 720, pageArea(true, stable, stable, listOf(180, 8, 1272, 712)), redesign = true))
        assertEquals(listOf(8, 84, 712, 384), pageArea(true, listOf(8, 84, 712, 384), listOf(8, 84, 712, 384), listOf(8, 20, 468, 372)))
        // The old host lays the page out from the area itself.
        assertEquals(listOf(12, 88, 712, 388), pageArea(false, listOf(12, 88, 712, 388), listOf(12, 88, 712, 388), listOf(12, 12, 788, 388)))
    }

    @Test
    fun `REDESIGN-13 strips the host never hid count as shown`() {
        // DHU 1280x720 full screen: the strips stay up beside the bar and the area is never inside the stable one.
        val area = listOf(180, 8, 1272, 712)
        val stable = listOf(180, 8, 1188, 712)
        val hidden = stripsHidden(area = area, stable = stable)
        assertFalse(hidden)
        // The same on 1920x1080 full screen; and no areas yet reads as shown.
        assertFalse(stripsHidden(listOf(270, 12, 1908, 1068), listOf(270, 12, 1782, 1068)))
        assertFalse(stripsHidden(area = area, stable = null))
        assertTrue(stripsOn(redesign = true, hidden = hidden, byArea = false))
    }

    @Test
    fun `SWEEP-04 the title follows the strips the redesign draws`() {
        val w480 = listOf(8, 8, 792, 384)
        // 800x480 split with the media card: the host draws no strips.
        assertFalse(stripsShownOnRedesign(listOf(8, 20, 476, 372), listOf(8, 20, 476, 372), w480, 480))
        // The same split as the first area of the surface, so also the widest one.
        val split = widerArea(null, listOf(8, 20, 476, 372))
        assertFalse(stripsShownOnRedesign(split, split, split, 480))
        // 800x480 full screen: strips up, then hidden.
        assertTrue(stripsShownOnRedesign(listOf(8, 84, 716, 384), listOf(8, 84, 716, 384), w480, 480))
        assertFalse(stripsShownOnRedesign(w480, listOf(8, 84, 716, 384), w480, 480))
        // 1280x720 and 1920x1080: splits up and hidden, full screens with the strips the host keeps.
        val w720 = listOf(180, 8, 1272, 712)
        assertTrue(stripsShownOnRedesign(listOf(96, 88, 784, 712), listOf(96, 88, 784, 712), w720, 720))
        assertFalse(stripsShownOnRedesign(listOf(96, 8, 860, 712), listOf(96, 88, 784, 712), w720, 720))
        assertTrue(stripsShownOnRedesign(w720, listOf(180, 8, 1188, 712), w720, 720))
        // Paused in the 720p full screen the host pins the strips and the stable area grows to the whole area.
        assertTrue(stripsShownOnRedesign(w720, w720, w720, 720))
        val w1080 = listOf(270, 12, 1908, 1068)
        assertFalse(stripsShownOnRedesign(listOf(144, 12, 1290, 1068), listOf(144, 132, 1176, 1068), w1080, 1080))
        assertTrue(stripsShownOnRedesign(w1080, listOf(270, 12, 1782, 1068), w1080, 1080))
        // No areas yet: as before, shown.
        assertTrue(stripsShownOnRedesign(null, null, null, 480))
    }

    @Test
    fun `SWEEP-01 back to full screen the stale split area is confirmed`() {
        val full = listOf(0, 0, 800, 384)
        val split = listOf(0, 0, 476, 372)
        // DHU 800x480 redesign: full screen, then the host repeats the split area 40 ms later.
        assertTrue(confirmCard(redesign = true, before = full, now = split, noCard = full))
        // Beside a real card, the strips hiding or showing confirm nothing more (720p split).
        val card = listOf(96, 0, 860, 720)
        assertFalse(confirmCard(redesign = true, before = card, now = card, noCard = listOf(180, 0, 1280, 720)))
        assertFalse(confirmCard(redesign = true, before = split, now = full, noCard = full))
        // The old host confirms every area with a card, as before.
        assertTrue(confirmCard(redesign = false, before = listOf(0, 0, 464, 400), now = listOf(0, 0, 464, 400), noCard = listOf(0, 0, 800, 400)))
        assertFalse(confirmCard(redesign = false, before = null, now = listOf(0, 0, 800, 400), noCard = listOf(0, 0, 800, 400)))
    }

    @Test
    fun `SWEEP-02 the old host's wide strips column is not the redesign`() {
        // Old host on the DHU 1280x720: the surface leaves out its rail, and its strips column takes the area's left.
        assertFalse(redesign(1190, 700, listOf(100, 16, 1174, 684)))
        assertFalse(redesign(1190, 700, listOf(12, 16, 758, 684)))
        // The redesign at 1920x1080: full screen and the split with the media card.
        assertTrue(redesign(1920, 1080, listOf(270, 12, 1908, 1068)))
        assertTrue(redesign(1920, 1080, listOf(144, 12, 1290, 1068)))
    }

    @Test
    fun `REDESIGN-15 a car that never reports hidden strips times the title out`() {
        // Issue #21: bottom bar, the host hides the strips but keeps sending the area it had with them up.
        val widest = listOf(8, 8, 788, 384)
        assertTrue(bottomBar(480, widest))
        assertFalse(bottomBar(720, listOf(180, 8, 1272, 712))) // wide screen: vertical bar, strips always up
        assertTrue(stripsKept(shown = true, bottomBar = true, pinned = false, recent = true))
        assertFalse(stripsKept(shown = true, bottomBar = true, pinned = false, recent = false))
        assertTrue(stripsKept(shown = true, bottomBar = true, pinned = true, recent = false))
        // The timer never shows what the areas hide (the DHU hides the strips first); wide screens keep the areas.
        assertFalse(stripsKept(shown = false, bottomBar = true, pinned = true, recent = true))
        assertTrue(stripsKept(shown = true, bottomBar = false, pinned = false, recent = false))
    }

    @Test
    fun `REDESIGN-16 a host that never hides the strips gets them collapsed`() {
        // Issue #21, Caoa Changan UNI-T: vertical bar, no visible area after a template or a tap.
        assertFalse(bottomBar(1050, listOf(150, 24, 1761, 1026)))
        assertTrue(collapses(playing = true, onWatch = true, bottomBar = false, areaMoved = false))
        // The DHU moves the area when it shows the strips; the bottom bar's host hides them itself; paused or off a video.
        assertFalse(collapses(playing = true, onWatch = true, bottomBar = false, areaMoved = true))
        assertFalse(collapses(playing = true, onWatch = true, bottomBar = true, areaMoved = false))
        assertFalse(collapses(playing = false, onWatch = true, bottomBar = false, areaMoved = false))
        assertFalse(collapses(playing = true, onWatch = false, bottomBar = false, areaMoved = false))
        // The title goes with the whole set, and stays while the strips are pinned.
        assertTrue(stripsOnSilent(collapsed = false, pinned = false))
        assertFalse(stripsOnSilent(collapsed = true, pinned = false))
        assertTrue(stripsOnSilent(collapsed = true, pinned = true))
    }
}
