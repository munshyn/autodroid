package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AdRulesTest {
    private val rules = AdRules { """
        ! a remark
        ||ads.example^
        ||track.example^${'$'}third-party
        /banner/*/img^
        |https://start.example/ad|
        .swf|
        ||shop.example/pop${'$'}popup
        ||cdn.example/ad.js${'$'}script,domain=news.example|~sport.news.example
        @@||ads.example/player.js${'$'}domain=tv.example
        ||must.example^${'$'}important
        @@||must.example^
        /ad[0-9]+\.gif/${'$'}image
        ||ima.example/ima3.js${'$'}script,redirect=google-ima.js:5
        ||csp.example^${'$'}csp=script-src 'none'
        *${'$'}ping,third-party
        ||gone.example^
        ||gone.example^${'$'}badfilter
        ||two.example/x${'$'}image
        ||two.example/x${'$'}image,badfilter
        *${'$'}image,domain=pics.*
        !#if env_firefox
        ||fox.example^
        !#else
        ||chrome.example^
        !#endif
        ##.ad-box
        ##.wide > .x
        ##[data-ad]
        news.example,~sport.news.example##.promo
        ok.example#@#.ad-box
        news.example##+js(noop)
        news.example##p:has-text(ad)
        @@||free.example^${'$'}generichide
    """.trimIndent().lineSequence() }

    private fun stop(url: String, from: String = "news.example", type: Int = AdRules.SCRIPT) = rules.stop(url, type, from)
    private fun stopped(url: String, from: String = "news.example", type: Int = AdRules.SCRIPT) = assertNotNull(url, stop(url, from, type))
    private fun fine(url: String, from: String = "news.example", type: Int = AdRules.SCRIPT) = assertNull(url, stop(url, from, type))

    @Test fun hosts() {
        for (u in listOf("https://ads.example/x", "https://a.ADS.example:443/", "https://ads.example")) stopped(u)
        for (u in listOf("https://bads.example/", "https://ads.example.org/", "https://x.example/?ads.example/")) fine(u)
        stopped("https://track.example/")
        fine("https://www.track.example/", from = "track.example")
    }

    @Test fun patterns() {
        stopped("https://a.example/banner/1/2/img?x")
        stopped("https://a.example/banner/1/img")
        fine("https://a.example/banner/1/imgs")
        stopped("https://start.example/ad")
        fine("https://start.example/ads")
        stopped("https://a.example/movie.swf")
        fine("https://a.example/movie.swf?x")
        stopped("https://a.example/ad12.gif", type = AdRules.IMAGE)
        fine("https://a.example/ad12.gif")
    }

    @Test fun options() {
        stopped("https://cdn.example/ad.js")
        for (from in listOf("sport.news.example", "other.example")) fine("https://cdn.example/ad.js", from)
        fine("https://cdn.example/ad.js", type = AdRules.IMAGE)
        fine("https://shop.example/pop")
        stopped("https://shop.example/pop", type = AdRules.POPUP)
        stopped("https://ads.example/", type = AdRules.POPUP)
        stopped("https://x.example/y", from = "www.pics.com.my", type = AdRules.IMAGE)
        fine("https://x.example/y", from = "pics.com.my")
    }

    @Test fun exceptions() {
        fine("https://ads.example/player.js", from = "www.tv.example")
        stopped("https://ads.example/player.js")
        stopped("https://must.example/")
        for (u in listOf("https://csp.example/", "https://gone.example/", "https://fox.example/")) fine(u)
        fine("https://two.example/x", type = AdRules.IMAGE)
        stopped("https://chrome.example/")
        assertEquals("google-ima.js", stop("https://ima.example/ima3.js")!!.stub)
    }

    @Test fun hiding() {
        fun hidden(host: String) = rules.hidden("https://$host/", host).lines().filter(String::isNotEmpty)
        fun named(host: String) = rules.named("https://$host/", host, listOf(".ad-box", ".wide", ".other")).lines().filter(String::isNotEmpty)
        assertEquals(listOf("[data-ad]", ".promo"), hidden("www.news.example"))
        assertEquals(listOf("[data-ad]"), hidden("sport.news.example"))
        assertEquals(listOf(".ad-box", ".wide > .x"), named("news.example"))
        assertEquals(listOf(".wide > .x"), named("ok.example"))
        assertEquals(emptyList<String>(), hidden("free.example") + named("free.example"))
    }

    @Test fun types() {
        assertEquals(AdRules.SCRIPT, AdRules.type("/a/b.js", "*/*", false))
        assertEquals(AdRules.FRAME, AdRules.type("/a.js", "text/html,application/xhtml+xml", false))
        assertEquals(AdRules.MEDIA or AdRules.DATA, AdRules.type("/a/b.m3u8", "*/*", false))
        // What isn't clear is not taken for a ping, which the lists stop everywhere.
        fine("https://api.example/data", type = AdRules.type("/data", "*/*", false))
    }

    @Test fun listsAreRenewedAfterFourDays() {
        val day = 24 * 3_600_000L
        assertEquals(listOf(false, false, true), listOf(0L, 4 * day - 1, 4 * day).map { Ads.due(50 * day, 50 * day + it) })
    }

    @Test fun owners() {
        assertEquals("astro.com.my", AdRules.root("www.astro.com.my"))
        assertEquals("example.com", AdRules.root("a.b.example.com"))
        assertEquals("example.com", AdRules.hostOf("https://user@example.com:80/x"))
    }
}
