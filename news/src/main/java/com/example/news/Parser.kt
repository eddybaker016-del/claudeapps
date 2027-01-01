package com.example.news

import java.net.URI
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** [time] is in milliseconds; null when the feed gives no usable date. */
data class Story(val feed: String, val source: String, val title: String, val link: String, val time: Long?, val image: String?)

data class ParsedFeed(val title: String, val stories: List<Story>)

/**
 * Reads RSS, RDF and Atom. Plain text search on purpose: real feeds often break XML rules
 * (bare & signs, unknown entities), and a strict reader would then drop the whole feed.
 */
object Parser {
    fun decode(bytes: ByteArray): String {
        val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1)
        val name = Regex("""encoding=["']([\w.-]+)["']""").find(head)?.groupValues?.get(1)
        val set = runCatching { charset(name ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)
        return String(bytes, set).removePrefix("\uFEFF")
    }

    fun parse(xml: String, feed: Feed): ParsedFeed {
        val items = blocks(xml, "item").ifEmpty { blocks(xml, "entry") }
        val head = xml.substring(0, xml.indexOfAny(listOf("<item", "<entry")).let { if (it < 0) xml.length else it })
        val isFeed = Regex("<(rss|feed|rdf:RDF)[\\s>]").containsMatchIn(head)
        require(isFeed) { "Not an RSS feed" }
        return ParsedFeed(text(tag(head, "title")), items.mapNotNull { story(it, feed) })
    }

    private fun story(item: String, feed: Feed): Story? {
        // The full article can hold any tag, so look for the story's own fields without it.
        val bare = listOf("content:encoded", "content", "media:group").fold(item) { s, t -> cut(s, t) }
        val title = text(tag(bare, "title"))
        val link = link(bare) ?: return null
        if (title.isEmpty()) return null
        val date = listOf("pubDate", "published", "dc:date", "updated").firstNotNullOfOrNull { time(text(tag(bare, it))) }
        return Story(feed.url, feed.name, title, link, date, image(item))
    }

    private fun link(item: String): String? {
        val atom = tags(item, "link").filter { (attr(it, "rel") ?: "alternate") == "alternate" }.firstNotNullOfOrNull { attr(it, "href") }
        return listOf(tag(item, "link"), atom, tag(item, "guid"), tag(item, "id")).firstNotNullOfOrNull { web(unescape(plain(it.orEmpty()))) }
    }

    private fun image(item: String): String? {
        val found = mutableListOf<Pair<String, Int>>()
        for (name in listOf("media:content", "media:thumbnail", "enclosure")) for (t in tags(item, name)) {
            val type = attr(t, "type") ?: attr(t, "medium")
            // A type is often missing on pictures, never on video.
            if (type != null && !type.startsWith("image")) continue
            if (type == null && name == "enclosure") continue
            val url = attr(t, "url")?.let(::web) ?: continue
            if (type == null && name == "media:content" && !PICTURE.containsMatchIn(url)) continue
            found += url to (attr(t, "width")?.toIntOrNull() ?: 1000)
        }
        // Wide enough for the big story, but not bigger than needed; else the widest there is.
        val best = found.filter { it.second >= 600 }.minByOrNull { it.second } ?: found.maxByOrNull { it.second }
        if (best != null) return Pictures.lighter(best.first)
        web(unescape(plain(tag(item, "image").orEmpty())))?.let { return Pictures.lighter(it) }
        val body = listOf("content:encoded", "content", "description", "summary").joinToString(" ") { n ->
            plain(tag(item, n).orEmpty()).let { if ("&lt;" in it) unescape(it) else it }
        }
        return tags(body, "img")
            .filter { (attr(it, "width")?.toIntOrNull() ?: 1000) > 60 }
            .firstNotNullOfOrNull { t -> attr(t, "src")?.let(::web)?.takeIf { "/tracking/" !in it && "-pixel" !in it } }
            ?.let(Pictures::lighter)
    }

