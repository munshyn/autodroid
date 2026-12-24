package dev.begati.youtubeauto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

/** DL-04, DL-09 (spec offline-download). */
class ExtractTest {
    // A video-only stream as YouTube's extractor builds it: the itag, with codec and height from the player response.
    private fun video(itag: Int, format: MediaFormat, codec: String, height: Int): VideoStream {
        val item = ItagItem(ItagItem.getItag(itag)).apply { this.codec = codec; this.height = height }
        return VideoStream.Builder().setId("$itag").setContent("https://v/$itag", true).setMediaFormat(format)
            .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP).setIsVideoOnly(true).setResolution("${height}p")
            .setItagItem(item).build()
    }

    private fun audio(id: String, format: MediaFormat, kbps: Int, track: AudioTrackType? = null) =
        AudioStream.Builder().setId(id).setContent("https://a/$id", true).setMediaFormat(format)
            .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP).setAverageBitrate(kbps).setAudioTrackType(track).build()

    @Test
    fun `DL-04 picks the tallest mp4 up to 720p and the best m4a audio`() {
        val avc480 = video(135, MediaFormat.MPEG_4, "avc1.4d401e", 480)
        val avc720 = video(136, MediaFormat.MPEG_4, "avc1.4d401f", 720)
        val avc1080 = video(137, MediaFormat.MPEG_4, "avc1.640028", 1080)
        val vp9720 = video(247, MediaFormat.WEBM, "vp9", 720)
        val av1720 = video(398, MediaFormat.MPEG_4, "av01.0.05M.08", 720)
        assertEquals(avc720, pickVideo(listOf(avc480, avc1080, vp9720, avc720, av1720)))
        // No H.264 at 720p: the tallest H.264 below it, never VP9 or AV1.
        assertEquals(avc480, pickVideo(listOf(avc480, avc1080, vp9720, av1720)))

        val m4a128 = audio("140", MediaFormat.M4A, 128, AudioTrackType.ORIGINAL)
        val m4a48 = audio("139", MediaFormat.M4A, 48, AudioTrackType.ORIGINAL)
        val opus160 = audio("251", MediaFormat.WEBMA_OPUS, 160, AudioTrackType.ORIGINAL)
        val dubbed256 = audio("141-dub", MediaFormat.M4A, 256, AudioTrackType.DUBBED)
        assertEquals(m4a128, pickAudio(listOf(m4a48, opus160, dubbed256, m4a128)))
        // A video with a single, untyped track.
        val plain = audio("140", MediaFormat.M4A, 128)
        assertEquals(plain, pickAudio(listOf(plain, opus160)))
    }

    @Test
    fun `DL-09 a video that cannot be downloaded fails with its reason`() {
        val live = StreamInfo(0, "https://www.youtube.com/watch?v=aaaaaaaaaaa", "", StreamType.LIVE_STREAM, "aaaaaaaaaaa", "Live", 0)
        assertEquals("ao vivo", pt(failureReason(assertThrows(Exception::class.java) { streamsOf(live) })))
        assertEquals("privado", pt(failureReason(PrivateContentException("This video is private"))))
        assertEquals("removido", pt(failureReason(ContentNotAvailableException("Video unavailable"))))
        assertEquals("recusado pelo YouTube", pt(failureReason(AgeRestrictedContentException("age"))))
        assertEquals("recusado pelo YouTube", pt(failureReason(SignInConfirmNotBotException("bot"))))
        // A normal video without an mp4 up to 720p cannot be muxed either.
        val webmOnly = StreamInfo(0, "https://www.youtube.com/watch?v=bbbbbbbbbbb", "", StreamType.VIDEO_STREAM, "bbbbbbbbbbb", "Webm", 0)
            .apply { videoOnlyStreams = listOf(video(247, MediaFormat.WEBM, "vp9", 720)) }
        assertEquals("recusado pelo YouTube", pt(failureReason(assertThrows(Exception::class.java) { streamsOf(webmOnly) })))
    }
}
