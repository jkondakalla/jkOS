package net.jkos.launcher.plex

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import net.jkos.launcher.jkos.KeystoreBox
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/**
 * The person's own Plex music, to pick favorites from. Plexamp lets no app browse it, so this asks
 * the Plex server itself, under a sign-in the person gives on Plex's own page (a PIN; this app never
 * sees a password). It reads titles and covers and changes nothing there.
 */
object Plex {
    private const val ACCOUNT = "https://plex.tv/api/v2"
    private const val PRODUCT = "jkOS Launcher"
    private const val PIN_MS = 25 * 60_000L
    private const val INDEX_MS = 12 * 3_600_000L
    /** Everything a row needs is left; the biographies are most of the weight. */
    private const val LEAN = "excludeFields=summary,guid,parentGuid,studio,art,parentThumb,parentKey,key,originallyAvailableAt,rating,addedAt,updatedAt,titleSort&excludeElements=Image,UltraBlurColors,Genre,Director,Guid"

    /** Null until the sealed file has been read. */
    var signedIn by mutableStateOf<Boolean?>(null); private set
    /** Plex's page is open and it hasn't said yes yet. */
    var waiting by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var library by mutableStateOf<List<PlexItem>>(emptyList()); private set
    var playlists by mutableStateOf<List<PlexItem>>(emptyList()); private set
    var recent by mutableStateOf<List<PlexItem>>(emptyList()); private set
    /** [library] and [playlists] by name; null until the titles are here. */
    var names by mutableStateOf<Names?>(null); private set
    val server: String get() = kept.server?.id.orEmpty()

