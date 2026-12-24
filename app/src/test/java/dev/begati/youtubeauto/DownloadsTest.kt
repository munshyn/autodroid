package dev.begati.youtubeauto

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Portuguese text of a string resource, read from values-pt (the spec's words), formatted with [arg]. */
internal fun pt(id: Int, arg: Any? = null): String {
    val name = R.string::class.java.fields.first { it.getInt(null) == id }.name
    val xml = File("src/main/res/values-pt/strings.xml").readText()
    val text = Regex("""<string name="$name">(.*?)</string>""").find(xml)!!.groupValues[1].replace("\\'", "'")
    return String.format(Locale("pt"), text, arg)
}

/** DL-02..35 (spec offline-download). */
class DownloadsTest {
    private val a = "aaaaaaaaaaa"
    private val b = "bbbbbbbbbbb"
    private val c = "ccccccccccc"

    @Test
    fun `DL-01 a shared video link is queued with the downloading message`() {
        // The YouTube app shares "Title https://youtu.be/<id>?si=…"; Shorts links count as the video too.
        val (list, msg) = shareDownload(emptyList(), "Rick Astley https://youtu.be/dQw4w9WgXcQ?si=abc", now = 10)
        assertEquals(listOf(Download("dQw4w9WgXcQ", state = State.QUEUED, addedAt = 10)), list)
        assertEquals("Baixando no Autodroid", pt(msg))
        val (shorts, _) = shareDownload(list, "https://www.youtube.com/shorts/$a", now = 20)
        assertEquals(listOf("dQw4w9WgXcQ", a), shorts.map { it.id })
        // Shared again: nothing new, and the already-there message (DL-07).
        val (again, msg2) = shareDownload(shorts, "https://www.youtube.com/watch?v=$a", now = 30)
        assertEquals(shorts, again)
        assertEquals("Esse vídeo já está nos Baixados", pt(msg2))
    }

    @Test
    fun `DL-06 a link without a video queues nothing`() {
        val before = listOf(Download(b, state = State.DONE, addedAt = 1))
        for (text in listOf("https://example.com/watch?v=$a", "https://www.youtube.com/@canal", "sem link", null)) {
            val (after, msg) = shareDownload(before, text, now = 10)
            assertEquals("$text", before, after)
            assertEquals("Link não é de um vídeo do YouTube", pt(msg))
        }
    }

    @Test
    fun `DL-02 the queue downloads the oldest queued video first`() {
        var list = enqueue(emptyList(), b, now = 20).first
        list = enqueue(list, a, now = 10).first
        list = enqueue(list, c, now = 30).first
        assertEquals(a, next(list)?.id)
        // One at a time: while a downloads the next is still b, and after a is done b comes before c.
        list = list.map { if (it.id == a) it.copy(state = State.RUNNING) else it }
        assertEquals(b, next(list)?.id)
        list = list.map { if (it.id == a) it.copy(state = State.DONE) else it }
        assertEquals(b, next(list)?.id)
        assertNull(next(list.map { it.copy(state = State.DONE) }))
    }

    @Test
    fun `DL-05 a finished download keeps title channel duration`() {
        val done = Download(a, "Título do vídeo", "Canal", 754, 12_000_000, State.DONE, null, 10, 100)
        val stored = fromJson(toJson(listOf(done)))
        val listed = ready(stored) { true }.single()
        assertEquals("Título do vídeo", listed.title)
        assertEquals("Canal", listed.author)
        assertEquals(754, listed.durationSec)
        assertEquals(done, listed)
    }

    @Test
    fun `DL-07 a video already in the list is not queued again`() {
        val (list, added) = enqueue(emptyList(), a, now = 10)
        assertTrue(added)
        for (state in listOf(State.DONE, State.QUEUED, State.RUNNING)) {
            val current = list.map { it.copy(state = state) }
            val (after, again) = enqueue(current, a, now = 20)
            assertFalse("$state", again)
            assertEquals("$state", current, after)
        }
        // A failed one is not "in the Baixados": sharing it again puts it back at the end of the queue (AC 1, AC 25).
        val failed = listOf(Download(a, state = State.FAILED, error = "ao vivo", addedAt = 10), Download(b, addedAt = 15))
        val (requeued, again) = enqueue(failed, a, now = 20)
        assertTrue(again)
        assertEquals(listOf(Download(a, state = State.QUEUED, addedAt = 20), Download(b, addedAt = 15)), requeued)
        assertEquals(b, next(requeued)!!.id)
        val (_, msg) = shareDownload(failed, "https://youtu.be/$a", now = 20)
        assertEquals("Baixando no Autodroid", pt(msg))
    }

    @Test
    fun `DL-11 only finished downloads with a file are ready`() {
        val list = listOf(
            Download(a, state = State.DONE, addedAt = 1),
            Download(b, state = State.RUNNING, progress = 99, addedAt = 2),
            Download(c, state = State.DONE, addedAt = 3),
        )
        // c's .mp4 is missing (deleted outside the app): it leaves the lists.
        assertEquals(listOf(a), ready(list) { it != c }.map { it.id })
    }

    @Test
    fun `DL-13 ready downloads are newest first`() {
        val list = listOf(
            Download(b, state = State.DONE, addedAt = 20),
            Download(a, state = State.DONE, addedAt = 10),
            Download(c, state = State.DONE, addedAt = 30),
        )
        assertEquals(listOf(c, b, a), ready(list) { true }.map { it.id })
    }

    @Test
    fun `DL-23 queued and failed videos are not ready`() {
        val list = listOf(
            Download(a, state = State.QUEUED, addedAt = 1),
            Download(b, state = State.FAILED, error = "privado", addedAt = 2),
            Download(c, state = State.RUNNING, progress = 50, addedAt = 3),
        )
        assertEquals(emptyList<Download>(), ready(list) { true })
    }

    @Test
    fun `DL-12 the go to menu starts with Baixados`() {
        assertEquals(listOf("Baixados", "Início", "Inscrições", "Histórico", "Playlists"), GO_TO_MENU.drop(1).map { pt(it.second) })
        // The pages after it stay as they were, and Baixados opens the car's list, not a page.
        assertEquals(HOME_MENU, GO_TO_MENU.drop(2))
        assertEquals(MUSIC_HOME, GO_TO_MENU.first().first)
        assertEquals(DOWNLOADS_MENU, GO_TO_MENU[1].first)
        assertFalse(DOWNLOADS_MENU.startsWith("http"))
    }

    @Test
    fun `DL-18 no downloads shows the empty message and hint`() {
        val (message, hint) = DOWNLOADS_EMPTY
        assertEquals("Nenhum vídeo baixado", pt(message))
        assertEquals("No celular: Compartilhar > Baixar no Autodroid", pt(hint).replace("&gt;", ">"))
        // Only failed or queued videos: still nothing in the car's list, so the same message shows.
        assertEquals(emptyList<Download>(), ready(listOf(Download(a, state = State.FAILED), Download(b))) { true })
    }

    @Test
    fun `DL-15 the media folder lists the ready downloads in order`() {
        val list = listOf(
            Download(b, "Vídeo B", "Canal B", state = State.DONE, addedAt = 20),
            Download(a, "Vídeo A", "Canal A", state = State.DONE, addedAt = 10),
            Download(c, "Vídeo C", "Canal C", state = State.QUEUED, addedAt = 30),
        )
        // Same videos and order as the car's list (newest first, ready only), each with its title and channel.
        assertEquals(ready(list) { true }.map { it.id }, downloadItems(list) { true }.map { it.first.removePrefix("dl:") })
        assertEquals(listOf(Triple("dl:$b", "Vídeo B", "Canal B"), Triple("dl:$a", "Vídeo A", "Canal A")), downloadItems(list) { true })
    }

    @Test
    fun `DL-16 a media pick of a download opens its offline page`() {
        val (mediaId) = downloadItems(listOf(Download("dQw4w9WgXcQ", state = State.DONE))) { true }.single()
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ&yta_offline=1", watchUrl(mediaId))
        assertTrue(isOfflineUrl(watchUrl(mediaId)))
        // A plain video id still opens YouTube's page.
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ", watchUrl("dQw4w9WgXcQ"))
    }

    @Test
    fun `DL-24 the download row shows on a watch page`() {
        assertTrue(downloadRowShown("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(downloadRowShown("https://m.youtube.com/watch?v=dQw4w9WgXcQ&list=PL0123456789abcdef&t=42s"))
        assertTrue(downloadRowShown("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
        // The row queues the open video with the car toast; a second time, the already-there message (DL-25, DL-26).
        val (list, msg) = shareDownload(emptyList(), "https://m.youtube.com/watch?v=dQw4w9WgXcQ", now = 10)
        assertEquals(listOf("dQw4w9WgXcQ"), list.map { it.id })
        assertEquals("Baixando no Autodroid", pt(msg))
        val (again, msg2) = shareDownload(list, "https://m.youtube.com/watch?v=dQw4w9WgXcQ", now = 20)
        assertEquals(list, again)
        assertEquals("Esse vídeo já está nos Baixados", pt(msg2))
    }

    @Test
    fun `DL-27 the download row is absent off a video`() {
        for (url in listOf(
            "https://m.youtube.com", "https://m.youtube.com/", "https://m.youtube.com/feed/subscriptions",
            "https://m.youtube.com/results?search_query=rick", "https://m.youtube.com/@MrBeast", "",
            // A download's own page: it is already in Baixados.
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&yta_offline=1",
        )) assertFalse(url, downloadRowShown(url))
    }

    @Test
    fun `DL-29 each state has its label`() {
        val str = { id: Int, arg: Any? -> pt(id, arg) }
        assertEquals("Na fila", statusLabel(Download(a, state = State.QUEUED), str))
        assertEquals("Baixando 42%", statusLabel(Download(a, state = State.RUNNING, progress = 42), str))
        assertEquals("Pronto", statusLabel(Download(a, state = State.DONE), str))
        assertEquals("Falhou: privado", statusLabel(Download(a, state = State.FAILED, error = "privado"), str))
    }

    @Test
    fun `DL-32 retry puts a failed video at the end of the queue`() {
        val list = listOf(
            Download(a, state = State.FAILED, error = "removido", addedAt = 1),
            Download(b, state = State.QUEUED, addedAt = 2),
            Download(c, state = State.QUEUED, addedAt = 3),
        )
        val after = retry(list, a, now = 4)
        val retried = after.first { it.id == a }
        assertEquals(State.QUEUED, retried.state)
        assertNull(retried.error)
        // b and c go first, then a.
        var queue = after
        val order = generateSequence { next(queue)?.also { d -> queue = queue.map { if (it.id == d.id) it.copy(state = State.DONE) else it } } }
        assertEquals(listOf(b, c, a), order.map { it.id }.toList())
    }

    @Test
    fun `DL-35 the total is the sum of ready files in MB`() {
        val list = listOf(
            Download(a, bytes = 1_500_000, state = State.DONE),
            Download(b, bytes = 2_500_000, state = State.DONE),
            Download(c, bytes = 9_000_000, state = State.FAILED),
        )
        assertEquals(4L, totalMb(list))
        assertEquals(0L, totalMb(emptyList()))
        // b's .mp4 vanished: it leaves the list and the total; queued and failed ones (no .mp4 yet) stay.
        val d = "ddddddddddd"
        val kept = withFiles(list + Download(d, state = State.QUEUED)) { it != b && it != c && it != d }
        assertEquals(listOf(a, c, d), kept.map { it.id })
        assertEquals(2L, totalMb(kept))
    }
}
