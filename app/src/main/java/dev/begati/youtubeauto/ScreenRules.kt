package dev.begati.youtubeauto

// Car's Tocar/Pausar: only with a video to control - a video page (playing or paused) or one playing elsewhere (miniplayer).
internal fun playToggleShown(url: String, playing: Boolean) = playing || videoIdFromUrl(url) != null || isMusicUrl(url)

/**
 * The car's side strip (spec prev-next): on a video, previous, next (only when YouTube has one), the playlist's videos
 * (only inside a list, spec playlist-button) and settings; elsewhere Go to and settings (spec critique-fixes).
 * The host allows four.
 */
internal fun mapStrip(onWatch: Boolean, hasNext: Boolean, inList: Boolean, music: Boolean = false) = when {
    music -> listOf("goto", "lyrics", "map", "settings")
    !onWatch -> listOf("goto", "map", "settings")
    // The map takes the playlist's place when there is a next video too: the car settings also open the playlist.
    else -> listOfNotNull("previous", "next".takeIf { hasNext }, "playlist".takeIf { inList && !hasNext }, "map", "settings")
}

// Whether the side strip built for a video page ([watch]) inside a list ([inList]) no longer fits [url] (PLB-04).
internal fun stripStale(url: String, watch: Boolean, inList: Boolean) =
    isWatchUrl(url) != watch || playlistRowShown(url) != inList

// The car's strips stay up while a video is stopped (spec video-title); the flag needs Car API 4.
internal fun stripsPinned(onWatch: Boolean, playing: Boolean, carApi: Int) = onWatch && !playing && carApi >= 4

// Android Auto's redesign (18.3, issues #19/#20), from the [widest] visible area: its app bar floats over the surface,
// at the bottom (96 of 480 on the DHU 800x480) or, on wide screens, on the left: 180 of 1280 on the DHU 1280x720 with
// the app's strips beside it, 96 in the split beside the media card. The old host leaves its margin (12 of 400) and, on
// wide screens, only its strips column on the left (100 of 1190), below w/9 and with no card on the right
// (spec regression-sweep). Deeper insets are a media card.
internal fun redesign(w: Int, h: Int, widest: List<Int>?): Boolean {
    val (l, _, r, b) = widest ?: return false
    return h - b in h / 10 + 1..h / 3 || l in w / 9 + 1..w / 4 || l in w / 20 + 1..w / 4 && w - r > w / 4
}

// The car's strips are up when the visible area shrinks into the stable one, the part they never cover (spec
// title-with-strips), and is smaller than the [widest] area this surface had (spec strips-stuck): a car that never
// resends a wider area when the strips hide (issue #17) would otherwise read as strips up for good. On the DHU 800x400:
// idle [12,12,788,388], strips and stable [12,88,712,388]. A media card beside the app shrinks the page too, and reads
// as no strips.
internal fun stripsShown(w: Int, h: Int, area: List<Int>?, stable: List<Int>?, widest: List<Int>?): Boolean {
    if (area == null || stable == null || widest == null || webViewBounds(w, h, area) != listOf(0, 0, w, h)) return false
    val (l, t, r, b) = area
    val (sl, st, sr, sb) = stable
    return l >= sl && t >= st && r <= sr && b <= sb && span(area) < span(widest)
}

// The host shows the strips: the visible area sits inside the stable one, the part they never cover.
internal fun insideStable(area: List<Int>?, stable: List<Int>?): Boolean {
    if (area == null || stable == null) return false
    return area[0] >= stable[0] && area[1] >= stable[1] && area[2] <= stable[2] && area[3] <= stable[3]
}

// On the redesign, whether the host hid the strips: the visible area then claims the band above the stable one, where
// the strips sit (DHU 800x480: top 8 against 84; 1280x720 split: 8 against 88; 1920x1080 split: 12 against 132). Strips
// the host keeps up beside its vertical bar (wide screens, full screen) leave both tops equal, so they read as shown
// and taps there keep acting on the page (spec aa-redesign). Measured on the DHU; no state, so a new layout can't
// carry an old answer.
internal fun stripsHidden(area: List<Int>?, stable: List<Int>?) = area != null && stable != null && area[1] < stable[1]

