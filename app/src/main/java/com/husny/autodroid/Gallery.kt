package com.husny.autodroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.InputStream

/**
 * Photos and videos shared from the phone's gallery, for the car's screen. They stay where they are: the app may only read them while it is
 * asked to, so it keeps each video open instead of a copy. They are gone with the next ones, or when the app is stopped.
 */
internal object Gallery {
    private class Item(val id: String, val title: String, val type: String, val size: Long, val file: ParcelFileDescriptor?, val open: () -> InputStream, val art: () -> Bitmap?)

    @Volatile private var items = emptyList<Item>()
    private var count = 0

    operator fun get(id: String): Media? {
        val all = items
        val i = all.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return null
        return all[i].run { Media(title, "", type, size, all.getOrNull(i - 1)?.id, all.getOrNull(i + 1)?.id, open) }
    }

    /** A small picture of it, for the media card. Takes a moment. */
    fun art(id: String): Bitmap? = items.find { it.id == id }?.let { runCatching(it.art).getOrNull() }

    /** Takes [shared] in place of the ones before; the name of the first that could be opened, or null. Takes a moment. */
    fun take(ctx: Context, shared: List<Uri>): String? {
        val new = shared.mapNotNull { uri -> runCatching { item(ctx, uri) }.onFailure { Log.w("Autodroid", "shared file", it) }.getOrNull() }
        if (new.isEmpty()) return null
        val old = items
        items = new
        old.forEach { it.file?.close() }
        return new[0].id
    }

    private fun item(ctx: Context, uri: Uri): Item? {
        val files = ctx.contentResolver
        val type = files.getType(uri).orEmpty()
        val photo = type.startsWith("image/")
        if (!photo && !type.startsWith("video/")) return null
        val id = Links.gallery(++count % 10_000, photo)
        val title = files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty().substringBeforeLast('.')
        if (photo) {
            // The page can't show every kind a camera makes, and none of them needs to be larger than the car's screen. A GIF moves: as it is.
            val data = if (type == "image/gif") files.openInputStream(uri)!!.use { it.readBytes() } else ByteArrayOutputStream().also { picture(ctx, uri, 1920).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
            return Item(id, title, if (type == "image/gif") type else "image/jpeg", data.size.toLong(), null, data::inputStream) { ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(data))) }
        }
        val file = files.openFileDescriptor(uri, "r") ?: return null
        // A phone's .mov is an .mp4 by another name, which the page only knows as that.
        return Item(id, title, if (type == "video/quicktime") "video/mp4" else type, file.statSize, file, { Reader(file.fileDescriptor, file.statSize) }) {
            MediaMetadataRetriever().run { try { setDataSource(file.fileDescriptor); frameAtTime } finally { release() } }
        }
    }

    private fun picture(ctx: Context, uri: Uri, most: Int) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = most.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
    }

    /** An open file read from its start; several of these at once don't disturb each other. */
    private class Reader(private val file: FileDescriptor, private val size: Long) : InputStream() {
        private var at = 0L
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val n = runCatching { Os.pread(file, b, off, len, at) }.getOrElse { throw java.io.IOException(it) }
            at += n
            return if (n == 0) -1 else n
        }
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
        override fun skip(n: Long) = n.coerceIn(0, size - at).also { at += it }
        /** All that is left: the WebView takes this for the file's size, and refuses to read beyond it. */
        override fun available() = (size - at).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }
}
