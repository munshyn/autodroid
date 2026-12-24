package dev.begati.youtubeauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PLV-01..10 (spec playlist-view): the playlist row, the list read from YouTube's playlist panel, and a pick. */
class PlaylistTest {
    // YouTube's playlistPanelRenderer as the page holds it (shape measured on the DHU, mix RDkJQP7kiw5Fk).
    private fun video(id: String, title: String, channel: String, selected: Boolean = false) =
        """{"playlistPanelVideoRenderer":{"videoId":"$id","title":{"simpleText":"$title"},""" +
            """"shortBylineText":{"runs":[{"text":"$channel"}]},"selected":$selected}}"""

    private fun panel(list: String, title: String?, vararg videos: String) =
        """{"playlistId":"$list",${title?.let { "\"title\":\"$it\"," } ?: ""}"contents":[${videos.joinToString(",")}]}"""

    private val mix = panel(
        "RDkJQP7kiw5Fk", "Mix - Luis Fonsi - Despacito ft. Daddy Yankee",
        video("kJQP7kiw5Fk", "Despacito", "Luis Fonsi", selected = true),
        video("NUsoVlDFqZg", "Bailando", "Enrique Iglesias"),
        video("TyHvyGVs42U", "Échame La Culpa", "Luis Fonsi"),
    )

    @Test
    fun `PLV-01 a video inside a list shows the playlist row`() {
        assertTrue(playlistRowShown("https://m.youtube.com/watch?v=kJQP7kiw5Fk&list=RDkJQP7kiw5Fk"))
        assertTrue(playlistRowShown("https://m.youtube.com/watch?v=NUsoVlDFqZg&list=RDkJQP7kiw5Fk&index=2"))
        assertTrue(playlistRowShown("https://m.youtube.com/watch?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG&v=kJQP7kiw5Fk"))
    }

    @Test
    fun `PLV-02 a page outside a list hides the playlist row`() {
        assertFalse(playlistRowShown("https://m.youtube.com/watch?v=kJQP7kiw5Fk"))
        assertFalse(playlistRowShown("https://m.youtube.com/playlist?list=RDkJQP7kiw5Fk"))
        assertFalse(playlistRowShown("https://m.youtube.com/"))
        assertFalse(playlistRowShown("https://m.youtube.com/watch?v=kJQP7kiw5Fk&list="))
    }

    @Test
    fun `PLV-03 the videos keep the list order with title and channel`() {
        val p = parsePlaylistPanel(mix)!!
        assertEquals(
            listOf(
                PlaylistVideo("kJQP7kiw5Fk", "Despacito", "Luis Fonsi"),
                PlaylistVideo("NUsoVlDFqZg", "Bailando", "Enrique Iglesias"),
                PlaylistVideo("TyHvyGVs42U", "Échame La Culpa", "Luis Fonsi"),
            ),
            p.videos,
        )
        // Titles in runs, as YouTube also sends them.
        val runs = panel("PL1", null, """{"playlistPanelVideoRenderer":{"videoId":"aaaaaaaaaaa","title":{"runs":[{"text":"Part "},{"text":"one"}]},"shortBylineText":{"runs":[{"text":"Ch"}]}}}""")
        assertEquals(listOf(PlaylistVideo("aaaaaaaaaaa", "Part one", "Ch")), parsePlaylistPanel(runs)!!.videos)
    }

    @Test
    fun `PLV-04 the list is titled with the playlist title or the fallback`() {
        assertEquals("Mix - Luis Fonsi - Despacito ft. Daddy Yankee", playlistTitle(parsePlaylistPanel(mix)!!, "Vídeos da playlist"))
        val untitled = parsePlaylistPanel(panel("PL1", null, video("aaaaaaaaaaa", "A", "Ch")))!!
        assertEquals("Vídeos da playlist", playlistTitle(untitled, "Vídeos da playlist"))
        val blank = parsePlaylistPanel(panel("PL1", " ", video("aaaaaaaaaaa", "A", "Ch")))!!
        assertEquals("Vídeos da playlist", playlistTitle(blank, "Vídeos da playlist"))
    }

