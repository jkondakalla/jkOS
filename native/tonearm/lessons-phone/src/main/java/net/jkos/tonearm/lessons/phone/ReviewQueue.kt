package net.jkos.tonearm.lessons.phone

import android.content.Context
import net.jkos.tonearm.lessons.Review
import org.json.JSONArray
import java.io.File

/**
 * Answers from the watch, waiting for SylibOS. One JSON file, written whole then renamed, so a
 * crash mid-write leaves the old queue intact. Ids are the watch's UUIDs, and the server treats
 * a repeated id as already recorded, so sending one twice is harmless.
 */
internal class ReviewQueue(context: Context) {
    private val file = File(context.noBackupFilesDir, "sylibos-reviews.json")
    private val lock = Any()

    fun add(reviews: List<Review>) = synchronized(lock) {
        val all = LinkedHashMap<String, Review>()
        readLocked().forEach { all[it.id] = it }
        reviews.forEach { all.putIfAbsent(it.id, it) }
        writeLocked(all.values.toList().takeLast(MAX))
    }

    fun all(): List<Review> = synchronized(lock) { readLocked() }

    fun remove(ids: Set<String>) = synchronized(lock) {
        if (ids.isNotEmpty()) writeLocked(readLocked().filter { it.id !in ids })
    }

    private fun readLocked(): List<Review> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val a = JSONArray(file.readText())
            (0 until a.length()).map { Review.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private fun writeLocked(list: List<Review>) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONArray(list.map { it.toJson() }).toString())
        tmp.renameTo(file)
    }

    private companion object { const val MAX = 20_000 } // months of answers; older ones go first
}
