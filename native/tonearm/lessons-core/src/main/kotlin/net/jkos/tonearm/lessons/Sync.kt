package net.jkos.tonearm.lessons

import org.json.JSONObject

/** The learner's settings, as GET /api/settings serves them. */
data class LearnerSettings(
    val newPerDay: Int = 10,
    val lessonSize: Int = 10,
    val timeZone: String = "UTC",
    val nudges: NudgeSettings = NudgeSettings(),
) {
    companion object {
        fun parse(json: String): LearnerSettings {
            val o = JSONObject(json)
            val tz = o.optString("timeZone", "UTC")
            val n = o.optJSONObject("nudges")
            val windows = n?.optJSONArray("windows")?.let { a ->
                (0 until a.length()).map { a.getJSONObject(it) }.map { it.getString("start") to it.getString("end") }
            } ?: listOf("09:00" to "21:00")
            return LearnerSettings(
                newPerDay = o.optInt("newPerDay", 10),
                lessonSize = o.optInt("lessonSize", 10).coerceAtLeast(1),
                timeZone = tz,
                nudges = NudgeSettings(
                    enabled = n?.optBoolean("enabled", true) ?: true,
                    perDay = n?.optInt("perDay", 4) ?: 4,
                    minGapMinutes = n?.optInt("minGapMinutes", 90) ?: 90,
                    windows = windows,
                    timeZone = tz,
                ),
            )
        }
    }
}

/**
 * Keeping the watch's states honest. The server is the record, but its states lag behind
 * answers the watch has given and the phone has not yet posted. So the watch keeps those
 * answers ("pending") and lays them over whatever the server last sent: the server's verdict
 * for everything it has seen, the watch's own for what it hasn't, and no answer counted twice.
 */
object Sync {
    /** A partial state update (`since` > 0) over the last full one. */
    fun merge(base: Map<String, FacetState>, changes: Map<String, FacetState>): Map<String, FacetState> = base + changes

    /**
     * [server] states with [pending] answers replayed on top, in time order. An answer at or
     * before the facet's last server review is taken as already counted.
     */
    fun reconcile(server: Map<String, FacetState>, pending: List<Review>, pack: Pack): MutableMap<String, FacetState> {
        val out = server.toMutableMap()
        for (r in pending.sortedWith(compareBy({ it.at }, { it.id }))) {
            val s = out[r.facet]
            val serverLast = server[r.facet]?.lastReviewAt
            if (serverLast != null && r.at <= serverLast) continue
            val variants = pack.facet(r.facet)?.exercises?.size ?: continue
            out[r.facet] = Mastery.applyReview(s, Answer(r.at, r.exercise, r.grade, r.id), variants)
        }
        return out
    }

    /** New facets the learner has started today, so the watch keeps to newPerDay. */
    fun newStartedToday(reviewsToday: List<Review>, before: Map<String, FacetState>): Int =
        reviewsToday.map { it.facet }.distinct().count { before[it] == null }
}
