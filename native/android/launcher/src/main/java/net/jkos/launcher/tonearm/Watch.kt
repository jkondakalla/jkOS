package net.jkos.launcher.tonearm

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

/**
 * One feature on the phone side, the twin of a module in Tonearm's watch app. Everything from the
 * watch arrives under /tonearm/<module id>/<path>, and [Watch] hands it to the module with that id.
 * What no module takes goes on to the person's own apps ([AppBridge]).
 */
interface PhoneModule {
    val id: String
    /** A DataItem the watch published changed ([map] null if deleted). False passes it on. */
    fun onData(c: Context, sub: String, map: DataMap?): Boolean = false
    /** A message from the watch. False passes it on. */
    fun onMessage(c: Context, sub: String, data: ByteArray): Boolean = false
}

/**
 * The phone's end of Google's Wear Data Layer. It only connects this app to a watch app with the
 * same application id and signing key (launcher/watch/build.sh makes one).
 */
object Watch {
    const val ROOT = "/tonearm"
    const val TAG = "Tonearm"

    private val modules: List<PhoneModule> = listOf(HubLink, MusicLink, HealthLink, LessonLink)

    /** "/tonearm/health/today" -> ("health", "today"). Null if it isn't ours. */
    fun split(path: String): Pair<String, String>? {
        if (!path.startsWith("$ROOT/")) return null
        val rest = path.removePrefix("$ROOT/")
        return rest.substringBefore('/') to rest.substringAfter('/', "")
    }

    /** "<module>/<sub>", lowercase. */
    private val RELATIVE = Regex("[a-z0-9_]+/[a-z0-9_/]+")
    fun isRelative(path: String) = RELATIVE.matches(path)

    /** Message to every connected watch, nearby ones first. Returns how many took it. */
    suspend fun send(c: Context, rel: String, bytes: ByteArray): Int = runCatching {
        val nodes = Wearable.getNodeClient(c).connectedNodes.await()
        var n = 0
        for (node in nodes.filter { it.isNearby }.ifEmpty { nodes }) {
            Wearable.getMessageClient(c).sendMessage(node.id, "$ROOT/$rel", bytes).await()
            n++
        }
        n
    }.onFailure { Log.w(TAG, "send $rel: ${it.message}") }.getOrDefault(0)

    suspend fun send(c: Context, rel: String, body: JSONObject) = send(c, rel, body.toString().toByteArray())

    /** State the watch can read at any time. */
    suspend fun put(c: Context, rel: String, fill: DataMap.() -> Unit): Boolean = runCatching {
        val req = PutDataMapRequest.create("$ROOT/$rel")
        req.dataMap.fill()
        req.setUrgent()
        Wearable.getDataClient(c).putDataItem(req.asPutDataRequest()).await()
    }.onFailure { Log.w(TAG, "put $rel: ${it.message}") }.isSuccess

    /** The newest copy of a DataItem the watch published. */
    suspend fun read(c: Context, rel: String): DataMap? = runCatching {
        val items = Wearable.getDataClient(c).getDataItems(Uri.parse("wear://*$ROOT/$rel")).await()
        try { items.firstOrNull()?.let { DataMapItem.fromDataItem(it).dataMap } } finally { items.release() }
    }.getOrNull()

    /** Names of the connected watches; null when this phone can't say (no Wear support). */
    suspend fun connected(c: Context): List<String>? = runCatching {
        Wearable.getNodeClient(c).connectedNodes.await().map { it.displayName }
    }.getOrNull()

    fun dispatchData(c: Context, path: String, map: DataMap?) {
        val (id, sub) = split(path) ?: return
        if (!handled(id, sub) { it.onData(c, sub, map) }) AppBridge.deliver(c, "$id/$sub", map?.let(::json), AppBridge.KIND_DATA)
    }

    fun dispatchMessage(c: Context, path: String, data: ByteArray) {
        val (id, sub) = split(path) ?: return
        if (!handled(id, sub) { it.onMessage(c, sub, data) }) AppBridge.deliver(c, "$id/$sub", String(data), AppBridge.KIND_MESSAGE)
    }

