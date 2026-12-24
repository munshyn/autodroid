package dev.begati.youtubeauto

import android.content.SharedPreferences
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.ItemList
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Toggle
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.net.URL

/** Car settings (CAR_SETTINGS), same values as the phone's Settings menu. [onChanged] re-applies them to the live page.
 *  [tracks]: the video's audio tracks (JS_AUDIO_TRACKS, playing one first), picked through [onTrack]; empty hides the row.
 *  [pageUrl]: the car's page; on a video a row under "Ir para" downloads it (spec offline-download).
 *  [onPlaylist]: reads the page's list and opens it, from the row a video inside a list shows (spec playlist-view). */
class SettingsScreen(
    ctx: CarContext, private val onGo: (String) -> Unit, private var tracks: List<String> = emptyList(),
    private val onTrack: (String) -> Unit = {}, private val pageUrl: String = "", private val onPlaylist: () -> Unit = {},
    private val onChanged: () -> Unit,
) : Screen(ctx) {
    override fun onGetTemplate(): ListTemplate {
        val list = ItemList.Builder()
        fun icon(id: Int) = CarIcon.Builder(IconCompat.createWithResource(carContext, id)).setTint(CarColor.DEFAULT).build()
        // Go to, first: the row used most; Início, Inscrições, Histórico, Playlists (the home icon opens the start page itself).
        list.addItem(Row.Builder().setTitle(carContext.getString(R.string.go_to)).setImage(icon(R.drawable.ic_video_library)).setBrowsable(true)
            .setOnClickListener { screenManager.push(HomeMenuScreen(carContext, onGo)) }.build())
        // "Baixar este vídeo": queues the open video as Share > Baixar no Autodroid does, with the same message (DL-25, DL-26).
        if (downloadRowShown(pageUrl)) list.addItem(Row.Builder().setTitle(carContext.getString(R.string.dl_this)).setImage(icon(R.drawable.ic_download))
            .setOnClickListener {
                var msg = 0
                updateDownloads(carContext) { shareDownload(it, pageUrl, System.currentTimeMillis()).also { r -> msg = r.second }.first }
                startDownloads(carContext)
                CarToast.makeText(carContext, msg, CarToast.LENGTH_LONG).show()
            }.build())
        // "Vídeos da playlist": the list the video plays in, read at the tap (PLV-01, PLV-02, PLV-11).
        if (playlistRowShown(pageUrl)) list.addItem(Row.Builder().setTitle(carContext.getString(R.string.playlist_videos))
            .setImage(icon(R.drawable.ic_video_library)).setBrowsable(true).setOnClickListener { onPlaylist() }.build())
        if (tracks.isNotEmpty()) list.addItem(
            Row.Builder().setTitle(carContext.getString(R.string.audio_track)).addText(tracks[0]).setImage(icon(R.drawable.ic_headphones))
                .setBrowsable(true).setOnClickListener {
                    screenManager.push(TrackScreen(carContext, tracks) { t ->
                        onTrack(t)
                        tracks = listOf(t) + (tracks - t)
                        invalidate()
                    })
                }.build()
        )
        CAR_SETTINGS.forEach { (key, img) ->
            val c = CHOICES.find { it.key == key }
            val row = Row.Builder().setImage(icon(img))
            if (c != null) {
                row.setTitle(carContext.getString(c.title)).addText(carContext.label(c, choice(carContext, c))).setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(ChoiceScreen(carContext, c) {
                            invalidate()
                            onChanged()
                        })
                    }
            } else {
                val f = FLAGS.first { it.key == key }
                row.setTitle(carContext.getString(f.title))
                    .setToggle(Toggle.Builder { on ->
                        setFlag(carContext, f.key, on)
                        // The car cannot open the phone's access screen: point there.
                        if (f.key == "navOverlay" && on && !carContext.navAccess())
                            CarToast.makeText(carContext, R.string.nav_access_needed, CarToast.LENGTH_LONG).show()
                        onChanged()
                    }.setChecked(flag(carContext, f.key)).build())
            }
            list.addItem(row.build())
        }
        // The gestures have no button: here they can be read again after the first tips.
        list.addItem(Row.Builder().setTitle(carContext.getString(R.string.gestures)).setImage(icon(R.drawable.ic_forward_10)).setBrowsable(true)
            .setOnClickListener { screenManager.push(GesturesScreen(carContext)) }.build())
        // Points to the phone's full settings; a tap says where they are, so the row is never a dead end.
        list.addItem(Row.Builder().setTitle(carContext.getString(R.string.more_on_phone)).setImage(icon(R.drawable.ic_smartphone))
            .setOnClickListener { CarToast.makeText(carContext, R.string.more_on_phone_how, CarToast.LENGTH_LONG).show() }.build())
        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.settings))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

