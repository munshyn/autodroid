package com.husny.autodroid

import android.content.Context
import android.webkit.WebResourceResponse
import java.io.FilterInputStream
import java.io.InputStream

/** An answer of the app in place of the network's. */
internal class Answer(val status: Int, val type: String, val body: InputStream, val headers: Map<String, String> = emptyMap()) {
    constructor(html: String) : this(200, "text/html", html.byteInputStream())
}

/** Something on the phone that the car's page can show. [open] reads it from its start; [previous] and [next] are the names of its neighbours. */
internal class Media(
    val title: String, val channel: String, val type: String, val size: Long, val previous: String? = null, val next: String? = null, val open: () -> InputStream,
)

/**
 * Plays what is on the phone in the car's page, with nothing from the network: its address (Links.offline) gets the page in
 * assets/offline.html, and that page the file, in the pieces the player asks for. [find] knows the files by name.
 */
internal class OfflineSite(private val page: () -> String, private val sorry: () -> String, private val home: () -> String, private val find: (String) -> Media?) {
    /** The answer for [url], or null if it isn't ours. [range] is what the request's Range header says. */
    fun answer(url: String, range: String?): Answer? = when {
        url.startsWith(FILES) -> url.substring(FILES.length).takeIf(Links::isVideo)?.let { id -> find(id)?.let { part(it, range) } ?: Answer(404, "text/plain", NOTHING) }
        !Links.isOffline(url) -> null
        else -> Links.video(url)?.let { id -> find(id)?.let { show(id, it) } ?: Answer("<script>location.replace(${quote(home())})</script>") } // deleted meanwhile
    }

    private fun show(id: String, m: Media): Answer {
        val fields = mapOf(
            "id" to id, "title" to m.title, "channel" to m.channel, "file" to FILES + id, "kind" to m.type.substringBefore('/').replace("image", "photo"),
            "previous" to m.previous?.let(Links::offline), "next" to m.next?.let(Links::offline), "sorry" to sorry(),
        )
        return Answer(FIELD.replace(page()) { escape(fields[it.groupValues[1]].orEmpty()) })
    }

    private fun part(m: Media, range: String?): Answer {
        // The WebView counts the bytes of a file in an Int: beyond 2 GB it finds nothing, so the page says that it can't.
        if (m.size > Int.MAX_VALUE) return Answer(404, "text/plain", NOTHING)
        val all = mapOf("Accept-Ranges" to "bytes")
        val want = range(range, m.size) ?: return Answer(200, m.type, m.open(), all + ("Content-Length" to "${m.size}"))
        if (want.isEmpty()) return Answer(416, m.type, NOTHING, mapOf("Content-Range" to "bytes */${m.size}"))
        // The WebView itself skips to the first byte: it wants the file from its start, up to the last byte asked for.
        return Answer(206, m.type, Head(m.open(), want.last + 1), all + ("Content-Range" to "bytes ${want.first}-${want.last}/${m.size}") + ("Content-Length" to "${want.last - want.first + 1}"))
    }

    /** The first [left] bytes of [from]. Skipping in a file costs nothing. */
    private class Head(from: InputStream, private var left: Long) : FilterInputStream(from) {
        private fun took(n: Long) = n.also { if (it > 0) left -= it }
        override fun read() = if (left <= 0) -1 else super.read().also { took(if (it < 0) 0 else 1) }
        override fun read(b: ByteArray, off: Int, len: Int) = if (left <= 0) -1 else took(super.read(b, off, minOf(left, len.toLong()).toInt()).toLong()).toInt()
        override fun skip(n: Long) = took(super.skip(minOf(n, left)))
    }

    companion object {
        const val FILES = "${Links.YOUTUBE}/autodroid/"
        private val NOTHING get() = InputStream.nullInputStream()
        private val FIELD = Regex("""\{\{(\w+)\}\}""")
        private val WORDS = mapOf(200 to "OK", 206 to "Partial Content", 404 to "Not Found", 416 to "Range Not Satisfiable")

        fun of(ctx: Context): OfflineSite {
            val html by lazy { ctx.asset("offline.html") }
            return OfflineSite({ html }, { ctx.getString(R.string.cannot_show) }, { Settings.pick(ctx, Settings.HOME) }) { id -> Gallery[id] ?: download(ctx, id) }
        }

        private fun download(ctx: Context, id: String): Media? {
            val clip = Shelf.read(ctx)[id]?.takeIf { it.stage == Stage.DONE } ?: return null
            val file = Shelf.file(ctx, id)
            return if (file.exists()) Media(clip.title, clip.channel, "video/mp4", file.length()) { file.inputStream() } else null
        }

        /** The bytes a Range header asks for: null for the whole file (no header, or one that makes no sense), empty if the file has none of them. */
        fun range(header: String?, size: Long): LongRange? {
            val (from, to) = header?.trim()?.removePrefix("bytes=")?.split('-')?.takeIf { it.size == 2 && header.trim().startsWith("bytes=") } ?: return null
            val last = if (to.isEmpty()) null else to.toLongOrNull() ?: return null
            if (from.isEmpty()) return last?.let { (size - it).coerceAtLeast(0) until size }
            return (from.toLongOrNull() ?: return null)..minOf(last ?: size, size - 1)
        }

        fun escape(text: String) = buildString { for (c in text) if (c in "&<>\"'") append("&#").append(c.code).append(';') else append(c) }

        private fun quote(url: String) = "\"" + url.replace("\"", "%22").replace("<", "%3C") + "\""

        fun web(a: Answer) = WebResourceResponse(a.type, "utf-8", a.status, WORDS.getValue(a.status), a.headers, a.body)
    }
}

internal fun Context.asset(name: String) = assets.open(name).bufferedReader().use { it.readText() }
