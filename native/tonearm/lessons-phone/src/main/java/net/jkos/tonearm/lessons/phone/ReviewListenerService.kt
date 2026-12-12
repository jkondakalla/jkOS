package net.jkos.tonearm.lessons.phone

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import net.jkos.tonearm.lessons.Review
import net.jkos.tonearm.lessons.Wire
import org.json.JSONArray

/**
 * The watch sends answers as a message on /sylibos/reviews (a JSON array of reviews), and asks
 * for fresh lessons on /sylibos/sync. Both just queue work: the network happens in [SyncWorker].
 */
class ReviewListenerService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            Wire.REVIEWS -> {
                val a = runCatching { JSONArray(String(event.data, Charsets.UTF_8)) }.getOrNull() ?: return
                val reviews = (0 until a.length()).mapNotNull { runCatching { Review.fromJson(a.getJSONObject(it)) }.getOrNull() }
                ReviewQueue(this).add(reviews)
                Lessons.syncNow(this)
            }
            Wire.SYNC -> Lessons.syncNow(this)
        }
    }
}