    private lateinit var app: Context
    private lateinit var store: PlexStore
    @Volatile private var kept = Kept()
    @Volatile private var base: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val finding = Mutex()
    private var polling: Job? = null
    private var loading: Job? = null

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext; store = PlexStore(app)
        scope.launch {
            kept = store.read()
            signedIn = kept.token != null
            // The titles are on the phone already: Favorites shouldn't have to wait for them.
            if (kept.token != null) shelve()
            if (kept.pin != 0L) poll()
        }
    }

    // ── Signing in ───────────────────────────────────────────────────────────

    fun signIn(a: Activity) {
        message = null; waiting = true
        scope.launch {
            try {
                if (kept.client.isEmpty()) keep(kept.copy(client = UUID.randomUUID().toString()))
                val pin = JSONObject(account("POST", "/pins?strong=true", null))
                keep(kept.copy(pin = pin.getLong("id"), pinAt = System.currentTimeMillis()))
                val page = "https://app.plex.tv/auth#?clientID=${enc(kept.client)}&code=${enc(pin.getString("code"))}&${enc("context[device][product]")}=${enc(PRODUCT)}"
                withContext(Dispatchers.Main) { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)).addCategory(Intent.CATEGORY_BROWSABLE)) }
                poll()
            } catch (e: Exception) { waiting = false; message = if (e is IOException) "Couldn't reach Plex. Try again." else "No browser to sign in with." }
        }
    }

    fun stopWaiting() { polling?.cancel(); waiting = false; scope.launch { keep(kept.copy(pin = 0)) } }

    @Synchronized private fun poll() {
        polling?.cancel(); waiting = true
        polling = scope.launch {
            while (kept.pin != 0L && System.currentTimeMillis() - kept.pinAt < PIN_MS) {
                val got = runCatching { JSONObject(account("GET", "/pins/${kept.pin}", null)).text("authToken") }
                if (got.exceptionOrNull() is Refused) break // The PIN is gone.
                got.getOrNull()?.let { t ->
                    keep(kept.copy(token = t, pin = 0)); waiting = false; message = null; signedIn = true
                    refresh(force = true); return@launch
                }
                delay(1_500)
            }
            keep(kept.copy(pin = 0)); waiting = false; message = "That sign-in ran out. Try again."
        }
    }

    /** Ends it on Plex's side too, then forgets everything here. */
    fun signOut() {
        val t = kept.token
        polling?.cancel(); loading?.cancel(); waiting = false; signedIn = false
        library = emptyList(); names = null; playlists = emptyList(); recent = emptyList(); covers.evictAll(); base = null
        val client = kept.client; kept = Kept(client = client)
        scope.launch {
            store.write(kept); dir().deleteRecursively()
            val told = t == null || runCatching { account("DELETE", "/users/signout", t, client) }.isSuccess
            message = if (told) null else "Signed out here, but Plex couldn't be told. Remove \"$PRODUCT\" under Authorized Devices in your Plex account."
        }
    }

    private fun keep(k: Kept) { kept = k; store.write(k) }

    // ── The server ───────────────────────────────────────────────────────────

    /** Where the server answers now: at home first, then from outside, then through Plex's relay. */
    private suspend fun root(anew: Boolean = false): String = finding.withLock {
        base?.let { return it }
        if (!anew) kept.server?.let { s -> reach(s)?.let { base = it; return it } }
        // None known, or it has moved.
        val all = parseServers(account("GET", "/resources?includeHttps=1&includeRelay=1", kept.token ?: throw Refused()))
        for (s in all) {
            val at = reach(s) ?: continue
            val music = parseMusicSections(ask("$at/library/sections", s.token))
            if (music.isEmpty()) continue
            keep(kept.copy(server = s.copy(sections = music))); base = at
            return at
        }
        throw IOException("no Plex server with music answers")
    }

    private suspend fun reach(s: PlexServer): String? {
        for (kind in 0..2) {
            val some = s.uris.filter { it.kind == kind }.ifEmpty { continue }
            coroutineScope { some.map { u -> async { u.uri.takeIf { runCatching { ask("$it/identity", null, if (kind == 0) 1_500 else 5_000) }.isSuccess } } }.awaitAll() }
                .firstNotNullOfOrNull { it }?.let { return it }
        }
        return null
    }

    /** From the server; found again once if the phone has changed networks since. */
    private suspend fun <R> from(path: String, read: (String, String) -> R): R = withContext(Dispatchers.IO) {
        try { val at = root(); read(at + path, kept.server!!.token) }
        catch (e: IOException) {
            // Refused: the server's own token has changed. The account knows the new one, or refuses in its turn.
            base = null
            val at = root(anew = e is Refused)
            try { read(at + path, kept.server!!.token) } catch (e: Refused) { throw IOException("the server refuses its own token", e) }
        }
    }
    private suspend fun json(path: String) = from(path) { url, t -> ask(url, t) }

    // ── The library ──────────────────────────────────────────────────────────

    /** Titles are kept on the phone, so a search needs no network. Read anew twice a day, and what was just played each time. */
    fun refresh(force: Boolean = false) {
        if (signedIn != true || loading?.isActive == true) return
        loading = scope.launch {
            val file = File(dir(), "titles.json")
            shelve()
            try {
                root()
                val at = kept.server!!.sections
                coroutineScope {
                    launch { recent = at.flatMap { parseItems(json("/library/sections/$it/all?type=9&sort=lastViewedAt:desc&X-Plex-Container-Start=0&X-Plex-Container-Size=8&$LEAN")) }
                        .filter { it.seen > 0 }.sortedByDescending { it.seen }.take(8) }
                    launch { playlists = parseItems(json("/playlists?playlistType=audio&sort=lastViewedAt:desc")) }
                }
                if (library.isNotEmpty()) names = Names(library + playlists)
                if (force || library.isEmpty() || System.currentTimeMillis() - file.lastModified() > INDEX_MS) {
                    val all = at.flatMap { s -> listOf(8, 9).flatMap { parseItems(json("/library/sections/$s/all?type=$it&$LEAN")) } }
                    if (all.isNotEmpty()) {
                        library = all; names = Names(all + playlists)
                        val f = AtomicFile(file); val out = f.startWrite()
                        try { out.write(itemsJson(all).toByteArray()); f.finishWrite(out) } catch (e: IOException) { f.failWrite(out) }
                    }
                }
                message = null
            } catch (e: Refused) {
                signedIn = false; keep(Kept(client = kept.client)); message = "Plex ended this sign-in. Sign in again."
            } catch (e: IOException) { message = if (library.isEmpty()) "Your Plex server didn't answer." else null }
            catch (e: org.json.JSONException) { message = "Your Plex server said something this launcher doesn't understand." }
        }
    }

    @Synchronized private fun shelve() {
        if (library.isNotEmpty()) return
        runCatching { library = parseItems(String(AtomicFile(File(dir(), "titles.json")).readFully())); if (library.isNotEmpty()) names = Names(library + playlists) }
    }

    /** What fits [q], best first. Asks the server only while the titles aren't here yet. */
    suspend fun search(q: String): List<PlexItem> {
        val here = playlists + library
        if (library.isNotEmpty()) return withContext(Dispatchers.Default) { findItems(here, q) }
        return try { findItems(playlists, q) + parseHubs(json("/hubs/search?limit=12&query=${enc(q)}")).filter { it.kind != "playlist" } } catch (_: IOException) { emptyList() }
    }

    /** The album that is playing, by its name and artist. */
    suspend fun album(title: String, artist: String): PlexItem? {
        val same = search(title).filter { it.kind == "album" && sameName(it.title, title) }
        return same.firstOrNull { sameName(it.by, artist) } ?: same.singleOrNull()
    }

    // ── Covers ───────────────────────────────────────────────────────────────

    private val covers = LruCache<String, ImageBitmap>(160)
    private val few = Semaphore(6)
    private fun dir() = File(app.cacheDir, "plex").apply { mkdirs() }
    private fun fileOf(thumb: String) = File(dir(), MessageDigest.getInstance("SHA-1").digest(thumb.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg")

    fun held(thumb: String?): ImageBitmap? = thumb?.let(covers::get)

    suspend fun cover(thumb: String?): ImageBitmap? {
        if (thumb == null) return null
        covers.get(thumb)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { few.withPermit { bytes(thumb) } }.getOrNull()?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()?.also { covers.put(thumb, it) } }
        }
    }

    /** A cover's JPEG, 256 px square: from the phone if it was fetched before. */
    suspend fun bytes(thumb: String): ByteArray = withContext(Dispatchers.IO) {
        val f = fileOf(thumb)
        if (f.length() > 0) return@withContext f.readBytes()
        val b = from("/photo/:/transcode?width=256&height=256&minSize=1&upscale=1&url=${enc(thumb)}") { url, t -> fetch("GET", url, t, kept.client) }
        val part = File.createTempFile("cover", null, dir())
        if (runCatching { part.writeBytes(b); part.renameTo(f) }.getOrDefault(false).not()) part.delete()
        b
    }

    // ── The wire ─────────────────────────────────────────────────────────────

    private class Refused : IOException("refused")

    private fun account(method: String, path: String, token: String?, client: String = kept.client) = String(fetch(method, ACCOUNT + path, token, client))
    private fun ask(url: String, token: String?, ms: Int = 20_000) = String(fetch("GET", url, token, kept.client, ms))

    /**
     * The one way out. A token goes in a header, never in an address, and only where [plexHost] says:
     * a server that names itself elsewhere is not asked. Redirects are not followed, as they'd take it along.
     */
    private fun fetch(method: String, url: String, token: String?, client: String, ms: Int = 20_000): ByteArray {
        if (!plexHost(url)) throw IOException("not Plex: refusing")
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.useCaches = false
        c.connectTimeout = minOf(ms, 6_000); c.readTimeout = ms; c.requestMethod = method
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Plex-Product", PRODUCT); c.setRequestProperty("X-Plex-Client-Identifier", client)
        if (token != null) c.setRequestProperty("X-Plex-Token", token)
        val code = c.responseCode
        // Read to the end and left open: the next cover then goes down the same connection.
        val body = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes() } ?: ByteArray(0)
        if (code == 401 || method == "GET" && code == 404 && url.startsWith("$ACCOUNT/pins/")) throw Refused()
        if (code !in 200..299) throw IOException("Plex said $code")
        return body
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}

