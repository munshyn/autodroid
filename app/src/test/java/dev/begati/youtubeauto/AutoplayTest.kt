package dev.begati.youtubeauto

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AUTO-01..07 (spec autoplay-setting). */
class AutoplayTest {
    @Test
    fun `AUTO-01 the autoplay setting follows fullscreen in Playback and is on by default`() {
        val playback = PHONE_GROUPS.single { it.first == R.string.group_playback }.second
        assertEquals(playback.indexOf("fullscreen") + 1, playback.indexOf("autoplay"))
        assertEquals(R.string.flag_autoplay, FLAGS.single { it.key == "autoplay" }.title)
        assertTrue(flag(MemoryPrefs(), "autoplay"))
        assertEquals(R.string.summary_autoplay, SWITCH_SUMMARIES["autoplay"])
    }

    @Test
    fun `AUTO-02 the autoplay bit follows the setting and other prefs stay`() {
        val pref = "tz=America.Sao_Paulo&f7=100&f5=30000&f6=40000000"
        assertEquals(setOf("tz=America.Sao_Paulo", "f7=100", "f5=20000", "f6=40000000"), prefWithAutoplay(pref, true).split('&').toSet())
        assertEquals(setOf("tz=America.Sao_Paulo", "f7=100", "f5=30000", "f6=40000000"), prefWithAutoplay(pref, false).split('&').toSet())
        // Other bits of f5 stay.
        assertEquals("f5=20030", prefWithAutoplay("f5=30030", true))
        assertEquals("f5=30030", prefWithAutoplay("f5=20030", false))
        assertEquals("f5=30030", prefWithAutoplay("f5=30030", false))
        // Above 32 bits too.
        assertEquals("f5=80020000", prefWithAutoplay("f5=80030000", true))
        assertEquals("f5=80030000", prefWithAutoplay("f5=80020000", false))
    }

    @Test
    fun `AUTO-03 a missing cookie or a broken f5 gets 20000 on and 30000 off`() {
        assertEquals("f5=20000", prefWithAutoplay(null, true))
        assertEquals("f5=30000", prefWithAutoplay(null, false))
        assertEquals("f5=20000", prefWithAutoplay("", true))
        assertEquals(setOf("f6=1", "f5=20000"), prefWithAutoplay("f5=zz&f6=1", true).split('&').toSet())
        assertEquals(setOf("f6=1", "f5=30000"), prefWithAutoplay("f5=zz&f6=1", false).split('&').toSet())
    }

    @Test
    fun `AUTO-05 with the setting on an unseen switch starts the next video at once`() {
        val url = "https://m.youtube.com/watch?v=T3l3r2yO6uY"
        assertTrue(earlyNextDue(ended = true, autonav = autonavState(-1, setting = true), url = url, sent = false, playerVideo = "T3l3r2yO6uY"))
        assertFalse(endCountdownDue(ended = true, autonav = autonavState(-1, setting = true), endedForMs = 0))
    }

    @Test
    fun `AUTO-06 with the setting off an unseen switch starts the countdown at once`() {
        val url = "https://m.youtube.com/watch?v=T3l3r2yO6uY"
        assertTrue(endCountdownDue(ended = true, autonav = autonavState(-1, setting = false), endedForMs = 0))
        assertFalse(earlyNextDue(ended = true, autonav = autonavState(-1, setting = false), url = url, sent = false, playerVideo = "T3l3r2yO6uY"))
    }

    @Test
    fun `AUTO-08 a switch state seen on an earlier video never overrides the setting`() {
        val url = "https://m.youtube.com/watch?v=T3l3r2yO6uY"
        assertFalse(earlyNextDue(ended = true, autonav = autonavState(1, setting = false), url = url, sent = false, playerVideo = "T3l3r2yO6uY"))
        assertTrue(endCountdownDue(ended = true, autonav = autonavState(1, setting = false), endedForMs = 0))
        assertTrue(earlyNextDue(ended = true, autonav = autonavState(0, setting = true), url = url, sent = false, playerVideo = "T3l3r2yO6uY"))
    }

    @Test
    fun `AUTO-07 the autoplay labels exist in every language`() {
        val pt = File("src/main/res/values-pt/strings.xml").readText()
        assertTrue(pt.contains("<string name=\"flag_autoplay\">Reproduzir o próximo vídeo</string>"))
        for (dir in File("src/main/res").listFiles()!!.filter { it.name.startsWith("values") && File(it, "strings.xml").exists() }) {
            val s = File(dir, "strings.xml").readText()
            assertTrue(dir.name, Regex("<string name=\"flag_autoplay\">[^<]+</string>").containsMatchIn(s))
            assertTrue(dir.name, Regex("<string name=\"summary_autoplay\">[^<]+</string>").containsMatchIn(s))
        }
    }
}
