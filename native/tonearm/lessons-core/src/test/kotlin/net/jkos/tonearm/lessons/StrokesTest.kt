package net.jkos.tonearm.lessons

import net.jkos.tonearm.lessons.Strokes.Mistake
import net.jkos.tonearm.lessons.Strokes.Pt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokesTest {
    // 十: a horizontal, then a vertical. In the unit box, y down.
    private val shi = listOf(
        listOf(Pt(0.15, 0.5), Pt(0.5, 0.5), Pt(0.85, 0.5)),
        listOf(Pt(0.5, 0.1), Pt(0.5, 0.5), Pt(0.5, 0.9)),
    )

    private fun wobble(s: List<Pt>, dx: Double = 0.0, dy: Double = 0.0, k: Double = 1.0) =
        s.map { Pt(0.5 + (it.x - 0.5) * k + dx, 0.5 + (it.y - 0.5) * k + dy) }

    @Test fun aCleanCopyPasses() {
        val r = Strokes.grade(shi, shi)
        assertTrue(r.score > 0.95)
        assertTrue(r.strokes.all { it.mistakes.isEmpty() })
    }

    @Test fun aSmallOffCentreCopyStillPasses() {
        // drawn at 40% size in the corner of a round face: the fit to the box forgives that
        val r = Strokes.grade(shi, shi.map { wobble(it, dx = 0.2, dy = -0.15, k = 0.4) })
        assertTrue("score ${r.score}", r.passed)
    }

    @Test fun strokesInTheWrongOrderFail() {
        val r = Strokes.grade(shi, shi.reversed())
        assertFalse("score ${r.score}", r.passed)
        assertTrue(r.strokes.any { Mistake.OUT_OF_ORDER in it.mistakes })
    }

    @Test fun aBackwardStrokeIsMarked() {
        val r = Strokes.grade(shi, listOf(shi[0], shi[1].reversed()))
        assertTrue(Mistake.REVERSED in r.strokes[1].mistakes)
        assertTrue(r.strokes[1].score < 0.6)
    }

    @Test fun missingAndExtraStrokesCount() {
        val missing = Strokes.grade(shi, listOf(shi[0]))
        assertEquals(setOf(Mistake.MISSING), missing.strokes[1].mistakes)
        assertFalse(missing.passed)
        val extra = Strokes.grade(shi, shi + listOf(listOf(Pt(0.2, 0.2), Pt(0.3, 0.3))))
        assertEquals(setOf(Mistake.EXTRA), extra.strokes[2].mistakes)
        assertTrue(extra.score < Strokes.grade(shi, shi).score)
    }

    @Test fun nothingDrawnScoresZero() {
        assertEquals(0.0, Strokes.grade(shi, emptyList()).score, 0.0)
    }

    @Test fun liveCheckOfOneStroke() {
        assertTrue(Strokes.checkStroke(shi, 0, shi[0]).score > 0.95)
        assertTrue(Strokes.checkStroke(shi, 1, shi[0]).score < Strokes.PASS)
        assertEquals(setOf(Mistake.REVERSED), Strokes.checkStroke(shi, 1, shi[1].reversed()).mistakes)
    }

    @Test fun makeMeAHanziCoordinates() {
        // the published box is 1024 wide, y up, baseline at 900
        val pts = Strokes.fromMakeMeAHanzi(listOf(listOf(listOf(0, 900), listOf(1024, -124))))
        assertEquals(Pt(0.0, 0.0), pts[0][0])
        assertEquals(Pt(1.0, 1.0), pts[0][1])
    }

    @Test fun resampleKeepsEnds() {
        val r = Strokes.resample(listOf(Pt(0.0, 0.0), Pt(1.0, 0.0)), 5)
        assertEquals(5, r.size)
        assertEquals(0.5, r[2].x, 1e-9)
        assertEquals(1.0, r[4].x, 1e-9)
    }

    // 王: three horizontals and a vertical, top, middle, vertical, bottom (the real order).
    private val wang = listOf(
        listOf(Pt(0.2, 0.2), Pt(0.8, 0.2)),
        listOf(Pt(0.25, 0.5), Pt(0.75, 0.5)),
        listOf(Pt(0.5, 0.2), Pt(0.5, 0.85)),
        listOf(Pt(0.15, 0.85), Pt(0.85, 0.85)),
    )

    /** Every stroke checked live, as the watch does, each against the strokes already kept. */
    private fun liveScores(expected: List<List<Pt>>, drawn: List<List<Pt>>) =
        drawn.indices.map { i -> Strokes.checkStroke(expected, i, drawn[i], drawn.take(i)) }

    @Test fun aSmallerShiftedCharacterPassesStrokeByStroke() {
        // the writing card shows an empty grid: a beginner writes smaller and off to one side,
        // and every stroke is still right
        for (k in listOf(0.6, 1.0, 1.3)) {
            val drawn = wang.map { wobble(it, dx = 0.12 * (1 - k), dy = -0.1 * (1 - k), k = k) }
            val r = liveScores(wang, drawn)
            assertTrue("size $k: ${r.map { it.score }}", r.all { it.score >= Strokes.PASS })
        }
    }

    @Test fun aStrokeInTheWrongPlaceFailsOnceTheSizeIsKnown() {
        // the third stroke of 王 drawn as a vertical off to the right, where no stroke goes
        val drawn = wang.map { wobble(it, dx = 0.1, k = 0.7) }
        val wrong = listOf(Pt(0.85, 0.2), Pt(0.85, 0.85)).let { wobble(it, dx = 0.1, k = 0.7) }
        val r = Strokes.checkStroke(wang, 2, wrong, drawn.take(2))
        assertTrue("scored ${r.score}", r.score < Strokes.PASS)
        assertTrue(Strokes.checkStroke(wang, 2, drawn[2], drawn.take(2)).score >= Strokes.PASS)
    }

    @Test fun theFirstStrokeIsJudgedByShapeAndDirection() {
        val small = wobble(wang[0], dx = 0.1, dy = 0.2, k = 0.6)
        assertTrue(Strokes.checkStroke(wang, 0, small).score >= Strokes.PASS)
        assertTrue(Strokes.checkStroke(wang, 0, wang[2]).score < Strokes.PASS) // a vertical for a horizontal
        assertEquals(setOf(Mistake.REVERSED), Strokes.checkStroke(wang, 0, small.reversed()).mistakes)
    }

    @Test fun theHintAppearsWhereTheLearnerIsWriting() {
        val drawn = wang.map { wobble(it, dx = 0.1, k = 0.7) }
        val h = Strokes.hint(wang, 2, drawn.take(2))
        assertEquals(drawn[2][0].x, h[0].x, 1e-6)
        assertEquals(drawn[2][1].y, h[1].y, 1e-6)
    }
}