/** What outlasts a restart. [client] names this phone to Plex; [token] is the account's, and has no end date of its own. */
internal data class Kept(val client: String = "", val pin: Long = 0, val pinAt: Long = 0, val token: String? = null, val server: PlexServer? = null)

/**
 * The Plex sign-in, sealed as the jkOS one is, under a key of its own, in the directory Android never
 * backs up. The only place it is written.
 */
internal class PlexStore(c: Context) {
    private val file = AtomicFile(File(c.noBackupFilesDir, "plex.bin"))
    private val box = KeystoreBox("net.jkos.launcher.plex")

    fun read(): Kept = runCatching {
        val o = JSONObject(String(box.open(file.readFully())!!))
        Kept(o.getString("client"), o.optLong("pin"), o.optLong("pinAt"), o.text("token"), o.optJSONObject("server")?.let(PlexServer::of))
    }.getOrDefault(Kept())

    @Synchronized fun write(k: Kept) {
        val sealed = box.seal(JSONObject().put("client", k.client).put("pin", k.pin).put("pinAt", k.pinAt).put("token", k.token).put("server", k.server?.json()).toString().toByteArray())
        val out = file.startWrite()
        try { out.write(sealed); file.finishWrite(out) } catch (e: IOException) { file.failWrite(out) }
    }
}

internal fun JSONObject.text(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() }
internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
