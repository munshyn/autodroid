package com.husny.autodroid

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

internal data class LyricLine(val ms: Long, val text: String)

private val LRC_TAG = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")

/** Synced lines of an LRC text, in time order; empty when it has no times. */
internal fun parseLrc(text: String): List<LyricLine> = text.lines().flatMap { raw ->
    val tags = LRC_TAG.findAll(raw).toList()
    if (tags.isEmpty()) return@flatMap emptyList()
    val words = raw.substring(tags.last().range.last + 1).trim()
    tags.map { m ->
        val (min, sec, frac) = m.destructured
        LyricLine(min.toLong() * 60_000 + sec.toLong() * 1000 + (if (frac.isEmpty()) 0L else frac.padEnd(3, '0').take(3).toLong()), words)
    }
}.sortedBy { it.ms }

/** Index of the line sung at [ms], -1 before the first. */
internal fun lineAt(lines: List<LyricLine>, ms: Long) = lines.indexOfLast { it.ms <= ms }

/** "Song (Official Video)" and `Song (From "Film")` -> "Song". */
internal fun cleanTitle(title: String) =
    title.replace(Regex("""\s*[(\[][^)\]]*\b(official|video|audio|lyrics?|visuali[sz]er|mv|hd|4k|from|ost)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
        .trim().ifEmpty { title }

/** The synced lyrics in LRCLIB's search [results] closest to [seconds], at most 3 s away: another cut would run off time. */
internal fun bestMatch(results: JSONArray, seconds: Int): String? = List(results.length(), results::getJSONObject)
    .filter { !it.isNull("syncedLyrics") && kotlin.math.abs(it.optDouble("duration") - seconds) <= 3 }
    .minByOrNull { kotlin.math.abs(it.optDouble("duration") - seconds) }?.getString("syncedLyrics")

/** Null if there is no such thing; throws if nobody could say. */
private fun get(url: String): String? =
    (URL(url).openConnection() as HttpURLConnection).run {
        connectTimeout = 10_000
        readTimeout = 15_000
        setRequestProperty("User-Agent", "Autodroid (personal Android Auto app)")
        try {
            when (responseCode) {
                200 -> inputStream.bufferedReader().use { it.readText() }
                in 400..428 -> null
                else -> throw IOException("$responseCode")
            }
        } finally { disconnect() }
    }

private fun q(s: String) = URLEncoder.encode(s, "UTF-8")

// Songs already found, so a song on repeat asks nothing.
private val found = android.util.LruCache<String, List<LyricLine>>(50)

/** Synced lyrics from LRCLIB (the exact song, then a search), or empty. Blocking: call it off the main thread. Throws without a connection. */
internal fun lrclibLyrics(title: String, artist: String, seconds: Int): List<LyricLine> {
    val key = "$artist|$title|$seconds"
    found.get(key)?.let { return it }
    val clean = cleanTitle(title)
    for (t in setOf(title, clean)) {
        val o = get("https://lrclib.net/api/get?artist_name=${q(artist)}&track_name=${q(t)}&duration=$seconds")?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (o != null && !o.isNull("syncedLyrics")) return parseLrc(o.getString("syncedLyrics")).also { found.put(key, it) }
    }
    return get("https://lrclib.net/api/search?track_name=${q(clean)}&artist_name=${q(artist)}")
        ?.let { runCatching { bestMatch(JSONArray(it), seconds) }.getOrNull() }
        ?.let(::parseLrc).orEmpty().also { if (it.isNotEmpty()) found.put(key, it) }
}

/**
 * YouTube Music's own lyrics as its page hands them (MUSIC_LYRICS): [[ms, text], ...], ms -1 on every line when the
 * song has only plain ones; empty when it has none.
 */
internal fun pageLyrics(json: String): List<LyricLine> = runCatching {
    val a = JSONArray(json)
    List(a.length()) { i -> a.getJSONArray(i).let { LyricLine(it.getLong(0), it.getString(1).trim().takeIf { t -> t != "\u266A" }.orEmpty()) } }
}.getOrDefault(emptyList())

/** Whether [lines] carry times. */
internal fun isTimed(lines: List<LyricLine>) = lines.any { it.ms > 0 }
