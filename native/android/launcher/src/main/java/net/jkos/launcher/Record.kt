package net.jkos.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jkos.launcher.tonearm.Disc
import net.jkos.launcher.tonearm.Shelf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role as A11y
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.jkos.launcher.tonearm.Playing


/** The arm's room beside the disc, as a share of it. */
private const val ARM = 0.24f

/**
 * The record: the cover pressed as its label, and an arm that rests on it while it plays and lifts
 * off when it stops. On Home and in the crate it has no [arm]; there [mark] says that a tap plays it.
 * It never turns: Home stays still. Vinyl with an edge on Journal, set flush
 * into the screen on Deck. [size] is the disc's; the arm takes a quarter more to its right.
 */
@Composable
fun Record(art: ImageBitmap?, playing: Boolean, size: Dp, modifier: Modifier = Modifier, arm: Boolean = true, mark: Boolean = false) {
    val ink = LocalInk.current
    val dim by animateFloatAsState(if (mark) 1f else 0f, tween(200), label = "mark")
    val rest by animateFloatAsState(if (playing) 0f else 1f, tween(320), label = "arm")
    val disc = when { ink.deck && ink.dark -> Color(0xFF171A16); ink.deck -> ink.ink; ink.dark -> Color(0xFF14110D); else -> Color(0xFF2B251F) }
    val groove = if (ink.dark) Color.White.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.16f)
    val rim = if (ink.dark) ink.muted.copy(alpha = 0.65f) else disc
    val label = when { ink.deck && ink.dark -> lerp(ink.paper, ink.accent, 0.55f); ink.dark -> ink.fill(Pigment.Ochre); else -> ink.accent }
    // On moss the disc is the ink itself, so the arm is pale, with the ink round it.
    val moss = ink.deck && !ink.dark
    val metal = if (moss) Color(0xFFD9E2C4) else if (ink.deck) ink.ink else if (ink.dark) Color(0xFFCFC6B2) else Color(0xFF6E6355)
    Canvas(modifier.size(if (arm) size * (1 + ARM) else size, size)) {
        val d = this.size.height; val r = d / 2 - 1.dp.toPx(); val c = Offset(d / 2, d / 2)
        if (!ink.deck) for (i in 1..3) drawCircle(Color.Black.copy(alpha = if (ink.dark) 0.16f else 0.08f), r, c + Offset(0f, i * 0.9f.dp.toPx()))
        else drawCircle(Color.White.copy(alpha = if (ink.dark) 0.16f else 0.34f), r, c + Offset(0f, 1.dp.toPx()))
        drawCircle(disc, r, c)
        val inner = r * 0.66f
        listOf(0.92f, 0.83f, 0.74f).forEach { drawCircle(groove, r * it, c, style = Stroke(0.75f.dp.toPx())) }
        drawCircle(rim, r - 0.5f.dp.toPx(), c, style = Stroke(1.dp.toPx()))
        drawCircle(label, inner, c)
        if (art != null) clipPath(Path().apply { addOval(Rect(c, inner)) }) {
            val n = (inner * 2).toInt()
            drawImage(art, dstOffset = IntOffset((c.x - inner).toInt(), (c.y - inner).toInt()), dstSize = IntSize(n + 1, n + 1), filterQuality = FilterQuality.Medium)
        }
        drawCircle(Color.Black.copy(alpha = 0.35f), inner, c, style = Stroke(1.dp.toPx()))
        // A matte press, lit from above; on a Deck, the shade of the well it sits in.
        if (!ink.deck) drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent, Color.Black.copy(alpha = 0.14f))), r, c)
        if (dim < 1f) drawCircle(if (ink.dark) ink.paper else ink.card, r * 0.055f + 0.5f.dp.toPx(), c)
        if (dim > 0f) {
            drawCircle(Color.Black.copy(alpha = 0.42f * dim), inner, c)
            val t = r * 0.27f
            drawPath(Path().apply { moveTo(c.x - t * 0.75f, c.y - t); lineTo(c.x + t * 1.1f, c.y); lineTo(c.x - t * 0.75f, c.y + t); close() }, Color(0xFFF7F0DC).copy(alpha = dim))
        }
        if (!arm) return@Canvas

        // The arm: its pivot past the rim, its head on the outer grooves.
        val pivot = Offset(d + d * ARM * 0.46f, d * 0.14f)
        val head = Offset(d * 0.845f, d * 0.70f)
        rotate(-19f * rest, pivot) {
            val w = d * 0.036f
            if (!ink.deck) drawLine(Color.Black.copy(alpha = 0.28f), pivot + Offset(0f, w * 0.7f), head + Offset(0f, w * 0.7f), w, StrokeCap.Round)
            val along = (head - pivot) / (head - pivot).getDistance(); val line = 1.dp.toPx()
            if (moss) {
                drawLine(ink.ink, pivot, head, w + line * 2, StrokeCap.Round)
                drawLine(ink.ink, head - along * (d * 0.05f + line), head + along * (d * 0.045f + line), w * 2.5f + line * 2)
            }
            drawLine(metal, pivot, head, w, StrokeCap.Round)
            drawLine(metal, head - along * (d * 0.05f), head + along * (d * 0.045f), w * 2.5f)
        }
        if (moss) drawCircle(ink.ink, d * 0.062f + 1.dp.toPx(), pivot)
        drawCircle(metal, d * 0.062f, pivot)
        drawCircle(if (ink.dark) Color.Black.copy(alpha = 0.55f) else if (moss) ink.ink else Color.White.copy(alpha = 0.45f), d * 0.024f, pivot)
    }
}

