package net.jkos.tonearm.lessons

import org.json.JSONArray
import org.json.JSONObject

/**
 * A course pack (sylibos.pack/1, as GET /api/courses/:id/pack serves it), read into what the
 * watch needs: facets for [Sessions], and each exercise's prompt and answer for the screens.
 * Prompts and answers stay as JSON, because each kind reads its own fields.
 */
class Pack(
    val courseId: String,
    val title: String,
    val version: Int,
    val digest: String?,
    val items: Map<String, PackItem>,
    /** In course order. */
    val facets: List<PackFacet>,
) {
    private val exercises = facets.flatMap { f -> f.exercises.map { it.id to it } }.toMap()
    private val facetById = facets.associateBy { it.id }

    fun exercise(id: String): PackExercise? = exercises[id]
    fun facet(id: String): PackFacet? = facetById[id]

    /** What [Sessions.build] takes, with [states] laid over the facets. */
    fun sessionFacets(states: Map<String, FacetState>): List<Facet> = facets.map { f ->
        Facet(f.id, f.itemId, f.order, f.exercises.map { Exercise(it.id, it.kind) }, f.requires, states[f.id])
    }

    val itemRequires: Map<String, List<String>> get() = items.mapValues { it.value.requires }

    /**
     * The model strokes for a writing facet, from its item's `payload.medians` (Make Me a
     * Hanzi's 1024 grid, as zh_hsk_pack.py writes it), in [Strokes]' unit square. Null when the
     * item carries none, so the screen can fall back to a self-graded card.
     */
    fun strokesOf(facetId: String): List<List<Strokes.Pt>>? {
        val item = facet(facetId)?.let { items[it.itemId] } ?: return null
        val m = item.payload.optJSONArray("medians") ?: return null
        val raw = (0 until m.length()).map { s ->
            val stroke = m.getJSONArray(s)
            (0 until stroke.length()).map { p -> stroke.getJSONArray(p).let { listOf<Number>(it.getDouble(0), it.getDouble(1)) } }
        }
        return if (raw.isEmpty() || raw.any { it.size < 2 }) null else Strokes.fromMakeMeAHanzi(raw)
    }

    companion object {
        fun parse(json: String): Pack {
            val o = JSONObject(json)
            val course = o.getJSONObject("course")
            val items = LinkedHashMap<String, PackItem>()
            val facets = mutableListOf<PackFacet>()
            val list = o.getJSONArray("items")
            for (i in 0 until list.length()) {
                val it = list.getJSONObject(i)
                val itemId = it.getString("id")
                items[itemId] = PackItem(
                    id = itemId, kind = it.optString("kind", ""), title = it.optString("title", ""),
                    payload = it.optJSONObject("payload") ?: JSONObject(), requires = it.optJSONArray("requires").strings(),
                )
                val fs = it.getJSONArray("facets")
                for (k in 0 until fs.length()) {
                    val f = fs.getJSONObject(k)
                    val ex = f.getJSONArray("exercises")
                    facets += PackFacet(
                        id = f.getString("id"), itemId = itemId, name = f.optString("name", ""),
                        // the server's rule (learner.js engineInput): item index × 1000 + facet index
                        order = i * 1000.0 + k,
                        requires = f.optJSONArray("requires").strings(),
                        exercises = (0 until ex.length()).map { x ->
                            val e = ex.getJSONObject(x)
                            PackExercise(e.getString("id"), e.getString("kind"), e.optJSONObject("prompt") ?: JSONObject(), e.opt("answer"))
                        },
                    )
                }
            }
            return Pack(
                courseId = course.getString("id"), title = course.optString("title", ""),
                version = course.optInt("version", 1), digest = if (o.isNull("digest")) null else o.optString("digest", null),
                items = items, facets = facets,
            )
        }

        /** GET /api/courses/:id/state, one row per facet that has been answered. */
        fun parseStates(json: String): Map<String, FacetState> {
            val a = JSONArray(json)
            return (0 until a.length()).associate { i ->
                val r = a.getJSONObject(i)
                r.getString("facet") to FacetState(
                    state = Phase.of(r.optString("state")),
                    variantsOk = r.optJSONArray("variantsOk").strings(),
                    streak = r.optInt("streak"),
                    stability = r.doubleOrNull("stability"),
                    difficulty = r.doubleOrNull("difficulty"),
                    reps = r.optInt("reps"),
                    lapses = r.optInt("lapses"),
                    lastReviewAt = r.longOrNull("lastReviewAt"),
                    dueAt = r.longOrNull("dueAt"),
                )
            }
        }

        private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
        private fun JSONObject.doubleOrNull(k: String) = if (!has(k) || isNull(k)) null else getDouble(k)
        private fun JSONObject.longOrNull(k: String) = if (!has(k) || isNull(k)) null else getLong(k)
    }
}

class PackItem(val id: String, val kind: String, val title: String, val payload: JSONObject, val requires: List<String>)

class PackFacet(
    val id: String, val itemId: String, val name: String, val order: Double,
    val requires: List<String>, val exercises: List<PackExercise>,
)

/** [answer] is whatever the pack holds for that kind: an object for most, so read it per kind. */
class PackExercise(val id: String, val kind: String, val prompt: JSONObject, val answer: Any?)
