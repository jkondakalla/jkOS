package net.jkos.launcher.tonearm

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jkos.launcher.plex.Plex
import net.jkos.launcher.plex.PlexItem
import net.jkos.launcher.plex.amongNames
import net.jkos.launcher.plex.sameName
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** A record on the shelf: an album, artist or playlist in Plexamp, or [BOOK], whatever Audible is in the middle of. */
data class Fav(val kind: String, val title: String, val by: String = "", val key: String = "", val server: String = "") {
    val id get() = if (kind == BOOK) BOOK else "$server/$kind/$key"
    /** One record from end to end, so that a song can be told to be from it. */
    val whole get() = kind == BOOK || kind == "album"
    fun json(): JSONObject = JSONObject().put("kind", kind).put("title", title).put("by", by).put("key", key).put("server", server)
    companion object {
        const val BOOK = "book"
        val book = Fav(BOOK, "Current book", "Audible")
        fun of(o: JSONObject) = Fav(o.getString("kind"), o.getString("title"), o.optString("by"), o.optString("key"), o.optString("server"))
    }
}

/** A favorite with its cover, as a screen draws it. */
data class Disc(val fav: Fav, val art: ImageBitmap?, val title: String = fav.title, val under: String = kindName(fav.kind))
fun kindName(kind: String) = when (kind) { Fav.BOOK -> "Audiobook"; else -> kind.replaceFirstChar { it.uppercase() } }
/** What a swipe on the record goes through. [on] and [starting] are favorites' ids. */
data class Shelf(val discs: List<Disc> = emptyList(), val on: String? = null, val starting: String? = null) {
    /**
     * What a swipe goes round, and where in it what's playing is. A null is the song itself: it always
     * has a place. An album or book that's on is that place; a playlist or an artist is only where the
     * music came from, so the song stands right after it, and it can be started again.
     */
    fun ring(): Pair<List<Disc?>, Int> {
        val i = discs.indexOfFirst { it.fav.id == on }
        return when {
            i < 0 -> (listOf<Disc?>(null) + discs) to 0
            starting == on || discs[i].fav.whole -> discs to i
            else -> (discs.take(i + 1) + null + discs.drop(i + 1)) to i + 1
        }
    }
}

/** What is on, given that [on] was: an album or book that is a favorite is known by itself; a playlist or artist only by having been started. */
fun onNow(list: List<Fav>, on: String?, p: Playing): String? {
    val was = list.firstOrNull { it.id == on }
    if (was != null && !was.whole && p.pkg == Sessions.PLEXAMP) return on
    return if (p.pkg == Sessions.AUDIBLE) list.firstOrNull { it.kind == Fav.BOOK }?.id
        else list.filter { it.kind == "album" && sameName(it.title, p.album) }.let { l -> l.firstOrNull { it.id == on } ?: l.firstOrNull { sameName(it.by, p.artist) } ?: l.singleOrNull() }?.id
}

/** [l] with the one at [from] moved to [to]. */
fun <T> moved(l: List<T>, from: Int, to: Int): List<T> = if (from !in l.indices || to !in l.indices) l else l.toMutableList().apply { add(to, removeAt(from)) }

