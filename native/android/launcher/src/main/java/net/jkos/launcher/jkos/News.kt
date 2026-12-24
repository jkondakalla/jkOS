package net.jkos.launcher.jkos

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant

/** A source a report leans on, or an outlet that covers the story. */
data class Cited(val n: Int, val source: String, val title: String, val url: String)
data class Quote(val text: String, val who: String, val ref: Int)

/** One story written up by AngelOS, with where each part comes from. */
data class Report(
    val story: Story, val state: String, val how: String?, val writtenAt: Long?,
    val points: List<Pair<String, List<Int>>>, val quotes: List<Quote>, val differ: String, val unclear: String,
    val cited: List<Cited>, val coverage: List<Cited>, val left: Int, val center: Int, val right: Int,
)

data class NewsAccount(val topics: List<String>, val ai: Boolean, val aiReady: Boolean)

/** Where the headlines come from now. */
enum class NewsFrom { Nowhere, Wire, Angelos }

/**
 * The news: AngelOS's stories and reports, and [Wire]'s bare headlines while AngelOS can't be asked.
 * Home only ever reads the list ([beat]), which costs no AI and wakes nothing. Reports are asked for
 * by the News screen alone.
 */
object News {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val desk get() = BearerClient("AngelOS") { "${Auth.config.apiBases.getValue("angelos")}/api/" }
    private val base get() = "${Auth.config.apiBases.getValue("angelos")}/api/"

    /** The headline beside the date, and what it was picked from. */
    var headline by mutableStateOf<Story?>(null); private set
    var from by mutableStateOf(NewsFrom.Nowhere); private set
    var stories by mutableStateOf<List<Story>>(emptyList()); private set
    private var fetchedAt = 0L
    private var triedAt = 0L
    private var since = 0L
    private var shown: Map<String, Long> = emptyMap()
    private var job: Job? = null

    /** Signed in, to an account that may use AngelOS. Whether it answers is another matter. */
    val linked: Boolean get() = Auth.user != null && "angelos" in Auth.config.apiBases && (Auth.aud.isEmpty() || "angelos" in Auth.aud)

    /** The last headlines, so Home's first frame has one. */
    fun warm() {
        if (stories.isNotEmpty()) return
        runCatching {
            val o = JSONObject(Auth.store.readPref("news") ?: return)
            stories = parseStories(o.getJSONArray("stories")); fetchedAt = o.getLong("at"); since = o.optLong("since")
            from = runCatching { NewsFrom.valueOf(o.getString("from")) }.getOrDefault(NewsFrom.Nowhere)
            val s = o.getJSONObject("shown"); shown = s.keys().asSequence().associateWith { s.getLong(it) }
            headline = stories.firstOrNull { it.id == o.optString("headline") && System.currentTimeMillis() - it.at < OLD }
        }
    }

    /** Signed out: what followed the person's topics goes with them. */
    fun clear() { stories = emptyList(); headline = null; from = NewsFrom.Nowhere; fetchedAt = 0; triedAt = 0; since = 0; shown = emptyMap() }

    /** Every minute that Home is in front: a new headline when this one has had its [every] minutes. */
    fun beat(now: Long, every: Int, following: Boolean) {
        if (headline != null && now - since in 0 until every * 60_000L) return
        if (job?.isActive == true) return
        job = scope.launch {
            if (now - fetchedAt !in 0 until FRESH && now - triedAt !in 0 until RETRY) {
                triedAt = now
                runCatching { withContext(Dispatchers.IO) { gather(now, following) } }.onSuccess { (l, f) -> stories = l; from = f; fetchedAt = now }
            }
            val next = pickHeadline(stories, shown, headline?.id, now)
            if (next == null) { if (headline?.let { now - it.at >= OLD } == true) headline = null; return@launch }
            headline = next; since = now
            shown = shown.filterValues { now - it < AGAIN } + (next.id to now)
            val o = JSONObject().put("stories", JSONArray(stories.take(40).map(::storyJson))).put("at", fetchedAt).put("since", since)
                .put("from", from.name).put("headline", next.id).put("shown", JSONObject(shown))
            withContext(Dispatchers.IO) { runCatching { Auth.store.writePref("news", o.toString()) } }
        }
    }

    /** Settings changed: the next beat starts over. */
    fun again() { since = 0; fetchedAt = 0; triedAt = 0 }

    private suspend fun gather(now: Long, following: Boolean): Pair<List<Story>, NewsFrom> {
        if (linked) {
            val mine = runCatching { if (following) stories("following").ifEmpty { stories("top") } else stories("top") }.getOrNull()
            if (!mine.isNullOrEmpty()) return mine to NewsFrom.Angelos
        }
        return Wire.read(now) to NewsFrom.Wire
    }

    // ── AngelOS, for the News screen ─────────────────────────────────────────

    private suspend fun get(path: String) = withContext(Dispatchers.IO) { desk.call("GET", base + path).text }

    suspend fun stories(view: String, q: String = ""): List<Story> =
        parseStories(JSONArray(get("stories?view=$view&limit=40" + if (q.isBlank()) "" else "&q=" + URLEncoder.encode(q.trim(), "UTF-8"))))

