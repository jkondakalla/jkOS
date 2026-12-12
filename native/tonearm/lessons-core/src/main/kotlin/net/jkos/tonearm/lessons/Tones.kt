package net.jkos.tonearm.lessons

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Hear which Mandarin tone a spoken syllable carries, on the watch, from raw microphone samples.
 *
 * Speech recognition says WHICH word was said but forgives the tone, and the tone is what a
 * beginner gets wrong. So the watch also tracks the voice's pitch (YIN, de Cheveigné and
 * Kawahara 2002), turns it into semitones around the speaker's own middle, and compares that
 * contour with the four tone shapes:
 *   1 high and level   2 rising   3 dipping (low)   4 falling
 * The neutral tone (5) is short and unstressed, judged by length.
 *
 * Semitones relative to the speaker make it work for any voice, high or low, without setup.
 */
object Tones {
    data class Result(
        /** 0..1: how well the syllable matches the tone it should have. Feeds Mastery.gradeOf. */
        val score: Double,
        /** The tone it sounded most like, 1..5, or 0 when nothing voiced was heard. */
        val heard: Int,
        /** Likelihood of each tone 1..5, summing to 1. */
        val likelihood: DoubleArray,
        /** The pitch contour in semitones around its own mean, five points. */
        val contour: DoubleArray,
        val voicedSeconds: Double,
    )

