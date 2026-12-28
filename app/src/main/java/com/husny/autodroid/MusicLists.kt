package com.husny.autodroid

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import android.view.View
import android.widget.OverScroller
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.json.JSONObject

/** The covers of the lists, at the size they are drawn. Loaded by a few threads that end when idle, the last one asked for first. */
internal object Covers {
    class Cover(val bitmap: Bitmap) { val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) } }

    private val kept = object : LruCache<String, Cover>(16 shl 20) { override fun sizeOf(key: String, value: Cover) = value.bitmap.allocationByteCount }
    private val asked = HashMap<String, Long>()
    private val threads = ThreadPoolExecutor(4, 4, 5, TimeUnit.SECONDS, object : LinkedBlockingDeque<Runnable>() { override fun offer(e: Runnable) = offerFirst(e) }).apply { allowCoreThreadTimeOut(true) }

    /** The picture at [url], [side] pixels square; null until it is there, then [then] runs. Main thread. */
    fun get(url: String, side: Int, then: () -> Unit): Cover? {
        if (url.isEmpty() || side <= 0) return null
        val key = "$side $url"
        kept[key]?.let { return it }
        val now = SystemClock.uptimeMillis()
        if (now - (asked[key] ?: -AGAIN) < AGAIN) return null
        asked[key] = now
        threads.execute {
            val cover = runCatching { Cover(square(connect(sized(url, side)).inputStream.use { it.readBytes() }, side)) }.getOrNull() ?: return@execute
            Car.app.mainExecutor.execute { kept.put(key, cover); asked.remove(key); then() }
        }
        return null
    }

    /** The largest one of [url] that is there. */
    fun any(url: String): Bitmap? = kept.snapshot().filterKeys { it.substringAfter(' ') == url }.values.maxByOrNull { it.bitmap.width }?.bitmap

    /** Google cuts its pictures to size itself. */
    fun sized(url: String, side: Int) = url.replace(Regex("=w\\d+-h\\d+"), "=w$side-h$side").replace(Regex("=s\\d+"), "=s$side")

    private fun square(bytes: ByteArray, side: Int): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        val short = minOf(o.outWidth, o.outHeight)
        val all = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = (short / side).coerceAtLeast(1).takeHighestOneBit() })!!
        val s = minOf(all.width, all.height)
        val cut = Bitmap.createBitmap(all, (all.width - s) / 2, (all.height - s) / 2, s, s)
        return if (s == side) cut else Bitmap.createScaledBitmap(cut, side, side, true)
    }

    private const val AGAIN = 30_000L // one that failed is tried again after this
}

/**
 * YouTube Music's lists in the car, drawn by the app: the start pages, playlists, albums, artists and searches. The page under it only gets their
 * contents and plays. One view that draws what is on the screen, so a long list costs no more than a short one. Fingers come through CarPage.
 */
@SuppressLint("ViewConstructor")
internal class MusicLists(ctx: Context, private val act: Act) : View(ctx) {
    interface Act {
        /** The page is to answer request [n] for [what] with [answer]. */
        fun ask(n: Int, what: String)
        fun play(song: Entry)
    }

    /** One screen, with how far it was scrolled. [root]: which of the start pages it is. */
    private class Stop(var ask: String, val title: String, val from: Entry? = null, val root: Int = -1) {
        var page: MusicPage? = null
        var chips = emptyList<Entry>()
        var filter = -1
        var failed = false
        var at = 0L // when its page came
        var y = 0f
        val sides = HashMap<Int, Float>()
        var cells: List<Cell>? = null
        var high = 0f
        val search get() = JSONObject(ask).has("query")
        /** Cover and buttons beside or over one list of songs. */
        val album get() = root < 0 && !search && (page?.let { it.play != null && it.shelves.firstOrNull()?.run { title.isEmpty() && kind == MusicShelf.Kind.SONGS } == true } ?: ALBUM.containsMatchIn(ask))
        val name get() = page?.title?.ifEmpty { null } ?: title
        val art get() = from?.art?.ifEmpty { null } ?: page?.art.orEmpty()
        val round get() = from?.round ?: ARTIST.containsMatchIn(ask)
    }

