package net.jkos.tonearm.lessons

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * The FSRS-5 memory model: a line-for-line twin of apps/sylibos/backend/src/engine/fsrs.js.
 *
 * Both are held to native/sylibos-engine-cases.json. Change a formula in one and the shared
 * cases fail on the other side until it changes too.
 *
 * Grades are FSRS's four: 1 Again, 2 Hard, 3 Good, 4 Easy. Stability is in days, difficulty 1..10.
 */
object Fsrs {
    val DEFAULT_W = doubleArrayOf(
        0.40255, 1.18385, 3.173, 15.69105, 7.1949, 0.5345, 1.4604, 0.0046, 1.54575, 0.1192,
        1.01925, 1.9395, 0.11, 0.29605, 2.2698, 0.2315, 2.9898, 0.51655, 0.6621,
    )
    const val DECAY = -0.5
    const val FACTOR = 19.0 / 81.0
    const val DAY_MS = 86_400_000L
    const val MAX_INTERVAL_DAYS = 36_500L

    private fun clamp(x: Double, lo: Double, hi: Double) = min(hi, max(lo, x))

    fun retrievability(elapsedDays: Double, s: Double): Double =
        (1 + FACTOR * max(0.0, elapsedDays) / s).pow(DECAY)

    /** Days until recall falls to [desired]. Math.round in JS rounds half up; so does this. */
    fun intervalDays(s: Double, desired: Double = 0.9): Long {
        val raw = s / FACTOR * (desired.pow(1 / DECAY) - 1)
        return kotlin.math.floor(raw + 0.5).roundToLong().coerceIn(1L, MAX_INTERVAL_DAYS)
    }

    fun initStability(g: Int, w: DoubleArray = DEFAULT_W) = max(w[g - 1], 0.1)

    fun initDifficulty(g: Int, w: DoubleArray = DEFAULT_W) = clamp(w[4] - exp(w[5] * (g - 1)) + 1, 1.0, 10.0)

    fun nextDifficulty(d: Double, g: Int, w: DoubleArray = DEFAULT_W): Double {
        val delta = -w[6] * (g - 3)
        val damped = d + delta * (10 - d) / 9
        val d0Easy = w[4] - exp(w[5] * 3) + 1 // unclamped, as in the reference
        return clamp(w[7] * d0Easy + (1 - w[7]) * damped, 1.0, 10.0)
    }

    fun recallStability(d: Double, s: Double, r: Double, g: Int, w: DoubleArray = DEFAULT_W): Double {
        val hard = if (g == 2) w[15] else 1.0
        val easy = if (g == 4) w[16] else 1.0
        return s * (exp(w[8]) * (11 - d) * s.pow(-w[9]) * (exp(w[10] * (1 - r)) - 1) * hard * easy + 1)
    }

    fun forgetStability(d: Double, s: Double, r: Double, w: DoubleArray = DEFAULT_W): Double {
        val sf = w[11] * d.pow(-w[12]) * ((s + 1).pow(w[13]) - 1) * exp(w[14] * (1 - r))
        return min(sf, s)
    }

    fun shortTermStability(s: Double, g: Int, w: DoubleArray = DEFAULT_W) = s * exp(w[17] * (g - 3 + w[18]))
}
