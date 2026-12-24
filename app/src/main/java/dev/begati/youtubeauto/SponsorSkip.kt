package dev.begati.youtubeauto

import java.net.URL
import java.util.concurrent.Executor
import kotlin.concurrent.thread

/**
 * SponsorBlock: fetches a new video's segments once, then jumps each one as playback enters it ([onSkip] gets the
 * segment's end, in seconds). A seek back into a segment already jumped plays it.
 */
internal class SponsorSkip(private val main: Executor, private val onSkip: (Double) -> Unit) {
    // Segments of video [id], and those already jumped.
    private var id = ""
    private var segments: List<Pair<Double, Double>> = emptyList()
    private val skipped = mutableSetOf<Pair<Double, Double>>()

    /** The URL's video [videoId] is at [seconds]. */
    fun onTime(videoId: String, seconds: Int) {
        if (videoId != id) {
            id = videoId
            segments = emptyList()
            skipped.clear()
            thread {
                // 404 means no segments for that prefix: the same empty list as a failure.
                val segs = runCatching {
                    parseSegments(URL(sponsorUrl(videoId)).openStream().bufferedReader().use { it.readText() }, videoId)
                }.getOrDefault(emptyList())
                main.execute { if (id == videoId) segments = segs }
            }
            return
        }
        val seg = segmentAt(segments, seconds) ?: return
        if (!skipped.add(seg)) return
        onSkip(seg.second)
    }
}
