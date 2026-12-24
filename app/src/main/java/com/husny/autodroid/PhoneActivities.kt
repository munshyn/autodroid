package com.husny.autodroid

import android.app.Activity
import android.content.Intent
import android.media.session.MediaController
import android.os.Bundle

// GPS speed for the car's audio-only cover (see YoutubeScreen.listenSpeed); only the phone can show the prompt.
// A grant (from requestLocation) tells a running car screen to start the GPS it could not start before.
internal fun Activity.locationAnswered() {
    if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
        prefs(this).edit().putLong("locationGrantedAt", System.currentTimeMillis()).apply()
        carLink?.shownMap?.locationAllowed()
    }
}

internal fun Activity.requestLocation() {
    if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
        requestPermissions(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION), 1)
}

// Voice search from the phone's assistant ("Ok Google, play X on Autodroid", spec voice-lint): the text the media session
// searches, "" for a request with none (the session then resumes the video).
internal fun voiceQuery(query: String?) = query?.trim().orEmpty()

/**
 * Share target: a YouTube link shared from any app (the YouTube app's Share > Autodroid) plays in the car, or waits
 * for the car screen like a video tapped in the phone remote. Also the voice search entry (MEDIA_PLAY_FROM_SEARCH):
 * the query goes to the media session, which plays the first result in the car or keeps it for the car screen
 * (searchToPlay). No UI of its own: a toast, then gone.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            val query = voiceQuery(intent.getStringExtra(android.app.SearchManager.QUERY))
            MediaController(this, mediaSession(this).sessionToken).transportControls.playFromSearch(query, intent.extras)
            // A blank request only resumes a video already in the car: nothing is kept for later. The search runs after
            // this (searchToPlay) and may end on the results page, so the toast says searching, not playing.
            val msg = if (carPlaying()) R.string.voice_sent else if (query.isNotEmpty()) R.string.voice_saved else null
            msg?.let { android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show() }
            return finish()
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString
        // A place shared from Google Maps: its route on the car's map.
        sharedPlace(text)?.let {
            sendPlace(this, it)
            android.widget.Toast.makeText(this, if (carPlaying()) R.string.map_sent else R.string.map_saved, android.widget.Toast.LENGTH_LONG).show()
            return finish()
        }
        // A song shared from YouTube Music opens there in the car, with its lyrics.
        val id = sharedVideoId(text)?.let { if ("music.youtube.com" in text.orEmpty()) MUSIC_PREFIX + it else it }
        val msg = when {
            id == null -> R.string.share_no_video
            carPlaying() -> R.string.video_sent
            else -> R.string.video_saved
        }
        if (id != null) MediaController(this, mediaSession(this).sessionToken).transportControls.playFromMediaId(id, null)
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
        finish()
    }
}

/** The toast after asking to download [id] (null: the link had no video); [enqueued] false: already in the list. */
internal fun shareDownloadMessage(id: String?, enqueued: Boolean) = when {
    id == null -> R.string.dl_not_video
    enqueued -> R.string.dl_started
    else -> R.string.dl_already
}

/** Share > "Baixar no Autodroid": the list with the shared video queued (unchanged without one) and the toast. */
internal fun shareDownload(list: List<Download>, text: String?, now: Long): Pair<List<Download>, Int> {
    val id = sharedVideoId(text) ?: return list to shareDownloadMessage(null, false)
    val (after, enqueued) = enqueue(list, id, now)
    return after to shareDownloadMessage(id, enqueued)
}

/** Share target "Baixar no Autodroid" (spec offline-download): queues the shared video and starts the download. No UI. */
class DownloadShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        var msg = 0
        updateDownloads(this) { list ->
            shareDownload(list, intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString, System.currentTimeMillis())
                .also { msg = it.second }.first
        }
        startDownloads(this)
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
        finish()
    }
}

