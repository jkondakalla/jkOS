package net.jkos.launcher

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The sky behind the black hole, and a real one: the record stands where M87 does, whose hole was the
 * first to be photographed, and round it are the galaxies of the Virgo cluster and the stars seen among them.
 * Places, sizes, slants, kinds and colours are catalogue values from NASA's HEASARC: the galaxies from the RC3,
 * the UGC and the PGC (the RC3 first where one galaxy is in several), the stars from Tycho-2 down to
 * V 12.9 and from Hipparcos. Where a galaxy's slant is not known it is drawn round, never turned at random.
 * No object is invented; the Tycho-2 and PGC catalogues are not complete at their faint ends, so the
 * faintest are a sample, not a census.
 *
 * Three liberties: the galaxies are drawn [GROWN] times their size; the large ones, and most of all those near
 * the hole, have colours far stronger than their own ([hues]); and all of it is drawn as if far behind a hole near by,
 * so that its light is bent: pushed out from the hole, and drawn out round it.
 */
internal object LockSky {
    private const val DEGREE = 98f // dp
    private const val GROWN = 2.4f
    // What bends the light, as the square of the dp at which it alone would make a ring of what is right behind it.
    const val HOLE = 4600f
    const val DISC = 9000f // a real disc weighs next to nothing beside its hole: this one is given weight, to be seen
    const val ASIDE = 11f // dp; a hole that spins bends light as if it stood a little to the side its gas goes away on
    private const val TURN = (PI / 4).toFloat() // the sky is turned to bring the cluster's heart into the open

    private class Galaxy(val e: Float, val n: Float, val size: Float, val round: Float, val lie: Float, val stage: Int, val bar: Boolean)
    private class Star(val e: Float, val n: Float, val mag: Float, val hue: Float)

    /** Where a place on the sky, in degrees east and north of the hole, is seen once its light is bent. */
    private fun seen(e: Float, n: Float): Offset {
        val x = -e * DEGREE; val y = n * DEGREE; val c = cos(TURN); val s = sin(TURN)
        return LockPlan.disc + shown(Offset(x * c - y * s, -(x * s + y * c)))
    }

    /**
     * Where the light seen at [t] comes from, both from the hole. Two things have bent it: the hole, a point, and
     * the disc, a flat ellipse of even weight, which draws light to its whole length and not to its middle. Outside
     * it that is 2m / (z + sqrt(z² - f²)), z the place as a complex number; inside, it grows evenly from the middle.
     */
    fun source(t: Offset): Offset {
        val l = LockHole.lie; val a = LockHole.long; val b = LockHole.short
        val x = t.x * l.x + t.y * l.y; val y = t.y * l.x - t.x * l.y
        val hx = x + ASIDE; val h = HOLE / maxOf(hx * hx + y * y, 1f)
        var dx: Float; var dy: Float
        if ((x / a) * (x / a) + (y / b) * (y / b) < 1f) { val k = 2 * DISC / (a + b); dx = k * x / a; dy = k * y / b }
        else {
            val p = x * x - y * y - (a * a - b * b); val q = 2 * x * y; val m = hypot(p, q)
            val re = sqrt(maxOf((m + p) / 2, 0f)) * (if (x < 0) -1 else 1); val im = sqrt(maxOf((m - p) / 2, 0f)) * (if (y < 0) -1 else 1)
            val sx = x + re; val sy = y + im; val k = 2 * DISC / (sx * sx + sy * sy); dx = k * sx; dy = k * sy
        }
        val u = x - h * hx - dx; val v = y - h * y - dy
        return Offset(u * l.x - v * l.y, u * l.y + v * l.x)
    }

    /** The other way about: where what is at [s] is seen, on its own side of the hole. There is no formula, so it is closed in on. */
    fun shown(s: Offset): Offset {
        val r = maxOf(s.getDistance(), 0.01f)
        var t = s * ((r + sqrt(r * r + 4 * (HOLE + DISC))) / 2 / r)
        repeat(24) {
            val o = source(t); val ex = source(t + Offset(0.5f, 0f)) - o; val ey = source(t + Offset(0f, 0.5f)) - o; val e = s - o
            if (e.getDistance() < 0.02f) return t
            val det = ex.x * ey.y - ex.y * ey.x; if (kotlin.math.abs(det) < 1e-4f) return t
            var by = Offset((e.x * ey.y - e.y * ey.x) / det, (ex.x * e.y - ex.y * e.x) / det) * 0.5f
            if (by.getDistance() > 12f) by *= 12f / by.getDistance()
            t += by
        }
        return t
    }

    /** The same place with its light not bent: what [LiveHole] bends anew for each frame. */
    private fun plain(e: Float, n: Float): Offset {
        val x = -e * DEGREE; val y = n * DEGREE; val c = cos(TURN); val s = sin(TURN)
        return LockPlan.disc + Offset(x * c - y * s, -(x * s + y * c))
    }