/**
 * The videos of the list the car's video plays in (spec playlist-view): title and channel, "Tocando agora" on the
 * playing one, at most [limit] rows (playlistWindow). [panel] null: the page gave no list, one row says so (PLV-09).
 * A tap hands [onPick] the page to open, or null for the playing video (playlistPick).
 */
internal class PlaylistScreen(
    ctx: CarContext, private val panel: PlaylistPanel?, private val limit: Int, private val onPick: (String?) -> Unit,
) : Screen(ctx) {
    override fun onGetTemplate(): ListTemplate {
        val list = ItemList.Builder()
        val fallback = carContext.getString(R.string.playlist_videos)
        if (panel == null) list.addItem(Row.Builder().setTitle(carContext.getString(R.string.playlist_error))
            .addText(carContext.getString(R.string.playlist_error_hint)).build())
        else for (v in playlistWindow(panel.videos, panel.playingAt, limit)) {
            val row = Row.Builder().setTitle(v.title.ifEmpty { v.id })
            if (v.channel.isNotEmpty()) row.addText(v.channel)
            if (v.id == panel.playing) row.addText(carContext.getString(R.string.playlist_playing))
            list.addItem(row.setOnClickListener { onPick(playlistPick(v.id, panel.playing, panel.listId)) }.build())
        }
        return ListTemplate.Builder()
            .setTitle(panel?.let { playlistTitle(it, fallback) } ?: fallback)
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

/** Single-choice picker for one [Choice] setting. */
private class ChoiceScreen(ctx: CarContext, private val c: Choice, private val onPicked: () -> Unit) : Screen(ctx) {
    override fun onGetTemplate(): ListTemplate {
        val keys = c.options.keys.toList()
        val list = ItemList.Builder()
        c.options.values.forEach { list.addItem(Row.Builder().setTitle(carContext.getString(it)).build()) }
        list.setSelectedIndex(keys.indexOf(choice(carContext, c)))
        list.setOnSelectedListener { i ->
            setChoice(carContext, c, keys[i])
            onPicked()
            screenManager.pop()
        }
        return ListTemplate.Builder()
            .setTitle(carContext.getString(c.title))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

/** Audio track picker (issue #18): [tracks] with the playing one first; the pick goes to [onPick]. */
private class TrackScreen(ctx: CarContext, private val tracks: List<String>, private val onPick: (String) -> Unit) : Screen(ctx) {
    override fun onGetTemplate(): ListTemplate {
        val list = ItemList.Builder()
        tracks.forEach { list.addItem(Row.Builder().setTitle(it).build()) }
        list.setSelectedIndex(0)
        list.setOnSelectedListener { i ->
            onPick(tracks[i])
            screenManager.pop()
        }
        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.audio_track))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

/** Car home menu (GO_TO_MENU): picking a page hands its URL to [onPick] and closes the list; Baixados opens its list. */
class HomeMenuScreen(ctx: CarContext, private val onPick: (String) -> Unit) : Screen(ctx) {
    override fun onGetTemplate(): ListTemplate {
        val list = ItemList.Builder()
        GO_TO_MENU.forEach { (url, title, icon) ->
            list.addItem(
                Row.Builder().setTitle(carContext.getString(title))
                    .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).setTint(CarColor.DEFAULT).build())
                    .setOnClickListener {
                        if (url == DOWNLOADS_MENU) return@setOnClickListener screenManager.push(DownloadsScreen(carContext, onPick))
                        onPick(url)
                        screenManager.pop()
                    }
                    .build()
            )
        }
        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.go_to)) // not "Página inicial": that is the start page setting
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

/**
 * The car's "Baixados" (spec offline-download): ready downloads newest first with thumbnail, title and duration; a tap
 * plays the file through [onPlay] (the offline page's URL). "Apagar" on each row asks first (DL-13, DL-14, DL-33).
 * Row actions need Car API 6; an older host opens a small screen with "Tocar" and "Apagar" instead.
 */
class DownloadsScreen(ctx: CarContext, private val onPlay: (String) -> Unit) : Screen(ctx) {
    // The ids on screen; a change of the list elsewhere (a delete on the phone, a download done) redraws when they differ.
    private var shown = emptyList<String>()
    private fun ready() = ready(loadDownloads(carContext)) { downloadFile(carContext, it).exists() }
    private val changed: () -> Unit = { carContext.mainExecutor.execute { if (ready().map { it.id } != shown) invalidate() } }

    init {
        marker = MARKER
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { downloadsChanged += changed }
            override fun onStop(owner: LifecycleOwner) { downloadsChanged -= changed }
        })
    }

    override fun onGetTemplate(): ListTemplate {
        val list = ItemList.Builder()
        val downloads = ready()
        shown = downloads.map { it.id }
        // Nothing yet: a row with the message and the hint (the host cuts setNoItemsMessage to one line).
        if (downloads.isEmpty()) DOWNLOADS_EMPTY.let { (empty, hint) ->
            list.addItem(Row.Builder().setTitle(carContext.getString(empty)).addText(carContext.getString(hint)).build())
        }
        for (d in downloads) {
            val row = Row.Builder().setTitle(d.title.ifEmpty { d.id }).addText(clock(d.durationSec.toLong()))
            downloadThumb(carContext, d.id)?.let { row.setImage(it, Row.IMAGE_TYPE_LARGE) }
            if (carContext.carAppApiLevel >= 6) {
                row.setOnClickListener { onPlay(offlineUrl(d.id)) }
                row.addAction(Action.Builder().setTitle(carContext.getString(R.string.dl_delete))
                    .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_delete)).setTint(CarColor.DEFAULT).build())
                    .setOnClickListener { screenManager.push(DeleteScreen(carContext, d)) }.build())
            } else row.setOnClickListener {
                // SPEC_DEVIATION: no row actions before Car API 6; the row opens Tocar / Apagar.
                screenManager.push(object : Screen(carContext) {
                    override fun onGetTemplate() = MessageTemplate.Builder(clock(d.durationSec.toLong()))
                        .setTitle(d.title.ifEmpty { d.id }).setHeaderAction(Action.BACK)
                        .addAction(Action.Builder().setTitle(carContext.getString(R.string.dl_play)).setOnClickListener { onPlay(offlineUrl(d.id)) }.build())
                        .addAction(Action.Builder().setTitle(carContext.getString(R.string.dl_delete))
                            .setOnClickListener { screenManager.push(DeleteScreen(carContext, d)) }.build())
                        .build()
                })
            }
            list.addItem(row.build())
        }
        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.dl_title))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }

    /** "Apagar <título>?": Apagar deletes and goes back to the list without it, Cancelar just goes back (DL-33, DL-34). */
    private class DeleteScreen(ctx: CarContext, private val d: Download) : Screen(ctx) {
        override fun onGetTemplate() = MessageTemplate.Builder(carContext.getString(R.string.dl_delete_ask, d.title.ifEmpty { d.id }))
            .setHeaderAction(Action.BACK)
            .addAction(Action.Builder().setTitle(carContext.getString(R.string.dl_delete)).setOnClickListener {
                deleteDownload(carContext, d.id)
                screenManager.popTo(MARKER)
            }.build())
            .addAction(Action.Builder().setTitle(carContext.getString(R.string.dl_cancel)).setOnClickListener { screenManager.pop() }.build())
            .build()
    }

    private companion object { const val MARKER = "downloads" }
}

