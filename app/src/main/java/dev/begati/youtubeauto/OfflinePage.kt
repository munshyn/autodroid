package dev.begati.youtubeauto

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

// Offline downloads in the car: the WebView opens https://m.youtube.com/watch?v=<id>&yta_offline=1 and
// shouldInterceptRequest answers it with assets/offline_player.html, a stand-in for YouTube's player that PAGE_JS drives
// as it drives the real one. The video file comes from https://m.youtube.com/yta_file/<id>, with 206 answers to the
// <video>'s Range requests so seeking works. Nothing goes to the network (DL-14, DL-19, DL-22).

internal const val OFFLINE_FILE = "https://m.youtube.com/yta_file/"

internal fun offlineUrl(id: String) = "https://m.youtube.com/watch?v=$id&yta_offline=1"

/** Whether [url] is a downloaded video's local page. */
internal fun isOfflineUrl(url: String?) =
    url != null && Regex("""^https://m\.youtube\.com/watch\?([^#]*&)?yta_offline=1(&|#|$)""").containsMatchIn(url)

/**
 * An answer for shouldInterceptRequest, kept free of android.webkit so the JVM tests read it. For a range, [body] holds
 * the file up to the range's end: the WebView applies the request's Range itself by skipping the stream to its first
 * byte (seen on the emulator: `bytes=1000-200000` over a stream of just the range gave 198,001 bytes).
 */
internal class Served(val status: Int, val mime: String, val headers: Map<String, String>, val body: InputStream)

/** The reason phrase of each status [offlineResponse] answers (WebResourceResponse needs one). */
internal val REASONS = mapOf(200 to "OK", 206 to "Partial Content", 404 to "Not Found", 416 to "Range Not Satisfiable")

/** A download's file that is gone: answered here, never asked of YouTube. */
private fun gone() = Served(404, "text/html", emptyMap(), ByteArray(0).inputStream())

/**
 * The bytes a `Range: bytes=a-b` header asks of a [size]-byte file (a-, -n and a-b forms); null for none or invalid (the
 * whole file), empty when nothing of the file is asked (past the end, reversed, `-0`: 416).
 */
internal fun parseRange(header: String?, size: Long): LongRange? {
    val (a, b) = Regex("""^bytes=(\d*)-(\d*)$""").find(header?.trim() ?: return null)?.destructured ?: return null
    val r = when {
        a.isEmpty() && b.isEmpty() -> return null
        a.isEmpty() -> maxOf(0, size - b.toLong()) until size // the last n bytes
        else -> a.toLong()..minOf(b.toLongOrNull() ?: (size - 1), size - 1)
    }
    return r.takeIf { !it.isEmpty() } ?: LongRange.EMPTY
}

internal fun htmlEscape(s: String) =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

/**
 * The local answer for [url], or null to let the request go on as usual. [html] is offline_player.html, [ready] the
 * finished download of an id (null when not ready or its file is gone: 404), [file] its .mp4. The page of a download
 * deleted since its row was drawn (a car list left open, the back history) goes to [home] in its place.
 */
internal fun offlineResponse(
    url: String, range: String?, html: () -> String, ready: (String) -> Download?, file: (String) -> File,
    home: String = "https://m.youtube.com/",
): Served? {
    if (url.startsWith(OFFLINE_FILE)) {
        val id = url.removePrefix(OFFLINE_FILE).takeIf(::isVideoId) ?: return null
        ready(id) ?: return gone()
        val f = file(id)
        val size = f.length()
        val r = parseRange(range, size)
            ?: return Served(200, "video/mp4", mapOf("Accept-Ranges" to "bytes", "Content-Length" to "$size"), f.inputStream())
        if (r.isEmpty()) return Served(416, "video/mp4", mapOf("Content-Range" to "bytes */$size"), ByteArray(0).inputStream())
        val len = r.last - r.first + 1
        return Served(206, "video/mp4", mapOf(
            "Accept-Ranges" to "bytes", "Content-Range" to "bytes ${r.first}-${r.last}/$size", "Content-Length" to "$len",
        ), Prefix(f, r.last + 1))
    }
    if (!isOfflineUrl(url)) return null
    val id = videoIdFromUrl(url) ?: return null
    val d = ready(id) ?: return Served(200, "text/html", emptyMap(),
        "<script>location.replace(\"${home.replace("\"", "%22")}\")</script>".byteInputStream())
    // One pass, so a title holding "{{AUTHOR}}" stays text.
    val page = Regex("""\{\{(ID|TITLE|AUTHOR)\}\}""").replace(html()) {
        when (it.groupValues[1]) { "ID" -> id; "TITLE" -> htmlEscape(d.title); else -> htmlEscape(d.author) }
    }
    return Served(200, "text/html", emptyMap(), page.byteInputStream())
}

/** The first [left] bytes of [f]; a skip seeks, so the WebView's skip to a range's start costs nothing. */
private class Prefix(f: File, private var left: Long) : InputStream() {
    private val raf = RandomAccessFile(f, "r")

    override fun skip(n: Long): Long {
        val k = n.coerceIn(0, left)
        raf.seek(raf.filePointer + k)
        left -= k
        return k
    }

    override fun read(): Int = if (left <= 0) -1 else raf.read().also { if (it >= 0) left-- }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left <= 0) return -1
        val n = raf.read(b, off, minOf(len.toLong(), left).toInt())
        if (n > 0) left -= n
        return n
    }

    override fun close() = raf.close()
}
