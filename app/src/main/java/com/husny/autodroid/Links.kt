package com.husny.autodroid

import java.net.URLEncoder

/** Addresses: which video, list or page of YouTube one opens, the ones the app makes itself, and other websites. */
internal object Links {
    const val YOUTUBE = "https://m.youtube.com"
    const val MUSIC = "https://music.youtube.com/"

    // Spelled out: Android's regex takes letters of every alphabet for \w.
    private val ID = Regex("[A-Za-z0-9_-]{11}")
    private val LIST = Regex("[A-Za-z0-9_-]{2,64}")
    private val WEB = Regex("(?i)https?://")

    fun isVideo(id: String) = ID.matches(id)
    fun isList(id: String) = LIST.matches(id)

    /** The value of [key] in the address' query, the first one if it is there twice. */
    fun query(url: String, key: String): String? = url.substringBefore('#').substringAfter('?', "").split('&')
        .firstOrNull { it.startsWith("$key=") }?.substring(key.length + 1)

    /** The video that [url] opens: a watch page, a short or a youtu.be link; a page's own link may be only the path. */
    fun video(url: String): String? {
        val web = WEB.matchAt(url, 0)
        val rest = if (web == null) url else url.substring(web.value.length)
        val slash = rest.indexOf('/').takeIf { it >= 0 } ?: return null
        val host = rest.substring(0, slash).lowercase()
        val path = rest.substring(slash)
        val youtube = if (host.isEmpty()) web == null else web != null && (host == "youtube.com" || host.endsWith(".youtube.com") && host.count('.'::equals) == 2)
        val id = when {
            host == "youtu.be" -> path.substring(1)
            !youtube -> null
            path.startsWith("/shorts/") -> path.substring(8)
            path.startsWith("/watch?") -> query(path, "v")
            else -> null
        }
        return id?.takeWhile { it !in "?&#/" }?.takeIf(::isVideo)
    }

    /** The first video linked in [text]: the YouTube app shares a link with the title before it. */
    fun shared(text: String?): String? = text.orEmpty().split(Regex("\\s+")).firstNotNullOfOrNull { word ->
        WEB.find(word)?.let { video(word.substring(it.range.first)) }
    }

    /** As [shared], and for a link typed by hand, which may lack its https:// */
    fun typed(text: String): String? = shared(text) ?: shared("https://" + text.trim())

    private fun host(url: String) = WEB.matchAt(url, 0)?.let { url.substring(it.value.length).takeWhile { c -> c !in "/?#" }.substringAfterLast('@').substringBefore(':').lowercase() }.orEmpty()

    fun isWeb(url: String) = host(url).isNotEmpty()

    /** A page of a website that isn't YouTube's. */
    fun isSite(url: String) = host(url).let { it.isNotEmpty() && it != "youtu.be" && it != "youtube.com" && !it.endsWith(".youtube.com") }

    /** The site's name, to show. */
    fun site(url: String) = host(url).removePrefix("www.").removePrefix("m.")

    /** The first website linked in [text], over https: Android lets no app open others. */
    fun sharedSite(text: String?): String? = text.orEmpty().split(Regex("\\s+")).firstNotNullOfOrNull { word ->
        WEB.find(word)?.let { "https://" + word.substring(it.range.last + 1) }?.takeIf { isSite(it) && '.' in host(it) }
    }

    /** The website that [text], typed by hand, is the address of, over https; null for words to search. */
    fun typedSite(text: String): String? {
        val typed = text.trim()
        val rest = typed.substring(WEB.matchAt(typed, 0)?.value?.length ?: 0)
        val place = rest.takeWhile { it !in "/?#" }
        val name = place.substringBefore(':')
        val end = name.substringAfterLast('.', "")
        if (typed.any(Char::isWhitespace) || '@' in place || name.startsWith('.') || ".." in name || end.length < 2 || end.none(Char::isLetter)) return null
        return "https://$rest"
    }

    fun searchWeb(words: String) = "https://www.google.com/search?q=" + URLEncoder.encode(words.trim(), "UTF-8")

    /** The site's start page. */
    fun start(url: String) = "https://" + host(url) + "/"

    /** [url] as an address bar shows it. */
    fun short(url: String) = url.substring(WEB.matchAt(url, 0)?.value?.length ?: 0).removePrefix("www.").removeSuffix("/")

    fun list(url: String): String? = query(url, "list")?.takeIf(::isList)
    fun isMusic(url: String?) = url != null && (url.startsWith(MUSIC) || url == MUSIC.dropLast(1))

    /** A video's page on YouTube itself: a song on YouTube Music has no picture, gestures or countdown. */
    fun isWatch(url: String) = !isMusic(url) && video(url) != null

    fun isHome(url: String) = url.substringBefore('?').substringBefore('#').trimEnd('/') == YOUTUBE

    /** Google's sign-in, whose form needs a keyboard that the car's page doesn't have. */
    fun isSignIn(url: String?) = url.orEmpty().substringAfter("://", "").substringBefore('/').equals("accounts.google.com", ignoreCase = true)

    fun song(id: String) = MUSIC + "watch?v=" + id
    fun search(words: String, music: Boolean = false) = (if (music) MUSIC + "search?q=" else "$YOUTUBE/results?search_query=") + URLEncoder.encode(words, "UTF-8")
    fun thumbnail(id: String) = "https://i.ytimg.com/vi/$id/mqdefault.jpg"

    // A downloaded video has a page of its own on the same site (OfflineSite answers it).
    private const val OFFLINE = "autodroid=offline"
    fun offline(id: String) = "$YOUTUBE/watch?v=$id&$OFFLINE"
    fun isOffline(url: String?) = url != null && url.startsWith("$YOUTUBE/watch?") && query(url, "autodroid") == "offline"

    // Photos and videos shared from the phone's gallery (Gallery) get names as long as a video's, and the same page.
    private const val PHOTO = "photo--"
    fun gallery(n: Int, photo: Boolean) = (if (photo) PHOTO else "film---") + "%04d".format(n)
    fun isPhoto(url: String) = isOffline(url) && query(url, "v").orEmpty().startsWith(PHOTO)

    // What the media list and the phone ask the car for: a video, "video@list", or one of these before it.
    const val SONG = "music:"
    const val SAVED = "dl:"
    const val SITE = "site:"

    /** The page that plays [mediaId]. */
    fun page(mediaId: String): String {
        if (mediaId.startsWith(SITE)) return sharedSite(mediaId.removePrefix(SITE)) ?: YOUTUBE
        val id = mediaId.substringAfter(':')
        if (isVideo(id)) {
            if (mediaId.startsWith(SAVED)) return offline(id)
            if (mediaId.startsWith(SONG)) return song(id)
        }
        val (video, list) = mediaId.substringBefore('@') to mediaId.substringAfter('@', "")
        return "$YOUTUBE/watch?v=" + URLEncoder.encode(video, "UTF-8") + if (isList(list)) "&list=$list" else ""
    }

    /** [url] from where [at] (a video and its seconds) left it, if it is that video's page. */
    fun resumed(url: String, at: Pair<String, Int>?): String {
        val (id, seconds) = at ?: return url
        if (seconds < 5 || "/watch?" !in url || query(url, "v") != id) return url
        val (page, params) = url.split('?', limit = 2)
        return page + "?" + params.split('&').filterNot { it.startsWith("t=") }.plus("t=${seconds}s").joinToString("&")
    }
}
