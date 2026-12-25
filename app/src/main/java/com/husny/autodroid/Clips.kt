package com.husny.autodroid

import android.content.Context
import android.content.Intent
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import org.json.JSONArray
import org.json.JSONObject

// The videos kept on the phone: the list, its rules, and where it is stored.

internal enum class Stage { QUEUED, RUNNING, DONE, FAILED }

internal data class Clip(
    val id: String,
    val title: String = "",
    val channel: String = "",
    val seconds: Int = 0,
    val bytes: Long = 0,
    val stage: Stage = Stage.QUEUED,
    val problem: String = "", // why it failed, in the phone's language
    val since: Long = 0, // when it was asked for
    val percent: Int = 0,
    val held: Boolean = false, // waits for Wi-Fi, as the setting asks
) {
    val name get() = title.ifEmpty { id }
    val unfinished get() = stage == Stage.QUEUED || stage == Stage.RUNNING

    /** What the phone says about it; [say] looks a text up. */
    fun state(say: (Int, Any?) -> String) = when {
        stage == Stage.DONE -> say(R.string.clip_ready, null)
        stage == Stage.FAILED -> say(R.string.clip_failed, problem)
        held -> say(R.string.clip_needs_wifi, null)
        stage == Stage.RUNNING -> say(R.string.clip_running, percent)
        else -> say(R.string.clip_queued, null)
    }
}

/** The list at one moment. Changing it gives a new one. */
internal class Clips(val all: List<Clip> = emptyList()) {
    operator fun get(id: String) = all.find { it.id == id }

    fun map(change: (Clip) -> Clip) = Clips(all.map(change))
    fun change(id: String, change: (Clip) -> Clip) = map { if (it.id == id) change(it) else it }
    operator fun minus(id: String) = Clips(all.filter { it.id != id })

    /** With [id] at the end of the queue, also when it had failed; null if it is already there. */
    fun plus(id: String, now: Long): Clips? {
        val old = get(id) ?: return Clips(all + Clip(id, since = now))
        if (old.stage != Stage.FAILED) return null
        return change(id) { it.copy(stage = Stage.QUEUED, problem = "", percent = 0, since = now, held = false) }
    }

    /** The one to download now: they go one by one, in the order they were asked for. */
    val upNext get() = all.filter { it.stage == Stage.QUEUED }.minByOrNull { it.since }

    /** The ones that can be played, latest first. */
    fun playable(has: (String) -> Boolean) = all.filter { it.stage == Stage.DONE && has(it.id) }.sortedByDescending { it.since }

    /** Without the finished ones whose file somebody deleted outside the app. */
    fun existing(has: (String) -> Boolean) = Clips(all.filter { it.stage != Stage.DONE || has(it.id) })

    fun held(on: Boolean) = map { it.copy(held = on && it.unfinished) }

    val megabytes get() = megabytes(all.sumOf { if (it.stage == Stage.DONE) it.bytes else 0 })

    /** What a result or a card says instead of offering the download; null: offer it. */
    fun known(id: String) = get(id)?.takeIf { it.stage != Stage.FAILED }

    // The names in the file are those of the first version: the lists of installed apps are in it.
    fun toJson() = JSONArray(all.map { c ->
        JSONObject(mapOf(
            "id" to c.id, "title" to c.title, "author" to c.channel, "durationSec" to c.seconds, "bytes" to c.bytes, "state" to c.stage.name,
            "error" to c.problem, "addedAt" to c.since, "progress" to c.percent, "waitingWifi" to c.held,
        ))
    }).toString()

    companion object {
        fun of(json: String): Clips {
            val list = JSONArray(json)
            return Clips(List(list.length()) { i ->
                val o = list.getJSONObject(i)
                Clip(
                    o.getString("id"), o.optString("title"), o.optString("author"), o.optInt("durationSec"), o.optLong("bytes"), Stage.valueOf(o.getString("state")),
                    if (o.isNull("error")) "" else o.optString("error"), o.optLong("addedAt"), o.optInt("progress"), o.optBoolean("waitingWifi"),
                )
            })
        }
    }
}

/** As the phone's storage screen counts them. */
internal fun megabytes(bytes: Long) = Math.round(bytes / 1e6)

/** What came of asking for a download, and the text that says so. */
internal enum class Asked(val text: Int) { ADDED(R.string.clip_added), ALREADY(R.string.clip_already), NO_VIDEO(R.string.clip_no_video) }

/** The list on disk. Every thread of the app may read and change it. */
internal object Shelf {
    private var now: Clips? = null
    private val watchers = CopyOnWriteArraySet<() -> Unit>()

    fun folder(ctx: Context) = ctx.getExternalFilesDir("downloads")!!
    fun file(ctx: Context, id: String, end: String = "mp4") = File(folder(ctx), "$id.$end")
    fun has(ctx: Context, id: String) = file(ctx, id).exists()

    /** [watcher] runs after every change, on the thread that made it. */
    fun watch(watcher: () -> Unit) { watchers += watcher }
    fun unwatch(watcher: () -> Unit) { watchers -= watcher }

    private fun store(ctx: Context) = File(ctx.filesDir, "downloads.json")

    @Synchronized
    fun read(ctx: Context): Clips = now ?: Clips(emptyList()).let { empty ->
        val f = store(ctx)
        (if (f.exists()) Clips.of(f.readText()) else empty).also { now = it }
    }

    fun edit(ctx: Context, change: (Clips) -> Clips): Clips {
        val after = synchronized(this) {
            val before = read(ctx)
            change(before).also { after ->
                if (after.all == before.all) return before
                now = after
                // A percent more is not worth a write: a download that was cut short looks at its files anyway.
                if (after.all.map { it.copy(percent = 0) } != before.all.map { it.copy(percent = 0) }) save(ctx, after)
            }
        }
        watchers.forEach { it() }
        return after
    }

    // Renamed into place: a crash halfway leaves the old list, never half a list.
    private fun save(ctx: Context, clips: Clips) {
        val part = File(ctx.filesDir, "downloads.new")
        part.writeText(clips.toJson())
        part.renameTo(store(ctx))
    }

    /** Asks for the download of [id] (null: there was no video in what the user gave). */
    fun ask(ctx: Context, id: String?): Asked {
        id ?: return Asked.NO_VIDEO
        var asked = Asked.ALREADY
        edit(ctx) { clips -> clips.plus(id, System.currentTimeMillis())?.also { asked = Asked.ADDED } ?: clips }
        if (asked == Asked.ADDED) resume(ctx)
        return asked
    }

    /** Starts the download service if there is something to do, also what was cut short when the app was stopped. */
    fun resume(ctx: Context) {
        if (read(ctx).all.any { it.unfinished }) ctx.startForegroundService(Intent(ctx, DownloadService::class.java))
    }

    /** A download that is running sees that it is gone and stops. */
    fun delete(ctx: Context, id: String) {
        edit(ctx) { it - id }
        sweep(ctx, id)
    }

    /** Deletes the files of [id], or only the unfinished ones. */
    fun sweep(ctx: Context, id: String, onlyParts: Boolean = false) {
        PARTS.forEach { file(ctx, id, it).delete() }
        if (!onlyParts) listOf("mp4", "jpg").forEach { file(ctx, id, it).delete() }
    }

    const val VIDEO_PART = "video.part"
    const val AUDIO_PART = "audio.part"
    private val PARTS = listOf(VIDEO_PART, AUDIO_PART, "mp4.part")
}
