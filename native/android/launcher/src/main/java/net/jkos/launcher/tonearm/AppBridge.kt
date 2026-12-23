package net.jkos.launcher.tonearm

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * How the person's own apps talk to the watch. Both ways are broadcasts behind a signature
 * permission, so only an app signed with this one's key can send or hear. With <id> this app's id:
 *   to the watch    send <id>.bridge.SEND to this app: path "<module>/<sub>", json, and kind
 *                   "message" (the default) or "data" (kept, under the key "json")
 *   from the watch  a receiver for <id>.bridge.RECEIVED gets what no module here took, plus
 *                   health/today and hub/manifest
 */
object AppBridge {
    const val KIND_MESSAGE = "message"
    const val KIND_DATA = "data"

    fun permission(c: Context) = "${c.packageName}.permission.BRIDGE"
    private fun received(c: Context) = "${c.packageName}.bridge.RECEIVED"

    private fun receivers(c: Context): List<ComponentName> = c.packageManager.queryBroadcastReceivers(Intent(received(c)), 0)
        .mapNotNull { it.activityInfo }.filter { it.packageName != c.packageName }.map { ComponentName(it.packageName, it.name) }

    /** Apps that can hear the watch. */
    fun listeners(c: Context): List<String> = receivers(c).map { it.packageName }.distinct()
        .filter { c.packageManager.checkPermission(permission(c), it) == PackageManager.PERMISSION_GRANTED }

    fun deliver(c: Context, path: String, json: String?, kind: String) = receivers(c).forEach {
        c.sendBroadcast(Intent(received(c)).setComponent(it).putExtra("path", path).putExtra("json", json).putExtra("kind", kind), permission(c))
    }

    /** One request from an app. Null, or why it was refused. */
    suspend fun send(c: Context, path: String?, json: String?, kind: String?): String? {
        if (path == null || !Watch.isRelative(path)) return "path must be <module>/<sub>"
        if (path == "music/now_playing") return "$path belongs to the phone"
        val body = json ?: "{}"
        if (runCatching { JSONObject(body) }.isFailure) return "json is not a JSON object"
        return when (kind ?: KIND_MESSAGE) {
            KIND_MESSAGE -> if (Watch.send(c, path, body.toByteArray()) > 0) null else "no watch connected"
            KIND_DATA -> if (Watch.put(c, path) { putString("json", body) }) null else "the Data Layer refused it"
            else -> "kind must be message or data"
        }
    }
}

/** Exported behind AppBridge's signature permission. Runs in :tonearm. */
class BridgeReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action != "${c.packageName}.bridge.SEND") return
        val app = c.applicationContext
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val no = AppBridge.send(app, intent.getStringExtra("path"), intent.getStringExtra("json"), intent.getStringExtra("kind"))
                if (no != null) Log.w(Watch.TAG, "bridge: $no")
                done.setResult(if (no == null) 1 else 0, no, null)
            } finally { done.finish() }
        }
    }
}
