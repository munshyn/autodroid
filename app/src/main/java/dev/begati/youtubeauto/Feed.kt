package dev.begati.youtubeauto

import android.media.MediaDescription
import android.media.browse.MediaBrowser
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// Browse tree: root -> History / Subscriptions / Watch later / Liked -> videos (mediaId = videoId),
// and root -> Playlists -> the account's playlists (mediaId = "list:<id>") -> videos.
internal val FEEDS = linkedMapOf(
    "history" to (R.string.history to "https://www.youtube.com/feed/history"),
    "subscriptions" to (R.string.subscriptions to "https://www.youtube.com/feed/subscriptions"),
    "watch_later" to (R.string.watch_later to "https://www.youtube.com/playlist?list=WL"),
    "liked" to (R.string.liked to "https://www.youtube.com/playlist?list=LL"),
)
internal const val PLAYLISTS = "playlists"
internal const val LIST_PREFIX = "list:"
internal val PLAYLIST_ID = Regex("[A-Za-z0-9_-]{2,64}")

/** Feed page of a browse node: a fixed feed or "list:<playlist id>"; null for anything else. */
internal fun feedUrl(mediaId: String): String? = FEEDS[mediaId]?.second
    ?: mediaId.removePrefix(LIST_PREFIX).takeIf { mediaId.startsWith(LIST_PREFIX) && PLAYLIST_ID.matches(it) }
        ?.let { "https://www.youtube.com/playlist?list=$it" }

/** Media id of video [videoId] listed under browse node [parentId]: "<video>@<playlist>" in a playlist (see watchUrl). */
internal fun playlistMediaId(videoId: String, parentId: String): String {
    val list = when (parentId) {
        "watch_later" -> "WL"
        "liked" -> "LL"
        else -> parentId.removePrefix(LIST_PREFIX).takeIf { parentId.startsWith(LIST_PREFIX) }
    }
    return if (list == null) videoId else "$videoId@$list"
}

/** Plain text of a YouTube text object: {simpleText}, {runs:[{text}]} or {content}. */
internal fun ytText(o: Any?): String? = (o as? JSONObject)?.let { t ->
    t.optString("simpleText").ifEmpty { null }
        ?: t.optJSONArray("runs")?.let { r -> (0 until r.length()).joinToString("") { r.optJSONObject(it)?.optString("text").orEmpty() } }?.ifEmpty { null }
        ?: t.optString("content").ifEmpty { null }
}

