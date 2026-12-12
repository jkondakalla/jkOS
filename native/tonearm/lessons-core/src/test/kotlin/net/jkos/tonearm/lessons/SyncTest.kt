package net.jkos.tonearm.lessons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SyncTest {
    private val pack = Pack.parse(File(System.getProperty("sylibos.samplePack")).readText())
    private val t0 = 1_796_115_600_000L

    @Test fun readsTheServersSettings() {
        val s = LearnerSettings.parse("""{"newPerDay":5,"lessonSize":8,"timeZone":"America/Chicago",
            "nudges":{"enabled":true,"perDay":3,"minGapMinutes":120,"windows":[{"start":"07:30","end":"09:00"},{"start":"18:00","end":"22:00"}]}}""")
        assertEquals(5, s.newPerDay)
        assertEquals(8, s.lessonSize)
        assertEquals(3, s.nudges.perDay)
        assertEquals("America/Chicago", s.nudges.timeZone)
        assertEquals(listOf("07:30" to "09:00", "18:00" to "22:00"), s.nudges.windows)
    }

    @Test fun missingSettingsFallBackToTheServersDefaults() {
        val s = LearnerSettings.parse("{}")
        assertEquals(LearnerSettings(), s)
    }

    @Test fun pendingAnswersReplayOverTheServer() {
        val f = pack.facets.first()
        val ex = f.exercises.first().id
        val r1 = Review("a", f.id, ex, t0, 3, null, null, null, null)
        val r2 = Review("b", f.id, ex, t0 + 60_000, 3, null, null, null, null)
        // the server has seen r1 only
        val server = mapOf(f.id to Mastery.applyReview(null, Answer(t0, ex, 3, "a"), f.exercises.size))
        val out = Sync.reconcile(server, listOf(r2, r1), pack)
        val expected = Mastery.applyReview(server[f.id], Answer(t0 + 60_000, ex, 3, "b"), f.exercises.size)
        assertEquals(expected, out[f.id])
    }

    @Test fun anAnswerTheServerHasIsNotCountedTwice() {
        val f = pack.facets.first()
        val ex = f.exercises.first().id
        val server = mapOf(f.id to Mastery.applyReview(null, Answer(t0, ex, 3, "a"), f.exercises.size))
        val out = Sync.reconcile(server, listOf(Review("a", f.id, ex, t0, 3, null, null, null, null)), pack)
        assertEquals(server, out)
    }

    @Test fun answersForFacetsThePackDroppedAreIgnored() {
        val out = Sync.reconcile(emptyMap(), listOf(Review("x", "gone.facet", "gone.ex", t0, 3, null, null, null, null)), pack)
        assertNull(out["gone.facet"])
        assertTrue(out.isEmpty())
    }

    @Test fun partialStateUpdatesMerge() {
        val a = FacetState(streak = 1)
        val b = FacetState(streak = 2)
        val merged = Sync.merge(mapOf("x" to a, "y" to a), mapOf("y" to b))
        assertEquals(a, merged["x"])
        assertEquals(b, merged["y"])
    }

    @Test fun countsNewFacetsStartedToday() {
        val f = pack.facets
        val before = mapOf(f[0].id to FacetState())
        val today = listOf(
            Review("1", f[0].id, f[0].exercises[0].id, t0, 3, null, null, null, null),
            Review("2", f[1].id, f[1].exercises[0].id, t0, 3, null, null, null, null),
            Review("3", f[1].id, f[1].exercises[0].id, t0 + 1, 3, null, null, null, null),
        )
        assertEquals(1, Sync.newStartedToday(today, before))
        assertFalse(Sync.newStartedToday(emptyList(), before) > 0)
    }

    @Test fun readsModelStrokesFromAWritingItem() {
        val p = Pack.parse("""{"course":{"id":"zh.t","title":"t"},"items":[{"id":"zh.c.一","kind":"hanzi","title":"一",
            "payload":{"medians":[[[100,500],[900,500]]]},
            "facets":[{"id":"zh.c.一.writing","exercises":[{"id":"zh.c.一.writing.draw","kind":"ink","answer":{"target":"一"}}]}]}]}""")
        val s = p.strokesOf("zh.c.一.writing")!!
        assertEquals(1, s.size)
        // x/1024 and (900 - y)/1024: a horizontal stroke, left to right, y down
        assertEquals(100.0 / 1024, s[0].first().x, 1e-9)
        assertEquals(400.0 / 1024, s[0].first().y, 1e-9)
        assertTrue(s[0].last().x > s[0].first().x)
        assertNull(pack.strokesOf(pack.facets.first().id))
    }

    @Test fun orderAndMatchAnswersTravelAsIndices() {
        val r = Review("m", "f", "e", t0, 3, 1.0, mapOf("pairs" to listOf(listOf(0, 0), listOf(1, 1)), "order" to listOf(2, 0, 1)), 900, "watch")
        val json = r.toJson()
        assertEquals("[[0,0],[1,1]]", json.getJSONObject("response").getJSONArray("pairs").toString())
        assertEquals("[2,0,1]", json.getJSONObject("response").getJSONArray("order").toString())
        // and survive the watch's pending file
        assertEquals(json.toString(), Review.fromJson(json).toJson().toString())
    }
}
