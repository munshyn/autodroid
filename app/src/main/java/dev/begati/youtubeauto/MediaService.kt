package dev.begati.youtubeauto

import android.content.ContentProvider
import android.content.ContentValues
import android.media.MediaDescription
import android.media.browse.MediaBrowser
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.service.media.MediaBrowserService
import android.webkit.CookieManager
import android.webkit.WebView
import java.io.File
import java.net.URL
import kotlin.concurrent.thread

internal const val THUMBS_AUTHORITY = "com.husny.autodroid.thumbs"
internal val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

/**
 * Serves content://…thumbs/<videoId> as the video's i.ytimg.com thumbnail: Android Auto only loads
 * browse-list artwork from content:// URIs. Exported because the car host reads it; it only ever
 * returns public YouTube thumbnails, and the id regex blocks path tricks.
 */
// ponytail: cache dir grows unbounded (~15 KB per video); Android clears cacheDir under storage pressure
class ThumbProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = uri.lastPathSegment?.takeIf(::isVideoId) ?: throw java.io.FileNotFoundException(uri.toString())
        // A download's stored thumbnail first: it is there with no network (spec offline-download).
        downloadFile(context!!, id, "jpg").takeIf { it.exists() }?.let { return ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        val file = File(context!!.cacheDir, "thumbs/$id.jpg")
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            // Write to a temp name first so a failed download never leaves a half file in the cache.
            val tmp = File(file.path + ".tmp")
            URL("https://i.ytimg.com/vi/$id/mqdefault.jpg").openStream().use { input -> tmp.outputStream().use(input::copyTo) }
            tmp.renameTo(file)
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

/** Title and subtitle (string ids) of the placeholder row shown when a feed has no videos. */
internal fun feedNotice(signedIn: Boolean, failed: Boolean) = when {
    !signedIn -> R.string.notice_signed_out to R.string.notice_signed_out_hint
    failed -> R.string.notice_failed to R.string.notice_failed_hint
    else -> R.string.notice_empty to R.string.notice_empty_hint
}

/**
 * Makes the app a media source for Android Auto: the now-playing card shows the session's
 * title/thumbnail, and the browse list offers history and subscriptions. Playback itself lives in
 * the navigation screen's WebView, so picking a video there needs that screen open.
 */
class MediaService : MediaBrowserService() {
    override fun onCreate() {
        super.onCreate()
        sessionToken = mediaSession(this).sessionToken
    }

    // The car binding the player (the media card, the only thing a wrong install shows in the car): spec install-check.
    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot {
        if (notifyInstall(clientPackageName, installWarningNow())) notifyWrongInstall()
        return BrowserRoot("root", null)
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        fun folder(id: String, title: String) =
            MediaBrowser.MediaItem(MediaDescription.Builder().setMediaId(id).setTitle(title).build(), MediaBrowser.MediaItem.FLAG_BROWSABLE)
        if (parentId == "root") {
            result.sendResult((FEEDS.map { (id, feed) -> folder(id, getString(feed.first)) } +
                folder(PLAYLISTS, getString(R.string.playlists)) + folder(DOWNLOADS_FOLDER, getString(R.string.dl_title))).toMutableList())
            return
        }
        // Baixados: the car list's downloads, playable as "dl:<id>"; none, the same message and hint as the car list.
        if (parentId == DOWNLOADS_FOLDER) {
            val items = downloadItems(loadDownloads(this)) { downloadFile(this, it).exists() }.map { (mediaId, title, author) ->
                MediaBrowser.MediaItem(
                    MediaDescription.Builder().setMediaId(mediaId).setTitle(title).setSubtitle(author)
                        .setIconUri(Uri.parse("content://$THUMBS_AUTHORITY/${mediaId.removePrefix(DL_PREFIX)}")).build(),
                    MediaBrowser.MediaItem.FLAG_PLAYABLE
                )
            }.ifEmpty {
                val (title, subtitle) = DOWNLOADS_EMPTY
                listOf(MediaBrowser.MediaItem(
                    MediaDescription.Builder().setMediaId("empty").setTitle(getString(title)).setSubtitle(getString(subtitle)).build(), 0
                ))
            }
            return result.sendResult(items.toMutableList())
        }
        val url = if (parentId == PLAYLISTS) "https://www.youtube.com/feed/playlists" else feedUrl(parentId)
            ?: return result.sendResult(mutableListOf())
        result.detach()
        thread {
            // SAPISID is the cookie Google sets on sign-in.
            val signedIn = "SAPISID=" in CookieManager.getInstance().getCookie(url).orEmpty()
            val fetched = runCatching {
                if (parentId == PLAYLISTS) parsePlaylists(fetchHtml(url)).map { (id, title) -> folder(LIST_PREFIX + id, title) }
                else fetchFeed(url, parentId)
            }
            val items = fetched.getOrDefault(emptyList()).ifEmpty {
                val (title, subtitle) = feedNotice(signedIn, fetched.isFailure)
                listOf(
                    MediaBrowser.MediaItem(
                        MediaDescription.Builder().setMediaId("empty").setTitle(getString(title)).setSubtitle(getString(subtitle)).build(),
                        0
                    )
                )
            }
            mainExecutor.execute { result.sendResult(items.toMutableList()) }
        }
    }
}
