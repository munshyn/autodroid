package dev.begati.youtubeauto

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** PD-01..19 (spec phone-download). */
class PhoneDownloadTest {
    @Test
    fun `PD-18 the phone download labels exist in every language`() {
        val pt = File("src/main/res/values-pt/strings.xml").readText()
        for ((key, words) in listOf(
            "group_downloads" to "Downloads", "flag_wifi_only" to "Baixar só no Wi-Fi",
            "dl_waiting_wifi" to "Aguardando Wi-Fi", "dl_search_hint" to "Buscar ou colar link", "dl_download" to "Baixar",
            "dl_search_failed" to "Não foi possível buscar. Tente de novo.", "dl_search_empty" to "Nenhum vídeo encontrado",
        )) assertTrue(key, pt.contains("<string name=\"$key\">$words</string>"))
        val keys = listOf("group_downloads", "flag_wifi_only", "summary_wifi_only", "dl_waiting_wifi", "dl_search_hint",
            "dl_download", "dl_searching", "dl_search_failed", "dl_search_empty")
        val dirs = File("src/main/res").listFiles()!!.filter { it.name.startsWith("values") && File(it, "strings.xml").exists() }
        assertTrue(dirs.size >= 11)
        for (dir in dirs) {
            val s = File(dir, "strings.xml").readText()
            for (k in keys) assertTrue("${dir.name} $k", Regex("<string name=\"$k\">[^<]+</string>").containsMatchIn(s))
        }
    }

    @Test
    fun `PD-11 the Wi-Fi only switch is off in a Downloads group after the car group`() {
        val flag = FLAGS.single { it.key == "wifiOnly" }
        assertEquals(R.string.flag_wifi_only, flag.title)
        assertFalse(flag.default)
        val groups = PHONE_GROUPS.map { it.first }
        assertEquals(groups.indexOf(R.string.group_car) + 1, groups.indexOf(R.string.group_downloads))
        assertEquals(listOf("wifiOnly"), PHONE_GROUPS.single { it.first == R.string.group_downloads }.second)
        assertEquals(R.string.summary_wifi_only, SWITCH_SUMMARIES["wifiOnly"])
        assertTrue("wifiOnly" in SETTING_ICONS)
    }

    @Test
    fun `PD-12 the car settings leave out Wi-Fi only`() {
        assertFalse(CAR_SETTINGS.any { it.first == "wifiOnly" })
    }

    @Test
    fun `PD-13 with the switch off any network downloads`() {
        assertTrue(downloadAllowed(wifiOnly = false, onWifi = true))
        assertTrue(downloadAllowed(wifiOnly = false, onWifi = false))
    }

    @Test
    fun `PD-14 with the switch on only Wi-Fi downloads`() {
        assertTrue(downloadAllowed(wifiOnly = true, onWifi = true))
        assertFalse(downloadAllowed(wifiOnly = true, onWifi = false))
    }

    @Test
    fun `PD-19 a download waiting for Wi-Fi reads Aguardando Wi-Fi`() {
        val str = { id: Int, arg: Any? -> pt(id, arg) }
        val id = "aaaaaaaaaaa"
        assertEquals("Aguardando Wi-Fi", statusLabel(Download(id, state = State.QUEUED, waitingWifi = true), str))
        assertEquals("Aguardando Wi-Fi", statusLabel(Download(id, state = State.RUNNING, progress = 40, waitingWifi = true), str))
        assertEquals("Na fila", statusLabel(Download(id, state = State.QUEUED), str))
        assertEquals("Baixando 40%", statusLabel(Download(id, state = State.RUNNING, progress = 40), str))
        // The flag survives the stored list, so the phone screen reads it from what the service wrote.
        assertTrue(fromJson(toJson(listOf(Download(id, waitingWifi = true)))).single().waitingWifi)
        assertFalse(fromJson(toJson(listOf(Download(id)))).single().waitingWifi)
        // While the gate is shut every unfinished row waits, not only the head of the queue; when it opens, none does.
        val list = listOf(Download("q1", state = State.QUEUED), Download("q2", state = State.QUEUED),
            Download("r1", state = State.RUNNING), Download("d1", state = State.DONE), Download("f1", state = State.FAILED))
        assertEquals(listOf(true, true, true, false, false), markWaiting(list, true).map { it.waitingWifi })
        assertEquals(List(5) { false }, markWaiting(markWaiting(list, true), false).map { it.waitingWifi })
        // A failed one tried again does not carry an old "Aguardando Wi-Fi".
        assertFalse(retry(listOf(Download(id, state = State.FAILED, waitingWifi = true)), id, 2).single().waitingWifi)
    }

    @Test
    fun `PD-16 no chunk is requested while the gate is shut`() {
        val part = java.io.File.createTempFile("pd16", ".part").apply { deleteOnExit() }
        class Shut : java.io.IOException()
        var progressed = false
        // An unroutable URL: a request would fail with a network error, not Shut.
        assertThrows(Shut::class.java) { fetch("http://192.0.2.1/x", part, beforeChunk = { throw Shut() }) { _, _ -> progressed = true } }
        assertEquals(0, part.length())
        assertFalse(progressed)
    }

    private val str = { id: Int, arg: Any? -> pt(id, arg) }
    private val a = "aaaaaaaaaaa"
    private val b = "bbbbbbbbbbb"

