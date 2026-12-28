package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadTest {
    private val did = ArrayList<String>()
    private val pad = PadTouch(8f, object : PadTouch.Hand {
        override fun move(dx: Float, dy: Float) { did += "move" }
        override fun tap() { did += "tap" }
        override fun hold() { did += "hold" }
        override fun lift() { did += "lift" }
        override fun scroll(dx: Float, dy: Float) { did += "scroll ${dx.toInt()} ${dy.toInt()}" }
    })

    @Test fun `a short touch is a click, though it trembles`() { pad.down(10f, 10f, 0); pad.move(13f, 12f, 20); pad.up(); assertEquals(listOf("tap"), did) }

    @Test fun `a finger that slides moves the pointer and clicks nothing`() {
        pad.down(10f, 10f, 0); pad.move(30f, 10f, 20); pad.move(40f, 10f, 30); assertFalse(pad.held()); pad.up()
        assertEquals(listOf("move"), did)
    }

    @Test fun `a finger that rests first drags`() { pad.down(10f, 10f, 0); assertTrue(pad.held()); pad.move(30f, 10f, 400); pad.up(); assertEquals(listOf("hold", "move", "lift"), did) }

    @Test fun `two fingers scroll, and the last one to leave does nothing`() {
        pad.down(10f, 10f, 0); pad.count(2, 50f, 10f, 10); pad.move(50f, 30f, 20); pad.count(1, 10f, 30f, 30); pad.move(90f, 90f, 40); pad.up()
        assertEquals(listOf("scroll 0 20"), did)
    }

    @Test fun `a drag that is broken off lets go`() { pad.down(1f, 1f, 0); pad.held(); pad.cancel(); pad.up(); assertEquals(listOf("hold", "lift"), did) }

    @Test fun `fast fingers go further, within limits`() {
        assertTrue(PadTouch.gain(1f, 16) < 1.3f)
        assertEquals(3.6f, PadTouch.gain(500f, 0), 0.001f)
    }
}
