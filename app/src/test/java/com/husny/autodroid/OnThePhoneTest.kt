package com.husny.autodroid

import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The downloads and shared files: the list, its rules, and the page that plays them. */
class OnThePhoneTest {
    private val id = "aaaaaaaaaaa"
    private val bytes = ByteArray(1000) { it.toByte() }
    private val html = File("src/main/assets/offline.html").readText()
    private val site = OfflineSite({ html }, { "Sorry" }, { "https://m.youtube.com" }) { if (it == id) Media("<b>&'", "Ch", "video/mp4", 1000, next = "photo--0002") { bytes.inputStream() } else null }

    @Test fun thePageOfAFile() {
        val page = String(site.answer(Links.offline(id), null)!!.body.readBytes())
        assertTrue(OfflineSite.FILES + id in page && OfflineSite.escape(Links.offline("photo--0002")) in page)
        assertFalse("<b>" in page || "{{" in page)
        assertTrue("location.replace" in String(site.answer(Links.offline("ccccccccccc"), null)!!.body.readBytes()))
        assertNull(site.answer("https://m.youtube.com/watch?v=$id", null))
        assertEquals(404, site.answer(OfflineSite.FILES + "ccccccccccc", null)!!.status)
    }

    @Test fun thePiecesOfAFile() {
        val a = site.answer(OfflineSite.FILES + id, "bytes=100-199")!!
        assertEquals(206, a.status)
        assertEquals("bytes 100-199/1000", a.headers["Content-Range"])
        // From the file's start: the WebView skips the first 100 itself.
        assertEquals(200, a.body.readBytes().size)
        assertEquals(416, site.answer(OfflineSite.FILES + id, "bytes=1000-")!!.status)
        assertEquals(200, site.answer(OfflineSite.FILES + id, null)!!.status)
        assertEquals(listOf(0L..999L, 5L..9L, 990L..999L, null, null), listOf("bytes=0-", "bytes=5-9", "bytes=-10", "bytes=a-b", "items=1-2").map { OfflineSite.range(it, 1000) })
    }

    @Test fun aFileTooLargeForTheWebView() {
        val site = OfflineSite({ html }, { "" }, { "" }) { Media("t", "", "video/mp4", 3_000_000_000) { bytes.inputStream() } }
        assertEquals(404, site.answer(OfflineSite.FILES + id, "bytes=0-")!!.status)
    }

    @Test fun theQueue() {
        val one = Clips().plus(id, 5)!!
        assertNull("already there", one.plus(id, 6))
        val failed = one.change(id) { it.copy(stage = Stage.FAILED, problem = "x", held = true) }
        assertEquals(Clip(id, since = 9), failed.plus(id, 9)!![id])
        assertEquals("b", Clips(listOf(Clip("a", since = 3), Clip("b", since = 1), Clip("c", since = 0, stage = Stage.DONE))).upNext!!.id)
        assertEquals(listOf(true, false), Clips(listOf(Clip("a"), Clip("b", stage = Stage.DONE))).held(true).all.map { it.held })
        assertNull(failed.known(id))
        assertEquals(id, one.known(id)!!.id)
    }

    @Test fun theListOnDiskIsThatOfOlderVersions() {
        val old = """[{"id":"$id","title":"T","author":"C","durationSec":61,"bytes":2000000,"state":"DONE","error":null,"addedAt":7,"progress":100}]"""
        val clip = Clips.of(old).all.single()
        assertEquals(Clip(id, "T", "C", 61, 2_000_000, Stage.DONE, "", 7, 100), clip)
        assertEquals(clip, Clips.of(Clips(listOf(clip)).toJson()).all.single())
    }

    @Test fun whatARowSays() {
        fun say(c: Clip) = c.state { text, with -> "$text $with" }
        assertEquals("${R.string.clip_needs_wifi} null", say(Clip(id, stage = Stage.RUNNING, held = true)))
        assertEquals("${R.string.clip_running} 40", say(Clip(id, stage = Stage.RUNNING, percent = 40)))
        assertEquals("${R.string.clip_failed} full", say(Clip(id, stage = Stage.FAILED, problem = "full")))
    }

    @Test fun problems() {
        for (e in listOf(UnknownHostException(), IOException("unexpected end of stream"), Refused(503))) assertTrue("$e", isNetwork(e))
        for (e in listOf(Refused(404), Expired(), IOException("write failed: ENOSPC (No space left on device)"), IllegalStateException())) assertFalse("$e", isNetwork(e))
        assertTrue(isDiskFull(joinProblem(IllegalStateException(), 4096)))
        assertFalse(isDiskFull(joinProblem(IllegalStateException(), 2_000_000_000)))
        assertEquals(listOf(true, false, true, false), listOf(mayDownload(true, true, true), mayDownload(true, false, true), mayDownload(true, false, false), mayDownload(false, true, false)))
    }
}
