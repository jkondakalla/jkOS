package net.jkos.kouros

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.jkos.app.alpha.Load
import net.jkos.app.alpha.kouros.Covers
import net.jkos.app.alpha.kouros.Track
import net.jkos.app.alpha.kouros.durationMs
import net.jkos.app.alpha.kouros.formatTime

val Edge = 20.dp
private val ArtShape = RoundedCornerShape(8.dp)

// ── cover art, and the colour a page takes from it ─────────────────────────────

/** Which picture: a track's cover, or a book's. */
data class Cover(val id: Long, val book: Boolean = false)

/** The two sizes art is decoded at: in a list, and as the subject of a page. */
private const val SMALL = 320
private const val LARGE = 960

@Composable
private fun rememberCover(cover: Cover?, large: Boolean): Bitmap? {
    var bmp by remember(cover, large) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(cover, large) { if (cover != null) bmp = Covers.load(cover.id, if (large) LARGE else SMALL, cover.book) }
    return bmp
}

@Composable
fun Art(cover: Cover?, modifier: Modifier, shape: Shape = ArtShape, large: Boolean = false, book: Boolean = cover?.book == true) {
    val bmp = rememberCover(cover, large)
    // The small one stands in while the large one is fetched, so a page never opens on a hole.
    val stand = if (large && bmp == null) rememberCover(cover, false) else null
    val shown = bmp ?: stand
    Box(modifier.clip(shape).background(Brush.linearGradient(listOf(Ink.raised, Ink.card))), contentAlignment = Alignment.Center) {
        if (shown != null) Image(remember(shown) { shown.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(if (book) Glyphs.Book else Glyphs.Note, null, Modifier.fillMaxSize(0.34f), tint = Ink.line)
    }
}

private val tints = HashMap<Cover, Color>()

/** The page colour of [cover] ([Tint]), easing in when it is known. */
@Composable
fun rememberTint(cover: Cover?): Color {
    var tint by remember { mutableStateOf(tints[cover] ?: Color(Tint.NEUTRAL)) }
    LaunchedEffect(cover) {
        if (cover == null) { tint = Color(Tint.NEUTRAL); return@LaunchedEffect }
        tint = tints[cover] ?: Covers.load(cover.id, SMALL, cover.book)?.let { b ->
            val s = Bitmap.createScaledBitmap(b, 40, 40, true)
            Color(Tint.of(IntArray(1600).also { s.getPixels(it, 0, 40, 0, 0, 40, 40) }))
        }?.also { tints[cover] = it } ?: Color(Tint.NEUTRAL)
    }
    return animateColorAsState(tint, tween(600), label = "tint").value
}

/** The cover itself, out of focus and dimmed: the ground of the player. A tiny copy stretched
 *  smooth, which is the blur every phone can draw. */
@Composable
fun BlurredArt(cover: Cover?, tint: Color, modifier: Modifier) {
    val bmp = rememberCover(cover, false)
    val tiny = remember(bmp) { bmp?.let { Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(it, 6, 6, true), 48, 48, true).asImageBitmap() } }
    Box(modifier.background(lerp(tint, Ink.ground, 0.45f))) {
        if (tiny != null) Image(tiny, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.75f)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Ink.ground.copy(alpha = 0.35f), 0.5f to Ink.ground.copy(alpha = 0.5f), 1f to Ink.ground.copy(alpha = 0.86f))))
    }
}

// ── touch ──────────────────────────────────────────────────────────────────────

/** A press gives a little, and springs back. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.press(onLongClick: (() -> Unit)? = null, enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) 0.97f else 1f, label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (down) 0.8f else 1f }
        .combinedClickable(source, null, enabled = enabled, role = role, onLongClick = onLongClick, onClick = onClick)
}

@Composable
fun IconKey(glyph: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = Ink.text, size: Dp = 24.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.size(48.dp).press(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(glyph, label, Modifier.size(size), tint = if (enabled) tint else tint.copy(alpha = 0.3f))
    }
}

/** The one loud thing on a page: play, in the person's accent. */
@Composable
fun PlayKey(playing: Boolean, size: Dp = 56.dp, color: Color = LocalAccent.current, busy: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(size).press(onClick = onClick).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        if (busy) CircularProgressIndicator(Modifier.size(size * 0.42f), color = Ink.ground, strokeWidth = 2.5.dp)
        else Icon(if (playing) Glyphs.Pause else Glyphs.Play, if (playing) "Pause" else "Play", Modifier.size(size * 0.52f), tint = Ink.ground)
    }
}

@Composable
fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label, Modifier.press(onClick = onClick, role = Role.Tab).clip(CircleShape).background(if (on) LocalAccent.current else Ink.raised).padding(horizontal = 16.dp, vertical = 9.dp),
        style = Type.label.copy(color = if (on) Ink.ground else Ink.text), maxLines = 1,
    )
}