/** "Entre pelo celular": shown instead of Google's sign-in form, which needs a keyboard the car lacks. OK goes back. */
/** The car video gestures as (title, detail, icon) rows, in the order the gestures matter (spec critique-fixes). */
internal val GESTURE_ROWS = listOf(
    Triple(R.string.gesture_double_tap, R.string.gesture_double_tap_text, R.drawable.ic_forward_10),
    Triple(R.string.gesture_drag, R.string.gesture_drag_text, R.drawable.ic_fast_forward),
    Triple(R.string.gesture_bar, R.string.gesture_bar_text, R.drawable.ic_skip_next),
)

/** The car video gestures, for whoever missed the tips: one short row each, read at a glance. */
class GesturesScreen(ctx: CarContext) : Screen(ctx) {
    override fun onGetTemplate(): ListTemplate {
        val list = ItemList.Builder()
        for ((title, text, icon) in GESTURE_ROWS) list.addItem(
            Row.Builder().setTitle(carContext.getString(title)).addText(carContext.getString(text))
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).setTint(CarColor.DEFAULT).build()).build()
        )
        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.gestures))
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class SignInScreen(ctx: CarContext) : Screen(ctx) {
    override fun onGetTemplate() = MessageTemplate.Builder(carContext.getString(R.string.signin_car_text))
        .setTitle(carContext.getString(R.string.signin_car_title))
        .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_smartphone)).setTint(CarColor.DEFAULT).build())
        .addAction(Action.Builder().setTitle(carContext.getString(android.R.string.ok)).setOnClickListener { screenManager.pop() }.build())
        .build()
}

