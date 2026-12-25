package com.husny.autodroid

import android.Manifest
import android.app.Activity
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.session.MediaController
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.concurrent.thread

internal fun Context.toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

/** The car's buttons, as the media card has them. */
internal fun Context.car(): MediaController.TransportControls = MediaController(this, Car.session(this).sessionToken).transportControls

/** What Share > Autodroid gets: a link, or files. */
internal fun Intent.files(): List<Uri> {
    @Suppress("DEPRECATION")
    val shared = if (action == Intent.ACTION_SEND_MULTIPLE) getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) else getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(::listOf)
    return shared.orEmpty()
}

/** What the car is to play for a shared [text]: a song keeps its place on YouTube Music, any other website opens as it is. Null: no link in it. */
internal fun wanted(text: String?): String? = Links.shared(text)?.let { if ("//music.youtube.com" in text!!) Links.SONG + it else it } ?: Links.sharedSite(text)?.let { Links.SITE + it }

/**
 * Share > Autodroid: plays a YouTube link, opens a website, or shows photos and videos of the phone, in the car; without one connected they wait for it. The phone's
 * assistant comes here too, with something to look for.
 */
class ShareActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val files = intent.files()
        when {
            intent.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> look(intent.getStringExtra(SearchManager.QUERY).orEmpty().trim())
            files.isNotEmpty() -> return show(files)
            else -> play(wanted(intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString))
        }
        finish()
    }

    private fun look(words: String) {
        car().playFromSearch(words, null)
        if (Car.open) toast(R.string.searching_in_car) else if (words.isNotEmpty()) toast(R.string.search_waits)
    }

    private fun play(what: String?) {
        what ?: return toast(R.string.no_link)
        toast(if (Car.ready(what.startsWith(Links.SONG))) R.string.sent else R.string.waiting)
        car().playFromMediaId(what, null)
    }

    // The app may only open them as long as this activity is there.
    private fun show(files: List<Uri>) {
        thread {
            val first = Gallery.take(applicationContext, files)
            runOnUiThread {
                if (first == null) toast(R.string.cannot_show) else play(Links.SAVED + first)
                finish()
            }
        }
    }
}

/** Share > Download in Autodroid. */
class DownloadShareActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        toast(Shelf.ask(this, Links.shared(intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString)).text)
        finish()
    }
}

/** The phone's GPS tells whether the car drives. Only the phone can ask the user for it. */
internal fun Activity.askLocation() {
    if (!mayLocate()) requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
}

private fun Activity.mayLocate() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** After the user's answer: a car screen that waits for it looks at this. */
internal fun Activity.locationAnswered() { if (mayLocate()) Settings.store(this).edit().putLong("locationGrantedAt", System.currentTimeMillis()).apply() }

/** The settings of a group in a few words. */
internal fun summary(ctx: Context, group: Int): String {
    fun now(c: Choice) = c.name(ctx, Settings.pick(ctx, c)).substringBefore(" (")
    fun either(key: String, on: Int, off: Int) = ctx.getString(if (Settings.on(ctx, key)) on else off)
    return when (group) {
        R.string.group_playback -> listOf(Settings.QUALITY, Settings.SPEED, Settings.ASPECT).joinToString(DOT, transform = ::now)
        R.string.group_ads -> listOf("skipAds", "sponsorBlock").filter { Settings.on(ctx, it) }.joinToString(DOT) { ctx.getString(Settings.switch(it).title).substringBefore(" (") }.ifEmpty { ctx.getString(R.string.setting_off) }
        R.string.group_car -> now(Settings.HOME) + DOT + ctx.getString(R.string.text_size) + " " + now(Settings.TEXT)
        R.string.youtube_music -> either("lyricsLrclib", R.string.lrclib_on, R.string.lrclib_off)
        else -> either("wifiOnly", R.string.wifi_only_on, R.string.wifi_only_off)
    }
}

internal const val DOT = " · "

/** The groups of settings, and each of them on a screen of its own. */
class SettingsActivity : Activity() {
    // Again at every return: a group may have changed, or the user comes from Android's own settings.
    override fun onResume() {
        super.onResume()
        val group = Settings.GROUPS.getOrNull(intent.getIntExtra(GROUP, -1))
        if (group == null) phoneScreen(R.string.settings, column(*Settings.GROUPS.mapIndexed { i, (name, _) -> line(getString(name), summary(this, name)) { startActivity(Intent(this, javaClass).putExtra(GROUP, i)) } }.toTypedArray()))
        else phoneScreen(group.first, column(*group.second.map { key -> Settings.choice(key)?.let(::choice) ?: switch(Settings.switch(key)) }.toTypedArray()))
    }

    override fun onRequestPermissionsResult(code: Int, asked: Array<out String>, answers: IntArray) = locationAnswered()

    private fun line(title: String, about: String?, value: String? = null, end: View = icon(R.drawable.p_right, 20, INK2), act: () -> Unit): View {
        val words = column(label(title), about?.let { label(it, 14f, INK2, Face.LIGHT).sized(-1, -2, top = 4) })
        (end.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(-2, -2)).let { it.marginStart = 12.px; end.layoutParams = it }
        val line = row(words.sized(0, -2, 1f), value?.let { label(it, 18f, INK2, Face.NUMBER).sized(-2, -2, start = 12) }, end).pad(16, 10)
        line.minimumHeight = 72.px
        line.background = pressable(null, 0)
        line.setOnClickListener { act() }
        return column(line, divider())
    }

    private fun choice(c: Choice) = line(getString(c.title), null, chosen(c)) { choose(c, ::onResume) }

    private fun switch(s: Switch): View {
        // Without Android's permission it does nothing, so it reads off.
        val turns = s.key == "navOverlay"
        val toggle = toggle(Settings.on(this, s.key) && (!turns || Turns.allowed(this)), getString(s.title)) { on ->
            Settings.set(this, s.key, on)
            if (on && s.key == "audioWhileMoving") askLocation()
            if (on && turns && !Turns.allowed(this)) startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        return line(getString(s.title), getString(s.about), end = toggle) { toggle.toggle() }
    }

    private companion object { const val GROUP = "group" }
}
