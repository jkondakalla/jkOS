package net.jkos.tonearm.wear

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import net.jkos.tonearm.lessons.Wire
import org.json.JSONArray

/** Everything the phone sends: packs, states, settings, and acks for answers. */
class PhoneDataService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        val store = Store.of(this)
        val data = Wearable.getDataClient(this)
        // the buffer is only valid inside this call; read assets synchronously
        for (e in events) {
            if (e.type != DataEvent.TYPE_CHANGED) continue
            val path = e.dataItem.uri.path ?: continue
            val map = DataMapItem.fromDataItem(e.dataItem).dataMap
            runCatching {
                when {
                    path == Wire.SETTINGS -> store.putSettings(map.getString(Wire.KEY_JSON) ?: return@runCatching)
                    path.startsWith(Wire.PACK_PREFIX) || path.startsWith(Wire.STATE_PREFIX) -> {
                        val course = Wire.courseOf(path) ?: return@runCatching
                        val asset = map.getAsset(Wire.KEY_ASSET) ?: return@runCatching
                        val text = runBlocking {
                            data.getFdForAsset(asset).await().inputStream.use { it.readBytes() }
                        }.toString(Charsets.UTF_8)
                        if (path.startsWith(Wire.PACK_PREFIX)) store.putPack(course, text) else store.putServerState(course, text)
                    }
                }
            }
        }
        Nudger.reschedule(this)
        DueComplicationService.refresh(this)
        LessonTileService.refresh(this)
    }

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != Wire.REVIEWS_ACK) return
        val ids = runCatching { JSONArray(String(event.data, Charsets.UTF_8)) }.getOrNull() ?: return
        Store.of(this).acknowledge((0 until ids.length()).map { ids.getString(it) }.toSet())
    }
}
