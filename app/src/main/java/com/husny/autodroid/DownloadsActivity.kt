package com.husny.autodroid

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.Formatter
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.concurrent.thread

/** The downloads on the phone, and a field for more: a link goes on the list, other words are looked for on YouTube. */
class DownloadsActivity : Activity() {
    /** What is under the field. */
    private sealed class Below {
        object Mine : Below()
        object Searching : Below()
        object Failed : Below()
        class Results(val found: List<Found>) : Below()
    }

    private var below: Below = Below.Mine
    private var clips = Clips()
    private var turn = 0 // of the searches: an answer for an older one comes too late
    private val pictures = HashMap<String, Bitmap?>()

    private lateinit var field: EditText
    private lateinit var clear: View
    private lateinit var busy: View
    private lateinit var head: TextView
    private lateinit var disk: ProgressBar
    private lateinit var empty: View

    private val rows = object : BaseAdapter() {
        private val items get() = when (val b = below) { is Below.Results -> b.found; Below.Mine -> clips.all; else -> emptyList() }
        override fun getCount() = items.size
        override fun getItem(i: Int): Any = items[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup) = when (val item = getItem(i)) { is Found -> result(item); else -> clip(item as Clip) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        field = EditText(this).apply {
            setHint(R.string.find_or_paste)
            setHintTextColor(INK2)
            setTextColor(INK)
            textSize = 16f
            typeface = resources.getFont(Face.BODY.font)
            background = null
            isSingleLine = true
            setPadding(10.px, 0, 0, 0)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> submit(text.toString().trim()); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable) {
                    clear.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
                    if (s.isEmpty()) { turn++; show(Below.Mine) }
                }
            })
        }
        clear = iconButton(R.drawable.p_x, R.string.clear, 48, 18, color = INK2) { field.setText("") }.apply { visibility = View.GONE }
        busy = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply { indeterminateTintList = tint(ACCENT) }
        head = label("", 14f, INK2, Face.LIGHT)
        disk = bar(INK2, 1000)
        empty = column(
            icon(R.drawable.p_dl, 32, INK2), label(getString(R.string.no_downloads), 24f, face = Face.HEAD).sized(-1, -2, top = 10),
            label(getString(R.string.no_downloads_hint), 15f, INK2, Face.LIGHT).sized(-1, -2, top = 6),
        ).pad(24, 16)
        val list = ListView(this).apply { adapter = rows; divider = null; selector = ColorDrawable(0) }
        fun <T : View> T.margins(top: Int, bottom: Int) = apply { (layoutParams as LinearLayout.LayoutParams).setMargins(16.px, top.px, 16.px, bottom.px) }
        phoneScreen(R.string.downloads, column(
            row(icon(R.drawable.p_browse, 22, INK2), field.sized(0, -1, 1f), clear).apply { background = box(RAISED) }.pad(14, 0, 0, 0).sized(-1, 56).margins(4, 8),
            row(busy.sized(-2, -2), head.sized(0, -2, 1f)).pad(16, 4, 16, 6), disk.sized(-1, 4).margins(0, 10), empty, list.sized(-1, 0, 1f),
        ), scroll = false)
        field.clearFocus()
    }

    private fun bar(color: Int, of: Int) = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = of
        progressDrawable = LayerDrawable(arrayOf(box(LINE, 2), ClipDrawable(box(color, 2), Gravity.START, ClipDrawable.HORIZONTAL))).apply { setId(0, android.R.id.background); setId(1, android.R.id.progress) }
    }

    // ---- the list, which changes while a download runs

    private val changed: () -> Unit = { runOnUiThread(::read) }

    override fun onResume() {
        super.onResume()
        Shelf.watch(changed)
        // What was deleted outside the app is gone from the list, with its picture.
        val here = Shelf.read(this).existing { Shelf.has(this, it) }
        Shelf.read(this).all.filter { here[it.id] == null }.forEach { Shelf.delete(this, it.id) }
        read()
    }

    override fun onPause() {
        super.onPause()
        Shelf.unwatch(changed)
    }

    private fun read() {
        clips = Clips(Shelf.read(this).all.sortedByDescending { it.since })
        show(below)
    }

    private fun show(what: Below) {
        below = what
        val mine = what === Below.Mine
        fun View.on(on: Boolean) { visibility = if (on) View.VISIBLE else View.GONE }
        busy.on(what === Below.Searching)
        disk.on(mine)
        empty.on(mine && clips.all.isEmpty())
        head.text = when (what) {
            Below.Searching -> getString(R.string.searching)
            Below.Failed -> getString(R.string.search_failed)
            is Below.Results -> if (what.found.isEmpty()) getString(R.string.search_empty) else ""
            Below.Mine -> {
                val used = clips.megabytes * 1_000_000
                val free = Shelf.folder(this).usableSpace
                disk.progress = (used * 1000 / maxOf(1, used + free)).toInt()
                getString(R.string.disk, Formatter.formatShortFileSize(this, used), Formatter.formatShortFileSize(this, free))
            }
        }
        head.on(head.text.isNotEmpty())
        rows.notifyDataSetChanged()
    }

    // ---- the field

    private fun submit(words: String) {
        field.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
        val id = Links.typed(words)
        if (words.isEmpty()) return
        if (id == null) return search(words)
        val asked = Shelf.ask(this, id)
        if (asked == Asked.ADDED) field.setText("") else toast(asked.text)
    }

    private fun search(words: String) {
        val mine = ++turn
        show(Below.Searching)
        thread {
            val found = runCatching { YouTube.search(words) }.onFailure { Log.w("Autodroid", "search", it) }.getOrNull()
            runOnUiThread { if (mine == turn && !isDestroyed) show(found?.let(Below::Results) ?: Below.Failed) }
        }
    }

    @Deprecated("Android's own way back")
    override fun onBackPressed() { if (below === Below.Mine) super.onBackPressed() else field.setText("") }

    // ---- rows

    private fun line(id: String, text: View, vararg buttons: View?) = row(
        ImageView(this).apply {
            setImageBitmap(pictures.getOrPut(id) { Now.file(Shelf.file(this@DownloadsActivity, id, "jpg"), 320) })
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = box(0xFF2B2E31.toInt(), 6)
            clipToOutline = true
        }.sized(104, 59), text.sized(0, -2, 1f, start = 12), *buttons,
    ).pad(16, 10, 4, 10).apply { minimumHeight = 88.px }

    private fun clip(c: Clip): View {
        val running = c.stage == Stage.RUNNING
        // Its picture comes with the first bytes.
        if (pictures[c.id] == null) pictures.remove(c.id)
        val bytes = if (c.stage == Stage.DONE) c.bytes else listOf(Shelf.VIDEO_PART, Shelf.AUDIO_PART).sumOf { Shelf.file(this, c.id, it).length() }
        val state = getString(R.string.size, megabytes(bytes), c.state { id, with -> getString(id, with) })
        val text = column(
            label(c.name, 15f, lines = 2), label(state, 13f, if (c.stage == Stage.FAILED) WARN else if (running) ACCENT else INK2, Face.LIGHT).sized(-1, -2, top = 4),
            if (running) bar(ACCENT, 100).apply { progress = c.percent }.sized(-1, 4, top = 7) else null,
        )
        return line(
            c.id, text,
            if (c.stage == Stage.FAILED) iconButton(R.drawable.p_retry, R.string.again) { Shelf.ask(this, c.id) } else null,
            iconButton(R.drawable.p_trash, R.string.delete) { confirm(getString(R.string.delete_ask, c.name), R.string.delete) { Shelf.delete(this, c.id) } },
        )
    }

    private fun result(f: Found): View {
        val known = clips.known(f.id)
        if (f.id !in pictures) picture(f)
        val about = listOf(f.channel, clock(f.seconds), known?.state { id, with -> getString(id, with) }.orEmpty()).filter(String::isNotEmpty).joinToString(DOT)
        return line(
            f.id, column(label(f.title, 15f, lines = 2), label(about, 13f, INK2, Face.LIGHT, 2).sized(-1, -2, top = 4)),
            if (known == null) iconButton(R.drawable.p_dl, R.string.download) { Shelf.ask(this, f.id) } else icon(R.drawable.p_check, 24, ACCENT).pad(12).sized(48, 48),
        )
    }

    private fun picture(f: Found) {
        pictures[f.id] = null
        val from = f.picture ?: return
        thread {
            val picture = runCatching { Now.picture(from) }.getOrNull() ?: return@thread
            runOnUiThread { pictures[f.id] = picture; rows.notifyDataSetChanged() }
        }
    }
}
