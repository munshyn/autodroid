package com.husny.autodroid

import org.junit.Assert.assertEquals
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

    @Test fun `a black and white cover gives black`() {
        val w = Wash(coverColor(cover(0xFF101010 to 500, 0xFFDDDDDD to 524)))
        assertEquals(setOf(0xFF0F0F0F.toInt()), setOf(w.top, w.mid, w.low, w.deep))
    }

    @Test fun `white text reads on every colour`() {
        for (c in listOf(0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFFFF0000, 0xFF0000FF, 0xFFFFFFFF, 0xFFFF00FF, 0xFFFFA000).map { it.toInt() })
            assertTrue("%08x".format(c), 1.05 / (light(Wash(c).top) + 0.05) >= 7)
    }
}
