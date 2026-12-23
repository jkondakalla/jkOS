package net.jkos.kouros

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import java.io.File
import net.jkos.app.alpha.kouros.HomeModels
import net.jkos.app.alpha.kouros.Signal
import net.jkos.app.alpha.kouros.SignalModels
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TintTest {
    private fun hue(p: Int) = Tint.hsv(p).first
    private fun sleeve(vararg parts: Pair<Int, Int>) = parts.flatMap { (color, n) -> List(n) { color } }.toIntArray()

    @Test fun aBlackSleeveWithARedTitleIsRed() {
        val h = hue(Tint.of(sleeve(0xFF080808.toInt() to 950, 0xFFE01010.toInt() to 50)))
        assertTrue("hue $h", h < 15 || h > 345)
    }

    @Test fun aSleeveWithNoColourIsTheSuitesWarmGrey() {
        assertEquals(Tint.NEUTRAL, Tint.of(sleeve(0xFF101010.toInt() to 500, 0xFFEEEEEE.toInt() to 500)))
        assertEquals(Tint.NEUTRAL, Tint.of(IntArray(0)))
    }

    @Test fun aTintIsDarkEnoughForTextWhateverTheSleeve() {
        for (c in listOf(0xFFFFFF00, 0xFF00FFFF, 0xFFFF66CC, 0xFF00FF00, 0xFF2040FF)) {
            val t = Color(Tint.of(sleeve(c.toInt() to 1000)))
            assertTrue("%08X".format(c), 1.05 / (t.luminance() + 0.05) >= 4.5)
        }
    }
}

class AccentTest {
    @Test fun everyAccentReadsOnTheDarkGround() {
        for (hex in listOf("#ffb000", "#000000", "#1a237e", "#0f0", "not a colour")) {
            assertTrue(hex, (accentOf(hex).luminance() + 0.05) / (Ink.ground.luminance() + 0.05) >= 4.5)
        }
    }

    @Test fun aLightAccentIsLeftAlone() = assertEquals(Color(0xFFFFB000), accentOf("#ffb000"))
}

class SignalModelsTest {
    /** The web's noteEnding (apps/kouros/src/signals.ts). */
    @Test fun howASongEnded() {
        assertEquals("finish", SignalModels.ending(5_000, 200_000, auto = true))
        assertEquals("finish", SignalModels.ending(198_500, 200_000, auto = false))
        assertEquals("skip", SignalModels.ending(60_000, 200_000, auto = false))
        assertEquals("skip", SignalModels.ending(60_000, 0, auto = false)) // a length nobody knows
        assertNull(SignalModels.ending(400, 200_000, auto = false))
    }

    @Test fun aBatchCarriesOnlyWhatEachEventHas() {
        val e = JSONObject(SignalModels.body(listOf(Signal("skip", "mix", 7, -3), Signal("search", "search", value = 0, text = "low")))).getJSONArray("events")
        assertEquals(setOf("kind", "surface", "item_ref", "value"), e.getJSONObject(0).keys().asSequence().toSet())
        assertEquals(0L, e.getJSONObject(0).getLong("value"))
        assertFalse(e.getJSONObject(1).has("item_ref"))
    }

    @Test fun someoneWhoHasNotSeenTheNoticeIsNotNoticed() {
        assertFalse(SignalModels.settings("""{"recording":true,"noticed_at":null,"kept_months":13}""").noticed)
        assertTrue(SignalModels.settings("""{"recording":false,"noticed_at":"2026-12-22 10:00:00","kept_months":13}""").noticed)
    }
}

/** The web's own Home fixture, which check:widgets holds to KourOS's declared shape. */
class HomeTest {
    private val fixture = JSONObject(File(System.getProperty("jkos.homeFixture")!!).readText())
    private fun home(state: String) = HomeModels.home(fixture.getJSONObject(state).getJSONObject("home").toString())

    @Test fun theMixesArriveWithTheirSongs() {
        val declared = fixture.getJSONObject("ready").getJSONObject("home").getJSONArray("mixes")
        val mixes = home("ready").mixes
        assertTrue(declared.length() > 0)
        assertEquals(declared.length(), mixes.size)
        mixes.forEach { assertTrue(it.title.isNotBlank() && it.tracks.isNotEmpty()) }
        assertEquals(declared.getJSONObject(0).getString("title"), mixes[0].title)
    }

    @Test fun anEmptyLibraryIsAnEmptyHome() = assertTrue(home("empty").let { it.mixes.isEmpty() && it.runs.isEmpty() })
}
