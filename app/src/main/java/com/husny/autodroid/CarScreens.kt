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

// The lists that Android Auto shows over the page: settings, downloads, a playlist, the search.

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

/** The settings: the same list wherever it is opened from, one row for each app and one for what they share. */
internal class SettingsScreen(ctx: CarContext) : ListScreen(ctx) {
    override val title get() = say(R.string.settings)
    override fun ItemList.Builder.fill() = Settings.GROUPS.forEach { g -> row(say(g.title), icon = g.icon, opens = true) { screenManager.push(GroupScreen(carContext, g)) } }
}

internal class GroupScreen(ctx: CarContext, private val group: Settings.Group) : ListScreen(ctx) {
    override val title get() = say(group.title)

    override fun ItemList.Builder.fill() {
        for (key in group.keys) Settings.choice(key)?.let { c ->
            row(say(c.title), c.name(carContext, Settings.pick(carContext, c)), Settings.icon(key), true) { screenManager.push(PickScreen(carContext, c)) }
        } ?: switch(Settings.switch(key))
        if (group.title == R.string.youtube) row(say(R.string.gestures), icon = R.drawable.ic_forward_10, opens = true) { screenManager.push(GesturesScreen(carContext)) }
    }

    private fun ItemList.Builder.switch(s: Switch) = row(say(s.title), icon = Settings.icon(s.key), more = {
        setToggle(Toggle.Builder { on -> Settings.set(carContext, s.key, on) }.setChecked(Settings.on(carContext, s.key)).build())
    })
}

/** One of [names]. */
internal class PickScreen(ctx: CarContext, override val title: String, private val names: List<String>, private val now: Int, private val picked: (Int) -> Unit) : ListScreen(ctx) {
    /** One of a setting's values. */
    constructor(ctx: CarContext, c: Choice) : this(ctx, ctx.getString(c.title), c.names(ctx), c.values.indexOf(Settings.pick(ctx, c)), { Settings.put(ctx, c, c.values[it]) })

    override fun ItemList.Builder.fill() {
        names.forEach { row(it) }
        setSelectedIndex(now)
        setOnSelectedListener { picked(it); screenManager.pop() }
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
internal class SignInScreen(ctx: CarContext, private val why: String = "") : Screen(ctx) {
    override fun onGetTemplate(): MessageTemplate = MessageTemplate.Builder(carContext.getString(R.string.sign_in_car_how)).setTitle(why.ifEmpty { carContext.getString(R.string.sign_in_car) })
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

/** The car's keyboard for a text box of a website, [what] it is for and the [words] in it. These aren't kept: they are the site's. */
internal class TypeScreen(ctx: CarContext, private val what: String, private val words: String, private val fill: (String) -> Unit) : Screen(ctx) {
    override fun onGetTemplate(): SearchTemplate = SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
        override fun onSearchSubmitted(searchText: String) { screenManager.pop(); fill(searchText) }
    }).setHeaderAction(Action.BACK).setSearchHint(what.ifEmpty { carContext.getString(R.string.search_hint) }).setInitialSearchText(words).setShowKeyboardByDefault(true).build()
}
