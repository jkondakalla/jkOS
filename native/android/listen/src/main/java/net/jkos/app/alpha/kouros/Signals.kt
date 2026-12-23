package net.jkos.app.alpha.kouros

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jkos.app.alpha.AppWork
import org.json.JSONArray
import org.json.JSONObject

// How listening went, told to KourOS: what was finished and skipped, what was suggested and
// taken, what was searched for, and what failed. The web's half is apps/kouros/src/signals.ts,
// and what is kept is the server's decision (apps/kouros/backend/src/signals, CONTROLS.md AC-16).

/** One event. [value] is milliseconds for a finish, skip or stall; a count for a search. */
data class Signal(val kind: String, val surface: String? = null, val itemRef: Long? = null, val value: Long? = null, val text: String? = null)

data class SignalSettings(val recording: Boolean, val noticed: Boolean, val keptMonths: Int)

object SignalModels {
    fun settings(json: String): SignalSettings = JSONObject(json).let {
        SignalSettings(it.optBoolean("recording", true), !it.isNull("noticed_at"), it.optInt("kept_months"))
    }

    fun body(events: List<Signal>): String = JSONObject().put("events", JSONArray(events.map { s ->
        JSONObject().put("kind", s.kind).apply {
            if (s.surface != null) put("surface", s.surface)
            if (s.itemRef != null) put("item_ref", s.itemRef)
            if (s.value != null) put("value", s.value.coerceAtLeast(0))
            if (s.text != null) put("text", s.text)
        }
    })).toString()

    /**
     * How a song that was heard ended, or null when it didn't. [auto]: the player moved on by
     * itself. A song left in its last two seconds was finished; one left in its first was never
     * listened to. The web's noteEnding.
     */
    fun ending(positionMs: Long, durationMs: Long, auto: Boolean): String? = when {
        auto || (durationMs > 0 && positionMs >= durationMs - 2000) -> "finish"
        positionMs < 1000 -> null
        else -> "skip"
    }
}

/**
 * ⚠️ OFF until an app turns it on ([allow]), and only an app that shows the person the notice and
 * the switch may: jkOS Alpha has neither, so it notes nothing. A lost batch stays lost, on
 * purpose: a signal is never worth a retry loop on a phone's radio.
 */
object Signals {
    private const val SEND_AFTER_MS = 5000L
    /** The server's limit (signals/vocabulary.js MAX_BATCH). */
    const val MAX_BATCH = 50

    @Volatile private var on = false
    private val queue = ArrayList<Signal>()
    private var timer: Job? = null

    fun allow(recording: Boolean) = synchronized(queue) {
        on = recording
        if (!recording) queue.clear()
    }

    fun note(s: Signal): Unit = synchronized(queue) {
        if (!on) return
        queue.add(s)
        if (timer?.isActive != true) timer = AppWork.scope.launch { delay(SEND_AFTER_MS); send() }
    }

    private suspend fun send() {
        val batch = synchronized(queue) { queue.toList().also { queue.clear() } }
        for (part in batch.chunked(MAX_BATCH)) {
            val still = runCatching { KourosApi.sendSignals(part) }.getOrDefault(true)
            if (!still) allow(false)
        }
    }
}

/** Reads the player's own events: a song's ending, a stall mid-song, a playback error. */
@OptIn(UnstableApi::class)
class SignalRecorder(private val player: Player) : Player.Listener {
    private var heard = false
    private var stalledAt = 0L

    private fun MediaItem?.track(): Long? = (this?.let { MediaRef.parse(it.mediaId) } as? MediaRef.TrackRef)?.id
    private fun MediaItem?.surface(): String? = this?.mediaMetadata?.extras?.getString(EXTRA_SURFACE)

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) return
        heard = true
        val from = stalledAt
        stalledAt = 0
        if (from > 0) Signals.note(Signal("stall", "player", player.currentMediaItem.track(), System.currentTimeMillis() - from))
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        // The first load of a song is not a stall; running dry part-way through it is.
        if (playbackState == Player.STATE_BUFFERING && player.playWhenReady && heard && player.currentPosition > 1000) stalledAt = System.currentTimeMillis()
        if (playbackState == Player.STATE_ENDED) end(player.currentMediaItem, player.currentPosition, auto = true)
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        val auto = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
        if (auto || old.mediaItem?.mediaId != new.mediaItem?.mediaId) {
            end(old.mediaItem, old.positionMs, auto)
            heard = player.isPlaying
        }
        stalledAt = 0   // a seek waits on the network by choice
    }

    private fun end(item: MediaItem?, positionMs: Long, auto: Boolean) {
        val track = item.track() ?: return
        if (!heard) return
        val duration = item?.mediaMetadata?.extras?.getLong(EXTRA_DURATION_MS) ?: 0L
        val kind = SignalModels.ending(positionMs, duration, auto) ?: return
        heard = false
        Signals.note(Signal(kind, item.surface(), track, positionMs))
    }

    override fun onPlayerError(error: PlaybackException) {
        stalledAt = 0
        Signals.note(Signal("error", "player", player.currentMediaItem.track(), text = error.errorCodeName))
    }
}
