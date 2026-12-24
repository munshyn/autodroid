package dev.begati.youtubeauto

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// Offline downloads: one stream to a .part file, in Range chunks (YouTube cuts long plain GETs), resumable from
// whatever the .part already holds.

internal const val CHUNK = 10_000_000L

/** The next byte range to ask for, from the bytes already written; null when the file is complete. */
internal fun nextRange(have: Long, total: Long, chunk: Long = CHUNK): LongRange? =
    if (have >= total) null else have until minOf(have + chunk, total)

/** HTTP 403 mid-download: the stream link expired; the caller asks NewPipe for new links once and calls again. */
internal class LinkExpired : IOException("HTTP 403")

/** Any other answer than 206, 416 or 403 from a stream link. */
internal class HttpError(val code: Int) : IOException("HTTP $code")

/** Whether [e] (or a cause) is the disk filling up. */
internal fun noSpace(e: Throwable) =
    generateSequence(e) { it.cause }.any { "ENOSPC" in it.message.orEmpty() || "No space" in it.message.orEmpty() }

/** Under this much free space a failed mux is the disk filling up: MediaMuxer throws with no "ENOSPC" in it. */
internal const val LOW_SPACE = 16_000_000L

/** What a mux failure [e] with [free] bytes left on the disk is: "no space" when the disk is (nearly) full (DL-10). */
internal fun muxFailure(e: Exception, free: Long): Exception = if (free < LOW_SPACE && !noSpace(e)) IOException("ENOSPC (mux)", e) else e

/**
 * Whether a download failure is the network's, so the download waits and resumes instead of failing (DL-08): no route,
 * DNS, a timeout, a reset, a server error. YouTube refusing the link (HTTP 4xx), an expired link and a full disk are not.
 */
internal fun waitable(e: Throwable) = when {
    e is LinkExpired || noSpace(e) -> false
    e is HttpError -> e.code !in 400..499
    else -> e is IOException || e.cause is IOException
}

/**
 * Appends [url] to [file] until it is complete. [onProgress] gets (bytes written, total) and may throw to stop.
 * [beforeChunk] runs before each range request and may throw to stop before a byte is asked for.
 * A dropped network throws IOException; calling again resumes from file.length().
 */
internal fun fetch(url: String, file: File, beforeChunk: () -> Unit = {}, onProgress: (Long, Long) -> Unit) {
    var total = Long.MAX_VALUE // known after the first answer's Content-Range
    while (true) {
        val range = nextRange(file.length(), total) ?: return
        beforeChunk()
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Range", "bytes=${range.first}-${range.last}")
            when (c.responseCode) {
                206 -> {}
                416 -> return // asked past the end: the .part already holds everything
                403 -> throw LinkExpired()
                else -> throw HttpError(c.responseCode)
            }
            total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                ?: throw IOException("no Content-Range")
            var have = file.length()
            FileOutputStream(file, true).use { out ->
                c.inputStream.use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        onProgress(have, total)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }
}
