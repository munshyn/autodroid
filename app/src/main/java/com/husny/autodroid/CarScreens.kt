package com.husny.autodroid

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Toggle
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

// The lists that Android Auto shows over the page: settings, places to go, downloads, a playlist, the search.

/** A screen of rows under [title]. */
internal abstract class ListScreen(ctx: CarContext) : Screen(ctx) {
    abstract val title: String
    abstract fun ItemList.Builder.fill()

    override fun onGetTemplate(): ListTemplate = ListTemplate.Builder().setTitle(title).setHeaderAction(Action.BACK)
        .setSingleList(ItemList.Builder().apply { fill() }.build()).build()

    protected fun say(id: Int, vararg with: Any) = carContext.getString(id, *with)

    /** [opens]: there is a list behind it. */
    protected fun ItemList.Builder.row(name: String, text: String? = null, icon: Int = 0, opens: Boolean = false, more: Row.Builder.() -> Unit = {}, act: (() -> Unit)? = null) {
        val row = Row.Builder().setTitle(name)
        if (!text.isNullOrEmpty()) row.addText(text)
        if (icon != 0) row.setImage(carContext.glyph(icon))
        if (act != null) row.setBrowsable(opens).setOnClickListener(act)
        addItem(row.apply(more).build())
    }
}

/** An icon in the colour of the car's text. */
private fun CarContext.glyph(id: Int) = CarIcon.Builder(IconCompat.createWithResource(this, id)).setTint(CarColor.DEFAULT).build()

private fun Screen.toast(text: Int) = CarToast.makeText(carContext, text, CarToast.LENGTH_LONG).show()

/** [url] is the page under it; its video has these audio [tracks], the one that plays first. */
internal class SettingsScreen(
    ctx: CarContext, private val url: String, private var tracks: List<String>, private val go: (String) -> Unit, private val playlist: () -> Unit, private val track: (String) -> Unit,
) : ListScreen(ctx) {
    override val title get() = say(R.string.settings)

    override fun ItemList.Builder.fill() {
        row(say(R.string.places), icon = R.drawable.ic_video_library, opens = true) { screenManager.push(PlacesScreen(carContext, go)) }
        if (Links.isWatch(url)) {
            if (!Links.isOffline(url)) row(say(R.string.download_this), icon = R.drawable.ic_download) { toast(Shelf.ask(carContext, Links.video(url)).text) }
            if (Links.list(url) != null) row(say(R.string.playlist), icon = R.drawable.ic_video_library, opens = true, act = playlist)
        }
        if (tracks.isNotEmpty()) row(say(R.string.audio_track), tracks[0], R.drawable.ic_headphones, true) {
            screenManager.push(PickScreen(carContext, say(R.string.audio_track), tracks, 0) { i ->
                track(tracks[i])
                tracks = listOf(tracks[i]) + tracks.filterIndexed { n, _ -> n != i }
                invalidate()
            })
        }
        for ((key, icon) in Settings.IN_CAR) Settings.choice(key)?.let { choice(it, icon) } ?: switch(Settings.switch(key), icon)
        row(say(R.string.gestures), icon = R.drawable.ic_forward_10, opens = true) { screenManager.push(GesturesScreen(carContext)) }
        row(say(R.string.more_settings), icon = R.drawable.ic_smartphone) { toast(R.string.more_settings_how) }
    }

    private fun ItemList.Builder.choice(c: Choice, icon: Int) {
        val now = Settings.pick(carContext, c)
        row(say(c.title), c.name(carContext, now), icon, true) {
            screenManager.push(PickScreen(carContext, say(c.title), c.names(carContext), c.values.indexOf(now)) { Settings.put(carContext, c, c.values[it]); invalidate() })
        }
    }

    private fun ItemList.Builder.switch(s: Switch, icon: Int) = row(say(s.title), icon = icon, more = {
        setToggle(Toggle.Builder { on ->
            Settings.set(carContext, s.key, on)
            // Android's own screen for that is on the phone.
            if (on && s.key == "navOverlay" && !Turns.allowed(carContext)) toast(R.string.turns_access)
        }.setChecked(Settings.on(carContext, s.key)).build())
    })
}

/** One of [names]. */
internal class PickScreen(ctx: CarContext, override val title: String, private val names: List<String>, private val now: Int, private val picked: (Int) -> Unit) : ListScreen(ctx) {
    override fun ItemList.Builder.fill() {
        names.forEach { row(it) }
        setSelectedIndex(now)
        setOnSelectedListener { picked(it); screenManager.pop() }
    }
}

/** Where to go: YouTube Music, the downloads, and YouTube's pages. */
internal class PlacesScreen(ctx: CarContext, private val go: (String) -> Unit) : ListScreen(ctx) {
    override val title get() = say(R.string.places)

    override fun ItemList.Builder.fill() {
        row(say(R.string.youtube_music), icon = R.drawable.ic_headphones) { go(Links.MUSIC) }
        row(say(R.string.downloads), icon = R.drawable.ic_download, opens = true) { screenManager.push(DownloadsScreen(carContext, go)) }
        val icons = listOf(R.drawable.ic_home, R.drawable.ic_subscriptions, R.drawable.ic_history, R.drawable.ic_video_library)
        Settings.HOME.run { values.zip(names(carContext)).zip(icons).forEach { (page, icon) -> row(page.second, icon = icon) { go(page.first) } } }
    }
}

