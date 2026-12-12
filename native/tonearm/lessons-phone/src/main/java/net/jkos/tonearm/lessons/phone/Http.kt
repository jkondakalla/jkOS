package net.jkos.tonearm.lessons.phone

import java.net.HttpURLConnection
import java.net.URL

internal class HttpResult(val code: Int, val body: ByteArray, val headers: Map<String, String>) {
    val text: String get() = String(body, Charsets.UTF_8)
}

/** Plain HttpURLConnection: two endpoints and JSON do not need a client library. */
internal object Http {
    fun request(method: String, url: String, headers: Map<String, String> = emptyMap(), json: String? = null, timeoutMs: Int = 30_000): HttpResult {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false // a redirect would carry the Bearer token elsewhere
            c.setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (json != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val body = stream?.use { it.readBytes() } ?: ByteArray(0)
            val h = c.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull() ?: "" }
            return HttpResult(code, body, h)
        } finally {
            c.disconnect()
        }
    }

    fun post(url: String, json: String) = request("POST", url, json = json)
}
