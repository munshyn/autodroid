package dev.begati.youtubeauto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** VTTL-12..14 (spec video-title): the car's strips stay up while a video is stopped. */
class VideoTitleTest {
    @Test
    fun `VTTL-12 a stopped video pins the car strips`() {
        assertTrue(stripsPinned(onWatch = true, playing = false, carApi = 4))
        assertTrue(stripsPinned(onWatch = true, playing = false, carApi = 7))
    }

    @Test
    fun `VTTL-13 a playing video or a page without a video leaves the strips unpinned`() {
        assertFalse(stripsPinned(onWatch = true, playing = true, carApi = 7))
        assertFalse(stripsPinned(onWatch = false, playing = false, carApi = 7))
        assertFalse(stripsPinned(onWatch = false, playing = true, carApi = 7))
    }

    @Test
    fun `VTTL-14 hosts below car api 4 never get the flag`() {
        assertFalse(stripsPinned(onWatch = true, playing = false, carApi = 3))
        assertFalse(stripsPinned(onWatch = true, playing = false, carApi = 1))
    }
}