    private enum class Is { TITLE, NAME, SONG, GHOST, CARDS, CHIPS, TOP, HEAD, BUTTONS }
    /** What is drawn at [x], [y] of the content; [n]: which of the shelves that go sideways. */
    private class Cell(val what: Is, val x: Float, val y: Float, val w: Float, val h: Float, val text: String = "", val item: Entry? = null, val items: List<Entry> = emptyList(), val n: Int = -1)

    private val d = resources.displayMetrics.density
    private val rtl get() = layoutDirection == LAYOUT_DIRECTION_RTL
    private val wide get() = width / d
    private val high get() = height / d
    private val narrow get() = wide < 600
    private val tabs = listOf(R.string.home, R.string.explore, R.string.library).map(ctx::getString)

    private var stops = ArrayDeque(listOf(root(0)))
    private val stop get() = stops.last()
    val shown get() = visibility == VISIBLE
    init { visibility = GONE }

    /** The start page that is open, if one is. */
    val tab get() = stop.root
    private var song = ""
    private var accent = Color.WHITE

    // ---- where one is

    private fun root(n: Int) = roots.getOrPut(n) { Stop(JSONObject().put("browseId", ROOTS[n]).toString(), "", root = n) }

    fun browse(n: Int) {
        halt()
        if (stops.size == 1 && stop.root == n) stop.y = 0f
        stops = ArrayDeque(listOf(root(n)))
        // What is kept is there at once; an old one is asked for again meanwhile.
        if (stop.page == null || SystemClock.elapsedRealtime() - stop.at > (if (n == 2) 60_000 else FRESH)) fetch(stop)
        invalidate()
    }

    /** Opens what the page's `list()` gives for [what]. */
    fun open(what: String, title: String, from: Entry? = null) {
        halt()
        stops.addLast(Stop(what, title, from))
        fetch(stop)
        invalidate()
    }

    fun search(words: String) = open(JSONObject().put("query", words).toString(), words)

    private fun back() {
        halt()
        if (stops.size > 1) stops.removeLast()
        invalidate()
    }

    fun playing(id: String, color: Int) {
        if (id == song && color == accent) return
        song = id
        accent = color
        invalidate()
    }

    // ---- what the page tells

    private class Request(val of: Stop, val ask: String, val more: Boolean, val touch: Int)
    private val requests = LinkedHashMap<Int, Request>()
    private var count = 0
    private var touches = 0

    private fun fetch(of: Stop, more: Boolean = false) {
        if (requests.values.any { it.of === of && it.more == more && it.ask == of.ask }) return
        of.failed = false
        val n = ++count
        val r = Request(of, of.ask, more, touches)
        requests[n] = r
        if (more) of.page?.more?.let { act.ask(n, JSONObject().put("more", it).put("search", of.search).toString()) } else act.ask(n, of.ask)
        postDelayed({ if (requests[n] === r) answer(n, "") }, PATIENCE)
    }

    /** The page has begun anew: what it was asked before is lost. */
    fun ready() = requests.toMap().forEach { (n, r) -> act.ask(n, if (r.more) JSONObject().put("more", r.of.page?.more).put("search", r.of.search).toString() else r.ask) }

    fun answer(n: Int, json: String) {
        val r = requests.remove(n) ?: return
        val of = r.of
        if (r.ask != of.ask) return // another filter was chosen meanwhile
        val page = MusicPage.of(json)
        val old = of.page
        when {
            page == null -> if (old == null) of.failed = true
            r.more -> if (old != null) of.page = old.and(page)
            // Not under somebody's finger.
            old != null && (of.y > 0 || touches != r.touch) && of === stop -> return
            else -> {
                of.page = page
                of.at = SystemClock.elapsedRealtime()
                if (of.filter < 0) of.chips = page.chips
            }
        }
        of.cells = null
        invalidate()
    }

    // ---- what is where