    @Test
    fun `PLV-05 the selected video is marked as playing`() {
        assertEquals("kJQP7kiw5Fk", parsePlaylistPanel(mix)!!.playing)
        // The list moved on by itself: YouTube's panel now selects item 2.
        val later = panel(
            "RDkJQP7kiw5Fk", "Mix",
            video("kJQP7kiw5Fk", "Despacito", "Luis Fonsi"),
            video("NUsoVlDFqZg", "Bailando", "Enrique Iglesias", selected = true),
        )
        assertEquals("NUsoVlDFqZg", parsePlaylistPanel(later)!!.playing)
        assertNull(parsePlaylistPanel(panel("PL1", "T", video("aaaaaaaaaaa", "A", "Ch")))!!.playing)
        // A panel that marks none (a long list's loaded part): the car page's video, when the list holds it.
        val unmarked = panel("WL", "Watch later", video("aaaaaaaaaaa", "A", "Ch"), video("bbbbbbbbbbb", "B", "Ch"))
        val p = parsePlaylistPanel(unmarked, pageVideo = "bbbbbbbbbbb")!!
        assertEquals("bbbbbbbbbbb", p.playing)
        assertNull(playlistPick("bbbbbbbbbbb", p.playing, p.listId))
        assertNull(parsePlaylistPanel(unmarked, pageVideo = "ccccccccccc")!!.playing)
        // The panel's mark wins over the page's video.
        assertEquals("kJQP7kiw5Fk", parsePlaylistPanel(mix, pageVideo = "NUsoVlDFqZg")!!.playing)
    }

    @Test
    fun `PLV-06 picking another video opens it in the same list`() {
        assertEquals(
            "https://m.youtube.com/watch?v=TyHvyGVs42U&list=RDkJQP7kiw5Fk",
            playlistPick("TyHvyGVs42U", playingId = "kJQP7kiw5Fk", listId = "RDkJQP7kiw5Fk"),
        )
    }

    @Test
    fun `PLV-07 picking the playing video only closes`() {
        assertNull(playlistPick("kJQP7kiw5Fk", playingId = "kJQP7kiw5Fk", listId = "RDkJQP7kiw5Fk"))
    }

    @Test
    fun `PLV-08 mixes watch later and liked parse like a playlist`() {
        for (list in listOf("RDkJQP7kiw5Fk", "WL", "LL", "PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG")) {
            val p = parsePlaylistPanel(panel(list, "T", video("kJQP7kiw5Fk", "Despacito", "Luis Fonsi", selected = true)))!!
            assertEquals(list, p.listId)
            assertEquals(listOf(PlaylistVideo("kJQP7kiw5Fk", "Despacito", "Luis Fonsi")), p.videos)
        }
    }

    @Test
    fun `PLV-09 a page without the list gives no videos`() {
        assertNull(parsePlaylistPanel(null))
        assertNull(parsePlaylistPanel("null"))
        assertNull(parsePlaylistPanel(""))
        assertNull(parsePlaylistPanel("{not json"))
        assertNull(parsePlaylistPanel(panel("RDkJQP7kiw5Fk", "Mix")))
        assertNull(parsePlaylistPanel("""{"title":"Mix","contents":[${video("kJQP7kiw5Fk", "A", "B")}]}"""))
    }

    @Test
    fun `PLV-10 over the limit the list starts at the playing video`() {
        val videos = (1..10).map { PlaylistVideo("vid%08d".format(it), "T$it", "C") }
        // Within the limit the list also starts at the playing video now: PLB-06 (spec playlist-button) replaces it.
        // Over it: from the playing video on.
        assertEquals(videos.subList(6, 10), playlistWindow(videos, playingAt = 6, limit = 6))
        assertEquals(videos.subList(2, 8), playlistWindow(videos, playingAt = 2, limit = 6))
        // No video marked: the list's start.
        assertEquals(videos.subList(0, 6), playlistWindow(videos, playingAt = null, limit = 6))
    }
}