enum class Press { Previous, Play, Pause, Next }

/** A player's key: a full touch target round a plain cut shape. */
@Composable
fun TransportKey(what: Press, mark: Dp = 18.dp, width: Dp = 48.dp, align: Alignment = Alignment.Center, height: Dp = 48.dp, dim: Boolean = false, onClick: () -> Unit) {
    val name = when (what) { Press.Previous -> "Previous"; Press.Play -> "Play"; Press.Pause -> "Pause"; Press.Next -> "Next" }
    val color = LocalInk.current.ink.copy(alpha = if (dim) 0.3f else 1f)
    Box(Modifier.size(width, height).semantics { role = A11y.Button }.tap(label = name, onClick = onClick), contentAlignment = align) {
        Canvas(Modifier.size(mark)) {
            val w = size.width; val h = size.height
            fun tri(x: Float, to: Float) = drawPath(Path().apply { moveTo(x, 0f); lineTo(to, h / 2); lineTo(x, h); close() }, color)
            when (what) {
                Press.Play -> tri(w * 0.1f, w)
                Press.Pause -> listOf(0.12f, 0.62f).forEach { drawRect(color, Offset(w * it, 0f), Size(w * 0.26f, h)) }
                Press.Next -> { tri(0f, w * 0.78f); drawRect(color, Offset(w * 0.8f, 0f), Size(w * 0.18f, h)) }
                Press.Previous -> { tri(w, w * 0.22f); drawRect(color, Offset(w * 0.02f, 0f), Size(w * 0.18f, h)) }
            }
        }
    }
}

/**
 * The record beside the clock, always there: the disc on the right edge, what's on it to its left,
 * and back and skip under that. A tap plays and pauses, a swipe up or down goes through the
 * favorites, a hold opens them. It has [room] dp across and [high] down, and must not be taller
 * than the clock. Where the hour leaves too little room for words, the disc stands alone.
 */
