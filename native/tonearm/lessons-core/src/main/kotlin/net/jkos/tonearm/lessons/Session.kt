package net.jkos.tonearm.lessons

/**
 * Pick what to practise next: the twin of apps/sylibos/backend/src/engine/session.js, so the
 * watch offline and the server online choose the same lesson from the same data.
 *
 * Order: due (relearning first, then the most forgotten), then mid-learning, then new facets in
 * course order once their prerequisites have graduated; each with one exercise the device shows.
 */
data class Exercise(val id: String, val kind: String)

data class Facet(
    val id: String,
    val itemId: String,
    val order: Double,
    val exercises: List<Exercise>,
    val requires: List<String> = emptyList(),
    val state: FacetState? = null,
)

data class Card(val facetId: String, val exerciseId: String, val kind: String, val reason: String)

data class SessionCounts(val due: Int, val learning: Int, val available: Int)

data class Session(val cards: List<Card>, val counts: SessionCounts)

object Sessions {
    fun build(
        now: Long,
        facets: List<Facet>,
        itemRequires: Map<String, List<String>> = emptyMap(),
        kinds: Collection<String>? = null,
        size: Int = 10,
        newLimit: Int = 5,
    ): Session {
        val kindSet = kinds?.takeIf { it.isNotEmpty() }?.toSet()
        val byId = facets.associateBy { it.id }
        val byItem = facets.groupBy { it.itemId }
        fun shown(f: Facet) = f.exercises.filter { kindSet == null || it.kind in kindSet }
        fun itemGraduated(itemId: String) = byItem[itemId].orEmpty().any { Mastery.graduated(it.state) }
        fun unlocked(f: Facet) = itemRequires[f.itemId].orEmpty().all(::itemGraduated) &&
            f.requires.all { id -> byId[id]?.let { Mastery.graduated(it.state) } == true }

        val due = mutableListOf<Facet>()
        val learning = mutableListOf<Facet>()
        val fresh = mutableListOf<Facet>()
        for (f in facets) {
            if (shown(f).isEmpty()) continue
            val st = f.state ?: FacetState()
            when (st.state) {
                Phase.REVIEW, Phase.RELEARNING -> if (st.dueAt != null && st.dueAt <= now) due += f
                Phase.LEARNING -> learning += f
                Phase.NEW -> if (unlocked(f)) fresh += f
            }
        }

        fun r(f: Facet) = Fsrs.retrievability((now - f.state!!.lastReviewAt!!).toDouble() / Fsrs.DAY_MS, f.state.stability!!)
        due.sortWith(
            compareByDescending<Facet> { it.state!!.state == Phase.RELEARNING }
                .thenBy { r(it) }.thenBy { it.state!!.dueAt }.thenBy { it.id },
        )
        learning.sortWith(compareBy<Facet> { it.state!!.dueAt }.thenBy { it.order }.thenBy { it.id })
        fresh.sortWith(compareBy<Facet> { it.order }.thenBy { it.id })

        val cards = mutableListOf<Card>()
        fun take(list: List<Facet>, reason: String, max: Int) {
            var left = max
            for (f in list) {
                if (cards.size >= size || left <= 0) return
                val ex = pickExercise(f, shown(f))
                cards += Card(f.id, ex.id, ex.kind, reason)
                left -= 1
            }
        }
        take(due, "due", size)
        take(learning, "learning", size)
        take(fresh, "new", newLimit)
        return Session(cards, SessionCounts(due.size, learning.size, fresh.size))
    }

    /** Learning shows a variant not yet answered right; review rotates by repetitions. */
    fun pickExercise(f: Facet, candidates: List<Exercise>): Exercise {
        val st = f.state ?: FacetState()
        return when (st.state) {
            Phase.LEARNING -> candidates.firstOrNull { it.id !in st.variantsOk } ?: candidates[0]
            Phase.REVIEW, Phase.RELEARNING -> candidates[st.reps % candidates.size]
            Phase.NEW -> candidates[0]
        }
    }
}