    suspend fun picture(id: String): ByteArray = withContext(Dispatchers.IO) { desk.call("GET", "${base}picture/${URLEncoder.encode(id, "UTF-8")}").body }

    suspend fun wire(): List<Story> = withContext(Dispatchers.IO) { Wire.read(System.currentTimeMillis()) }

    suspend fun report(id: String): Report = parseReport(JSONObject(get("report/$id")))

    /** Have it written: this story, or the day's top ones. The suite's AI switch goes along. */
    suspend fun write(id: String? = null) {
        val body = JSONObject().put("ai", Jkos.ai).apply { if (id != null) put("story", id) }
        withContext(Dispatchers.IO) { desk.call("POST", "${base}reports", body.toString()) }
    }

    suspend fun account(): NewsAccount = parseAccount(JSONObject(get("settings")))

    suspend fun save(topics: List<String>? = null, ai: Boolean? = null): NewsAccount {
        val body = JSONObject().apply { if (topics != null) put("topics", JSONArray(topics)); if (ai != null) put("ai", ai) }
        return withContext(Dispatchers.IO) { parseAccount(JSONObject(desk.call("PATCH", "${base}settings", body.toString()).text)) }
    }

    private const val FRESH = 10 * 60_000L
    private const val RETRY = 5 * 60_000L
}

/** A headline older than this isn't news. */
private const val OLD = 24 * 3_600_000L
/** How long before a headline that was up may come round again. */
private const val AGAIN = 6 * 3_600_000L

/** The best story not up lately; when all have been, the best one that isn't up now. */
internal fun pickHeadline(stories: List<Story>, shown: Map<String, Long>, current: String?, now: Long): Story? {
    val fresh = stories.filter { now - it.at < OLD }.take(20)
    return fresh.firstOrNull { s -> shown[s.id]?.let { now - it >= AGAIN } ?: true } ?: fresh.firstOrNull { it.id != current } ?: fresh.firstOrNull()
}

/** What a hold on the headline lets down: [on], the headline itself, then the day's best. */
internal fun peekable(stories: List<Story>, on: Story?, now: Long, n: Int = 10): List<Story> =
    if (on == null) emptyList() else (listOf(on) + stories.filter { it.id != on.id && now - it.at < OLD }).take(n)

private fun time(o: JSONObject, k: String): Long? = runCatching { Instant.parse(o.getString(k)).toEpochMilli() }.getOrNull()
private fun <T> JSONArray?.each(f: (JSONObject) -> T?): List<T> = if (this == null) emptyList() else (0 until length()).mapNotNull { i -> optJSONObject(i)?.let(f) }
private fun str(o: JSONObject, k: String) = if (o.isNull(k)) "" else o.optString(k)

internal fun parseStory(o: JSONObject): Story? {
    val url = str(o, "url")
    if (str(o, "id").isEmpty() || str(o, "title").isEmpty() || !openable(url)) return null
    return Story(o.getString("id"), o.getString("title"), str(o, "summary"), url, str(o, "source"), time(o, "at") ?: return null, o.optInt("sources", 1), o.optBoolean("report"),
        str(o, "picture").takeIf { it.isNotEmpty() }?.let { Picture(it, str(o, "picture_url")) }?.takeIf { it.url.isEmpty() || Pictures.allowed(it.url) })
}
/** Every list comes through here, the one kept on the phone too: what isn't a headline goes no further. */
internal fun parseStories(a: JSONArray): List<Story> = a.each(::parseStory).filter { isHeadline(it.title, it.source) }
internal fun storyJson(s: Story): JSONObject = JSONObject().put("id", s.id).put("title", s.title).put("summary", s.summary).put("url", s.url)
    .put("source", s.source).put("at", Instant.ofEpochMilli(s.at).toString()).put("sources", s.sources).put("report", s.report)
    .apply { s.picture?.let { put("picture", it.by); if (it.url.isNotEmpty()) put("picture_url", it.url) } }

private fun cited(o: JSONObject): Cited? = str(o, "url").takeIf { openable(it) }?.let { Cited(o.optInt("n"), str(o, "source"), str(o, "title"), it) }

internal fun parseReport(o: JSONObject): Report = Report(
    parseStory(o) ?: throw org.json.JSONException("not a story"), str(o, "state").ifEmpty { "idle" }, str(o, "how").ifEmpty { null }, time(o, "written_at"),
    o.optJSONArray("points").each { p -> str(p, "text") to (p.optJSONArray("refs")?.let { r -> List(r.length()) { r.optInt(it) } } ?: emptyList()) },
    o.optJSONArray("quotes").each { Quote(str(it, "text"), str(it, "who"), it.optInt("ref")) }, str(o, "differ"), str(o, "unclear"),
    o.optJSONArray("cited").each(::cited), o.optJSONArray("coverage").each(::cited), o.optInt("left"), o.optInt("center"), o.optInt("right"),
)

private fun parseAccount(o: JSONObject) = NewsAccount(o.optJSONArray("topics")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(), o.optBoolean("ai", true), o.optBoolean("ai_ready"))
