package com.husny.autodroid

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.media.session.MediaController
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout

// Phone sign-in banner: shown while signed out, unless closed since the last sign-in state change.
internal fun bannerShown(signedIn: Boolean, closedWhileSignedOut: Boolean) = !signedIn && !closedWhileSignedOut
// The car's gestures have no buttons: the first video played on a watch page shows them (gestureHint),
// while the video is on screen (not behind another app or the audio-only cover).
internal fun takeGestureHint(prefs: SharedPreferences, onWatch: Boolean, visible: Boolean, shownThisSession: Boolean): Boolean {
    if (!onWatch || !visible || shownThisSession) return false
    // A passenger or another driver uses the car too: the hint comes back on the first video of each car screen, for
    // the first GESTURE_HINT_SESSIONS of them. The old once-only flag counts as one.
    val shown = prefs.getInt("gestureHints", if (prefs.getBoolean("gestureHintShown", false)) 1 else 0)
    if (shown >= GESTURE_HINT_SESSIONS) return false
    prefs.edit().putInt("gestureHints", shown + 1).apply()
    return true
}

internal fun bannerClosed(prefs: SharedPreferences) = prefs.getBoolean("bannerClosed", false)
internal fun closeBanner(prefs: SharedPreferences) = prefs.edit().putBoolean("bannerClosed", true).apply()

/** Records the sign-in state [signedIn]; a change clears the banner's closing. True when it went from out to in. */
internal fun signInChanged(prefs: SharedPreferences, signedIn: Boolean): Boolean {
    val was = prefs.getBoolean("signedIn", signedIn) // first run: no change
    val edit = prefs.edit().putBoolean("signedIn", signedIn)
    if (was != signedIn) edit.putBoolean("bannerClosed", false)
    edit.apply()
    return !was && signedIn
}

// Google's sign-in for YouTube, back to the mobile site; the same link as the page's own "Fazer login".
private const val SIGN_IN_URL = "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&continue=" +
    "https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3D%252F"

/**
 * The phone app (approved design, December 2026): Remote, with what plays in the car and the car's map, and Browse, with
 * YouTube or YouTube Music to choose from. Both stay alive, so the page keeps its place. WebView cookies are app-wide,
 * so the car's WebView picks up a sign-in done here. Google rejects embedded WebViews by the "; wv" UA token, hence the strip.
 */
