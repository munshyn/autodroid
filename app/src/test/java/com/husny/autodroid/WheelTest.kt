package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WheelTest {
    private val did = mutableListOf<String>()
    private var due = false
    private val wheel = Wheel({ due = it != null }, { did += "skip$it" }, { did += "wind$it" })
    private fun down(again: Boolean = false) = wheel.key(NEXT, true, again)
    private fun up() = wheel.key(NEXT, false, false)
    private fun wait(steps: Int) = repeat(steps) { if (due) { due = false; wheel.tick() } }

    @Test fun shortPressSkips() { down(); up(); assertEquals(listOf("skip1"), did); assertFalse(due) }
    @Test fun longPressWinds() { down(); wait(3); up(); assertEquals(List(3) { "wind1" }, did) }
    @Test fun aLostReleaseEndsByItself() { down(); wait(50); assertEquals(6, did.size) }
    @Test fun aCarThatNeverReleasesOnlySkips() { down(); down(); down(); wait(9); assertEquals(listOf("skip1", "skip1"), did) }
    @Test fun aCarThatRepeatsTheKeyWinds() { down(true); down(true); wait(1); up(); assertEquals(listOf("wind1", "wind1"), did) }
    @Test fun theWindingKeysWindOnce() { wheel.key(REWIND, true, false); wheel.key(REWIND, true, true); wheel.key(REWIND, false, false); assertEquals(listOf("wind-1"), did) }
    @Test fun otherKeysAreNotForIt() = assertFalse(wheel.key(85, true, false))

    private companion object { const val NEXT = 87; const val REWIND = 89 }
}
