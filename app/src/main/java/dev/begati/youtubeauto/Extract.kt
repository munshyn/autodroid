package dev.begati.youtubeauto

import java.net.HttpURLConnection
import java.net.URL
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

// Offline downloads: from NewPipe's stream lists to the two links to download, and why a video cannot be downloaded.

/** Video track: H.264 in mp4 (MediaMuxer and every car-phone decoder take it; YouTube's AV1 is mp4 too), tallest ≤ 720p. */
internal fun pickVideo(streams: List<VideoStream>) = streams.filter {
    it.format == MediaFormat.MPEG_4 && it.codec?.startsWith("avc") == true && it.height <= 720 &&
        it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
}.maxByOrNull { it.height }

/** Audio track: m4a (AAC, muxable into mp4) with the best bitrate, of the video's own audio (no dubs or descriptions). */
internal fun pickAudio(streams: List<AudioStream>) = streams.filter {
    it.format == MediaFormat.M4A && (it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL) &&
        it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
}.maxByOrNull { it.averageBitrate }

private class LiveStreamException : Exception("live stream")

/** The video and audio to download; throws for a live stream or when no mp4/m4a pair exists. */
internal fun streamsOf(info: StreamInfo): Pair<VideoStream, AudioStream> {
    if (info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM) throw LiveStreamException()
    val video = pickVideo(info.videoOnlyStreams)
    val audio = pickAudio(info.audioStreams)
    if (video == null || audio == null) throw ContentNotSupportedException("no mp4 up to 720p with m4a audio")
    return video to audio
}

// ponytail: a premiere not started yet comes as a plain ContentNotAvailableException and reads "removido";
// match its message if drivers hit it.
/** The reason after "Falhou:" for a video NewPipe cannot download (string resource). */
internal fun failureReason(e: Throwable) = when {
    e is LiveStreamException -> R.string.dl_reason_live
    e is PrivateContentException -> R.string.dl_reason_private
    // Plain "Video unavailable" or a terminated channel: the video is gone. Its subclasses are refusals.
    e.javaClass == ContentNotAvailableException::class.java || e is AccountTerminatedException -> R.string.dl_reason_removed
    // Age, country, paid, bot check, captcha: YouTube refuses it to this client.
    else -> R.string.dl_reason_refused
}

/** NewPipe's HTTP client on HttpURLConnection (no OkHttp in the app). */
internal object HttpDownloader : Downloader() {
    // NewPipe's own app sends this desktop Firefox; the requests that need another (Android client) set their own.
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

    override fun execute(request: Request): Response {
        val c = URL(request.url()).openConnection() as HttpURLConnection
        try {
            c.requestMethod = request.httpMethod()
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", UA)
            request.headers().forEach { (name, values) ->
                c.setRequestProperty(name, values.firstOrNull())
                values.drop(1).forEach { c.addRequestProperty(name, it) }
            }
            request.dataToSend()?.let { data -> c.doOutput = true; c.outputStream.use { it.write(data) } }
            val code = c.responseCode
            // YouTube answers 429 with a captcha page: NewPipe expects this exception for it.
            if (code == 429) throw ReCaptchaException("reCaptcha challenge requested", request.url())
            val body = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            return Response(code, c.responseMessage, c.headerFields.filterKeys { it != null }, body, c.url.toString())
        } finally {
            c.disconnect()
        }
    }
}

/** First page of YouTube's video search for [query] (spec phone-download, PD-04). Network: off the main thread. */
internal fun searchVideos(query: String): List<SearchResult> {
    org.schabi.newpipe.extractor.NewPipe.init(HttpDownloader)
    val search = org.schabi.newpipe.extractor.ServiceList.YouTube.getSearchExtractor(
        query, listOf(org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory.VIDEOS), "",
    )
    search.fetchPage()
    // NewPipe throws for a page with no videos: that is "Nenhum vídeo encontrado" (PD-09), not a failed search.
    val page = try { search.initialPage } catch (e: org.schabi.newpipe.extractor.search.SearchExtractor.NothingFoundException) { return emptyList() }
    return searchResults(page.items.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>())
}
