package dev.begati.youtubeauto

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** DL-14, DL-19, DL-22 (spec offline-download). */
class OfflinePageTest {
    private val id = "dQw4w9WgXcQ"
    private val html = File("src/main/assets/offline_player.html").readText()
    private val file = File.createTempFile("yta", ".mp4").apply {
        deleteOnExit()
        writeBytes(ByteArray(1000) { (it % 251).toByte() })
    }
    private val done = Download(id, "Never <Gonna> \"Give\" & {{AUTHOR}}", "Rick's", 213, 1000, State.DONE, null, 1, 100)

    private fun serve(url: String, range: String? = null, ready: Download? = done) =
        offlineResponse(url, range, { html }, { if (it == ready?.id) ready else null }, { file })

    @Test
    fun `DL-14 the offline watch page is served from the device`() {
        val page = serve("https://m.youtube.com/watch?v=$id&yta_offline=1&t=42s")!!
        assertEquals(200, page.status)
        assertEquals("text/html", page.mime)
        val body = page.body.readBytes().decodeToString()
        // Plays the local file, with the stored title and channel (escaped: markup in a title stays text).
        assertTrue(body.contains("""src="https://m.youtube.com/yta_file/$id""""))
        assertTrue(body.contains("<title>Never &lt;Gonna&gt; &quot;Give&quot; &amp; {{AUTHOR}} - YouTube</title>"))
        assertTrue(body.contains("""data-author="Rick&#39;s""""))
        assertFalse(body.contains("<Gonna>"))
        // The player PAGE_JS drives: #movie_player with its video, the progress bar and the time row.
        for (part in listOf("id=\"movie_player\"", "<video", "ytPlayerProgressBarDragContainer", "player-controls-bottom-left",
            "player-time-display", "id=\"player-container-id\"")) assertTrue(part, body.contains(part))
        for (fn in listOf("getPlayerState", "getCurrentTime", "getDuration", "getVideoData", "getPlaybackRate",
            "setPlaybackRate", "isMuted", "unMute", "getAvailableAudioTracks", "getOption", "loadModule", "unloadModule",
            "setPlaybackQualityRange", "previousVideo", "nextVideo")) assertTrue(fn, body.contains("$fn:"))
        // The file itself, whole, when asked without a range.
        val whole = serve("https://m.youtube.com/yta_file/$id")!!
        assertEquals(200, whole.status)
        assertEquals("video/mp4", whole.mime)
        assertEquals("bytes", whole.headers["Accept-Ranges"])
        assertEquals(file.readBytes().toList(), whole.body.readBytes().toList())
        // Not downloaded (or deleted since a list showed it): never asked of YouTube. The page goes to the start page
        // in its place, the file is a 404; YouTube's own pages go on.
        val gone = offlineResponse("https://m.youtube.com/watch?v=$id&yta_offline=1", null, { html }, { null }, { file },
            "https://m.youtube.com/feed/subscriptions")!!
        assertEquals(200, gone.status)
        assertEquals("""<script>location.replace("https://m.youtube.com/feed/subscriptions")</script>""", gone.body.readBytes().decodeToString())
        assertEquals(404, serve("https://m.youtube.com/yta_file/$id", ready = null)!!.status)
        assertNull(serve("https://m.youtube.com/watch?v=$id"))
        assertNull(serve("https://m.youtube.com/watch?v=$id&yta_offline=10"))
        assertNull(serve("https://m.youtube.com/yta_file/../downloads.json"))
        assertTrue(isOfflineUrl(offlineUrl(id)))
        assertFalse(isOfflineUrl("https://m.youtube.com/"))
    }

    @Test
    fun `DL-19 a range request gets the asked bytes with 206`() {
        val bytes = file.readBytes()
        fun check(range: String, from: Int, to: Int) {
            val r = serve("https://m.youtube.com/yta_file/$id", range)!!
            assertEquals(range, 206, r.status)
            assertEquals(range, "bytes $from-$to/1000", r.headers["Content-Range"])
            assertEquals(range, "${to - from + 1}", r.headers["Content-Length"])
            assertEquals(range, "bytes", r.headers["Accept-Ranges"])
            // What the WebView delivers: it skips the body to the range's start itself (see Served).
            assertEquals(range, from.toLong(), r.body.skip(from.toLong()))
            assertEquals(range, bytes.copyOfRange(from, to + 1).toList(), r.body.readBytes().toList())
        }
        check("bytes=100-199", 100, 199)
        check("bytes=800-", 800, 999) // a seek to 80%: from there to the end
        check("bytes=0-", 0, 999)
        check("bytes=-10", 990, 999)
        check("bytes=990-5000", 990, 999)
        assertEquals(800L..999L, parseRange("bytes=800-", 1000))
        assertNull(parseRange(null, 1000))
        assertNull(parseRange("bytes=-", 1000))
        assertNull(parseRange("items=0-10", 1000))
        assertTrue(parseRange("bytes=1000-", 1000)!!.isEmpty())
    }

    @Test
    fun `DL-19 a range outside the file gets 416`() {
        // Past the end, reversed, or none of the last 0 bytes: nothing of the file, so 416 with the size, no body.
        for (range in listOf("bytes=2000-", "bytes=1000-", "bytes=500-100", "bytes=-0")) {
            val r = serve("https://m.youtube.com/yta_file/$id", range)!!
            assertEquals(range, 416, r.status)
            assertEquals(range, "bytes */1000", r.headers["Content-Range"])
            assertEquals(range, 0, r.body.readBytes().size)
            assertTrue(range, r.status in REASONS)
        }
        // A header that is not a byte range is ignored: the whole file.
        assertEquals(200, serve("https://m.youtube.com/yta_file/$id", "bytes=-")!!.status)
        assertEquals(200, serve("https://m.youtube.com/yta_file/$id", "items=0-10")!!.status)
    }

    @Test
    fun `DL-22 the player page has no outside resources`() {
        val body = serve(offlineUrl(id))!!.body.readBytes().decodeToString()
        // The only address in the page is the local file's, answered on the device.
        val urls = Regex("""(https?:)?//[\w.-]+\.\w+[^\s"'<>)]*""").findAll(body).map { it.value }.toList()
        assertEquals(listOf("https://m.youtube.com/yta_file/$id"), urls)
        for (tag in listOf("<img", "<link", "<iframe", "@import", "url(")) assertFalse(tag, body.contains(tag))
        assertFalse(Regex("""<script[^>]+src""").containsMatchIn(body))
    }
}
