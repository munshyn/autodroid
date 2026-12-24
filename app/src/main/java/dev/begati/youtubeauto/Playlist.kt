package dev.begati.youtubeauto

import org.json.JSONObject

// The car's playlist view (spec playlist-view, issue #23): the videos of the list the car's video plays in, read from
// YouTube's own playlist panel in the page (JS_PLAYLIST), which follows the list as it moves on.

internal data class PlaylistVideo(val id: String, val title: String, val channel: String)

/**
 * A list as the page holds it: its id, its title if any, its videos in order, the one playing (selected) and its
 * position, which tells apart a video the list holds twice (PLB-06).
 */
internal data class PlaylistPanel(
    val listId: String, val title: String?, val videos: List<PlaylistVideo>, val playing: String?, val playingAt: Int? = null,
)

// The list id of a page's URL (list=...), if it is a valid one.
private fun listFromUrl(url: String) =
    Regex("""[?&]list=([^&#]*)""").find(url)?.groupValues?.get(1)?.takeIf { PLAYLIST_ID.matches(it) }

/** Settings show "Vídeos da playlist" on a video inside a list (PLV-01, PLV-02). */
internal fun playlistRowShown(url: String) = videoIdFromUrl(url) != null && listFromUrl(url) != null

/**
 * YouTube's playlistPanelRenderer (the JSON JS_PLAYLIST returns), or null when the page gave no list or no videos
 * (PLV-09): the screen then shows the error row. The playing video is the panel's selected one, or [pageVideo] (the
 * car page's video) when the panel marks none and lists it: a long list's loaded part may leave the mark out.
 */
internal fun parsePlaylistPanel(json: String?, pageVideo: String? = null): PlaylistPanel? {
    val o = runCatching { JSONObject(json ?: return null) }.getOrNull() ?: return null
    val listId = o.optString("playlistId").takeIf { PLAYLIST_ID.matches(it) } ?: return null
    val items = o.optJSONArray("contents") ?: return null
    var at: Int? = null
    val videos = mutableListOf<PlaylistVideo>()
    for (i in 0 until items.length()) {
        val r = items.optJSONObject(i)?.optJSONObject("playlistPanelVideoRenderer") ?: continue
        val id = r.optString("videoId").takeIf(::isVideoId) ?: continue
        if (r.optBoolean("selected")) at = videos.size
        videos += PlaylistVideo(id, ytText(r.opt("title")).orEmpty(), ytText(r.opt("shortBylineText")).orEmpty())
    }
    if (videos.isEmpty()) return null
    val title = o.opt("title").let { it as? String ?: ytText(it) }
    if (at == null) at = videos.indexOfFirst { it.id == pageVideo }.takeIf { it >= 0 }
    return PlaylistPanel(listId, title, videos, at?.let { videos[it].id }, at)
}

/** The list screen's title: the playlist's ("Mix - ..."), or [fallback] when the page gives none (PLV-04). */
internal fun playlistTitle(p: PlaylistPanel, fallback: String) = p.title?.takeIf { it.isNotBlank() } ?: fallback

/** The rows the car can hold: from the playing video on, in the list's order, at most [limit] (PLB-06, PLB-07). */
internal fun playlistWindow(videos: List<PlaylistVideo>, playingAt: Int?, limit: Int): List<PlaylistVideo> =
    videos.drop(playingAt ?: 0).take(limit)

/** A pick: the video's page in the same list, or null for the video playing now, which only closes (PLV-06, PLV-07). */
internal fun playlistPick(videoId: String, playingId: String?, listId: String) =
    if (videoId == playingId) null else watchUrl("$videoId@$listId")
