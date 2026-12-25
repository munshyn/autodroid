package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The media card beside Google Maps: lyrics in its two lines. */
class CardTest {
    private val words = listOf(LyricLine(0, ""), LyricLine(10_000, "Setiap langkah"), LyricLine(14_000, "Second line"))

    @Test
    fun `the card shows the line being sung, a little early`() {
        assertEquals("", cardLine(words, 5_000))
        assertEquals("Setiap langkah", cardLine(words, 9_800))
        assertEquals("Setiap langkah", cardLine(words, 13_000))
        assertEquals("Second line", cardLine(words, 60_000))
    }

    @Test
    fun `no line without times`() {
        assertEquals("", cardLine(null, 1_000))
        assertEquals("", cardLine(emptyList(), 1_000))
        assertEquals("", cardLine(listOf(LyricLine(-1, "a"), LyricLine(-1, "b")), 1_000))
    }

    @Test
    fun `a short line sits over the song's name, a long one goes on in the second line`() {
        assertEquals("Setiap langkah" to "Song · Artist", cardText("Setiap langkah", "Song", "Artist"))
        assertEquals("Setiap langkah" to "Song", cardText("Setiap langkah", "Song", ""))
        val (first, second) = cardText("I've been tryna call, I've been on my own", "Song", "Artist")
        assertEquals("I've been tryna call, I've been on my own", "$first $second")
        assertTrue(first.length <= 24)
        assertEquals("Song" to "Artist", cardText("", "Song", "Artist"))
        assertEquals("Aaaaaaaaaaaaaaaaaaaaaaaaaaaaaah" to "", cardText("Aaaaaaaaaaaaaaaaaaaaaaaaaaaaaah", "Song", "Artist"))
    }
}
