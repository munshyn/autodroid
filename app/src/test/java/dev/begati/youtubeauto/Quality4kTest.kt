package dev.begati.youtubeauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spec quality-4k: 1440p and 4K in the quality setting, labelled not recommended. */
class Quality4kTest {
    private fun strings(dir: String) = File("src/main/res/$dir/strings.xml").readText()

    @Test
    fun `Q4K-01 quality options are the eight keys and labels in order`() {
        assertEquals(listOf("auto", "small", "medium", "large", "hd720", "hd1080", "hd1440", "hd2160"), QUALITY.options.keys.toList())
        assertEquals(
            listOf(R.string.quality_auto, R.string.quality_240, R.string.quality_360, R.string.quality_480, R.string.quality_720, R.string.quality_1080, R.string.quality_1440, R.string.quality_2160),
            QUALITY.options.values.toList(),
        )
    }

    @Test
    fun `Q4K-02 the 1440p and 4K labels say not recommended in every language`() {
        val pt = strings("values-pt")
        assertTrue(pt.contains("<string name=\"quality_1440\">1440p (não recomendado)</string>"))
        assertTrue(pt.contains("<string name=\"quality_2160\">2160p 4K (não recomendado)</string>"))
        val en = strings("values")
        assertTrue(en.contains("<string name=\"quality_1440\">1440p (not recommended)</string>"))
        assertTrue(en.contains("<string name=\"quality_2160\">2160p 4K (not recommended)</string>"))
        val dirs = File("src/main/res").listFiles()!!.filter { it.name.startsWith("values") && File(it, "strings.xml").exists() }
        assertEquals(11, dirs.size)
        for (dir in dirs) {
            val s = File(dir, "strings.xml").readText()
            assertTrue(dir.name, Regex("<string name=\"quality_1440\">1440p \\([^<)]+\\)</string>").containsMatchIn(s))
            assertTrue(dir.name, Regex("<string name=\"quality_2160\">2160p 4K \\([^<)]+\\)</string>").containsMatchIn(s))
        }
    }

    @Test
    fun `Q4K-03 a saved hd1440 or hd2160 reads back`() {
        for (q in listOf("hd1440", "hd2160")) {
            val prefs = MemoryPrefs()
            setChoice(prefs, QUALITY, q)
            assertEquals(q, choice(prefs, QUALITY))
        }
    }
}
