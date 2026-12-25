package com.husny.autodroid

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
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
import android.widget.ScrollView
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
    fun close(s: SharedPreferences) = s.edit().putBoolean("bannerClosed", true).apply()
}

/** One site of the phone's Browse tab. It stays as it is while the other one is in front. */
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

/** The phone app: Remote, with what plays in the car, and Browse, with YouTube and YouTube Music to choose from. */
class LoginActivity : Activity() {
    private lateinit var sites: List<Site>
    private lateinit var picker: Segments
    private lateinit var player: PlayerSection
    private lateinit var mini: MiniPlayer
    private lateinit var status: TextView
    private lateinit var invite: View
    private lateinit var remotePage: View
    private lateinit var browsePage: View
    private lateinit var tabs: List<ViewGroup>
    private lateinit var tabBar: View
    private lateinit var screen: View
    private lateinit var watch: CarWatch

    private var browsing = false
    private var music = false
    private var resumed = false
    private val site get() = sites[if (music) 1 else 0]

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Shelf.resume(this)
        Update.watch(this)
        val car = MediaController(this, Car.session(this).sessionToken)
        remotePage = remote(car)
        browsePage = browse(car)
        tabs = listOf(tab(R.drawable.p_remote, R.string.tab_remote, false), tab(R.drawable.p_browse, R.string.tab_browse, true))
        tabBar = row(*tabs.toTypedArray()).sized(-1, 64)
        screen = column(FrameLayout(this).apply { addView(remotePage); addView(browsePage) }.sized(-1, 0, 1f), tabBar)
        setContentView(screen)
        watch = CarWatch(car, ::show)
        music = state?.getBoolean("music") ?: false
        picker.select(if (music) 1 else 0)
        open(state?.getBoolean("browsing") ?: false)
        checkAccount()
        askNotices()
        // Chosen in the car, which can't ask.
        if (state == null && Settings.on(this, "audioWhileMoving")) askLocation()
    }

    private fun tab(icon: Int, name: Int, browse: Boolean) = column(icon(icon), label(getString(name), 13f).sized(-2, -2, top = 3)).apply {
        gravity = Gravity.CENTER
        background = pressable(null, 0)
        isFocusable = true
        setOnClickListener { open(browse) }
    }.sized(0, -1, 1f)

    private fun downloads() = iconButton(R.drawable.p_dl, R.string.downloads) { startActivity(Intent(this, DownloadsActivity::class.java)) }

    private fun remote(car: MediaController): View {
        status = label("", 13f, SOFT)
        player = PlayerSection(this, car) { open(true) }
        val name = column(label(getString(R.string.app_name), 24f, face = Face.HEAD), status.sized(-2, -2, top = 2))
        return column(
            row(
                ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }.sized(32, 32), name.sized(0, -2, 1f, start = 10),
                downloads(), iconButton(R.drawable.p_gear, R.string.settings) { startActivity(Intent(this, SettingsActivity::class.java)) },
            ).pad(16, 0, 4, 0).sized(-1, 56),
            ScrollView(this).apply { isFillViewport = true; addView(player.view, ViewGroup.LayoutParams(-1, -2)) }.sized(-1, 0, 1f),
        )
    }

    private fun browse(car: MediaController): View {
        mini = MiniPlayer(this, car)
        val remote = Remote()
        sites = listOf(false, true).map { Site(this, it, remote, ::there) }
        picker = Segments(this, listOf("YouTube", getString(R.string.youtube_music)), 0, 48, 15f) { music = it == 1; showSite() }
        val signIn = label(getString(R.string.sign_in), 16f, ACCENT, Face.BOLD).pad(10, 0).apply {
            gravity = Gravity.CENTER
            background = pressable(null)
            setOnClickListener { site.web.loadUrl(SIGN_IN) }
        }
        invite = row(
            icon(R.drawable.p_user), label(getString(R.string.sign_in_why), 14f).sized(0, -2, 1f, start = 8), signIn.sized(-2, 48),
            iconButton(R.drawable.p_x, R.string.close, 48, 20) { Account.close(Settings.store(this)); checkAccount() },
        ).pad(12, 8, 0, 8).apply { setBackgroundColor(PANEL) }
        return column(
            row(picker.sized(0, 48, 1f), downloads()).pad(12, 0, 4, 0).sized(-1, 56), invite,
            FrameLayout(this).apply { sites.forEach { addView(it.view) } }.sized(-1, 0, 1f), mini.view,
        )
    }

    private fun open(browse: Boolean) {
        browsing = browse
        remotePage.visibility = if (browse) View.GONE else View.VISIBLE
        browsePage.visibility = if (browse) View.VISIBLE else View.GONE
        showSite()
        tabs.forEachIndexed { i, tab ->
            tab.isSelected = (i == 1) == browse
            val color = if (tab.isSelected) ACCENT else INK2
            (tab.getChildAt(0) as ImageView).imageTintList = tint(color)
            (tab.getChildAt(1) as TextView).setTextColor(color)
        }
        paint()
    }

    private fun showSite() {
        if (browsing) site.begin()
        sites.forEach { it.show(it === site); it.rest(!browsing || !resumed || it !== site) }
    }

    /** A site's page is there: time for the other one, so that it is there as well when it is asked for. */
    private fun there(s: Site) {
        if (s.music) s.web.evaluateJavascript(Page.wash(wash), null)
        checkAccount()
        if (!s.signingIn) s.view.postDelayed({ if (!isDestroyed && browsing) sites.forEach { if (it !== s) { it.begin() } } }, 1500)
    }

    // ---- what plays in the car

    private var art: Bitmap? = null
    private var wash = PLAIN_WASH
    private var painted: Any? = null

    private fun show(p: Playing) {
        val live = p.carOpen && p.on && p.title != null
        status.show(getString(if (live) R.string.player_title else if (p.carOpen) R.string.car_on else R.string.car_off))
        status.setTextColor(if (live) ACCENT else SOFT)
        player.show(p, Install.wrong(this))
        mini.show(p)
        if (p.art !== art) {
            art = p.art
            wash = washOf(p.art)
            mini.paint(wash)
            sites[1].web.evaluateJavascript(Page.wash(wash), null)
        }
        paint()
        if (site.signingIn) mini.view.visibility = View.GONE
    }

    /** The Remote is on the colour of the cover, tabs included. */
    private fun paint() {
        val on = wash.takeIf { !browsing && player.playing }
        if ((on ?: BG) == painted) return
        painted = on ?: BG
        paintScreen(screen, on)
        tabBar.setBackgroundColor(on?.deep ?: PANEL)
        window.navigationBarColor = on?.deep ?: BG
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
                toast(if (Car.ready(song)) R.string.sent else R.string.waiting)
                car().playFromMediaId(if (song) Links.SONG + id else id, null)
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
            sites.forEach { if (it !== site) it.again() }
        }
        invite.visibility = if (Account.invite(s, signedIn)) View.VISIBLE else View.GONE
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
        state.putBoolean("browsing", browsing)
        state.putBoolean("music", music)
    }

    @Deprecated("Android's own way back")
    override fun onBackPressed() = when {
        !browsing -> super.onBackPressed()
        site.web.canGoBack() -> site.web.goBack()
        else -> open(false)
    }

    override fun onDestroy() {
        sites.forEach(Site::end)
        super.onDestroy()
    }
}
