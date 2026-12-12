package net.jkos.tonearm.wear

import android.content.Context
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await
import net.jkos.tonearm.lessons.Wire
import org.json.JSONArray

/**
 * The watch's half of the Data Layer, outbound. Answers go to the phone as messages; they stay
 * in [Store.pending] until the phone acknowledges them (PhoneDataService), so a lost message
 * just means they go again next time.
 */
object PhoneLink {
    /** Send every unacknowledged answer. Returns false when no phone was in reach. */
    suspend fun flush(context: Context): Boolean {
        val pending = Store.of(context).pending()
        if (pending.isEmpty()) return true
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        if (nodes.isEmpty()) return false
        val messages = Wearable.getMessageClient(context)
        // a message carries ~100 KB; 200 answers is well under
        for (chunk in pending.chunked(200)) {
            val body = JSONArray(chunk.map { it.toJson() }).toString().toByteArray(Charsets.UTF_8)
            for (n in nodes.filter { it.isNearby }.ifEmpty { nodes }) runCatching { messages.sendMessage(n.id, Wire.REVIEWS, body).await() }
        }
        return true
    }

    /** Ask the phone to sync now (pull to refresh on the home screen). */
    suspend fun requestSync(context: Context) {
        val messages = Wearable.getMessageClient(context)
        for (n in Wearable.getNodeClient(context).connectedNodes.await()) runCatching { messages.sendMessage(n.id, Wire.SYNC, ByteArray(0)).await() }
    }

}
