package net.jkos.launcher.jkos

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One headline, and the outlets that carry its story. */
data class Story(
    val id: String, val title: String, val summary: String, val url: String, val source: String, val at: Long,
    val sources: Int = 1, val report: Boolean = false, val picture: Picture? = null,
)

/** A link the launcher may hand to the browser. */
internal fun openable(url: String?): Boolean = url != null && url.length < 2048 && Regex("^https://[^\\s/@]+(/\\S*)?$").matches(url)

/**
 * Whether [title] is a story's, not a page's. Google News lists an outlet's topic and section pages
 * beside its articles, with today's date on them ("U.S. News: Top U.S. News Today", "Baltimore Ravens").
 * What tells them apart is how they are written, not a list of their names: the outlets in [Wire.FEEDS]
 * write a headline as a sentence, so it has a word of its own in lowercase, and a page's name has none.
 * An outlet that capitalizes its headlines is AngelOS's to judge, which knows where each was read.
 */
internal fun isHeadline(title: String, source: String): Boolean {
    if (Wire.FEEDS.none { it.first == source }) return title.isNotBlank()
    val words = title.trim().split(Regex("\\s+"))
    return words.size >= 5 && words.any { w -> w.trimStart('"', '\'', '“', '‘', '(').firstOrNull()?.isLowerCase() == true && w.filter { it.isLetter() } !in LITTLE }
}
/** Lowercase in a page's name too ("Middle East and north Africa"). */
private val LITTLE = "a an and as at but by for from in into is it its of off on or over per than the to up via vs with without north south east west".split(' ').toSet()

/**
 * The headlines without AngelOS: four public feeds, read straight from the phone, for as long as the
 * suite has no answer (signed out, not deployed, no way home). No reports here, only headlines.
 * AP and Reuters publish no feed, so theirs are Google News' for the one site. No token goes out:
 * these are plain requests, and [Http] follows no redirect.
 */
internal object Wire {
    const val AGENT = "NewsReader/1.0 (personal feed reader)"
    private fun google(site: String) = "https://news.google.com/rss/search?q=site:$site+when:1d&hl=en-US&gl=US&ceid=US:en"

    /** Name to feed, the most trusted first. AP's topic pages are in its feed as well, so it is asked for its articles. */
    val FEEDS = listOf(
        "AP News" to google("apnews.com/article"), "Reuters" to google("reuters.com"),
        "BBC" to "https://feeds.bbci.co.uk/news/rss.xml", "NPR" to "https://feeds.npr.org/1001/rss.xml",
    )

    suspend fun read(now: Long): List<Story> = coroutineScope {
        val got = FEEDS.map { (name, url) ->
            async {
                runCatching {
                    val r = Http.request("GET", url, mapOf("User-Agent" to AGENT), timeoutMs = 10_000)
                    if (!r.ok) throw IOException("$name answered ${r.code}")
                    parse(r.text, name, now)
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten()
        if (got.isEmpty()) throw IOException("no feed answered")
        rank(got, now)
    }

    /** RSS 2.0's items. Anything without a headline, a safe link and a date of the last day is left out. */
    fun parse(xml: String, source: String, now: Long): List<Story> {
        val p = XmlPullParserFactory.newInstance().newPullParser()
        p.setInput(xml.reader())
        val out = ArrayList<Story>()
        var title = ""; var link = ""; var date = ""; var about = ""; var shot = ""; var warned = false; var inItem = false
        while (p.next() != XmlPullParser.END_DOCUMENT && out.size < 100) when (p.eventType) {
            XmlPullParser.START_TAG -> when (p.name) {
                "item" -> { inItem = true; title = ""; link = ""; date = ""; about = ""; shot = ""; warned = false }
                "title" -> if (inItem) title = p.nextText()
                "link" -> if (inItem) link = p.nextText().trim()
                "pubDate" -> if (inItem) date = p.nextText().trim()
                "description" -> if (inItem) about = p.nextText()
                "media:thumbnail", "media:content" -> if (inItem) shot = p.getAttributeValue(null, "url") ?: shot
                "content:encoded" -> if (inItem) p.nextText().let { t -> if (GRAPHIC.containsMatchIn(t)) warned = true; if (shot.isEmpty()) shot = IMG.find(t)?.groupValues?.get(1)?.replace("&amp;", "&").orEmpty() }
            }
            XmlPullParser.END_TAG -> if (p.name == "item") {
                inItem = false
                val head = plain(title).removeSuffix(" - $source").trim()
                val at = runCatching { ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
                if (openable(link) && at != null && now - at < DAY && isHeadline(head, source))
                    // Google's description is only the headline again.
                    out += Story("w" + head.lowercase(Locale.US).hashCode().toUInt().toString(36), head, if ("news.google.com" in link) "" else plain(about), link, source, minOf(at, now),
                        picture = sized(shot).takeIf { !warned && !GRAPHIC.containsMatchIn(about) && Pictures.allowed(it) }?.let { Picture(source, it) })
            }
        }
        return out
    }

    /** An outlet that warns of its own picture is believed. */
    private val GRAPHIC = Regex("graphic (content|image|photo|warning)|discretion", RegexOption.IGNORE_CASE)
    private val IMG = Regex("<img\\s[^>]*?src=[\"']([^\"']{8,2000})[\"']")
    /** BBC sends a stamp and NPR the camera's own file; both have the size in the address. */
    private fun sized(url: String) = url.replace(Regex("^(https://ichef\\.bbci\\.co\\.uk/ace/standard/)\\d+/"), "$1800/")
        .replace(Regex("^(https://npr\\.brightspotcdn\\.com/.*/resize/)\\d+x\\d+!(/.*?format/)\\w+"), "$1900$2jpeg")

    private const val DAY = 24 * 3_600_000L

    private fun plain(s: String) = s.replace(Regex("<[^>]*>"), " ").replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ").trim()

    private val COMMON = setOf("after", "says", "said", "with", "from", "over", "that", "this", "will", "have", "about", "into", "more", "what", "news", "their", "could", "amid", "than", "been", "were", "year", "years", "first")
    private fun words(s: String) = s.lowercase(Locale.US).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 && it !in COMMON }.map { it.take(6) }.toSet()

    /** One story per event: how many of the feeds carry it counts most, then how new it is. */
    fun rank(all: List<Story>, now: Long): List<Story> {
        val trust = FEEDS.map { it.first }
        val groups = ArrayList<Pair<Set<String>, MutableList<Story>>>()
        for (s in all.sortedWith(compareBy({ trust.indexOf(it.source) }, { -it.at }))) {
            val w = words(s.title)
            val home = groups.firstOrNull { (g, _) -> val both = g.count { it in w }; both >= 3 || (both >= 2 && both * 2 >= minOf(g.size, w.size)) }
            if (home != null) home.second += s else groups += w to mutableListOf(s)
        }
        return groups.map { (_, g) -> g.first().copy(sources = g.map { it.source }.distinct().size, summary = g.firstNotNullOfOrNull { s -> s.summary.takeIf { it.isNotBlank() } } ?: "", picture = g.firstNotNullOfOrNull { it.picture }) }
            .sortedByDescending { it.sources * 6.0 - (now - it.at) / 3_600_000.0 - trust.indexOf(it.source) }
            .take(40)
    }
}
