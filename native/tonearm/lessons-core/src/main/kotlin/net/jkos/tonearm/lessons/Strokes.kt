package net.jkos.tonearm.lessons

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Grade a hand-drawn character against its stroke medians (the centre line of each stroke, as
 * Make Me a Hanzi ships them), on the watch, with no network.
 *
 * Points are in a unit square, x right and y DOWN. [fromMakeMeAHanzi] converts the published
 * medians, which are in a 1024 box with y up and the baseline at 900.
 *
 * What it judges, stroke by stroke and in order (stroke order is part of writing Chinese):
 *   shape and place   both strokes resampled to the same number of points along their length,
 *                     then the mean distance between matching points
 *   direction         a stroke drawn backwards (bottom to top for a vertical) is marked
 *   count and order   a missing or extra stroke counts against the whole; a stroke that fits a
 *                     different expected stroke better than its own is marked out of order
 * The drawing is first fitted to the character's box, so a small or off-centre drawing on a
 * round watch face is not punished for where it sits, only for its shape.
 */
object Strokes {
    data class Pt(val x: Double, val y: Double)

    enum class Mistake { REVERSED, OUT_OF_ORDER, MISSING, EXTRA }

    data class StrokeResult(val index: Int, val score: Double, val mistakes: Set<Mistake>)

    data class Result(val score: Double, val strokes: List<StrokeResult>, val expectedCount: Int, val drawnCount: Int) {
        val passed get() = score >= PASS
    }

    const val PASS = 0.6
    private const val SAMPLES = 16
    /** Mean distance (in character widths) at which a stroke scores zero. */
    private const val ZERO_AT = 0.22

    fun fromMakeMeAHanzi(medians: List<List<List<Number>>>): List<List<Pt>> =
        medians.map { stroke -> stroke.map { (x, y) -> Pt(x.toDouble() / 1024.0, (900.0 - y.toDouble()) / 1024.0) } }

    fun grade(expected: List<List<Pt>>, drawn: List<List<Pt>>): Result {
        val strokes = drawn.filter { it.isNotEmpty() }
        if (expected.isEmpty()) return Result(0.0, emptyList(), 0, strokes.size)
        if (strokes.isEmpty()) {
            return Result(0.0, expected.indices.map { StrokeResult(it, 0.0, setOf(Mistake.MISSING)) }, expected.size, 0)
        }
        val fitted = fit(expected, strokes)
        val exp = expected.map { resample(it) }
        val got = fitted.map { resample(it) }
        val results = mutableListOf<StrokeResult>()
        for (i in exp.indices) {
            if (i >= got.size) { results += StrokeResult(i, 0.0, setOf(Mistake.MISSING)); continue }
            val forward = meanDistance(exp[i], got[i])
            val backward = meanDistance(exp[i], got[i].reversed())
            val mistakes = mutableSetOf<Mistake>()
            var score = scoreOf(min(forward, backward))
            if (backward < forward && length(exp[i]) > 0.05) { mistakes += Mistake.REVERSED; score *= 0.5 }
            val bestOther = exp.indices.filter { it != i }.minByOrNull { meanDistance(exp[it], got[i]) }
            if (bestOther != null && meanDistance(exp[bestOther], got[i]) < forward * 0.6 && scoreOf(forward) < PASS) {
                mistakes += Mistake.OUT_OF_ORDER
            }
            results += StrokeResult(i, score, mistakes)
        }
        for (j in exp.size until got.size) results += StrokeResult(j, 0.0, setOf(Mistake.EXTRA))
        val total = results.sumOf { it.score } / max(exp.size, got.size)
        return Result(total, results, exp.size, got.size)
    }

    /**
     * One stroke as it is drawn, for live feedback: does [drawn] pass as stroke [index]? The
     * watch shows the stroke in place when it passes and a hint when it fails, as a teacher would.
     *
     * The writing card shows an empty grid, so a learner writes at their own size and place. The
     * strokes already [kept] say what that size and place are: they are fitted onto their model
     * strokes (one scale and one shift, see [frame]) and the new stroke is judged in that frame,
     * so a stroke in the wrong place relative to the others still fails. The first stroke has no
     * frame yet, so it is fitted onto its own model and judged by shape and direction alone.
     */
    fun checkStroke(expected: List<List<Pt>>, index: Int, drawn: List<Pt>, kept: List<List<Pt>> = emptyList()): StrokeResult {
        if (index !in expected.indices || drawn.isEmpty()) return StrokeResult(index, 0.0, setOf(Mistake.MISSING))
        val e = resample(expected[index])
        val raw = resample(drawn)
        val pairs = kept.take(index).withIndex().filter { it.value.isNotEmpty() }
        val f = if (pairs.isEmpty()) {
            // judge both ways round: a backward stroke fitted forwards would look merely bent
            val fw = frame(listOf(raw), listOf(e)); val bw = frame(listOf(raw.reversed()), listOf(e))
            if (meanDistance(e, raw.map(fw)) <= meanDistance(e, raw.reversed().map(bw))) fw else bw
        } else frame(pairs.map { resample(it.value) }, pairs.map { resample(expected[it.index]) })
        val g = raw.map(f)
        val forward = meanDistance(e, g)
        val backward = meanDistance(e, g.reversed())
        return if (backward < forward && length(e) > 0.05) StrokeResult(index, scoreOf(backward) * 0.5, setOf(Mistake.REVERSED))
        else StrokeResult(index, scoreOf(forward), emptySet())
    }

