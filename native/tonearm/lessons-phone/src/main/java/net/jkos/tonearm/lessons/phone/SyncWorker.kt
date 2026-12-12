package net.jkos.tonearm.lessons.phone

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import net.jkos.tonearm.lessons.Wire
import org.json.JSONArray
import java.io.File
import java.io.IOException

/**
 * One round with SylibOS, in this order:
 *  1. post the watch's queued answers (so the states fetched next already include them),
 *  2. tell the watch which answers landed,
 *  3. for each enrolled course: the pack if its ETag changed, then the states changed since
 *     the last round, merged into the phone's full copy, which goes to the watch whole,
 *  4. the learner's settings (nudge windows and how many a day).
 * A failure part way leaves what was done; the next round picks up from there.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val lessons = runCatching { Lessons.config }.getOrNull() ?: return Result.failure()
        val api = SylibosApi(lessons, Lessons.auth)
        val queue = ReviewQueue(applicationContext)
        val bridge = WatchBridge(applicationContext)
        val marks = Marks(applicationContext)
        val states = PhoneStates(applicationContext)
        return try {
            val landed = api.postReviews(queue.all())
            queue.remove(landed)
            bridge.ack(landed)

            val watchDevice = "watch:" + marks.watchId()
            if (!marks.registered(watchDevice)) {
                api.registerDevice(watchDevice, "Galaxy Watch", Wire.WATCH_KINDS.toList())
                marks.setRegistered(watchDevice)
            }

            for (c in api.courses().filter { it.enrolled }) {
                val etag = marks.etag(c.id)
                api.pack(c.id, etag)?.let { (json, newTag) ->
                    bridge.putPack(c.id, json, newTag)
                    marks.setEtag(c.id, newTag)
                    marks.setSince(c.id, 0) // a new pack version: send the full state
                }
                val since = marks.since(c.id)
                val changes = api.state(c.id, since)
                val rows = JSONArray(changes)
                if (since == 0L || rows.length() > 0) {
                    val full = states.merge(c.id, changes, replace = since == 0L)
                    bridge.putState(c.id, full, System.currentTimeMillis())
                }
                marks.setSince(c.id, latestUpdate(rows, since))
            }
            bridge.putSettings(api.settings(), System.currentTimeMillis())
            Result.success()
        } catch (e: SignedOut) {
            Result.failure() // nothing to do until the person signs in again
        } catch (e: ApiException) {
            if (e.code in 500..599 || e.code == 429) Result.retry() else Result.failure()
        } catch (e: IOException) {
            Result.retry()
        }
    }

    private fun latestUpdate(a: JSONArray, since: Long): Long {
        var max = since
        for (i in 0 until a.length()) max = maxOf(max, a.getJSONObject(i).optLong("updatedAt", 0))
        return max
    }
}

/** The phone's full copy of each course's states, in the server's row shape. */
internal class PhoneStates(context: Context) {
    private val dir = File(context.noBackupFilesDir, "sylibos-states").apply { mkdirs() }

    @Synchronized fun merge(course: String, changes: String, replace: Boolean): String {
        val f = File(dir, "${course.hashCode().toUInt()}-${course.filter { it.isLetterOrDigit() || it == '.' }.take(60)}.json")
        val rows = LinkedHashMap<String, org.json.JSONObject>()
        fun take(text: String) = JSONArray(text).let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { rows[it.getString("facet")] = it } }
        if (!replace && f.exists()) take(f.readText())
        take(changes)
        val out = JSONArray(rows.values).toString()
        val t = File(f.path + ".tmp"); t.writeText(out); t.renameTo(f)
        return out
    }
}

/**
 * Per-course bookkeeping, in one small file: the pack ETag the watch has, and the newest
 * state the phone has fetched (`since`), so each round asks only for what changed.
 */
internal class Marks(context: Context) {
    private val file = File(context.noBackupFilesDir, "sylibos-marks.json")
    private fun read() = runCatching { org.json.JSONObject(file.readText()) }.getOrDefault(org.json.JSONObject())
    private fun write(o: org.json.JSONObject) { val t = File(file.path + ".tmp"); t.writeText(o.toString()); t.renameTo(file) }

    @Synchronized fun etag(course: String): String? = read().optJSONObject(course)?.optString("etag")?.ifEmpty { null }
    @Synchronized fun since(course: String): Long = read().optJSONObject(course)?.optLong("since") ?: 0
    @Synchronized fun setEtag(course: String, etag: String?) = edit(course) { it.put("etag", etag ?: "") }
    @Synchronized fun setSince(course: String, since: Long) = edit(course) { it.put("since", since) }
    @Synchronized fun registered(device: String) = read().optJSONObject("_devices")?.optBoolean(device) == true
    @Synchronized fun setRegistered(device: String) = edit("_devices") { it.put(device, true) }

    /** A random id for the watch, made once, so SylibOS lists it as one device. */
    @Synchronized fun watchId(): String {
        val o = read()
        o.optString("_watchId").ifEmpty { null }?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        o.put("_watchId", id); write(o)
        return id
    }

    private fun edit(key: String, f: (org.json.JSONObject) -> Unit) {
        val o = read()
        val c = o.optJSONObject(key) ?: org.json.JSONObject()
        f(c); o.put(key, c); write(o)
    }
}
