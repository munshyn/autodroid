package dev.begati.youtubeauto

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Offline downloads: the video-only and audio-only streams into one .mp4, without re-encoding. Written to
 * `<out>.part` and renamed at the end, so a half-written file never has the name the lists look for (DL-11).
 * Samples go in time order across both tracks, so the file is interleaved and a seek reads from one place.
 */
internal fun mux(video: File, audio: File, out: File) {
    val part = File(out.path + ".part")
    part.delete()
    val inputs = listOf(video, audio).map { f -> MediaExtractor().apply { setDataSource(f.path); selectTrack(0) } }
    val muxer = MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        val tracks = inputs.map { muxer.addTrack(it.getTrackFormat(0)) }
        muxer.start()
        val buf = ByteBuffer.allocate(4 shl 20)
        val info = MediaCodec.BufferInfo()
        while (true) {
            // The input whose next sample comes first; sampleTime is -1 once an input is done.
            val i = inputs.indices.filter { inputs[it].sampleTime >= 0 }.minByOrNull { inputs[it].sampleTime } ?: break
            val ex = inputs[i]
            val size = ex.readSampleData(buf, 0)
            if (size < 0) break
            val key = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            info.set(0, size, ex.sampleTime, key)
            muxer.writeSampleData(tracks[i], buf, info)
            ex.advance()
        }
        muxer.stop()
    } finally {
        muxer.release()
        inputs.forEach { it.release() }
    }
    if (!part.renameTo(out)) throw java.io.IOException("rename ${part.name}")
}