// The area the page is laid out from: on the redesign, while the strips show, the last area without them ([idle]), so
// they float over the page instead of moving it (DHU 1280x720 split: [96,88,784,712] keeps [96,8,860,712]). Only an
// [idle] that holds the area counts: one left from another layout (full screen before the split) would cover a card.
internal fun pageArea(redesign: Boolean, area: List<Int>?, stable: List<Int>?, idle: List<Int>?) =
    if (redesign && idle != null && insideStable(area, stable) && insideStable(area, idle)) idle else area

// On the redesign, whether the strips are on screen, for the title and the progress bar. Not while the area claims
// their band ([stripsHidden]). An area equal to the stable one shows them if it is the [widest] one too and reaches
// the bottom, within h/10 (paused at 720p the host pins the strips beside the area: area = stable = [180,8,1272,712];
// not the 800x480 split, [8,20,476,372], when it is the first area of the surface), or if the stable area leaves their band
// at the top, more than h/20 below the widest area's top (DHU 800x480: 84 against 8). The 800x480 split with the media
// card leaves none (area = stable = [8,20,476,372]) and the host draws no strips there. Otherwise they are up: the
// column the host keeps beside its vertical bar on wide screens (spec regression-sweep).
internal fun stripsShownOnRedesign(area: List<Int>?, stable: List<Int>?, widest: List<Int>?, h: Int): Boolean {
    if (area == null || stable == null || stripsHidden(area, stable)) return area == null || stable == null
    return area != stable || widest == null || area == widest && h - area[3] < h / 10 || stable[1] - widest[1] > h / 20
}

// Whether a page laid out beside a media card ([now] other than [noCard]) is confirmed by a template refresh (see
// YoutubeScreen.onVisibleAreaChanged: back to full screen the host repeats the stale split area). On Android Auto's
// redesign only when the card just came ([before] without it): there a refresh also brings the strips back, so
// confirming every area would show them again each time they hide beside the card (spec regression-sweep).
internal fun confirmCard(redesign: Boolean, before: List<Int>?, now: List<Int>, noCard: List<Int>) =
    now != noCard && (!redesign || before == noCard)

// On the redesign with its bar at the bottom, the title also follows the host's own rhythm: up for [STRIPS_MS] after a
// new template, a tap or an area that brings the strips back, and while they are pinned for a stopped video. A car
// that hides the strips but resends no area (issue #21, Fiat Fastback) would otherwise keep the title up for good; on
// the DHU the areas hide it with the strips first. Wide screens keep the strips up beside their vertical bar.
internal fun stripsKept(shown: Boolean, bottomBar: Boolean, pinned: Boolean, recent: Boolean) =
    shown && (!bottomBar || pinned || recent)

// The redesign's bar floats at the bottom (DHU 800x480: 96 of 480), as in redesign.
internal fun bottomBar(h: Int, widest: List<Int>?) = widest != null && h - widest[3] in h / 10 + 1..h / 3

// Collapsed controls (issue #21, Caoa Changan UNI-T 1785x1050, patch by @dgois100): a host that keeps the strips up
// for good beside its vertical bar never moves the visible area (~4 min of video in the car). There a playing video
// untouched for COLLAPSE_AFTER_MS hands the host a single pause instead. Hosts that hide the strips move the area
// (DHU, at the first show or hide), and the bottom bar's host hides them by itself (Fastback, see stripsKept).
internal fun collapses(playing: Boolean, onWatch: Boolean, bottomBar: Boolean, areaMoved: Boolean) =
    playing && onWatch && !bottomBar && !areaMoved

// What the page hears as strips up on such a silent host: the whole set is there unless collapsed, and while pinned.
internal fun stripsOnSilent(collapsed: Boolean, pinned: Boolean) = !collapsed || pinned

// A playing video untouched this long collapses the car's buttons to a single pause (see collapses).
internal const val COLLAPSE_AFTER_MS = 8_000L

