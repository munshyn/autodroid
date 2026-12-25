package com.husny.autodroid

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTest {
    // ---- updates

    @Test fun newerVersions() {
        for ((there, here) in listOf("3.0.1" to "3.0.0", "3.10" to "3.9.9", "4" to "3.0.0", "3.1-beta" to "3.0")) assertTrue("$there $here", Update.newer(there, here))
        for ((there, here) in listOf("3.0.0" to "3.0.0", "3.0" to "3.0.0", "2.9.9" to "3.0.0", "" to "3.0.0", "latest" to "3.0.0")) assertFalse("$there $here", Update.newer(there, here))
    }

    @Test fun whatGitHubAnswers() {
        val page = "https://github.com/munshyn/autodroid/releases/tag/v3.1.0"
        val r = Update.release("""{"tag_name":"v3.1.0","html_url":"$page"}""")!!
        assertEquals("3.1.0" to page, r.version to r.page)
        assertEquals("only the app's own page", "https://github.com/munshyn/autodroid/releases/", Update.release("""{"tag_name":"9","html_url":"https://evil.example/"}""")!!.page)
        assertNull(Update.release("""{"message":"Not Found"}"""))
        assertNull(Update.release("<html>"))
    }

    // ---- how it was installed

    @Test fun theInstaller() {
        val store = "com.android.vending"
        fun wrong(from: String?, by: String?, ignored: Long = 0) = Install.wrong(Install.Origin(from, by, 7), ignored)
        assertFalse(wrong(store, store) || wrong(store, null) || wrong(null, null, ignored = 7))
        assertTrue(wrong(null, null) && wrong(store, "com.android.shell") && wrong("com.google.android.packageinstaller", null, ignored = 6))
        assertEquals(R.string.from_computer, Install.texts("com.android.shell", true, "vivo").first)
        assertEquals(R.string.wrong_install, Install.texts(null, false, "vivo").first)
        assertEquals(R.string.king_failed_how, Install.texts(null, true, "vivo").second)
        assertEquals(R.string.king_failed_xiaomi, Install.texts(null, true, "Xiaomi").second)
    }

    // ---- settings

    @Test fun settings() {
        val keys = Settings.CHOICES.map { it.key } + Settings.SWITCHES.map { it.key }
        assertEquals("each once on the phone", keys.sorted(), Settings.GROUPS.flatMap { it.second }.sorted())
        assertTrue(keys.containsAll(Settings.IN_CAR.map { it.first }) && keys.containsAll(Settings.FOR_PAGE))
        for (c in Settings.CHOICES) assertTrue(c.key, c.default in c.values)
        assertEquals(setOf("audioWhileMoving", "captions", "resumeOnReconnect", "lyricsLrclib", "wifiOnly"), Settings.SWITCHES.filterNot { it.default }.map { it.key }.toSet())
        assertEquals(listOf("New", "b", "c", "d", "e"), Settings.latest(listOf("b", "new", "c", "d", "e", "f"), " New "))
        assertEquals(listOf("a"), Settings.latest(listOf("a"), " "))
    }

    // ---- texts

    private val res = File("src/main/res")
    private fun texts(folder: String) = Regex("""<string name="(\w+)"([^>]*)>(.*?)</string>""").findAll(File(res, "$folder/strings.xml").readText()).associate { it.groupValues[1] to (it.groupValues[2] to it.groupValues[3]) }

    @Test fun everyLanguageHasEveryText() {
        fun holes(text: String) = Regex("""%\d\$\w|%%""").findAll(text).map { it.value }.sorted().toList()
        val english = texts("values").filterValues { "false" !in it.first }
        val others = res.list()!!.filter { File(res, "$it/strings.xml").exists() && it != "values" }
        assertEquals(10, others.size)
        for (o in others) {
            val there = texts(o)
            assertEquals(o, english.keys, there.keys)
            for ((k, text) in there) assertEquals("$o $k", holes(english.getValue(k).second), holes(text.second))
        }
    }

    @Test fun everyTextIsUsed() {
        val code = listOf("src/main/java", "src/main/AndroidManifest.xml", "src/debug").flatMap { File(it).walk().filter(File::isFile).map(File::readText) }.joinToString()
        assertEquals(emptyList<String>(), texts("values").keys.filterNot { Regex("string[./]$it\\b").containsMatchIn(code) })
    }

    // ---- lyrics

    @Test fun lyricsWithTimes() {
        val l = parseLrc("[ar:x]\n[00:28.76] One\n[01:02.5]Two\n[00:40][02:00.123] Again\nno time")
        assertEquals(listOf(28_760L to "One", 40_000L to "Again", 62_500L to "Two", 120_123L to "Again"), l.map { it.ms to it.text })
        assertEquals(listOf(-1, 0, 2), listOf(1000L, 28_760L, 119_000L).map { lineAt(l, it) })
        assertEquals("Song", cleanTitle("Song (Official Music Video) [HD]"))
        assertEquals("Song (Remix)", cleanTitle("Song (Remix)"))
        assertTrue(isTimed(pageLyrics("""[[0,"\u266A"],[28360,"One"]]""")))
        assertFalse(isTimed(pageLyrics("""[[-1,"Yeah"]]""")))
        assertTrue(pageLyrics("nonsense").isEmpty())
    }
}
