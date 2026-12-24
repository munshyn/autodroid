package dev.begati.youtubeauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PLB-01..07 (spec playlist-button). */
class PlaylistButtonTest {
    private val mix = "https://m.youtube.com/watch?v=kJQP7kiw5Fk&list=RDkJQP7kiw5Fk"
    private val video = "https://m.youtube.com/watch?v=kJQP7kiw5Fk"
    private val home = "https://m.youtube.com/"

    @Test
    fun `PLB-01 a video in a list gets the playlist button before settings`() {
        assertEquals(listOf("previous", "next", "map", "settings"), mapStrip(onWatch = true, hasNext = true, inList = true))
        assertEquals(listOf("previous", "playlist", "map", "settings"), mapStrip(onWatch = true, hasNext = false, inList = true))
    }

    @Test
    fun `PLB-02 no playlist button outside a list`() {
        // The strip's inList comes from the page's URL (playlistRowShown), as YoutubeScreen builds it.
        assertEquals(listOf("previous", "next", "map", "settings"), mapStrip(onWatch = true, hasNext = true, inList = playlistRowShown(video)))
        assertEquals(listOf("goto", "map", "settings"), mapStrip(onWatch = false, hasNext = true, inList = playlistRowShown(home)))
        assertEquals(listOf("goto", "map", "settings"), mapStrip(onWatch = false, hasNext = true, inList = playlistRowShown("https://m.youtube.com/playlist?list=PLx1x1x1x1x1")))
        assertEquals(listOf("previous", "next", "map", "settings"), mapStrip(onWatch = true, hasNext = true, inList = playlistRowShown(mix)))
    }

    @Test
    fun `PLB-04 entering or leaving a list rebuilds the side strip`() {
        assertTrue(stripStale(mix, watch = true, inList = false)) // video outside a list -> same video in a mix
        assertTrue(stripStale(video, watch = true, inList = true)) // mix -> video outside a list
        assertTrue(stripStale(home, watch = true, inList = true)) // mix -> off a video
        assertFalse(stripStale(mix, watch = true, inList = true))
        assertFalse(stripStale(video, watch = true, inList = false))
        assertFalse(stripStale(home, watch = false, inList = false))
    }

    private val videos = (1..10).map { PlaylistVideo("vid%08d".format(it), "Title $it", "Channel $it") }

    @Test
    fun `PLB-06 the list starts at the playing video even when it fits`() {
        assertEquals(videos.subList(4, 10), playlistWindow(videos, playingAt = 4, limit = 50))
        assertEquals(videos.subList(4, 7), playlistWindow(videos, playingAt = 4, limit = 3))
        assertEquals(videos.subList(9, 10), playlistWindow(videos, playingAt = 9, limit = 50))
        assertEquals(videos, playlistWindow(videos, playingAt = 0, limit = 50))
        // A video the list holds twice: the copy the panel marks, not the first one.
        fun row(id: String, sel: Boolean = false) =
            """{"playlistPanelVideoRenderer":{"videoId":"$id","title":{"simpleText":"T $id"},"selected":$sel}}"""
        val (a, b, c) = listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc")
        val p = parsePlaylistPanel("""{"playlistId":"PL1234567890","contents":[${row(a)},${row(b)},${row(c)},${row(a, true)},${row(b)}]}""")!!
        assertEquals(a, p.playing)
        assertEquals(listOf(a, b), playlistWindow(p.videos, p.playingAt, limit = 50).map { it.id })
    }

    @Test
    fun `PLB-07 an unknown playing video starts the list at the top`() {
        assertEquals(videos, playlistWindow(videos, playingAt = null, limit = 50))
        assertEquals(videos.subList(0, 3), playlistWindow(videos, playingAt = null, limit = 3))
        // The panel marks none and the car's video is not in it: no position, so the top.
        val p = parsePlaylistPanel("""{"playlistId":"PL1234567890","contents":[{"playlistPanelVideoRenderer":{"videoId":"aaaaaaaaaaa"}},{"playlistPanelVideoRenderer":{"videoId":"bbbbbbbbbbb"}}]}""", pageVideo = "zzzzzzzzzzz")!!
        assertEquals(null, p.playingAt)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), playlistWindow(p.videos, p.playingAt, limit = 50).map { it.id })
    }
}
