package net.jkos.launcher

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.random.Random

// ── The look ─────────────────────────────────────────────────────────────────
// jkOS's two faces (kraft paper, amber tube) and its accent pairs, re-inked as a COLOUR E-INK
// panel: paper that is never white, ink that is never black, colour that is washed and low in
// saturation the way a Kaleido colour filter shows it, a fibre grain in the stock and a faint
// RGB filter mesh over everything. No animation anywhere: e-ink doesn't tween, it repaints.

/** Every colour a screen reads, already pushed through the e-ink transform. */
data class Ink(
    val dark: Boolean,
    /** The Deck styling; otherwise Journal. */
    val deck: Boolean,
    val paper: Color, val paper2: Color, val card: Color,
    val ink: Color, val muted: Color, val faint: Color, val line: Color,
    val accent: Color, val accentSoft: Color, val secondary: Color, val tertiary: Color,
    val ok: Color, val danger: Color,
    /** The text that sits on a block of [ink] (label tape, a pressed key). */
    val onInk: Color,
    /** The panel's colour gamut, indexed by [Pigment]: every colour on screen comes from here. */
    val pigments: List<Color>,
    /**
     * How a glyph in each pigment is drawn: its line ('#') and its fill ('+'). On paper the line is
     * the ink and the fill the pigment. On a dark panel colour reads the other way round, so a
     * glyph is one hue in two tones: a lit line and a deep, dim fill, like a coloured LCD segment.
     */
    val glyphLine: List<Color>,
    val glyphFill: List<Color>,
) {
    fun pigment(p: Pigment) = pigments[p.ordinal]
    fun line(p: Pigment) = glyphLine[p.ordinal]
    fun fill(p: Pigment) = glyphFill[p.ordinal]
}

/**
 * A colour e-ink panel shows a few washed pigments over its greys, not a free gamut. These seven
 * share one OKLCH lightness and chroma per stock, so no hue glows or sinks next to another; the
 * angles sit roughly evenly round the wheel, leaning warm to suit the stocks.
 */
enum class Pigment(val hue: Float, val code: Char) {
    Red(27f, 'r'), Orange(52f, 'o'), Ochre(82f, 'y'), Green(142f, 'g'), Teal(192f, 't'), Blue(248f, 'b'), Violet(318f, 'v');

    companion object {
        /** The pigment a glyph pixel names directly (r o y g t b v), for multi-colour marks. */
        fun of(code: Char): Pigment? = entries.firstOrNull { it.code == code }
    }
}

data class Scheme(val id: String, val label: String, val primary: Color, val secondary: Color)

object Looks {
    // @jkos/design ACCENT_SCHEMES, plus two quieter pairs that suit a reflective screen.
    val schemes = listOf(
        Scheme("jkos", "jkOS", Color(0xFFFFB000), Color(0xFF4ECDC4)),
        Scheme("amber-cyan", "Amber · Cyan", Color(0xFFFFB000), Color(0xFF4ECDC4)),
        Scheme("green-violet", "Green · Violet", Color(0xFF5CD66A), Color(0xFFC08AFF)),
        Scheme("ice-coral", "Ice · Coral", Color(0xFFA8D8FF), Color(0xFFFF6B5A)),
        Scheme("gold-mint", "Gold · Mint", Color(0xFFFFD000), Color(0xFF5AFFC1)),
        Scheme("sienna-slate", "Sienna · Slate", Color(0xFFD2622A), Color(0xFF5B7FA6)),
        Scheme("rose-olive", "Rose · Olive", Color(0xFFE86A8E), Color(0xFF8FA34A)),
    )

    private class Stock(
        val paper: Long, val paper2: Long, val card: Long,
        val ink: Long, val muted: Long, val faint: Long, val line: Long, val dark: Boolean,
        /** The pigment band: OKLCH lightness and chroma every pigment on this stock shares. */
        val pl: Float, val pc: Float,
    )