    /** Finds the feed a normal web page points to, so a site's own address can be added too. */
    fun feedIn(page: String, address: String): String? = tags(page, "link")
        .firstOrNull { Regex("application/(rss|atom)\\+xml").containsMatchIn(attr(it, "type").orEmpty()) }
        ?.let { attr(it, "href") }
        ?.let { runCatching { URI(address).resolve(it.trim()).toString() }.getOrNull() }
        ?.let(::web)

    // --- small text tools ---

    private fun boundary(c: Char) = c == '>' || c == '/' || c.isWhitespace()

    private fun blocks(xml: String, name: String): List<String> {
        val out = mutableListOf<String>()
        var at = 0
        while (true) {
            val start = open(xml, name, at)
            if (start < 0) return out
            val end = xml.indexOf("</$name>", start)
            if (end < 0) return out
            out += xml.substring(start, end + name.length + 3)
            at = end + name.length + 3
        }
    }

    private fun open(s: String, name: String, from: Int): Int {
        var i = s.indexOf("<$name", from)
        while (i >= 0) {
            val next = s.getOrNull(i + name.length + 1) ?: return -1
            if (boundary(next)) return i
            i = s.indexOf("<$name", i + 1)
        }
        return -1
    }

    /** What is between <name ...> and </name>, or null. */
    private fun tag(s: String, name: String): String? {
        val i = open(s, name, 0)
        if (i < 0) return null
        val start = s.indexOf('>', i)
        if (start < 0 || s[start - 1] == '/') return null
        val end = s.indexOf("</$name>", start)
        return if (end < 0) null else s.substring(start + 1, end)
    }

    /** The opening tags themselves, for their attributes. */
    private fun tags(s: String, name: String): List<String> {
        val out = mutableListOf<String>()
        var i = open(s, name, 0)
        while (i >= 0) {
            val end = s.indexOf('>', i)
            if (end < 0) break
            out += s.substring(i, end + 1)
            i = open(s, name, end)
        }
        return out
    }

    private fun cut(s: String, name: String): String {
        val i = open(s, name, 0)
        val end = if (i < 0) -1 else s.indexOf("</$name>", i)
        return if (end < 0) s else s.removeRange(i, end + name.length + 3)
    }

    private fun attr(tag: String, name: String): String? =
        Regex("""\s$name\s*=\s*(?:"([^"]*)"|'([^']*)')""").find(tag)?.let { m -> unescape(m.groupValues[1].ifEmpty { m.groupValues[2] }) }

    private fun plain(s: String) = s.replace("<![CDATA[", "").replace("]]>", "").trim()

    fun text(s: String?): String =
        unescape(unescape(plain(s.orEmpty())).replace(Regex("<[^>]{1,500}>"), " ")).replace(Regex("[\\s\u00A0]+"), " ").trim()

    /** Only web addresses, always as https: Android blocks plain http. */
    private fun web(s: String): String? {
        val u = s.trim().replace(" ", "%20")
        return when {
            u.startsWith("https://") -> u
            u.startsWith("http://") -> "https://" + u.drop(7)
            u.startsWith("//") -> "https:$u"
            else -> null
        }
    }

    private val PICTURE = Regex("\\.(jpe?g|png|webp|gif)", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
    private val NAMES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0", "rsquo" to "’", "lsquo" to "‘",
        "ldquo" to "“", "rdquo" to "”", "laquo" to "«", "raquo" to "»", "ndash" to "–", "mdash" to "—", "hellip" to "…",
        "eacute" to "é", "egrave" to "è", "ecirc" to "ê", "euml" to "ë", "agrave" to "à", "acirc" to "â", "ccedil" to "ç", "icirc" to "î",
        "iuml" to "ï", "ocirc" to "ô", "ugrave" to "ù", "ucirc" to "û", "oelig" to "œ", "Eacute" to "É", "Egrave" to "È", "Agrave" to "À", "Ccedil" to "Ç",
    )