// How long the host keeps the strips up after a template or a tap (~10 s on the DHU).
// ponytail: fixed guess of the host's timeout; measure on a car if the title hides before or after its strips
internal const val STRIPS_MS = 10_000L

// What the page hears as strips up, for the title and the progress bar: on the redesign, not hidden; elsewhere the areas.
internal fun stripsOn(redesign: Boolean, hidden: Boolean, byArea: Boolean) = if (redesign) !hidden else byArea

// The widest visible area so far (by px²), for stripsShown; null again when the surface goes (see teardown).
internal fun widerArea(widest: List<Int>?, area: List<Int>?) =
    if (area == null || widest != null && span(widest) >= span(area)) widest else area

private fun span(a: List<Int>) = (a[2] - a[0]).toLong() * (a[3] - a[1])

// What the page hears as strips up: the areas say so, or, on a car whose areas never once said so this surface (#17),
// the strips are pinned for a stopped video and the page fills the screen. A car whose areas work (the DHU) keeps
// following them, also when it lets pinned strips hide.
internal fun stripsUp(byArea: Boolean, pinned: Boolean, areaEverUp: Boolean, fills: Boolean) =
    byArea || pinned && !areaEverUp && fills

// Tells the page whether the car's strips are up, for the video title (yta-strips on <html>).
internal fun stripsJs(shown: Boolean) = "document.documentElement.classList.toggle('yta-strips',$shown)"

/**
 * Script for previous, from the car's side strip and from the steering wheel / media card alike: the previous video
 * in YouTube's queue when there is one, else the start of the current video.
 */
internal fun previousJs(hasPrevious: Boolean) = if (hasPrevious) JS_PREVIOUS else JS_RESTART

/**
 * Whether a video that [ended] (for [endedForMs]) should start the countdown back to the start page (spec video-end):
 * with autoplay off ([autonav] false) nothing comes next, so at once; on or unknown, only if YouTube opened nothing in
 * 10 s.
 */
internal fun endCountdownDue(ended: Boolean, autonav: Boolean?, endedForMs: Long) =
    ended && (autonav == false || endedForMs >= 10_000)

/**
 * Whether the car starts the next video itself as a video [ended] on page [url] (spec next-video): only outside a
 * playlist (YouTube already moves a playlist on at once), with autoplay ([autonav]) known to be on (YouTube would wait
 * about 10 s), once per end ([sent] is whether it already did), and only when the player's own video ([playerVideo])
 * is the URL's: during an ad the player holds the ad, whose end is not the video's.
 */
internal fun earlyNextDue(ended: Boolean, autonav: Boolean?, url: String, sent: Boolean, playerVideo: String) =
    ended && autonav == true && !sent && !Regex("[?&]list=").containsMatchIn(url) && playerVideo == videoIdFromUrl(url)

internal const val GESTURE_HINT_SESSIONS = 3

/**
 * YouTube's PREF cookie value with autoplay set to [on] (spec autoplay-setting): m.youtube.com keeps its autoplay switch
 * in the hex flags `f5`, bit 0x10000 meaning off (20000 on, 30000 off). Other prefs and bits stay; a missing or broken
 * `f5` starts from 20000.
 */
internal fun prefWithAutoplay(pref: String?, on: Boolean): String {
    val parts = pref.orEmpty().split('&').filter { it.isNotEmpty() }
    val f5 = parts.firstOrNull { it.startsWith("f5=") }?.substring(3)?.toLongOrNull(16) ?: 0x20000L
    val next = if (on) f5 and 0x10000L.inv() else f5 or 0x10000L
    return (parts.filterNot { it.startsWith("f5=") } + "f5=${next.toString(16)}").joinToString("&")
}

/**
 * Autoplay state at a video's end (spec autoplay-setting): the phone [setting]. The cookie hands it to YouTube before
 * the load and the page flips YouTube's switch to it, so a [reported] switch state is either the same or stale (the
 * page keeps the last one it saw across videos).
 */
@Suppress("UNUSED_PARAMETER")
internal fun autonavState(reported: Int, setting: Boolean) = setting