    /**
     * What galaxies are coloured with, so that the eye can follow them as their light is bent: each runs from one
     * into another across its length. Three warm pairs for the old kinds, then three cool for spirals and
     * irregulars. On paper they are inks, deep enough to show.
     */
    private val hues = listOf(0xFFFFC04D to 0xFFFF6FA0, 0xFFFF8357 to 0xFFB985FF, 0xFFFF78A8 to 0xFFFFB04D, 0xFF5C9DFF to 0xFFC07BFF, 0xFF45DDC8 to 0xFF5C8DFF, 0xFFB185FF to 0xFFFF78B0).map { Color(it.first) to Color(it.second) }
    private val inks = listOf(0xFFB06A08 to 0xFFB02F5E, 0xFFB4431F to 0xFF7040A8, 0xFFA82F62 to 0xFFB56A10, 0xFF2459A8 to 0xFF7A3FA6, 0xFF0F756C to 0xFF2C55A8, 0xFF6A3FA6 to 0xFFB03468).map { Color(it.first) to Color(it.second) }
    /** If the [i]th is coloured: nearly every large one and few of the specks, and all of them more often near the hole. All in colour would be confetti. */
    private fun treat(i: Int, far: Float, r: Float): Boolean {
        val near = exp(-(far / 170f) * (far / 170f))
        return Random(i * 7919 + 17).nextFloat() < when { r > 5f -> 0.6f + 0.4f * near; r > 1.3f -> 0.12f + 0.55f * near; else -> 0.01f + 0.09f * near }
    }

