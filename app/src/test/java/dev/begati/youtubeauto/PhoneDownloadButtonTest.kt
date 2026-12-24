package dev.begati.youtubeauto

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Spec phone-download-button: the rules behind each video card's download button on the phone.
class PhoneDownloadButtonTest {
    private val a = "aaaaaaaaaaa"
    private val b = "bbbbbbbbbbb"

    @Test
    fun `PDB-03 queued running and done videos show the check`() {
        val list = listOf(Download("q1qqqqqqqqq", state = State.QUEUED), Download("r1rrrrrrrrr", state = State.RUNNING),
            Download("d1ddddddddd", state = State.DONE), Download("f1fffffffff", state = State.FAILED))
        assertEquals(setOf("q1qqqqqqqqq", "r1rrrrrrrrr", "d1ddddddddd"), downloadedIds(list))
        assertEquals(emptySet<String>(), downloadedIds(emptyList()))
    }

    @Test
    fun `PDB-02 a tap queues the card's video`() {
        val r = cardTap("/watch?v=$a&pp=ugUEEgJlbg%3D%3D", listOf(Download(b, addedAt = 1)), now = 7) as Submit.Queue
        assertEquals(listOf(b, a), r.list.map { it.id })
        assertEquals(a, r.id)
        assertEquals(State.QUEUED, r.list.last().state)
        assertEquals(7, r.list.last().addedAt)
        assertTrue(cardTap("https://m.youtube.com/watch?v=$a&list=PL1", emptyList(), 1) is Submit.Queue)
        assertEquals(Submit.Nothing, cardTap("/@MrBeast", emptyList(), 1))
    }

    @Test
    fun `PDB-04 a video already in Downloads is not queued again`() {
        for (state in listOf(State.QUEUED, State.RUNNING, State.DONE))
            assertEquals(state.name, Submit.Already, cardTap("/watch?v=$a", listOf(Download(a, state = state)), 9))
        assertEquals("Esse vídeo já está nos Baixados", pt(R.string.dl_already))
    }

    @Test
    fun `PDB-07 a failed video shows the button and queues again`() {
        val failed = listOf(Download(a, state = State.FAILED, error = "x", addedAt = 1), Download(b, state = State.DONE, addedAt = 2))
        assertTrue(a !in downloadedIds(failed))
        val r = cardTap("/watch?v=$a", failed, 9) as Submit.Queue
        assertEquals(a, r.id) // the failed one, not the last row
        assertEquals(State.QUEUED, r.list.first().state)
        assertEquals(9, r.list.first().addedAt)
    }

    @Test
    fun `PDB-09 the added label exists in every language`() {
        assertTrue(File("src/main/res/values-pt/strings.xml").readText()
            .contains("<string name=\"dl_added\">Adicionado aos Baixados</string>"))
        val dirs = File("src/main/res").listFiles()!!.filter { it.name.startsWith("values") && File(it, "strings.xml").exists() }
        assertTrue(dirs.size >= 11)
        for (dir in dirs)
            assertTrue(dir.name, Regex("<string name=\"dl_added\">[^<]+</string>").containsMatchIn(File(dir, "strings.xml").readText()))
    }
}
