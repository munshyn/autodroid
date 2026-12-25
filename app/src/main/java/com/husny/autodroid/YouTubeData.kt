package com.husny.autodroid

import android.webkit.CookieManager
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// What the app reads of YouTube outside the car's page: the account's lists, a search, and SponsorBlock's parts.

internal data class Video(val id: String, val title: String, val channel: String = "")

/** Every JSON object in [node], itself first, in the order of the page. */
internal fun objects(node: Any?): Sequence<JSONObject> = sequence {
    if (node is JSONObject) {
        yield(node)
        for (key in node.keys()) yieldAll(objects(node.opt(key)))
    } else if (node is JSONArray) for (i in 0 until node.length()) yieldAll(objects(node.opt(i)))
}

/** The words of one of YouTube's text objects, which come in three shapes; empty if there are none. */
internal fun words(text: Any?): String {
    val t = text as? JSONObject ?: return ""
    val runs = t.optJSONArray("runs")
    val joined = if (runs == null) "" else (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
    return sequenceOf(t.optString("simpleText"), joined, t.optString("content")).firstOrNull { it.isNotEmpty() }.orEmpty()
}

internal object YouTubeData {
    private const val MOST = 50
    private const val SITE = "https://www.youtube.com"

    /** The lists of the account that the car's media list shows: what to call each, and YouTube's name of its page. */
    val FEEDS = linkedMapOf(
        "history" to (R.string.history to "/feed/history"),
        "subscriptions" to (R.string.subscriptions to "/feed/subscriptions"),
        "watch_later" to (R.string.watch_later to "/playlist?list=WL"),
        "liked" to (R.string.liked to "/playlist?list=LL"),
    )
    const val PLAYLISTS = "playlists"
    const val LIST = "list:"

    /** The page behind an entry of the media list; null if there is no such entry. */
    fun page(entry: String): String? = when {
        entry == PLAYLISTS -> "$SITE/feed/playlists"
        entry.startsWith(LIST) -> entry.drop(LIST.length).takeIf(Links::isList)?.let { "$SITE/playlist?list=$it" }
        else -> FEEDS[entry]?.let { SITE + it.second }
    }

    /** The media id of [video] in [entry]: with its playlist, so the car goes on with the next one of it. */
    fun mediaId(video: String, entry: String): String = page(entry)?.let(Links::list)?.let { "$video@$it" } ?: video

    // The page carries its content as one JSON object.
    private fun content(html: String): Any? {
        val mark = "var ytInitialData = "
        val at = html.indexOf(mark)
        return if (at < 0) null else JSONTokener(html.substring(at + mark.length)).nextValue()
    }

    // Old pages name an item by [key], new ones ("lockups") by its kind.
    private fun JSONObject.item(key: String, kind: String) = optString(key).ifEmpty { if (optString("contentType") == "LOCKUP_CONTENT_TYPE_$kind") optString("contentId") else "" }
    private fun JSONObject.title() = words(opt("title")).ifEmpty { words(opt("headline")) }
        .ifEmpty { words(optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")?.opt("title")) }

    fun videos(html: String): List<Video> = objects(content(html)).mapNotNull { o ->
        val id = o.item("videoId", "VIDEO")
        if (id.isEmpty()) null else o.title().ifEmpty { null }?.let { Video(id, it, words(o.opt("shortBylineText")).ifEmpty { words(o.opt("ownerText")) }) }
    }.distinctBy { it.id }.take(MOST).toList()

    /** The account's own playlists; Watch later and Liked have entries of their own. */
    fun playlists(html: String): List<Video> = objects(content(html)).mapNotNull { o ->
        val id = o.item("playlistId", "PLAYLIST")
        if (!Links.isList(id) || id == "WL" || id == "LL") null else o.title().ifEmpty { null }?.let { Video(id, it) }
    }.distinctBy { it.id }.take(MOST).toList()

    /** A page of YouTube as the signed-in user sees it: the cookies are those of the phone's and the car's pages. */
    fun read(url: String): String {
        val http = connect(url)
        http.setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36") // the desktop page has the data in it
        http.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag() + ",en;q=0.8")
        CookieManager.getInstance().getCookie(url)?.let { http.setRequestProperty("Cookie", it) }
        return http.inputStream.bufferedReader().use { it.readText() }
    }

    /** The first video found for [words]; null when there is none or no answer. */
    fun first(words: String): String? = runCatching { videos(read("$SITE/results?search_query=" + URLEncoder.encode(words, "UTF-8"))).firstOrNull()?.id }.getOrNull()

    /** Google sets this cookie when somebody signs in. */
    fun signedIn() = CookieManager.getInstance().getCookie(Links.YOUTUBE).orEmpty().contains("SAPISID=")
}

/** The videos of a playlist as the car's page has them, and which one plays ([at]: null if the page doesn't say). */
internal class Playlist(val id: String, val title: String, val videos: List<Video>, val at: Int?) {
    /** What fits in a car's list of [rows], from the one that plays on. */
    fun from(rows: Int) = videos.drop(at ?: 0).take(rows)
    val playing get() = at?.let { videos[it].id }
    fun page(video: Video) = Links.page("${video.id}@$id")

    companion object {
        /** Reads what the page script's `list()` answers; [open] is the video in the page's address. */
        fun of(json: String?, open: String?): Playlist? = runCatching {
            val panel = JSONObject(json!!)
            val id = panel.getString("id").also { require(Links.isList(it)) }
            val rows = panel.getJSONArray("rows").let { a -> List(a.length()) { a.optJSONObject(it)?.optJSONObject("playlistPanelVideoRenderer") } }
                .filterNotNull().filter { Links.isVideo(it.optString("videoId")) }
            val videos = rows.map { Video(it.getString("videoId"), words(it.opt("title")), words(it.opt("shortBylineText"))) }
            val at = rows.indexOfLast { it.optBoolean("selected") }.takeIf { it >= 0 } ?: videos.indexOfFirst { it.id == open }.takeIf { it >= 0 }
            Playlist(id, panel.opt("title").let { it as? String ?: words(it) }, videos, at).takeIf { videos.isNotEmpty() }
        }.getOrNull()
    }
}

/** Jumps over the sponsored parts of a video that SponsorBlock's users marked. */
internal class Sponsors(private val main: Executor, private val jump: (Double) -> Unit) {
    class Part(val from: Double, val to: Double)

    private var video = ""
    private var parts = mutableListOf<Part>()

    /** [id] plays at [second]. */
    fun at(id: String, second: Int) {
        if (id != video) return look(id)
        // Each part once: who goes back into it wants to see it.
        val part = parts.find { second >= it.from && second + 1 < it.to } ?: return
        parts.remove(part)
        jump(part.to)
    }

    private fun look(id: String) {
        video = id
        parts.clear()
        thread {
            val found = runCatching { parts(connect(address(id)).inputStream.bufferedReader().use { it.readText() }, id) }.getOrNull() ?: return@thread // none known: a 404
            main.execute { if (video == id) parts = found.toMutableList() }
        }
    }

    companion object {
        /** Asks for every video whose name has the same beginning when scrambled: the service doesn't learn which one plays. */
        fun address(id: String): String {
            val start = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(2).joinToString("") { "%02x".format(it) }
            return "https://sponsor.ajay.app/api/skipSegments/$start?categories=" + URLEncoder.encode("""["sponsor","selfpromo","interaction"]""", "UTF-8")
        }

        fun parts(json: String, id: String): List<Part> {
            val videos = JSONArray(json)
            val own = (0 until videos.length()).mapNotNull(videos::optJSONObject).find { it.optString("videoID") == id }?.optJSONArray("segments") ?: return emptyList()
            return (0 until own.length()).mapNotNull(own::optJSONObject).filter { it.optString("actionType", "skip") == "skip" }
                .mapNotNull { s -> s.optJSONArray("segment")?.let { Part(it.optDouble(0), it.optDouble(1)) } }.filter { it.to > it.from }
        }
    }
}
