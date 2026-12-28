package com.husny.autodroid

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import kotlin.concurrent.thread
import org.json.JSONObject

/** Asks GitHub, at most once a day, whether there is a newer version of the app, and says so once for each. */
internal object Update {
    private const val LATEST = "https://api.github.com/repos/munshyn/autodroid/releases/latest"
    private const val PAGE = "https://github.com/munshyn/autodroid/releases/"
    private const val JOB = 1
    private const val DAY = 24 * 3_600_000L
    private const val TOLD = "updateTold"
    private const val ASKED = "updateAskedAt"

    class Release(val version: String, val page: String)

    /** From GitHub's answer. The address is only taken if it is one of the app's own. */
    fun release(json: String): Release? = runCatching {
        val o = JSONObject(json)
        Release(o.getString("tag_name").trimStart('v', 'V'), o.optString("html_url").takeIf { it.startsWith(PAGE) } ?: PAGE)
    }.getOrNull()

    /** Compared number by number: 3.10 is newer than 3.9. */
    fun newer(there: String, here: String): Boolean {
        fun numbers(v: String) = v.split('.').map { part -> part.takeWhile { it in '0'..'9' }.toIntOrNull() ?: 0 }
        val (a, b) = numbers(there) to numbers(here)
        return (0 until maxOf(a.size, b.size)).map { a.getOrElse(it) { 0 }.compareTo(b.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } == 1
    }

    /** Asks if the last time is a day ago. Called when the app is opened or the car connects: nothing of it runs by itself. */
    fun watch(ctx: Context) {
        ctx.getSystemService(JobScheduler::class.java).cancel(JOB) // versions up to 3.2.1 had Android wake them daily
        val s = Settings.store(ctx)
        if (System.currentTimeMillis() - s.getLong(ASKED, 0) !in 0 until DAY) thread { ask(ctx.applicationContext) }
    }

    /** Takes a moment. */
    fun ask(ctx: Context) {
        val s = Settings.store(ctx)
        val latest = runCatching {
            val http = connect(LATEST)
            // 404: there is no release yet.
            if (http.responseCode == 200) release(http.inputStream.bufferedReader().use { it.readText() }) else null
        }.onFailure { return Log.i("Autodroid", "no word of updates: $it").let {} }.getOrNull()
        s.edit().putLong(ASKED, System.currentTimeMillis()).apply()
        if (latest == null || !newer(latest.version, BuildConfig.VERSION_NAME) || s.getString(TOLD, null) == latest.version) return
        val notes = ctx.getSystemService(NotificationManager::class.java)
        if (!notes.areNotificationsEnabled()) return // told once it may
        tell(ctx, latest)
        s.edit().putString(TOLD, latest.version).apply()
    }

    fun tell(ctx: Context, r: Release) = ctx.notice(
        4, "updates", R.string.channel_updates, NotificationManager.IMPORTANCE_DEFAULT, R.drawable.ic_download, ctx.getString(R.string.update_title, r.version), ctx.getString(R.string.update_text),
    ) { setContentIntent(PendingIntent.getActivity(ctx, 4, Intent(Intent.ACTION_VIEW, Uri.parse(r.page)), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }
}