/** Car keyboard: the virtual display has no IME, so text input goes through the host's SearchTemplate. */
class SearchScreen(ctx: CarContext, private val key: String = "recentSearches", private val onQuery: (String) -> Unit) : Screen(ctx) {
    private fun search(q: String) {
        val prefs = prefs(carContext)
        prefs.edit().putString(key, addRecentSearch(recentSearches(prefs, key), q).joinToString("\n")).apply()
        onQuery(q)
        screenManager.pop()
    }

    // Recent searches as one-tap rows: typing on the car keyboard is the slow part. None yet: say what to do.
    override fun onGetTemplate(): SearchTemplate {
        val list = ItemList.Builder().setNoItemsMessage(carContext.getString(R.string.search_hint))
        for (q in recentSearches(prefs(carContext), key)) list.addItem(
            Row.Builder().setTitle(q).setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_history)).setTint(CarColor.DEFAULT).build())
                .setOnClickListener { search(q) }.build()
        )
        return SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
            override fun onSearchSubmitted(searchText: String) = search(searchText)
        })
            .setHeaderAction(Action.BACK)
            .setShowKeyboardByDefault(true)
            .setItemList(list.build())
            .build()
    }
}

private fun recentSearches(prefs: SharedPreferences, key: String) = prefs.getString(key, "").orEmpty().lines().filter { it.isNotBlank() }

/** [recent] with [q] first: blank ignored, an earlier same search (any case) moved up, at most 5 kept. */
internal fun addRecentSearch(recent: List<String>, q: String): List<String> {
    val t = q.trim()
    if (t.isEmpty()) return recent
    return (listOf(t) + recent.filterNot { it.equals(t, ignoreCase = true) }).take(5)
}