    private val stocks = mapOf(
        "kraft" to Stock(0xFFE6DCC4, 0xFFDBCEAF, 0xFFECE3CE, 0xFF2B2117, 0xFF65543F, 0xFF97846A, 0xFFB09C7E, false, 0.60f, 0.085f),
        "moss" to Stock(0xFFB3BE98, 0xFFA7B38B, 0xFFBCC6A2, 0xFF222A1C, 0xFF4B5640, 0xFF6F7B62, 0xFF8A9678, false, 0.50f, 0.070f),
        "tube" to Stock(0xFF1B1914, 0xFF141310, 0xFF25221B, 0xFFE2B76A, 0xFFB8955C, 0xFF7C6743, 0xFF4F4431, true, 0.75f, 0.080f),
        // True black: those pixels are off.
        "oled" to Stock(0xFF000000, 0xFF0A0B09, 0xFF000000, 0xFFDCE2CB, 0xFF97A085, 0xFF5E6652, 0xFF3A4032, true, 0.78f, 0.120f),
    )

    /** Deck's pigments, in [Pigment]'s order: a lit screen's colours on black, deep quiet inks on moss. */
    private val lit = listOf(0xFFFF4058, 0xFFFF8420, 0xFFFFD21A, 0xFF35EE74, 0xFF16E6E6, 0xFF3C93FF, 0xFFC06EFF).map { Color(it) }
    private val printed = Pigment.entries.map { Oklch.color(0.50f, 0.088f, it.hue) }

    /** The four faces: two stylings, each light and dark. */
    fun face(deck: Boolean, dark: Boolean) = if (deck) (if (dark) "oled" else "moss") else (if (dark) "tube" else "kraft")

    /** [face] is one of [face]'s. [jk] is the person's jkOS look (null when signed out), whose accent the "jkos" scheme follows. */
    fun ink(face: String, schemeId: String, jk: net.jkos.launcher.jkos.JkLook? = null): Ink {
        val deck = face == "moss" || face == "oled"
        val s = stocks[face] ?: stocks.getValue("kraft")
        val sc = if (schemeId == "jkos") {
            fun hex(h: String?, d: Long) = h?.removePrefix("#")?.toLongOrNull(16)?.let { Color(0xFF000000 or it) } ?: Color(d)
            Scheme("jkos", "jkOS", hex(jk?.primary, 0xFFFFB000), hex(jk?.secondary, 0xFF4ECDC4))
        } else schemes.firstOrNull { it.id == schemeId } ?: schemes[1]
        val paper = Color(s.paper)
        val pigments = if (deck) (if (s.dark) lit else printed) else Pigment.entries.map { Oklch.color(s.pl, s.pc, it.hue) }
        fun pg(p: Pigment) = pigments[p.ordinal]
        // The jkOS pair keeps its hue but is printed in the panel's own band: a touch stronger
        // than the pigments, since it is the one colour that means "you".
        val accent = Oklch.color(s.pl + if (s.dark) 0.02f else -0.03f, s.pc * 1.3f, Oklch.hue(sc.primary))
        return Ink(
            dark = s.dark, deck = deck,
            paper = paper, paper2 = Color(s.paper2), card = Color(s.card),
            ink = Color(s.ink), muted = Color(s.muted), faint = Color(s.faint), line = Color(s.line),
            accent = accent,
            accentSoft = lerp(accent, paper, 0.72f),
            secondary = Oklch.color(s.pl, s.pc * 1.15f, Oklch.hue(sc.secondary)),
            tertiary = pg(Pigment.Violet),
            ok = pg(Pigment.Green),
            danger = Oklch.color(s.pl - if (s.dark) 0f else 0.04f, s.pc * 1.4f, Pigment.Red.hue),
            onInk = paper,
            pigments = pigments,
            glyphLine = if (deck) pigments.map { if (s.dark) Oklch.color(0.40f, 0.13f, Oklch.hue(it)) else Color(s.ink) } else if (s.dark) Pigment.entries.map { Oklch.color(0.78f, 0.085f, it.hue) } else Pigment.entries.map { Color(s.ink) },
            glyphFill = if (s.dark && !deck) Pigment.entries.map { Oklch.color(0.39f, 0.062f, it.hue) } else pigments,
        )
    }
}