    /** [bent] false draws it as it would be with no hole in front. Only what has its middle where [only] says is drawn. */
    fun DrawScope.sky(ink: Ink, u: Float, bent: Boolean = true, only: (Offset) -> Boolean = { true }) {
        fun put(e: Float, n: Float) = if (bent) seen(e, n) else plain(e, n)
        val white = if (ink.dark) Color(0xFFF7F4EC) else ink.ink
        for (s in stars) {
            val p = put(s.e, s.n); if (!only(p)) continue
            // On paper the faintest third is left out: all of them read as dirt, not as sky. The faint ones are drawn finer.
            if (!ink.dark && s.mag > 11.6f) continue
            // Each star's own colour, from blue-white to orange; on paper they are all ink.
            val tint = if (!ink.dark) white else if (s.hue < 0.4f) lerp(Color(0xFFB9CEFF), white, ((s.hue + 0.1f) / 0.5f).coerceIn(0f, 1f)) else lerp(white, Color(0xFFFFB877), ((s.hue - 0.4f) / 1.1f).coerceIn(0f, 1f))
            val r = (0.28f + 1.5f * 10f.pow(-0.15f * (s.mag - 5f))) * (if (s.mag > 9.5f) 0.8f else 1f); val lit = 10f.pow(-0.10f * (s.mag - 6f)).coerceIn(if (ink.dark) 0.3f else 0.22f, 1f)
            if (s.mag < 7f) for (k in 1..5) drawCircle(tint.copy(alpha = 0.035f), r * (1f + k * 0.45f) * u, p * u)
            drawCircle(tint.copy(alpha = lit), r * u, p * u)
        }
        val pale = if (ink.dark) Color(0xFFFFE4BC) else ink.ink; val blue = if (ink.dark) Color(0xFFAFC2EC) else ink.muted
        // On paper the smallest galaxies are left out and the rest drawn lighter, or they would be dirt.
        val least = if (ink.dark) 0f else 0.5f; val weight = if (ink.dark) 1f else 0.7f
        galaxies.forEachIndexed { i, g ->
            if (g.size < least || !only(put(g.e, g.n))) return@forEachIndexed
            val half = g.size / 120f * GROWN // degrees
            val r = half * DEGREE
            val at = seen(g.e, g.n)
            // The sky runs on behind the words, or they would stand in empty boxes. Only what is big enough to be taken for a letter keeps off them.
            if (r > 5f && !LockPlan.free(at, r * 0.4f)) return@forEachIndexed
            val rnd = Random(i + 1); fun bell() = (rnd.nextFloat() + rnd.nextFloat() + rnd.nextFloat()) / 1.5f - 1f
            val le = sin(g.lie); val ln = cos(g.lie)
            /** A place in the galaxy: [a] along it, [b] across. */
            fun dot(a: Float, b: Float, col: Color, size: Float) {
                val e = g.e + (a * le + b * ln) * half; val n = g.n + (a * ln - b * le) * half
                drawCircle(col.copy(alpha = col.alpha * weight), size * u, put(e, n) * u)
            }
            val treat = treat(i, (plain(g.e, g.n) - LockPlan.disc).getDistance(), r)
            val (one, other) = if (treat) (if (ink.dark) hues else inks)[i % 3 + if (g.stage > 0) 3 else 0] else if (g.stage > 0) blue to blue else pale to pale
            /** Its colour at a place in it. The heart keeps its own light. */
            fun hue(a: Float, b: Float): Color { val t = ((a + b * 0.7f) * 0.75f + 0.5f).coerceIn(0f, 1f); return lerp(one, other, t * t * (3 - 2 * t)) }
            fun lit(a: Float, b: Float, t: Float) = lerp(pale, hue(a, b), t.coerceAtMost(1f))
            val tint = one; val warm = if (treat && r < 1.3f) one else pale
            // Under its stars a coloured one has a soft glow, the colours blurred into one another. Of dots, so that it bends as they do.
            if (treat && r >= 1.3f) {
                val haze = Random(-i - 1); fun off() = (haze.nextFloat() + haze.nextFloat() + haze.nextFloat()) / 1.5f - 1f
                repeat(if (r > 5f) 110 else 40) { val a = off() * 0.85f; val b = off() * 0.85f; dot(a, b * g.round.coerceAtLeast(0.22f), hue(a, b).copy(alpha = if (ink.dark) 0.055f else 0.045f), maxOf(r * 0.2f * g.round.coerceAtLeast(0.4f), 0.5f)) }
            }
            if (r < 1.3f) {
                // Too small to show a shape but for its slant: a core, and a smear along its long side, longer the flatter it is.
                val core = maxOf(0.3f, r * 0.55f)
                dot(0f, 0f, tint.copy(alpha = 0.55f), core * 1.5f)
                dot(0f, 0f, warm.copy(alpha = 0.9f), core)
                if (g.round < 0.75f) for (k in 1..2) { dot(k * 0.5f, 0f, tint.copy(alpha = 0.5f), core * g.round.coerceAtLeast(0.5f)); dot(-k * 0.5f, 0f, tint.copy(alpha = 0.5f), core * g.round.coerceAtLeast(0.5f)) }
                return@forEachIndexed
            }
            val many = (7f * r.pow(1.75f)).toInt().coerceIn(10, 1100); val fine = if (r > 5f) 0.42f else 0.36f
            if (g.stage > 0 && g.stage < 9 && r > 5f) {
                // A spiral: two arms, tighter the earlier its kind, seen at its own slant. A barred one starts them from the ends of a bar.
                val wind = 5.4f - 0.35f * g.stage.coerceAtMost(8); val hand = if (i % 2 == 0) 1 else -1; val start = if (g.bar) 0.34f else 0f
                repeat(many) { k ->
                    val t = start + (1f - start) * rnd.nextFloat().pow(0.7f); val a = (k % 2) * PI.toFloat() + hand * wind * (t - start).pow(0.65f) + bell() * (if (rnd.nextInt(4) == 0) 3f else 1.25f - 0.6f * t)
                    val x = cos(a) * t; val y = sin(a) * t
                    dot(x, y * g.round.coerceAtLeast(0.14f), lit(x, y, t * if (treat) 2f else 1.3f).copy(alpha = 0.85f - 0.6f * t), fine)
                }
                if (g.bar) repeat(many / 5) { dot(bell() * 0.38f, bell() * 0.07f * maxOf(g.round, 0.5f), warm.copy(alpha = 0.7f), fine) }
                repeat(many / 6) { dot(bell() * 0.16f, bell() * 0.16f * maxOf(g.round, 0.45f), warm.copy(alpha = 0.6f), fine) }
            } else if (g.stage >= 9) {
                // An irregular: no centre, a few lumps of stars.
                val lumps = List(4) { Offset(bell() * 0.5f, bell() * 0.5f) }
                repeat(many) {
                    val c = lumps[rnd.nextInt(lumps.size)]; val t = rnd.nextFloat()
                    val x = c.x + bell() * 0.4f; val y = c.y + bell() * 0.4f
                    dot(x, y * g.round.coerceAtLeast(0.3f), hue(x, y).copy(alpha = 0.8f - 0.4f * t), fine)
                }
            } else repeat(many) {
                // An elliptical or a lens: no arms, only a glow that thins out from its heart. So is a spiral too small to show any.
                val t = rnd.nextFloat().pow(if (g.stage < -3) 1.9f else 1.6f); val a = rnd.nextFloat() * 2 * PI.toFloat()
                val x = cos(a) * t; val y = sin(a) * t
                dot(x, y * g.round.coerceAtLeast(0.2f), lit(x, y, t * if (treat) 2.6f else 1.3f).copy(alpha = 0.85f - 0.6f * t), fine)
            }
        }
    }

