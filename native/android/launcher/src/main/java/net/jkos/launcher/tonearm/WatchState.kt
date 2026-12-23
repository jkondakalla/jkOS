package net.jkos.launcher.tonearm

import android.content.Context
import android.graphics.BitmapFactory
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the watch last said, one small file per fact. The watch link lives in its own process
 * (:tonearm), so a fault there can't take Home down; these files are how it tells Home. Each is
 * written whole or not at all, and never leaves the phone.
 */
object WatchFiles {
    const val MANIFEST = "manifest"; const val HEALTH = "health"; const val LESSON = "lesson"; const val LAST = "last"
    /** What was last on the record, and the last book: kept so they can be shown, and resumed, when nothing plays. */
    const val RECORD = "record"; const val BOOK = "book"; const val FAVORITES = "favorites"
    /** The second of its name: the first held ways marked as failed only because Plexamp was still starting. */
    const val WAYS = "ways-2"

    fun dir(c: Context) = File(c.filesDir, "tonearm").apply { mkdirs() }

    fun read(c: Context, name: String): JSONObject? = runCatching { JSONObject(String(AtomicFile(File(dir(c), name)).readFully())) }.getOrNull()

    @Synchronized
    fun write(c: Context, name: String, o: JSONObject?) {
        val f = AtomicFile(File(dir(c), name))
        if (o == null) { f.delete(); return }
        val s = runCatching { f.startWrite() }.getOrNull() ?: return
        runCatching { s.write(o.toString().toByteArray()); f.finishWrite(s) }.onFailure { f.failWrite(s) }
    }

    fun cover(c: Context, name: String) = File(dir(c), "$name.jpg")

    /** Whole or not at all, as above. */
    @Synchronized
    fun writeCover(c: Context, name: String, jpeg: ByteArray?) {
        val f = AtomicFile(cover(c, name))
        if (jpeg == null) { f.delete(); return }
        val s = runCatching { f.startWrite() }.getOrNull() ?: return
        runCatching { s.write(jpeg); f.finishWrite(s) }.onFailure { f.failWrite(s) }
    }

    fun readCover(c: Context, name: String): ImageBitmap? = cover(c, name).takeIf { it.length() > 0 }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }

    /** [o] with the time it was heard. */
    fun heard(c: Context, name: String, o: JSONObject) = write(c, name, o.put("heard_at_ms", System.currentTimeMillis()))
}

/** Today's totals as the watch counted them; null if it last spoke on another day. */
data class WatchDay(val steps: Int?, val kcal: Int?)

fun watchDay(health: JSONObject?, today: LocalDate, zone: ZoneId): WatchDay? {
    val at = health?.optLong("updated_at_ms") ?: return null
    if (at <= 0 || Instant.ofEpochMilli(at).atZone(zone).toLocalDate() != today) return null
    fun n(k: String) = if (health.has(k)) health.optInt(k) else null
    return WatchDay(n("steps"), n("kcal"))
}

/** The files as Compose state, re-read as they change. Home's process only. */
class WatchState(ctx: Context) {
    private val app = ctx.applicationContext
    var manifest by mutableStateOf<JSONObject?>(null); private set
    var health by mutableStateOf<JSONObject?>(null); private set
    var lesson by mutableStateOf<JSONObject?>(null); private set

    private val main = Handler(Looper.getMainLooper())
    private val again = Runnable { load() }

    @Suppress("DEPRECATION") // The File constructor is newer than this app's oldest Android.
    private val observer = object : FileObserver(WatchFiles.dir(app).path, CLOSE_WRITE or MOVED_TO or DELETE) {
        override fun onEvent(event: Int, path: String?) { main.removeCallbacks(again); main.postDelayed(again, 30) }
    }

    fun load() {
        manifest = WatchFiles.read(app, WatchFiles.MANIFEST)
        health = WatchFiles.read(app, WatchFiles.HEALTH)
        lesson = WatchFiles.read(app, WatchFiles.LESSON)
    }
    fun start() { load(); observer.startWatching() }
    fun stop() = observer.stopWatching()
}