    /** The four shapes, five points each, in semitones around their own mean. */
    private val TEMPLATES = arrayOf(
        doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0),
        doubleArrayOf(-2.4, -1.8, -0.6, 1.4, 3.4),
        doubleArrayOf(0.8, -0.8, -1.8, -0.6, 2.4),
        doubleArrayOf(3.6, 2.6, 0.6, -2.2, -4.6),
    ).map { t -> val m = t.average(); DoubleArray(t.size) { t[it] - m } }

    private const val SIGMA = 1.4
    private const val NEUTRAL_MAX_SECONDS = 0.16

    /**
     * Grade one syllable. [samples] are mono PCM in -1..1 at [sampleRate] Hz, trimmed or not
     * (silence is skipped). [target] is 1..5.
     */
    fun grade(samples: FloatArray, sampleRate: Int, target: Int): Result {
        val f0 = pitchTrack(samples, sampleRate)
        val hop = HOP_SECONDS
        val voiced = f0.filter { it > 0 }
        if (voiced.size < 3) return Result(0.0, 0, DoubleArray(5), DoubleArray(5), voiced.size * hop)
        val contour = contourOf(f0)
        val voicedSeconds = bridged(f0).count { it > 0 } * hop
        val d = TEMPLATES.map { t -> sqrt(t.indices.sumOf { (t[it] - contour[it]).let { x -> x * x } } / t.size) }
        val raw = DoubleArray(5)
        for (i in 0 until 4) raw[i] = exp(-(d[i] * d[i]) / (SIGMA * SIGMA))
        // short syllables lean neutral; a full-length one is almost never neutral
        val shortness = (1 - (voicedSeconds - NEUTRAL_MAX_SECONDS) / NEUTRAL_MAX_SECONDS).coerceIn(0.0, 1.0)
        raw[4] = shortness * 1.5 * (raw.take(4).maxOrNull() ?: 0.0).coerceAtLeast(0.2)
        val sum = raw.sum().takeIf { it > 0 } ?: 1.0
        val p = DoubleArray(5) { raw[it] / sum }
        val heard = p.indices.maxByOrNull { p[it] }!! + 1
        val score = if (target in 1..5) p[target - 1] / p.max() * (if (heard == target) 1.0 else 0.8) else 0.0
        return Result(score.coerceIn(0.0, 1.0), heard, p, contour, voicedSeconds)
    }

    const val HOP_SECONDS = 0.01
    private const val WINDOW_SECONDS = 0.032
    private const val F0_MIN = 70.0
    private const val F0_MAX = 450.0
    private const val YIN_THRESHOLD = 0.15

    /** f0 in Hz every [HOP_SECONDS], 0 where unvoiced or silent. */
    fun pitchTrack(samples: FloatArray, sampleRate: Int): DoubleArray {
        val win = (WINDOW_SECONDS * sampleRate).toInt()
        val hop = (HOP_SECONDS * sampleRate).toInt()
        val maxLag = (sampleRate / F0_MIN).toInt()
        val minLag = (sampleRate / F0_MAX).toInt()
        if (samples.size < win + maxLag) return DoubleArray(0)
        val peak = samples.maxOf { abs(it) }.toDouble().coerceAtLeast(1e-9)
        val frames = (samples.size - win - maxLag) / hop + 1
        return DoubleArray(frames) { k -> yin(samples, k * hop, win, minLag, maxLag, sampleRate, peak) }
    }

    private fun yin(x: FloatArray, start: Int, win: Int, minLag: Int, maxLag: Int, sr: Int, peak: Double): Double {
        var energy = 0.0
        for (j in 0 until win) energy += x[start + j].toDouble() * x[start + j]
        if (sqrt(energy / win) < peak * 0.05) return 0.0 // silence
        val d = DoubleArray(maxLag + 2)
        for (tau in 1..maxLag + 1) {
            var s = 0.0
            for (j in 0 until win) { val diff = x[start + j] - x[start + j + tau]; s += diff * diff }
            d[tau] = s
        }
        val cmnd = DoubleArray(maxLag + 2)
        cmnd[0] = 1.0
        var running = 0.0
        for (tau in 1..maxLag + 1) {
            running += d[tau]
            cmnd[tau] = if (running == 0.0) 1.0 else d[tau] * tau / running
        }
        var tau = minLag
        while (tau <= maxLag) {
            if (cmnd[tau] < YIN_THRESHOLD) {
                while (tau + 1 <= maxLag && cmnd[tau + 1] < cmnd[tau]) tau++
                // parabolic interpolation for a lag between samples
                val a = cmnd[tau - 1]; val b = cmnd[tau]; val c = cmnd[tau + 1]
                val denom = a - 2 * b + c
                val shift = if (denom != 0.0) 0.5 * (a - c) / denom else 0.0
                return sr / (tau + shift)
            }
            tau++
        }
        return 0.0
    }

    /** Unvoiced gaps up to this long, with voice on both sides, are bridged (see [bridged]). */
    private const val MAX_GAP_SECONDS = 0.1

    /**
     * [f0] with short unvoiced gaps between voiced frames filled in, linearly in log pitch. A
     * third tone often turns creaky at its lowest point, and pitch tracking loses the voice
     * there for a few tens of milliseconds; without this the longest voiced run is only the
     * fall or only the rise, and a dipping tone is heard as level, falling or rising.
     */
    internal fun bridged(f0: DoubleArray): DoubleArray {
        val out = f0.copyOf()
        val maxGap = (MAX_GAP_SECONDS / HOP_SECONDS).toInt()
        var i = 0
        while (i < out.size) {
            if (out[i] > 0) { i++; continue }
            var j = i
            while (j < out.size && out[j] <= 0) j++
            if (i > 0 && j < out.size && j - i <= maxGap) {
                val a = ln(out[i - 1]); val b = ln(out[j])
                for (k in i until j) out[k] = exp(a + (b - a) * (k - i + 1) / (j - i + 1))
            }
            i = j
        }
        return out
    }

    /** The longest voiced run (short gaps bridged), cleaned of octave jumps, as five semitone
     *  points around its mean. */
    internal fun contourOf(raw: DoubleArray): DoubleArray {
        val f0 = bridged(raw)
        var bestStart = 0; var bestLen = 0; var i = 0
        while (i < f0.size) {
            if (f0[i] > 0) {
                var j = i
                while (j < f0.size && f0[j] > 0) j++
                if (j - i > bestLen) { bestLen = j - i; bestStart = i }
                i = j
            } else i++
        }
        val run = f0.copyOfRange(bestStart, bestStart + bestLen)
        val med = run.sorted()[run.size / 2]
        val st = run.map { hz ->
            var s = 12 * ln(hz / med) / ln(2.0)
            while (s > 7) s -= 12 // a frame that jumped an octave up or down
            while (s < -7) s += 12
            s
        }
        // trim the first and last 10%, where onsets and offsets wobble, then average into 5
        val trim = (st.size * 0.1).toInt()
        val core = st.subList(trim, st.size - trim).ifEmpty { st }
        val out = DoubleArray(5) { k ->
            val a = k * core.size / 5
            val b = maxOf(a + 1, (k + 1) * core.size / 5)
            core.subList(a, minOf(b, core.size)).average()
        }
        val m = out.average()
        return DoubleArray(5) { out[it] - m }
    }
}
