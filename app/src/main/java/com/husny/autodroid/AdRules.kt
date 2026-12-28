package com.husny.autodroid

/**
 * The filter lists that ad blockers share (EasyList and its kin), as far as a WebView can follow them: which requests to stop, and what to hide.
 * Not in here: rules that change a page's scripts, answers or addresses, and selectors that no browser knows. A rule with a part that isn't
 * understood is left out as a whole. [lines] is read twice.
 */
internal class AdRules(lines: () -> Sequence<String>) {
    /** One rule about requests. [parts] are its pattern's pieces between the stars, in small letters unless [exact]. */
    private class Rule(
        val parts: List<String>, val onHost: Boolean, val fromStart: Boolean, val toEnd: Boolean, val regex: Lazy<Regex?>?, val exact: Boolean, val types: Int, val third: Boolean?,
        val on: List<String>, val notOn: List<String>, val to: List<String>, val notTo: List<String>, val important: Boolean, val stub: String?, val onlyStub: Boolean,
    )

    /** [stub]: what the page is to get in its place, by uBlock Origin's name for it. */
    class Stop(val stub: String?)

    private class Index {
        val byWord = HashMap<Int, MutableList<Rule>>()
        val bySite = HashMap<String, MutableList<Rule>>()
        val rest = ArrayList<Rule>()

        fun add(r: Rule) {
            val word = r.word()
            if (word != null) byWord.getOrPut(word.hashCode()) { ArrayList(1) } += r
            else if (r.on.isNotEmpty()) r.on.forEach { bySite.getOrPut(it) { ArrayList(1) } += r }
            else rest += r
        }

        // A whole word of the pattern that every address it fits must have too: the longest is the rarest.
        private fun Rule.word(): String? {
            if (regex != null || exact) return null
            var best: String? = null
            parts.forEachIndexed { n, part ->
                var i = 0
                while (i < part.length) {
                    if (!part[i].inWord()) { i++; continue }
                    var end = i
                    while (end < part.length && part[end].inWord()) end++
                    val begins = i > 0 || n == 0 && (onHost || fromStart)
                    val ends = end < part.length || n == parts.lastIndex && toEnd
                    if (begins && ends && end - i > (best?.length ?: 1)) best = part.substring(i, end).takeIf { it !in COMMON } ?: best
                    i = end
                }
            }
            return best
        }
    }

    private val stops = Index()
    private val passes = Index()
    private val showAll = Index() // pages where nothing is hidden, or nothing that is hidden everywhere
    private val showAny = Index()
    private var anywhere = Hashes()
    private var abroad = Hashes() // only from other sites

    private val hideBase = StringBuilder()
    private val hideNamed = HashMap<String, MutableList<String>>()
    private val hideOn = HashMap<String, MutableList<String>>()
    private val showOn = HashMap<String, MutableList<String>>()

    init {
        val off = HashSet<String>()
        for (l in lines()) if (l.endsWith("badfilter")) off += l.removeSuffix("badfilter").trimEnd(',', '$')
        val skip = ArrayDeque<Boolean>() // the uBlock lists' own #if
        for (raw in lines()) {
            val l = raw.trim()
            if (l.startsWith("!#")) {
                when {
                    l.startsWith("!#if") -> skip.addLast(!holds(l.drop(4)))
                    l.startsWith("!#else") && skip.isNotEmpty() -> skip.addLast(!skip.removeLast())
                    l.startsWith("!#endif") -> skip.removeLastOrNull()
                }
                continue
            }
            if (l.length < 3 || l[0] == '!' || l[0] == '[' && l.startsWith("[Adblock") || skip.any { it }) continue
            val hash = l.indexOf('#')
            val mark = if (hash >= 0) MARK.matchAt(l, hash) else null
            if (mark != null) hides(l.take(hash), mark.value, l.substring(hash + mark.value.length)) else if (hash != 0 && l !in off && !l.endsWith("badfilter")) rule(l)
        }
        anywhere.done()
        abroad.done()
    }

    private fun holds(what: String) = what.trim().split("||").any { any -> any.split("&&").all { one -> one.trim().let { (it.trimStart('!') in TRUE) != it.startsWith("!") } } }

