package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeDataTest {
    private fun page(json: String) = "<script>var ytInitialData = $json;</script>"
    private fun item(id: String, title: String, more: String = "") = """{"x":{"videoId":"$id","title":{"simpleText":"$title"}$more}}"""
    private val a = "aaaaaaaaaaa"
    private val b = "bbbbbbbbbbb"

    @Test fun videosOfAPage() {
        val html = page("""[${item(a, "One", ""","shortBylineText":{"runs":[{"text":"Ch"}]},"ownerText":{"simpleText":"No"}""")},{"deep":[${item(b, "Two", ""","ownerText":{"simpleText":"Owner"}""")}]},${item(a, "Again")},{"videoId":"notitle0000"}]""")
        assertEquals(listOf(Video(a, "One", "Ch"), Video(b, "Two", "Owner")), YouTubeData.videos(html))
        assertEquals(50, YouTubeData.videos(page((100..160).joinToString(",", "[", "]") { item("v$it", "T") })).size)
        for (none in listOf("<html>", page("{}"))) assertTrue(YouTubeData.videos(none).isEmpty())
    }

    @Test fun theNewKindOfItem() {
        fun lockup(id: String, kind: String) = """{"contentId":"$id","contentType":"LOCKUP_CONTENT_TYPE_$kind","metadata":{"lockupMetadataViewModel":{"title":{"content":"T$id"}}}}"""
        val html = page("[${lockup(a, "VIDEO")},${lockup("PLmine", "PLAYLIST")},${lockup("WL", "PLAYLIST")}]")
        assertEquals(listOf(Video(a, "T$a")), YouTubeData.videos(html))
        assertEquals(listOf(Video("PLmine", "TPLmine")), YouTubeData.playlists(html))
    }

    @Test fun theMediaList() {
        assertEquals("https://www.youtube.com/playlist?list=WL", YouTubeData.page("watch_later"))
        assertEquals("https://www.youtube.com/playlist?list=PLmine", YouTubeData.page("list:PLmine"))
        assertNull(YouTubeData.page("list:no!")); assertNull(YouTubeData.page("what"))
        assertEquals("$a@LL", YouTubeData.mediaId(a, "liked"))
        assertEquals(a, YouTubeData.mediaId(a, "history"))
        assertEquals(R.string.signed_out, MediaService.why(signedIn = false, failed = true).first)
        assertEquals(R.string.list_failed, MediaService.why(signedIn = true, failed = true).first)
        assertEquals(R.string.list_empty, MediaService.why(signedIn = true, failed = false).first)
    }

    private fun row(id: String, on: Boolean = false) = """{"playlistPanelVideoRenderer":{"videoId":"$id","title":{"simpleText":"T"},"selected":$on}}"""

    @Test fun aPlaylist() {
        val p = Playlist.of("""{"id":"RDx","title":"Mix","rows":[${row(a)},{},${row(b, true)}]}""", a)!!
        assertEquals(listOf(a, b), p.videos.map { it.id })
        assertEquals("the marked one", b, p.playing)
        assertEquals(listOf(b), p.from(6).map { it.id })
        assertEquals("https://m.youtube.com/watch?v=$a&list=RDx", p.page(p.videos[0]))
        assertEquals("the page's one", b, Playlist.of("""{"id":"WL","rows":[${row(a)},${row(b)}]}""", b)!!.playing)
        for (none in listOf(null, "null", "{", """{"id":"WL","rows":[]}""", """{"rows":[${row(a)}]}""")) assertNull(none, Playlist.of(none, a))
    }

    @Test fun sponsoredParts() {
        val url = Sponsors.address(a)
        assertTrue(url, Regex("https://sponsor.ajay.app/api/skipSegments/[0-9a-f]{4}\\?categories=.*").matches(url) && a !in url)
        val json = """[{"videoID":"$b","segments":[{"segment":[1,2]}]},{"videoID":"$a","segments":[{"segment":[5,9.5],"actionType":"skip"},{"segment":[20,30],"actionType":"mute"},{"segment":[9,9]}]}]"""
        assertEquals(listOf(5.0 to 9.5), Sponsors.parts(json, a).map { it.from to it.to })
        val jumps = mutableListOf<Double>()
        assertTrue(Sponsors.parts(json, "ccccccccccc").isEmpty() && jumps.isEmpty())
    }
}