/** The favorites, in the person's order, on the phone only. Home's process. */
object Favorites {
    var list by mutableStateOf<List<Fav>>(emptyList()); private set
    /** The one started last, while it is still what's on as far as Home knows. */
    var on by mutableStateOf<String?>(null); private set
    /** Picked, and not heard yet. */
    var starting by mutableStateOf<Fav?>(null); private set
    var trouble by mutableStateOf<String?>(null)
    var book by mutableStateOf<Playing?>(null); private set
    /** Home is in front. Android lets a link open only then. */
    var front = false
    private val covers = mutableStateMapOf<String, ImageBitmap>()
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        val o = WatchFiles.read(app, WatchFiles.FAVORITES)
        list = o?.optJSONArray("list")?.let { a -> (0 until a.length()).mapNotNull { runCatching { Fav.of(a.getJSONObject(it)) }.getOrNull() } }
            ?: if (hasBook) listOf(Fav.book) else emptyList()
        on = o?.optString("on")?.takeIf { it.isNotEmpty() }
        scope.launch {
            val got = withContext(Dispatchers.IO) { list.mapNotNull { f -> WatchFiles.readCover(app, coverName(f))?.let { f.id to it } } }
            covers.putAll(got)
        }
        reread()
    }

    val hasBook: Boolean get() = app.packageManager.getLaunchIntentForPackage(Sessions.AUDIBLE) != null

    /** The book's name and cover, as Audible last showed them. */
    fun reread() { scope.launch { book = withContext(Dispatchers.IO) { lastRecord(app, WatchFiles.BOOK) } } }

    fun cover(f: Fav): ImageBitmap? = if (f.kind == Fav.BOOK) book?.art else covers[f.id]
    fun shelf() = Shelf(list.map { f -> if (f.kind == Fav.BOOK) Disc(f, cover(f), book?.title ?: f.title) else Disc(f, cover(f)) }, on, starting?.id)
    fun has(id: String) = list.any { it.id == id }
    fun of(i: PlexItem) = Fav(i.kind, i.title, i.by, i.key, Plex.server)

    /** [art] is shown until the server's own cover is here. [first] puts it before the others. */
    fun add(f: Fav, thumb: String? = null, art: ImageBitmap? = null, first: Boolean = false) {
        if (has(f.id)) return
        if (art != null && f.kind != Fav.BOOK) covers[f.id] = art
        list = if (first) listOf(f) + list else list + f
        save()
        if (thumb != null) scope.launch {
            Plex.cover(thumb)?.let { covers[f.id] = it }
            runCatching { Plex.bytes(thumb) }.getOrNull()?.let { b -> withContext(Dispatchers.IO) { WatchFiles.writeCover(app, coverName(f), b) } }
        }
    }

    fun remove(f: Fav) { list = list.filter { it.id != f.id }; covers.remove(f.id); if (on == f.id) on = null; save(); WatchFiles.writeCover(app, coverName(f), null) }
    fun move(from: Int, to: Int) { list = moved(list, from, to) }
    fun save() = WatchFiles.write(app, WatchFiles.FAVORITES, JSONObject().put("list", JSONArray(list.map { it.json() })).put("on", on.orEmpty()))

    private fun coverName(f: Fav) = "fav-" + f.id.replace(Regex("[^A-Za-z0-9]+"), "-")

    fun start(f: Fav) {
        job?.cancel(); Resume.cancel()
        on = f.id; starting = f; trouble = null; save()
        job = scope.launch {
            val ok = try { if (f.kind == Fav.BOOK) Starter.book(app) else Starter.start(app, f) } finally { if (starting == f) starting = null }
            if (!ok) { on = null; save(); trouble = if (f.kind == Fav.BOOK) "Audible didn't start" else "Plexamp didn't start ${f.title}" }
        }
    }

    /** What's on may have been chosen in the app itself. */
    fun heard(p: Playing?) {
        if (starting != null || p == null) return
        val now = onNow(list, on, p)
        if (now != on) { on = now; save() }
    }
}

/** Whether what [now] says is what was asked for. A playlist can't be told by a track, so there a new track is the sign. */
fun isPlaying(f: Fav, now: Heard, before: Heard?): Boolean = now.playing && when (f.kind) {
    "album" -> sameName(now.album, f.title)
    "artist" -> amongNames(f.title, now.artist) || amongNames(f.title, now.albumArtist)
    else -> before == null || now.title != before.title || now.album != before.album
}
data class Heard(val title: String, val album: String, val artist: String, val albumArtist: String, val playing: Boolean)

/**
 * Starts a favorite in Plexamp. No page says how another app may do that, so it tries each way Android
 * has, listens for whether the right music came on, and from then on begins with the one that worked.
 * The first three speak to Plexamp's session and leave Home up; a link opens Plexamp.
 */
object Starter {
    class Way(val id: String, val name: String, val action: Long, val go: (Context, MediaController?, Fav) -> Boolean) { val link get() = action == 0L }

    private fun item(f: Fav) = "server://${f.server}/com.plexapp.plugins.library" + if (f.kind == "playlist") "/playlists/${f.key}" else "/library/metadata/${f.key}"
    private fun page(f: Fav, tail: String = "") = "player/playback/playMedia?uri=" + URLEncoder.encode(item(f) + tail, "UTF-8")
    private fun open(c: Context, url: String) = runCatching {
        c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(Sessions.PLEXAMP).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    val ways = listOf(
        Way("uri", "Address to its player", PlaybackState.ACTION_PLAY_FROM_URI) { _, m, f -> m?.transportControls?.playFromUri(Uri.parse("https://listen.plex.tv/" + page(f)), null); m != null },
        Way("id", "Item to its player", PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) { _, m, f -> m?.transportControls?.playFromMediaId(item(f), null); m != null },
        Way("search", "Search in its player", PlaybackState.ACTION_PLAY_FROM_SEARCH) { _, m, f -> m?.transportControls?.playFromSearch(listOf(f.title, f.by).filter { it.isNotBlank() }.joinToString(" "), hints(f)); m != null },
        Way("link", "Plexamp link", 0) { c, _, f -> open(c, "https://listen.plex.tv/" + page(f)) },
        Way("items", "Link to its songs", 0) { c, _, f -> open(c, "https://listen.plex.tv/" + page(f, if (f.kind == "playlist") "/items" else "/children")) },
        Way("scheme", "plexamp:// link", 0) { c, _, f -> open(c, "plexamp://" + page(f)) },
    )

    /** What Android's own voice search sends along. */
    private fun hints(f: Fav) = Bundle().apply {
        val (focus, key) = when (f.kind) {
            "album" -> "vnd.android.cursor.item/album" to "android.intent.extra.album"
            "artist" -> "vnd.android.cursor.item/artist" to "android.intent.extra.artist"
            else -> "vnd.android.cursor.item/playlist" to "android.intent.extra.playlist"
        }
        putString("android.intent.extra.focus", focus); putString(key, f.title)
        if (f.kind == "album" && f.by.isNotBlank()) putString("android.intent.extra.artist", f.by)
    }

    /** The order to try them in for one kind: what worked, then the untried, without those that didn't. All failed: from the start. */
    fun order(known: String?, failed: Set<String>, ids: List<String> = ways.map { it.id }): List<String> =
        if (known != null && known in ids) listOf(known) + (ids - known - failed) else (ids - failed).ifEmpty { ids }

    /** What came of each way, for Tonearm's page: "album" → way → worked. */
    fun tried(c: Context): Map<String, Map<String, Boolean>> = WatchFiles.read(c, WatchFiles.WAYS)?.let { o ->
        o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { w -> w.keys().asSequence().associateWith { w.getBoolean(it) } } }
    }.orEmpty()

