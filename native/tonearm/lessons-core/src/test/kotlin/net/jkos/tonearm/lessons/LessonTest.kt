package net.jkos.tonearm.lessons

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** The watch's lesson runner over a real pack (the AML sample), and the nudge clock. */
class LessonTest {
    private val pack = Pack.parse(File(System.getProperty("sylibos.samplePack")).readText())
    private val now = 1_796_115_600_000L // 2026-12-01 09:00 UTC

    @Test fun readsThePack() {
        assertEquals("aml.basics", pack.courseId)
        assertEquals(8, pack.items.size)
        assertEquals(0.0, pack.facets.first().order, 0.0)
        assertEquals(listOf("aml.ctr"), pack.items.getValue("aml.structuring").requires)
        assertEquals("mcq", pack.exercise("aml.stage.placement.def.mcq1")!!.kind)
    }

    @Test fun aWatchLessonSkipsWhatItCannotShow() {
        val lesson = Lesson(pack, mutableMapOf(), now)
        assertTrue(lesson.cards.isNotEmpty())
        assertTrue(lesson.cards.all { it.kind in Wire.WATCH_KINDS })
        // structuring waits for the CTR item, and the order item for the three stages
        assertFalse(lesson.cards.any { it.facetId.startsWith("aml.structuring") || it.facetId.startsWith("aml.stages.order") })
    }

    @Test fun answeringMovesStateAndRecordsReviews() {
        val states = mutableMapOf<String, FacetState>()
        var n = 0
        val lesson = Lesson(pack, states, now, newId = { "r${++n}" }, device = "watch")
        val first = lesson.current!!
        val st = lesson.answer(now + 5_000, correct = true, response = mapOf("choice" to 0))
        assertEquals(Phase.LEARNING, st.state)
        assertEquals(st, states[first.facetId])
        assertEquals(1, lesson.correctCount)
        val json = lesson.reviews.single().toJson()
        assertEquals("r1", json.getString("id"))
        assertEquals(first.facetId, json.getString("facet"))
        assertEquals(3, json.getInt("grade"))
        assertEquals(0, json.getJSONObject("response").getInt("choice"))
        assertEquals(lesson.reviews.single(), Review.fromJson(JSONObject(json.toString())))
        while (!lesson.done) lesson.answer(now + 10_000, correct = false)
        assertEquals(lesson.cards.size, lesson.reviews.size)
    }

    @Test fun serverStatesReadBack() {
        val states = Pack.parseStates("""[{"facet":"f1","state":"review","variantsOk":["a","b"],"streak":2,"stability":3.17,"difficulty":5.2,"reps":2,"lapses":0,"lastReviewAt":1,"dueAt":2,"level":"review","updatedAt":3},
            {"facet":"f2","state":"learning","variantsOk":["a"],"streak":1,"stability":null,"difficulty":null,"reps":1,"lapses":0,"lastReviewAt":5,"dueAt":5}]""")
        assertEquals(Phase.REVIEW, states.getValue("f1").state)
        assertEquals(3.17, states.getValue("f1").stability!!, 0.0)
        assertNull(states.getValue("f2").stability)
    }

    @Test fun wirePaths() {
        assertEquals("zh.hsk1", Wire.courseOf(Wire.packPath("zh.hsk1")))
        assertEquals("zh.hsk1", Wire.courseOf(Wire.statePath("zh.hsk1")))
        assertNull(Wire.courseOf(Wire.SETTINGS))
    }

    private val chicago = ZoneId.of("America/Chicago")
    private fun at(h: Int, m: Int = 0, day: Int = 1) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, chicago).toInstant().toEpochMilli()
    private val settings = NudgeSettings(perDay = 4, minGapMinutes = 90, windows = listOf("09:00" to "21:00"), timeZone = "America/Chicago")

    @Test fun nudgesSpreadOverTheDay() {
        // at 8am with four left: the first of four evenly spaced points in 9 to 21 is 11:24
        assertEquals(at(11, 24), Nudges.next(at(8), settings, 0, null, work = 5))
    }

    @Test fun nudgesKeepTheirGap() {
        val next = Nudges.next(at(12), settings, 2, lastSentAt = at(11, 50), work = 5)!!
        assertTrue(next >= at(13, 20))
    }

    @Test fun noNudgeWithoutWorkOrWhenOff() {
        assertNull(Nudges.next(at(10), settings, 0, null, work = 0))
        assertNull(Nudges.next(at(10), settings.copy(enabled = false), 0, null, work = 3))
    }

    @Test fun afterTheLastWindowItWaitsForTomorrow() {
        assertEquals(at(9, day = 2), Nudges.next(at(22), settings, 1, at(20), work = 3))
        assertEquals(at(9, day = 2), Nudges.next(at(15), settings, 4, at(14), work = 3))
    }

    @Test fun twoWindowsAreOneDay() {
        val split = settings.copy(windows = listOf("07:00" to "08:00", "18:00" to "21:00"))
        // four hours of window, two left: the first point is 80 minutes in, inside the evening
        assertEquals(at(18, 20), Nudges.next(at(6), split, 2, null, work = 1))
    }
}
