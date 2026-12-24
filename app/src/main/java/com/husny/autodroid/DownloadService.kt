package com.husny.autodroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.car.app.notification.CarAppExtender
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

// Offline downloads: files in getExternalFilesDir("downloads"): <id>.video.part, <id>.audio.part, <id>.mp4.part
// while it downloads; <id>.mp4 and <id>.jpg when done.

internal fun downloadsDir(ctx: Context) = ctx.getExternalFilesDir("downloads")!!
internal fun downloadFile(ctx: Context, id: String, ext: String = "mp4") = File(downloadsDir(ctx), "$id.$ext")

/** Removes a download and its files; a running one notices it at its next progress step and stops (DL-30, DL-31). */
internal fun deleteDownload(ctx: Context, id: String) {
    updateDownloads(ctx) { list -> list.filter { it.id != id } }
    deleteFiles(ctx, id)
}

private fun deleteFiles(ctx: Context, id: String, keepDone: Boolean = false) =
    listOf("video.part", "audio.part", "mp4.part", "mp4", "jpg").filter { !keepDone || it.endsWith("part") }
        .forEach { downloadFile(ctx, id, it).delete() }

/** Starts the service when something waits in the queue (also after the app was killed mid-download). */
internal fun startDownloads(ctx: Context) {
    if (loadDownloads(ctx).any { it.state == State.QUEUED || it.state == State.RUNNING })
        ctx.startForegroundService(Intent(ctx, DownloadService::class.java))
}

/**
 * Foreground service that empties the queue one video at a time (DL-02): NewPipe finds the links, Fetch downloads
 * video and audio in resumable chunks, Mux joins them. A dropped network waits for one with internet and resumes
 * (DL-08); a video that cannot be downloaded fails with its reason and the queue goes on (DL-09, DL-10).
 */
class DownloadService : Service() {
    private class Cancelled : Exception()
    /** "Baixar só no Wi-Fi" is on and the network is not Wi-Fi any more: online() waits for Wi-Fi (PD-16). */
    private class WifiLost : IOException("not on Wi-Fi")

