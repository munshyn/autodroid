package dev.begati.youtubeauto

import android.content.Context
import android.content.SharedPreferences

// Player quality names (YouTube's) -> label string ids. "medium" (360p) is the bandwidth-saving default.
internal val QUALITIES = linkedMapOf(
    // 144p isn't worth a slot. 1440p and 4K come last, labelled not recommended (spec quality-4k): while driving the
    // car host may cut the list after six, and losing those two there costs nothing.
    "auto" to R.string.quality_auto, "small" to R.string.quality_240, "medium" to R.string.quality_360,
    "large" to R.string.quality_480, "hd720" to R.string.quality_720, "hd1080" to R.string.quality_1080,
    "hd1440" to R.string.quality_1440, "hd2160" to R.string.quality_2160,
)

// Settings, shared by the car's SettingsScreen and the phone's menu. Stored values are the option keys;
// titles and option labels are string resource ids, resolved in the device's language.
internal class Choice(val key: String, val title: Int, val options: Map<String, Int>, val default: String)
internal class Flag(val key: String, val title: Int, val default: Boolean = true)

internal val QUALITY = Choice("quality", R.string.quality_title, QUALITIES, "medium")
internal val SPEED = Choice(
    "speed", R.string.speed_title,
    linkedMapOf(
        "0.75" to R.string.speed_075, "1" to R.string.speed_normal, "1.25" to R.string.speed_125,
        "1.5" to R.string.speed_150, "1.75" to R.string.speed_175, "2" to R.string.speed_200,
    ),
    "1",
)
internal val HOME_PAGE = Choice(
    "home", R.string.home_title,
    linkedMapOf(
        "https://m.youtube.com" to R.string.home_home,
        "https://m.youtube.com/feed/subscriptions" to R.string.subscriptions,
        "https://m.youtube.com/feed/history" to R.string.history,
        "https://m.youtube.com/feed/playlists" to R.string.playlists,
    ),
    "https://m.youtube.com",
)
internal val TEXT_ZOOM = Choice(
    "textZoom", R.string.text_size_title,
    linkedMapOf("100" to R.string.zoom_100, "115" to R.string.zoom_115, "130" to R.string.zoom_130, "150" to R.string.zoom_150),
    "130",
)
// Keys are the CSS object-fit values applied to the video on /watch.
internal val ASPECT = Choice(
    "aspect", R.string.aspect_title,
    linkedMapOf("contain" to R.string.aspect_fit, "cover" to R.string.aspect_fill, "fill" to R.string.aspect_stretch),
    "cover", // fills the car screen; the button switches it (and the switch is kept, see nextAspect)
)
// Google Maps beside the page (see MapPane): its colours, side and share of the screen's width in percent.
internal val MAP_LOOK = Choice(
    "mapLook", R.string.map_look, linkedMapOf("dark" to R.string.map_dark, "light" to R.string.map_light, "satellite" to R.string.map_satellite), "dark",
)
internal val MAP_SIDE = Choice("mapSide", R.string.map_side, linkedMapOf("left" to R.string.map_left, "right" to R.string.map_right), "left")
internal val MAP_SIZE = Choice(
    "mapSize", R.string.map_size, linkedMapOf("35" to R.string.map_small, "45" to R.string.map_medium, "60" to R.string.map_large), "45",
)
internal val CHOICES = listOf(QUALITY, SPEED, ASPECT, HOME_PAGE, TEXT_ZOOM, MAP_LOOK, MAP_SIDE, MAP_SIZE)
// Flags default to on (the behavior before they were settings), except captions and audio-only while moving.
internal val FLAGS = listOf(
    Flag("skipAds", R.string.flag_skip_ads),
    Flag("sponsorBlock", R.string.flag_sponsor_block),
    Flag("audioWhileMoving", R.string.flag_audio_while_moving, default = false),
    Flag("fullscreen", R.string.flag_fullscreen),
    Flag("autoplay", R.string.flag_autoplay), // YouTube's own switch is hidden in the car's fullscreen player
    Flag("background", R.string.flag_background),
    Flag("captions", R.string.flag_captions, default = false),
    Flag("navOverlay", R.string.flag_nav_overlay), // needs notification access, asked on the phone (see Prefs)
    Flag("resumeOnReconnect", R.string.flag_resume_on_reconnect, default = false), // spec reconnect-resume
    Flag("mapTraffic", R.string.map_traffic),
    Flag("lyricsLrclib", R.string.lyrics_lrclib, default = false), // off: only YouTube Music's own lyrics
    Flag("wifiOnly", R.string.flag_wifi_only, default = false), // spec phone-download; phone only, not in CAR_SETTINGS
)

// Car settings (setting key, icon), in order: only what a driver changes while watching; the rest is on the phone.
internal val CAR_SETTINGS = listOf(
    QUALITY.key to R.drawable.ic_high_quality,
    SPEED.key to R.drawable.ic_speed,
    ASPECT.key to R.drawable.ic_aspect_ratio,
    "captions" to R.drawable.ic_closed_caption,
    "navOverlay" to R.drawable.ic_navigation,
    "resumeOnReconnect" to R.drawable.ic_history,
)