    private inline fun handled(id: String, sub: String, f: (PhoneModule) -> Boolean) =
        runCatching { modules.firstOrNull { it.id == id }?.let(f) == true }.onFailure { Log.w(TAG, "$id/$sub: ${it.message}") }.getOrDefault(false)

    /** A "json" key as it is, else the simple values. Assets and nested maps aren't passed on. */
    private fun json(map: DataMap): String {
        map.getString("json")?.let { return it }
        val o = JSONObject()
        for (k in map.keySet()) {
            @Suppress("DEPRECATION")
            when (val v = map.get<Any?>(k)) { is String, is Boolean, is Int, is Long, is Float, is Double -> o.put(k, v) }
        }
        return o.toString()
    }
}

/**
 * The handshake. hub/hello asks the watch what it supports; it answers hub/manifest, which also
 * means it is back in reach, so it is sent what it should have.
 */
object HubLink : PhoneModule {
    override val id = "hub"
    private const val PROTOCOL = 1

    suspend fun hello(c: Context) = Watch.send(c, "hub/hello", JSONObject().put("protocol", PROTOCOL))
    /** The watch restarts its modules and refreshes the face. */
    suspend fun refresh(c: Context) = Watch.send(c, "hub/refresh", JSONObject())

    override fun onMessage(c: Context, sub: String, data: ByteArray): Boolean {
        if (sub != "manifest") return false
        val m = runCatching { JSONObject(String(data)) }.getOrNull() ?: return true
        AppBridge.deliver(c, "hub/manifest", m.toString(), AppBridge.KIND_MESSAGE)
        WatchFiles.heard(c, WatchFiles.MANIFEST, m)
        MusicLink.pushSoon(c, 0)
        return true
    }
}

/** The record on the watch, and its play, pause and skip. The keys match MusicModule on the watch. */
object MusicLink : PhoneModule {
    override val id = "music"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var waiting: Job? = null

    override fun onMessage(c: Context, sub: String, data: ByteArray): Boolean {
        if (sub != "cmd") return false
        val app = c.applicationContext
        when (runCatching { JSONObject(String(data)).optString("action") }.getOrNull()) {
            "toggle" -> Transport.toggle(app)
            "previous" -> Transport.previous(app)
            "next" -> Transport.next(app)
            else -> return true
        }
        // The player's own callbacks normally say so first. Never waited for here: the listener
        // takes messages one at a time, and the next press would lag.
        pushSoon(app, 1_500)
        return true
    }

    /** Coalesces bursts: metadata and state usually arrive together. */
    @Synchronized
    fun pushSoon(c: Context, ms: Long) {
        waiting?.cancel()
        waiting = scope.launch { delay(ms); NowPlayingPush.push(c.applicationContext) }
    }
}

/** Steps and heart rate, measured on the watch. */
object HealthLink : PhoneModule {
    override val id = "health"

    override fun onData(c: Context, sub: String, map: DataMap?): Boolean {
        if (sub != "today") return false
        val o = map?.let(::json)
        WatchFiles.write(c, WatchFiles.HEALTH, o)
        AppBridge.deliver(c, "health/today", o?.toString(), AppBridge.KIND_DATA)
        return true
    }

    suspend fun pull(c: Context) { Watch.read(c, "health/today")?.let { WatchFiles.write(c, WatchFiles.HEALTH, json(it)) } }

    private fun json(m: DataMap) = JSONObject().apply {
        for (k in listOf("steps", "goal", "bpm", "kcal", "distance_m", "floors")) if (m.containsKey(k)) put(k, m.getInt(k))
        if (m.containsKey("updated_at_ms")) put("updated_at_ms", m.getLong("updated_at_ms"))
    }
}

/** Chinese lessons. The learning program isn't built yet; it will talk to the watch by [AppBridge]. */
object LessonLink : PhoneModule {
    override val id = "lesson"

    override fun onMessage(c: Context, sub: String, data: ByteArray): Boolean {
        if (sub == "start") runCatching { JSONObject(String(data)) }.getOrNull()?.let { WatchFiles.heard(c, WatchFiles.LESSON, it) }
        return false
    }
}