/** A setting group's current values in one line, under its name in Settings. */
internal fun groupSummary(group: Int, prefs: android.content.SharedPreferences, str: (Int) -> String): String {
    fun value(c: Choice) = str(c.options.getValue(choice(prefs, c)))
    fun on(key: String) = flag(prefs, key)
    return when (group) {
        R.string.group_playback -> listOf(value(QUALITY).substringBefore(" ("), value(SPEED), value(ASPECT)).joinToString(" \u00b7 ")
        R.string.group_ads -> listOf("skipAds", "sponsorBlock").filter(::on).map { k -> str(FLAGS.first { it.key == k }.title).substringBefore(" (") }
            .ifEmpty { listOf(str(R.string.setting_off)) }.joinToString(" \u00b7 ")
        R.string.group_car -> value(HOME_PAGE) + " \u00b7 " + str(R.string.text_size_title) + " " + value(TEXT_ZOOM)
        R.string.group_map -> listOf(MAP_LOOK, MAP_SIDE, MAP_SIZE).joinToString(" \u00b7 ", transform = ::value)
        R.string.youtube_music -> str(if (on("lyricsLrclib")) R.string.lrclib_on else R.string.lrclib_off)
        else -> str(if (on("wifiOnly")) R.string.wifi_only_on else R.string.wifi_only_off)
    }
}

/** Phone settings: the groups with their current values, and each group on a screen of its own ([GROUP]). */
class SettingsActivity : Activity() {
    private val group by lazy { intent.getIntExtra(GROUP, -1) }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) =
        locationAnswered()

    // Rebuilt on every return: a group may have changed, or notification access been given in Android's own screen.
    override fun onResume() {
        super.onResume()
        val (title, keys) = PHONE_GROUPS.getOrNull(group) ?: return phoneScreen(R.string.settings, groups())
        phoneScreen(if (title == R.string.group_map) R.string.group_map_short else title, column().apply {
            keys.forEach { key ->
                val c = CHOICES.find { it.key == key }
                addView(if (c == null) switchRow(FLAGS.first { it.key == key }) else if (c in listOf(MAP_LOOK, MAP_SIDE, MAP_SIZE)) segmentsRow(c) else choiceRow(c))
            }
        })
    }

    private fun groups() = column().apply {
        PHONE_GROUPS.forEachIndexed { i, (title, _) ->
            addView(settingRow(getString(title), groupSummary(title, prefs(context), ::getString), icon(R.drawable.p_right, 20, INK2)).apply {
                setOnClickListener { startActivity(Intent(context, SettingsActivity::class.java).putExtra(GROUP, i)) }
            })
            addView(divider())
        }
    }

    private fun settingRow(title: CharSequence, text: CharSequence?, end: android.view.View, value: CharSequence? = null) = row(
        column(label(title), text?.let { label(it, 14f, INK2, Face.LIGHT).sized(-1, -2, top = 4) }).sized(0, -2, 1f),
        value?.let { label(it, 18f, INK2, Face.NUMBER).sized(-2, -2, start = 12) }, end.apply { (layoutParams as? android.widget.LinearLayout.LayoutParams ?: android.widget.LinearLayout.LayoutParams(-2, -2)).let { it.marginStart = 12.px; layoutParams = it } },
    ).pad(16, 10).apply { minimumHeight = 72.px; background = pressable(null, 0) }

    private fun switchRow(f: Flag): android.view.View {
        // On-screen navigation reads off without the notification access it needs, and turning it on asks for that.
        val on = flag(this, f.key).let { if (f.key == "navOverlay") navSwitchShown(it, navAccess()) else it }
        val switch = toggle(on, getString(f.title)) { v ->
            setFlag(this, f.key, v)
            if (v && f.key == "audioWhileMoving") requestLocation()
            if (v && f.key == "navOverlay" && !navAccess()) startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        return column(settingRow(getString(f.title), getString(SWITCH_SUMMARIES.getValue(f.key)), switch).apply { setOnClickListener { switch.toggle() } }, divider())
    }

    private fun choiceRow(c: Choice): android.view.View {
        val keys = c.options.keys.toList()
        return column(settingRow(getString(c.title), null, icon(R.drawable.p_right, 20, INK2), label(c, choice(this, c)).substringBefore(" (")).apply {
            setOnClickListener {
                choose(getString(c.title), c.options.values.map(::getString), keys.indexOf(choice(context, c))) { setChoice(context, c, keys[it]); onResume() }
            }
        }, divider())
    }

    private fun segmentsRow(c: Choice) = column(label(getString(c.title), 14f, INK2), choiceSegments(this, c).sized(-1, 56, top = 8)).pad(16, 10)

    internal companion object { const val GROUP = "group" }
}