    private var worker: Thread? = null
    private var lastStart = 0
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }

    override fun onBind(intent: Intent?) = null

    // Android 15 caps dataSync services at 6 h a day (a long Wi-Fi wait can reach it): stop when told, or the system
    // crashes the app. The worker keeps going in the background; the next start (or app open) picks the queue up.
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Default importance, no sound: a low one sits minimized at the bottom of the shade, an icon with no bar. The
        // first channel ("downloads") was low, and a channel's importance never changes, hence the new id.
        nm.deleteNotificationChannel("downloads")
        nm.createNotificationChannel(NotificationChannel(PROGRESS, getString(R.string.dl_title), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { setSound(null, null); enableVibration(false) })
        synchronized(this) {
            lastStart = startId
            startForeground(NOTE, note("Autodroid", null, -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            if (worker == null) worker = thread(name = "downloads") { work() }
        }
        return START_NOT_STICKY
    }

    private fun work() {
        NewPipe.init(HttpDownloader)
        // Killed mid-download last time: that one goes back to the queue and resumes from its .part files.
        updateDownloads(this) { list -> markWaiting(list.map { if (it.state == State.RUNNING) it.copy(state = State.QUEUED) else it }, false) }
        while (true) {
            val d = synchronized(this) {
                next(loadDownloads(this)) ?: run {
                    worker = null
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(lastStart) // a start that came in meanwhile keeps the service (and starts a new worker)
                    null
                }
            } ?: return
            // Nothing a video does stops the queue: an error runOne did not expect is logged and the next one starts.
            try { runOne(d) } catch (e: Exception) { android.util.Log.e("Autodroid", "download ${d.id}", e) }
        }
    }

    private fun runOne(d: Download) {
        val id = d.id
        try {
            awaitAllowed(id) // queued, it waits here while "Baixar só no Wi-Fi" holds it back (PD-14)
            set(id) { it.copy(state = State.RUNNING, progress = 0) }
            nm.cancel(id, NOTICE) // a notice from an earlier try ("Sem espaço para baixar") is old news now
            var info = online(id) { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id") }
            set(id) { it.copy(title = info.name, author = info.uploaderName.orEmpty(), durationSec = info.duration.toInt()) }
            if (allowed()) runCatching { URL("https://i.ytimg.com/vi/$id/mqdefault.jpg").openStream().use { i -> downloadFile(this, id, "jpg").outputStream().use { i.copyTo(it) } } }
            var (video, audio) = streamsOf(info)
            val v = downloadFile(this, id, "video.part")
            val a = downloadFile(this, id, "audio.part")
            val lens = longArrayOf(video.itagItem?.contentLength ?: 0, audio.itagItem?.contentLength ?: 0)
            // Both parts and the muxed copy sit on disk together until the parts are deleted. A size NewPipe does not
            // know counts 0 here; the check before the mux has them all.
            val need = 2 * (lens[0] + lens[1]) - v.length() - a.length()
            if (downloadsDir(this).usableSpace < need) throw IOException("ENOSPC (free space)")
            var lastPct = -1
            var refreshes = 0
            for ((i, part) in listOf(v, a).withIndex()) {
                while (true) {
                    try {
                        val url = if (i == 0) video.content else audio.content
                        online(id) {
                            fetch(url, part, beforeChunk = { if (!allowed()) throw WifiLost() }) { have, total ->
                                if (!allowed()) throw WifiLost() // and every 64 KB inside a chunk (PD-16)
                                lens[i] = total
                                val done = (if (i == 0) have else v.length() + have)
                                val pct = (done * 100 / maxOf(1, lens[0] + lens[1])).toInt().coerceIn(0, 99)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    progress(d, info.name, pct)
                                }
                            }
                        }
                        break
                    } catch (e: LinkExpired) {
                        // The links expire after some hours, and YouTube refuses a fresh one now and then: new links
                        // up to 3 times, a few seconds apart, then resume at the same byte.
                        if (refreshes == 3) throw e
                        Thread.sleep(3_000L * ++refreshes)
                        info = online(id) { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id") }
                        streamsOf(info).let { video = it.first; audio = it.second }
                    }
                }
            }
            val out = downloadFile(this, id)
            // The disk may have filled up meanwhile: the .mp4 takes about what the two parts take.
            if (downloadsDir(this).usableSpace < v.length() + a.length()) throw IOException("ENOSPC (free space)")
            try { mux(v, a, out) } catch (e: Exception) { throw muxFailure(e, downloadsDir(this).usableSpace) }
            v.delete()
            a.delete()
            if (loadDownloads(this).none { it.id == id }) throw Cancelled()
            set(id) { it.copy(state = State.DONE, progress = 100, bytes = out.length(), error = null) }
            notice(id, info.name, null)
        } catch (e: Cancelled) {
            deleteFiles(this, id)
        } catch (e: Exception) {
            // Deleted meanwhile (during the mux, the rename fails): nothing to mark, its files go.
            if (loadDownloads(this).none { it.id == id }) return deleteFiles(this, id)
            val reason = if (noSpace(e)) R.string.dl_reason_space else failureReason(e)
            android.util.Log.w("Autodroid", "download $id failed", e)
            deleteFiles(this, id, keepDone = true)
            downloadFile(this, id).delete()
            updateDownloads(this) { list -> list.map { if (it.id == id) it.copy(state = State.FAILED, error = getString(reason), progress = 0) else it } }
            notice(id, loadDownloads(this).firstOrNull { it.id == id }?.title?.ifEmpty { null } ?: id, reason)
        }
    }

    /** Changes the entry [id] if it is still in the list; gone (deleted on the phone or the car) stops the download. */
    private fun set(id: String, change: (Download) -> Download) {
        var found = false
        updateDownloads(this) { list -> list.map { if (it.id == id) change(it).also { found = true } else it } }
        if (!found) throw Cancelled()
    }

    private var lastNote = 0L

    private fun progress(d: Download, title: String, pct: Int) {
        set(d.id) { it.copy(progress = pct) }
        // Android drops a notification's updates past a few per second, which can leave an old title or bar on screen.
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastNote < 500) return
        lastNote = now
        val left = loadDownloads(this).count { it.state == State.QUEUED }
        val text = if (left > 0) getString(R.string.dl_notif_queue, pct, left) else getString(R.string.dl_notif_pct, pct)
        nm.notify(NOTE, note(title, text, pct))
    }

    /**
     * The notice a download leaves when it ends, one per video (spec download-notices): "Vídeo baixado", "Sem espaço
     * para baixar" or "Não deu para baixar: <motivo>" over the video's title; a tap opens Baixados. CarAppExtender
     * puts it on the Android Auto screen too.
     */
    private fun notice(id: String, video: String, reason: Int?) {
        nm.createNotificationChannel(NotificationChannel(NOTICES, getString(R.string.dl_notice_channel), NotificationManager.IMPORTANCE_HIGH))
        val title = noticeTitle(reason) { r, arg -> if (arg == null) getString(r) else getString(r, arg) }
        val open = PendingIntent.getActivity(this, id.hashCode(), Intent(this, DownloadsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val car = CarAppExtender.Builder().setContentTitle(title).setContentText(video).setSmallIcon(R.drawable.ic_download)
            .setImportance(NotificationManager.IMPORTANCE_HIGH).build()
        nm.notify(id, NOTICE, NotificationCompat.Builder(this, NOTICES)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(video)
            .setGroup(NOTICES) // not folded with the progress or other Autodroid notifications
            .setAutoCancel(true)
            .setContentIntent(open)
            .extend(car)
            .build())
    }

    private fun note(title: String, text: String?, pct: Int): Notification =
        Notification.Builder(this, PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setSubText(text) // shows on the collapsed notification, beside the app name
            .setProgress(100, pct.coerceAtLeast(0), pct < 0)
            .setOnlyAlertOnce(true)
            .setGroup(PROGRESS) // its own group: folded with another Autodroid notification, the bar did not show
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, LoginActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()

    /**
     * Runs [block]; a network failure (see [waitable]) waits and tries again, from where the .part files are, for as
     * long as it takes: for a network with internet when there is none, else 20 s (a car hotspot can stay "online"
     * with no way out). Deleted meanwhile, the download stops.
     */
    private fun <T> online(id: String, block: () -> T): T {
        while (true) {
            awaitAllowed(id)
            try {
                return block()
            } catch (e: Exception) {
                if (e is WifiLost) continue // awaitAllowed waits for Wi-Fi; the .part files keep what came
                if (!waitable(e)) throw e
                nm.notify(NOTE, note(getString(R.string.dl_waiting), null, -1))
                if (hasInternet()) Thread.sleep(20_000) else waitForInternet()
                if (loadDownloads(this).none { it.id == id }) throw Cancelled()
            }
        }
    }

    /** Whether "Baixar só no Wi-Fi" lets a download use the network now (PD-13, PD-14). */
    private fun allowed() = downloadAllowed(flag(this, "wifiOnly"), onWifi())

    private fun onWifi() = cm.getNetworkCapabilities(cm.activeNetwork)?.let {
        (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } == true

    /**
     * Blocks while "Baixar só no Wi-Fi" holds download [id] back: the row and the notification say "Aguardando Wi-Fi"
     * until Wi-Fi with internet comes or the switch turns off (PD-14, PD-15, PD-17). Deleted meanwhile, it stops.
     * ponytail: polls every 2 s (network, switch and list in one check); callbacks if the battery ever shows it.
     */
    private fun awaitAllowed(id: String) {
        if (allowed()) {
            if (loadDownloads(this).any { it.waitingWifi }) updateDownloads(this) { markWaiting(it, false) }
            return
        }
        nm.notify(NOTE, note(getString(R.string.dl_waiting_wifi), null, -1))
        while (!allowed()) {
            updateDownloads(this) { markWaiting(it, true) } // again each pass: a video queued meanwhile waits too
            Thread.sleep(2_000)
            if (loadDownloads(this).none { it.id == id }) throw Cancelled()
        }
        updateDownloads(this) { markWaiting(it, false) }
    }

    private fun hasInternet() =
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    private fun waitForInternet() {
        val back = CountDownLatch(1)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) back.countDown()
            }
        }
        cm.registerDefaultNetworkCallback(cb)
        try { back.await() } finally { cm.unregisterNetworkCallback(cb) }
    }

    private companion object {
        const val NOTE = 2
        const val NOTICE = 3
        const val NOTICES = "download_notices"
        const val PROGRESS = "download_progress"
    }
}