    private fun rule(line: String) {
        val pass = line.startsWith("@@")
        val text = if (pass) line.substring(2) else line
        if (!pass && text.startsWith("||")) {
            val end = text.indexOf('^')
            val tail = if (end > 0) text.substring(end + 1) else "?"
            if ((tail.isEmpty() || tail == "\$third-party" || tail == "\$3p") && (2 until end).all { text[it].let { c -> c.isLetterOrDigit() || c in ".-_" } }) {
                (if (tail.isEmpty()) anywhere else abroad).add(text.substring(2, end).lowercase())
                return
            }
        }
        val isRegex = text.startsWith("/") && (text.endsWith("/") && text.length > 2 && text.indexOf("/$") < 0 || text.lastIndexOf("/$") > 1)
        val cut = when {
            isRegex -> text.lastIndexOf("/$").let { if (it > 0) it + 1 else -1 }
            else -> text.lastIndexOf('$').takeIf { it >= 0 && OPTIONS.matches(text.substring(it + 1)) } ?: -1
        }
        var pattern = if (cut >= 0) text.take(cut) else text
        var types = 0
        var not = 0
        var third: Boolean? = null
        var exact = false
        var important = false
        var stub: String? = null
        var onlyStub = false
        var on = emptyList<String>()
        var to = emptyList<String>()
        var notTo = emptyList<String>()
        var index = if (pass) passes else stops
        if (cut >= 0) for (o in text.substring(cut + 1).split(',')) {
            val name = o.substringBefore('=').trim()
            val value = o.substringAfter('=', "").trim()
            val type = TYPES[name.trimStart('~')]
            when {
                type != null -> if (name.startsWith("~")) not = not or type else types = types or type
                name == "third-party" || name == "3p" || name == "~first-party" || name == "~1p" || name == "strict3p" -> third = true
                name == "~third-party" || name == "~3p" || name == "first-party" || name == "1p" || name == "strict1p" -> third = false
                name == "domain" || name == "from" -> { if ('/' in value) return; on = value.lowercase().split('|') }
                name == "to" -> { if ('/' in value) return; to = value.lowercase().split('|') }
                name == "denyallow" -> notTo = value.lowercase().split('|')
                name == "match-case" -> exact = true
                name == "important" -> important = true
                name == "all" -> types = types or DEFAULT or DOC or POPUP
                (name == "redirect" || name == "redirect-rule") && !pass -> { stub = value.substringBefore(':'); onlyStub = name == "redirect-rule" }
                pass && (name == "generichide" || name == "ghide") -> index = showAny
                pass && (name == "elemhide" || name == "ehide") -> index = showAll
                name.all { it == '_' } -> {}
                else -> return
            }
        }
        if (index === showAny || index === showAll) types = DOC
        types = if (types == 0) DEFAULT and not.inv() else types and not.inv()

        val regex = if (isRegex) {
            val source = pattern.substring(1, pattern.length - 1)
            lazy { runCatching { if (exact) Regex(source) else Regex(source, RegexOption.IGNORE_CASE) }.getOrNull() }
        } else null
        val onHost = !isRegex && pattern.startsWith("||")
        val fromStart = !isRegex && !onHost && pattern.startsWith("|")
        pattern = if (isRegex) "" else pattern.drop(if (onHost) 2 else if (fromStart) 1 else 0)
        val toEnd = !isRegex && pattern.endsWith("|")
        if (toEnd) pattern = pattern.dropLast(1)
        if (!exact) pattern = pattern.lowercase()
        index.add(Rule(
            pattern.split('*').let { if (it.all(String::isEmpty)) emptyList() else it }, onHost, fromStart, toEnd, regex, exact, types, third,
            on.filter { !it.startsWith("~") }, on.filter { it.startsWith("~") }.map { it.drop(1) }, to.filter { !it.startsWith("~") }, notTo + to.filter { it.startsWith("~") }.map { it.drop(1) }, important, stub, onlyStub,
        ))
    }