    /** Fixed-width records, six bits to a letter: each field's [bits] from the first, in the number of letters left over. */
    private fun unpack(s: String, letters: Int, vararg bits: Int): List<IntArray> {
        val pad = letters * 6 - bits.sum()
        return (0 until s.length / letters).map { k ->
            var v = 0L; for (c in s.substring(k * letters, (k + 1) * letters)) v = v * 64 + ALPHABET.indexOf(c)
            v = v shr pad
            IntArray(bits.size).also { for (j in bits.indices.reversed()) { it[j] = (v and ((1L shl bits[j]) - 1)).toInt(); v = v shr bits[j] } }
        }
    }
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val EAST0 = -6.3f; private const val NORTH0 = -3.2f; private const val STEP = 0.005f // degrees: place = 0 at the first, then in steps

    /**
     * 2192 galaxies (the picture shows those that land on the screen and are over 0.2 arcminutes), 8 letters each: degrees east
     * and north of M87 (steps from the corner), tenths of an arcminute across (D25), how round (of 31),
     * which way it lies (steps of 3 degrees), its kind (Hubble stage + 6; 5 when none is known), and 1 if it has a bar.
     */
    private val galaxies by lazy {
        unpack(GALAXIES, 8, 11, 11, 7, 5, 6, 5, 1).map { Galaxy(EAST0 + it[0] * STEP, NORTH0 + it[1] * STEP, it[2] / 10f, it[3] / 31f, (it[4] * 3 * PI / 180).toFloat(), it[5] - 6, it[6] == 1) }
    }

    /** 851 stars, 6 letters each: the same place, magnitude in tenths, and colour (B-V) in tenths plus 2. Brightest first. */
    private val stars by lazy {
        unpack(STARS, 6, 11, 11, 7, 5).map { Star(EAST0 + it[0] * STEP, NORTH0 + it[1] * STEP, it[2] / 10f, (it[3] - 2) / 10f) }
    }