// ponytail: UA trick can break if Google tightens WebView detection; fallback is a cookie export from a real browser
class LoginActivity : Activity() {
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) =
        locationAnswered()

    private var client: OfflineRetry? = null
    private lateinit var web: WebView
    private lateinit var player: PlayerSection
    private lateinit var map: MapControls
    private lateinit var mini: MiniPlayer
    private lateinit var status: android.widget.TextView
    private lateinit var watch: CarWatch
    private lateinit var signIn: View
    private lateinit var sources: Segments
    private lateinit var remotePage: View
    private lateinit var browsePage: View
    private lateinit var tabs: List<View>
    private var browsing = false
    private var signingIn = false
    // Phone -> car: the same session the steering wheel uses; it opens the video in the car, or keeps it for later.
    private val car by lazy { MediaController(this, mediaSession(this).sessionToken) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startDownloads(this) // the queue resumes when the app opens after it was killed mid-download
        remotePage = remote()
        browsePage = browse()
        tabs = listOf(tab(R.drawable.p_remote, R.string.tab_remote, false), tab(R.drawable.p_browse, R.string.tab_browse, true))
        setContentView(column(
            FrameLayout(this).apply { addView(remotePage); addView(browsePage) }.sized(-1, 0, 1f),
            divider(),
            row(*tabs.toTypedArray()).apply { setBackgroundColor(PANEL) }.sized(-1, 64),
        ).apply { setBackgroundColor(BG) })
        watch = CarWatch(car) { p ->
            status.show(getString(when {
                p.carOpen && p.on && p.title != null -> R.string.video_sent
                p.carOpen -> R.string.car_on
                else -> R.string.car_off
            }))
            status.setTextColor(if (p.carOpen && p.on && p.title != null) ICE else INK2)
            player.show(p, installWarningNow())
            map.show()
            mini.show(p)
            if (signingIn) mini.view.visibility = View.GONE
        }
        open(savedInstanceState?.getBoolean("browsing") ?: false)
        checkSignIn()
        // Audio-only turned on in the car: the car can't ask for location, so the phone does on its next launch.
        if (savedInstanceState == null && flag(this, "audioWhileMoving")) requestLocation()
    }

    private fun tab(icon: Int, name: Int, browse: Boolean) = column(icon(icon), label(getString(name), 13f).sized(-2, -2, top = 3)).apply {
        gravity = Gravity.CENTER
        background = pressable(null, 0)
        isFocusable = true
        setOnClickListener { open(browse) }
    }.sized(0, -1, 1f)

    private fun open(browse: Boolean) {
        browsing = browse
        remotePage.visibility = if (browse) View.GONE else View.VISIBLE
        browsePage.visibility = if (browse) View.VISIBLE else View.GONE
        tabs.forEachIndexed { i, t ->
            val on = (i == 1) == browse
            t.isSelected = on
            val c = if (on) ICE else INK2
            ((t as ViewGroup).getChildAt(0) as android.widget.ImageView).imageTintList = tint(c)
            (t.getChildAt(1) as android.widget.TextView).setTextColor(c)
        }
    }

    private fun downloadsButton() = iconButton(R.drawable.p_dl, R.string.dl_title) { startActivity(Intent(this, DownloadsActivity::class.java)) }

    private fun remote(): View {
        status = label("", 13f, INK2)
        player = PlayerSection(this, car) { open(true) }
        map = MapControls(this, big = false)
        return column(
            row(
                android.widget.ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }.sized(32, 32),
                column(label(getString(R.string.app_title), 24f, face = Face.HEAD), status.sized(-2, -2, top = 2)).sized(0, -2, 1f, start = 10),
                downloadsButton(), iconButton(R.drawable.p_gear, R.string.settings) { startActivity(Intent(this, SettingsActivity::class.java)) },
            ).pad(16, 0, 4, 0).sized(-1, 56),
            android.widget.ScrollView(this).apply {
                isFillViewport = true
                addView(column(player.view, divider(), map.view.apply { setBackgroundColor(PANEL) }.sized(-1, 0, 1f)), ViewGroup.LayoutParams(-1, -2))
            }.sized(-1, 0, 1f),
        )
    }

    private fun browse(): View {
        mini = MiniPlayer(this, car)
        val offline = offlineView(this)
        sources = Segments(this, listOf("YouTube", getString(R.string.youtube_music)), 0, 48, 15f) { web.loadUrl(if (it == 1) MUSIC_HOME else "https://m.youtube.com") }
        signIn = row(
            icon(R.drawable.p_user), label(getString(R.string.banner_text), 14f).sized(0, -2, 1f, start = 8),
            label(getString(R.string.banner_signin), 16f, ICE, Face.BOLD).pad(10, 0).apply {
                gravity = Gravity.CENTER
                background = pressable(null)
                setOnClickListener { web.loadUrl(SIGN_IN_URL) }
            }.sized(-2, 48),
            iconButton(R.drawable.p_x, R.string.close, 48, 20) { closeBanner(prefs(this)); checkSignIn() },
        ).pad(12, 8, 0, 8).apply { setBackgroundColor(PANEL) }
        val retrying = object : OfflineRetry(this, offline) {
            override fun onLoaded(view: WebView) {
                if (isMusicUrl(view.url)) { view.evaluateJavascript(MUSIC_PHONE_JS, null); return checkSignIn() }
                view.evaluateJavascript(PHONE_JS, null)
                view.evaluateJavascript(phoneDownloadJs(getString(R.string.dl_download), getString(R.string.dl_already)), null)
                checkSignIn()
            }

            // Every main-frame navigation, page loads and in-page ones alike.
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                signingIn = isCarSignIn(url)
                if (!signingIn) sources.select(if (isMusicUrl(url)) 1 else 0)
            }
        }.also { client = it }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
            settings.mediaPlaybackRequiresUserGesture = true // no autoplay on the phone; PHONE_JS pauses the rest
            addJavascriptInterface(Remote(), "remote")
            webViewClient = retrying
            // No sign-in required: the page's own "Sign in" leads to accounts.google.com in this WebView.
            loadUrl("https://m.youtube.com")
        }
        return column(
            row(sources.sized(0, 48, 1f), downloadsButton()).pad(12, 0, 4, 0).sized(-1, 56),
            signIn,
            FrameLayout(this).apply { addView(web); addView(offline) }.sized(-1, 0, 1f),
            mini.view,
        )
    }

    /** What the pages call (PHONE_JS, MUSIC_PHONE_JS, phoneDownloadJs), off the main thread. */
    private inner class Remote {
        /** Sends [url]'s video to the car; false when it has no video id (the page then follows the link). */
        @JavascriptInterface
        fun cast(url: String): Boolean {
            val id = videoIdFromUrl(url)?.let { if (isMusicUrl(url)) MUSIC_PREFIX + it else it } ?: return false
            runOnUiThread {
                toast(if (carPlaying()) R.string.video_sent else R.string.video_saved)
                car.transportControls.playFromMediaId(id, null)
            }
            return true
        }

        /** The ids a card shows with a tick, comma-joined (spec phone-download-button, PDB-03). */
        @JavascriptInterface
        fun downloaded(): String = downloadedIds(loadDownloads(this@LoginActivity)).joinToString(",")

        /** A card's download button: queues [url]'s video; true when it is now in Downloads (PDB-02, PDB-04). */
        @JavascriptInterface
        fun download(url: String): Boolean {
            val ctx = this@LoginActivity
            val action = cardTap(url, loadDownloads(ctx), System.currentTimeMillis())
            if (action is Submit.Queue) {
                // The rule decided on one read; the store adds it again under its lock, as Share does.
                val id = action.id
                updateDownloads(ctx) { list -> enqueue(list, id, System.currentTimeMillis()).first }
                startDownloads(ctx)
            }
            val said = when (action) { is Submit.Queue -> R.string.dl_added; Submit.Already -> R.string.dl_already; else -> return false }
            runOnUiThread { toast(said) }
            return true
        }
    }

    private fun toast(text: Int) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        checkSignIn()
        watch.start()
    }

    override fun onPause() {
        super.onPause()
        watch.stop()
        CookieManager.getInstance().flush()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("browsing", browsing)
    }

    // In Browse, back goes through the pages, then to the Remote.
    @Deprecated("Activity's back, still called while the app does not opt into predictive back")
    override fun onBackPressed() {
        if (!browsing) super.onBackPressed() else if (web.canGoBack()) web.goBack() else open(false)
    }

    // SAPISID is the cookie Google sets on sign-in (as in MediaService). On sign-in: toast, and the car reloads signed in.
    private fun checkSignIn() {
        val signedIn = "SAPISID=" in CookieManager.getInstance().getCookie("https://m.youtube.com").orEmpty()
        val p = prefs(this)
        if (signInChanged(p, signedIn)) {
            toast(R.string.signed_in_toast)
            carLink?.reload()
        }
        signIn.visibility = if (bannerShown(signedIn, bannerClosed(p))) View.VISIBLE else View.GONE
        // The car's wrong-install notification needs this (Android 13+); asked once, when the warning it serves shows.
        if (installWarningNow() && android.os.Build.VERSION.SDK_INT >= 33 && !p.getBoolean("notifAsked", false) &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            p.edit().putBoolean("notifAsked", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    override fun onDestroy() {
        client?.release()
        web.destroy() // e.g. on rotation: the old page must not keep loading in the background
        super.onDestroy()
    }
}
