package net.jkos.launcher

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import java.util.stream.IntStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The record as a black hole, the gas round it drawn as a few flat stripes, each one orbit.
 *
 * The disc is one flat sheet. What bends is the light: each pixel's ray is followed back through the
 * space round the hole (Schwarzschild: u'' = 1.5u² - u, u = 1/r, lengths in the hole's own radius),
 * and wherever it meets the sheet, that is what is seen there. So the far side stands up over the
 * top, its underside shows below, and both run into the near side without a join.
 */
internal object LockHole {
    private const val SIZE = 26f // dp in one radius of the hole
    private const val IN = 3f // the last orbit that holds
    private const val OUT = 7.1f
    private val tilt = Math.toRadians(80.0).toFloat()
    private val roll = Math.toRadians(-11.0).toFloat()
    /** The disc as it lies on the sky before its light is bent, in dp: half its length, half its breadth, and which way its length runs. */
    val long = OUT * SIZE; val short = long * cos(tilt); val lie = Offset(cos(roll), sin(roll))

    private const val STRIPES = 5
    private val SIDES = listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)
    private const val FINE = 10 // samples across an edge pixel, each way

    private const val NB = 1400
    private const val NP = 900
    private const val FAR = 14f
    private const val EDGE = 2.598076f // rays that pass nearer than this fall in
    private const val STEP = (3 * PI / NP).toFloat()

    /** Rays by how far off they were aimed, closest together near [EDGE], where they wind round. */
    private fun aim(i: Int): Float { val t = i * 2f / (NB - 1) - 1f; return if (t < 0) EDGE * (1 - t * t) else EDGE + (FAR - EDGE) * t * t }
    private fun ray(b: Float) = ((if (b < EDGE) -sqrt((EDGE - b) / EDGE) else sqrt((b - EDGE) / (FAR - EDGE))) + 1f) / 2f * (NB - 1)

    /** 1/r along each ray, by the angle gone round; 0 once it has fallen in or left. */
    private val rays: Array<FloatArray> by lazy {
        Array(NB) { i ->
            val out = FloatArray(NP + 1); var u = 0.0; var v = 1.0 / maxOf(aim(i), 0.02f); val h = STEP.toDouble()
            fun f(x: Double) = 1.5 * x * x - x
            for (k in 1..NP) {
                val l1 = f(u); val k2 = v + h / 2 * l1; val l2 = f(u + h / 2 * v); val k3 = v + h / 2 * l2; val l3 = f(u + h / 2 * k2); val k4 = v + h * l3; val l4 = f(u + h * k3)
                u += h / 6 * (v + 2 * k2 + 2 * k3 + k4); v += h / 6 * (l1 + 2 * l2 + 2 * l3 + l4)
                if (u >= 1 || u <= 0) break
                out[k] = u.toFloat()
            }
            out
        }
    }

    /**
     * What is seen in one direction: a stripe's number, -1 for the gap between two, -2 for no disc at all.
     * [way], if given, gets how far round its orbit that gas is, in radians, and where across its stripe: -1 inside, 1 outside.
     */
    private fun look(x: Float, y: Float, way: FloatArray? = null): Int {
        val b = maxOf(hypot(x, y), 1e-4f); if (b > FAR - 0.1f) return -2
        val sa = y / b; val ca = x / b; val ci = cos(tilt); val si = sin(tilt)
        val first = atan2(ci, -sa * si); val fi = ray(b).coerceIn(0f, NB - 1.001f); val i = fi.toInt(); val p = fi - i; val t = rays
        // The near side, then the far side's underneath. Later turns are all in the thin ring round the dark.
        for (k in 0..1) {
            // Up beside the dark the underside is thinner than a hair: the ring stands for it there.
            if (k == 1 && y > -0.3f) continue
            val fj = (first + k * PI.toFloat()) / STEP; if (fj < 0f || fj >= NP - 1) continue
            val j = fj.toInt(); val q = fj - j
            val a0 = t[i][j]; val a1 = t[i + 1][j]; val b0 = t[i][j + 1]; val b1 = t[i + 1][j + 1]
            if (a0 <= 0f || a1 <= 0f || b0 <= 0f || b1 <= 0f) continue
            val r = 1f / ((a0 + (a1 - a0) * p) * (1 - q) + (b0 + (b1 - b0) * p) * q)
            if (r <= IN || r >= OUT) continue
            val s = (r - IN) / (OUT - IN) * STRIPES; val n = s.toInt()
            // The side coming towards us is the brighter: its lines are full, and thin out as they turn away.
            // The gas goes the way a record does, so that is the right.
            val speed = -sqrt(0.5f / r) * b / r * ca * si
            if (way != null) { val o = first + k * PI.toFloat(); way[0] = atan2(sin(o) * sa * ci - cos(o) * si, sin(o) * ca) }
            val full = (0.62f - 0.75f * speed).coerceIn(0.34f, 0.86f); val off = (s - n - 0.5f) * 2 / full
            if (way != null) way[1] = off
            return if (abs(off) < 1f) n else -1
        }
        return -2
    }

    /** Each stripe's speed round the hole beside the innermost one's: r to the -3/2, as Kepler has it. */
    val speeds = FloatArray(STRIPES) { ((IN + (OUT - IN) * (0.5f / STRIPES)) / (IN + (OUT - IN) * ((it + 0.5f) / STRIPES))).pow(1.5f) }
    /** The rows of the screen the disc is within, in dp. */
    val top = LockPlan.disc.y - (OUT + 1.2f) * SIZE; val low = LockPlan.disc.y + (OUT + 1.2f) * SIZE

    /**
     * The disc alone, in flat stripes, hottest inside; see-through where there's nothing. [orbit], if given,
     * gets for each pixel which gas is seen there: how far round its orbit in red and green (of 65535), and in blue
     * its stripe's number times 51 plus how much of the pixel it fills (of 50). 0 blue is no gas. [across] gets where across
     * its stripe that is in red (0 inside, 255 outside), and in green how much of the stripe's half one pixel spans there.
     */
    fun disc(w: Int, h: Int, zoom: Float, ink: Ink, orbit: IntArray? = null, across: IntArray? = null): IntArray {
        val f = Field(w, h, zoom); val px = IntArray(f.w * f.h); rays
        val hues = when {
            ink.deck && ink.dark -> listOf(0xFFFFF0CB, 0xFFFFC648, 0xFFFF8126, 0xFFE03A2E, 0xFF86265A)
            ink.dark -> listOf(0xFFF1E0B9, 0xFFDDA945, 0xFFCB7033, 0xFFA8412F, 0xFF6B3047)
            // On paper it is printed, not lit: straw and clay by the hole, then rose, mauve and lilac.
            ink.deck -> listOf(0xFFA98243, 0xFFA06840, 0xFF985952, 0xFF8B5A74, 0xFF7A5A92)
            else -> listOf(0xFFCB9C5C, 0xFFC4805A, 0xFFBB6F6A, 0xFFAA708F, 0xFF9070AA)
        }.map { Color(it).light() } + ink.paper.light()
        val c = cos(roll); val s = sin(roll);
        f.rows { j ->
            if (f.y(j.toFloat()) !in top..low) return@rows
            val way = FloatArray(2); val near = FloatArray(2)
            for (i in 0 until f.w) {
                fun note(n: Int, fills: Float) {
                    val a = ((way[0] / (2 * PI.toFloat()) + 1f) % 1f * 65535f).toInt().coerceIn(0, 65535)
                    orbit!![j * f.w + i] = (255 shl 24) or (a shl 8) or (n * 51 + (fills * 50f).toInt().coerceIn(0, 50))
                    if (across == null) return
                    // A pixel on, whichever way changes more; the next stripe over says nothing about this one.
                    val v = way[1]; var d = 0f
                    for ((dx, dy) in SIDES) { val x = (f.x(i + 0.5f + dx) - LockPlan.disc.x) / SIZE; val y = -(f.y(j + 0.5f + dy) - LockPlan.disc.y) / SIZE; if (look(x * c - y * s, x * s + y * c, near) == n) d = maxOf(d, abs(near[1] - v)) }
                    across[j * f.w + i] = (255 shl 24) or (((v.coerceIn(-1f, 1f) + 1f) * 127.5f).toInt() shl 16) or ((if (d == 0f) 1f else d.coerceAtMost(1f)) * 255f).toInt().shl(8)
                }
                fun at(dx: Float, dy: Float): Int {
                    val x = (f.x(i + dx) - LockPlan.disc.x) / SIZE; val y = -(f.y(j + dy) - LockPlan.disc.y) / SIZE
                    return look(x * c - y * s, x * s + y * c, if (orbit != null) way else null)
                }
                // Most pixels are one flat colour. An edge is sampled closely, a little past the pixel, the
                // middle counting most, and mixed as light is: that is what keeps a bend from stepping.
                val mid = at(0.5f, 0.5f)
                if (at(-0.5f, -0.5f) == mid && at(1.5f, -0.5f) == mid && at(-0.5f, 1.5f) == mid && at(1.5f, 1.5f) == mid) {
                    if (mid != -2) { val h = hues[if (mid < 0) STRIPES else mid]; px[j * f.w + i] = argb(1f, sqrt(h[0]), sqrt(h[1]), sqrt(h[2])) }
                    if (orbit != null && mid >= 0) { at(0.5f, 0.5f); note(mid, 1f) }
                    continue
                }
                var r = 0f; var g = 0f; var b = 0f; var hit = 0f; var all = 0f; var gas = 0f; var last = -1; var there = 0f; var where = 0f
                for (m in 0 until FINE) for (n in 0 until FINE) {
                    val dx = (n + 0.5f) / FINE * 2 - 1; val dy = (m + 0.5f) / FINE * 2 - 1; val w = (1 - abs(dx)) * (1 - abs(dy)); all += w
                    val on = at(0.5f + dx, 0.5f + dy); if (on == -2) continue
                    if (on >= 0) { gas += w; last = on; there = way[0]; where = way[1] }
                    val h = hues[if (on < 0) STRIPES else on]; r += w * h[0]; g += w * h[1]; b += w * h[2]; hit += w
                }
                if (hit > 0) px[j * f.w + i] = argb(hit / all, sqrt(r / hit), sqrt(g / hit), sqrt(b / hit))
                if (orbit != null && gas > 0) { way[0] = there; way[1] = where; note(last, gas / hit) }
            }
        }
        return px
    }

    /** The dark, over the stars: the record, its last grooves, and the ring of light at its edge. */
    fun DrawScope.shadow(ink: Ink, u: Float) {
        val c = LockPlan.disc
        val dark = when { ink.dark -> Color.Black; ink.deck -> ink.ink; else -> Color(0xFF1D1712) }
        val r = EDGE * SIZE
        drawCircle(dark, r * u, c * u)
        for (g in 1..4) drawCircle(Color.White.copy(alpha = 0.13f), (r - g * 6f) * u, c * u, style = Stroke(0.9f * u))
        // Light that went right round before it got away.
        drawCircle(if (ink.dark) Color(0xFFFFF0CB) else dark, (r + 1f) * u, c * u, style = Stroke(1.3f * u))
    }
}

/** A picture worked out pixel by pixel, in dp. */
private class Field(val w: Int, val h: Int, zoom: Float) {
    /** Px in a dp of the picture, which is drawn 1/zoom smaller about the middle of the screen. */
    val scale = w / LockPlan.WIDE / zoom
    fun x(i: Float) = (i - w / 2f) / scale + LockPlan.WIDE / 2f
    fun y(j: Float) = (j - h / 2f) / scale + h / 2f * LockPlan.WIDE / w
    inline fun rows(crossinline row: (Int) -> Unit) = IntStream.range(0, h).parallel().forEach { row(it) }
}

private fun argb(a: Float, r: Float, g: Float, b: Float): Int {
    fun c(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (c(a) shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
}

/** As amounts of light, near enough: the square of the coded value. */
private fun Color.light() = floatArrayOf(red * red, green * green, blue * blue)
