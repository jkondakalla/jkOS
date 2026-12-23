package net.jkos.launcher.tonearm

import android.service.notification.NotificationListenerService
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Notification access is Android's only way to let an app see another's media session, and that is
 * all this uses it for. It reads no notification: every kind is filtered out in the manifest, so
 * from Android 12 the system hands it none, and no code here asks. Runs in :tonearm.
 */
class MediaWatcherService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watcher: SessionWatcher? = null

    override fun onListenerConnected() {
        // A new track waits a little for its cover, which some apps send after the title.
        watcher = watcher ?: SessionWatcher(this) { metadata -> MusicLink.pushSoon(this, if (metadata) 150 else 60) }
        watcher?.start()
        scope.launch { HubLink.hello(this@MediaWatcherService) }
    }

    override fun onListenerDisconnected() { watcher?.stop() }
    override fun onDestroy() { watcher?.stop(); scope.cancel(); super.onDestroy() }
}

/**
 * The one door from the watch. It is exported because Play services binds it; the base class turns
 * away any other caller, and the Data Layer delivers only from an app with our id and key. Both
 * callbacks run off the main thread. Runs in :tonearm.
 */
class WatchListenerService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        val me = runCatching { runBlocking { Wearable.getNodeClient(this@WatchListenerService).localNode.await().id } }.getOrNull()
        for (e in events) {
            val item = e.dataItem
            if (item.uri.host == me) continue // Our own record.
            Watch.dispatchData(this, item.uri.path ?: continue, if (e.type == DataEvent.TYPE_DELETED) null else DataMapItem.fromDataItem(item).dataMap)
        }
    }

    override fun onMessageReceived(e: MessageEvent) = Watch.dispatchMessage(this, e.path, e.data)
}
