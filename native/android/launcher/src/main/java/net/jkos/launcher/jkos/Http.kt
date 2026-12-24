package net.jkos.launcher.jkos

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

internal class HttpResult(val code: Int, val body: ByteArray) {
    val text get() = String(body, Charsets.UTF_8)
    val ok get() = code in 200..299
}

/**
 * The app's one HTTP client: HttpURLConnection, nothing else (no networking library). Blocking
 * — callers are on Dispatchers.IO.
 *
 * ⚠️ Redirects are NOT followed. Behind the staging edge gate an unauthenticated request is
 * answered with a 302 to the sign-in page; followed, it becomes a 200 of HTML that every
 * caller would then fail to parse as JSON, with nothing saying "signed out". A 3xx here means
 * "not authorised" and the API client treats it exactly like a 401.
 *
 * https only: the network security config refuses cleartext, and this refuses it first, so a
 * mistyped base URL fails loudly instead of quietly sending a Bearer token over http.
 */
internal object Http {
    /** [timeoutMs] bounds the read, and the connect too when it is shorter than 15 s. A body over [max] bytes is given up. */
    fun request(method: String, url: String, headers: Map<String, String> = emptyMap(), json: String? = null, timeoutMs: Int = 30_000, max: Int = Int.MAX_VALUE): HttpResult {
        if (!url.startsWith("https://")) throw IOException("refusing a non-https URL")
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = minOf(15_000, timeoutMs)
            c.readTimeout = timeoutMs
            c.requestMethod = method
            c.useCaches = false
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (json != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            return HttpResult(code, stream?.use { read(it, max) } ?: ByteArray(0))
        } finally {
            c.disconnect()
        }
    }

    private fun read(s: java.io.InputStream, max: Int): ByteArray {
        if (max == Int.MAX_VALUE) return s.readBytes()
        val out = java.io.ByteArrayOutputStream(); val part = ByteArray(16_384)
        while (true) { val n = s.read(part); if (n < 0) return out.toByteArray(); out.write(part, 0, n); if (out.size() > max) throw IOException("sent too much") }
    }
}