/** A word that does something, where a filled button would shout. */
@Composable
fun Word(label: String, modifier: Modifier = Modifier, color: Color = LocalAccent.current, onClick: () -> Unit) {
    Text(label, modifier.press(onClick = onClick).padding(horizontal = 4.dp, vertical = 12.dp), style = Type.label.copy(color = color), maxLines = 1)
}

// ── text ───────────────────────────────────────────────────────────────────────

@Composable
fun Line(text: String, style: TextStyle, modifier: Modifier = Modifier, lines: Int = 1, align: TextAlign? = null) {
    Text(text, modifier, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = align)
}

@Composable
fun Head(title: String, sub: String? = null) {
    Column(Modifier.padding(start = Edge, end = Edge, top = 30.dp, bottom = 12.dp)) {
        Line(title, Type.head)
        if (!sub.isNullOrEmpty()) Line(sub, Type.sub)
    }
}

// ── things in rails and lists ──────────────────────────────────────────────────

@Composable
fun Rail(gap: Dp = 14.dp, content: LazyListScope.() -> Unit) {
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = Edge), horizontalArrangement = Arrangement.spacedBy(gap), content = content)
}

/** A sleeve with its name under it. */
@Composable
fun Tile(cover: Cover?, title: String, sub: String?, width: Dp? = 148.dp, shape: Shape = ArtShape, book: Boolean = false, center: Boolean = false, onClick: () -> Unit) {
    val w = if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()
    Column(w.press(onClick = onClick), horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
        Art(cover, if (width != null) Modifier.size(width) else Modifier.fillMaxWidth().aspectRatio(1f), shape, book = book)
        Spacer(Modifier.height(9.dp))
        Line(title, Type.label)
        if (!sub.isNullOrEmpty()) Line(sub, Type.sub)
    }
}

@Composable
fun TrackRow(t: Track, current: Boolean, playing: Boolean, number: Int? = null, sub: String? = t.artist ?: t.albumArtist, modifier: Modifier = Modifier, inset: Dp = Edge, onMore: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().press(onLongClick = onMore, onClick = onClick).padding(start = inset, end = 6.dp).height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) Box(Modifier.width(34.dp)) {
            if (current) Bars(playing) else Line("$number", Type.mono.copy(color = Ink.faint))
        } else {
            Box(contentAlignment = Alignment.Center) {
                Art(if (t.hasCover) Cover(t.id) else null, Modifier.size(48.dp), RoundedCornerShape(6.dp))
                if (current) Box(Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(Ink.ground.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) { Bars(playing) }
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Line(t.title, if (current) Type.row.copy(color = LocalAccent.current) else Type.row)
            if (!sub.isNullOrEmpty()) Line(sub, Type.sub)
        }
        if (number != null) Text(formatTime(t.durationMs), Modifier.padding(start = 10.dp), style = Type.mono.copy(color = Ink.faint))
        if (onMore != null) IconKey(Glyphs.More, "More about ${t.title}", tint = Ink.faint, size = 20.dp, onClick = onMore) else Spacer(Modifier.width(14.dp))
    }
}

/** Three bars that move while the song does. */
@Composable
fun Bars(moving: Boolean) {
    val beat = rememberInfiniteTransition(label = "bars")
    Row(Modifier.size(16.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        for ((i, ms) in listOf(420, 610, 510).withIndex()) {
            val h by beat.animateFloat(0.3f, 1f, infiniteRepeatable(tween(ms, easing = LinearEasing), RepeatMode.Reverse), label = "bar$i")
            Box(Modifier.weight(1f).fillMaxHeight(if (moving) h else 0.35f).clip(RoundedCornerShape(1.dp)).background(LocalAccent.current))
        }
    }
}

@Composable
fun Meter(fraction: Float, modifier: Modifier = Modifier, color: Color = LocalAccent.current) {
    Box(modifier.height(3.dp).clip(CircleShape).background(Ink.text.copy(alpha = 0.16f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(color))
    }
}

// ── loading ────────────────────────────────────────────────────────────────────

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(horizontal = Edge, vertical = 12.dp), style = Type.sub)

/** [content] once it is there; until then a quiet wheel, or what went wrong and a way to try again. */
@Composable
fun <T> Whole(state: Load<T>, retry: () -> Unit, content: @Composable (T) -> Unit) {
    when (state) {
        is Load.Ready -> content(state.value)
        Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), color = Ink.faint, strokeWidth = 2.dp) }
        is Load.Failed -> Column(Modifier.fillMaxSize().padding(40.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(state.message, style = Type.sub, textAlign = TextAlign.Center)
            Word("Try again", onClick = retry)
        }
    }
}
