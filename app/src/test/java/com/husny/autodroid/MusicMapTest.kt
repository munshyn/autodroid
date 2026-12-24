package com.husny.autodroid

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Google Maps beside the page, and YouTube Music with synced lyrics. */
class MusicMapTest {
    @Test
    fun `the map takes the left 45 percent and leaves the rest to the page`() {
        assertEquals(listOf(0, 0, 360, 400) to listOf(360, 0, 800, 400), splitBounds(listOf(0, 0, 800, 400), true))
        assertEquals(null to listOf(0, 0, 800, 400), splitBounds(listOf(0, 0, 800, 400), false))
        // Beside a media card there is no room for both.
        assertEquals(null to listOf(0, 0, 468, 372), splitBounds(listOf(0, 0, 468, 372), true))
    }

    @Test
    fun `lrc times are read and the line at a position is found`() {
        val l = parseLrc("[ar:x]\n[00:28.76] Satu\n[01:02.5]Dua\n[00:40][02:00.123] Ulang\nno time")
        assertEquals(listOf(28_760L to "Satu", 40_000L to "Ulang", 62_500L to "Dua", 120_123L to "Ulang"), l.map { it.ms to it.text })
        assertEquals(-1, lineAt(l, 1000))
        assertEquals(0, lineAt(l, 28_760))
        assertEquals(2, lineAt(l, 119_000))
        assertTrue(parseLrc("plain words").isEmpty())
    }

    @Test
    fun `titles lose the extras that lyrics sources don't have`() {
        assertEquals("Dalam Sujudku", cleanTitle("Dalam Sujudku (From \"Dia Bukan Syurga\")"))
        assertEquals("Song", cleanTitle("Song (Official Music Video) [HD]"))
        assertEquals("Song (Remix)", cleanTitle("Song (Remix)"))
    }

    @Test
    fun `only synced lyrics of the same cut are used`() {
        val r = JSONArray("""[{"duration":48.0,"syncedLyrics":"short"},{"duration":270.0,"syncedLyrics":"far"},{"duration":269.0,"syncedLyrics":"near"},{"duration":268.0,"syncedLyrics":null}]""")
        assertEquals("near", bestMatch(r, 268))
        assertNull(bestMatch(r, 180))
    }

    @Test
    fun `youtube music pages are music, not videos`() {
        assertTrue(isMusicUrl("https://music.youtube.com/watch?v=MGODKGNbits"))
        assertFalse(isMusicUrl("https://m.youtube.com/watch?v=MGODKGNbits"))
        assertFalse(isMusicUrl("https://music.youtube.com.evil.example/"))
        assertFalse(isWatchUrl("https://music.youtube.com/watch?v=MGODKGNbits"))
        assertTrue(isWatchUrl("https://m.youtube.com/watch?v=MGODKGNbits"))
        assertEquals("https://music.youtube.com/watch?v=MGODKGNbits", watchUrl("music:MGODKGNbits"))
        assertEquals(listOf("goto", "lyrics", "map", "settings"), mapStrip(onWatch = false, hasNext = false, inList = false, music = true))
    }

    @Test
    fun `the map can sit on the right and take another share`() {
        assertEquals(listOf(320, 0, 800, 400) to listOf(0, 0, 320, 400), splitBounds(listOf(0, 0, 800, 400), true, 60, right = true))
        assertEquals(listOf(0, 0, 280, 400) to listOf(280, 0, 800, 400), splitBounds(listOf(0, 0, 800, 400), true, 35))
    }

    @Test
    fun `a place shared from google maps becomes a destination`() {
        assertEquals("KSL City, 33, Jalan Seladang, Johor Bahru", sharedPlace("KSL City\n33, Jalan Seladang, Johor Bahru\n\nhttps://maps.app.goo.gl/AbC123"))
        assertEquals("https://maps.app.goo.gl/AbC123", sharedPlace("https://maps.app.goo.gl/AbC123"))
        assertNull(sharedPlace("Song https://youtu.be/MGODKGNbits"))
        assertNull(sharedPlace(null))
    }

    @Test
    fun `youtube music's own lyrics are read with or without times`() {
        val timed = pageLyrics("""[[0,"\u266A"],[28360,"Setiap langkah"]]""")
        assertEquals(listOf(0L to "", 28_360L to "Setiap langkah"), timed.map { it.ms to it.text })
        assertTrue(isTimed(timed))
        assertFalse(isTimed(pageLyrics("""[[-1,"Yeah"],[-1,"I've been tryna call"]]""")))
        assertTrue(pageLyrics("[]").isEmpty() && pageLyrics("nonsense").isEmpty())
    }

    @Test
    fun `settings groups show their current values`() {
        val prefs = MemoryPrefs()
        val names = mapOf(
            R.string.quality_360 to "360p", R.string.speed_normal to "Normal", R.string.aspect_fill to "Fill", R.string.map_dark to "Dark",
            R.string.map_left to "Left", R.string.map_medium to "Medium", R.string.map_right to "Right", R.string.flag_skip_ads to "Block ads",
            R.string.flag_sponsor_block to "Skip sponsors", R.string.setting_off to "Off", R.string.wifi_only_off to "Any network",
        )
        fun line(group: Int) = groupSummary(group, prefs) { names.getValue(it) }
        assertEquals("360p \u00b7 Normal \u00b7 Fill", line(R.string.group_playback))
        assertEquals("Block ads \u00b7 Skip sponsors", line(R.string.group_ads))
        assertEquals("Dark \u00b7 Left \u00b7 Medium", line(R.string.group_map))
        assertEquals("Any network", line(R.string.group_downloads))
        prefs.map["mapSide"] = "right"; prefs.map["skipAds"] = false; prefs.map["sponsorBlock"] = false
        assertEquals("Dark \u00b7 Right \u00b7 Medium", line(R.string.group_map))
        assertEquals("Off", line(R.string.group_ads))
    }
}
