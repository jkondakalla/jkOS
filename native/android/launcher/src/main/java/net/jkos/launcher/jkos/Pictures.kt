package net.jkos.launcher.jkos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URI

/** The outlet whose picture a story has. AngelOS fetches its own; one of [Wire]'s has an [url]. */
data class Picture(val by: String, val url: String = "")

/** The stories' pictures, fetched as their pages come up and kept in memory alone. */
internal object Pictures {
    /** Where the two outlets that [Wire] has pictures of keep them, and nowhere else is one fetched from. */
    private val HOSTS = setOf("ichef.bbci.co.uk", "npr.brightspotcdn.com")
    fun allowed(url: String): Boolean = openable(url) && runCatching { URI(url).let { it.host in HOSTS && it.port == -1 } }.getOrDefault(false)

    private val held = LruCache<String, Bitmap>(12)
    private val failed = HashMap<String, Long>()
    private val few = Semaphore(3)
    private fun key(s: Story) = "${s.id} ${s.picture?.by}"

    fun held(s: Story): Bitmap? = held.get(key(s))

    /** Null when there is none to be had; it isn't asked for again for ten minutes. */
    suspend fun of(s: Story): Bitmap? {
        val p = s.picture ?: return null
        val k = key(s)
        held.get(k)?.let { return it }
        if (System.currentTimeMillis() - (failed[k] ?: 0) < 10 * 60_000) return null
        return withContext(Dispatchers.IO) {
            few.withPermit {
                try { held.get(k) ?: decode(if (p.url.isEmpty()) News.picture(s.id) else direct(p.url))?.also { held.put(k, it) } }
                catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            }
        }.also { if (it == null) failed[k] = System.currentTimeMillis() else failed.remove(k) }
    }

    private fun direct(url: String): ByteArray? {
        if (!allowed(url)) return null
        return Http.request("GET", url, mapOf("User-Agent" to Wire.AGENT, "Accept" to "image/jpeg, image/webp, image/png"), timeoutMs = 10_000, max = 3_000_000).takeIf { it.ok }?.body
    }

    /** No larger than a page has use for, however large it was sent. */
    fun decode(b: ByteArray?): Bitmap? {
        if (b == null) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth < 200 || o.outHeight < 120 || o.outWidth.toLong() * o.outHeight > 60_000_000) return null
        var n = 1; while (o.outWidth / (n * 2) >= 700 && o.outHeight / (n * 2) >= 400) n *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = n })
    }
}
