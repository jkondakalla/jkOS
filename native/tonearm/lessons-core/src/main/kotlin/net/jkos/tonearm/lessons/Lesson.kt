package net.jkos.tonearm.lessons

import java.util.UUID

/**
 * One lesson on the watch, from start to the last card, with no network.
 *
 * It builds the session the server would build ([Sessions]), and for each answer moves the
 * facet's state forward locally ([Mastery]) and records a [Review] for the phone to post. The
 * server replays the same answers and keeps its own verdict; when its state comes back over the
 * Data Layer it replaces the local one, so the two can never drift for long.
 */
class Lesson(
    val pack: Pack,
    private val states: MutableMap<String, FacetState>,
    now: Long,
    kinds: Collection<String> = Wire.WATCH_KINDS,
    size: Int = 10,
    newLimit: Int = 5,
    private val device: String? = null,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    val cards: List<Card> = Sessions.build(now, pack.sessionFacets(states), pack.itemRequires, kinds, size, newLimit).cards
    private var index = 0
    val reviews = mutableListOf<Review>()
    var correctCount = 0
        private set

    val current: Card? get() = cards.getOrNull(index)
    val position: Int get() = index
    val done: Boolean get() = index >= cards.size

    fun exercise(card: Card): PackExercise = pack.exercise(card.exerciseId)!!

    /**
     * Record the answer to the current card and move on. Give [grade], or a device [score]
     * (handwriting, tone), or [correct]; [response] is what the server needs to grade it again
     * (the chosen index for multiple choice). Returns the facet's new state.
     */
    fun answer(at: Long, grade: Int? = null, score: Double? = null, correct: Boolean? = null, response: Map<String, Any?>? = null, ms: Long? = null): FacetState {
        val card = current ?: error("the lesson is over")
        val g = Mastery.gradeOf(grade, score, correct)
        val variants = pack.facet(card.facetId)?.exercises?.size ?: 1
        val next = Mastery.applyReview(states[card.facetId], Answer(at, card.exerciseId, g), variants)
        states[card.facetId] = next
        if (g >= 2) correctCount += 1
        reviews += Review(newId(), card.facetId, card.exerciseId, at, g, score, response, ms, device)
        index += 1
        return next
    }
}

/** One answer, as POST /api/reviews takes it. */
data class Review(
    val id: String,
    val facet: String,
    val exercise: String,
    val at: Long,
    val grade: Int,
    val score: Double?,
    val response: Map<String, Any?>?,
    val ms: Long?,
    val device: String?,
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("id", id); put("facet", facet); put("exercise", exercise); put("at", at); put("grade", grade)
        if (score != null) put("score", score)
        if (response != null) put("response", org.json.JSONObject(response))
        if (ms != null) put("ms", ms)
        if (device != null) put("device", device)
    }

    companion object {
        fun fromJson(o: org.json.JSONObject) = Review(
            id = o.getString("id"), facet = o.getString("facet"), exercise = o.getString("exercise"),
            at = o.getLong("at"), grade = o.getInt("grade"),
            score = if (o.has("score")) o.getDouble("score") else null,
            response = o.optJSONObject("response")?.let { r -> r.keys().asSequence().associateWith { k -> r.get(k).let { v -> if (v is org.json.JSONArray) (0 until v.length()).map(v::get) else v } } },
            ms = if (o.has("ms")) o.getLong("ms") else null,
            device = if (o.has("device")) o.getString("device") else null,
        )
    }
}
