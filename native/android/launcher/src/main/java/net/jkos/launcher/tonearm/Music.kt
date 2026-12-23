package net.jkos.launcher.tonearm

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.media.MediaBrowserService
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.android.gms.wearable.Asset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** The record apps' media sessions, read with the notification access the person gives Tonearm. */
object Sessions {
    /** Music and audiobooks. Anything else (YouTube, a browser) never becomes the record. */
    const val PLEXAMP = "tv.plex.labs.plexamp"; const val AUDIBLE = "com.audible.application"
    val RECORD_APPS = listOf(PLEXAMP, AUDIBLE)

    fun listener(c: Context) = ComponentName(c, MediaWatcherService::class.java)

    fun allowed(c: Context) = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners")
        ?.split(':')?.any { ComponentName.unflattenFromString(it) == listener(c) } == true

    /** One that is playing first, then the system's order, newest first. */
    fun pick(all: List<MediaController>) = all.filter { it.packageName in RECORD_APPS }.sortedByDescending { it.playbackState?.state in PLAYING }

    fun now(c: Context): List<MediaController> =
        runCatching { pick(c.getSystemService(MediaSessionManager::class.java).getActiveSessions(listener(c))) }.getOrDefault(emptyList())

    /** Playing, or about to: a skip or a buffer mustn't stop the record between two tracks. */
    val PLAYING = setOf(
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
        PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM, PlaybackState.STATE_FAST_FORWARDING,
    )
    private val OVER = setOf(PlaybackState.STATE_NONE, PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR)

    fun live(m: MediaController?) = m?.metadata != null && m.playbackState?.state.let { it != null && it !in OVER }

    fun art(m: MediaMetadata): Bitmap? = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
        ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

    /** [src]'s middle, [n] pixels square. */
    fun square(src: Bitmap, n: Int): Bitmap {
        val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val side = minOf(soft.width, soft.height); val x = (soft.width - side) / 2; val y = (soft.height - side) / 2
        return Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(soft, Rect(x, y, x + side, y + side), Rect(0, 0, n, n), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }
}

/**
 * Follows every record app's session. Each has its own callback: following only the best one
 * misses a change that should make another the best.
 */
class SessionWatcher(private val c: Context, private val changed: (metadata: Boolean) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val msm = c.getSystemService(MediaSessionManager::class.java)
    private val watched = HashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private var on = false

    /** False without notification access. */
    fun start(): Boolean {
        if (on) return true
        on = runCatching {
            msm.addOnActiveSessionsChangedListener(sessions, Sessions.listener(c), main)
            follow(msm.getActiveSessions(Sessions.listener(c)))
        }.isSuccess
        return on
    }

    fun stop() {
        runCatching { msm.removeOnActiveSessionsChangedListener(sessions) }
        watched.values.forEach { (m, cb) -> m.unregisterCallback(cb) }
        watched.clear()
        on = false
    }

    private fun follow(all: List<MediaController>) {
        val now = Sessions.pick(all).associateBy { it.sessionToken }
        (watched.keys - now.keys).forEach { t -> watched.remove(t)?.let { (m, cb) -> m.unregisterCallback(cb) } }
        now.filterKeys { it !in watched }.forEach { (t, m) ->
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = changed(true)
                override fun onPlaybackStateChanged(state: PlaybackState?) = changed(false)
                override fun onSessionDestroyed() { main.post { if (on) follow(Sessions.now(c)) } }
            }
            m.registerCallback(cb, main)
            watched[t] = m to cb
        }
        changed(false)
    }
}

/** What's on the record: a plain value, for Home and Tonearm to draw. */
data class Playing(val title: String, val artist: String, val app: String, val pkg: String, val playing: Boolean, val art: ImageBitmap? = null, val album: String = "",
                   /** What the player says it is going through: a playlist's name, where it gives one. */ val queue: String = "")