/** OKLCH, so the pigments can share one perceived lightness and chroma. */
object Oklch {
    private fun toLinear(c: Float) = if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    private fun toGamma(c: Float) = if (c <= 0.0031308f) 12.92f * c else (1.055 * Math.pow(c.toDouble(), 1 / 2.4) - 0.055).toFloat()

    private fun rgb(l: Float, c: Float, h: Float): FloatArray {
        val hr = Math.toRadians(h.toDouble())
        val a = (c * kotlin.math.cos(hr)).toFloat(); val b = (c * kotlin.math.sin(hr)).toFloat()
        val l_ = l + 0.3963377774f * a + 0.2158037573f * b
        val m_ = l - 0.1055613458f * a - 0.0638541728f * b
        val s_ = l - 0.0894841775f * a - 1.2914855480f * b
        val ll = l_ * l_ * l_; val mm = m_ * m_ * m_; val ss = s_ * s_ * s_
        return floatArrayOf(
            4.0767416621f * ll - 3.3077115913f * mm + 0.2309699292f * ss,
            -1.2684380046f * ll + 2.6097574011f * mm - 0.3413193965f * ss,
            -0.0041960863f * ll - 0.7034186147f * mm + 1.7076147010f * ss,
        )
    }

    /** The colour at (l, c, h), with chroma eased off until it fits sRGB. */
    fun color(l: Float, c: Float, h: Float): Color {
        var cc = c
        var v = rgb(l, cc, h)
        while (cc > 0f && v.any { it < -0.0005f || it > 1.0005f }) { cc -= 0.002f; v = rgb(l, cc, h) }
        return Color(toGamma(v[0].coerceIn(0f, 1f)), toGamma(v[1].coerceIn(0f, 1f)), toGamma(v[2].coerceIn(0f, 1f)))
    }

    fun hue(c: Color): Float {
        val r = toLinear(c.red); val g = toLinear(c.green); val b = toLinear(c.blue)
        val l = Math.cbrt((0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b))
        val m = Math.cbrt((0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b))
        val s = Math.cbrt((0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b))
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        return ((Math.toDegrees(kotlin.math.atan2(bb, a)) + 360) % 360).toFloat()
    }
}

val LocalInk = staticCompositionLocalOf { Looks.ink("kraft", "amber-cyan") }

// ── Type: jkOS's bundled families ────────────────────────────────────────────

object Type {
    val Mono = FontFamily(
        Font(R.font.plex_mono_regular, FontWeight.Normal),
        Font(R.font.plex_mono_medium, FontWeight.Medium),
        Font(R.font.plex_mono_semibold, FontWeight.SemiBold),
    )
    val Sans = FontFamily(
        listOf(400, 500, 600).map { w ->
            Font(R.font.plex_sans, FontWeight(w), FontStyle.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(w)))
        },
    )
    /** The tube clock: Josefin Slab, a geometric slab, set in the paper clock's own cells. */
    val Slab = FontFamily(
        listOf(600, 700).map { w ->
            Font(R.font.josefin_slab, FontWeight(w), FontStyle.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(w)))
        },
    )
    private fun fraunces(opsz: Float) = FontFamily(
        listOf(500, 600, 700).map { w ->
            Font(R.font.fraunces, FontWeight(w), FontStyle.Normal, variationSettings =
                FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("opsz", opsz)))
        },
    )

    /** Fraunces at display sizes: a page's title. */
    val Serif = fraunces(72f)

    /** Fraunces at text sizes: names, labels, keys (jkOS's --jk-font-serif below 20 px). */
    val SerifText = fraunces(14f)

    /** The clock's two faces, and any other big figures': Fraunces on light, Josefin Slab on dark. */
    fun clock(dark: Boolean) = if (dark) Slab else Serif
}

/** What a piece of text is, so the voice can choose its face. */
enum class Role { Body, Title, Readout }

/**
 * A voice: which family each role speaks in. "mono" is the e-ink terminal voice (one typed
 * face throughout); "jkos" is the suite's own (hub.css + jkOS Alpha's JkTypography): Fraunces
 * for names and labels, IBM Plex Sans for prose, IBM Plex Mono for times and figures.
 */
