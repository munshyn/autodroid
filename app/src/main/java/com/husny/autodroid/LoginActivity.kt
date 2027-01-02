package com.husny.autodroid

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.session.MediaController
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import org.json.JSONArray

// Google's sign-in for YouTube, and back to its mobile site.
private const val SIGN_IN = "https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=" +
    "https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3D%252F"

/** Whether the user is signed in, as the phone knew it last. */
internal object Account {
    /** Keeps it; true if somebody has signed in since. A change brings the invitation back that was closed. */
    fun changedTo(s: SharedPreferences, signedIn: Boolean): Boolean {
        val before = s.getBoolean("signedIn", signedIn)
        s.edit().putBoolean("signedIn", signedIn).apply { if (before != signedIn) putBoolean("bannerClosed", false) }.apply()
        return signedIn && !before
    }

    fun invite(s: SharedPreferences, signedIn: Boolean) = !signedIn && !s.getBoolean("bannerClosed", false)
    /** The car needs it for what somebody chose there: the invitation is back, as the car speaks of it. */
    fun wanted(s: SharedPreferences) = s.edit().putBoolean("bannerClosed", false).apply()
    fun close(s: SharedPreferences) = s.edit().putBoolean("bannerClosed", true).apply()
}

/** YouTube or YouTube Music on the phone. It stays as it is while the other one is in front. */
@SuppressLint("SetJavaScriptEnabled")
internal class Site(a: Activity, val music: Boolean, remote: Any, private val there: (Site) -> Unit) {
    private val home = if (music) Links.MUSIC else Links.YOUTUBE
    private val noNet = noNetwork(a, car = false)
    val web = WebView(a)
    private val late = Page.forPhone(web, music)
    private var begun = false
    /** Google's sign-in form is open. */
    var signingIn = false
        private set

    private val client = object : Retry(a, noNet) {
        override fun loaded() { late(); there(this@Site) }
        override fun doUpdateVisitedHistory(view: WebView, url: String?, reload: Boolean) { signingIn = Links.isSignIn(url) }
    }

    val view = FrameLayout(a).apply { addView(web); addView(noNet); visibility = View.GONE }

    init {
        web.settings.run {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Google lets nobody sign in from a WebView, which it knows by this.
            userAgentString = userAgentString.replace("; wv", "")
        }
        web.addJavascriptInterface(remote, "remote")
        web.webViewClient = client
    }

    fun begin() { if (!begun) { begun = true; web.loadUrl(home) } }
    fun again() { if (begun) web.reload() }
    fun show(on: Boolean) { view.visibility = if (on) View.VISIBLE else View.GONE }
    /** Unseen it rests, and leaves the phone's time to the car's page. */
    fun rest(on: Boolean) = if (on) web.onPause() else web.onResume()

    fun end() {
        client.release()
        web.destroy()
    }
}

/** The phone app: YouTube, YouTube Music and other websites to choose from, a tab each, over them one bar with what plays in the car. */
class LoginActivity : Activity() {
    private lateinit var sites: List<Site>
    private lateinit var websites: Websites
    private lateinit var mini: MiniPlayer
    private lateinit var warning: InstallWarning
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var invite: View
    private lateinit var tabs: List<ViewGroup>
    private lateinit var watch: CarWatch