    private fun cells(s: Stop): List<Cell> = s.cells ?: ArrayList<Cell>().also { out ->
        val page = s.page
        val album = s.album
        val left = if (narrow) 12f else 16f
        val side = album && !narrow
        val from = if (side) 264f else left
        val room = if (side) wide - 16 - 264 else wide - 2 * left
        var y = 4f
        var n = 0
        fun add(what: Is, h: Float, text: String = "", item: Entry? = null, items: List<Entry> = emptyList(), n: Int = -1) { out += Cell(what, from, y, room, h, text, item, items, n); y += h }
        fun rows(what: Is, items: List<Entry?>) {
            val columns = if (room >= 600) 2 else 1
            val each = (room - 16 * (columns - 1)) / columns
            items.forEachIndexed { i, item -> out += Cell(what, from + i % columns * (each + 16), y + i / columns * 72, each, 72f, item = item) }
            y += (items.size + columns - 1) / columns * 72
        }
        if (narrow && s.root < 0) add(Is.NAME, 44f, s.name)
        if (narrow && album) add(Is.HEAD, 112f)
        if (!side && s.root < 0 && page != null && (page.play != null || page.shuffle != null)) { add(Is.BUTTONS, 64f); y += 12 }
        if (s.chips.isNotEmpty()) { add(Is.CHIPS, 64f, items = s.chips.mapIndexed { i, c -> Entry(c.title, page = c.page, on = i == s.filter) }, n = n++); y += 12 }
        if (page == null) { if (!s.failed) rows(Is.GHOST, List(if (s.root < 0) 4 else 6) { null }) } else {
            page.top?.let { add(Is.TOP, 88f, item = it); y += 12 }
            for (shelf in page.shelves) {
                if (shelf.title.isNotEmpty()) add(Is.TITLE, 40f, shelf.title)
                when (shelf.kind) {
                    MusicShelf.Kind.SONGS -> { rows(Is.SONG, shelf.items); y += 8 }
                    MusicShelf.Kind.CARDS -> { y += 2; add(Is.CARDS, card + 60, items = shelf.items, n = n++); y += 12 }
                    MusicShelf.Kind.LINKS -> { add(Is.CHIPS, 64f, items = shelf.items, n = n++); y += 16 }
                }
            }
        }
        s.high = y + 96
        s.cells = out
    }

    private val card get() = if (narrow) 136f else 160f
    private val margin get() = if (narrow) 20f else 24f
    private fun furthest(s: Stop) = (s.high - (high - HEAD)).coerceAtLeast(0f)
    private fun chip(name: String) = pen(22f, Face.BOLD).measureText(name) / d + 48
    /** The items of a shelf that goes sideways: where each is, before it is moved. */
    private fun places(c: Cell): List<Pair<Float, Float>> {
        var x = margin
        return c.items.map { val w = if (c.what == Is.CARDS) card else chip(it.title); (x to w).also { x += w + 16 } }
    }
    private fun far(c: Cell) = places(c).lastOrNull()?.let { (x, w) -> (x + w + margin - wide).coerceAtLeast(0f) } ?: 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { for (s in stops + roots.values) s.cells = null }

    // ---- drawing, in dp; everything goes through these few, which turn it around for languages from right to left

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val pens = HashMap<Pair<Float, Face>, TextPaint>()
    private val cut = LruCache<String, String>(300)
    private val icons = HashMap<Int, android.graphics.drawable.Drawable>()

