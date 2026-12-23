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
    val sources: Int = 1, val report: Boolean = false,
)

/** A link the launcher may hand to the browser. */
internal fun openable(url: String?): Boolean = url != null && url.length < 2048 && Regex("^https://[^\\s/@]+(/\\S*)?$").matches(url)

/**
 * The headlines without AngelOS: four public feeds, read straight from the phone, for as long as the
 * suite has no answer (signed out, not deployed, no way home). No reports here, only headlines.
 * AP and Reuters publish no feed, so theirs are Google News' for the one site. No token goes out:
 * these are plain requests, and [Http] follows no redirect.
 */
internal object Wire {
    private fun google(site: String) = "https://news.google.com/rss/search?q=site:$site+when:1d&hl=en-US&gl=US&ceid=US:en"

    /** Name to feed, the most trusted first. */
    val FEEDS = listOf(
        "AP News" to google("apnews.com"), "Reuters" to google("reuters.com"),
        "BBC" to "https://feeds.bbci.co.uk/news/rss.xml", "NPR" to "https://feeds.npr.org/1001/rss.xml",
    )

    suspend fun read(now: Long): List<Story> = coroutineScope {
        val got = FEEDS.map { (name, url) ->
            async {
                runCatching {
                    val r = Http.request("GET", url, mapOf("User-Agent" to "NewsReader/1.0 (personal feed reader)"), timeoutMs = 10_000)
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
        var title = ""; var link = ""; var date = ""; var about = ""; var inItem = false
        while (p.next() != XmlPullParser.END_DOCUMENT && out.size < 100) when (p.eventType) {
            XmlPullParser.START_TAG -> when (p.name) {
                "item" -> { inItem = true; title = ""; link = ""; date = ""; about = "" }
                "title" -> if (inItem) title = p.nextText()
                "link" -> if (inItem) link = p.nextText().trim()
                "pubDate" -> if (inItem) date = p.nextText().trim()
                "description" -> if (inItem) about = p.nextText()
            }
            XmlPullParser.END_TAG -> if (p.name == "item") {
                inItem = false
                val head = plain(title).removeSuffix(" - $source").trim()
                val at = runCatching { ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
                // Fewer than four words is a section's name, not news.
                if (openable(link) && at != null && now - at < DAY && head.split(' ').size >= 4)
                    // Google's description is only the headline again.
                    out += Story("w" + head.lowercase(Locale.US).hashCode().toUInt().toString(36), head, if ("news.google.com" in link) "" else plain(about), link, source, minOf(at, now))
            }
        }
        return out
    }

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
        return groups.map { (_, g) -> g.first().copy(sources = g.map { it.source }.distinct().size, summary = g.firstNotNullOfOrNull { s -> s.summary.takeIf { it.isNotBlank() } } ?: "") }
            .sortedByDescending { it.sources * 6.0 - (now - it.at) / 3_600_000.0 - trust.indexOf(it.source) }
            .take(40)
    }
}
