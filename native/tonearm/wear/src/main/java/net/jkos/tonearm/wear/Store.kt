package net.jkos.tonearm.wear

import android.content.Context
import net.jkos.tonearm.lessons.FacetState
import net.jkos.tonearm.lessons.LearnerSettings
import net.jkos.tonearm.lessons.Pack
import net.jkos.tonearm.lessons.Review
import net.jkos.tonearm.lessons.Sessions
import net.jkos.tonearm.lessons.Sync
import net.jkos.tonearm.lessons.Wire
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * Everything the watch keeps, as files under its no-backup dir, so a lesson never needs the
 * phone: each course's pack, the server's last states, the answers not yet acknowledged, the
 * settings, and the nudge counters. Writes go to a temp file and are renamed into place.
 */
class Store private constructor(private val dir: File) {
    private val lock = Any()
    private val packCache = HashMap<String, Pair<Long, Pack>>()

    fun courses(): List<String> = File(dir, "packs").listFiles()?.map { it.name.removeSuffix(".json") }?.sorted() ?: emptyList()

    fun putPack(course: String, json: String) = synchronized(lock) { write("packs/$course.json", json); packCache.remove(course) }

    fun pack(course: String): Pack? = synchronized(lock) {
        val f = File(dir, "packs/$course.json")
        if (!f.exists()) return null
        packCache[course]?.takeIf { it.first == f.lastModified() }?.let { return it.second }
        val p = runCatching { Pack.parse(f.readText()) }.getOrNull() ?: return null
        packCache[course] = f.lastModified() to p
        p
    }

    /** The server's states for a course; the phone always sends all of them (see Wire). */
    fun putServerState(course: String, json: String) = synchronized(lock) {
        Pack.parseStates(json) // refuse anything unreadable before it replaces good states
        write("state/$course.json", json)
    }

    private fun serverStates(course: String): Map<String, FacetState> =
        read("state/$course.json")?.let { Pack.parseStates(it) } ?: emptyMap()

    /** What a lesson should start from: the server's states with unacknowledged answers on top. */
    fun states(course: String): MutableMap<String, FacetState> = synchronized(lock) {
        val pack = pack(course) ?: return mutableMapOf()
        Sync.reconcile(serverStates(course), pending().filter { pack.facet(it.facet) != null }, pack)
    }

    fun addPending(reviews: List<Review>) = synchronized(lock) {
        val all = LinkedHashMap<String, Review>()
        pending().forEach { all[it.id] = it }
        reviews.forEach { all.putIfAbsent(it.id, it) }
        write("pending.json", JSONArray(all.values.map { it.toJson() }).toString())
    }

    fun pending(): List<Review> = synchronized(lock) {
        read("pending.json")?.let { s -> JSONArray(s).let { a -> (0 until a.length()).map { Review.fromJson(a.getJSONObject(it)) } } } ?: emptyList()
    }

    fun acknowledge(ids: Set<String>) = synchronized(lock) {
        val left = pending().filter { it.id !in ids }
        write("pending.json", JSONArray(left.map { it.toJson() }).toString())
        // answers the phone has are kept a day longer, to count new facets started today
        val today = todaysAnswers() + pending().filter { it.id in ids }
        write("today.json", JSONArray(today.distinctBy { it.id }.map { it.toJson() }).toString())
    }

    fun settings(): LearnerSettings = read("settings.json")?.let { runCatching { LearnerSettings.parse(it) }.getOrNull() } ?: LearnerSettings()
    fun putSettings(json: String) = write("settings.json", json)

    /** Every answer given since local midnight, sent or not. */
    fun todaysAnswers(now: Long = System.currentTimeMillis()): List<Review> {
        val zone = runCatching { ZoneId.of(settings().timeZone) }.getOrDefault(ZoneId.systemDefault())
        val midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val kept = read("today.json")?.let { s -> JSONArray(s).let { a -> (0 until a.length()).map { Review.fromJson(a.getJSONObject(it)) } } } ?: emptyList()
        return (kept + pending()).distinctBy { it.id }.filter { it.at >= midnight }
    }

    /** Cards waiting across courses: what is due, plus what new facets today still allows. */
    fun work(now: Long = System.currentTimeMillis()): Int {
        val s = settings()
        var due = 0
        var available = 0
        for (c in courses()) {
            val pack = pack(c) ?: continue
            val counts = Sessions.build(now, pack.sessionFacets(states(c)), pack.itemRequires, Wire.WATCH_KINDS, 1, 0).counts
            due += counts.due + counts.learning
            available += counts.available
        }
        val newLeft = (s.newPerDay - newToday()).coerceAtLeast(0)
        return due + minOf(available, newLeft)
    }

    fun newToday(): Int {
        val today = todaysAnswers()
        // a facet is "new today" if the server had no state for it before today's first answer
        val before = courses().flatMap { serverStates(it).entries }.associate { it.key to it.value }
            .filterValues { it.lastReviewAt == null || it.lastReviewAt!! < (today.minOfOrNull { r -> r.at } ?: Long.MAX_VALUE) }
        return Sync.newStartedToday(today, before)
    }

    // nudge bookkeeping
    fun nudgeLog(): JSONObject = read("nudges.json")?.let { JSONObject(it) } ?: JSONObject()
    fun putNudgeLog(o: JSONObject) = write("nudges.json", o.toString())

    private fun read(rel: String): String? = File(dir, rel).takeIf { it.exists() }?.readText()

    private fun write(rel: String, text: String) {
        val f = File(dir, rel)
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(f)
    }

    companion object {
        @Volatile private var instance: Store? = null
        fun of(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(File(context.applicationContext.noBackupFilesDir, "sylibos")).also { instance = it }
        }
    }
}
