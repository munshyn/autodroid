package dev.begati.youtubeauto

import org.junit.Assert.assertTrue
import org.junit.Test

// Spec newtube-picks, P4: YouTube's progress bar and time row are on screen exactly while the car's strips are
// (yta-strips on <html>, spec title-with-strips), on a fullscreen video, whatever YouTube's own controls do.
class ProgressWithStripsTest {
    private val bottomRow = "#player-container-id .ytPlayerProgressBarHost,#player-container-id player-time-display"

    private fun rule(scope: String, visibility: String) =
        bottomRow.split(',').joinToString(",") { "$scope $it" } + "{visibility:$visibility!important}"

    @Test
    fun `NTP-08 the bottom row shows with the car strips`() {
        assertTrue(PAGE_JS.contains(rule("html.yta-watch.yta-strips", "visible")))
    }

    @Test
    fun `NTP-09 without the car strips the bottom row stays hidden`() {
        assertTrue(PAGE_JS.contains(rule("html.yta-watch:not(.yta-strips)", "hidden")))
    }
}
