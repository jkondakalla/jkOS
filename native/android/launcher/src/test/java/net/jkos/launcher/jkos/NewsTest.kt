package net.jkos.launcher.jkos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** The news' rules: which headline is up, what a feed may put there, and what a report may link to. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewsTest {
    private val now = Instant.parse("2026-12-23T18:00:00Z").toEpochMilli()
    private val hour = 3_600_000L
    private fun story(id: String, title: String = "Harbor bridge closes for repairs", source: String = "AP News", age: Long = hour) =
        Story(id, title, "", "https://example.com/$id", source, now - age)

    @Test fun `every outlet is a dot of its own on the page`() {
        for (n in 1..31) net.jkos.launcher.outlets(n).let { assertEquals(n, it.size); assertEquals("none on another", n, it.toSet().size) }
        assertEquals("no more than there is sky for", 31, net.jkos.launcher.outlets(200).size)
    }

    @Test fun `the best headline not up lately is next, and never one a day old`() {
        val l = listOf(story("a"), story("b"), story("c", age = 25 * hour), story("d"))
        assertEquals("a", pickHeadline(l, emptyMap(), null, now)?.id)
        assertEquals("b", pickHeadline(l, mapOf("a" to now - hour), "a", now)?.id)
        assertEquals("d", pickHeadline(l, mapOf("a" to now - hour, "b" to now - hour), "b", now)?.id)
        assertEquals("back after six hours", "a", pickHeadline(l, mapOf("a" to now - 6 * hour, "b" to now - hour), "b", now)?.id)
        assertEquals("all shown: still a change", "b", pickHeadline(l, l.associate { it.id to now - hour }, "a", now)?.id)
        assertNull(pickHeadline(listOf(story("c", age = 25 * hour)), emptyMap(), null, now))
        assertEquals("held: the headline first, then the best, none a day old", listOf("b", "a", "d"), peekable(l, l.first { it.id == "b" }, now).map { it.id })
        assertEquals("one that fell off the list still leads", listOf("z", "a", "b"), peekable(l, story("z"), now, 3).map { it.id })
    }

    private fun item(title: String, link: String, date: String = "Wed, 23 Dec 2026 17:00:00 GMT", about: String = "") =
        "<item><title>$title</title><link>$link</link><pubDate>$date</pubDate><description>$about</description></item>"

    @Test fun `a feed gives headlines, and nothing that isn't one`() {
        val xml = "<rss><channel><title>A channel of its own name</title><link>https://example.com/</link>" +
            item("Harbor bridge closes for repairs - AP News", "https://news.google.com/rss/articles/1", about = "&lt;a href=\"x\"&gt;Harbor&lt;/a&gt;") +
            item("Mayor says &amp;quot;no&amp;quot; to the new toll", "https://example.com/2", about = "&lt;p&gt;She said so.&lt;/p&gt;") +
            item("Photos", "https://example.com/3") + item("A story from the week before last", "https://example.com/4", "Wed, 09 Dec 2026 17:00:00 GMT") +
            item("This one opens another app entirely", "intent://scan/#Intent;end") + item("And this one runs a script", "javascript:alert(1)") +
            item("One more over a plain connection", "http://example.com/5") + "</channel></rss>"
        val got = Wire.parse(xml, "AP News", now)
        assertEquals(listOf("Harbor bridge closes for repairs", "Mayor says \"no\" to the new toll"), got.map { it.title })
        assertEquals(listOf("", "She said so."), got.map { it.summary })
    }

    @Test fun `the event most outlets carry leads, once, under the most trusted name`() {
        val l = Wire.rank(listOf(story("n", "Museum opens its new wing downtown", "NPR", 0), story("b", "Harbor bridge shut as cracks found", "BBC"),
            story("a", "Harbor bridge closes after cracks found", "AP News", 2 * hour), story("r", "Rates held steady by central bank", "Reuters")), now)
        assertEquals(listOf("a", "r", "n"), l.map { it.id })
        assertEquals(2, l[0].sources)
    }

    @Test fun `only a plain web address is opened`() {
        for (ok in listOf("https://apnews.com/article/x?y=1", "https://apnews.com")) assertTrue(ok, openable(ok))
        for (no in listOf(null, "", "http://apnews.com/x", "javascript:alert(1)", "intent://x#Intent;end", "https://apnews.com@evil.example/x", "https://a b/", "file:///sdcard/x")) assertFalse("$no", openable(no))
    }

    @Test fun `a story comes back from the phone as it was, and a report's bad links are left out`() {
        val s = story("a").copy(sources = 9, report = true, summary = "Closed for six weeks.")
        assertEquals(listOf(s), parseStories(JSONArray(listOf(storyJson(s), storyJson(s).put("url", "javascript:x")))))
        val r = parseReport(JSONObject(storyJson(s).toString()).put("state", "writing").put("how", JSONObject.NULL).put("written_at", JSONObject.NULL)
            .put("points", JSONArray("""[{"text":"Engineers found cracks.","refs":[1,2]}]""")).put("quotes", JSONArray("""[{"text":"We had to","who":"The mayor","ref":1}]"""))
            .put("cited", JSONArray("""[{"n":1,"source":"AP News","title":"t","url":"https://apnews.com/x"},{"n":2,"source":"Bad","title":"t","url":"intent://x"}]"""))
            .put("coverage", JSONArray()).put("left", 1))
        assertEquals("writing", r.state); assertNull(r.how); assertEquals(listOf("Engineers found cracks." to listOf(1, 2)), r.points)
        assertEquals(listOf("AP News"), r.cited.map { it.source }); assertEquals(1, r.left)
    }
}