@Composable
internal fun MastheadPlayer(p: Playing, shelf: Shelf, room: Float, high: Dp, act: HomeActions) {
    val ink = LocalInk.current
    val haptics = LocalHapticFeedback.current
    val actions by rememberUpdatedState(act)
    val scope = rememberCoroutineScope()
    val disc = minOf(75.dp, high - 6.dp)
    val pitch = with(LocalDensity.current) { (disc + 14.dp).toPx() }
    // The one that's on, if it's no favorite, stands before them all.
    val on = shelf.discs.indexOfFirst { it.fav.id == shelf.on }
    val ring: List<Disc?> = if (on >= 0) shelf.discs else listOf<Disc?>(null) + shelf.discs
    val home = maxOf(on, 0)
    var picked by remember { mutableStateOf<String?>(null) }
    var held by remember { mutableStateOf(false) }
    var stepped by remember { mutableStateOf(false) }
    val slide = remember { Animatable(0f) }
    val at = picked?.let { id -> ring.indexOfFirst { it?.fav?.id == id } }?.takeIf { it >= 0 } ?: home
    val here by rememberUpdatedState(at)
    val live by rememberUpdatedState(ring)
    fun step(by: Int) { stepped = true; picked = (here + by).mod(live.size).let { live[it]?.fav?.id }; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    // Let go, and left alone a moment: it starts. Back at the one that's on, nothing does.
    LaunchedEffect(picked, held) {
        if (held || picked == null) return@LaunchedEffect
        delay(650)
        live.firstOrNull { it?.fav?.id == picked }?.takeIf { here != home }?.let { actions.start(it.fav) }
        picked = null
    }
    val choosing = held || picked != null
    // The favorite's own name until its first song is heard.
    fun own(i: Int) = i == home && shelf.starting == null || ring[i] == null
    val title = if (own(at)) p.title else ring[at]!!.title
    val under = if (own(at)) p.artist else ring[at]!!.under
    val words = room >= 140
    val beside = minOf(room - disc.value - 12, 140f)

    Row(Modifier.offset(y = (-3).dp).height(high), verticalAlignment = Alignment.CenterVertically) {
        if (words) Column(Modifier.width(beside.dp), horizontalAlignment = Alignment.End) {
            // Over the small AM or PM there is nothing: the words may run on above it.
            Column(Modifier.wrapContentWidth(Alignment.End, unbounded = true).widthIn(max = (beside + 30).dp).tap(onClick = act::player), horizontalAlignment = Alignment.End) {
                T(title, size = 14.sp, maxLines = 1, role = Role.Title, fx = Fx.Press, lineHeight = 17.sp, align = TextAlign.End)
                if (LocalDensity.current.fontScale <= 1.15f && under.isNotBlank()) T(under, size = 12.sp, maxLines = 1, color = ink.muted, lineHeight = 15.sp, align = TextAlign.End)
            }
            val key = minOf(38f, beside / 2).dp
            Row {
                TransportKey(Press.Previous, 15.dp, width = key, align = Alignment.CenterEnd, height = 40.dp, dim = choosing) { act.music("previous") }
                TransportKey(Press.Next, 15.dp, width = key, align = Alignment.CenterEnd, height = 40.dp, dim = choosing) { act.music("next") }
            }
        }
        if (words) Spacer(Modifier.width(12.dp))
        Box(
            Modifier.width(disc).fillMaxHeight()
                .draggable(
                    rememberDraggableState { dy ->
                        scope.launch {
                            var to = slide.value + dy
                            if (to < -pitch / 2) { to += pitch; step(1) } else if (to > pitch / 2) { to -= pitch; step(-1) }
                            slide.snapTo(to)
                        }
                    },
                    Orientation.Vertical, enabled = ring.size > 1,
                    onDragStarted = { held = true; stepped = false },
                    onDragStopped = { v ->
                        // A short swipe is enough for one; a flick goes one further than the finger did.
                        val y = slide.value; val little = if (stepped) pitch else pitch * 0.12f
                        if (y < 0 && (y < -little || v < -pitch * 4)) { slide.snapTo(y + pitch); step(1) }
                        else if (y > 0 && (y > little || v > pitch * 4)) { slide.snapTo(y - pitch); step(-1) }
                        held = false
                        slide.animateTo(0f, tween(180))
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.matchParentSize().clipToBounds(), contentAlignment = Alignment.Center) {
                for (k in -1..1) {
                    if (k != 0 && (ring.size < 2 || slide.value * k >= 0f)) continue
                    val i = (at + k).mod(ring.size)
                    Record(if (own(i)) p.art else ring[i]!!.cover, false, disc, Modifier.graphicsLayer { translationY = slide.value + k * pitch },
                        arm = false, mark = k == 0 && own(i) && !p.playing && !choosing)
                }
            }
            Box(Modifier.size(disc).clip(CircleShape).semantics {
                role = A11y.Button
                stateDescription = if (p.playing) "Playing" else "Paused"
                customActions = listOf(CustomAccessibilityAction("Favorites") { act.favorites(); true }) +
                    if (ring.size > 1) listOf(CustomAccessibilityAction("Next favorite") { step(1); true }, CustomAccessibilityAction("Previous favorite") { step(-1); true }) else emptyList()
            }.tap(onLongClick = act::favorites, label = "$title, $under") { act.music("toggle") })
            // Where you are among them, in the margin.
            val seen by animateFloatAsState(if (choosing) 1f else 0f, tween(if (choosing) 80 else 400), label = "dots")
            if (seen > 0f) Canvas(Modifier.align(Alignment.CenterEnd).offset(x = 11.dp).size(4.dp, disc).graphicsLayer { alpha = seen }) {
                val r = 2.dp.toPx(); val gap = minOf(9.dp.toPx(), size.height / ring.size); val long = minOf(7.dp.toPx(), gap)
                val top = size.height / 2 - gap * (ring.size - 1) / 2
                ring.indices.forEach { i ->
                    val y = top + gap * i
                    if (i == at) drawLine(ink.accent, Offset(r, y - long / 2), Offset(r, y + long / 2), r * 2, StrokeCap.Round)
                    else drawCircle(ink.muted, r * 0.8f, Offset(r, y))
                }
            }
        }
    }
}