    /** What a page asks for. [from] is the site whose page or frame it is that asks. */
    private inner class Ask(val url: String, val type: Int, val from: String) {
        val small = url.lowercase()
        val hostAt = small.indexOf("://").let { if (it < 0) 0 else it + 3 }
        val host = hostOf(small)
        val third = root(host) != root(from)
        val froms = names(from)
        val hosts by lazy(LazyThreadSafetyMode.NONE) { names(host) }
        val words = HashSet<Int>().also { set ->
            var i = 0
            while (i < small.length) {
                if (!small[i].inWord()) { i++; continue }
                var end = i
                while (end < small.length && small[end].inWord()) end++
                if (end - i > 1) set += small.substring(i, end).hashCode()
                i = end
            }
        }

        fun fits(r: Rule): Boolean {
            if (r.types and type == 0 || r.third != null && r.third != third) return false
            if (r.on.isNotEmpty() && r.on.none { it in froms } || r.notOn.any { it in froms }) return false
            if (r.to.isNotEmpty() && r.to.none { it in hosts } || r.notTo.any { it in hosts }) return false
            if (r.regex != null) return r.regex.value?.containsMatchIn(url) == true
            val u = if (r.exact) url else small
            if (r.parts.isEmpty()) return true
            if (r.onHost) return (hostAt until hostAt + host.length).any { (it == hostAt || u[it - 1] == '.') && follows(r, u, it) }
            return if (r.fromStart) follows(r, u, 0) else follows(r, u, -1)
        }

        // [at] -1: the first piece may be anywhere.
        private fun follows(r: Rule, u: String, at: Int): Boolean {
            var i = at.coerceAtLeast(0)
            r.parts.forEachIndexed { n, part ->
                val last = n == r.parts.lastIndex
                if (part.isEmpty()) return@forEachIndexed
                if (n == 0 && at >= 0) {
                    i = piece(part, u, i)
                    if (i < 0 || last && r.toEnd && i < u.length) return false
                    return@forEachIndexed
                }
                var end = -1
                while (i <= u.length) {
                    end = piece(part, u, i)
                    if (end >= 0 && !(last && r.toEnd && end < u.length)) break
                    end = -1
                    i++
                }
                if (end < 0) return false
                i = end
            }
            return true
        }

        // Where [part] ends if it stands at [from], else -1. ^ is whatever parts words in an address, or its end.
        private fun piece(part: String, u: String, from: Int): Int {
            var i = from
            for (c in part) {
                if (c == '^') { if (i == u.length) continue; if (u[i].isLetterOrDigit() || u[i] in "_-.%") return -1 } else if (i >= u.length || u[i] != c) return -1
                i++
            }
            return i
        }

        fun find(index: Index, take: (Rule) -> Boolean): Boolean {
            for (w in words) index.byWord[w]?.let { list -> for (r in list) if (fits(r) && take(r)) return true }
            for (s in froms) index.bySite[s]?.let { list -> for (r in list) if (fits(r) && take(r)) return true }
            for (r in index.rest) if (fits(r) && take(r)) return true
            return false
        }
    }

    /** Whether the page on [from] may have [url]: null if so. */
    fun stop(url: String, type: Int, from: String): Stop? {
        val ask = Ask(url, type, from)
        var stopped = type != DOC && ask.hosts.any { it in anywhere || ask.third && it in abroad }
        var important = false
        var stub: String? = null
        ask.find(stops) { r ->
            if (r.stub != null) stub = r.stub
            if (!r.onlyStub) stopped = true
            important = important || r.important && !r.onlyStub
            false
        }
        return if (stopped && (important || !ask.find(passes) { true })) Stop(stub) else null
    }

    private fun shows(index: Index, page: String) = Ask(page, DOC, hostOf(page.lowercase())).find(index) { true }

    private fun hides(sites: String, mark: String, what: String) {
        if (mark == "#@#") { if (sites.isNotEmpty()) sites.lowercase().split(',').forEach { showOn.getOrPut(it) { ArrayList(1) } += what }; return }
        if (mark != "##" || what.isEmpty() || what[0] == '^' || what[0] == '+' || ODD.any { it in what }) return
        if (sites.isNotEmpty()) {
            val (not, on) = sites.lowercase().split(',').partition { it.startsWith("~") }
            on.forEach { hideOn.getOrPut(it) { ArrayList(1) } += what }
            not.forEach { showOn.getOrPut(it.drop(1)) { ArrayList(1) } += what }
            if (on.isNotEmpty()) return
        }
        val name = NAME.matchAt(what, 0)?.value
        if (name != null && ',' !in what) hideNamed.getOrPut(name) { ArrayList(1) } += what else hideBase.append(what).append('\n')
    }

    /** What to hide on the site [host], one selector to a line. For the page at [page], and for any there: [named] tells the rest. */
    fun hidden(page: String, host: String): String {
        if (shows(showAll, page)) return ""
        val names = names(host)
        val here = names.flatMap { hideOn[it].orEmpty() }
        val not = names.flatMap { showOn[it].orEmpty() }.toSet()
        val base = if (shows(showAny, page)) emptyList() else hideBase.trimEnd('\n').split('\n').filter(String::isNotEmpty)
        return (base + here).filter { it !in not }.joinToString("\n")
    }

    /** What to hide anywhere among things with the [classesAndIds] (".ad", "#ad"). */
    fun named(page: String, host: String, classesAndIds: List<String>): String {
        val found = classesAndIds.flatMap { hideNamed[it].orEmpty() }
        if (found.isEmpty() || shows(showAll, page) || shows(showAny, page)) return ""
        val not = names(host).flatMap { showOn[it].orEmpty() }.toSet()
        return found.filter { it !in not }.joinToString("\n")
    }

