package net.jkos.kouros

import kotlin.math.max
import kotlin.math.min

/**
 * The one colour a page takes from its cover: the hue most of the sleeve's COLOUR is in, counted
 * by how vivid each pixel is, so a black sleeve with a red title is red. Then held to a range a
 * page can use: dark enough for the text over it, never neon. Plain Kotlin, so the JVM test holds it.
 */
object Tint {
    /** No colour to speak of (a black-and-white sleeve, or no sleeve): the suite's warm grey. */
    const val NEUTRAL: Int = 0xFF4A4234.toInt()

    private const val BINS = 24

    fun of(pixels: IntArray): Int {
        val weight = DoubleArray(BINS)
        val hueX = DoubleArray(BINS)
        val satSum = DoubleArray(BINS)
        for (p in pixels) {
            val (h, s, v) = hsv(p)
            val w = s * s * v
            if (s < 0.15 || v < 0.12) continue
            val b = (h / 360 * BINS).toInt().coerceIn(0, BINS - 1)
            weight[b] += w; hueX[b] += h * w; satSum[b] += s * w
        }
        // A hue split across two neighbouring bins still counts as one colour.
        val best = weight.indices.maxByOrNull { weight[it] + 0.5 * (weight[(it + 1) % BINS] + weight[(it + BINS - 1) % BINS]) } ?: return NEUTRAL
        if (weight[best] <= pixels.size * 0.004) return NEUTRAL
        return rgb(hueX[best] / weight[best], (satSum[best] / weight[best]).coerceIn(0.32, 0.68), 0.46)
    }

    fun hsv(p: Int): Triple<Double, Double, Double> {
        val r = (p shr 16 and 255) / 255.0; val g = (p shr 8 and 255) / 255.0; val b = (p and 255) / 255.0
        val hi = max(r, max(g, b)); val d = hi - min(r, min(g, b))
        val h = when { d == 0.0 -> 0.0; hi == r -> 60 * ((g - b) / d).mod(6.0); hi == g -> 60 * ((b - r) / d + 2); else -> 60 * ((r - g) / d + 4) }
        return Triple(h, if (hi == 0.0) 0.0 else d / hi, hi)
    }

    private fun rgb(h: Double, s: Double, v: Double): Int {
        fun ch(n: Double): Int { val k = (n + h / 60).mod(6.0); return ((v - v * s * max(0.0, min(k, min(4 - k, 1.0)))) * 255).toInt() }
        return (0xFF shl 24) or (ch(5.0) shl 16) or (ch(3.0) shl 8) or ch(1.0)
    }
}