// Phone settings layout: group title -> setting keys, in order. Keys are those of CHOICES and FLAGS, unchanged.
internal val PHONE_GROUPS = listOf(
    R.string.group_playback to listOf("quality", "speed", "aspect", "captions", "fullscreen", "autoplay"),
    R.string.group_ads to listOf("skipAds", "sponsorBlock"),
    R.string.group_car to listOf("audioWhileMoving", "background", "navOverlay", "home", "resumeOnReconnect", "textZoom"),
    R.string.group_downloads to listOf("wifiOnly"),
    R.string.group_map to listOf("mapLook", "mapSide", "mapSize", "mapTraffic"),
    R.string.youtube_music to listOf("lyricsLrclib"),
)
// Phone settings row icon per setting key.
internal val SETTING_ICONS = mapOf(
    "quality" to R.drawable.ic_high_quality, "speed" to R.drawable.ic_speed, "aspect" to R.drawable.ic_aspect_ratio,
    "captions" to R.drawable.ic_closed_caption, "fullscreen" to R.drawable.ic_fullscreen, "autoplay" to R.drawable.ic_skip_next, "skipAds" to R.drawable.ic_block,
    "sponsorBlock" to R.drawable.ic_fast_forward, "audioWhileMoving" to R.drawable.ic_headphones,
    "background" to R.drawable.ic_picture_in_picture_alt, "home" to R.drawable.ic_home, "textZoom" to R.drawable.ic_format_size,
    "navOverlay" to R.drawable.ic_navigation, "resumeOnReconnect" to R.drawable.ic_history,
    "wifiOnly" to R.drawable.ic_download, "mapLook" to R.drawable.ic_map, "mapSide" to R.drawable.ic_picture_in_picture_alt,
    "mapSize" to R.drawable.ic_aspect_ratio, "mapTraffic" to R.drawable.ic_navigation, "lyricsLrclib" to R.drawable.ic_lyrics,
)
// Summary shown under each phone switch: what it does, in the driver's words.
internal val SWITCH_SUMMARIES = mapOf(
    "skipAds" to R.string.summary_skip_ads, "sponsorBlock" to R.string.summary_sponsor_block,
    "audioWhileMoving" to R.string.summary_audio_while_moving, "fullscreen" to R.string.summary_fullscreen,
    "autoplay" to R.string.summary_autoplay,
    "background" to R.string.summary_background, "captions" to R.string.summary_captions,
    "navOverlay" to R.string.summary_nav_overlay, "resumeOnReconnect" to R.string.summary_resume_on_reconnect,
    "wifiOnly" to R.string.summary_wifi_only, "mapTraffic" to R.string.map_traffic_summary,
    "lyricsLrclib" to R.string.lyrics_lrclib_summary,
)

// Label of option [key] of [c], in the device's language.
internal fun Context.label(c: Choice, key: String) = getString(c.options.getValue(key))

// Not "settings": Autodroid 1.x saved "background" there as text, and reading it as a switch would crash.
internal const val PREFS_FILE = "youtube"
internal fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
internal fun choice(prefs: SharedPreferences, c: Choice) = prefs.getString(c.key, null)?.takeIf { it in c.options } ?: c.default
internal fun setChoice(prefs: SharedPreferences, c: Choice, v: String) {
    if (v in c.options) prefs.edit().putString(c.key, v).apply()
}
internal fun flag(prefs: SharedPreferences, key: String) =
    prefs.getBoolean(key, FLAGS.find { it.key == key }?.default ?: true)
internal fun setFlag(prefs: SharedPreferences, key: String, on: Boolean) = prefs.edit().putBoolean(key, on).apply()

// Aspect button (phone remote): saves the next mode in ASPECT's order (Ajustar -> Preencher -> Esticar -> Ajustar)
// as the default, so the pick stays for every video and run.
internal fun nextAspect(prefs: SharedPreferences): String {
    val keys = ASPECT.options.keys.toList()
    return keys[(keys.indexOf(choice(prefs, ASPECT)) + 1) % keys.size].also { setChoice(prefs, ASPECT, it) }
}

// Car home menu (url, title string id, icon): the pages YouTube's hidden tab bar led to. Playlists is its own feed
// (the library page is YouTube's "You" page, profile and history first).
internal val HOME_MENU = listOf(
    Triple("https://m.youtube.com", R.string.home_home, R.drawable.ic_home),
    Triple("https://m.youtube.com/feed/subscriptions", R.string.subscriptions, R.drawable.ic_subscriptions),
    Triple("https://m.youtube.com/feed/history", R.string.history, R.drawable.ic_history),
    Triple("https://m.youtube.com/feed/playlists", R.string.playlists, R.drawable.ic_video_library),
)

// The car's "Ir para" menu: "Baixados" first (the car's list of downloads, not a page; no scroll to reach it), then
// the pages above.
internal val GO_TO_MENU = listOf(
    Triple(MUSIC_HOME, R.string.youtube_music, R.drawable.ic_headphones), Triple(DOWNLOADS_MENU, R.string.dl_title, R.drawable.ic_download),
) + HOME_MENU

// Car settings' top row "Baixar este vídeo": only while a YouTube video is open (not a download's own page) (DL-24, DL-27).
internal fun downloadRowShown(url: String) = videoIdFromUrl(url) != null && !isOfflineUrl(url)

// Page the car screen opens on: the last one shown in this process, else the chosen home page.
internal fun startUrl(prefs: SharedPreferences, lastPage: String) = lastPage.ifEmpty { choice(prefs, HOME_PAGE) }

// Home button label (string id): the chosen home page's name (Home / Subscriptions / History).
internal fun homeLabel(prefs: SharedPreferences) = HOME_PAGE.options.getValue(choice(prefs, HOME_PAGE))

internal fun choice(ctx: Context, c: Choice) = choice(prefs(ctx), c)
internal fun setChoice(ctx: Context, c: Choice, v: String) = setChoice(prefs(ctx), c, v)
internal fun flag(ctx: Context, key: String) = flag(prefs(ctx), key)
internal fun setFlag(ctx: Context, key: String, on: Boolean) = setFlag(prefs(ctx), key, on)
