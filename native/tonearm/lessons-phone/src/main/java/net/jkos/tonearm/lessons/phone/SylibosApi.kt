package net.jkos.tonearm.lessons.phone

import net.jkos.tonearm.lessons.Review
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

class ApiException(val code: Int, val detail: String) : IOException("SylibOS answered $code: $detail")

/**
 * The SylibOS routes Tonearm uses, every one declared in apps/sylibos/backend/discovery.js:
 * courses, pack (with ETag), state since, settings, reviews, devices. A 401 renews the token once.
 */
internal class SylibosApi(private val config: LessonsConfig, private val auth: JkAuth) {
    private val base get() = "${config.apiBase.trimEnd('/')}/api"

    private suspend fun call(method: String, path: String, json: String? = null, headers: Map<String, String> = emptyMap()): HttpResult {
        var token = auth.accessToken()
        var res = Http.request(method, base + path, headers + ("Authorization" to "Bearer $token"), json)
        if (res.code == 401) {
            token = auth.renewAfter(token)
            res = Http.request(method, base + path, headers + ("Authorization" to "Bearer $token"), json)
        }
        return res
    }

    private fun HttpResult.ok(): HttpResult = if (code in 200..299 || code == 304) this else throw ApiException(code, text.take(300))

    data class CourseRow(val id: String, val title: String, val digest: String?, val enrolled: Boolean)

    suspend fun courses(): List<CourseRow> {
        val a = JSONArray(call("GET", "/courses").ok().text)
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            CourseRow(it.getString("id"), it.optString("title"), if (it.isNull("digest")) null else it.optString("digest"), it.optBoolean("enrolled"))
        }
    }

    /** The pack, or null when [etag] still matches (304). */
    suspend fun pack(course: String, etag: String?): Pair<String, String?>? {
        val res = call("GET", "/courses/${enc(course)}/pack", headers = etag?.let { mapOf("If-None-Match" to it) } ?: emptyMap()).ok()
        if (res.code == 304) return null
        return res.text to res.headers["etag"]
    }

    /** Facet states changed after [since] (server time, epoch ms), as the raw JSON list. */
    suspend fun state(course: String, since: Long): String = call("GET", "/courses/${enc(course)}/state?since=$since").ok().text

    suspend fun settings(): String = call("GET", "/settings").ok().text

    /** Post answers; returns the ids the server now holds (new or already there). */
    suspend fun postReviews(reviews: List<Review>): Set<String> {
        if (reviews.isEmpty()) return emptySet()
        val out = mutableSetOf<String>()
        for (chunk in reviews.chunked(500)) {
            val body = JSONObject().put("reviews", JSONArray(chunk.map { it.toJson() })).toString()
            val res = call("POST", "/reviews", body)
            if (res.code == 400) {
                // the server refuses a whole batch for one bad answer (say a facet a new pack version
                // retired). Try them one by one so a bad answer is dropped instead of blocking all.
                for (r in chunk) {
                    val one = call("POST", "/reviews", JSONObject().put("reviews", JSONArray().put(r.toJson())).toString())
                    if (one.code in 200..299 || one.code == 400) out += r.id
                }
                continue
            }
            res.ok()
            out += chunk.map { it.id }
        }
        return out
    }

    suspend fun registerDevice(id: String, name: String, kinds: List<String>) {
        call("POST", "/devices", JSONObject().put("id", id).put("name", name).put("kinds", JSONArray(kinds)).toString()).ok()
    }

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
}
