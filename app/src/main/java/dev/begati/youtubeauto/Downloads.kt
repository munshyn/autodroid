package dev.begati.youtubeauto

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

// Offline downloads (spec offline-download): the list and its rules. Files live in getExternalFilesDir("downloads").

enum class State { QUEUED, RUNNING, DONE, FAILED }

data class Download(
    val id: String,
    val title: String = "",
    val author: String = "",
    val durationSec: Int = 0,
    val bytes: Long = 0, // size of the finished .mp4
    val state: State = State.QUEUED,
    val error: String? = null, // the reason after "Falhou:", already in the phone's language
    val addedAt: Long = 0, // lists: newest first; queue: oldest first
    val progress: Int = 0, // 0-100 while RUNNING
    val waitingWifi: Boolean = false, // held back by "Baixar só no Wi-Fi" (spec phone-download, PD-19)
)

/**
 * Adds [id] at the end of the queue, or puts it back there when it failed (as "Tentar de novo"); false (list unchanged)
 * when it is already downloaded, queued or downloading.
 */
internal fun enqueue(list: List<Download>, id: String, now: Long): Pair<List<Download>, Boolean> =
    when (list.find { it.id == id }?.state) {
        null -> list + Download(id, addedAt = now) to true
        State.FAILED -> retry(list, id, now) to true
        else -> list to false
    }

/** The next to download: the oldest queued one, so videos come down one at a time in the order they went in. */
internal fun next(list: List<Download>) = list.filter { it.state == State.QUEUED }.minByOrNull { it.addedAt }

/** What the car lists: finished downloads whose file is there, newest first. */
internal fun ready(list: List<Download>, exists: (String) -> Boolean) =
    list.filter { it.state == State.DONE && exists(it.id) }.sortedByDescending { it.addedAt }

/** GO_TO_MENU's "Baixados" entry: not a URL, HomeMenuScreen opens DownloadsScreen for it. */
internal const val DOWNLOADS_MENU = "yta:downloads"

/** Media list: the "Baixados" folder's id, and its items' media id prefix ("dl:<video id>", see watchUrl). */
internal const val DOWNLOADS_FOLDER = "downloads"
internal const val DL_PREFIX = "dl:"

/** The media folder's items as (media id, title, channel): the car list's downloads, in its order (DL-15). */
internal fun downloadItems(list: List<Download>, exists: (String) -> Boolean) =
    ready(list, exists).map { Triple(DL_PREFIX + it.id, it.title.ifEmpty { it.id }, it.author) }

/** What the car's Baixados list and media folder show with nothing downloaded: message and hint (string ids). */
internal val DOWNLOADS_EMPTY = R.string.dl_empty to R.string.dl_empty_hint

/**
 * A download's stored thumbnail for a car row, untinted (it is a picture, not an icon), small because every row's
 * bitmap crosses Binder in one template; null when the file is missing.
 */
internal fun downloadThumb(ctx: Context, id: String) =
    android.graphics.BitmapFactory.decodeFile(downloadFile(ctx, id, "jpg").path)?.let {
        androidx.car.app.model.CarIcon.Builder(
            androidx.core.graphics.drawable.IconCompat.createWithBitmap(android.graphics.Bitmap.createScaledBitmap(it, 160, 90, true))
        ).build()
    }

/** "Tentar de novo": a failed video goes back to the end of the queue. */
internal fun retry(list: List<Download>, id: String, now: Long) = list.map {
    if (it.id == id && it.state == State.FAILED) it.copy(state = State.QUEUED, error = null, progress = 0, addedAt = now, waitingWifi = false) else it
}

/** The phone's state label; [str] is getString(id, arg), a parameter so the JVM tests read the real strings. */
internal fun statusLabel(d: Download, str: (Int, Any?) -> String) = if (d.waitingWifi && d.state != State.DONE && d.state != State.FAILED)
    str(R.string.dl_waiting_wifi, null)
else when (d.state) {
    State.QUEUED -> str(R.string.dl_queued, null)
    State.RUNNING -> str(R.string.dl_running, d.progress)
    State.DONE -> str(R.string.dl_done, null)
    State.FAILED -> str(R.string.dl_failed, d.error.orEmpty())
}

/** The title of the notice a download leaves when it ends (spec download-notices); [reason] is null when it finished. */
internal fun noticeTitle(reason: Int?, str: (Int, Any?) -> String) = when (reason) {
    null -> str(R.string.dl_notice_done, null)
    R.string.dl_reason_space -> str(R.string.dl_notice_space, null)
    else -> str(R.string.dl_notice_failed, str(reason, null))
}

/**
 * Whether a download may use the network now: always, unless "Baixar só no Wi-Fi" is on and the default network is not
 * Wi-Fi or Ethernet (PD-13, PD-14).
 */
/** [list] with every unfinished download marked as held back by "Baixar só no Wi-Fi" or not (PD-19); finished ones unmarked. */
internal fun markWaiting(list: List<Download>, waiting: Boolean) =
    list.map { it.copy(waitingWifi = waiting && (it.state == State.QUEUED || it.state == State.RUNNING)) }

internal fun downloadAllowed(wifiOnly: Boolean, onWifi: Boolean) = !wifiOnly || onWifi

/** Megabytes as the phone's storage settings count them (1 MB = 1,000,000 bytes), rounded. */
internal fun mb(bytes: Long) = (bytes + 500_000) / 1_000_000

/** The list without the finished downloads whose .mp4 is gone (deleted outside the app): they leave the lists. */
internal fun withFiles(list: List<Download>, exists: (String) -> Boolean) = list.filter { it.state != State.DONE || exists(it.id) }

/** Space the finished downloads take, in MB. */
internal fun totalMb(list: List<Download>) = mb(list.filter { it.state == State.DONE }.sumOf { it.bytes })

internal fun toJson(list: List<Download>) = JSONArray(list.map {
    JSONObject().put("id", it.id).put("title", it.title).put("author", it.author).put("durationSec", it.durationSec)
        .put("bytes", it.bytes).put("state", it.state.name).put("error", it.error ?: JSONObject.NULL)
        .put("addedAt", it.addedAt).put("progress", it.progress).put("waitingWifi", it.waitingWifi)
}).toString()

internal fun fromJson(json: String): List<Download> {
    val a = JSONArray(json)
    return (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        Download(
            o.getString("id"), o.optString("title"), o.optString("author"), o.optInt("durationSec"), o.optLong("bytes"),
            State.valueOf(o.getString("state")), if (o.isNull("error")) null else o.getString("error"),
            o.optLong("addedAt"), o.optInt("progress"), o.optBoolean("waitingWifi"),
        )
    }
}

private val storeLock = Any()
private fun storeFile(ctx: Context) = File(ctx.filesDir, "downloads.json")

internal fun loadDownloads(ctx: Context): List<Download> = synchronized(storeLock) {
    storeFile(ctx).takeIf { it.exists() }?.let { fromJson(it.readText()) } ?: emptyList()
}

/**
 * Reads, changes and writes the list under one lock (the service, the phone screen and the car all write it).
 * Written to a temp file and renamed, so a crash mid-write never leaves a half list.
 */
internal fun updateDownloads(ctx: Context, change: (List<Download>) -> List<Download>): List<Download> =
    synchronized(storeLock) {
        val list = change(loadDownloads(ctx))
        val tmp = File(ctx.filesDir, "downloads.json.tmp")
        tmp.writeText(toJson(list))
        tmp.renameTo(storeFile(ctx))
        downloadsChanged.forEach { it() }
        list
    }

/** Called on the writer's thread after every change of the list: an open car Baixados list redraws (DL-30). */
internal val downloadsChanged = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
