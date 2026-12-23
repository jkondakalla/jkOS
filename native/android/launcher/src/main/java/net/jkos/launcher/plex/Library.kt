package net.jkos.launcher.plex

import net.jkos.launcher.fold
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/* What Plex says, as plain values. No Android here, so LogicTest holds it. */

/** An album, artist or playlist. [by] is an album's artist, [seen] when it was last played, [count] a playlist's songs. */
data class PlexItem(val key: String, val kind: String, val title: String, val by: String = "", val thumb: String? = null, val seen: Long = 0, val count: Int = 0) {
    internal val words by lazy(LazyThreadSafetyMode.PUBLICATION) { split(title) }
    internal val byWords by lazy(LazyThreadSafetyMode.PUBLICATION) { split(by) }
}

internal data class PlexUri(val uri: String, /** 0 at home, 1 from outside, 2 through Plex's relay. */ val kind: Int)
internal data class PlexServer(val id: String, val token: String, val uris: List<PlexUri>, val sections: List<String> = emptyList()) {
    fun json(): JSONObject = JSONObject().put("id", id).put("token", token).put("sections", JSONArray(sections))
        .put("uris", JSONArray(uris.map { JSONObject().put("uri", it.uri).put("kind", it.kind) }))
    companion object {
        fun of(o: JSONObject) = PlexServer(o.getString("id"), o.getString("token"), o.getJSONArray("uris").objects().map { PlexUri(it.getString("uri"), it.getInt("kind")) },
            o.getJSONArray("sections").let { a -> List(a.length()) { a.getString(it) } })
    }
}

/** Where a Plex token may go: Plex itself, and the names Plex gives servers and holds the certificates of. */
fun plexHost(url: String): Boolean = runCatching {
    val u = URI(url)
    u.scheme == "https" && u.userInfo == null && (u.host == "plex.tv" || u.host.endsWith(".plex.direct"))
}.getOrDefault(false)

/** The person's own servers first. An address outside [plexHost] is left out. */
internal fun parseServers(json: String): List<PlexServer> = JSONArray(json).objects()
    .filter { "server" in it.optString("provides").split(',') }
    .sortedByDescending { it.optBoolean("owned") }
    .mapNotNull { o ->
        val uris = o.optJSONArray("connections")?.objects().orEmpty().mapNotNull { c ->
            c.text("uri")?.takeIf(::plexHost)?.let { PlexUri(it, if (c.optBoolean("relay")) 2 else if (c.optBoolean("local")) 0 else 1) }
        }
        val token = o.text("accessToken"); val id = o.text("clientIdentifier")
        if (token == null || id == null || uris.isEmpty()) null else PlexServer(id, token, uris)
    }

internal fun parseMusicSections(json: String): List<String> =
    JSONObject(json).getJSONObject("MediaContainer").optJSONArray("Directory")?.objects().orEmpty().filter { it.optString("type") == "artist" }.map { it.getString("key") }

private fun item(o: JSONObject): PlexItem? {
    val kind = o.optString("type"); val key = o.text("ratingKey") ?: return null; val title = o.text("title") ?: return null
    if (kind != "album" && kind != "artist" && !(kind == "playlist" && o.optString("playlistType", "audio") == "audio")) return null
    return PlexItem(key, kind, title, o.text("parentTitle").orEmpty(), o.text("thumb") ?: o.text("composite"), o.optLong("lastViewedAt"), o.optInt("leafCount"))
}

fun parseItems(json: String): List<PlexItem> = JSONObject(json).getJSONObject("MediaContainer").optJSONArray("Metadata")?.objects().orEmpty().mapNotNull(::item)

/** A search's answer: one hub per kind, films and shows among them. */
fun parseHubs(json: String): List<PlexItem> = JSONObject(json).getJSONObject("MediaContainer").optJSONArray("Hub")?.objects().orEmpty()
    .flatMap { it.optJSONArray("Metadata")?.objects().orEmpty().mapNotNull(::item) }

/** In the server's own shape, so one reader does for both. */
fun itemsJson(l: List<PlexItem>): String = JSONObject().put("MediaContainer", JSONObject().put("Metadata", JSONArray(l.map {
    JSONObject().put("ratingKey", it.key).put("type", it.kind).put("title", it.title).put("parentTitle", it.by).put("thumb", it.thumb).put("lastViewedAt", it.seen).put("leafCount", it.count)
}))).toString()

private val GAPS = Regex("[^\\p{L}\\p{N}]+")
private val QUOTES = Regex("['’‘`]")
private fun split(s: String): List<String> = fold(s).replace(QUOTES, "").split(GAPS).filter { it.isNotEmpty() }.ifEmpty { listOf(fold(s)) }

/** A name without its accents, quotes, case and marks: the same for all its spellings. */
internal fun nameKey(s: String): String = split(s).joinToString(" ")

/** Whether [who] is one of the artists in [all]: "The Moons" is in "The Moons & Slow Tide". */
fun amongNames(who: String, all: String): Boolean = who.isNotBlank() && " ${nameKey(who)} " in " ${nameKey(all)} "

/** The albums and playlists by [nameKey], so that what's playing is found at once in a library of any size. */
class Names(items: List<PlexItem>) {
    private val by = items.filter { it.kind != "artist" }.groupBy { nameKey(it.title) }
    fun album(title: String, artist: String): PlexItem? {
        if (title.isBlank()) return null
        val same = by[nameKey(title)].orEmpty().filter { it.kind == "album" }
        return same.firstOrNull { sameName(it.by, artist) } ?: same.singleOrNull()
    }
    fun playlist(title: String): PlexItem? = if (title.isBlank()) null else by[nameKey(title)].orEmpty().singleOrNull { it.kind == "playlist" }
}

/** The same name, whatever its accents, quotes, case and marks. */
fun sameName(a: String, b: String): Boolean = a.isNotBlank() && split(a) == split(b)

/**
 * Every word typed must start a word of the title or of the artist: "neil har" finds Harvest. What is
 * called exactly that comes first, then titles that start so, then the rest; what was played lately wins a tie.
 */
fun findItems(all: List<PlexItem>, query: String, most: Int = 40): List<PlexItem> {
    if (query.isBlank()) return emptyList()
    val q = split(query)
    fun rank(i: PlexItem): Int? {
        if (!q.all { w -> i.words.any { it.startsWith(w) } || i.byWords.any { it.startsWith(w) } }) return null
        return when {
            i.words == q -> 0
            i.words.size >= q.size && q.indices.all { i.words[it].startsWith(q[it]) } -> 1
            q.all { w -> i.words.any { it.startsWith(w) } } -> 2
            else -> 3
        }
    }
    val by = mapOf("artist" to 0, "playlist" to 1)
    return all.mapNotNull { i -> rank(i)?.let { it to i } }
        .sortedWith(compareBy<Pair<Int, PlexItem>>({ it.first }, { -it.second.seen }, { by[it.second.kind] ?: 2 }, { it.second.title.length })).take(most).map { it.second }
}
