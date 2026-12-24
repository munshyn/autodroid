package dev.begati.youtubeauto

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ExtractionException

/** DL-08 (spec offline-download). */
class FetchTest {
    @Test
    fun `DL-08 the next range starts at the bytes already written`() {
        val total = 25_000_000L
        // Nothing yet: the first 10 MB.
        assertEquals(0L..9_999_999L, nextRange(0, total))
        // Network dropped after 12,345 bytes: resume there, 10 MB on.
        assertEquals(12_345L..10_012_344L, nextRange(12_345, total))
        // The last chunk stops at the end of the file.
        assertEquals(20_000_000L..24_999_999L, nextRange(20_000_000, total))
        // Complete: nothing left to ask.
        assertNull(nextRange(total, total))
        // Size not known yet (before the first answer): a full chunk from where the file is.
        assertEquals(5L..10_000_004L, nextRange(5, Long.MAX_VALUE))
        assertEquals(10_000_000L, CHUNK)
    }

    @Test
    fun `DL-08 a network error waits and a refusal fails`() {
        // A network that is up with no way out (car hotspot without LTE): these wait and resume, however many.
        for (e in listOf(UnknownHostException("rr1.googlevideo.com"), SocketTimeoutException("Read timed out"),
            IOException("unexpected end of stream"), HttpError(503), ExtractionException(IOException("reset"))))
            assertTrue("$e", waitable(e))
        // YouTube refusing the link, the link expired (its own single relink) or a full disk: not a network wait.
        for (e in listOf(HttpError(404), HttpError(410), HttpError(429), LinkExpired(), IOException("write failed: ENOSPC (No space left on device)"),
            ExtractionException("Sign in to confirm your age"), IllegalStateException()))
            assertFalse("$e", waitable(e))
    }

    @Test
    fun `DL-10 a mux that fails on a full disk is out of space`() {
        // MediaMuxer on a full disk throws an IllegalStateException that names no errno: with almost nothing free,
        // it reads "sem espaço"; with room left it keeps its own reason.
        val muxer = IllegalStateException("Failed to stop the muxer")
        assertTrue(noSpace(muxFailure(muxer, free = 4_096)))
        assertTrue(noSpace(muxFailure(muxer, free = LOW_SPACE - 1)))
        assertFalse(noSpace(muxFailure(muxer, free = LOW_SPACE)))
        assertEquals(muxer, muxFailure(muxer, free = 2_000_000_000))
        val enospc = IOException("write failed: ENOSPC (No space left on device)")
        assertEquals(enospc, muxFailure(enospc, free = 0))
    }
}