    private const val GALAXIES =
        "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" +
        "ky8MPaoINfBUO4pYeRDYPSEIXnFAPSdYfDFsPQJYQtHIO7pYfhLIPqIIBpVMP8BYJVVMO0RYWpWQOulYRhacPOVYMzjkP8BYK7rA" +
        "PSdYjWQsN8AIlSVsM69YiqZUNu8g0UaEN8AIxmcsN8Agb8d4NRZYwAgINbBYl8ioN8AIeejENTdYkQjYN8AIkUkwN8AggwlMNQVY" +
        "q8lgNK5YYSnUN8AgiInMN8AgwGpoN8AIfOrINHdYlOrwNC1YTOvYMwBYsUvwN8BYgaxcN8Agtey0N8CAZq2wNvBYoi54N8Agbk7I" +
        "N8AIK48UMrZYLs8cM4hYk3CsNElYqPC4M5RYNtEQM6xYNlHEN8AIgLHMN8A8LBIoN8AIhDJwN8AIeLRkN8AITfTQM4lYZdVIN8BY" +
        "g5ZkN8AgW3kMNIRYg6UsNS5YvOasNShYpgj4NaQIimkQNrcYuImIN8AIewn8NjQgVOo4NdVYgMt4NrkITAvAM3VYfYycN8AIaS0o" +
        "NCNYgu1kNiNYVS10M4NYjO24NvMIRHBcM3pYIfDYMu1YeZI0N8AIMnVgM0VYT518NMRYrEVsN8BYoQcwN8BYpwh0N8BYlMowN8BY" +
        "hCpgN8BYjOuUN8BYr87sN8BcqGCoNTBYwURANRVYiwSoNSNYl2akNmJYmyjgM+xYjYk4NbFYWWoMNrBYaWoMNRVYZcq4NCRYxurc" +
        "NhJYUsuEM/NYcWucNq5Yn6w0N8AIWW1sNG5Yta34NSZYZy4YNTNYlU6ANlNYb5BsNSdYmFCAN8AIR5DENWdYEVIUNnFYRPKkNNBY" +
        "l0KYNBdYlCL0NU4Ym+NUM4lYnmUINPZYmGYENpJYiucENVgIfKfENhJYvGfMN8AIsigwNXdYaCh8N8AI1AjoNQNYmalkN8AIponQ" +
        "N8BYrOn0NzdYZMpwNcpYbMqcN8BY0gswNi1YhEtsN8AIv6vYNWJYlQzYNiRYYc1oNaRYbU6gNdBYpS7kNQ5YQQ8QM5JYPm+ANAdY" +
        "ZxEANRBYJxE0NDNYGPHUNmBYEbJwM6lYFrLAN8AIOzLkNaFYRrQQM2NYjpRYN8AIUHwwMmZYmSZkNq9YlkbwNXRYs+f0N8AIjGic" +
        "M/gIl2joNXRYlAkcNXhYZgmYNIhYbmnINU1YhYnsNXZYXsoMNmpY4gpYN8AgagzgNRZYPC0INQ9Ynk0AN8AIt62sNSsIaI5ENl5Y" +
        "bI70NmlYee9MNQlYmLHENSRYKfR0NiFYbtZcN8AgPBpsNLpYm8pQN8AAm0+IN8BYanR8N8AklONMN8AImEUwN8AIsEcgNJBYjsd4" +
        "N8AgnSkYNUlYX6mcNnBYvSoINRNYv2o0NIVYmoo8M4ZYV+qENaRYc2s0NvMIXQuIN8AgXyuUN8AIe2v8N8AIcewYNWhYcWzcN8BY" +
        "Vm0IN8BYjW18NmVYa44sNclYOA/QNiBYk5AENO5YPLCAMsVYctJsNhZYXBLEM5FYJJMgN8AIHhRMM7hYSZR4M5hYQLU4NQVYVbUw" +
        "NWVYhtZYN8BYcTeUN8BYLPfYNQdYMZrYNDRYsKLcNDNYnyLkNBVYoQSMNCVYhGT0N8AIjeVAN8AgxYWUNqlYogZgNBRYl+cUNWlY" +
        "loe8NE5YZugwNFlYeYhEN8AgewhwNO1Y4wjkNcxYn0ncNmVYvKnwNq1Y2KtENPVYoYuENjNYieuYN8AgXAxoNPtYQiycM7tYcwyM" +
        "NE9YOq0MNNxYdu0gNPhYVU1gM/lYak1gNRlYcY3sNE9YaO38N8BYO+8MNF9YtM8YNqZYLDAkNctYqBDYN8BYF1EcM3pYP7QQNQxY" +
        "ZnRMNqVYMpUYM6NYNdVYNS9YRvr0N8BYSbzMNPFYVFz0NI5Yp0Z4N8BYpUg0N8BYWEzsN8BYoaF8NpRYsILINBtYp6bUNZxYkudI" +
        "NkxYiWeUNNoYlQfMM15YasgwN8AIaUiYNgVYeYkYNvlYdMkcNGNYbGkwNpJYeSmcNMVYeOpUNe9YoKqwNkEIeitYNSFYfqv4NyQI" +
        "wuysNRNYXc2ANjtYku2wNSRYdI8INPtYaM8QNodYb2+wNsFYRQ/INWhYlPFoNCRYdNIMNWFYZDLgNMtYO3L0NUBYWFNcMyBYLPN8" +
        "NSxYORcENEBYOVcoM4BYIvf4NrVYW1pEN8BYUXxkNq1YQByoNUNYVGq0N8BYjytYN8BYSQ3wN8BYqWV8N8AIokWoN8AgjOYwNK5Y" +
        "0sY0N8AIy0Y8N8AIvQaENnVY0ucYN8AIoceEN8AInkecNo9YkQfMNFhY4WgcNmdYdwg0N8AIhchoNN5Yb4iINw9Y1ilINiVYeQlI" +
        "Nu5Y5QlwNipYYwosN8AIuupMNkhYzmqoN8BYkmrMN8AgpYtoN8AIm+uYN8AIiGxAN8AIRox8N8AIW4zENgtYq2zcN8AIa61UNYNY" +
        "QI2EM7tYla2ANQ4ISS48NHJYgu44N8AIp+6QN8AIsG7INB5YrI7UN8AIOE9cNk9YeQ9YNQtYfi+AN8AIkY+EN8AITPA4NrIIeNA0" +
        "NV9YkdBEN8AIIVFEM6xYWrFIN8AgihGsN8AIFlHsNoJYZFKkNt1YENMcMzFYZVPEN8AICvUcNF9YLnWwNU5YLtYcNRlYKPbgNg9Y" +
        "MnvYMylYV7wgNl1YucsgN8BYoGSoNspYxWVUNhggl8XENohYyOYgN8AglkaUN8AIsoccN8AIp4cgNY5Yrod8NptYlifQM/VY1QgU" +
        "NvlYjakINzdYyMkgNRVYbImUNgdYq8msNe4IocrMN8BYZetcNthYZotkNRQIvSu4NldYcszgNEFYO808M8BYrs0kNMZYiO0sN8Ag" +
        "bw08N8AIWg1cNjhYq42UNi9YXo3ANSlYNs4gNnFYp+4wNp9YhE5MNVVYZW5gNnFYNq68N8B4Xi7EM2iATI9wMw9YJrB4NBpYYHEQ" +
        "NalYF5FENcdYjVFMN8BYKJG4MxRYiDHoM1FYbFJQNleAFXLsM5pYLFMMNitYPFMwM+RYWnP8NGRYW1RQN8AgQvRoNt9YCrXoNHRY" +
        "SNeYM5VYSdk4M1lYXTp8MxZYQ3y4NSJYhuUMNy1YriWkN8BYwSYoN8AIm+dENitYvQd4NWZYvIeUNPJYk6kgNqBYeWkkNu9Y3amI" +
        "NgFYXAoENRFYfUoYNi1Ygms8NYEIZ2t0Nq1YwwuENRhYcWvYNmtYz0vgN8BYiywkNqJYcmxEM2FYpOx4NNFYcayINqhYdKzkNilY" +
        "mw1YN8BYZc2ANTJYje4MNlFYaY4YNoFYdu7UN8BYX4/QNMVYly/QNRRYTa/4N8AgUJCgNBBYXrDQNa9YaPFgNXFYjhFwNZJYerGk" +
        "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" +
        "JiZYVszoJVVYry0oJV9YN43MJ8BYZ04AJiFYZw4EJVhYai4EJqFYN26QJbtYXM64JlNYKO8sJqBYMQ9gJVBYKS/YJGhYRY/QJmxY" +
        "URCAJ8BYWFCQJpNYZNCwJiRYnfDAJzNYFvE0JrRYebEYJ8AgXZEsJ8BYl7E4JN9YVFHAJYNYg5HAJ8BYFtJAJIFYKXRAJEBYVtYo" +
        "JZJYN7gYJJ1YNzhcJcJYSHhUJFNYOhhcJO9YWPhsJvRYKfqQJrBYPhxwJKZYfgnEJ8BYlmp8J8BYk+vYJ8BYhlF8J8BYfzIEJ8BY" +
        "FnKsJ8BYY/p8J8BYuUS0J8BYlMVIJ8BYuMW4JSNYroXEJhJYiuY4JZdYvYdoJxRYyciIJbJYeOikJmlYpinYJpxYgepAJWpYz0rQ" +
        "JzRYW4rkJjhYv0ukJqpYg+u0JpxYXoxkJq9YY6x0JolYsOycJjJYQOzsJDNYvczgJZVYu+3AJt1YdC3QJmlYUG3gJSBYaa5UJpxY" +
        "ag5kJrZYXC5wJ8AIZy6QJ8BYp+7UJm9YLI8oJi5YLa8oJlpYPI9wJSlYc4+EJqlYT0+wJuZYL2/YJmBYJPAkJHtYJNBQJE5YSfCk" +
        "JfpYitCkJZ1YgRGsJqZYEDHkJAhYLNHUJ8BYiBIsJk9YGlKEJtdYIdQMJgdYP5QEI+ZYCNR8JwNYSnSoJphYStTAI+tYSnUkJZtY" +
        "G5ZMJPVYV3YsJOZYGHZsI81YPZbwJpxYRbhgJRRYP7joJjdYVtx4JYZYrOtwJ8BYocKMJ8AgsOKkJbpYqCOIJohYsKRUJ8AIoEVM" +
        "JopYtGWEJQtYi+a4J8BY1yb4JplYdEcgJm1YnWdQJ8AgxQdYJ8BYfGe4J8BY2UjcJpFYrsjkJ8BY30kgJ8BYlekcJ8BYmgoEJpVY" +
        "lyp0JjNYpYqAJ8BY1mtIJTggauwEJ8BYWsyMJWRYl4ygJghYrWykJ8BYre0QJ8BYmg0cJ8BYhO0kJ8BYdi04J8BYWu1IJhtYgk1U" +
        "JmpYmk1wJ8BYqy2YJ8AgOo38JNNYd24cJaZYbm5kJxFYh860Jh5YnE68JaRYd67gJ8BYmk9wJ8BYn2/YJXtYWq/4JvNYR9AcJHZY" +
        "lvAsJ8BYY/BYJ8BYQrDMJRBYKnD0JiJYTJEYJq1YQ/E0JShYlDFUJltYUxGkJY5YJTIQJTJYONIgJihYYDIYJqJYU3KwJdpYMzOI" +
        "J8BYNVOwJlNYMtQAJQ5YHNVgJspYLvX8JfZYCjbAJJtYJziUJndYQnkQJ8BYQVksJk1YfEwkJ8BYUS5QJ8BYKhb4J8BYw8TcJrlY" +
        "weUYJvlYjqb4JYMIjwcoJrNYomeUJsVYhSgMJyhYkcgkJUVYnkhUJmhYnEh4J8BYmajkJ8BYkAlMJ8BYXanoJ8BYdwn0JhlYx0pg" +
        "JyZYz6rEJl1YxqtIJtVYtqtYJvJYwguwJl1YPUzkJYxYTc0AJitYTK0MJdhYmq1EJiRYYS1kJTNYZM38JfZYa64UJlNYP66kJQ1Y" +
        "eO8gJxJYVu88Jk9YR69IJrhYRa9cJ8BYOW9oJQZYNu/EJglYfO/sJudYMNAcJPRYPdAsJgZYTDAwJidYhDDsJrZYMhEkJ8BYOhGI" +
        "JRxYePIEJpJYmxIcJmFYnLJkJZNYSPLEJxlYQtMYJPZYK3OIJM1YH/QkJrdYBxVUJ8BYIxV0JcdYLra4JFBYGJb4JRhYTZb0JixY" +
        "Vzj0JHFYTXkYJHhYQrxIJHZYoEnQJ8BYnUL4J8AIvEWUJqVYqGZUJiVYwOc8J8BYn4d0Jy9YmMewJsZY3ufQJ8AIr4gYJ8AIeOg8" +
        "J8AIc+hcJ8AImah8JpdYmQjUJ8BYmkjoJ8AIiGj8J8AIiUmAJVpYgQoEJ8Ag2wp8J8AIaQr4J8Agker8J8AgkOtQJ8AIRyuUJ8BY" +
        "weu8J8BYVWvMJoVYVUv8JvNYdOyEJrNYx+ywJ8BYhuzsJ8Agim08JfVYOg30JglYaQ5gJuJYWA5oJFZYak54JI1Ycg58J8B4ko7U" +
        "JKtYm47cJjNYNM9YJqdYVs98J8BYXM+AJltYdU+UJQxYUi/oJWdYog/4JSZYe3BMJVFYWPBcJ8BYHNCUJt1YJ/GsJuNYcxGMJmlY" +
        "I/HoJitYn9KEJQ9Yg5MAJa1YSXNAJYtYBpNwJipYOhPoJlxYKnQYJHZYklP8J8AgJDVUJS1YKtYEJIdYPJYEJkxYLHY8JetYVTc8" +
        "JTNYJdkUJZBYJrl4JdFYTLnQJm5YQtpUJMBYo+pIJ8BYhEWIJ8AgiofgJrNYn0ioJh1Yjaj8JShYgolEJsFYgenUJ8BYsOn8JqpY" +
        "tqrIJuFYd6roJbFYkyr4J8BYt8vQJ8AgmMwsJvtYSm1oJqVYOI4QJPFYdG50J8BYRM6QJWNYW26MJzZYNC84Ji9Ylm80J8AINs94" +
        "JHdYS2+4J8BYNbAIJQxYn7AsJpRYpbBgJqZYPTDMJdtYTNHgJa9YEnIQJoBYjNHwJo9YH7JIJUhYdzIkJ8BYNxLYJqJYNrLcJQBY" +
        "MdM0JqtYSLOYJEhYBPR8JgFYWbREJyhYVHUIJK5YCbVkJhZYPfVUJblYLzWcJFtYHLcsJlpYS3gQJRxYSFj0JgBYUlpgJpdYTJ1E" +
        "JetYo4TYJ8BYkAcYJipYj8fQJnFY4MicJ8BYn0jAJmJYuqjkJldY6Il8JopYfsskJzsImutAJ8AIhkugJy1YNg3cJWVYfE4MJqtY" +
        "eo4oJpBYa+5cJk1YP26EJ8BYOc6MJ8BYZq6UJWlYPK7IJa5Ycy9IJ8BYNm+gJrJYVhCsJ8BYhJFcJrVYF5GwJRZYbrGQJ8AghTHM" +
        "Jo9YNHIoJuhYHZJYJjtYK5LMJahYCFMUJM5YBJXcJThYP5cAJpdYGti0JmFYXBjcJoJYQJnIJWlYRPoQJVJYW7pwJYtYR+/8J8BY" +
        "u0fAJ8BciM4kJ8BYQu8wJ8BYI1E4J8BYoOTUJ8BYjiYMJqBYloasJkhYl4fEJgZYjcfIJodYeCfgJlBYiqi4JaZYgUkMJ8AgXcsE" +
        "J8BYnasUJ8AITWu4JQ1YaKywJw1YTi2YJU5YRq5UJutYdM7AJ8BYK+8IJjFYsI+wJtxYIO/cJklYI5DIJiNYOJDMJQ9YLLHEJjpY" +
        "ERHYJYhYC5RkJ8BYCPUoJsNYQLUsJnlYV/VQJNNYWDXQJNRYNDocJphYRFtkJbpYSfwwJ8BYPRxsJmNYfyyEJ8BYk+ewJ8BYuqis" +
        "J8AIq0rYJaRYXMrsJrAgdeukJ8AgZcv0J8BYq0xoJ8AIQY6QJ8BYPI6sJu1Yqk6wJ8AgTm/AJkRYOnF4J8BYI3GsJq1YElJAJ8BY" +
        "FZKMJhlYBtMIJitYDtMMJmxYSpMAJ8BYV5NAJgRYMHQYJfhYOjRQJQtYG7XoJWFYVhZgJZBYTXc4JUZYODjkJQ9YJxm0JaVYS1oM" +
        "JeZYThpYJjpYPNuIJYlYukdgJ8BYe+eEJ8BYrogcJ8BY52jYJdlYqGoQJmtYowqwJ8BYVkvoJkpYaszoJ8BYdy3gJkhYMU/MJe9Y" +
        "kxD8JrJYhVEYJmdYJDFUJUdYPzF8JllYa7GQJmhYOpKUJ8BYKjMEJlNYFRQsJW5YI9RoJ8BYWLnQJitYSHtwJmdYORv4J8BYONxw" +
        "JvNYN9x8Jo1YX+68J8BYpiBgH8AImeQsH8AIvwRsH8AImCT0H8AIsaXUH8AIfiX0HRRYtwa8H8AIlkbYHnJYgyckH8AIeCcsH8AI" +
        "iWdUH8AgZmhYH8AIlMh8Hq1Yh0joH8AIj0j4Ho9YqylQHllYYmnAH8AIkknUHkRYuuncH8AIv8ocHllYTIvIHY1YzqvgH8AgjYv0" +
        "H8AIhAwoH8AIfwxIH8AIRUxoH8AgmAyYH8AgcC0AH8Agnk1QH8AIbi2sH8AIdW3oH8AInK3wH8AIbe5MH8AgnQ5oH8AIau5wHohY" +
        "Lg7YHZJYeVAYHVhYqRAkH8AIp5AsH8AgMHCcH8BYg1DkHmtYRvFMHZNYORGIH8BYnvF4H8BYm5IEHo9YEvJ0HrZYC7K0H8BYXZL8" +
        "HjNYG3QAHtFYihR8H8AgJ1YkHl1YVvY8HjBYSNeIHcdYV9uIH8BYULykH8BYiKZoH8AImWeoHmhYlMggHW1YkujgH8AImmqEH8AI" +
        "hqt8H8AInUyQH8AgVqz8H8BYMe30Hp5YQa5kH8BYZ47EH8BYQS9wHmxYOM+wHlRYixAQHVRYHfBIH8BYfFAsH8BYgzBoH8BYHDCs" +
        "HwBYIpGMHotYGjIUHuNYP1LIHkRYHfNMHxNYOXb4H8BYLJh4H8BYoEkgHnJYZeyMH8AIsg20H8AInG3UH8AgVy5wH8Agi+54H8AI" +
        "Qc8cHuJYUA9wHqVYIrAQHoNYkhAwHx5Ye7BEH8BYgDFYHvlYonGMHWBYPTI0HwdYE/J0HldYlLJgH8AIVZQMH8BYILTcH8BYWHe0" +
        "H8BYWJf4H8BYONyAHyVYQb2MH8BYmagsHqlYrImoH8AIjOvUH8AISg2kHphYaa2sHzVYsc3UHrJYlS8oHV5YWXBoHrlYJ/GgH8BY" +
        "EpKEHqhYmlLUH8BYZ5NkH8AgRlWYH8BYNNXAH8BYOPbQHuVYa0lMH8BYcJToH8BYtuK4HJoglcbQHp5Ymgf0HqhYdomcHSogwIn8" +
        "HatYoIz0H8AIc21gHq9Yjm2QHo1YPe3IH8BYlk8UHgpYho9gH8AIJq+YHoZYh/AIHpJYjJC0Hq1Yl/D8H8BYLHZYH8BYlCJUH8BY" +
        "xQTMH8AglkhkHpJY0aloH8BYiopQH8AgucpwH8AgiiqUHYhYguuoH8AIeowoH8AIv410H8AggM44HZ5Yd48QH8B4ktD0Hp5YcPGE" +
        "HZ5Yc8uUH8BYh6S4H8AIk6WcH8AIiwjEH8BYnwkIH8Agu0l0H8AguIpMH8BYmipoH8AIfwtMH8AIlutMH8AIhS4IH8AIk04YH8BY" +
        "mXBUHoVYTvqAH8BYVy64H8BYMdIYH8BYpsN8H8BYt+QgH8Agsyb0H8B4mkcgHrBYl8hMHqVYhQoIH8AIuU5QH8Agisf8H8BYlEjU" +
        "H8BYsW20H8BYYvBIH8BYlMJgH8AgoWVwHMkIqgaUH8AIhsboH8AIjKeMH8AIrSeoH8AI2GlwH8AI0UmcH8Ag3CmkHHogxEowH8AI" +
        "gipgH8AgqkrEH8Agg8tMH8AIictIH8AIaqxwH8AIhQ0YH8Agcg6IHo9Ync6YH8AIRS/gH8AgRe/oH8AgjOkIH8BYoKsUH8BYQJMI" +
        "H8BYgEWIF8AIwSWoF8AgtUYcF8AgjkZoF8AgskcsF8AgkulEF8AInOp4Fm5YzSq4F8Agl0wkF8BYcC2gFq1Ynm3YF8AIg+6kF8Ag" +
        "p5EkF8AgdBIkF8BYoSDgF8BYmQ7EF8AIjJGgFpNYYAmMF8AgnYjsF8BYtuLwF8BYr0T8F8Agi0pUF8AIvAtUF8BYfctwF8BYUauI" +
        "F8BYQE8IF8AgOk9gF8Agg7GoFldYoEIIF8BY"

    private const val STARS =
        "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" +
        "JlZv+M"
}
