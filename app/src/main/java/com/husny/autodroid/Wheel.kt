package com.husny.autodroid

import android.view.KeyEvent

/**
 * The steering wheel's next and previous: a short press goes to another video, a long one winds, 10 s every half second until it is let go.
 * Cars differ: some repeat the key while it is held, some send press and release at once, some never send the release. [after] runs
 * [tick] once in so many ms (null: not any more); [skip] and [wind] get the direction, 1 or -1.
 */
internal class Wheel(private val after: (Long?) -> Unit, private val skip: (Int) -> Unit, private val wind: (Int) -> Unit) {
    private enum class Press { SHORT, LONG, STUCK }

    private var way = 0 // of the key that is down
    private var press = Press.SHORT
    private var silent = 0 // ticks since the car last repeated the key
    private var noRelease = false // this car doesn't send it

    /** Whether [code] was for the wheel; [again] if the car repeats it or calls it a long press. */
    fun key(code: Int, down: Boolean, again: Boolean): Boolean {
        val way = when (code) {
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> 1
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> -1
            else -> return false
        }
        if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
            if (down && !again) wind(way)
        } else if (!down) release(way) else if (again) held(way) else pressed(way)
        return true
    }

    private fun pressed(to: Int) {
        // Down while down: the release never came, and never will. Such a car can only skip.
        if (way != 0) noRelease = true
        if (noRelease) {
            end()
            return skip(to)
        }
        way = to
        press = Press.SHORT
        after(STEP)
    }

    private fun held(to: Int) {
        if (way == 0 && !noRelease) way = to // the first we hear of it
        if (way != to) return
        silent = 0
        if (press == Press.SHORT) wound()
    }

    private fun release(to: Int) {
        if (way != to) return
        val short = press == Press.SHORT
        end()
        if (short) skip(to)
    }

    fun tick() {
        if (way == 0 || press == Press.STUCK) return
        // Held for 3 s with no word from the car: the release may have got lost.
        if (press == Press.LONG && ++silent * STEP >= 3000) press = Press.STUCK else wound()
    }

    private fun wound() {
        if (press == Press.SHORT) { after(null); silent = 0 }
        press = Press.LONG
        wind(way)
        after(STEP)
    }

    private fun end() {
        after(null)
        way = 0
        press = Press.SHORT
    }

    private companion object { const val STEP = 500L }
}
