package com.husny.autodroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import androidx.car.app.notification.CarAppExtender
import androidx.core.app.NotificationCompat
import kotlin.concurrent.thread

/** A notification's tap: opens [screen]. */
internal fun Context.opens(screen: Class<*>, code: Int = 0): PendingIntent =
    PendingIntent.getActivity(this, code, Intent(this, screen), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

/** Whether a download may use the network now: with "only on Wi-Fi" any network that isn't mobile data. */
internal fun mayDownload(online: Boolean, wifi: Boolean, onlyWifi: Boolean) = online && (wifi || !onlyWifi)

/**
 * What a download waits for: the network, the Wi-Fi setting and the list itself. Android and the app tell it when one of them changes, so
 * nothing has to be asked for while data comes in.
 */
private class Gate(private val ctx: Context) {
    private val lock = Object()
    private val net = ctx.getSystemService(ConnectivityManager::class.java)
    @Volatile var online = false
        private set
    @Volatile private var wifi = false
    @Volatile private var onlyWifi = Settings.on(ctx, "wifiOnly")

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, can: NetworkCapabilities) = now(can)
        override fun onLost(n: Network) = now(null)
    }
    private val setting = OnSharedPreferenceChangeListener { _, key -> if (key == "wifiOnly") { onlyWifi = Settings.on(ctx, key); wake() } }
    private val list = { wake() }

    init {
        now(net.getNetworkCapabilities(net.activeNetwork))
        net.registerDefaultNetworkCallback(network)
        Settings.store(ctx).registerOnSharedPreferenceChangeListener(setting)
        Shelf.watch(list)
    }

    fun close() {
        net.unregisterNetworkCallback(network)
        Settings.store(ctx).unregisterOnSharedPreferenceChangeListener(setting)
        Shelf.unwatch(list)
    }

    private fun now(can: NetworkCapabilities?) {
        online = can?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        wifi = online && (can!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || can.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        wake()
    }

    private fun wake() = synchronized(lock) { lock.notifyAll() }

    val open get() = mayDownload(online, wifi, onlyWifi)
    /** The setting holds it back, not the lack of a network. */
    val wantsWifi get() = onlyWifi && !wifi

    /** Waits until [done], [ms] at most (0: as long as it takes). */
    fun until(ms: Long = 0, done: () -> Boolean) = synchronized(lock) {
        val end = SystemClock.elapsedRealtime() + ms
        while (!done()) {
            val left = if (ms == 0L) 0L else end - SystemClock.elapsedRealtime()
            if (ms > 0 && left <= 0) break
            lock.wait(left)
        }
    }
}