    /** For Tonearm's page: each way, and how it stands. */
    fun report(c: Context): List<Triple<String, String, Boolean>> {
        val tried = tried(c); val can = session(c)?.playbackState?.actions
        return ways.map { w ->
            val by = tried.mapNotNull { (kind, t) -> t[w.id]?.let { kind to it } }
            val good = by.filter { it.second }.map { it.first + "s" }
            Triple(w.name, when {
                good.isNotEmpty() -> "Works for " + good.joinToString(" and ")
                by.isNotEmpty() -> "Didn't work"
                !w.link && can != null && can and w.action == 0L -> "Not offered"
                else -> "Not tried yet"
            }, good.isNotEmpty())
        }
    }

    fun forget(c: Context) = WatchFiles.write(c, WatchFiles.WAYS, null)

    private fun note(c: Context, kind: String, way: String, ok: Boolean) {
        val o = WatchFiles.read(c, WatchFiles.WAYS) ?: JSONObject()
        WatchFiles.write(c, WatchFiles.WAYS, o.put(kind, (o.optJSONObject(kind) ?: JSONObject()).put(way, ok)))
    }

    private fun session(c: Context) = Sessions.now(c).firstOrNull { it.packageName == Sessions.PLEXAMP }
    private fun heard(m: MediaController?): Heard? = m?.metadata?.let { d ->
        fun s(k: String) = d.getString(k).orEmpty()
        Heard(s(MediaMetadata.METADATA_KEY_TITLE), s(MediaMetadata.METADATA_KEY_ALBUM), s(MediaMetadata.METADATA_KEY_ARTIST), s(MediaMetadata.METADATA_KEY_ALBUM_ARTIST), m.playbackState?.state == PlaybackState.STATE_PLAYING)
    }

    suspend fun start(c: Context, f: Fav): Boolean {
        if (c.packageManager.getLaunchIntentForPackage(Sessions.PLEXAMP) == null) return false
        // On already, or stopped halfway: go on with it.
        if (f.kind != "playlist") session(c)?.let { m -> if (heard(m)?.let { isPlaying(f, it.copy(playing = true), null) } == true) { m.transportControls.play(); return true } }
        val tried = tried(c)[f.kind].orEmpty()
        val order = order(tried.entries.firstOrNull { it.value }?.key, tried.filterValues { !it }.keys)
        var woken: MediaController? = null; var asked = false
        // Closed until now: it needs a while before it hears anything, and its silence says nothing about the way.
        val cold = !Sessions.live(session(c))
        for (w in order.map { id -> ways.first { it.id == id } }) {
            if (!w.link) {
                if (!asked) { woken = Resume.session(c, Sessions.PLEXAMP); asked = true; if (cold) awake(c) }
                woken = session(c) ?: woken
                val can = woken?.playbackState?.actions ?: 0
                if (woken == null || can and w.action == 0L) continue // It says itself that it can't.
            }
            else if (!Favorites.front) return false
            val before = heard(session(c))
            if (!w.go(c, woken, f)) { note(c, f.kind, w.id, false); continue }
            var ok = came(c, f, before, if (w.link) 15_000 else if (cold) 2_500 else 5_000)
            if (cold && !w.link) repeat(2) { if (!ok && heard(session(c))?.playing != true) { w.go(c, session(c) ?: woken, f); ok = came(c, f, before, 2_500) } }
            if (ok || !cold) note(c, f.kind, w.id, ok)
            if (ok) return true
            // A link has put Plexamp in front. Another would only pile on: the next press tries that one.
            if (w.link) return false
        }
        return false
    }

    /** Until a player that was just woken has its music back, or long enough for one that never says so. */
    private suspend fun awake(c: Context) { repeat(24) { if (Sessions.live(session(c))) return; delay(250) } }

    private suspend fun came(c: Context, f: Fav, before: Heard?, ms: Long): Boolean {
        repeat((ms / 250).toInt()) { delay(250); heard(session(c))?.let { if (isPlaying(f, it, before)) return true } }
        return false
    }

    /** Audible goes on where it was. */
    suspend fun book(c: Context): Boolean = Resume.started(c, Sessions.AUDIBLE)
}
