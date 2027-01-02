package com.husny.autodroid

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** A setting with a few values: [values] as they are stored (YouTube's own names for them where it has any), and what [say] calls each. */
internal class Choice(val key: String, val title: Int, val default: String, val values: List<String>, private val say: (Context, String) -> String) {
    constructor(key: String, title: Int, default: String, names: Map<String, Int>) : this(key, title, default, names.keys.toList(), { ctx, v -> ctx.getString(names.getValue(v)) })

    fun name(ctx: Context, value: String) = say(ctx, value)
    fun names(ctx: Context) = values.map { say(ctx, it) }
}

/** A setting that is on or off. */
internal class Switch(val key: String, val title: Int, val about: Int, val default: Boolean = true)

/** The user's settings, the same for the phone and the car. The names in the file never change: phones have them stored. */
internal object Settings {
    val QUALITY = Choice("quality", R.string.quality, "medium", listOf("auto", "small", "medium", "large", "hd720", "hd1080", "hd1440", "hd2160")) { ctx, v ->
        when (v) {
            "auto" -> ctx.getString(R.string.quality_auto)
            "small" -> "240p"
            "medium" -> "360p"
            "large" -> "480p"
            // More than a car screen shows, and heavy on the phone; last, where a car that shortens its lists cuts first.
            "hd1440", "hd2160" -> ctx.getString(R.string.quality_heavy, v.drop(2) + "p")
            else -> v.drop(2) + "p"
        }
    }
    val SPEED = Choice("speed", R.string.speed, "1", listOf("0.75", "1", "1.25", "1.5", "1.75", "2")) { ctx, v ->
        if (v == "1") ctx.getString(R.string.speed_normal) else java.text.NumberFormat.getInstance().format(v.toDouble()) + "x"
    }
    val ASPECT = Choice("aspect", R.string.aspect, "cover", linkedMapOf("contain" to R.string.aspect_fit, "cover" to R.string.aspect_fill, "fill" to R.string.aspect_stretch))
    val HOME = Choice("home", R.string.start_page, Links.YOUTUBE, linkedMapOf(
        Links.YOUTUBE to R.string.home, "${Links.YOUTUBE}/feed/subscriptions" to R.string.subscriptions,
        "${Links.YOUTUBE}/feed/history" to R.string.history, "${Links.YOUTUBE}/feed/playlists" to R.string.playlists,
    ))
    val TEXT = Choice("textZoom", R.string.text_size, "130", listOf("100", "115", "130", "150")) { _, v -> "$v%" }
    val SONGS = Choice("songs", R.string.songs_as, "song", linkedMapOf("song" to R.string.songs_song, "video" to R.string.songs_video))
    val MUSIC_HOME = Choice("musicHome", R.string.start_page, Links.MUSIC, linkedMapOf(
        Links.MUSIC to R.string.home, "${Links.MUSIC}explore" to R.string.explore, "${Links.MUSIC}library" to R.string.library,
    ))
    val CHOICES = listOf(QUALITY, SPEED, ASPECT, HOME, TEXT, SONGS, MUSIC_HOME)

    val SWITCHES = listOf(
        Switch("skipAds", R.string.block_ads, R.string.block_ads_about),
        Switch("sponsorBlock", R.string.sponsors, R.string.sponsors_about),
        Switch("audioWhileMoving", R.string.moving, R.string.moving_about, default = false),
        Switch("fullscreen", R.string.full_screen, R.string.full_screen_about),
        Switch("autoplay", R.string.autoplay, R.string.autoplay_about),
        Switch("background", R.string.background, R.string.background_about),
        Switch("captions", R.string.captions, R.string.captions_about, default = false),
        Switch("fps60", R.string.fps60, R.string.fps60_about),
        Switch("resumeOnReconnect", R.string.resume, R.string.resume_about, default = false),
        Switch("lyricsLrclib", R.string.lrclib, R.string.lrclib_about),
        Switch("wifiOnly", R.string.wifi_only, R.string.wifi_only_about, default = false),
    )

    fun choice(key: String) = CHOICES.find { it.key == key }
    fun switch(key: String) = SWITCHES.first { it.key == key }

    /** A section of the settings, the same on the phone and in the car. */
    class Group(val title: Int, val icon: Int, val keys: List<String>)

    val GROUPS = listOf(
        Group(R.string.youtube, R.drawable.ic_play_arrow, listOf("quality", "fps60", "speed", "aspect", "captions", "home", "fullscreen", "autoplay", "sponsorBlock")),
        Group(R.string.youtube_music, R.drawable.ic_headphones, listOf("songs", "musicHome", "lyricsLrclib", "background")),
        Group(R.string.downloads, R.drawable.ic_download, listOf("wifiOnly")),
        Group(R.string.general, R.drawable.ic_smartphone, listOf("skipAds", "resumeOnReconnect", "audioWhileMoving", "textZoom")),
    )

    /** The icon of a setting, or of what its row does. */
    fun icon(key: String) = when (key) {
        "quality" -> R.drawable.ic_high_quality
        "fps60" -> R.drawable.ic_60fps
        "speed" -> R.drawable.ic_speed
        "aspect" -> R.drawable.ic_aspect_ratio
        "captions" -> R.drawable.ic_closed_caption
        "home", "musicHome" -> R.drawable.ic_home
        "fullscreen" -> R.drawable.ic_fullscreen
        "autoplay" -> R.drawable.ic_skip_next
        "sponsorBlock" -> R.drawable.ic_fast_forward
        "songs" -> R.drawable.ic_music_video
        "lyricsLrclib" -> R.drawable.ic_lyrics
        "background" -> R.drawable.ic_headphones
        "wifiOnly" -> R.drawable.ic_download
        "skipAds" -> R.drawable.ic_block
        "resumeOnReconnect" -> R.drawable.ic_history
        "audioWhileMoving" -> R.drawable.ic_subscriptions
        else -> R.drawable.ic_format_size
    }

    /** The start page of the app that shows [url]. */
    fun start(s: SharedPreferences, url: String) = when {
        Links.isMusic(url) -> pick(s, MUSIC_HOME)
        Links.isSite(url) -> Links.start(url)
        else -> pick(s, HOME)
    }

    // Not the file "settings": version 1 of the app left other things in it.
    fun store(ctx: Context): SharedPreferences = ctx.getSharedPreferences("youtube", Context.MODE_PRIVATE)

    fun pick(s: SharedPreferences, c: Choice) = s.getString(c.key, null).let { if (it in c.values) it!! else c.default }
    fun put(s: SharedPreferences, c: Choice, value: String) { if (value in c.values) s.edit().putString(c.key, value).apply() }
    fun on(s: SharedPreferences, key: String) = s.getBoolean(key, SWITCHES.find { it.key == key }?.default ?: true)

    fun pick(ctx: Context, c: Choice) = pick(store(ctx), c)
    fun put(ctx: Context, c: Choice, value: String) = put(store(ctx), c, value)
    fun on(ctx: Context, key: String) = on(store(ctx), key)
    fun set(ctx: Context, key: String, on: Boolean) = store(ctx).edit().putBoolean(key, on).apply()

    /** The next of [c]'s values after the one chosen, round and round; it is chosen from now on. */
    fun next(s: SharedPreferences, c: Choice) = c.values[(c.values.indexOf(pick(s, c)) + 1) % c.values.size].also { put(s, c, it) }

    /** What the car's page needs to know, for page scripts (`options` in assets). [behind]: it plays with no screen, so always in the background. */
    fun forPage(s: SharedPreferences, behind: Boolean = false): String = JSONObject().apply {
        for (key in listOf("skipAds", "fullscreen", "autoplay", "captions", "fps60")) put(key, on(s, key))
        put("background", behind || on(s, "background"))
        for (c in listOf(QUALITY, SPEED, ASPECT)) put(c.key, pick(s, c))
        put(SONGS.key, if (behind) SONGS.default else pick(s, SONGS))
    }.toString()

    val FOR_PAGE = setOf("skipAds", "fullscreen", "autoplay", "captions", "fps60", "background", "quality", "speed", "aspect", "songs")

    // The searches made in the car, latest first, one per line.
    private const val SEARCHES = "recentSearches"
    fun searches(s: SharedPreferences) = s.getString(SEARCHES, null).orEmpty().lines().filter(String::isNotBlank)
    fun searched(s: SharedPreferences, words: String) = s.edit().putString(SEARCHES, latest(searches(s), words).joinToString("\n")).apply()
    fun latest(before: List<String>, words: String) = (listOf(words.trim()) + before).filter(String::isNotEmpty).distinctBy { it.lowercase() }.take(5)
}