    @Test
    fun `PD-02 a video link is queued without a search`() {
        val r = submitAction("Olha isso https://youtu.be/$a?si=xyz", listOf(Download(b, addedAt = 1)), now = 5)
        r as Submit.Queue
        assertEquals(listOf(b, a), r.list.map { it.id })
        assertEquals(State.QUEUED, r.list.last().state)
        assertEquals(5, r.list.last().addedAt)
        assertTrue(submitAction("https://m.youtube.com/watch?v=$a&list=RD$a", emptyList(), 1) is Submit.Queue)
        assertTrue(submitAction("https://www.youtube.com/shorts/$a", emptyList(), 1) is Submit.Queue)
        // Typed by hand: no scheme, or a scheme in capitals, is still a link.
        for (link in listOf("youtu.be/$a", "www.youtube.com/watch?v=$a", "m.youtube.com/watch?v=$a", "HTTPS://youtu.be/$a", " youtu.be/$a "))
            assertEquals(link, a, (submitAction(link, emptyList(), 1) as Submit.Queue).list.single().id)
        assertEquals(Submit.Search("youtube despacito"), submitAction("youtube despacito", emptyList(), 1))
    }

    @Test
    fun `PD-03 a link already in Downloads is refused`() {
        for (state in listOf(State.QUEUED, State.RUNNING, State.DONE))
            assertEquals(state.name, Submit.Already, submitAction("https://youtu.be/$a", listOf(Download(a, state = state)), 9))
        assertEquals("Esse vídeo já está nos Baixados", pt(R.string.dl_already))
        // A failed one is a new try, as on Share, and the action names it even when it is not the last row.
        val retried = submitAction("https://youtu.be/$a", listOf(Download(a, state = State.FAILED), Download(b, state = State.DONE)), 9) as Submit.Queue
        assertEquals(a, retried.id)
    }

    private fun item(id: String, type: StreamType = StreamType.VIDEO_STREAM, seconds: Long = 252, avail: ContentAvailability = ContentAvailability.AVAILABLE) =
        StreamInfoItem(0, "https://www.youtube.com/watch?v=$id", "Title $id", type).apply {
            uploaderName = "Channel $id"
            duration = seconds
            contentAvailability = avail
            thumbnails = listOf(
                Image("https://i.ytimg.com/vi/$id/default.jpg", 90, 120, Image.ResolutionLevel.LOW),
                Image("https://i.ytimg.com/vi/$id/mqdefault.jpg", 180, 320, Image.ResolutionLevel.MEDIUM),
                Image("https://i.ytimg.com/vi/$id/hqdefault.jpg", 360, 480, Image.ResolutionLevel.HIGH),
            )
        }

    @Test
    fun `PD-04 a search result keeps title channel duration and thumbnail`() {
        assertEquals(
            listOf(SearchResult(a, "Title $a", "Channel $a", 252, "https://i.ytimg.com/vi/$a/mqdefault.jpg")),
            searchResults(listOf(item(a))),
        )
        assertEquals("4:12", durationText(252))
        assertEquals("1:02:03", durationText(3723))
        assertEquals("", durationText(-1))
        // Text that holds no video link is a search for it, trimmed; a blank field does nothing.
        assertEquals(Submit.Search("despacito"), submitAction("  despacito ", emptyList(), 1))
        assertEquals(Submit.Search("https://m.youtube.com/feed/history"), submitAction("https://m.youtube.com/feed/history", emptyList(), 1))
        assertEquals(Submit.Nothing, submitAction("   ", emptyList(), 1))
    }

    @Test
    fun `PD-05 live and upcoming videos leave the results`() {
        val items = listOf(
            item(a), item("ccccccccccc", StreamType.LIVE_STREAM, -1), item("ddddddddddd", StreamType.AUDIO_LIVE_STREAM, -1),
            item("eeeeeeeeeee", avail = ContentAvailability.UPCOMING, seconds = -1), item(b, StreamType.POST_LIVE_STREAM, 3600),
        )
        assertEquals(listOf(a, b), searchResults(items).map { it.id })
    }

    @Test
    fun `PD-06 a queued result shows its state instead of Baixar`() {
        assertEquals(null, resultState(a, emptyList(), str))
        assertEquals("Baixar", pt(R.string.dl_download))
        val queued = (submitAction("https://youtu.be/$a", emptyList(), 1) as Submit.Queue).list
        assertEquals("Na fila", resultState(a, queued, str))
    }

    @Test
    fun `PD-07 a result already in Downloads shows its state`() {
        assertEquals("Na fila", resultState(a, listOf(Download(a, state = State.QUEUED)), str))
        assertEquals("Baixando 40%", resultState(a, listOf(Download(a, state = State.RUNNING, progress = 40)), str))
        assertEquals("Pronto", resultState(a, listOf(Download(a, state = State.DONE)), str))
        assertEquals("Aguardando Wi-Fi", resultState(a, listOf(Download(a, waitingWifi = true)), str))
        assertEquals(null, resultState(a, listOf(Download(a, state = State.FAILED, error = "privado")), str)) // Baixar tries again
        assertEquals(null, resultState(a, listOf(Download(b, state = State.DONE)), str))
    }
}
