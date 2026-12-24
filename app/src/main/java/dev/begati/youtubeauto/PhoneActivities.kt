package dev.begati.youtubeauto

import android.app.Activity
import android.content.Intent
import android.media.session.MediaController
import android.os.Bundle

// GPS speed for the car's audio-only cover (see YoutubeScreen.listenSpeed); only the phone can show the prompt.
// A grant (from requestLocation) tells a running car screen to start the GPS it could not start before.
internal fun Activity.locationAnswered() {
    if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        prefs(this).edit().putLong("locationGrantedAt", System.currentTimeMillis()).apply()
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

/**
 * Phone settings screen, same values as the car's SettingsScreen. Framework preferences (deprecated
 * but built in) keep it native-looking without pulling in AppCompat/androidx.preference.
 */
@Suppress("DEPRECATION")
class SettingsActivity : Activity() {
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) =
        locationAnswered()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.settings)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        if (savedInstanceState == null) {
            fragmentManager.beginTransaction().replace(android.R.id.content, Prefs()).commit()
        }
    }

    override fun onNavigateUp(): Boolean {
        finish()
        return true
    }

    class Prefs : android.preference.PreferenceFragment() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            preferenceManager.sharedPreferencesName = PREFS_FILE // same file prefs() uses
            val ctx = activity
            val screen = preferenceManager.createPreferenceScreen(ctx)
            preferenceScreen = screen
            fun category(title: Int) = android.preference.PreferenceCategory(ctx).also {
                it.setTitle(title)
                screen.addPreference(it)
            }
            fun list(c: Choice) = android.preference.ListPreference(ctx).apply {
                key = c.key
                setTitle(c.title)
                setDialogTitle(c.title)
                entries = c.options.values.map { ctx.getString(it) }.toTypedArray()
                entryValues = c.options.keys.toTypedArray()
                setDefaultValue(c.default)
                value = choice(ctx, c) // also drops stale values to the default
                summary = "%s" // shows the chosen option
            }
            fun switch(f: Flag) = android.preference.SwitchPreference(ctx).apply {
                key = f.key
                setTitle(f.title)
                setDefaultValue(f.default)
                // Turning audio-only on asks for the GPS speed it runs on (see YoutubeScreen.listenSpeed).
                if (f.key == "audioWhileMoving") setOnPreferenceChangeListener { _, on ->
                    if (on == true) ctx.requestLocation()
                    true
                }
                // On-screen navigation reads Waze's and Maps' notifications (on by default). Turning it on without access
                // keeps it on and opens the grant; turning it off always works (see onResume for the switch's state).
                if (f.key == "navOverlay") setOnPreferenceChangeListener { _, on ->
                    if (on == true && !ctx.navAccess()) ctx.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    true
                }
            }
            // Icons are white; tint them to the theme's icon color so they show in light mode too.

            val tint = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.colorControlNormal)).run {
                getColorStateList(0).also { recycle() }
            }
            PHONE_GROUPS.forEach { (title, keys) ->
                category(title).apply {
                    keys.forEach { key ->
                        val c = CHOICES.find { it.key == key }
                        val p = if (c != null) list(c) else switch(FLAGS.first { it.key == key }).apply {
                            setSummary(SWITCH_SUMMARIES.getValue(key))
                        }
                        p.icon = ctx.getDrawable(SETTING_ICONS.getValue(key))!!.mutate().apply { setTintList(tint) }
                        p.isSingleLineTitle = false // long titles wrap on narrow screens and large fonts instead of "..."
                        addPreference(p)
                    }
                }
            }
            // Tip jar: last row, opens Ko-fi in the browser (its Tip button leads to the form). Its own untitled group, so it doesn't read as an "In the car" setting.
            android.preference.PreferenceCategory(ctx).also { screen.addPreference(it) }.addPreference(android.preference.Preference(ctx).apply {
                setTitle(R.string.tip_title)
                setSummary(R.string.tip_url)
                icon = ctx.getDrawable(R.drawable.ic_coffee)!!.mutate().apply { setTintList(tint) }
                intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://ko-fi.com/evandrobegati")) // the browser shows the real address
            })
        }

        // The switch shows whether on-screen navigation works: on by default, but without notification access it reads
        // off, and turning it on asks for the access. Back from Android's access screen, access granted keeps it on.
        override fun onResume() {
            super.onResume()
            val p = findPreference("navOverlay") as? android.preference.SwitchPreference ?: return
            p.isChecked = navSwitchShown(flag(activity, "navOverlay"), activity.navAccess())
        }
    }
}
