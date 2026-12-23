package net.jkos.launcher

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate

/**
 * A dry garden in five flat colours: sand, sand in shade, two greys of rock and the green of moss.
 * The whole ground is raked across. Over that lies one stroke of the rake, never lifted: down from the
 * top, once round the record, up its left side, round the bend and out over its own beginning. What was
 * raked later is pushed up over what it crosses: its ridge has a thin edge of shade all round and
 * throws a flat shade down to the right, onto what lies beneath. The stroke keeps to the lanes between
 * the phone's words. The sun is up on the left.
 */
internal object LockGarden {
    const val TEETH = 5
    const val GAP = 8f
    const val WIDE = TEETH * GAP + 3f

    /** Sand, then the shade (it is also the furrows), the two greys of rock and the moss. */
    class Tones(val sand: Color, val line: Color, val shade: Color, val rock: Color, val dark: Color, val moss: Color)
    fun tones(ink: Ink) = when {
        // By night the furrows are the black, and only the ridges show.
        ink.deck && ink.dark -> Tones(Color(0xFF000000), Color(0xFF353B31), Color(0xFF000000), Color(0xFFA6ABA0), Color(0xFF5B6057), Color(0xFF6A9A56))
        ink.dark -> Tones(Color(0xFF3A3226), Color(0xFF1E1912), Color(0xFF1E1912), Color(0xFFA39B8E), Color(0xFF625C52), Color(0xFF7E8F55))
        ink.deck -> Tones(ink.paper, Color(0xFF9AA680), Color(0xFF9AA680), Color(0xFF8B9187), Color(0xFF5A6158), Color(0xFF44703C))
        else -> Tones(Color(0xFFE6DAC1), Color(0xFFCDBC9A), Color(0xFFCDBC9A), Color(0xFF9A968E), Color(0xFF66625C), Color(0xFF6B7F45))
    }
    fun sand(ink: Ink) = tones(ink).sand

    /** How far out the middle of the stroke is as it goes round the record. */
    const val ROUND = 82f
    /** How far a piece runs on past its join, so that its shade and its ends are whole where it is cut off. */
    private const val MORE = 14f

    // The stroke is cut in four pieces at the level of the record's middle, in the order it was raked. [o] is a
    // tooth's place, outwards. Each is drawn on its own side of that level, so no join has an edge.

    /** Down from the top on the record's right. */
    private fun down(o: Float, u: Float) = Path().apply {
        val c = LockPlan.disc; moveTo((c.x + ROUND + o) * u, -40f * u); lineTo((c.x + ROUND + o) * u, (c.y + MORE) * u)
    }
    /** Round under the record, from its right to its left. */
    private fun under(o: Float, u: Float) = Path().apply {
        val c = LockPlan.disc; val r = ROUND + o
        moveTo((c.x + r) * u, (c.y - MORE) * u); lineTo((c.x + r) * u, c.y * u); arcTo(Rect(c * u, r * u), 0f, 180f, false); lineTo((c.x - r) * u, (c.y - MORE) * u)
    }
    /** On over the top, which closes the ring over the lines that came down. */
    private fun over(o: Float, u: Float) = Path().apply {
        val c = LockPlan.disc; val r = ROUND + o
        moveTo((c.x - r) * u, (c.y + MORE) * u); lineTo((c.x - r) * u, c.y * u); arcTo(Rect(c * u, r * u), 180f, 180f, false); lineTo((c.x + r) * u, (c.y + MORE) * u)
    }
    /** Off up the left, round the bend and out to the right, across the way it came. */
    private fun out(o: Float, u: Float) = Path().apply {
        val c = LockPlan.disc; val x = c.x - ROUND - o; val bend = 74f + o; val turn = Offset(x + bend, 346f + 74f)
        moveTo(x * u, (c.y + MORE) * u); lineTo(x * u, turn.y * u); arcTo(Rect(turn * u, bend * u), 180f, 90f, false); lineTo(460f * u, (turn.y - bend) * u)
    }

    /** A rock's outline: these corners, worn down. In dp from its middle. */
    private fun worn(at: Offset, u: Float, size: Float, vararg xy: Float) = Path().apply {
        val p = List(xy.size / 2) { (at + Offset(xy[it * 2], xy[it * 2 + 1]) * size) * u }
        p.forEachIndexed { i, v ->
            val a = p[(i + p.size - 1) % p.size]; val b = p[(i + 1) % p.size]
            val s = v + (a - v) * 0.2f; val e = v + (b - v) * 0.2f
            if (i == 0) moveTo(s.x, s.y) else lineTo(s.x, s.y)
            quadraticTo(v.x, v.y, e.x, e.y)
        }
        close()
    }

