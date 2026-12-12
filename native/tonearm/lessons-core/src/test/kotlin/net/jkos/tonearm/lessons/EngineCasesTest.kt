package net.jkos.tonearm.lessons

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * The Kotlin engine against native/sylibos-engine-cases.json, the file the JS engine writes and
 * checks (apps/sylibos/backend/scripts/engine-cases.js). Same inputs, same answers, to 1e-6.
 */
class EngineCasesTest {
    private val cases: JSONObject = JSONObject(
        File(System.getProperty("sylibos.cases") ?: "../../sylibos-engine-cases.json").readText(),
    )

    private fun near(want: Double, got: Double, what: String) {
        if (abs(want - got) > 1e-6) fail("$what: want $want, got $got")
    }

    private fun JSONObject.optDoubleOrNull(k: String) = if (isNull(k) || !has(k)) null else getDouble(k)
    private fun JSONObject.optLongOrNull(k: String) = if (isNull(k) || !has(k)) null else getLong(k)
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }

    @Test fun fsrs() {
        val list = cases.getJSONArray("fsrs")
        for (i in 0 until list.length()) {
            val c = list.getJSONObject(i)
            val a = c.getJSONArray("args")
            val fn = c.getString("fn")
            val got: Double = when (fn) {
                "initStability" -> Fsrs.initStability(a.getInt(0))
                "initDifficulty" -> Fsrs.initDifficulty(a.getInt(0))
                "nextDifficulty" -> Fsrs.nextDifficulty(a.getDouble(0), a.getInt(1))
                "retrievability" -> Fsrs.retrievability(a.getDouble(0), a.getDouble(1))
                "intervalDays" -> (if (a.length() > 1) Fsrs.intervalDays(a.getDouble(0), a.getDouble(1)) else Fsrs.intervalDays(a.getDouble(0))).toDouble()
                "recallStability" -> Fsrs.recallStability(a.getDouble(0), a.getDouble(1), a.getDouble(2), a.getInt(3))
                "forgetStability" -> Fsrs.forgetStability(a.getDouble(0), a.getDouble(1), a.getDouble(2))
                "shortTermStability" -> Fsrs.shortTermStability(a.getDouble(0), a.getInt(1))
                else -> { fail("unknown fsrs case $fn"); 0.0 }
            }
            near(c.getDouble("expect"), got, "$fn$a")
        }
    }

    @Test fun mastery() {
        val list = cases.getJSONArray("mastery")
        for (i in 0 until list.length()) {
            val c = list.getJSONObject(i)
            val name = c.getString("name")
            val variants = c.getJSONObject("facet").getInt("variantCount")
            val answers = c.getJSONArray("answers")
            val expect = c.getJSONArray("expect")
            var st: FacetState? = null
            for (k in 0 until answers.length()) {
                val a = answers.getJSONObject(k)
                st = Mastery.applyReview(st, Answer(a.getLong("at"), a.optString("exerciseId", null), a.getInt("grade")), variants)
                val e = expect.getJSONObject(k)
                val where = "$name, answer ${k + 1}"
                assertEquals(where, e.getString("state"), st.state.wire)
                assertEquals(where, e.getJSONArray("variantsOk").strings(), st.variantsOk)
                assertEquals(where, e.getInt("streak"), st.streak)
                assertEquals(where, e.getInt("reps"), st.reps)
                assertEquals(where, e.getInt("lapses"), st.lapses)
                assertEquals(where, e.optLongOrNull("lastReviewAt"), st.lastReviewAt)
                assertEquals(where, e.optLongOrNull("dueAt"), st.dueAt)
                assertEquals(where, e.getString("level"), Mastery.levelOf(st))
                val ws = e.optDoubleOrNull("stability"); val wd = e.optDoubleOrNull("difficulty")
                if (ws == null) assertEquals(where, null, st.stability) else near(ws, st.stability!!, "$where stability")
                if (wd == null) assertEquals(where, null, st.difficulty) else near(wd, st.difficulty!!, "$where difficulty")
            }
        }
    }

    @Test fun gradeOf() {
        val list = cases.getJSONArray("gradeOf")
        for (i in 0 until list.length()) {
            val c = list.getJSONObject(i)
            val inp = c.getJSONObject("input")
            val got = Mastery.gradeOf(
                grade = if (inp.has("grade")) inp.getInt("grade") else null,
                score = if (inp.has("score")) inp.getDouble("score") else null,
                correct = if (inp.has("correct")) inp.getBoolean("correct") else null,
            )
            assertEquals(inp.toString(), c.getInt("expect"), got)
        }
    }

    @Test fun mcq() {
        val list = cases.getJSONArray("mcq")
        for (i in 0 until list.length()) {
            val c = list.getJSONObject(i)
            val ans = c.getJSONObject("spec").getJSONObject("answer")
            val correct = ans.get("correct").let { if (it is JSONArray) (0 until it.length()).map(it::getInt) else listOf(it as Int) }
            val r = c.getJSONObject("response")
            val choice = if (!r.has("choice")) null else r.get("choice").let { if (it is JSONArray) (0 until it.length()).map(it::getInt) else listOf(it as Int) }
            val got = Mcq.grade(correct, choice)
            val e = c.getJSONObject("expect")
            assertEquals(c.toString(), e.getBoolean("correct"), got.correct)
            near(e.getDouble("score"), got.score, c.toString())
        }
    }

    @Test fun sessions() {
        val list = cases.getJSONArray("sessions")
        for (i in 0 until list.length()) {
            val c = list.getJSONObject(i)
            val inp = c.getJSONObject("input")
            val fa = inp.getJSONArray("facets")
            val facets = (0 until fa.length()).map { k ->
                val f = fa.getJSONObject(k)
                val ex = f.getJSONArray("exercises")
                Facet(
                    id = f.getString("id"), itemId = f.getString("itemId"), order = f.getDouble("order"),
                    exercises = (0 until ex.length()).map { ex.getJSONObject(it).let { e -> Exercise(e.getString("id"), e.getString("kind")) } },
                    requires = f.optJSONArray("requires")?.strings() ?: emptyList(),
                    state = if (f.isNull("state")) null else state(f.getJSONObject("state")),
                )
            }
            val ir = inp.optJSONObject("itemRequires")
            val itemRequires = ir?.keys()?.asSequence()?.associateWith { ir.getJSONArray(it).strings() } ?: emptyMap()
            val session = Sessions.build(
                now = inp.getLong("now"), facets = facets, itemRequires = itemRequires,
                kinds = inp.optJSONArray("kinds")?.strings(),
                size = inp.optInt("size", 10), newLimit = inp.optInt("newLimit", 5),
            )
            val e = c.getJSONObject("expect")
            val ec = e.getJSONArray("cards")
            val want = (0 until ec.length()).map { ec.getJSONObject(it).let { x -> Card(x.getString("facetId"), x.getString("exerciseId"), x.getString("kind"), x.getString("reason")) } }
            val name = c.getString("name")
            assertEquals(name, want, session.cards)
            val counts = e.getJSONObject("counts")
            assertEquals(name, SessionCounts(counts.getInt("due"), counts.getInt("learning"), counts.getInt("available")), session.counts)
        }
    }

    private fun state(o: JSONObject) = FacetState(
        state = Phase.of(o.getString("state")),
        variantsOk = o.getJSONArray("variantsOk").strings(),
        streak = o.getInt("streak"),
        stability = o.optDoubleOrNull("stability"),
        difficulty = o.optDoubleOrNull("difficulty"),
        reps = o.getInt("reps"),
        lapses = o.getInt("lapses"),
        lastReviewAt = o.optLongOrNull("lastReviewAt"),
        dueAt = o.optLongOrNull("dueAt"),
    )

    @Test fun replayIsOrderFree() {
        val answers = listOf(
            Answer(3_000, "b", 3, "3"), Answer(1_000, "a", 3, "1"), Answer(2_000, "a", 1, "2"), Answer(4_000, "a", 3, "4"),
        )
        val inOrder = answers.sortedBy { it.at }.fold(null as FacetState?) { s, a -> Mastery.applyReview(s, a, 2) }
        assertEquals(inOrder, Mastery.replay(answers.shuffled(java.util.Random(7)), 2))
    }
}
