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

/** Plays [what] (see [wanted]) in the car, or keeps it for the car, and says which. */
internal fun Context.sendToCar(what: String) {
    val song = what.startsWith(Links.SONG)
    toast(if (!song && Car.behind) R.string.tap_card else if (Car.ready(song)) R.string.sent else R.string.waiting)
    car().playFromMediaId(what, null)
}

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

    private fun play(what: String?) = if (what == null) toast(R.string.no_link) else sendToCar(what)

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

/** The settings of a group in a few words: what its choices are set to, or its switches by name. */
internal fun summary(ctx: Context, group: Settings.Group): String {
    val choices = group.keys.mapNotNull(Settings::choice).filter { it !== Settings.TEXT }
    return if (choices.isNotEmpty()) choices.joinToString(DOT) { it.name(ctx, Settings.pick(ctx, it)).substringBefore(" (") }
    else group.keys.filter { Settings.choice(it) == null && Settings.on(ctx, it) }.take(2).joinToString(DOT) { ctx.getString(Settings.switch(it).title) }.ifEmpty { ctx.getString(Settings.switch(group.keys[0]).title) + ": " + ctx.getString(R.string.setting_off) }
}

internal const val DOT = " · "

/** The settings, the same wherever they are opened from: a line for each app and one for what they share, and a screen for each. */
class SettingsActivity : Activity() {
    // Again at every return: a group may have changed, or the user comes from Android's own settings.
    override fun onResume() {
        super.onResume()
        val group = Settings.GROUPS.getOrNull(intent.getIntExtra(GROUP, -1))
        if (group == null) return phoneScreen(R.string.settings, column(*Settings.GROUPS.mapIndexed { i, g ->
            line(getString(g.title), summary(this, g), icon = g.icon) { startActivity(Intent(this, javaClass).putExtra(GROUP, i)) }
        }.toTypedArray()))
        phoneScreen(group.title, column(*group.keys.map { key -> Settings.choice(key)?.let(::choice) ?: switch(Settings.switch(key)) }.toTypedArray()))
    }

    override fun onRequestPermissionsResult(code: Int, asked: Array<out String>, answers: IntArray) = locationAnswered()

    private fun line(title: String, about: String?, value: String? = null, end: View = icon(R.drawable.p_right, 20, INK2), icon: Int, act: () -> Unit): View {
        val words = column(label(title), about?.let { label(it, 14f, INK2, Face.LIGHT).sized(-1, -2, top = 4) })
        (end.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(-2, -2)).let { it.marginStart = 12.px; end.layoutParams = it }
        val line = row(icon(icon, 24, INK), words.sized(0, -2, 1f, start = 16), value?.let { label(it, 18f, INK2, Face.NUMBER).sized(-2, -2, start = 12) }, end).pad(16, 10)
        line.minimumHeight = 72.px
        line.background = pressable(null, 0)
        line.setOnClickListener { act() }
        return column(line, divider())
    }

    private fun choice(c: Choice) = line(getString(c.title), null, chosen(c), icon = Settings.icon(c.key)) { choose(c, ::onResume) }

    private fun switch(s: Switch): View {
        val toggle = toggle(Settings.on(this, s.key), getString(s.title)) { on ->
            Settings.set(this, s.key, on)
            if (on && s.key == "audioWhileMoving") askLocation()
        }
        return line(getString(s.title), getString(s.about), end = toggle, icon = Settings.icon(s.key)) { toggle.toggle() }
    }

    private companion object { const val GROUP = "group" }
}
