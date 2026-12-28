package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverColorTest {
    private fun cover(vararg parts: Pair<Long, Int>) = parts.flatMap { (c, n) -> List(n) { c.toInt() } }.toIntArray()
    private fun light(c: Int): Double {
        fun f(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return 0.2126 * f(c shr 16 and 255) + 0.7152 * f(c shr 8 and 255) + 0.0722 * f(c and 255)
    }

    @Test fun `black bars and white do not count`() =
        assertEquals(0xFF1E6E8C.toInt(), coverColor(cover(0xFF000000 to 600, 0xFFFFFFFF to 200, 0xFF1E6E8C to 224)))

    @Test fun `the hue with the most colour wins`() {
        val c = coverColor(cover(0xFFD03020 to 700, 0xFF2040C0 to 300))!!
        assertTrue((c shr 16 and 255) > (c and 255))
    }

    @Test fun `a black and white cover has no colour`() = assertNull(coverColor(cover(0xFF101010 to 500, 0xFFDDDDDD to 524)))

    @Test fun `the sign reads on every button and every button on the dark page`() {
        for (c in listOf<Long?>(null, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFFFF0000, 0xFF0000FF, 0xFFFFFFFF, 0xFFFF00FF, 0xFFFFA000, 0xFF203040)) {
            val a = Accent(c?.toInt())
            assertTrue("sign on %x".format(c ?: 0), (light(a.light) + 0.05) / (light(a.dark) + 0.05) >= 4.5)
            assertTrue("%x on the page".format(c ?: 0), (light(a.light) + 0.05) / (light(0xFF545454.toInt()) + 0.05) >= 3)
        }
    }
}
