package net.jkos.launcher

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * How a glyph is made, by styling.
 *
 * Journal: a matte vinyl pin resting on the card. Each colour is a slightly raised pad between
 * sunk lines, the edge has a little thickness, and a short shadow lies under it. Nothing glows.
 *
 * Deck: an inlay, set a little into the panel: a screen's bright colours on black, quiet inks on
 * moss. The panel's edge shades its top and catches light along its foot.
 */

/** '#' is the line, '+' [a]'s colour, '*' [b]'s, 'w' and any hole pale, a pigment's letter itself. */
@Composable
fun Glyph(rows: List<String>, size: Dp, a: Pigment, b: Pigment = a, modifier: Modifier = Modifier) {
    val ink = LocalInk.current
    Spacer(modifier.size(size).drawWithCache { if (ink.deck) inlaid(rows, a, b, ink) else pinned(rows, a, b, ink.dark) })
}

private object Vinyl {
    val bone = Color(0xFFDDD0B2)
    val cream = Color(0xFFF3EAD5)
    /** Lines of a glyph in many colours: no one colour's. */
    val plainInk = Oklch.color(0.27f, 0.012f, 75f)
    val plainLine = Oklch.color(0.40f, 0.014f, 80f)
    private val pads = Pigment.entries.map { Oklch.color(0.655f, 0.092f, it.hue) }
    private val lines = Pigment.entries.map { Oklch.color(0.385f, 0.055f, it.hue) }
    private val inks = Pigment.entries.map { Oklch.color(0.27f, 0.035f, it.hue) }
    fun ink(p: Pigment) = inks[p.ordinal]
    fun pad(p: Pigment) = pads[p.ordinal]
    /** Lines on dark card: lighter, or they sink into it. */
    fun line(p: Pigment) = lines[p.ordinal]
}

private class Cells(val rows: List<String>) {
    val h = rows.size; val w = rows.maxOf { it.length }
    fun at(x: Int, y: Int) = rows.getOrNull(y)?.getOrNull(x) ?: '.'
    private fun blank(c: Char) = c != '#' && c != '+' && c != '*' && c != 'w' && Pigment.of(c) == null
    /** Blank cells the outside can reach: the rest are holes in the glyph, and part of the pin. */
    private val outside = Array(h + 2) { BooleanArray(w + 2) }.also { o ->
        val q = ArrayDeque(listOf(0 to 0)); o[0][0] = true
        while (q.isNotEmpty()) {
            val (x, y) = q.removeFirst()
            for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                val nx = x + dx; val ny = y + dy
                if (nx in 0..w + 1 && ny in 0..h + 1 && !o[ny][nx] && blank(at(nx - 1, ny - 1))) { o[ny][nx] = true; q += nx to ny }
            }
        }
    }
    fun solid(x: Int, y: Int) = x in -1..w && y in -1..h && !outside[y + 1][x + 1]
    /** Pale parts: a hole, or a cell drawn white ('w'). */
    fun pale(x: Int, y: Int) = solid(x, y) && (at(x, y) == 'w' || blank(at(x, y)))
}

/** Three colours or more (Chrome, Google): its lines take none of them. */
private fun manyColoured(rows: List<String>) = rows.flatMap { it.toList() }.mapNotNull(Pigment::of).distinct().size >= 3

/** The glyph in whole-pixel cells, centred. */
private class Fitted(val g: Cells, w: Float, h: Float) {
    val cell = floor(min(w, h) / max(g.w, g.h)).coerceAtLeast(1f)
    private val ox = ((w - cell * g.w) / 2).roundToInt().toFloat()
    private val oy = ((h - cell * g.h) / 2).roundToInt().toFloat()
    /** A cell, or the part of its height from [t] to [b]. */
    fun box(x: Int, y: Int, t: Float = 0f, b: Float = 1f) = Rect(ox + x * cell, oy + (y + t) * cell, ox + (x + 1) * cell, oy + (y + b) * cell)
    inline fun each(f: (Int, Int) -> Unit) { for (y in 0 until g.h) for (x in 0 until g.w) if (g.solid(x, y)) f(x, y) }
    /** What a cell is made of, pale cells all being 'w'. */
    fun kind(x: Int, y: Int) = if (g.pale(x, y)) 'w' else g.at(x, y)
}

private fun CacheDrawScope.pinned(rows: List<String>, a: Pigment, b: Pigment, dark: Boolean): DrawResult {
    val f = Fitted(Cells(rows), size.width, size.height)
    val plain = manyColoured(rows)
    val edge = if (plain) Vinyl.plainInk else Vinyl.ink(a)
    val line = if (!dark) edge else if (plain) Vinyl.plainLine else Vinyl.line(a)
    val body = Path(); val lit = Path(); val sunk = Path()
    val colors = LinkedHashMap<Color, Path>()
    f.each { x, y ->
        body.addRect(f.box(x, y))
        val k = f.kind(x, y)
        val c = when (k) {
            '#' -> line
            'w' -> if (dark) Vinyl.bone else Vinyl.cream
            '*' -> Vinyl.pad(b)
            else -> Vinyl.pad(Pigment.of(k) ?: a)
        }
        colors.getOrPut(c) { Path() }.addRect(f.box(x, y))
        // Each pad is raised: light along its top edge, shade along its foot.
        if (k != '#') {
            if (f.kind(x, y - 1) != k) lit.addRect(f.box(x, y, 0f, 0.24f))
            if (f.kind(x, y + 1) != k) sunk.addRect(f.box(x, y, 0.76f, 1f))
        }
    }
    val thick = max(f.cell * 0.45f, 1f)
    val matte = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.09f), Color.Transparent, Color.Black.copy(alpha = 0.12f)))
    val shadow = if (dark) Color.Black.copy(alpha = 0.13f) else Color(0xFF3A2814).copy(alpha = 0.085f)
    return onDrawBehind {
        for (i in 1..4) translate(0f, thick * (1f + i * 0.55f)) { drawPath(body, shadow) }
        translate(0f, thick) { drawPath(body, edge) }
        colors.forEach { (c, p) -> drawPath(p, c) }
        drawPath(lit, Color.White.copy(alpha = 0.20f))
        drawPath(sunk, Color.Black.copy(alpha = 0.16f))
        drawPath(body, matte)
    }
}

private fun CacheDrawScope.inlaid(rows: List<String>, a: Pigment, b: Pigment, ink: Ink): DrawResult {
    val f = Fitted(Cells(rows), size.width, size.height)
    val line = if (ink.dark && manyColoured(rows)) Color(0xFF4B5046) else ink.line(a)
    val shade = Path(); val lip = Path()
    val colors = LinkedHashMap<Color, Path>()
    val pale = if (ink.dark) Color(0xFFF2FFF4) else Color(0xFFCBD4B3)
    f.each { x, y ->
        val c = when (val k = f.kind(x, y)) {
            '#' -> line
            'w' -> pale
            '*' -> ink.fill(b)
            else -> ink.fill(Pigment.of(k) ?: a)
        }
        colors.getOrPut(c) { Path() }.addRect(f.box(x, y))
        if (!f.g.solid(x, y - 1)) shade.addRect(f.box(x, y, 0f, 0.5f))
        if (!f.g.solid(x, y + 1)) lip.addRect(f.box(x, y, 1f, 1.35f))
    }
    return onDrawBehind {
        drawPath(lip, Color.White.copy(alpha = if (ink.dark) 0.20f else 0.38f))
        colors.forEach { (c, p) -> drawPath(p, c) }
        drawPath(shade, Color.Black.copy(alpha = if (ink.dark) 0.42f else 0.30f))
    }
}
