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
}
