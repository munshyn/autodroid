package com.husny.autodroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The media card beside Google Maps: lyrics in its two lines. */
class CardTest {
    @Test
    fun `the line being sung stands over the next one`() {
        val steps = cardSteps(listOf(LyricLine(0, ""), LyricLine(10_000, "First line"), LyricLine(14_000, "Second line"), LyricLine(20_000, "")))
        assertEquals(listOf(CardStep(0, "", ""), CardStep(10_000, "First line", "Second line"), CardStep(14_000, "Second line", ""), CardStep(20_000, "", "")), steps)
    }

    @Test
    fun `nothing without times`() {
        for (words in listOf(null, emptyList(), listOf(LyricLine(-1, "a"), LyricLine(-1, "b")))) assertTrue(cardSteps(words).isEmpty())
    }

    @Test
    fun `all of a long line is shown while it is sung`() {
        val text = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen"
        val steps = cardSteps(listOf(LyricLine(10_000, text), LyricLine(18_000, "Next")))
        val line = steps.dropLast(1)
        assertEquals(text, line.joinToString(" ") { "${it.first} ${it.second}" }.removeSuffix(" Next"))
        assertTrue(line.all { it.first.length <= 24 && it.second.length <= 24 })
        assertEquals(10_000, line.first().ms)
        assertTrue(line.last().ms in 13_000..17_000)
    }

    @Test
    fun `a word longer than a row stays whole`() = assertEquals(listOf(CardStep(5, "a".repeat(30), "")), cardSteps(listOf(LyricLine(5, "a".repeat(30)))))
}
