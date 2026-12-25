package com.husny.autodroid

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

// Getting a video from YouTube: NewPipeExtractor finds its streams, the rest of this file downloads and joins them.

/** A plain connection with the time limits every request of the app has. */
internal fun connect(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 15_000
    readTimeout = 30_000
}

internal class Live : Exception("live")

private val LIVE = setOf(StreamType.LIVE_STREAM, StreamType.AUDIO_LIVE_STREAM)

internal object YouTube {
    // NewPipe asks for pages through this; it sets the headers it cares about over ours.
    private object Web : Downloader() {
        override fun execute(ask: Request): Response {
            val http = connect(ask.url())
            http.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0")
            http.requestMethod = ask.httpMethod()
            for ((name, values) in ask.headers()) {
                http.setRequestProperty(name, null)
                values.forEach { http.addRequestProperty(name, it) }
            }
            ask.dataToSend()?.let { http.doOutput = true; http.outputStream.use { out -> out.write(it) } }
            try {
                val code = http.responseCode
                if (code == 429) throw ReCaptchaException("Too many requests", ask.url())
                val text = (if (code < 400) http.inputStream else http.errorStream)?.use { it.readBytes().decodeToString() }
                return Response(code, http.responseMessage, http.headerFields.filterKeys { it != null }, text.orEmpty(), http.url.toString())
            } finally {
                http.disconnect()
            }
        }
    }

    private val service by lazy { NewPipe.init(Web); ServiceList.YouTube }

    fun info(id: String): StreamInfo = StreamInfo.getInfo(service, "https://www.youtube.com/watch?v=$id")

