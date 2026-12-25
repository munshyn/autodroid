package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TouchTest {
    @Test fun times() = assertEquals(listOf("0:00", "0:09", "1:05", "59:59", "1:00:00", "2:03:04", "0:00"), listOf(0L, 9, 65, 3599, 3600, 7384, -5).map(::clock))

    @Test fun aTapFindsThePlayerAndItsBar() {
        val p = Place.of("""{"player":[0,0,400,200],"bar":[100,180,300,190],"length":100,"at":12.5}""", 2f, 10, 0)
        assertEquals(listOf(-10, 10, 0), listOf(p.skip(20f, 50f), p.skip(700f, 50f), p.skip(20f, 401f)))
        assertEquals(50_000L, p.moment(410f, 370f))
        assertNull(p.moment(410f, 300f))
        assertEquals(12_500L, p.at)
        for (none in listOf(null, "null", "{", "{}")) assertEquals(0, Place.of(none, 1f, 0, 0).skip(1f, 1f))
    }

    @Test fun theFirstMoveSettlesTheDrag() {
        assertEquals(Drag.Does.SEEK, Drag(true, 60_000, 9f, 3f).does)
        assertEquals(Drag.Does.SCROLL, Drag(true, 0, 9f, 3f).does)
        assertEquals(Drag.Does.SCROLL, Drag(true, 60_000, 3f, 9f).does)
        assertEquals(Drag.Does.CHIPS, Drag(false, 0, 9f, 3f).does)
    }

    private fun drag(vararg dy: Float, gap: Long = 16, dx: Float = 0f) = Drag(false, 0, dx, dy[0]).apply { dy.forEachIndexed { i, y -> move(dx, y, 1000 + i * gap) } }

    @Test fun theWholeScreenIsTheWholeVideo() {
        val d = Drag(true, 100_000, -10f, 0f).apply { move(-200f, 0f, 1) }
        assertEquals(45_000L, d.moment(20_000, 800, 100_000))
        assertEquals(100_000L, d.moment(90_000, 800, 100_000))
    }

    @Test fun aFlingGoesTheWayOfTheDrag() {
        assertEquals("whatever the host's sign", listOf(3000, 3000), listOf(3000f, -3000f).map { drag(60f, 60f).fling(it) })
        assertEquals("a jitter at the end", 3000, drag(60f, 60f, 60f, -2f).fling(3000f))
        assertEquals("turned around", -3000, drag(50f, 50f, 50f, -40f, -40f).fling(3000f))
        assertEquals("more sideways than up", 0, drag(9f, 9f, dx = 8f).apply { move(50f, 1f, 2000) }.fling(3000f))
        assertEquals(0, Drag(true, 1000, 9f, 1f).fling(3000f))
    }

    @Test fun theSpeedIsThatOfTheLastMoment() {
        assertEquals(1000f, drag(16f, 16f, 16f, 16f).speed(), 1f)
        assertEquals("moves in one bundle", 0f, drag(16f, 16f, gap = 0).speed(), 0f)
        assertEquals(8000f, drag(900f, 900f, 900f, 900f).speed(), 0f)
        assertEquals(listOf(100L, 40L, 90L, 100L), listOf(drag(1f), drag(1f, 1f, 1f, gap = 10), drag(1f, 1f, 1f, gap = 60), drag(1f, 1f, 1f, gap = 2)).map { it.patience })
    }

    @Test fun theStartPageStopsAtARow() {
        val rows = """{"at":100,"end":900,"tops":[50,350,650,950,1250]}""" // stops: 0, 300, 600, 900
        assertEquals(400, Glide.rowAt(rows, 380, 2f)) // to 290: 300 is near
        assertEquals("never back", 400, Glide.rowAt(rows, 20, 2f))
        assertEquals(-200, Glide.rowAt(rows, -30, 2f))
        assertEquals("the end of the page", 1600, Glide.rowAt(rows, 9000, 2f))
        for (none in listOf(null, "null", """{"at":0,"end":9,"tops":[]}""")) assertNull(Glide.rowAt(none, 100, 1f))
    }

    @Test fun skipsWithinASecondAddUp() {
        assertEquals(20, SkipFlash.sum(10, 1000, 10, 2000))
        assertEquals(10, SkipFlash.sum(10, 1000, 10, 2001))
        assertEquals(-10, SkipFlash.sum(20, 1000, -10, 1100))
    }

    @Test fun theSeekPanelSaysWhereAndHowFar() {
        assertEquals("1:05 / 10:00" to "+0:45", SeekPanel.text(65_000, 20_000, 600_000))
        assertEquals("0:05 / 10:00" to "-0:15", SeekPanel.text(5_000, 20_000, 600_000))
    }

    @Test fun drivingBeginsLaterThanItEnds() = assertEquals(listOf(false, true, true, false), listOf(Speed.drives(false, 1.5f), Speed.drives(false, 2.1f), Speed.drives(true, 0.6f), Speed.drives(true, 0.4f)))
}
