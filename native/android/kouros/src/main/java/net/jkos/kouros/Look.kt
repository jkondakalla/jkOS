package net.jkos.kouros

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import net.jkos.app.alpha.auth.Look

// KourOS's own look. It is a music app first: dark, large art, colour taken from the cover, big
// plain type. What it keeps of jkOS is quieter: the warm near-black of the suite's dark face,
// the person's own accent, Plex Sans and Mono, and Fraunces for the few words that are a name.

object Ink {
    val ground = Color(0xFF11100D)      // --color-paper, dark
    val card = Color(0xFF1D1B16)
    val raised = Color(0xFF2B2820)
    val line = Color(0xFF3A3528)
    val text = Color(0xFFF6F0E0)
    val soft = Color(0xFFBDB39A)
    val faint = Color(0xFF938A71)
    val bad = Color(0xFFFF7A66)
}

val LocalAccent = staticCompositionLocalOf { Color(0xFFFFB000) }

/** The person's accent, light enough to read on the dark ground whichever colour they picked. */
fun accentOf(hex: String): Color {
    val v = hex.removePrefix("#").let { if (it.length == 3) it.map { c -> "$c$c" }.joinToString("") else it }
    var c = Color(0xFF000000 or (v.toLongOrNull(16) ?: 0xFFB000))
    while (c.luminance() < 0.3f) c = lerp(c, Color.White, 0.15f)
    return c
}

@OptIn(ExperimentalTextApi::class)
private fun family(res: Int, vararg weights: Int) = FontFamily(weights.map {
    Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

object Type {
    private val Sans = family(R.font.plex_sans, 400, 500, 600, 700)
    private val Serif = family(R.font.fraunces, 600, 700)
    private val MonoFace = FontFamily(Font(R.font.plex_mono_medium, FontWeight.Medium))

    private fun sans(size: Int, weight: Int, tight: Double = 0.0) =
        TextStyle(fontFamily = Sans, fontSize = size.sp, lineHeight = (size * 1.25).sp, fontWeight = FontWeight(weight), letterSpacing = tight.em, color = Ink.text)

    val hero = sans(32, 700, -0.025)
    val title = sans(24, 700, -0.02)
    val head = sans(20, 700, -0.015)
    val row = sans(16, 500)
    val label = sans(14, 600)
    val sub = sans(13, 400).copy(color = Ink.soft)
    /** A name pressed in the suite's serif: the wordmark, a mix. */
    val name = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 27.sp, letterSpacing = (-0.015).em, color = Ink.text)
    /** Times and counts. */
    val mono = TextStyle(fontFamily = MonoFace, fontSize = 12.sp, lineHeight = 16.sp, color = Ink.soft)
}

@Composable
fun KourosTheme(look: Look, content: @Composable () -> Unit) {
    val accent = accentOf(look.primary)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent, onPrimary = Ink.ground, background = Ink.ground, onBackground = Ink.text,
            surface = Ink.card, onSurface = Ink.text, surfaceVariant = Ink.raised, onSurfaceVariant = Ink.soft,
            surfaceContainerLow = Ink.card, surfaceContainerHighest = Ink.raised, outline = Ink.faint, outlineVariant = Ink.line,
        ),
    ) { CompositionLocalProvider(LocalAccent provides accent, content = content) }
}