    private fun pen(size: Float, face: Face) = pens.getOrPut(size to face) { TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics); typeface = resources.getFont(face.font) } }
    private fun at(x: Float, w: Float) = (if (rtl) wide - x - w else x) * d

    private fun Canvas.write(text: String, x: Float, base: Float, room: Float, size: Float, color: Int, face: Face, middle: Boolean = false) {
        if (text.isEmpty() || room <= 0) return
        val p = pen(size, face)
        val key = "$size$face${room.toInt()} $text"
        val line = cut[key] ?: TextUtils.ellipsize(text, p, room * d, TextUtils.TruncateAt.END).toString().also { cut.put(key, it) }
        val w = p.measureText(line) / d
        p.color = color
        drawText(line, at(if (middle) x + (room - w) / 2 else x, w), base * d, p)
    }

    private fun Canvas.pill(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) {
        fill.color = color
        val l = at(x, w)
        box.set(l, y * d, l + w * d, (y + h) * d)
        drawRoundRect(box, radius * d, radius * d, fill)
    }

    private fun Canvas.icon(id: Int, x: Float, y: Float, side: Float, color: Int) {
        val i = icons.getOrPut(id) { context.getDrawable(id)!!.mutate().apply { isAutoMirrored = false } }
        i.setTint(color)
        val l = at(x, side).toInt()
        i.setBounds(l, (y * d).toInt(), l + (side * d).toInt(), ((y + side) * d).toInt())
        val turn = rtl && id == R.drawable.ic_arrow_back
        if (turn) { save(); scale(-1f, 1f, l + side * d / 2, 0f) }
        i.draw(this)
        if (turn) restore()
    }

    private fun Canvas.cover(url: String, x: Float, y: Float, side: Float, round: Boolean) {
        val radius = if (round) side / 2 else 6f
        val c = Covers.get(url, (side * d).toInt(), ::invalidate) ?: return pill(x, y, side, side, radius, GHOST)
        save()
        translate(at(x, side), y * d)
        box.set(0f, 0f, side * d, side * d)
        drawRoundRect(box, radius * d, radius * d, c.paint)
        restore()
    }

    private fun Canvas.button(icon: Int, name: String, x: Float, y: Float, w: Float, main: Boolean) {
        pill(x, y, w, 64f, 32f, if (main) LIGHT else CHIP)
        val ink = if (main) DARK else Color.WHITE
        if (w <= 64) return icon(icon, x + 18, y + 18, 28f, ink)
        val text = pen(22f, Face.BOLD).measureText(name) / d
        val from = x + ((w - text - 36) / 2).coerceAtLeast(12f)
        icon(icon, from, y + 18, 28f, ink)
        write(name, from + 36, y + 40, w - 60, 22f, ink, Face.BOLD)
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        if (width == 0) return
        val s = stop
        val cells = cells(s)
        s.y = s.y.coerceIn(0f, furthest(s))
        c.save()
        c.clipRect(0f, HEAD * d, width.toFloat(), height.toFloat())
        c.translate(0f, (HEAD - s.y) * d)
        for (cell in cells) if (cell.y + cell.h > s.y && cell.y < s.y + high - HEAD) c.cell(s, cell)
        c.restore()
        c.head(s)
        if (s.album && !narrow) c.side(s)
        val page = s.page
        if (s.failed) {
            c.message(R.string.load_failed)
            c.button(R.drawable.p_retry, context.getString(R.string.again), wide / 2 - againWide / 2, retry, againWide, true)
        } else if (page != null && page.empty) c.message(if (s.root == 2 && !YouTubeData.signedIn()) R.string.sign_in_car else R.string.list_empty)
        // The list goes on before its end is seen.
        if (page != null && page.more.isNotEmpty() && s.y > furthest(s) - 600) post { if (stop === s) fetch(s, more = true) }
    }

    private val againWide get() = (chip(context.getString(R.string.again)) + 40).coerceIn(160f, wide - 32)
    private val retry get() = (high + HEAD) / 2
    private fun Canvas.message(text: Int) = write(context.getString(text), margin, retry - 24, wide - 2 * margin, 22f, Color.WHITE, Face.BODY, middle = true)

    private fun tabPlaces(): List<Pair<Float, Float>> {
        val size = tabSize
        var x = 24f
        return tabs.map { val w = pen(size, Face.BOLD).measureText(it) / d; (x to w).also { x += w + 36 } }
    }
    // Longer in other languages: no wider than what Android Auto's four buttons leave.
    private val tabSize get() = listOf(26f, 24f, 22f, 20f).let { sizes -> sizes.find { size -> tabs.sumOf { (pen(size, Face.BOLD).measureText(it) / d).toDouble() } + 72 < wide - 24 - 316 } ?: sizes.last() }

    private fun Canvas.head(s: Stop) {
        if (s.root < 0) {
            icon(R.drawable.ic_arrow_back, 28f, 30f, 28f, Color.WHITE)
            if (!narrow) write(s.name, 88f, 55f, 380f, 28f, Color.WHITE, Face.BOLD)
        } else if (narrow) {
            val room = wide - 320
            val size = listOf(28f, 24f, 20f).let { sizes -> sizes.find { pen(it, Face.BOLD).measureText(tabs[s.root]) / d <= room } ?: 20f }
            write(tabs[s.root], 20f, 55f, room, size, Color.WHITE, Face.BOLD)
        } else tabPlaces().forEachIndexed { n, (x, w) ->
            write(tabs[n], x, 53f, w + 2, tabSize, if (n == s.root) Color.WHITE else SOFT, Face.BOLD)
            if (n == s.root) pill(x, 69f, w, 4f, 2f, Color.WHITE)
        }
    }

    /** What the buttons of an album or an artist are: name, icon, what they play. */
    private fun buttons(s: Stop): List<Triple<Int, Int, String>> {
        val page = s.page ?: return emptyList()
        val play = page.play?.takeIf { it != page.shuffle }?.let { Triple(R.string.play, R.drawable.p_play, it) }
        return listOfNotNull(play, page.shuffle?.let { Triple(R.string.shuffle, R.drawable.ic_shuffle, it) })
    }
    private fun widths(all: Int) = if (all == 0) emptyList() else listOf(148f, 64f).take(all)
    private fun Canvas.buttons(s: Stop, x: Float, y: Float) { val b = buttons(s); var at = x; b.zip(widths(b.size)).forEachIndexed { n, (what, w) -> button(what.second, context.getString(what.first), at, y, w, n == 0); at += w + 12 } }

    /** The cover and the buttons beside a playlist's songs, which stay where they are. */
    private fun Canvas.side(s: Stop) {
        cover(s.art, 48f, 90f, 176f, s.round)
        write(s.page?.about.orEmpty(), 24f, 292f, 224f, 18f, SOFT, Face.LIGHT, middle = true)
        buttons(s, 24f, 312f)
    }

    private fun Canvas.cell(s: Stop, c: Cell) {
        when (c.what) {
            Is.TITLE -> write(c.text, c.x + 8, c.y + 28, c.w - 16, 26f, Color.WHITE, Face.BOLD)
            Is.NAME -> write(c.text, margin, c.y + 28, wide - 2 * margin, 26f, Color.WHITE, Face.BOLD)
            Is.HEAD -> { cover(s.art, margin, c.y, 96f, s.round); write(s.page?.about.orEmpty(), margin + 112, c.y + 54, wide - 2 * margin - 112, 18f, SOFT, Face.LIGHT) }
            Is.BUTTONS -> buttons(s, margin, c.y)
            Is.GHOST -> { pill(c.x + 8, c.y + 8, 56f, 56f, 6f, GHOST); pill(c.x + 78, c.y + 16, 180f, 16f, 4f, GHOST); pill(c.x + 78, c.y + 42, 120f, 12f, 4f, GHOST) }
            Is.SONG -> {
                val i = c.item!!
                val plays = i.video.isNotEmpty() && i.video == song
                cover(i.art, c.x + 8, c.y + 8, 56f, i.round)
                if (plays) {
                    pill(c.x + 8, c.y + 8, 56f, 56f, if (i.round) 28f else 6f, 0x73000000)
                    listOf(16f, 26f, 12f).forEachIndexed { n, h -> pill(c.x + 25 + n * 8, c.y + 48 - h, 5f, h, 1.5f, Color.WHITE) }
                }
                val line = if (i.about.isEmpty()) c.y + 44 else c.y + 30
                write(i.title, c.x + 78, line, c.w - 86, 22f, if (plays) accent else Color.WHITE, Face.BODY)
                write(i.about, c.x + 78, c.y + 58, c.w - 86, 18f, SOFT, Face.LIGHT)
            }
            Is.TOP -> {
                val i = c.item!!
                val x = if (narrow) c.x else 24f
                val w = if (narrow) c.w else wide - 48
                pill(x, c.y, w, 88f, 12f, 0xFF161616.toInt())
                cover(i.art, x + 12, c.y + 8, 72f, i.round)
                val button = topButton(s, c)
                val room = w - 100 - 12 - (button?.let { it.second + 12 } ?: 0f)
                write(i.title, x + 100, c.y + 40, room, 24f, Color.WHITE, Face.BOLD)
                write(i.about, x + 100, c.y + 67, room, 18f, SOFT, Face.LIGHT)
                button?.let { (bx, bw) -> button(R.drawable.ic_shuffle, s.page!!.topButton!!.title, bx, c.y + 12, bw, true) }
            }
            Is.CARDS, Is.CHIPS -> {
                val moved = side(s, c)
                places(c).forEachIndexed { n, (px, w) ->
                    val x = px - moved
                    if (x > wide || x + w < 0) return@forEachIndexed
                    val i = c.items[n]
                    if (c.what == Is.CHIPS) {
                        pill(x, c.y, w, 64f, 32f, if (i.on) LIGHT else CHIP)
                        write(i.title, x + 24, c.y + 40, w - 46, 22f, if (i.on) DARK else Color.WHITE, Face.BOLD)
                    } else {
                        cover(i.art, x, c.y, w, i.round)
                        write(i.title, x, c.y + w + 27, w, 22f, if (i.video.isNotEmpty() && i.video == song) accent else Color.WHITE, Face.BODY, middle = i.round)
                        write(i.about, x, c.y + w + 50, w, 18f, SOFT, Face.LIGHT, middle = i.round)
                    }
                }
            }
        }
    }

    private fun topButton(s: Stop, c: Cell): Pair<Float, Float>? {
        val b = s.page?.topButton?.takeIf { it.play != null } ?: return null
        val w = if (narrow) 64f else (chip(b.title) + 40).coerceIn(148f, 240f)
        return (if (narrow) c.x + c.w - 12 - w else wide - 36 - w) to w
    }

    private fun side(s: Stop, c: Cell) = (s.sides[c.n] ?: 0f).coerceIn(0f, far(c))

    // ---- fingers

    private var pressed = 0L

    /** A tap at [px], [py] of the view. */
    fun tap(px: Float, py: Float) {
        touches++
        if (!run.isFinished) return halt()
        val now = SystemClock.uptimeMillis()
        if (now - pressed < 500) return
        val x = px / d.let { if (rtl) -it else it } + if (rtl) wide else 0f
        val y = py / d
        val s = stop
        fun does(what: () -> Unit) { pressed = now; what() }
        fun plays(what: String) = does { act.play(Entry(s.name, by = "", art = s.art, play = what)) }
        fun buttons(from: Float) { val b = buttons(s); var at = from; for ((what, w) in b.zip(widths(b.size))) { if (x >= at && x < at + w) return plays(what.third); at += w + 12 } }
        if (y < HEAD) {
            if (s.root < 0) { if (x < 84) does(::back) } else if (!narrow) tabPlaces().indexOfFirst { (at, w) -> x >= at - 18 && x < at + w + 18 }.takeIf { it >= 0 }?.let(::browse)
            return
        }
        if (s.failed) { if (y in retry..retry + 64 && abs(x - wide / 2) < againWide / 2) does { fetch(s); s.cells = null; invalidate() }; return }
        if (s.album && !narrow && x < 256) { if (y in 306f..382f) buttons(24f); return }
        val at = y - HEAD + s.y
        val c = cells(s).find { at >= it.y && at < it.y + it.h && (it.what != Is.SONG || x >= it.x - 8 && x < it.x + it.w + 8) } ?: return
        when (c.what) {
            Is.SONG -> does { go(c.item!!) }
            Is.BUTTONS -> buttons(margin)
            Is.TOP -> { val b = topButton(s, c); if (b != null && x >= b.first - 6) does { s.page!!.topButton!!.let { act.play(Entry(c.item!!.title, by = "", art = c.item.art, video = it.video, play = it.play)) } } else does { go(c.item!!) } }
            Is.CARDS, Is.CHIPS -> {
                val n = places(c).indexOfFirst { (from, w) -> (x + side(s, c)).let { it >= from - 8 && it < from + w + 8 } }
                if (n < 0) return
                if (c.what == Is.CHIPS && c.n == 0 && s.chips.isNotEmpty()) does { filter(s, n) } else does { go(c.items[n]) }
            }
            else -> {}
        }
    }

    private fun go(e: Entry) { if (e.play != null) act.play(e) else if (e.page != null) open(e.page, e.title, e) }

    /** Only the search's songs, albums and so on; the one that is on again: all of it. */
    private fun filter(s: Stop, n: Int) {
        val all = JSONObject(s.ask).getString("query")
        s.filter = if (n == s.filter) -1 else n
        s.ask = if (s.filter < 0) JSONObject().put("query", all).toString() else s.chips[n].page!!
        s.page = null
        s.y = 0f
        s.cells = null
        fetch(s)
        invalidate()
    }

    // The host doesn't tell where a drag is: sideways it moves the shelf that has most of the screen. The first move settles which way it goes.
    private var drag: Drag? = null
    private var shelf: Cell? = null // null: up and down
    private var across = false
    private val run = OverScroller(ctx)
    private var last = 0
    private val over = Runnable { drag = null }
    private val lifted = Runnable {
        val d = drag ?: return@Runnable
        val speed = d.speed()
        d.rest()
        if (abs(speed) >= Drag.SLOWEST) glide(d.fling(speed))
    }

    fun drag(dx: Float, dy: Float) {
        touches++
        val old = drag
        if (old == null) {
            halt()
            across = abs(dx) > abs(dy)
            val s = stop
            shelf = if (!across) null else cells(s).filter { it.n >= 0 && far(it) > 0 }.map { it to minOf(it.y + it.h, s.y + high - HEAD) - maxOf(it.y, s.y) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        } else run.forceFinished(true)
        // It counts what goes along the way as down.
        val d = old ?: Drag(true, 0, if (across) dy else dx, if (across) dx else dy).also { drag = it }
        d.move(if (across) dy else dx, if (across) dx else dy, SystemClock.uptimeMillis())
        move(if (across) dx else dy)
        removeCallbacks(over)
        postDelayed(over, 300)
        removeCallbacks(lifted)
        postDelayed(lifted, d.patience)
    }

    fun fling(vx: Float, vy: Float) {
        val d = drag ?: return
        removeCallbacks(lifted)
        removeCallbacks(over)
        drag = null
        glide(d.fling(if (across) vx else vy))
    }

    private fun glide(speed: Int) {
        if (speed == 0) return
        last = 0
        run.fling(0, 0, 0, speed, 0, 0, -1_000_000, 1_000_000)
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (!run.computeScrollOffset()) return
        val by = run.currY - last
        last = run.currY
        if (by != 0 && !move(by.toFloat())) return run.forceFinished(true)
        postInvalidateOnAnimation()
    }

    /** By so many pixels; false at the end. */
    private fun move(by: Float): Boolean {
        val s = stop
        val c = shelf
        if (across && c == null) return false
        val before = if (c != null) side(s, c) else s.y
        val after = (before + by / d * if (c != null && rtl) -1 else 1).coerceIn(0f, if (c != null) far(c) else furthest(s))
        if (c != null) s.sides[c.n] = after else s.y = after
        invalidate()
        return after != before
    }

    private fun halt() {
        run.forceFinished(true)
        drag = null
        removeCallbacks(lifted)
        removeCallbacks(over)
    }

    private companion object {
        const val HEAD = 84f
        const val PATIENCE = 20_000L
        const val FRESH = 15 * 60_000L
        val ROOTS = listOf("FEmusic_home", "FEmusic_explore", "FEmusic_library_landing")
        val ALBUM = Regex("\"browseId\":\"(VL|MPRE|MPSP)")
        val ARTIST = Regex("\"browseId\":\"UC")
        /** Kept for the next time the car shows the app, while it is still running. */
        val roots = HashMap<Int, Stop>()
        const val SOFT = 0xFFB3B3B3.toInt()
        const val CHIP = 0xFF242424.toInt()
        const val GHOST = 0xFF1C1C1C.toInt()
        const val LIGHT = 0xFFF1F1F1.toInt()
        const val DARK = 0xFF0F0F0F.toInt()
    }
}
