package net.jkos.tonearm.lessons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** Tones synthesised as voiced sounds with a moving pitch, for two voices an octave apart. */
class TonesTest {
    private val sr = 16_000

    /** A buzzy voiced sound (five harmonics) whose pitch follows [semitones] (over its length)
     *  around [baseHz], with 80 ms of silence each side. */
    private fun voice(baseHz: Double, seconds: Double, semitones: (Double) -> Double): FloatArray {
        val pad = (0.08 * sr).toInt()
        val n = (seconds * sr).toInt()
        val out = FloatArray(n + 2 * pad)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val f = baseHz * 2.0.pow(semitones(t) / 12)
            phase += 2 * PI * f / sr
            var s = 0.0
            for (h in 1..5) s += sin(h * phase) / h
            val env = minOf(1.0, i / (0.02 * sr), (n - i) / (0.02 * sr))
            out[pad + i] = (0.3 * s * env).toFloat()
        }
        return out
    }

    private val shapes: Map<Int, (Double) -> Double> = mapOf(
        1 to { _ -> 0.0 },
        2 to { t -> -3 + 7 * t * t },
        3 to { t -> if (t < 0.6) -4 * (t / 0.6) else -4 + 6 * ((t - 0.6) / 0.4) },
        4 to { t -> 4 - 9 * t },
    )

    @Test fun pitchOfASteadyVoice() {
        val f0 = Tones.pitchTrack(voice(220.0, 0.4) { 0.0 }, sr).filter { it > 0 }
        assertTrue(f0.size > 20)
        assertEquals(220.0, f0.sorted()[f0.size / 2], 2.0)
    }

    @Test fun silenceIsNotATone() {
        val r = Tones.grade(FloatArray(sr / 2), sr, 1)
        assertEquals(0, r.heard)
        assertEquals(0.0, r.score, 0.0)
    }

    @Test fun eachToneIsHeardInALowAndAHighVoice() {
        for (base in listOf(120.0, 240.0)) {
            for ((tone, shape) in shapes) {
                val r = Tones.grade(voice(base, 0.45, shape), sr, tone)
                assertEquals("tone $tone at $base Hz, contour ${r.contour.joinToString()}", tone, r.heard)
                assertTrue("tone $tone at $base Hz scored ${r.score}", r.score >= 0.85)
            }
        }
    }

    @Test fun theWrongToneScoresLow() {
        val r = Tones.grade(voice(180.0, 0.45, shapes.getValue(4)), sr, 2)
        assertEquals(4, r.heard)
        assertTrue("scored ${r.score}", r.score < 0.6)
        assertEquals(1, Mastery.gradeOf(score = r.score))
    }

    /** A third tone often goes creaky at its low point, where pitch tracking loses the voice
     *  for a moment. That gap must not split the tone into a fall and a rise heard alone. */
    @Test fun aThirdToneThatGoesCreakyAtTheBottomIsStillThird() {
        for (base in listOf(120.0, 220.0)) {
            val v = voice(base, 0.5, shapes.getValue(3))
            val pad = (0.08 * sr).toInt()
            val n = (0.5 * sr).toInt()
            // 60 ms of near silence around the dip (60% of the way through)
            val from = pad + (n * 0.6).toInt() - (0.03 * sr).toInt()
            for (i in from until from + (0.06 * sr).toInt()) v[i] *= 0.01f
            val r = Tones.grade(v, sr, 3)
            assertEquals("creaky tone 3 at $base Hz, contour ${r.contour.joinToString()}", 3, r.heard)
        }
    }

    @Test fun aShortUnstressedSyllableIsNeutral() {
        val r = Tones.grade(voice(180.0, 0.09) { t -> -1.0 * t }, sr, 5)
        assertEquals(5, r.heard)
    }

    /** Each tone at its usual height around a speaker's middle (semitones), from Chao's levels. */
    private val placed: Map<Int, (Double) -> Double> = mapOf(
        1 to { _ -> 3.5 },
        2 to { t -> -0.7 + 5 * t * t },
        3 to { t -> -0.4 + if (t < 0.6) -4 * (t / 0.6) else -4 + 6 * ((t - 0.6) / 0.4) },
        4 to { t -> 5 - 9 * t },
    )
    /** A third tone said only low, without its rise, as it usually is before another syllable. */
    private val lowThird: (Double) -> Double = { t -> -2.2 - 1.6 * t }

    @Test fun aLowLevelThirdNeedsTheSpeakersRangeToBeHeard() {
        val middle = 160.0
        val voice = Tones.Voice(middle, Tones.READY_AFTER)
        val v = voice(middle, 0.4, lowThird)
        // by shape alone a low, nearly level syllable looks like the high, level first tone
        assertEquals(1, Tones.grade(v, sr, 3).heard)
        val r = Tones.grade(v, sr, 3, voice)
        assertEquals("contour ${r.contour.joinToString()}", 3, r.heard)
        assertTrue("scored ${r.score}", r.score >= 0.6)
        // and a high level syllable is still the first tone, not a third
        assertEquals(1, Tones.grade(voice(middle, 0.4, placed.getValue(1)), sr, 3, voice).heard)
    }

    @Test fun everyToneAtItsHeightIsHeardWithTheSpeakersRange() {
        for (middle in listOf(120.0, 230.0)) {
            val voice = Tones.Voice(middle, Tones.READY_AFTER)
            for ((tone, shape) in placed) {
                val r = Tones.grade(voice(middle, 0.45, shape), sr, tone, voice)
                assertEquals("tone $tone around $middle Hz", tone, r.heard)
                assertTrue("tone $tone around $middle Hz scored ${r.score}", r.score >= 0.85)
            }
        }
    }

    @Test fun theSpeakersMiddleIsLearnedFromTheirRecordings() {
        val middle = 210.0
        var voice = Tones.Voice()
        repeat(2) { for ((tone, shape) in placed) voice = voice.after(Tones.grade(voice(middle, 0.45, shape), sr, tone), tone) }
        assertTrue(voice.ready)
        val off = 12 * kotlin.math.ln(voice.middleHz / middle) / kotlin.math.ln(2.0)
        assertTrue("middle ${voice.middleHz} Hz is $off semitones off", kotlin.math.abs(off) < 1.0)
        // too few recordings: not used yet
        assertTrue(!Tones.Voice(middle, Tones.READY_AFTER - 1).ready)
    }
}