    private var place = 0 // YouTube, YouTube Music, websites
    private var resumed = false
    private val onWeb get() = place == 2
    private val site get() = sites[if (place == 1) 1 else 0]

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Shelf.resume(this)
        Update.watch(this)
        Car.watch(this)
        val car = MediaController(this, Car.session(this).sessionToken)
        mini = MiniPlayer(this, car)
        warning = InstallWarning(this)
        val remote = Remote()
        sites = listOf(false, true).map { Site(this, it, remote, ::there) }
        websites = Websites(this) { show(playing) }
        title = label("", 22f, face = Face.HEAD, lines = 1)
        status = label("", 13f, SOFT, lines = 1)
        val signIn = label(getString(R.string.sign_in), 16f, ACCENT, Face.BOLD).pad(10, 0).apply {
            gravity = Gravity.CENTER
            background = pressable(null)
            setOnClickListener { site.web.loadUrl(SIGN_IN) }
        }
        invite = row(
            icon(R.drawable.p_user), label(getString(R.string.sign_in_why), 14f).sized(0, -2, 1f, start = 8), signIn.sized(-2, 48),
            iconButton(R.drawable.p_x, R.string.close, 48, 20) { Account.close(Settings.store(this)); checkAccount() },
        ).pad(12, 8, 0, 8).apply { setBackgroundColor(PANEL) }
        tabs = NAMES.mapIndexed { i, name -> tab(ICONS[i], name) { open(i) } }
        setContentView(column(
            row(
                column(title, status.sized(-2, -2, top = 2)).sized(0, -2, 1f),
                iconButton(R.drawable.p_dl, R.string.downloads) { startActivity(Intent(this, DownloadsActivity::class.java)) },
                iconButton(R.drawable.p_gear, R.string.settings) { startActivity(Intent(this, SettingsActivity::class.java)) },
            ).pad(16, 0, 4, 0).sized(-1, 56),
            warning.view, invite,
            FrameLayout(this).apply { sites.forEach { addView(it.view) }; addView(websites.view) }.sized(-1, 0, 1f),
            mini.view, row(*tabs.toTypedArray()).sized(-1, 60).apply { setBackgroundColor(PANEL) },
        ).apply { setBackgroundColor(BG) })
        window.navigationBarColor = PANEL
        watch = CarWatch(car, ::show)
        websites.address = state?.getString("website").orEmpty()
        open(state?.getInt("place") ?: 0)
        askNotices()
        // Chosen in the car, which can't ask.
        if (state == null && Settings.on(this, "audioWhileMoving")) askLocation()
    }

    private fun tab(icon: Int, name: Int, act: () -> Unit) = column(icon(icon), label(getString(name), 13f, lines = 1).sized(-2, -2, top = 3)).apply {
        gravity = Gravity.CENTER
        background = pressable(null, 0)
        isFocusable = true
        setOnClickListener { act() }
    }.sized(0, -1, 1f)

    private fun open(tab: Int) {
        place = tab
        title.setText(NAMES[tab])
        tabs.forEachIndexed { i, t ->
            t.isSelected = i == tab
            val color = if (t.isSelected) android.graphics.Color.WHITE else INK2
            (t.getChildAt(0) as ImageView).imageTintList = tint(color)
            (t.getChildAt(1) as TextView).setTextColor(color)
        }
        showSite()
        checkAccount()
        show(playing)
    }

    private fun showSite() {
        if (!onWeb) site.begin()
        sites.forEach { val front = !onWeb && it === site; it.show(front); it.rest(!resumed || !front) }
        websites.show(onWeb, !resumed || !onWeb)
    }

    /** A site's page is there: time for the other one, so that it is there as well when it is asked for. */
    private fun there(s: Site) {
        checkAccount()
        if (!s.signingIn) s.view.postDelayed({ if (!isDestroyed) sites.forEach { if (it !== s) { it.begin() } } }, 1500)
    }

    // ---- what plays in the car

    private var playing: Playing? = null

    private fun show(p: Playing?) {
        playing = p ?: return
        status.show(getString(if (p.carOpen || Car.connected == true) R.string.car_on else R.string.car_off))
        warning.show(!p.carOpen && Install.wrong(this))
        mini.show(p)
        showInvite()
        // An open website has its button for the car there, until the car has that page.
        if (if (onWeb) websites.covers(p) else site.signingIn) mini.view.visibility = View.GONE
    }

    /** `remote` to the sites' scripts (phone.js, phone_music.js), on a thread of the WebView. */
    @Suppress("unused")
    private inner class Remote {
        /** Plays [url] in the car; false if it is no video. */
        @JavascriptInterface
        fun cast(url: String): Boolean {
            val id = Links.video(url) ?: return false
            val song = Links.isMusic(url)
            runOnUiThread {
                sendToCar(if (song) Links.SONG + id else id)
            }
            return true
        }

        @JavascriptInterface fun saved() = JSONArray(Shelf.read(this@LoginActivity).run { all.mapNotNull { known(it.id)?.id } }).toString()

        /** A video's download button. */
        @JavascriptInterface
        fun download(id: String): Boolean {
            val asked = Shelf.ask(this@LoginActivity, id.takeIf(Links::isVideo))
            runOnUiThread { toast(asked.text) }
            return asked != Asked.NO_VIDEO
        }
    }

    // ---- the account

    private fun checkAccount() {
        val s = Settings.store(this)
        val signedIn = YouTubeData.signedIn()
        if (Account.changedTo(s, signedIn)) {
            toast(R.string.signed_in)
            Car.screen?.reload()
            sites.forEach { if (onWeb || it !== site) it.again() }
        }
        showInvite()
    }

    private fun showInvite() {
        val s = Settings.store(this)
        invite.visibility = if (!onWeb && Account.invite(s, s.getBoolean("signedIn", false))) View.VISIBLE else View.GONE
    }

    /** New versions, and an install that the car won't show, come as notifications. Asked for once. */
    private fun askNotices() {
        val s = Settings.store(this)
        if (Build.VERSION.SDK_INT < 33 || s.getBoolean("notifAsked", false) || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        s.edit().putBoolean("notifAsked", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
    }

    override fun onRequestPermissionsResult(code: Int, asked: Array<out String>, answers: IntArray) = locationAnswered()

    // ---- coming and going

    // The list may have changed on the Downloads screen.
    private val shelf = { runOnUiThread { sites[0].web.evaluateJavascript("window.__phone&&__phone.saved(${Remote().saved()})", null) } }

    override fun onResume() {
        super.onResume()
        resumed = true
        showSite()
        checkAccount()
        Shelf.watch(shelf)
        shelf()
        watch.start()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        showSite()
        Shelf.unwatch(shelf)
        watch.stop()
        CookieManager.getInstance().flush()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putInt("place", place)
        state.putString("website", websites.address)
    }

    @Deprecated("Android's own way back")
    override fun onBackPressed() = when {
        if (onWeb) websites.back() else site.web.canGoBack().also { if (it) site.web.goBack() } -> Unit
        place != 0 -> open(0)
        else -> super.onBackPressed()
    }

    override fun onDestroy() {
        sites.forEach(Site::end)
        websites.end()
        super.onDestroy()
    }

    private companion object {
        val NAMES = listOf(R.string.youtube, R.string.youtube_music, R.string.websites)
        val ICONS = listOf(R.drawable.p_play, R.drawable.ic_headphones, R.drawable.p_globe)
    }
}