/** Works through the download list, one video at a time, under a notification with its progress. */
class DownloadService : Service() {
    private val notes by lazy { getSystemService(NotificationManager::class.java) }
    private var worker: Thread? = null
    private var latest = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Of normal importance, so its bar shows, but silent.
        notes.createNotificationChannel(NotificationChannel(PROGRESS, getString(R.string.downloads), NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) })
        startForeground(PROGRESS_NOTE, note(getString(R.string.app_name)), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        synchronized(this) {
            latest = startId
            if (worker == null) worker = thread(name = "downloads", block = ::work)
        }
        return START_NOT_STICKY
    }

    // Android gives such a service six hours a day. The download stays in the list for the next start.
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun work() {
        val gate = Gate(this)
        // Cut short when the app was stopped: back in the queue, its files are still there.
        Shelf.edit(this) { clips -> clips.held(false).map { if (it.stage == Stage.RUNNING) it.copy(stage = Stage.QUEUED) else it } }
        while (true) {
            val clip = Shelf.read(this).upNext
            if (clip != null) {
                runCatching { Job(clip.id, gate).run() }.onFailure { Log.e(TAG, "download ${clip.id}", it) }
                continue
            }
            synchronized(this) {
                if (Shelf.read(this).upNext != null) return@synchronized
                worker = null
                gate.close()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(latest) // not if somebody asked for another one meanwhile
                return
            }
        }
    }

    /** The user deleted the video while it was on its way. */
    private class Deleted : Exception()
    private class Blocked : Exception()

    private inner class Job(private val id: String, private val gate: Gate) {
        private var title = id
        private var percent = -1
        private var noted = 0L

        fun run() = try {
            get()
        } catch (_: Deleted) {
            Shelf.sweep(this@DownloadService, id)
        } catch (e: Exception) {
            if (Shelf.read(this@DownloadService)[id] == null) Shelf.sweep(this@DownloadService, id) else {
                Log.w(TAG, "download $id", e)
                Shelf.sweep(this@DownloadService, id, onlyParts = true)
                val why = problem(e)
                change { it.copy(stage = Stage.FAILED, problem = getString(why), percent = 0, held = false) }
                finished(why)
            }
        }

        private fun file(end: String = "mp4") = Shelf.file(this@DownloadService, id, end)
        private fun free() = Shelf.folder(this@DownloadService).usableSpace

        private fun change(with: (Clip) -> Clip) {
            if (Shelf.edit(this@DownloadService) { it.change(id, with) }[id] == null) throw Deleted()
        }

        private fun get() {
            pass()
            notes.cancel(id, RESULT_NOTE)
            change { it.copy(stage = Stage.RUNNING, percent = 0) }
            val info = online { YouTube.info(id) }
            title = info.name
            change { it.copy(title = info.name, channel = info.uploaderName.orEmpty(), seconds = info.duration.toInt()) }
            if (gate.open) runCatching { connect(Links.thumbnail(id)).inputStream.use { from -> file("jpg").outputStream().use(from::copyTo) } }

            var tracks = Tracks.of(info)
            val parts = listOf(file(Shelf.VIDEO_PART), file(Shelf.AUDIO_PART))
            val sizes = longArrayOf(tracks.video.itagItem?.contentLength ?: 0, tracks.audio.itagItem?.contentLength ?: 0).map { it.coerceAtLeast(0) }.toLongArray()
            // The parts and the joined file are on the disk together for a moment.
            if (free() < 2 * sizes.sum() - parts.sumOf { it.length() }) throw DiskFull()

            var renewed = 0
            parts.forEachIndexed { i, part ->
                var done = false
                while (!done) try {
                    online {
                        download(if (i == 0) tracks.video.content else tracks.audio.content, part) { have, all ->
                            if (!gate.open) throw Blocked()
                            if (all > 0) sizes[i] = all
                            show(((if (i == 0) have else parts[0].length() + have) * 100 / sizes.sum().coerceAtLeast(1)).toInt().coerceAtMost(99))
                        }
                    }
                    done = true
                } catch (e: Expired) {
                    // New links go on where the old ones stopped. YouTube may refuse one or two of them.
                    if (++renewed > 3) throw e
                    Thread.sleep(renewed * 3_000L)
                    tracks = Tracks.of(online { YouTube.info(id) })
                }
            }

            if (free() < parts.sumOf { it.length() }) throw DiskFull()
            try { join(parts[0], parts[1], file()) } catch (e: Exception) { throw joinProblem(e, free()) }
            change { it.copy(stage = Stage.DONE, percent = 100, bytes = file().length(), problem = "") }
            Shelf.sweep(this@DownloadService, id, onlyParts = true)
            finished(null)
        }

        private fun gone() = Shelf.read(this@DownloadService)[id] == null

        /** Waits while the Wi-Fi setting holds downloads back; the list and the notification say so. */
        private fun pass() {
            while (gate.wantsWifi) {
                Shelf.edit(this@DownloadService) { it.held(true) } // also the ones added meanwhile
                notes.notify(PROGRESS_NOTE, note(getString(R.string.clip_needs_wifi)))
                gate.until { !gate.wantsWifi || gone() || Shelf.read(this@DownloadService).all.any { it.unfinished && !it.held } }
                if (gone()) throw Deleted()
            }
            Shelf.edit(this@DownloadService) { it.held(false) }
        }

        /** Runs [act] again and again while only the network is in its way. */
        private fun <T> online(act: () -> T): T {
            while (true) {
                pass()
                try {
                    return act()
                } catch (e: Exception) {
                    if (e !is Blocked && !isNetwork(e)) throw e
                    if (gate.wantsWifi || e is Blocked && gate.open) continue
                    notes.notify(PROGRESS_NOTE, note(getString(R.string.clip_offline)))
                    // Online and still no answer (a hotspot with no signal, say): not again at once.
                    if (gate.online) gate.until(20_000) { !gate.online || gone() } else gate.until { gate.online || gone() }
                    if (gone()) throw Deleted()
                }
            }
        }

        private fun show(now: Int) {
            if (now == percent) return
            percent = now
            change { it.copy(percent = now) }
            // Android drops what comes faster, and could leave an old number standing.
            val time = SystemClock.elapsedRealtime()
            if (time - noted < 500) return
            noted = time
            val waiting = Shelf.read(this@DownloadService).all.count { it.stage == Stage.QUEUED }
            notes.notify(PROGRESS_NOTE, note(title, if (waiting == 0) "$now%" else getString(R.string.clip_progress, now, waiting), now))
        }

        /** Says how it ended, on the phone and in the car. */
        private fun finished(why: Int?) {
            notes.createNotificationChannel(NotificationChannel(RESULT, getString(R.string.channel_results), NotificationManager.IMPORTANCE_HIGH))
            val head = resultTitle(why) { text, with -> getString(text, with) }
            notes.notify(id, RESULT_NOTE, NotificationCompat.Builder(this@DownloadService, RESULT)
                .setSmallIcon(R.drawable.ic_download).setContentTitle(head).setContentText(title).setGroup(RESULT).setAutoCancel(true)
                .setContentIntent(opens(DownloadsActivity::class.java))
                .extend(CarAppExtender.Builder().setContentTitle(head).setContentText(title).setSmallIcon(R.drawable.ic_download).setImportance(NotificationManager.IMPORTANCE_HIGH).build())
                .build())
        }
    }

    private fun note(title: String, text: String? = null, percent: Int = -1): Notification = Notification.Builder(this, PROGRESS)
        .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(title).setSubText(text).setProgress(100, percent.coerceAtLeast(0), percent < 0)
        .setOnlyAlertOnce(true).setOngoing(true).setGroup(PROGRESS).setContentIntent(opens(LoginActivity::class.java)).build()

    // Android keeps what the user set for a channel under its name: these stay.
    private companion object {
        const val TAG = "Autodroid"
        const val PROGRESS = "download_progress"
        const val PROGRESS_NOTE = 2
        const val RESULT = "download_notices"
        const val RESULT_NOTE = 3
    }
}

/** The headline when a download ends; [why] it failed, or null. */
internal fun resultTitle(why: Int?, say: (Int, Any?) -> String) = when (why) {
    null -> say(R.string.result_done, null)
    R.string.why_space -> say(R.string.result_space, null)
    else -> say(R.string.result_failed, say(why, null))
}