/** What was on the record last, from the files the watcher keeps. Never playing: a press resumes it. */
fun lastRecord(c: Context, file: String = WatchFiles.RECORD): Playing? = WatchFiles.read(c, file)?.let {
    Playing(it.optString("title"), it.optString("artist"), "", it.optString("package"), false, WatchFiles.readCover(c, file), it.optString("album"))
}

/** The record as Compose state, followed only while a screen that shows it is up. */
class Deck(ctx: Context) {
    private val c = ctx.applicationContext
    var allowed by mutableStateOf(Sessions.allowed(c)); private set
    var now by mutableStateOf<Playing?>(null); private set
    /** What to show while [now] is empty. */
    var last by mutableStateOf<Playing?>(null); private set
    private val main = Handler(Looper.getMainLooper())
    private val read = Runnable { load() }
    private val watcher = SessionWatcher(c) { metadata -> main.removeCallbacks(read); main.postDelayed(read, if (metadata) 120 else 40) }
    private var artOf: Bitmap? = null
    private var art: ImageBitmap? = null

    fun start() {
        allowed = Sessions.allowed(c)
        if (!allowed) { now = null; last = null; return }
        watcher.start()
        load()
    }

    fun stop() { watcher.stop(); main.removeCallbacks(read) }

    private fun load() {
        val m = Sessions.now(c).firstOrNull()?.takeIf(Sessions::live)
        val meta = m?.metadata
        now = if (m == null || meta == null) null else {
            val src = Sessions.art(meta)
            // The same bitmap again and again as the state changes: cut it to size once.
            if (src == null) { art = null; artOf = null }
            else if (artOf?.sameAs(src) != true) { artOf = src; art = runCatching { Sessions.square(src, 256).asImageBitmap() }.getOrNull() }
            Playing(meta.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().ifBlank { "Untitled" }, meta.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
                nameOf(m.packageName), m.packageName, m.playbackState?.state in Sessions.PLAYING, art, meta.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(), m.queueTitle?.toString().orEmpty())
        }
        // The watcher writes it in its own process, a moment after the music ends or changes.
        last = now ?: Resume.any(c)?.let { pkg ->
            lastRecord(c)?.takeIf { it.pkg == pkg } ?: last?.takeIf { it.pkg == pkg }?.copy(playing = false) ?: Playing(nameOf(pkg), "Tap to play", "", pkg, false)
        }
    }

    private fun nameOf(pkg: String) = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault("")
}

/** Play, pause and skip, on the record app's own session. */
object Transport {
    /** With no music loaded (the app was closed), play starts the last record app again. */
    fun toggle(c: Context) = Resume.onMain {
        val m = Sessions.now(c).firstOrNull()
        when {
            m?.playbackState?.state in Sessions.PLAYING -> { Resume.cancel(); m?.transportControls?.pause() }
            // On its way already: a second, impatient press must not undo the first.
            Resume.starting != null || Favorites.starting != null -> {}
            else -> Resume.play(c, m?.takeIf(Sessions::live)?.packageName ?: Resume.any(c))
        }
    }
    fun previous(c: Context) = skip(c) { skipToPrevious() }
    fun next(c: Context) = skip(c) { skipToNext() }

    private fun skip(c: Context, how: MediaController.TransportControls.() -> Unit) = Resume.onMain {
        val m = Sessions.now(c).firstOrNull()?.takeIf(Sessions::live)
        if (m != null) m.transportControls.run { how(); play() }
        else if (Resume.starting == null) Resume.play(c) { Resume.of(c, it)?.transportControls?.how() }
    }
}

/**
 * Starts the last record app when it isn't running, and stays with it until music is heard. An app
 * that was closed answers before it has loaded its queue, and a play that comes that early is lost.
 *
 * In order: the way a headset's button starts it, where Android would send that button to this very
 * app; then its MediaBrowserService, which starts the app and its session even when it turns the
 * connection down (Plexamp lets only Android Auto browse), with play pressed until it is heard; and
 * at the last the app itself is opened, which Android lets only the screen in front do.
 */
object Resume {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    /** The app being started, until it is heard or given up on. */
    var starting by mutableStateOf<String?>(null); private set