    fun DrawScope.garden(ink: Ink, u: Float) {
        val t = tones(ink); val clear = BlendMode.Clear
        val fall = Offset(4.5f, 5.5f) // which way shade falls, and how far
        val wide = Stroke(WIDE * u)
        // Whole pixels, so that two pieces meet on a row of their own and not on half of each.
        val cut = Math.round(LockPlan.disc.y * u).toFloat()
        fun ring(c: Offset, r: Float) = drawCircle(t.line, r * u, c * u, style = Stroke(4.2f * u))

        /** One piece of the stroke on its side of the cut: a rim and a fall of shade, the ridge, then its furrows. */
        fun piece(above: Boolean, line: (Float) -> Path) {
            val top = if (above) -60f * u else cut; val bottom = if (above) cut else 1100f * u
            clipRect(-60f * u, top, 480f * u, bottom) {
                drawPath(line(0f), t.shade, style = Stroke((WIDE + 3.2f) * u))
                translate(fall.x * u, fall.y * u) { drawPath(line(0f), t.shade, style = wide) }
                drawPath(line(0f), Color.Black, style = wide, blendMode = clear)
                for (n in 0 until TEETH) drawPath(line((n - (TEETH - 1) / 2f) * GAP), t.line, style = Stroke(4.2f * u))
            }
        }

        // On a sheet of its own, so that wiping a pass clean leaves the ground's grain.
        drawIntoCanvas { it.saveLayer(Rect(Offset(-60f, -60f) * u, Size(560f * u, 1100f * u)), Paint()) }
        var y = LockPlan.disc.y - 92 * GAP - GAP / 2
        while (y < 1010f) { drawLine(t.line, Offset(-40f, y) * u, Offset(470f, y) * u, 2.6f * u); y += GAP }
        piece(true) { down(it, u) }
        piece(false) { under(it, u) }
        piece(true) { over(it, u) }
        piece(true) { out(it, u) }

        fun round(c: Offset, first: Float, n: Int) { drawCircle(Color.Black, (first + (n - 0.35f) * GAP) * u, c * u, blendMode = clear); for (i in 0 until n) ring(c, first + i * GAP) }
        for ((at, r) in islands) round(at, r, 1)
        drawIntoCanvas { it.restore() }

        bed(ink, u); rocks(ink, u)
    }

    private val big = Offset(213.3f, 486f); private val low = Offset(371f, 712f); private val third = Offset(86f, 862f)
    /** What the rake keeps off: the three rocks and the phone's button, each with its ring. */
    private val islands = listOf(big to 43f, low to 29f, LockPlan.wallet to 36f, third to 33f)

    /** The label is a bed of moss; the phone's disc covers its middle. */
    fun DrawScope.bed(ink: Ink, u: Float) {
        val t = tones(ink)
        drawCircle(t.shade, 58f * u, (LockPlan.disc + Offset(4.5f, 5.5f)) * u)
        drawCircle(t.moss, 58f * u, LockPlan.disc * u)
    }

    fun DrawScope.rocks(ink: Ink, u: Float) { rock(0, big, 1f, ink, u); rock(1, low, 0.66f, ink, u); rock(2, third, 0.8f, ink, u) }

    /** Three rocks, by their corners: the body, the line between its lit side and its dark one, and the moss at its foot. */
    private val shapes = listOf(
        listOf(floatArrayOf(-8f, -30f, 12f, -27f, 23f, -7f, 20f, 17f, 3f, 27f, -17f, 22f, -23f, -4f),
            floatArrayOf(12f, -40f, 7f, -10f, 11f, 6f, -4f, 13f, -30f, 24f, -10f, 50f, 50f, 40f, 50f, -30f), floatArrayOf(-24f, 0f, -29f, 14f, -23f, 28f, -8f, 32f, 6f, 29f, 0f, 10f)),
        listOf(floatArrayOf(-20f, -9f, -2f, -22f, 20f, -14f, 27f, 6f, 12f, 19f, -14f, 18f, -26f, 5f),
            floatArrayOf(28f, -30f, 9f, -5f, -4f, 5f, -40f, 9f, -20f, 40f, 40f, 40f, 40f, -10f), floatArrayOf(6f, 14f, 24f, 8f, 31f, 15f, 24f, 25f, 6f, 26f, -6f, 20f)),
        listOf(floatArrayOf(-27f, 5f, -13f, -13f, 9f, -17f, 27f, -3f, 23f, 13f, -4f, 17f, -20f, 14f),
            floatArrayOf(10f, -30f, 3f, -6f, -2f, 6f, -8f, 40f, 40f, 40f, 40f, -30f), floatArrayOf(-30f, 8f, -24f, 16f, -8f, 21f, 6f, 20f, -4f, 12f, -14f, 9f)))

    /** A rock: its shadow on the sand, moss at its foot, a lit face and a dark one. */
    fun DrawScope.rock(kind: Int, at: Offset, size: Float, ink: Ink, u: Float) {
        val t = tones(ink); val (body, side, moss) = shapes[kind]
        drawPath(worn(at + Offset(7f, 8f) * size, u, size, *body), t.shade)
        drawPath(worn(at, u, size, *moss), t.moss)
        val b = worn(at, u, size, *body); drawPath(b, t.rock)
        clipPath(b) { drawPath(Path().apply { val p = side.toList().chunked(2).map { (at + Offset(it[0], it[1]) * size) * u }; moveTo(p[0].x, p[0].y); p.drop(1).forEach { lineTo(it.x, it.y) }; close() }, t.dark) }
    }
}
