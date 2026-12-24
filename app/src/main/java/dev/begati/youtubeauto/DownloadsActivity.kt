package dev.begati.youtubeauto

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.format.Formatter
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.SearchView
import android.widget.TextView

/**
 * Phone "Baixados" screen (spec offline-download): space used on top; every download, newest first, with thumbnail,
 * title, MB and state; "Apagar" on each, "Tentar de novo" on failed ones. Framework views, no AppCompat.
 * On top, "Buscar ou colar link" (spec phone-download): a link queues its video, other text searches YouTube and the
 * results take the list's place, each with "Baixar" or its state, until the field is cleared.
 * ponytail: re-reads the list every second while open (states change live); a listener if it ever shows up in a profile.
 */
class DownloadsActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val thumbs = HashMap<String, android.graphics.Bitmap?>()
    private lateinit var total: TextView
    private lateinit var busy: ProgressBar
    private lateinit var space: ProgressBar
    private lateinit var field: SearchView
    private lateinit var rows: ArrayAdapter<Any>
    // The search on screen: null shows the downloads; an empty list is a page with no videos.
    private var results: List<SearchResult>? = null
    private var searching = false
    // Bumped by each new search and by clearing: an answer that arrives for an older one is dropped.
    private var searchGen = 0
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1_000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.dl_title)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        total = TextView(this).apply {
            setPadding(dp(16), dp(12), dp(16), dp(12))
            textSize = 16f
        }
        space = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        busy = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply { visibility = View.GONE }
        field = SearchView(this).apply {
            isIconifiedByDefault = false
            queryHint = getString(R.string.dl_search_hint)
            setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(text: String): Boolean {
                    submit(text)
                    return true
                }
                override fun onQueryTextChange(text: String): Boolean {
                    if (text.isEmpty()) showList() // the clear button, or the text erased: the downloads again (PD-10)
                    return true
                }
            })
        }
        rows = object : ArrayAdapter<Any>(this, 0) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup) = when (val item = getItem(position)!!) {
                is SearchResult -> resultRow(item)
                else -> row(item as Download)
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(field, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(8), dp(8), dp(8), 0) })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                // The header's text keeps its 16 dp inset, in line with the thumbnails; the spinner sits before it.
                addView(busy, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(16) })
                addView(total)
            })
            // Downloads against what they could still take: the free space on the disk they go to.
            addView(space, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), dp(8)) })
            addView(ListView(this@DownloadsActivity).apply { adapter = rows }, LinearLayout.LayoutParams(-1, -1))
        })
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    override fun onNavigateUp(): Boolean {
        finish()
        return true
    }

    // Back with results on screen clears the search first; a second Back leaves (design: Search field).
    @Deprecated("Activity's back, still called while the app does not opt into predictive back")
    override fun onBackPressed() {
        if (results != null || searching || failed) field.setQuery("", false) else super.onBackPressed()
    }

    private fun submit(text: String) {
        field.clearFocus() // hides the keyboard
        when (val action = submitAction(text, loadDownloads(this), System.currentTimeMillis())) {
            is Submit.Queue -> {
                // The rule decided on one read; the store adds it again under its lock, as Share does.
                val id = action.id
                updateDownloads(this) { list -> enqueue(list, id, System.currentTimeMillis()).first }
                startDownloads(this)
                field.setQuery("", false) // back to the list, the new row on top (PD-02)
            }
            Submit.Already -> android.widget.Toast.makeText(this, R.string.dl_already, android.widget.Toast.LENGTH_SHORT).show()
            is Submit.Search -> search(action.query)
            Submit.Nothing -> {}
        }
    }

    private fun search(query: String) {
        val gen = ++searchGen
        searching = true
        failed = false
        results = null
        refresh()
        Thread {
            val found = runCatching { searchVideos(query) }
                .onFailure { android.util.Log.w("YTAuto", "search failed", it) }.getOrNull()
            handler.post {
                if (gen != searchGen || isDestroyed) return@post
                searching = false
                results = found
                if (found == null) failed = true
                refresh()
            }
        }.start()
    }

    // The last search failed: the header says so until the next search or the field is cleared (PD-08).
    private var failed = false

    private fun showList() {
        searchGen++
        searching = false
        failed = false
        results = null
        refresh()
    }

    private fun refresh() {
        // A finished video whose file vanished leaves the list (and the total) for good, its thumbnail with it.
        val exists = { id: String -> downloadFile(this, id).exists() }
        val list = loadDownloads(this).let { all -> withFiles(all, exists).also { kept -> (all - kept.toSet()).forEach { deleteDownload(this, it.id) } } }
            .sortedByDescending { it.addedAt }
        downloads = list
        busy.visibility = if (searching) View.VISIBLE else View.GONE
        val found = results
        total.text = when {
            searching -> getString(R.string.dl_searching)
            failed -> getString(R.string.dl_search_failed)
            found == null -> {
                val used = totalMb(list) * 1_000_000
                val free = downloadsDir(this).usableSpace
                space.progress = (used * 1000 / maxOf(1, used + free)).toInt()
                getString(R.string.dl_total, Formatter.formatShortFileSize(this, used), Formatter.formatShortFileSize(this, free))
            }
            found.isEmpty() -> getString(R.string.dl_search_empty)
            else -> ""
        }
        total.visibility = if (total.text.isEmpty()) View.GONE else View.VISIBLE
        space.visibility = if (!searching && !failed && found == null) View.VISIBLE else View.GONE
        rows.clear()
        rows.addAll(if (searching || failed) emptyList<Any>() else found ?: list)
    }

    // The list as the last refresh read it: a result row shows its video's state from it (PD-07).
    private var downloads = emptyList<Download>()

    private fun row(d: Download): View {
        // Size: the finished file, or what the .part files hold so far.
        val bytes = if (d.state == State.DONE) d.bytes
            else downloadFile(this, d.id, "video.part").length() + downloadFile(this, d.id, "audio.part").length()
        val status = statusLabel(d) { id, arg -> getString(id, arg) }
        val text = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = d.title.ifEmpty { d.id }
                textSize = 16f
                maxLines = 2
            })
            addView(TextView(context).apply { text = getString(R.string.dl_size, mb(bytes), status) })
            addView(LinearLayout(context).apply {
                if (d.state == State.FAILED) addView(button(R.string.dl_retry) {
                    updateDownloads(this@DownloadsActivity) { retry(it, d.id, System.currentTimeMillis()) }
                    startDownloads(this@DownloadsActivity)
                })
                addView(button(R.string.dl_delete) { deleteDownload(this@DownloadsActivity, d.id) })
            })
        }
        return LinearLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply {
                setImageBitmap(thumbs.getOrPut(d.id) { BitmapFactory.decodeFile(downloadFile(context, d.id, "jpg").path) })
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, LinearLayout.LayoutParams(dp(128), dp(72)).apply { marginEnd = dp(12) })
            addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    // A search result: the download row's layout, with "Canal · 4:12" and "Baixar" or the video's state (PD-04, PD-06).
    private fun resultRow(r: SearchResult): View {
        val state = resultState(r.id, downloads) { id, arg -> getString(id, arg) }
        val text = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = r.title
                textSize = 16f
                maxLines = 2
            })
            addView(TextView(context).apply { text = listOf(r.channel, durationText(r.seconds)).filter { it.isNotEmpty() }.joinToString(" · ") })
            // Wrapped like "Apagar" in a download row, so both sit at the same place.
            if (state == null) addView(button(R.string.dl_download) {
                updateDownloads(this@DownloadsActivity) { list -> enqueue(list, r.id, System.currentTimeMillis()).first }
                startDownloads(this@DownloadsActivity)
            }, LinearLayout.LayoutParams(-2, -2))
            else addView(TextView(context).apply {
                text = state
                minHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
            })
        }
        return LinearLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply {
                setImageBitmap(thumbs[r.id])
                scaleType = ImageView.ScaleType.CENTER_CROP
                if (r.id !in thumbs && r.thumb != null) loadThumb(r.id, r.thumb)
            }, LinearLayout.LayoutParams(dp(128), dp(72)).apply { marginEnd = dp(12) })
            addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    // A result's thumbnail, fetched once; the next refresh draws it (null stays: a failed one is not asked again).
    private fun loadThumb(id: String, url: String) {
        thumbs[id] = null
        Thread {
            val bmp = runCatching { java.net.URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
            handler.post { thumbs[id] = bmp }
        }.start()
    }

    private fun button(label: Int, click: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        setText(label)
        setOnClickListener {
            click()
            refresh()
        }
    }
}
