package net.jkos.tonearm.lessons

/**
 * How one facet moves from new to known: the twin of apps/sylibos/backend/src/engine/mastery.js.
 *
 * Learning: two correct answers in a row, on two different exercise variants when the facet has
 * two or more, graduate it. A wrong answer starts the count over. Review: FSRS-5 schedules it; a
 * lapse sends it to relearning, and one correct answer puts it back on the schedule.
 */
enum class Phase(val wire: String) {
    NEW("new"), LEARNING("learning"), REVIEW("review"), RELEARNING("relearning");

    companion object {
        fun of(wire: String?) = entries.firstOrNull { it.wire == wire } ?: NEW
    }
}

data class FacetState(
    val state: Phase = Phase.NEW,
    val variantsOk: List<String> = emptyList(),
    val streak: Int = 0,
    val stability: Double? = null,
    val difficulty: Double? = null,
    val reps: Int = 0,
    val lapses: Int = 0,
    val lastReviewAt: Long? = null,
    val dueAt: Long? = null,
)

/** One answer: when, on which exercise, and its FSRS grade (1..4). [id] breaks ties in replay. */
data class Answer(val at: Long, val exerciseId: String?, val grade: Int, val id: String = "")

object Mastery {
    const val REQUIRED_STREAK = 2
    const val REQUIRED_VARIANTS = 2
    const val MASTERED_STABILITY_DAYS = 21.0

    /** An explicit grade wins; then a 0..1 score from a device grader; then right or wrong. */
    fun gradeOf(grade: Int? = null, score: Double? = null, correct: Boolean? = null): Int {
        if (grade != null && grade in 1..4) return grade
        if (score != null && score.isFinite()) return if (score >= 0.85) 3 else if (score >= 0.6) 2 else 1
        return if (correct == true) 3 else 1
    }

    fun variantsNeeded(variantCount: Int) = maxOf(1, minOf(REQUIRED_VARIANTS, variantCount))

    fun applyReview(prev: FacetState?, answer: Answer, variantCount: Int): FacetState {
        val p = prev ?: FacetState()
        val at = answer.at
        val g = answer.grade
        val ok = g >= 2
        val reps = p.reps + 1

        if (p.state == Phase.NEW || p.state == Phase.LEARNING) {
            var state = Phase.LEARNING
            var streak = p.streak
            var variants = p.variantsOk
            var stability = p.stability
            var difficulty = p.difficulty
            if (!ok) {
                streak = 0
                variants = emptyList()
            } else {
                streak += 1
                if (answer.exerciseId != null && answer.exerciseId !in variants) variants = variants + answer.exerciseId
                variants = variants.sorted()
                if (streak >= REQUIRED_STREAK && variants.size >= variantsNeeded(variantCount)) {
                    state = Phase.REVIEW
                    stability = Fsrs.initStability(g)
                    difficulty = Fsrs.initDifficulty(g)
                }
            }
            val due = if (state == Phase.REVIEW) at + Fsrs.intervalDays(stability!!) * Fsrs.DAY_MS else at
            return p.copy(state = state, variantsOk = variants, streak = streak, stability = stability,
                difficulty = difficulty, reps = reps, lastReviewAt = at, dueAt = due)
        }

        val s0 = p.stability!!
        val d0 = p.difficulty!!
        val elapsedDays = (at - p.lastReviewAt!!).toDouble() / Fsrs.DAY_MS
        val r = Fsrs.retrievability(elapsedDays, s0)
        var state = p.state
        var stability = s0
        var difficulty = d0
        var lapses = p.lapses
        if (p.state == Phase.RELEARNING) {
            if (ok) {
                state = Phase.REVIEW
                difficulty = Fsrs.nextDifficulty(d0, g)
            }
        } else if (elapsedDays < 1) {
            stability = Fsrs.shortTermStability(s0, g)
            difficulty = Fsrs.nextDifficulty(d0, g)
            if (!ok) { state = Phase.RELEARNING; lapses += 1 }
        } else if (!ok) {
            stability = Fsrs.forgetStability(d0, s0, r)
            difficulty = Fsrs.nextDifficulty(d0, g)
            state = Phase.RELEARNING
            lapses += 1
        } else {
            stability = Fsrs.recallStability(d0, s0, r, g)
            difficulty = Fsrs.nextDifficulty(d0, g)
        }
        val due = if (state == Phase.REVIEW) at + Fsrs.intervalDays(stability) * Fsrs.DAY_MS else at
        return p.copy(state = state, streak = if (ok) p.streak + 1 else 0, stability = stability,
            difficulty = difficulty, reps = reps, lapses = lapses, lastReviewAt = at, dueAt = due)
    }

    fun levelOf(s: FacetState?): String = when {
        s == null || s.state == Phase.NEW -> "new"
        s.state == Phase.LEARNING || s.state == Phase.RELEARNING -> "learning"
        (s.stability ?: 0.0) >= MASTERED_STABILITY_DAYS -> "mastered"
        else -> "review"
    }

    fun graduated(s: FacetState?) = s != null && (s.state == Phase.REVIEW || s.state == Phase.RELEARNING)

    /** Rebuild a facet from its answers, in time order (ties by id, compared as plain strings). */
    fun replay(answers: List<Answer>, variantCount: Int): FacetState =
        answers.sortedWith(compareBy<Answer> { it.at }.thenBy { it.id })
            .fold(FacetState()) { st, a -> applyReview(st, a, variantCount) }
}
