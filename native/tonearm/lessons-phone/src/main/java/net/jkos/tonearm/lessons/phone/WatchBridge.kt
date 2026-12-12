package net.jkos.tonearm.lessons.phone

import android.content.Context
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await
import net.jkos.tonearm.lessons.Wire

/**
 * The phone's half of the Data Layer. Packs and states go as Assets (both pass a DataItem's
 * 100 KB), settings as a JSON string. The Data Layer keeps the newest item per path
 * and delivers it whenever the watch is next in reach, so the phone never has to wait for it.
 *
 * The watch only sees these items if its app has the same applicationId and signing key as
 * Tonearm's phone app; that is how Wear pairs the two halves.
 */
internal class WatchBridge(context: Context) {
    private val data = Wearable.getDataClient(context)
    private val messages = Wearable.getMessageClient(context)
    private val nodes = Wearable.getNodeClient(context)

    suspend fun putPack(course: String, json: String, etag: String?) {
        val req = PutDataMapRequest.create(Wire.packPath(course)).apply {
            dataMap.putAsset(Wire.KEY_ASSET, Asset.createFromBytes(json.toByteArray(Charsets.UTF_8)))
            dataMap.putString(Wire.KEY_ETAG, etag ?: "")
        }.asPutDataRequest().setUrgent()
        data.putDataItem(req).await()
    }

    /** Every state the course has (not just the changes), as an Asset; see Wire. */
    suspend fun putState(course: String, json: String, at: Long) {
        val req = PutDataMapRequest.create(Wire.statePath(course)).apply {
            dataMap.putAsset(Wire.KEY_ASSET, Asset.createFromBytes(json.toByteArray(Charsets.UTF_8)))
            dataMap.putLong(Wire.KEY_AT, at)
        }.asPutDataRequest().setUrgent()
        data.putDataItem(req).await()
    }

    suspend fun putSettings(json: String, at: Long) = putJson(Wire.SETTINGS, json, at)

    /** Tell the watch which answers SylibOS now holds, so it can stop resending them. */
    suspend fun ack(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val body = org.json.JSONArray(ids.toList()).toString().toByteArray(Charsets.UTF_8)
        for (n in nodes.connectedNodes.await()) runCatching { messages.sendMessage(n.id, Wire.REVIEWS_ACK, body).await() }
    }

    private suspend fun putJson(path: String, json: String, at: Long) {
        val req = PutDataMapRequest.create(path).apply {
            dataMap.putString(Wire.KEY_JSON, json)
            dataMap.putLong(Wire.KEY_AT, at)
        }.asPutDataRequest().setUrgent()
        data.putDataItem(req).await()
    }
}
