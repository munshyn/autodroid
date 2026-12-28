package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    private val id = "dQw4w9WgXcQ"
    private val yt = "https://m.youtube.com"

    @Test fun videosInAddresses() {
        for (url in listOf("$yt/watch?v=$id", "$yt/watch?list=PL1&v=$id&t=4s", "/watch?v=$id&pp=x%3D", "$yt/shorts/$id", "/shorts/$id?feature=share", "https://youtu.be/$id?si=x", "youtu.be/$id", "HTTPS://WWW.YouTube.com/watch?v=$id#a"))
            assertEquals(url, id, Links.video(url))
        for (url in listOf("", yt, "$yt/feed/history", "$yt/results?search_query=watch?v=$id", "$yt/watch?v=short", "https://example.com/watch?v=$id", "https://m.youtube.com.evil.example/watch?v=$id"))
            assertNull(url, Links.video(url))
    }

    @Test fun linksInWords() {
        assertEquals(id, Links.shared("A song\nhttps://youtu.be/$id?si=1"))
        assertNull(Links.shared("youtu.be/$id"))
        assertEquals(id, Links.typed(" youtu.be/$id "))
        assertNull(Links.typed("some words"))
        assertEquals("music:$id", wanted("https://music.youtube.com/watch?v=$id&si=1"))
        assertEquals(id, wanted("https://youtu.be/$id"))
        assertEquals("site:https://www.astro.com.my/a?b=1", wanted("Look: http://www.astro.com.my/a?b=1"))
        for (none in listOf("words", "https://m.youtube.com/feed/history", "https://localhost/", "ftp://a.example/")) assertNull(none, wanted(none))
    }

    @Test fun pages() {
        assertEquals("$yt/watch?v=$id&list=WL", Links.page("$id@WL"))
        assertEquals("$yt/watch?v=$id", Links.page("$id@a list!"))
        assertEquals("https://music.youtube.com/watch?v=$id", Links.page("music:$id"))
        assertEquals("$yt/watch?v=$id&autodroid=offline", Links.page("dl:$id"))
        assertTrue(Links.isOffline(Links.offline(id)) && Links.isWatch(Links.offline(id)))
        assertFalse(Links.isOffline("$yt/watch?v=$id"))
        assertTrue(Links.isMusic(Links.song(id)) && !Links.isWatch(Links.song(id)))
        assertFalse(Links.isMusic("https://music.youtube.com.evil.example/"))
        assertTrue(Links.isHome("$yt/") && Links.isHome("$yt/?app=m") && !Links.isHome("$yt/feed/history"))
        assertTrue(Links.isSignIn("https://accounts.google.com/x") && !Links.isSignIn("$yt/accounts.google.com"))
    }

    @Test fun otherWebsites() {
        for (url in listOf("https://www.astro.com.my", "https://m.youtube.com.evil.example/", "https://m.youtube.com@evil.example/x", "HTTP://a.example:80/?q")) assertTrue(url, Links.isSite(url))
        for (url in listOf("", "about:blank", "$yt/watch?v=$id", "https://music.youtube.com/", "https://YOUTU.be/x", "https://consent.youtube.com/m")) assertFalse(url, Links.isSite(url))
        assertEquals("astro.com.my", Links.site("https://www.astro.com.my/a"))
        assertEquals("https://a.example/x", Links.page("site:https://a.example/x"))
        assertEquals("nothing but websites", yt, Links.page("site:javascript:alert(1)"))
    }

    @Test fun websitesTyped() {
        for ((typed, page) in mapOf(" vimeo.com " to "https://vimeo.com", "http://a.example/x?y=1" to "https://a.example/x?y=1", "HTTPS://WWW.a.my" to "https://WWW.a.my", "a.example:8443/b" to "https://a.example:8443/b", "موقع.وزارة" to "https://موقع.وزارة"))
            assertEquals(page, Links.typedSite(typed))
        for (words in listOf("", "vimeo", "some words.com", "3.14", "me@mail.com", "javascript:alert(1.xx)", "file:///a.txt", "https://", "a..com", "Ph.D", ".com")) assertNull(words, Links.typedSite(words))
        assertEquals("https://www.google.com/search?q=a+%26+b", Links.searchWeb(" a & b "))
        assertEquals("https://www.vimeo.com/", Links.start("https://www.Vimeo.com/123?x#y"))
        assertEquals("vimeo.com/123", Links.short("https://www.vimeo.com/123"))
        assertEquals("vimeo.com", Links.short("https://vimeo.com/"))
    }

    @Test fun keptSites() {
        val one = KeptSites.with(null, "https://www.vimeo.com/123", " Vi\tmeo\n")
        val two = KeptSites.with(one, "https://archive.org/details/x", "")
        assertEquals(listOf("archive.org" to "https://archive.org/", "Vi meo" to "https://www.vimeo.com/"), KeptSites.read(two).map { it.name to it.url })
        assertTrue(KeptSites.has(two, "https://m.vimeo.com/other") && !KeptSites.has(two, "https://notvimeo.com/"))
        assertEquals("kept once", 2, KeptSites.read(KeptSites.with(two, "https://vimeo.com/", "Vimeo")).size)
        assertEquals(listOf("archive.org"), KeptSites.read(KeptSites.without(two, "https://vimeo.com/9")).map { it.name })
        assertTrue(KeptSites.read("nonsense\n\n").isEmpty() && KeptSites.read(null).isEmpty())
    }

    @Test fun whatAWebsiteTells() {
        val n = SiteNews.of("""{"frame":"a","video":true,"on":true,"at":5,"length":-3,"rate":0,"title":" T ","art":"file:///x"}""")!!
        assertEquals(listOf<Any>(5.0, 0.0, 1f, "T", ""), listOf(n.at, n.length, n.rate, n.title, n.art))
        for (none in listOf(null, "", "{", "{}")) assertNull(none, SiteNews.of(none))
        assertNull("no text box", n.field)
        val box = SiteNews.of("""{"frame":"a","field":"","words":"dune"}""")!!
        assertEquals(listOf("", "dune"), listOf(box.field, box.words))
    }

    @Test fun theGalleryHasVideosNames() {
        for (photo in listOf(true, false)) {
            val name = Links.gallery(7, photo)
            assertTrue(name, Links.isVideo(name))
            assertEquals(photo, Links.isPhoto(Links.offline(name)))
        }
    }

    @Test fun goingOnWhereItStopped() {
        assertEquals("$yt/watch?v=$id&t=42s", Links.resumed("$yt/watch?v=$id&t=3s", id to 42))
        assertEquals("$yt/watch?v=$id", Links.resumed("$yt/watch?v=$id", id to 4))
        assertEquals("$yt/watch?v=$id", Links.resumed("$yt/watch?v=$id", "aaaaaaaaaaa" to 42))
        assertEquals(yt, Links.resumed(yt, id to 42))
    }

    @Test fun autoplayIsABitOfACookie() {
        assertEquals("tz=Asia.KL&f5=20000", Page.autoplay("f5=30000&tz=Asia.KL", true))
        assertEquals("f5=30000", Page.autoplay(null, false))
        assertEquals("f5=20000", Page.autoplay("f5=nonsense", true))
    }

    @Test fun whatTheBrowserCallsItself() {
        val own = "Mozilla/5.0 (Linux; Android 17; V2515 Build/X; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/145.0.0.0 Mobile Safari/537.36"
        assertEquals("a tablet", own.replace("Mobile ", ""), Page.agent(own, Links.MUSIC))
        assertEquals(own.replace("; wv", ""), Page.agent(own, "https://films.example/"))
        assertEquals(own, Page.agent(own, Links.YOUTUBE))
    }
}
