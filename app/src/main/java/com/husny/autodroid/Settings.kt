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
    val CHOICES = listOf(QUALITY, SPEED, ASPECT, HOME, TEXT)

    val SWITCHES = listOf(
        Switch("skipAds", R.string.block_ads, R.string.block_ads_about),
        Switch("sponsorBlock", R.string.sponsors, R.string.sponsors_about),
        Switch("audioWhileMoving", R.string.moving, R.string.moving_about, default = false),
        Switch("fullscreen", R.string.full_screen, R.string.full_screen_about),
        Switch("autoplay", R.string.autoplay, R.string.autoplay_about),
        Switch("background", R.string.background, R.string.background_about),
        Switch("captions", R.string.captions, R.string.captions_about, default = false),
        Switch("navOverlay", R.string.turns, R.string.turns_about),
        Switch("resumeOnReconnect", R.string.resume, R.string.resume_about, default = false),
        Switch("lyricsLrclib", R.string.lrclib, R.string.lrclib_about, default = false),
        Switch("wifiOnly", R.string.wifi_only, R.string.wifi_only_about, default = false),
    )

    fun choice(key: String) = CHOICES.find { it.key == key }
    fun switch(key: String) = SWITCHES.first { it.key == key }

    /** The phone's settings: each group and what is in it. */
    val GROUPS = listOf(
        R.string.group_playback to listOf("quality", "speed", "aspect", "captions", "fullscreen", "autoplay"),
        R.string.group_ads to listOf("skipAds", "sponsorBlock"),
        R.string.group_car to listOf("audioWhileMoving", "background", "navOverlay", "home", "resumeOnReconnect", "textZoom"),
        R.string.youtube_music to listOf("lyricsLrclib"),
        R.string.downloads to listOf("wifiOnly"),
    )

    /** What the car offers: only what somebody changes on the way. */
    val IN_CAR = listOf(
        "quality" to R.drawable.ic_high_quality, "speed" to R.drawable.ic_speed, "aspect" to R.drawable.ic_aspect_ratio,
        "captions" to R.drawable.ic_closed_caption, "navOverlay" to R.drawable.ic_navigation, "resumeOnReconnect" to R.drawable.ic_history,
    )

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
        for (key in listOf("skipAds", "fullscreen", "autoplay", "captions")) put(key, on(s, key))
        put("background", behind || on(s, "background"))
        for (c in listOf(QUALITY, SPEED, ASPECT)) put(c.key, pick(s, c))
    }.toString()

    val FOR_PAGE = setOf("skipAds", "fullscreen", "autoplay", "captions", "background", "quality", "speed", "aspect")

    // The searches made in the car, latest first, one per line.
    private const val SEARCHES = "recentSearches"
    fun searches(s: SharedPreferences) = s.getString(SEARCHES, null).orEmpty().lines().filter(String::isNotBlank)
    fun searched(s: SharedPreferences, words: String) = s.edit().putString(SEARCHES, latest(searches(s), words).joinToString("\n")).apply()
    fun latest(before: List<String>, words: String) = (listOf(words.trim()) + before).filter(String::isNotEmpty).distinctBy { it.lowercase() }.take(5)
}