    fun onMain(what: () -> Unit) { main.post(what) }

    fun remember(c: Context, pkg: String) {
        if (last(c) != pkg) WatchFiles.write(c, WatchFiles.LAST, JSONObject().put("package", pkg))
    }

    /** The last record app heard, if it's still a record app, else the first one on the phone. */
    fun last(c: Context): String? = WatchFiles.read(c, WatchFiles.LAST)?.optString("package")?.takeIf { it in Sessions.RECORD_APPS && has(c, it) }

    fun any(c: Context): String? = last(c) ?: Sessions.RECORD_APPS.firstOrNull { has(c, it) }

    private fun has(c: Context, pkg: String) = c.packageManager.getLaunchIntentForPackage(pkg) != null

    fun of(c: Context, pkg: String): MediaController? = Sessions.now(c).firstOrNull { it.packageName == pkg }

    fun play(c: Context, pkg: String? = any(c), then: (String) -> Unit = {}) {
        val app = c.applicationContext
        job?.cancel()
        if (pkg == null) return
        job = scope.launch {
            if (started(app, pkg)) then(pkg)
            else if (Favorites.front) Favorites.trouble = if (pkg == Sessions.AUDIBLE) "Audible didn't start" else "Plexamp didn't start"
        }
    }

    fun cancel() { job?.cancel() }

    /** Whether [pkg] plays, in the end. */
    suspend fun started(app: Context, pkg: String): Boolean = withContext(Dispatchers.Main.immediate) {
        starting = pkg
        try {
            if (of(app, pkg) == null && button(app, pkg) && heard(app, pkg, 3_000)) return@withContext true
            val m = session(app, pkg)
            if (press(app, pkg, m, 5)) return@withContext true
            if (!Favorites.front) {
                // From the watch, or with Home gone: no screen may be opened. A media button sent straight to the app is what is left.
                for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) app.sendBroadcast(
                    Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(a, KeyEvent.KEYCODE_MEDIA_PLAY)))
                return@withContext heard(app, pkg, 3_000)
            }
            val open = app.packageManager.getLaunchIntentForPackage(pkg) ?: return@withContext false
            if (runCatching { app.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) return@withContext false
            press(app, pkg, m, 12)
        } finally { starting = null }
    }

    /** Play, again and again until it is heard. */
    private suspend fun press(c: Context, pkg: String, m: MediaController?, times: Int): Boolean {
        repeat(times) { (of(c, pkg) ?: m)?.transportControls?.play(); if (heard(c, pkg, 1_500)) return true }
        return false
    }

    private suspend fun heard(c: Context, pkg: String, ms: Long): Boolean {
        repeat((ms / 150).toInt()) { delay(150); if (plays(of(c, pkg))) return true }
        return false
    }

    /** Loading without a title is an app starting up, not music. */
    private fun plays(m: MediaController?) = m?.playbackState?.state.let { it == PlaybackState.STATE_PLAYING || (it in Sessions.PLAYING && m?.metadata != null) }

    /** The headset's button, but only where it would land on [pkg]: else it could start any app's sound. */
    private fun button(c: Context, pkg: String): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val to = runCatching { c.getSystemService(MediaSessionManager::class.java).mediaKeyEventSessionPackageName }.getOrNull()
        if (to != pkg) return false
        val audio = c.getSystemService(AudioManager::class.java)
        return runCatching { for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(KeyEvent(a, KeyEvent.KEYCODE_MEDIA_PLAY)) }.isSuccess
    }

    /** [pkg]'s session, waking the app for it if it has to; null if none came. */
    suspend fun session(c: Context, pkg: String): MediaController? = withContext(Dispatchers.Main.immediate) {
        of(c, pkg)?.let { return@withContext it }
        val service = c.packageManager.queryIntentServices(Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(pkg), 0).firstOrNull()?.serviceInfo ?: return@withContext null
        val name = ComponentName(service.packageName, service.name)
        // Ours, beside the browser's: that one is dropped the moment the app turns it down, and the app would be stopped while it loads.
        val hold = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) {}
            override fun onServiceDisconnected(n: ComponentName?) {}
        }
        runCatching { c.bindService(Intent(MediaBrowserService.SERVICE_INTERFACE).setComponent(name), hold, Context.BIND_AUTO_CREATE) }
        val hints = Bundle().apply { putBoolean(MediaBrowserService.BrowserRoot.EXTRA_RECENT, true) }
        val browser = runCatching { MediaBrowser(c, name, object : MediaBrowser.ConnectionCallback() {}, hints).also { it.connect() } }.getOrNull()
        // Long enough for the slowest start; by then what plays keeps itself alive.
        main.postDelayed({ runCatching { browser?.disconnect() }; runCatching { c.unbindService(hold) } }, 30_000)
        repeat(40) {
            (of(c, pkg) ?: browser?.takeIf { it.isConnected }?.let { MediaController(c, it.sessionToken) })?.let { return@withContext it }
            delay(150)
        }
        null
    }
}