/** Collects videoId -> (title, channel) from any renderer shape in ytInitialData, in page order. */
private fun collectVideos(v: Any?, out: LinkedHashMap<String, Pair<String, String>>) {
    when (v) {
        is JSONObject -> {
            val id = v.optString("videoId").ifEmpty {
                if (v.optString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") v.optString("contentId") else ""
            }
            val lockup = v.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
            val title = ytText(v.opt("title")) ?: ytText(v.opt("headline")) ?: ytText(lockup?.opt("title"))
            if (id.isNotEmpty() && title != null && id !in out) {
                out[id] = title to (ytText(v.opt("shortBylineText")) ?: ytText(v.opt("ownerText")) ?: "")
            }
            for (k in v.keys()) collectVideos(v.opt(k), out)
        }
        is JSONArray -> for (i in 0 until v.length()) collectVideos(v.opt(i), out)
    }
}

internal data class FeedVideo(val id: String, val title: String, val channel: String)

/**
 * Playlists (id to title) on the account's playlists page, in page order, first occurrence only, at most 50.
 * Watch later and Liked are left out: they have their own entries.
 */
internal fun parsePlaylists(html: String): List<Pair<String, String>> {
    val marker = "var ytInitialData = "
    val start = html.indexOf(marker).takeIf { it >= 0 } ?: return emptyList()
    val out = LinkedHashMap<String, String>()
    fun walk(v: Any?) {
        when (v) {
            is JSONObject -> {
                // Old grid renderers carry playlistId; lockups carry contentId with a playlist content type.
                val id = v.optString("playlistId").ifEmpty {
                    if (v.optString("contentType") == "LOCKUP_CONTENT_TYPE_PLAYLIST") v.optString("contentId") else ""
                }
                val lockup = v.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
                val title = ytText(v.opt("title")) ?: ytText(lockup?.opt("title"))
                if (PLAYLIST_ID.matches(id) && id != "WL" && id != "LL" && title != null && id !in out) out[id] = title
                for (k in v.keys()) walk(v.opt(k))
            }
            is JSONArray -> for (i in 0 until v.length()) walk(v.opt(i))
        }
    }
    walk(JSONTokener(html.substring(start + marker.length)).nextValue())
    return out.entries.take(50).map { it.key to it.value }
}

/** Videos of a feed page's ytInitialData, in page order, first occurrence only, at most 50. */
internal fun parseFeed(html: String): List<FeedVideo> {
    val marker = "var ytInitialData = "
    val start = html.indexOf(marker).takeIf { it >= 0 } ?: return emptyList()
    val data = JSONTokener(html.substring(start + marker.length)).nextValue()
    val videos = LinkedHashMap<String, Pair<String, String>>()
    collectVideos(data, videos)
    return videos.entries.take(50).map { (id, info) -> FeedVideo(id, info.first, info.second) }
}

/**
 * Scrapes a signed-in feed page with the WebView's cookies (shared with the login screen) and
 * returns its videos. Desktop page because it embeds ytInitialData as a JSON literal.
 */
// ponytail: HTML scrape of ytInitialData, breaks if YouTube changes it; innertube /youtubei/v1/browse with
// SAPISIDHASH auth is the sturdier upgrade.
// Videos of browse node [parentId], fetched from [url]; a playlist's videos carry it in their media id.
internal fun fetchFeed(url: String, parentId: String): List<MediaBrowser.MediaItem> = parseFeed(fetchHtml(url)).map { v ->
    MediaBrowser.MediaItem(
        MediaDescription.Builder().setMediaId(playlistMediaId(v.id, parentId)).setTitle(v.title).setSubtitle(v.channel)
            .setIconUri(Uri.parse("content://$THUMBS_AUTHORITY/${v.id}")).build(),
        MediaBrowser.MediaItem.FLAG_PLAYABLE
    )
}

/** Desktop YouTube page [url], fetched with the signed-in WebView cookies. */
internal fun fetchHtml(url: String): String {
    val conn = URL(url).openConnection().apply {
        setRequestProperty("Cookie", CookieManager.getInstance().getCookie(url).orEmpty())
        setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36")
        setRequestProperty("Accept-Language", java.util.Locale.getDefault().toLanguageTag() + ",en;q=0.8")
        connectTimeout = 10_000
        readTimeout = 15_000
    }
    return conn.getInputStream().bufferedReader().use { it.readText() }
}

/**
 * SponsorBlock query for [videoId]. Only the first 4 hex digits of the id's SHA-256 leave the phone (the API's
 * privacy mode); [parseSegments] picks this video out of the answer.
 */
internal fun sponsorUrl(videoId: String): String {
    val hash = java.security.MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
        .joinToString("") { "%02x".format(it) }
    return "https://sponsor.ajay.app/api/skipSegments/" + hash.take(4) +
        "?categories=" + java.net.URLEncoder.encode("""["sponsor","selfpromo","interaction"]""", "UTF-8")
}

/** Skip segments (start to end, seconds) of [videoId] in a SponsorBlock hash-prefix answer. */
internal fun parseSegments(json: String, videoId: String): List<Pair<Double, Double>> {
    val all = JSONArray(json)
    for (i in 0 until all.length()) {
        val v = all.optJSONObject(i) ?: continue
        if (v.optString("videoID") != videoId) continue
        val segs = v.optJSONArray("segments") ?: return emptyList()
        return (0 until segs.length()).mapNotNull { j ->
            val s = segs.optJSONObject(j) ?: return@mapNotNull null
            val r = s.optJSONArray("segment") ?: return@mapNotNull null
            if (s.optString("actionType", "skip") != "skip" || r.length() < 2) return@mapNotNull null
            (r.optDouble(0) to r.optDouble(1)).takeIf { it.second > it.first }
        }
    }
    return emptyList()
}

/** Segment playing at [seconds], unless it ends within the next second (nothing left worth a jump). */
internal fun segmentAt(segments: List<Pair<Double, Double>>, seconds: Int) =
    segments.firstOrNull { seconds >= it.first && seconds < it.second - 1 }

/** Artwork size capped at 320 px on the longest side, proportion kept; smaller art is left as is. */
internal fun artSize(w: Int, h: Int): Pair<Int, Int> {
    val scale = 320.0 / maxOf(w, h)
    return if (scale >= 1) w to h else Math.round(w * scale).toInt() to Math.round(h * scale).toInt()
}

/** YouTube video id: exactly 11 of A-Z a-z 0-9 _ -. Guards the exported ThumbProvider against path tricks. */
internal fun isVideoId(s: String) = VIDEO_ID.matches(s)

// Video id of a watch, shorts or youtu.be link (absolute or path-only), else null.
internal fun videoIdFromUrl(url: String): String? {
    // First v= wins, as in the browser's URLSearchParams; only YouTube hosts (or a path on the current one).
    val m = Regex("""^(?:https?://(?:[\w-]+\.)?youtube\.com)?/(?:watch\?(?:[^#]*?&)??v=|shorts/)([^&#?/]+)""").find(url)
        ?: Regex("""^(?:https?://)?youtu\.be/([^?#/]+)""").find(url)
        ?: return null
    return m.groupValues[1].takeIf(::isVideoId)
}

// Video id of the first YouTube link in shared text (the YouTube app shares "Title https://youtu.be/<id>?si=…").
internal fun sharedVideoId(text: String?): String? =
    text?.let { t -> Regex("""https?://\S+""").findAll(t).firstNotNullOfOrNull { videoIdFromUrl(it.value) } }