data class Voice(
    val body: FontFamily, val bodyWeight: FontWeight,
    val title: FontFamily, val titleWeight: FontWeight, val titleSpacing: TextUnit,
    val readout: FontFamily, val readoutWeight: FontWeight,
    val label: FontFamily, val labelWeight: FontWeight, val labelSpacing: TextUnit,
) {
    companion object {
        val Mono = Voice(Type.Mono, FontWeight.Normal, Type.Mono, FontWeight.Normal, 0.sp,
            Type.Mono, FontWeight.Normal, Type.Mono, FontWeight.SemiBold, 0.18.em)
        val Jkos = Voice(Type.Sans, FontWeight.Normal, Type.SerifText, FontWeight.SemiBold, (-0.01).em,
            Type.Mono, FontWeight.Medium, Type.SerifText, FontWeight.Bold, 0.15.em)
        fun of(id: String) = if (id == "jkos") Jkos else Mono
    }
}

val LocalVoice = staticCompositionLocalOf { Voice.Mono }

/** A screen's title: Fraunces in a Journal, the one mono face on a Deck. */
@Composable
fun headingFace(): FontFamily = if (LocalInk.current.deck) Type.Mono else Type.Serif

@Composable
fun T(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 15.sp,
    color: Color = LocalInk.current.ink,
    weight: FontWeight = FontWeight.Normal,
    family: FontFamily? = null,
    spacing: TextUnit? = null,
    maxLines: Int = Int.MAX_VALUE,
    lineHeight: TextUnit = TextUnit.Unspecified,
    role: Role = Role.Body,
    fx: Fx = Fx.None,
    features: String? = null,
    align: TextAlign = TextAlign.Unspecified,
) {
    val v = LocalVoice.current
    val (f, w, sp) = when {
        family != null -> Triple(family, weight, spacing ?: 0.sp)
        role == Role.Title -> Triple(v.title, if (weight == FontWeight.Normal) v.titleWeight else weight, spacing ?: v.titleSpacing)
        role == Role.Readout -> Triple(v.readout, if (weight == FontWeight.Normal) v.readoutWeight else weight, spacing ?: 0.sp)
        else -> Triple(v.body, if (weight == FontWeight.Normal) v.bodyWeight else weight, spacing ?: 0.sp)
    }
    val style = TextStyle(color = color, fontSize = size, fontWeight = w, fontFamily = f,
        letterSpacing = sp, lineHeight = lineHeight, fontFeatureSettings = features, textAlign = align)
    if (fx == Fx.None || !LocalFx.current) {
        BasicText(text, modifier, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        return
    }
    val ink = LocalInk.current
    val e = Effects.of(fx, ink, color)
    val d = LocalDensity.current
    Box(modifier) {
        // Only the top layer speaks: TalkBack would read every one of them.
        // Crisp offset layers first (the bevel's highlight and lip), then the text with its
        // one soft shadow (a drop on paper, the halation on the tube) on top.
        for (l in e.layers) {
            BasicText(text, Modifier.offset(l.x.dp, l.y.dp).clearAndSetSemantics {}, style = style.copy(color = l.color), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        }
        e.underGlow?.let { g ->
            BasicText(text, Modifier.clearAndSetSemantics {}, style = style.copy(color = e.color, shadow = with(d) { Shadow(g.color, Offset(0f, g.y.dp.toPx()), g.blur.dp.toPx()) }),
                maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        }
        BasicText(text, style = style.copy(color = e.color, shadow = e.soft?.let { g -> with(d) { Shadow(g.color, Offset(0f, g.y.dp.toPx()), g.blur.dp.toPx()) } }),
            maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

// ── jkOS text effects (hub.css's pressed-type family and halation) ───────────
// One per face, as the suite does it: on paper, type is PRINTED — raised (.jk-press-lg),
// pressed in (.jk-press-ink) or knocked out of an ink tab (.jk-press-rev); on the tube the
// bevel gives way to HALATION, "same scarcity, opposite physics". Compose takes one shadow per
// text, so each crisp CSS shadow is a layer of the same text drawn in its colour.

enum class Fx { None, Raise, Press, Knockout, Glow }

/** Settings → Text effects: whether [Fx] draws at all. */
val LocalFx = staticCompositionLocalOf { false }

private class Layer(val x: Float, val y: Float, val color: Color)
private class Soft(val y: Float, val blur: Float, val color: Color)
private class Effect(val color: Color, val layers: List<Layer>, val soft: Soft?, val underGlow: Soft? = null)

private object Effects {
    private val DeepenInk = Color(0xFF2A1C0E)
    private fun mix(a: Color, p: Float, b: Color) = lerp(b, a, p)
    private fun Color.a(x: Float) = copy(alpha = x)

    fun of(fx: Fx, ink: Ink, color: Color): Effect {
        val tint = ink.accent
        if (ink.dark) return when (fx) {
            // .jk-press-lg on the tube: 0 0 12px accent 55%, 0 0 3px accent 60%
            Fx.Raise -> Effect(color, emptyList(), Soft(0f, 12f, color.a(0.55f)), Soft(0f, 3f, color.a(0.6f)))
            // .jk-press-ink on the tube: 0 0 9px tint 45%
            Fx.Press -> Effect(color, emptyList(), Soft(0f, 9f, tint.a(0.45f)))
            // the knockout keeps its tab colour; only a faint halo of the tab itself
            Fx.Knockout -> Effect(color, emptyList(), Soft(0f, 6f, ink.ink.a(0.35f)))
            // --hub-halo-text / .jk-seg: 0 0 12px accent-glow, 0 0 2px accent-glow
            Fx.Glow -> Effect(color, emptyList(), Soft(0f, 12f, color.a(0.42f)), Soft(0f, 2f, color.a(0.42f)))
            Fx.None -> Effect(color, emptyList(), null)
        }
        return when (fx) {
            // .jk-press-lg: -1px white 50%, 1px accent·58%, 2px accent·48%, 3px 4px rgba(48,34,20,.24)
            Fx.Raise -> Effect(color, listOf(
                Layer(0f, 2f, mix(color, 0.48f, DeepenInk)),
                Layer(0f, 1f, mix(color, 0.58f, DeepenInk)),
                Layer(0f, -1f, Color.White.a(0.5f)),
            ), Soft(3f, 4f, Color(0x3D302214)))
            // .jk-press-ink: 1px white 55% (the catch-light under the cut), -0.5px tint·34% (its lip)
            Fx.Press -> Effect(color, listOf(
                Layer(0f, 1f, Color.White.a(0.55f)),
                Layer(0f, -0.5f, mix(tint, 0.34f, DeepenInk).a(0.9f)),
            ), null)
            // .jk-press-rev: cream knockout, -1px rgba(30,18,4,.42), 1px rgba(255,246,226,.26)
            Fx.Knockout -> Effect(Color(0xFFF7EFDC), listOf(
                Layer(0f, -1f, Color(0x6B1E1204)),
                Layer(0f, 1f, Color(0x42FFF6E2)),
            ), null)
            Fx.Glow, Fx.None -> Effect(color, emptyList(), null)
        }
    }
}

/** Small spaced caps: the eyebrow over a panel or a stat. */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = LocalInk.current.muted) {
    val v = LocalVoice.current
    T(text.uppercase(), modifier, size = 11.sp, color = color, weight = v.labelWeight, family = v.label, spacing = v.labelSpacing, maxLines = 1)
}

// ── The panel's surface ──────────────────────────────────────────────────────

/** Generated once per process: paper fibre grain, and the colour filter's RGB mesh. */
object Textures {
    val grainDark: ImageBitmap by lazy { grain(dark = false) }
    val grainLight: ImageBitmap by lazy { grain(dark = true) }

    private fun grain(dark: Boolean): ImageBitmap {
        val n = 160
        val r = Random(7)
        val px = IntArray(n * n) {
            val v = r.nextFloat()
            val a = when {
                v > 0.985f -> 70 + r.nextInt(60) // a fleck in the stock
                v > 0.6f -> r.nextInt(26)
                else -> 0
            }
            val c = if (dark) 0xF0E6D0 else 0x2A1E10
            (a shl 24) or c
        }
        // A few short fibres.
        repeat(90) {
            var x = r.nextInt(n); var y = r.nextInt(n)
            val dx = r.nextInt(3) - 1; val len = 4 + r.nextInt(9)
            repeat(len) {
                val i = ((y % n) * n) + (x % n + n) % n
                px[i] = (34 shl 24) or (if (dark) 0xF0E6D0 else 0x2A1E10)
                x += dx; y += 1
            }
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    /** A 3×3-cell colour filter: R, G, B columns, a dark well line between cells. */
    val mesh: ImageBitmap by lazy {
        val w = 6; val h = 6
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            when {
                y % 3 == 2 -> 0xFF000000.toInt()
                x % 3 == 0 -> 0xFFFF2020.toInt()
                x % 3 == 1 -> 0xFF20FF40.toInt()
                else -> 0xFF3050FF.toInt()
            }
        }
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

/** Paints the stock under the content and the filter mesh over it. [texture] 0 off, 1, 2. */
fun Modifier.einkPanel(ink: Ink, texture: Int): Modifier = drawWithCache {
    val grain = ShaderBrush(ImageShader(if (ink.dark) Textures.grainLight else Textures.grainDark, TileMode.Repeated, TileMode.Repeated))
    val mesh = ShaderBrush(ImageShader(Textures.mesh, TileMode.Repeated, TileMode.Repeated))
    val grainAlpha = if (texture == 2) 1f else 0.6f
    val meshAlpha = (if (ink.dark) 0.022f else 0.035f) * texture
    onDrawWithContent {
        drawRect(ink.paper)
        if (texture > 0) drawRect(grain, alpha = grainAlpha)
        drawContent()
        if (texture > 0) drawRect(mesh, alpha = meshAlpha)
    }
}

// ── Hardware: scarce punctuation ─────────────────────────────────────────────

/**
 * A tap that inverts briefly, the way an e-ink screen acknowledges a touch. No ripple.
 * [label] is what TalkBack says for a key that is only a sign (‹, ✕).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tap(onLongClick: (() -> Unit)? = null, label: String? = null, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val ink = LocalInk.current
    return this
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .combinedClickable(interactionSource = src, indication = null, onLongClick = onLongClick, onClick = onClick)
        .drawWithContent {
            drawContent()
            if (pressed) drawRect(ink.ink.copy(alpha = 0.16f))
        }
}

val PanelShape = RoundedCornerShape(8.dp)

/** jkOS label tape: the one strip that names a panel. */
@Composable
fun Tape(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    val ink = LocalInk.current
    val bg = color ?: ink.ink
    val fg = if (bg.luminance() > 0.42f) Color(0xFF1C1408) else Color(0xFFEDE4CC)
    Box(modifier.background(bg, RoundedCornerShape(3.dp)).padding(horizontal = 10.dp, vertical = 5.dp)) {
        val v = LocalVoice.current
        T(text.uppercase(), size = 11.sp, color = fg, weight = v.labelWeight, family = v.label, spacing = 0.22.em, maxLines = 1, fx = Fx.Knockout)
    }
}

/** A bordered panel of card stock. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val ink = LocalInk.current
    Column(
        modifier
            .fillMaxWidth()
            .background(ink.card, PanelShape)
            .border(2.dp, ink.ink.copy(alpha = 0.82f), PanelShape)
            .padding(padding),
        content = content,
    )
}

/** Perforation: a dotted rule. */
@Composable
fun Perf(modifier: Modifier = Modifier, color: Color = LocalInk.current.faint) {
    Box(
        modifier.fillMaxWidth().height(2.dp).drawBehind {
            drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2),
                strokeWidth = size.height, pathEffect = PathEffect.dashPathEffect(floatArrayOf(size.height, size.height * 1.6f)))
        },
    )
}

/** One LED: marks THE live thing on a screen. */
@Composable
fun Led(on: Boolean, modifier: Modifier = Modifier, color: Color = LocalInk.current.ok) {
    val ink = LocalInk.current
    Box(
        modifier
            .size(9.dp)
            .background(if (on) color else ink.paper2, CircleShape)
            .border(1.5.dp, ink.ink.copy(alpha = 0.7f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {}
}

fun Color.argbInt(): Int = toArgb()
