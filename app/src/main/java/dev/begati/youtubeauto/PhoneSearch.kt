package dev.begati.youtubeauto

import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

// Search and paste on the phone's Downloads screen (spec phone-download): the rules, apart from the screen.

/** One video of a search page: what its row shows ([seconds] is the duration, [thumb] a URL or null). */
internal data class SearchResult(val id: String, val title: String, val channel: String, val seconds: Long, val thumb: String?)

/** NewPipe's search page as rows: live streams and premieres yet to air leave (PD-05); the thumbnail is the smallest at least 320 px wide. */
internal fun searchResults(items: List<StreamInfoItem>) = items.mapNotNull { item ->
    if (item.streamType == StreamType.LIVE_STREAM || item.streamType == StreamType.AUDIO_LIVE_STREAM) return@mapNotNull null
    if (item.contentAvailability == ContentAvailability.UPCOMING) return@mapNotNull null
    val id = videoIdFromUrl(item.url) ?: return@mapNotNull null
    val thumbs = item.thumbnails.sortedBy { it.width }
    val thumb = (thumbs.firstOrNull { it.width >= 320 } ?: thumbs.lastOrNull())?.url
    SearchResult(id, item.name.orEmpty(), item.uploaderName.orEmpty(), item.duration, thumb)
}

/** "4:12", or "1:02:03" past an hour; blank when NewPipe has no duration. */
internal fun durationText(seconds: Long) = when {
    seconds <= 0 -> ""
    seconds >= 3600 -> "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else -> "%d:%02d".format(seconds / 60, seconds % 60)
}

/** What the field's search key does with its text. */
internal sealed interface Submit {
    /** A link: [list] with its video queued, for updateDownloads (PD-02). */
    data class Queue(val list: List<Download>, val id: String) : Submit
    /** A link to a video already in Downloads: nothing changes, "Esse vídeo já está nos Baixados" (PD-03). */
    data object Already : Submit
    /** Anything else: a search for [query] (PD-04). */
    data class Search(val query: String) : Submit
    /** A blank field: nothing. */
    data object Nothing : Submit
}

internal fun submitAction(text: String, list: List<Download>, now: Long): Submit {
    // Typed by hand, a link may lack its scheme or have it in capitals ("youtu.be/…", "HTTPS://…").
    val id = sharedVideoId(text) ?: sharedVideoId("https://" + text.trim().replace(Regex("^(?i)https?://"), ""))
    if (id == null) return text.trim().let { if (it.isEmpty()) Submit.Nothing else Submit.Search(it) }
    val (after, enqueued) = enqueue(list, id, now)
    return if (enqueued) Submit.Queue(after, id) else Submit.Already
}

/** The text in a result's button place: null for "Baixar", else the state of the video in Downloads (PD-06, PD-07). */
internal fun resultState(id: String, list: List<Download>, str: (Int, Any?) -> String): String? =
    list.find { it.id == id }?.takeIf { it.state != State.FAILED }?.let { statusLabel(it, str) }

/** Videos a card shows with ✓: queued, downloading or done; a failed one offers the button again (PDB-03, PDB-07). */
internal fun downloadedIds(list: List<Download>) = list.filter { it.state != State.FAILED }.map { it.id }.toSet()

/** A tap on a card's download button, whose link is [url] (PDB-02, PDB-04, PDB-07). */
internal fun cardTap(url: String, list: List<Download>, now: Long): Submit {
    val id = videoIdFromUrl(url) ?: return Submit.Nothing
    val (after, enqueued) = enqueue(list, id, now)
    return if (enqueued) Submit.Queue(after, id) else Submit.Already
}