    fun unescape(s: String): String = if ('&' !in s) s else ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        val code = when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)
            e.startsWith("#") -> e.drop(1).toIntOrNull()
            else -> null
        }
        (if (code != null && Character.isValidCodePoint(code) && code > 0) String(Character.toChars(code)) else NAMES[e]) ?: m.value
    }

    private const val MONTHS = "janfebmaraprmayjunjulaugsepoctnovdec"
    private val RFC = Regex("""(\d{1,2})\s+([A-Za-z]{3})[a-z]*\s+(\d{4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([+-]\d{4}|[A-Z]{1,4})?""")
    private val ZONES = mapOf("EST" to -5, "EDT" to -4, "CST" to -6, "CDT" to -5, "MST" to -7, "MDT" to -6, "PST" to -8, "PDT" to -7)

    fun time(s: String): Long? = runCatching {
        val m = RFC.find(s)
        if (m == null) {
            runCatching { OffsetDateTime.parse(s) }.getOrElse { LocalDateTime.parse(s).atOffset(ZoneOffset.UTC) }.toInstant().toEpochMilli()
        } else {
            val (d, mon, y, h, min, sec, zone) = m.destructured
            val month = MONTHS.indexOf(mon.lowercase()) / 3 + 1
            val off = if (zone.startsWith("+") || zone.startsWith("-")) ZoneOffset.of(zone) else ZoneOffset.ofHours(ZONES[zone] ?: 0)
            LocalDateTime.of(y.toInt(), month, d.toInt(), h.toInt(), min.toInt(), sec.ifEmpty { "0" }.toInt()).toInstant(off).toEpochMilli()
        }
    }.getOrNull()
}

/**
 * Some papers put the full size photo in the feed, up to 5 MB each. Their own servers also
 * give a screen size copy, which saves mobile data. If one stops working, the app uses [full].
 */
object Pictures {
    private const val MARK = "#full="

    fun lighter(url: String): String {
        val host = url.substringAfter("://").substringBefore('/')
        val small = when {
            host == "ichef.bbci.co.uk" -> url.replace("/standard/240/", "/standard/800/")
            host.endsWith("cbsnewsstatic.com") -> url.replace(Regex("/thumbnail/\\d+x\\d+/[0-9a-f]+/"), "/")
            host == "npr.brightspotcdn.com" -> url.replace(Regex("/resize/[^/]+/"), "/resize/800/")
            host == "i.cbc.ca" -> url.replace("/full/max/", "/full/780,/")
            host == "images.wsj.net" || host == "images.mktw.net" -> url.substringBefore('?') + "?width=700"
            host == "financialpost.com" || host == "globalnews.ca" -> url.substringBefore('?') + "?w=800&quality=75"
            host.endsWith("quebecormedia.com") -> url.replace(Regex("([?&])width=\\d+"), "$1width=800")
            host == "e3.365dm.com" -> url.replace("/1920x1080/", "/768x432/")
            host == "i.insider.com" -> url.substringBefore('?') + "?width=800&format=jpeg"
            else -> url
        }
        return if (small == url) url else "$small$MARK$url"
    }

    fun small(s: String) = s.substringBefore(MARK)
    fun full(s: String) = s.substringAfter(MARK, s)
}

/** One list for a tab: newest first, and a story that two feeds carry shows once. */
fun merge(lists: List<List<Story>>, now: Long): List<Story> {
    val links = HashSet<String>()
    val titles = HashSet<String>()
    return lists.flatten()
        .map { it.copy(time = minOf(it.time ?: now, now)) }
        .sortedByDescending { it.time }
        .filter { s ->
            val title = s.title.lowercase().filter(Char::isLetterOrDigit)
            links.add(s.link.substringBefore('?')) and titles.add(title)
        }
}

/** The story shown big on top: the newest one with a picture among the first few. */
fun lead(stories: List<Story>, broken: (String) -> Boolean = { false }): Story? =
    stories.take(6).firstOrNull { it.image != null && !broken(it.image) } ?: stories.firstOrNull()

fun age(time: Long, now: Long): String {
    val min = (now - time) / 60_000
    return when {
        min < 1 -> "Now"
        min < 60 -> "$min min ago"
        min < 24 * 60 -> "${min / 60} h ago"
        min < 48 * 60 -> "Yesterday"
        else -> "${min / (24 * 60)} days ago"
    }
}