/** Puts what's playing on the watch, on a change only: the watch works the position out itself. */
object NowPlayingPush {
    private var lastKey: String? = null
    private var lastArt: ByteArray? = null

    suspend fun push(c: Context) {
        val m = Sessions.now(c).firstOrNull()?.takeIf(Sessions::live)
        val meta = m?.metadata; val state = m?.playbackState
        if (m != null) Resume.remember(c, m.packageName)
        val cover = meta?.let(::jpeg)
        if (m != null && meta != null) keep(c, m.packageName, meta, cover)
        Watch.put(c, "music/now_playing") {
            putBoolean("active", meta != null && state != null)
            if (meta == null || state == null) return@put
            val playing = state.state in Sessions.PLAYING
            val since = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
            putString("title", meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "")
            putString("artist", meta.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "")
            putLong("position_ms", (if (playing) state.position + (since * state.playbackSpeed).toLong() else state.position).coerceAtLeast(0))
            putLong("duration_ms", meta.getLong(MediaMetadata.METADATA_KEY_DURATION))
            putFloat("speed", if (playing) state.playbackSpeed.takeIf { it > 0f } ?: 1f else 1f)
            putBoolean("playing", playing)
            putLong("updated_at_ms", System.currentTimeMillis())
            putString("package", m.packageName)
            // A big cover would be dropped silently on its way through Binder.
            cover?.let { if (it.size <= 90_000) putByteArray("art_jpeg", it) else putAsset("art", Asset.createFromBytes(it)) }
        }
    }

    private var kept: String? = null
    /** For Home, when the session is gone: written as the track changes, and once more if its cover comes late. */
    private fun keep(c: Context, pkg: String, meta: MediaMetadata, cover: ByteArray?) {
        fun s(k: String) = meta.getString(k).orEmpty()
        val o = JSONObject().put("title", s(MediaMetadata.METADATA_KEY_TITLE).ifBlank { return }).put("artist", s(MediaMetadata.METADATA_KEY_ARTIST))
            .put("album", s(MediaMetadata.METADATA_KEY_ALBUM)).put("package", pkg)
        val mark = "$o${cover?.size}"
        if (mark == kept) return
        kept = mark
        for (name in listOfNotNull(WatchFiles.RECORD, WatchFiles.BOOK.takeIf { pkg == Sessions.AUDIBLE })) { WatchFiles.writeCover(c, name, cover); WatchFiles.write(c, name, o) }
    }

    /** The cover at the size of the watch's record. Kept only once there is one: some apps send it after the title. */
    private fun jpeg(meta: MediaMetadata): ByteArray? {
        val key = "${meta.getString(MediaMetadata.METADATA_KEY_TITLE)}|${meta.getString(MediaMetadata.METADATA_KEY_ALBUM)}"
        if (key == lastKey) return lastArt
        val src = Sessions.art(meta) ?: return null
        val out = ByteArrayOutputStream()
        Sessions.square(src, 364).compress(Bitmap.CompressFormat.JPEG, 85, out)
        lastKey = key
        return out.toByteArray().also { lastArt = it }
    }
}