    /** Model stroke [index] laid into the learner's own size and place (from the strokes already
     *  [kept]), for the hint the watch shows after two misses. */
    fun hint(expected: List<List<Pt>>, index: Int, kept: List<List<Pt>>): List<Pt> {
        val pairs = kept.take(index).withIndex().filter { it.value.isNotEmpty() }
        if (index !in expected.indices || pairs.isEmpty()) return expected.getOrElse(index) { emptyList() }
        val f = frame(pairs.map { resample(expected[it.index]) }, pairs.map { resample(it.value) })
        return expected[index].map(f)
    }

    /** How far a learner's size may differ from the model's, either way, before it stops counting
     *  as their own size and starts counting against them. */
    private const val MAX_SCALE = 2.5

    /**
     * The one scale and shift (no rotation: a tilted stroke is a mistake) that best lays the drawn
     * points onto the model points, matched in order, by least squares. When the drawn points have
     * no spread (a dot) only the shift is fitted.
     */
    internal fun frame(drawn: List<List<Pt>>, model: List<List<Pt>>): (Pt) -> Pt {
        val p = drawn.flatten(); val q = model.flatten()
        val px = p.sumOf { it.x } / p.size; val py = p.sumOf { it.y } / p.size
        val qx = q.sumOf { it.x } / q.size; val qy = q.sumOf { it.y } / q.size
        var num = 0.0; var den = 0.0
        for (i in p.indices) {
            val ax = p[i].x - px; val ay = p[i].y - py
            num += ax * (q[i].x - qx) + ay * (q[i].y - qy)
            den += ax * ax + ay * ay
        }
        val k = (if (den < 1e-9) 1.0 else num / den).coerceIn(1 / MAX_SCALE, MAX_SCALE)
        return { pt -> Pt(qx + (pt.x - px) * k, qy + (pt.y - py) * k) }
    }

    private fun scoreOf(d: Double) = (1 - d / ZERO_AT).coerceIn(0.0, 1.0)

    /** Map the drawing's box onto the character's box, keeping its proportions. */
    private fun fit(expected: List<List<Pt>>, drawn: List<List<Pt>>): List<List<Pt>> {
        val e = box(expected.flatten())
        val d = box(drawn.flatten())
        val scale = max(e.w, e.h).coerceAtLeast(0.05) / max(d.w, d.h).coerceAtLeast(0.05)
        val ecx = e.x + e.w / 2; val ecy = e.y + e.h / 2
        val dcx = d.x + d.w / 2; val dcy = d.y + d.h / 2
        return drawn.map { s -> s.map { Pt(ecx + (it.x - dcx) * scale, ecy + (it.y - dcy) * scale) } }
    }

    private data class Box(val x: Double, val y: Double, val w: Double, val h: Double)

    private fun box(pts: List<Pt>): Box {
        val minX = pts.minOf { it.x }; val minY = pts.minOf { it.y }
        return Box(minX, minY, pts.maxOf { it.x } - minX, pts.maxOf { it.y } - minY)
    }

    private fun length(s: List<Pt>) = s.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }.sum()

    /** [SAMPLES] points evenly spaced along the stroke's length. A dot stays a dot. */
    internal fun resample(s: List<Pt>, n: Int = SAMPLES): List<Pt> {
        val total = length(s)
        if (s.size == 1 || total == 0.0) return List(n) { s[0] }
        val step = total / (n - 1)
        val out = mutableListOf(s[0])
        var carried = 0.0
        var i = 1
        var prev = s[0]
        while (i < s.size && out.size < n) {
            val cur = s[i]
            val seg = hypot(cur.x - prev.x, cur.y - prev.y)
            if (carried + seg >= step && seg > 0) {
                val t = (step - carried) / seg
                val p = Pt(prev.x + t * (cur.x - prev.x), prev.y + t * (cur.y - prev.y))
                out += p
                prev = p
                carried = 0.0
            } else {
                carried += seg
                prev = cur
                i++
            }
        }
        while (out.size < n) out += s.last()
        return out
    }

    private fun meanDistance(a: List<Pt>, b: List<Pt>) = a.indices.sumOf { hypot(a[it].x - b[it].x, a[it].y - b[it].y) } / a.size
}
