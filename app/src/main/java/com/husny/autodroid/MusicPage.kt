package com.husny.autodroid

import org.json.JSONArray
import org.json.JSONObject

// What the car's page (lists.js) tells of one of YouTube Music's lists.

/** A song, or an album, a playlist, an artist: [play] is what the page's `start()` takes, [page] what its `list()` does. [by]: a song's artist. */
internal class Entry(val title: String, val about: String = "", val by: String = about, val art: String = "", val round: Boolean = false, val video: String = "", val play: String? = null, val page: String? = null, val on: Boolean = false)

internal class MusicShelf(val title: String, val kind: Kind, val items: List<Entry>) { enum class Kind { SONGS, CARDS, LINKS } }

internal class MusicPage(
    val title: String = "", val about: String = "", val art: String = "", val chips: List<Entry> = emptyList(), val shelves: List<MusicShelf> = emptyList(),
    val top: Entry? = null, val topButton: Entry? = null, val play: String? = null, val shuffle: String? = null, val more: String = "",
) {
    val empty get() = shelves.isEmpty() && top == null

    /** With what comes after it. The rest of a list belongs to its last shelf. */
    fun and(next: MusicPage): MusicPage {
        val last = shelves.lastOrNull()
        val first = next.shelves.firstOrNull()
        val all = if (last != null && first != null && first.title.isEmpty() && first.kind == last.kind) shelves.dropLast(1) + MusicShelf(last.title, last.kind, last.items + first.items) + next.shelves.drop(1) else shelves + next.shelves
        return MusicPage(title, about, art, chips, all, top, topButton, play, shuffle, next.more.takeIf { it != more }.orEmpty())
    }

    companion object {
        /** Null for no answer. */
        fun of(json: String): MusicPage? = runCatching {
            val o = JSONObject(json)
            fun entries(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::entry) }
            val shelves = o.getJSONArray("shelves").let { a -> List(a.length(), a::getJSONObject) }.map { s ->
                MusicShelf(s.optString("title"), when (s.optString("kind")) { "cards" -> MusicShelf.Kind.CARDS; "links" -> MusicShelf.Kind.LINKS; else -> MusicShelf.Kind.SONGS }, entries(s.optJSONArray("items")))
            }
            val top = o.optJSONObject("top")
            MusicPage(o.optString("title"), o.optString("about"), o.optString("art"), entries(o.optJSONArray("chips")), shelves, top?.let(::entry), top?.optJSONObject("button")?.let(::entry), o.text("play"), o.text("shuffle"), o.optString("more"))
        }.getOrNull()

        private fun JSONObject.text(name: String) = optString(name).ifEmpty { null }
        private fun entry(o: JSONObject): Entry? {
            val about = o.optString("about")
            return Entry(o.optString("title"), about, o.optString("by", about), o.optString("art"), o.optBoolean("round"), o.optString("video"), o.text("play"), o.text("page"), o.optBoolean("on")).takeIf { it.play != null || it.page != null }
        }

        /** What the page's `list()` is asked for to show [address] of YouTube Music. Null: one of the start pages, or a song. */
        fun behind(address: String): String? {
            val path = address.removePrefix(Links.MUSIC).substringBefore('?').substringBefore('#').trim('/')
            val id = when {
                path == "search" -> return Links.query(address, "q")?.takeIf(String::isNotBlank)?.let { JSONObject().put("query", it).toString() }
                path == "playlist" -> Links.list(address)?.let { "VL$it" }
                path.startsWith("browse/") || path.startsWith("channel/") -> path.substringAfter('/').takeIf { it.matches(Regex("[\\w-]+")) }
                else -> null
            }
            return id?.let { JSONObject().put("browseId", it).toString() }
        }

        /** The start page that [address] is: home, explore or library. */
        fun root(address: String) = address.removePrefix(Links.MUSIC).let { if (it.startsWith("explore")) 1 else if (it.startsWith("library")) 2 else 0 }
    }
}