/** The videos of the playlist that plays. [pick] gets the page of another one, or null for the one that plays already. */
internal class PlaylistScreen(ctx: CarContext, private val list: Playlist?, private val rows: Int, private val pick: (String?) -> Unit) : ListScreen(ctx) {
    override val title get() = list?.title.orEmpty().ifBlank { say(R.string.playlist) }

    override fun ItemList.Builder.fill() {
        list ?: return row(say(R.string.playlist_failed), say(R.string.playlist_failed_hint))
        for (v in list.from(rows)) {
            val now = v.id == list.playing
            row(v.title.ifEmpty { v.id }, v.channel, more = { if (now) addText(say(R.string.playing_now)) }) { pick(if (now) null else list.page(v)) }
        }
    }
}

/** What was downloaded. */
internal class DownloadsScreen(ctx: CarContext, private val go: (String) -> Unit) : ListScreen(ctx) {
    override val title get() = say(R.string.downloads)
    private var shown = emptyList<Clip>()
    private fun ready() = Shelf.read(carContext).playable { Shelf.has(carContext, it) }
    private val changed = { carContext.mainExecutor.execute { if (ready() != shown) invalidate() } }

    init {
        marker = HERE
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = Shelf.watch(changed)
            override fun onStop(owner: LifecycleOwner) = Shelf.unwatch(changed)
        })
    }

    override fun ItemList.Builder.fill() {
        shown = ready()
        if (shown.isEmpty()) row(say(R.string.no_downloads), say(R.string.no_downloads_hint))
        // Buttons in a row are new in version 6 of the car's API.
        val inRow = carContext.carAppApiLevel >= 6
        for (clip in shown) row(clip.name, clock(clip.seconds.toLong()), more = {
            Now.file(Shelf.file(carContext, clip.id, "jpg"), 160)?.let { setImage(CarIcon.Builder(IconCompat.createWithBitmap(it)).build(), Row.IMAGE_TYPE_LARGE) }
            if (inRow) addAction(Action.Builder().setIcon(carContext.glyph(R.drawable.ic_delete)).setTitle(say(R.string.delete)).setOnClickListener { ask(clip) }.build())
        }) { if (inRow) go(Links.offline(clip.id)) else screenManager.push(AskScreen(carContext, clip.name, say(R.string.play) to { go(Links.offline(clip.id)) }, say(R.string.delete) to { ask(clip) })) }
    }

    private fun ask(clip: Clip) = screenManager.push(AskScreen(carContext, say(R.string.delete_ask, clip.name), say(R.string.delete) to {
        Shelf.delete(carContext, clip.id)
        screenManager.popTo(HERE)
    }, say(R.string.cancel) to { screenManager.pop() }))

    private companion object { const val HERE = "downloads" }
}

/** A sentence and up to two buttons. */
internal class AskScreen(ctx: CarContext, private val text: String, private vararg val buttons: Pair<String, () -> Unit>) : Screen(ctx) {
    override fun onGetTemplate(): MessageTemplate = MessageTemplate.Builder(text).setHeaderAction(Action.BACK)
        .apply { for ((name, act) in buttons) addAction(Action.Builder().setTitle(name).setOnClickListener(act).build()) }.build()
}

internal class GesturesScreen(ctx: CarContext) : ListScreen(ctx) {
    override val title get() = say(R.string.gestures)
    override fun ItemList.Builder.fill() = GESTURES.forEach { (what, how, icon) -> row(say(what), say(how), icon) }
}

/** Instead of Google's form, which can't be filled in here. */
internal class SignInScreen(ctx: CarContext) : Screen(ctx) {
    override fun onGetTemplate(): MessageTemplate = MessageTemplate.Builder(carContext.getString(R.string.sign_in_car_how)).setTitle(carContext.getString(R.string.sign_in_car))
        .setIcon(carContext.glyph(R.drawable.ic_smartphone))
        .addAction(Action.Builder().setTitle(carContext.getString(android.R.string.ok)).setOnClickListener { screenManager.pop() }.build()).build()
}

/** The page has no keyboard, the car has one. The last searches are under it. */
internal class SearchScreen(ctx: CarContext, private val found: (String) -> Unit) : Screen(ctx) {
    private val settings = Settings.store(ctx)

    private fun search(words: String) {
        if (words.isBlank()) return
        Settings.searched(settings, words)
        screenManager.pop()
        found(words)
    }

    override fun onGetTemplate(): SearchTemplate {
        val list = ItemList.Builder().setNoItemsMessage(carContext.getString(R.string.search_hint))
        for (words in Settings.searches(settings)) list.addItem(Row.Builder().setTitle(words).setImage(carContext.glyph(R.drawable.ic_history)).setOnClickListener { search(words) }.build())
        return SearchTemplate.Builder(object : SearchTemplate.SearchCallback { override fun onSearchSubmitted(searchText: String) = search(searchText) })
            .setHeaderAction(Action.BACK).setItemList(list.build()).setShowKeyboardByDefault(true).build()
    }
}
