package com.husny.autodroid

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.format.Formatter
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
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
    private lateinit var field: EditText
    private lateinit var clear: View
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        total = label("", 14f, INK2, Face.LIGHT)
        space = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; bar(this, INK2) }
        busy = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply { visibility = View.GONE; indeterminateTintList = tint(ICE) }
        clear = iconButton(R.drawable.p_x, R.string.map_clear, 48, 18, color = INK2) { field.setText("") }.apply { visibility = View.GONE }
        field = EditText(this).apply {
            setHint(R.string.dl_search_hint)
            setHintTextColor(INK2)
            setTextColor(INK)
            textSize = 16f
            typeface = resources.getFont(Face.BODY.font)
            background = null
            setSingleLine()
            setPadding(10.px, 0, 0, 0)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> submit(text.toString()); true }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable) {
                    clear.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
                    if (s.isEmpty()) showList() // the clear button, or the text erased: the downloads again (PD-10)
                }
                override fun beforeTextChanged(s: CharSequence, i: Int, c: Int, n: Int) {}
                override fun onTextChanged(s: CharSequence, i: Int, b: Int, c: Int) {}
            })
        }
        rows = object : ArrayAdapter<Any>(this, 0) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup) = when (val item = getItem(position)!!) {
                is SearchResult -> resultRow(item)
                else -> row(item as Download)
            }
        }
        val list = ListView(this).apply { adapter = rows; divider = null; selector = android.graphics.drawable.ColorDrawable(0) }
        val (none, hint) = DOWNLOADS_EMPTY
        empty = column(icon(R.drawable.p_dl, 32, INK2), label(getString(none), 24f, face = Face.HEAD).sized(-1, -2, top = 10), label(getString(hint), 15f, INK2, Face.LIGHT).sized(-1, -2, top = 6)).pad(24, 16)
        phoneScreen(R.string.dl_title, column(
            row(icon(R.drawable.p_browse, 22, INK2), field.sized(0, -1, 1f), clear).apply { background = box(RAISED) }.pad(14, 0, 0, 0).sized(-1, 56, start = 0).apply {
                (layoutParams as LinearLayout.LayoutParams).run { marginStart = 16.px; marginEnd = 16.px; topMargin = 4.px; bottomMargin = 8.px }
            },
            row(busy.sized(-2, -2), total.sized(0, -2, 1f)).pad(16, 4, 16, 6),
            // Downloads against what they could still take: the free space on the disk they go to.
            space.sized(-1, 4).apply { (layoutParams as LinearLayout.LayoutParams).run { marginStart = 16.px; marginEnd = 16.px; bottomMargin = 10.px } },
            empty, list.sized(-1, 0, 1f),
        ), scroll = false)
        field.clearFocus()
    }

    private lateinit var empty: View

    private fun bar(b: ProgressBar, color: Int) {
        b.progressDrawable = android.graphics.drawable.LayerDrawable(arrayOf(box(LINE, 2), android.graphics.drawable.ClipDrawable(box(color, 2), Gravity.START, 1))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    // Back with results on screen clears the search first; a second Back leaves (design: Search field).
    @Deprecated("Activity's back, still called while the app does not opt into predictive back")
    override fun onBackPressed() {
        if (results != null || searching || failed) field.setText("") else super.onBackPressed()
    }

    private fun submit(text: String) {
        field.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
        when (val action = submitAction(text, loadDownloads(this), System.currentTimeMillis())) {
            is Submit.Queue -> {
                // The rule decided on one read; the store adds it again under its lock, as Share does.
                val id = action.id
                updateDownloads(this) { list -> enqueue(list, id, System.currentTimeMillis()).first }
                startDownloads(this)
                field.setText("") // back to the list, the new row on top (PD-02)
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
                .onFailure { android.util.Log.w("Autodroid", "search failed", it) }.getOrNull()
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
        empty.visibility = if (!searching && !failed && found == null && list.isEmpty()) View.VISIBLE else View.GONE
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
        val running = d.state == State.RUNNING
        return item(d.id, column(
            label(d.title.ifEmpty { d.id }, 15f, lines = 2),
            label(getString(R.string.dl_size, mb(bytes), status), 13f, if (d.state == State.FAILED) WARN else if (running) ICE else INK2, Face.LIGHT).sized(-1, -2, top = 4),
            if (running) ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; bar(this, ICE); progress = d.progress }.sized(-1, 4, top = 7) else null,
        ), listOfNotNull(
            if (d.state == State.FAILED) iconButton(R.drawable.p_retry, R.string.dl_retry) {
                updateDownloads(this) { retry(it, d.id, System.currentTimeMillis()) }
                startDownloads(this)
                refresh()
            } else null,
            iconButton(R.drawable.p_trash, R.string.dl_delete) {
                confirm(getString(R.string.dl_delete_ask, d.title.ifEmpty { d.id }), R.string.dl_delete) { deleteDownload(this, d.id); refresh() }
            },
        ))
    }

    // One line of either list: thumbnail, text, buttons.
    private fun item(id: String, text: View, buttons: List<View>) = row(
        ImageView(this).apply {
            setImageBitmap(thumbs.getOrPut(id) { BitmapFactory.decodeFile(downloadFile(context, id, "jpg").path) })
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = box(0xFF2B2E31.toInt(), 6)
            clipToOutline = true
        }.sized(104, 59),
        text.sized(0, -2, 1f, start = 12), *buttons.toTypedArray(),
    ).pad(16, 10, 4, 10).apply { minimumHeight = 88.px }

    // A search result: the download row's layout, with "Canal · 4:12" and "Baixar" or the video's state (PD-04, PD-06).
    private fun resultRow(r: SearchResult): View {
        val state = resultState(r.id, downloads) { id, arg -> getString(id, arg) }
        if (r.id !in thumbs && r.thumb != null) loadThumb(r.id, r.thumb)
        val about = listOf(r.channel, durationText(r.seconds), state.orEmpty()).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
        return item(r.id, column(label(r.title, 15f, lines = 2), label(about, 13f, INK2, Face.LIGHT, 2).sized(-1, -2, top = 4)), listOf(
            if (state == null) iconButton(R.drawable.p_dl, R.string.dl_download) {
                updateDownloads(this) { list -> enqueue(list, r.id, System.currentTimeMillis()).first }
                startDownloads(this)
                refresh()
            } else icon(R.drawable.p_check, 24, ICE).pad(12).sized(48, 48),
        ))
    }

    // A result's thumbnail, fetched once; the next refresh draws it (null stays: a failed one is not asked again).
    private fun loadThumb(id: String, url: String) {
        thumbs[id] = null
        Thread {
            val bmp = runCatching { java.net.URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
            handler.post { thumbs[id] = bmp }
        }.start()
    }
}
