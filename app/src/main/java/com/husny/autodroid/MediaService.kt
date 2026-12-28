package com.husny.autodroid

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.media.MediaDescription
import android.media.browse.MediaBrowser.MediaItem
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.service.media.MediaBrowserService
import java.io.File
import java.io.FileNotFoundException
import kotlin.concurrent.thread

/**
 * The app as a player to Android Auto: its session is the media card, and its lists (the account's, and the downloads) are there to choose from.
 * It is also what lets the sound go on while another app is in front, see Sound.
 */
class MediaService : MediaBrowserService() {
    override fun onCreate() {
        super.onCreate()
        Sound.service = this
        sessionToken = Car.session(this).sessionToken
        Car.watch(this)
    }

    override fun onDestroy() {
        if (Sound.service === this) Sound.service = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY.also { Sound.started(this) }

    override fun onGetRoot(client: String, uid: Int, hints: Bundle?): BrowserRoot {
        // All that a car shows of an app that was installed in the wrong way is this player.
        if (client == ANDROID_AUTO) Install.warn(this)
        return BrowserRoot(TOP, null)
    }

    override fun onLoadChildren(parent: String, result: Result<MutableList<MediaItem>>) {
        when (parent) {
            TOP -> result.sendResult((YouTubeData.FEEDS.map { (id, feed) -> folder(id, getString(feed.first)) } + folder(YouTubeData.PLAYLISTS, getString(R.string.playlists)) + folder(SAVED, getString(R.string.downloads))).toMutableList())
            SAVED -> result.sendResult(Shelf.read(this).playable { Shelf.has(this, it) }.map { video(Links.SAVED + it.id, Video(it.id, it.name, it.channel)) }
                .ifEmpty { listOf(note(R.string.no_downloads, R.string.no_downloads_hint)) }.toMutableList())
            else -> {
                val page = YouTubeData.page(parent) ?: return result.sendResult(mutableListOf())
                result.detach()
                thread { result.sendResult(online(parent, page).toMutableList()) }
            }
        }
    }

    private fun online(parent: String, page: String): List<MediaItem> {
        val items = runCatching {
            val html = YouTubeData.read(page)
            if (parent == YouTubeData.PLAYLISTS) YouTubeData.playlists(html).map { folder(YouTubeData.LIST + it.id, it.title) }
            else YouTubeData.videos(html).map { video(YouTubeData.mediaId(it.id, parent), it) }
        }
        return items.getOrDefault(emptyList()).ifEmpty { listOf(why(YouTubeData.signedIn(), items.isFailure).let { (what, how) -> note(what, how) }) }
    }

    private fun item(id: String, title: String, text: String?, flags: Int, picture: Uri? = null) = MediaItem(MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(text).setIconUri(picture).build(), flags)
    private fun folder(id: String, title: String) = item(id, title, null, MediaItem.FLAG_BROWSABLE)
    private fun video(id: String, v: Video) = item(id, v.title, v.channel, MediaItem.FLAG_PLAYABLE, Uri.parse("content://${BuildConfig.APPLICATION_ID}.thumbs/${v.id}"))
    private fun note(what: Int, how: Int) = item("note", getString(what), getString(how), 0)

    companion object {
        private const val ANDROID_AUTO = "com.google.android.projection.gearhead"
        private const val TOP = "root"
        private const val SAVED = "downloads"

        /** Why a list is empty, and what to do. */
        internal fun why(signedIn: Boolean, failed: Boolean) = when {
            !signedIn -> R.string.signed_out to R.string.signed_out_hint
            failed -> R.string.list_failed to R.string.list_failed_hint
            else -> R.string.list_empty to R.string.list_empty_hint
        }
    }
}

/** The pictures for those lists: Android Auto takes them only from an app on the phone. It is open to all, so it gives nothing but YouTube's own. */
class ThumbProvider : ContentProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context!!
        val id = uri.lastPathSegment?.takeIf(Links::isVideo) ?: throw FileNotFoundException("$uri")
        val file = Shelf.file(ctx, id, "jpg").takeIf(File::exists) ?: File(ctx.cacheDir, "thumbs/$id.jpg").also { if (!it.exists()) fetch(id, it) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    // Under another name until it is whole.
    private fun fetch(id: String, to: File) {
        to.parentFile!!.mkdirs()
        val part = File.createTempFile(id, null, to.parentFile)
        connect(Links.thumbnail(id)).inputStream.use { from -> part.outputStream().use(from::copyTo) }
        part.renameTo(to)
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, columns: Array<String>?, where: String?, with: Array<String>?, order: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, with: Array<String>?) = 0
    override fun delete(uri: Uri, where: String?, with: Array<String>?) = 0
}