    /** A hundred thousand host names in less than a megabyte. */
    private class Hashes {
        private var all = LongArray(1 shl 16)
        private var n = 0
        fun add(s: String) { if (n == all.size) all = all.copyOf(n * 2); all[n++] = hash(s) }
        fun done() { all = all.copyOf(n); all.sort() }
        operator fun contains(s: String) = all.binarySearch(hash(s)) >= 0
        private fun hash(s: String): Long { var h = -0x340d631b7bdddcdbL; for (c in s) h = (h xor c.code.toLong()) * 0x100000001b3L; return h }
    }

    companion object {
        const val DOC = 1; const val FRAME = 2; const val SCRIPT = 4; const val IMAGE = 8; const val STYLE = 16; const val DATA = 32
        const val MEDIA = 64; const val FONT = 128; const val OTHER = 256; const val POPUP = 512
        private const val UNSEEN = 1024 // what a WebView never tells apart: no request is taken for one
        private const val DEFAULT = FRAME or SCRIPT or IMAGE or STYLE or DATA or MEDIA or FONT or OTHER
        private val TYPES = mapOf(
            "document" to DOC, "doc" to DOC, "subdocument" to FRAME, "frame" to FRAME, "script" to SCRIPT, "image" to IMAGE, "stylesheet" to STYLE, "css" to STYLE, "xmlhttprequest" to DATA, "xhr" to DATA,
            "media" to MEDIA, "font" to FONT, "other" to OTHER, "ping" to UNSEEN, "beacon" to UNSEEN, "websocket" to UNSEEN, "object" to UNSEEN, "popup" to POPUP, "popunder" to POPUP,
        )
        private val MARK = Regex("#@?[?$%]*#")
        private val OPTIONS = Regex("[~\\w-]+(=.*)?(,.*)?")
        private val NAME = Regex("[.#][\\w-]+")
        private val COMMON = setOf("http", "https", "www", "com", "net", "org", "js", "html", "php", "images", "img", "static", "assets", "cdn", "script", "scripts")
        private val TRUE = setOf("env_chromium", "env_mobile", "ext_ublock", "true")
        private val ODD = listOf(":has-text(", ":upward(", ":matches-", ":remove", ":style(", ":xpath(", ":min-text-length(", ":others(", ":watch-attr(", ":-abp-", ":contains(", ":nth-ancestor(", ":if", ":shadow(", "{")
        private val SECOND = setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "web", "my", "biz", "id", "sch", "in")

        private fun Char.inWord() = this in 'a'..'z' || this in '0'..'9' || this == '%'

        fun hostOf(url: String): String {
            val at = url.indexOf("://").let { if (it < 0) return "" else it + 3 }
            var end = at
            while (end < url.length && url[end] !in "/?#") end++
            return url.substring(at, end).substringAfterLast('@').substringBefore(':').trimEnd('.')
        }

        /** The part of [host] that one owner has, near enough: example.com, example.com.my. */
        fun root(host: String): String {
            val p = host.split('.')
            val n = if (p.size > 2 && p.last().length == 2 && p[p.size - 2] in SECOND) 3 else 2
            return p.takeLast(n).joinToString(".")
        }

        /** [host] and all it belongs to, and the same with any ending (example.*), as the lists name them. */
        private fun names(host: String): List<String> {
            if (host.isEmpty()) return emptyList()
            val own = generateSequence(host) { h -> h.substringAfter('.', "").ifEmpty { null } }.toList()
            val ending = root(host).substringAfter('.', "")
            return if (ending.isEmpty()) own else own + own.filter { it.endsWith(".$ending") }.map { it.removeSuffix(ending) + "*" }
        }

        /** What a request is for, as far as it tells: several bits if that isn't clear. */
        fun type(path: String, accept: String, range: Boolean): Int {
            val end = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
            return when {
                accept.startsWith("text/html") -> FRAME
                accept.startsWith("text/css") -> STYLE
                accept.startsWith("image/") -> IMAGE
                range || end in setOf("mp4", "webm", "m3u8", "ts", "m4s", "mp3", "m4a", "mpd") -> MEDIA or DATA
                end == "js" || end == "mjs" -> SCRIPT
                end in setOf("woff", "woff2", "ttf", "otf") -> FONT
                end in setOf("gif", "png", "jpg", "jpeg", "webp", "svg") -> IMAGE
                else -> SCRIPT or DATA
            }
        }
    }
}
