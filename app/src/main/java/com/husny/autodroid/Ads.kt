package com.husny.autodroid

import android.content.Context
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Keeps ads out of other websites with the lists of assets/ads/sources.txt: those that came with the app, and newer ones when the car connects. */
internal object Ads {
    private const val DAYS = 4 * 24 * 3_600_000L
    private var rules: AdRules? = null

    /** Reads the lists the first time, which takes a second or two: not for the main thread. */
    @Synchronized
    fun rules(ctx: Context): AdRules = rules ?: AdRules { open(ctx) }.also { rules = it }

    fun ready() = rules
    fun prepare(ctx: Context) { if (rules == null) work.execute { rules(ctx) } }

    private val work = Executors.newSingleThreadExecutor()

    /** [what] of the rules, off the main thread; [then] on it, if there is anything. */
    fun look(ctx: Context, what: (AdRules) -> String, then: (String) -> Unit) = work.execute { what(rules(ctx)).let { if (it.isNotEmpty()) ctx.mainExecutor.execute { then(it) } } }

    private fun file(ctx: Context) = File(ctx.filesDir, "ads.gz")

    private fun open(ctx: Context): Sequence<String> {
        // An update of the app brings newer ones than those fetched before it.
        val own = file(ctx).takeIf { it.lastModified() > ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime }
        return sequence { GZIPInputStream((own?.inputStream() ?: ctx.assets.open("ads/lists.bin")).buffered()).bufferedReader().use { yieldAll(it.lineSequence()) } }
    }

    private val renewing = AtomicBoolean()

    /** The car has connected: fetches new lists (2 MB, a car seldom has Wi-Fi) if those here are over four days old. They count from the next start on. */
    fun renew(ctx: Context) {
        if (due(maxOf(file(ctx).lastModified(), ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime), System.currentTimeMillis()) && Settings.on(ctx, "skipAds") && renewing.compareAndSet(false, true))
            thread { fetch(ctx); renewing.set(false) }
    }

    fun due(from: Long, now: Long) = now - from !in 0 until DAYS

    private fun fetch(ctx: Context) {
        val file = file(ctx)
        val part = File(ctx.filesDir, "ads.part")
        runCatching {
            GZIPOutputStream(part.outputStream()).bufferedWriter().use { out ->
                for (url in ctx.asset("ads/sources.txt").split('\n').filter(String::isNotBlank)) {
                    val http = connect(url)
                    var lines = 0
                    http.inputStream.bufferedReader().useLines { all -> all.forEach { l -> if ((!l.startsWith("!") || l.startsWith("!#")) && "#+js(" !in l) { out.write(l); out.write("\n"); lines++ } } }
                    // A page that says something else, or half a list, is worse than an old one.
                    if (http.responseCode != 200 || lines < 100) throw IOException("$url: ${http.responseCode}, $lines lines")
                }
            }
            if (!part.renameTo(file)) throw IOException("no room")
        }.onFailure { part.delete(); Log.i("Autodroid", "no new ad lists: $it") }
    }

    /** A window or page that a site at [from] opens without being asked for it. [link]: what the finger is on. */
    fun unwanted(address: String, from: String, link: String?): Boolean {
        val site = AdRules.hostOf(from.lowercase())
        if (AdRules.root(AdRules.hostOf(address.lowercase())) == AdRules.root(site)) return false
        return link != null && link != address || ready()?.stop(address, AdRules.POPUP, site) != null
    }

    /** The answer for something the lists stop; null: let it through. On a thread of the WebView. */
    fun answer(ctx: Context, r: WebResourceRequest, page: String): WebResourceResponse? {
        val url = r.url.toString()
        if (r.isForMainFrame || !url.startsWith("http")) return null
        fun header(name: String) = r.requestHeaders.entries.find { it.key.equals(name, ignoreCase = true) }?.value
        val from = AdRules.hostOf((header("Referer") ?: page).lowercase()).ifEmpty { AdRules.hostOf(page.lowercase()) }
        val type = AdRules.type(r.url.path.orEmpty(), header("Accept").orEmpty(), header("Range") != null)
        val stop = rules(ctx).stop(url, type, from) ?: return null
        // Many players don't start without this one, whether or not a list says so.
        val name = if (r.url.path.orEmpty().endsWith("/ima3.js")) "google-ima" else stop.stub.orEmpty()
        val script = STUBS.entries.find { name.startsWith(it.key) }?.value
        return when {
            script != null -> nothing("application/javascript", ctx.assets.open("ads/$script.js"))
            type == AdRules.FRAME -> nothing("text/html", "<script>parent.postMessage('car-stopped','*')</script>".byteInputStream()) // see site.js
            type == AdRules.IMAGE -> nothing("image/gif", DOT.inputStream())
            type == AdRules.STYLE -> nothing("text/css")
            type and AdRules.SCRIPT != 0 -> nothing("application/javascript")
            else -> nothing("text/plain")
        }
    }

    private fun nothing(type: String, body: InputStream = ByteArray(0).inputStream()) = WebResourceResponse(type, "utf-8", 200, "OK", mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"), body)

    // Players wait for these scripts to say that there is no ad. By uBlock Origin and Mozilla, see README.
    private val STUBS = mapOf("google-ima" to "google-ima", "googletagservices" to "googletagservices_gpt", "googlesyndication" to "googlesyndication_adsbygoogle", "google-analytics" to "google-analytics_analytics")
    private val DOT = byteArrayOf(71, 73, 70, 56, 57, 97, 1, 0, 1, 0, -128, 0, 0, 0, 0, 0, -1, -1, -1, 33, -7, 4, 1, 0, 0, 0, 0, 44, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 1, 68, 0, 59)
}