    /** The first page of videos for [words], without what can't be downloaded now. */
    fun search(words: String): List<Found> {
        val pages = service.getSearchExtractor(words, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")
        pages.fetchPage()
        return try {
            found(pages.initialPage.items.filterIsInstance<StreamInfoItem>())
        } catch (_: SearchExtractor.NothingFoundException) {
            emptyList()
        }
    }
}

/** A video in the phone's search. */
internal data class Found(val id: String, val title: String, val channel: String, val seconds: Long, val picture: String?)

internal fun found(items: List<StreamInfoItem>): List<Found> = items
    .filter { it.streamType !in LIVE && it.contentAvailability != ContentAvailability.UPCOMING }
    .mapNotNull { v ->
        // The smallest picture that fills a row, else the largest there is.
        val pictures = v.thumbnails.sortedBy { it.width }
        val picture = pictures.find { it.width >= 320 } ?: pictures.lastOrNull()
        Links.video(v.url)?.let { Found(it, v.name.orEmpty(), v.uploaderName.orEmpty(), v.duration, picture?.url) }
    }

/** The picture and the sound to download, both as files that go into one .mp4 as they are. */
internal class Tracks(val video: VideoStream, val audio: AudioStream) {
    companion object {
        private fun Stream.plain(kind: MediaFormat) = format == kind && deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP

        /** H.264, which every phone and car decodes, no larger than the 720 lines a car screen shows. */
        fun video(all: List<VideoStream>) = all
            .filter { it.plain(MediaFormat.MPEG_4) && it.codec.orEmpty().startsWith("avc") && it.height <= 720 }.maxByOrNull { it.height }

        /** The best sound in the video's own language. */
        fun audio(all: List<AudioStream>) = all
            .filter { it.plain(MediaFormat.M4A) && (it.audioTrackType ?: AudioTrackType.ORIGINAL) == AudioTrackType.ORIGINAL }.maxByOrNull { it.averageBitrate }

        fun of(info: StreamInfo): Tracks {
            if (info.streamType in LIVE) throw Live()
            return Tracks(
                video(info.videoOnlyStreams) ?: throw ContentNotSupportedException("no H.264 up to 720p"),
                audio(info.audioStreams) ?: throw ContentNotSupportedException("no m4a"),
            )
        }
    }
}

/** YouTube's answer for a link that is too old. */
internal class Expired : IOException("the link expired")
internal class Refused(val code: Int) : IOException("HTTP $code")
internal class DiskFull(cause: Throwable? = null) : IOException("no space left", cause)

private fun Throwable.causes() = generateSequence(this) { it.cause }

internal fun isDiskFull(e: Throwable) = e.causes().any { it is DiskFull || it.message.orEmpty().let { m -> "ENOSPC" in m || "No space left" in m } }

/** Whether the network is to blame, and it is worth going on later. */
internal fun isNetwork(e: Throwable) = when {
    e is Expired || isDiskFull(e) -> false
    e is Refused -> e.code >= 500 || e.code < 400
    else -> e is IOException || e.cause is IOException
}

/** Why a video can't be downloaded (a text). */
internal fun problem(e: Throwable) = when {
    isDiskFull(e) -> R.string.why_space
    e is Live -> R.string.why_live
    e is PrivateContentException -> R.string.why_private
    // The bare exception is a video that is gone; the ones made from it are refusals (age, country, payment).
    e is AccountTerminatedException || e::class == ContentNotAvailableException::class -> R.string.why_removed
    else -> R.string.why_refused
}

/** How much to ask for at once: YouTube slows down or cuts longer answers. */
internal const val PIECE = 10_000_000L

/**
 * Downloads [url] into [to], going on after the bytes that are there. [step] runs before each piece and as data comes, with the bytes there and
 * in all (0: not known yet); what it throws stops the download.
 */
internal fun download(url: String, to: File, step: (Long, Long) -> Unit) {
    var have = to.length()
    var all = 0L
    val buffer = ByteArray(128 * 1024)
    while (all == 0L || have < all) {
        step(have, all)
        val http = connect(url)
        try {
            val until = have + PIECE - 1
            http.setRequestProperty("Range", "bytes=$have-${if (all > 0) minOf(until, all - 1) else until}")
            when (val code = http.responseCode) {
                HttpURLConnection.HTTP_PARTIAL -> all = http.getHeaderField("Content-Range").orEmpty().substringAfter('/', "").toLongOrNull() ?: throw IOException("no size")
                416 -> return // nothing after what is there
                HttpURLConnection.HTTP_FORBIDDEN -> throw Expired()
                else -> throw Refused(code)
            }
            http.inputStream.use { from ->
                FileOutputStream(to, true).use { out ->
                    while (true) {
                        val n = from.read(buffer).takeIf { it >= 0 } ?: break
                        out.write(buffer, 0, n)
                        have += n
                        step(have, all)
                    }
                }
            }
        } finally {
            http.disconnect()
        }
    }
}

/** MediaMuxer doesn't say that the disk is full: with next to nothing [free] that is what happened. */
internal fun joinProblem(e: Exception, free: Long) = if (free < 16_000_000) DiskFull(e) else e

/** Puts [video] and [audio] into [to] without touching the data. The file gets its name when it is complete. */
internal fun join(video: File, audio: File, to: File) {
    class Input(file: File) {
        val reader = MediaExtractor().apply { setDataSource(file.path); selectTrack(0) }
        var track = 0
        val time get() = reader.sampleTime // -1 at the end
    }
    val part = File("${to.path}.part")
    val inputs = listOf(Input(video), Input(audio))
    val writer = MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        inputs.forEach { it.track = writer.addTrack(it.reader.getTrackFormat(0)) }
        writer.start()
        val data = ByteBuffer.allocateDirect(4 * 1024 * 1024)
        val about = MediaCodec.BufferInfo()
        // Always the earlier of the two, so picture and sound of a moment lie side by side.
        while (true) {
            val from = inputs.filter { it.time >= 0 }.minByOrNull { it.time } ?: break
            about.set(0, from.reader.readSampleData(data, 0), from.time, from.reader.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC)
            if (about.size < 0) break
            writer.writeSampleData(from.track, data, about)
            from.reader.advance()
        }
        writer.stop()
    } finally {
        writer.release()
        inputs.forEach { it.reader.release() }
    }
    if (!part.renameTo(to)) throw IOException("could not name ${to.name}")
}
