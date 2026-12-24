package net.jkos.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.roundToInt
import net.jkos.launcher.jkos.Story

/** The list that a hold on the headline lets down, and which of its stories is unfolded. */
@Stable
internal class NewsPeek {
    var open by mutableStateOf(false)
    /** As they were when it opened: a new headline coming in must not move them. */
    var stories by mutableStateOf<List<Story>>(emptyList())
    var on by mutableIntStateOf(0)
    /** The masthead's rule in the root, in pixels: the list hangs from it. */
    var rule by mutableStateOf(Rect.Zero)
    /** What the list last had room for, and how high its stories are together with the shortest unfolded, in pixels. */
    var fits = 1
    var high = 1f
    /** The heading over them. */
    var head = 0f

    fun show(all: List<Story>) { stories = all; on = 0; open = true }

    /**
     * The story at [y] from the first one's top. Each has an equal share of the height, taken with the
     * shortest one unfolded, and so the unfolded one is always the one under the finger, however high it is.
     */
    fun at(y: Float): Int { val n = minOf(fits, stories.size); return if (n < 1) 0 else (y / high * n).toInt().coerceIn(0, n - 1) }
}

/** A tap opens the article; a hold lets the list down, and the same finger goes on into it. A swipe is left to Home. */
internal fun Modifier.newsTouch(all: List<Story>, peek: NewsPeek, open: () -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val ink = LocalInk.current
    val list by rememberUpdatedState(all); val tapped by rememberUpdatedState(open)
    var pressed by remember { mutableStateOf(false) }
    val top = remember { floatArrayOf(0f) }
    onGloballyPositioned { top[0] = it.positionInRoot().y }
        .drawWithContent { drawContent(); if (pressed) drawRect(ink.ink.copy(alpha = 0.16f)) }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(); down.consume()
                pressed = true
                var held = false; var up = false
                try {
                    withTimeout(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (c.isConsumed) break
                            if (!c.pressed) { c.consume(); up = true; break }
                            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                        }
                    }
                } catch (_: PointerEventTimeoutCancellationException) { held = true } finally { pressed = false }
                if (up) tapped()
                if (!held || list.isEmpty()) return@awaitEachGesture
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                peek.show(list)
                var been = false
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (c.isConsumed) break
                    c.consume()
                    val y = top[0] + c.position.y - peek.rule.bottom
                    // Let go in the list it stays, to be read; back up on the line, it closes.
                    if (!c.pressed) { if (been && y < 0) peek.open = false; break }
                    if (y > 0) been = true
                    peek.at(y - peek.head).let { if (it != peek.on) { peek.on = it; haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
                }
            }
        }
}

/** In dp: the paper a folded story has round its line, and an unfolded one over and under its words. */
private const val ROOM = 15f
private const val PAD = 9f

/**
 * The day's top stories on a sheet of Today's own make, drawn out from under the masthead's rule. One
 * is unfolded; a finger drawn down or up goes through them. A tap unfolds one, a tap on the unfolded
 * one opens its article, and a tap beside the sheet, Back or coming home closes it.
 */
@Composable
internal fun NewsList(peek: NewsPeek, m: HomeModel, act: HomeActions) {
    val p by animateFloatAsState(if (peek.open) 1f else 0f, tween(if (peek.open) 280 else 200, easing = FastOutSlowInEasing), label = "news")
    LaunchedEffect(m.visit) { peek.open = false }
    val gone by remember { derivedStateOf { p == 0f } }
    if (gone && !peek.open) return
    BackHandler(peek.open) { peek.open = false }
    val ink = LocalInk.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val l = Lines(with(density) { 16.sp.toDp().value / 16f })
    var origin by remember { mutableStateOf(Offset.Zero) }
    fun go(i: Int) { if (i != peek.on) { peek.on = i; haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
    BoxWithConstraints(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
            .drawWithContent {
                // What is under it steps back, and it comes out from under the rule.
                val y = peek.rule.bottom - origin.y
                drawRect(ink.paper.copy(alpha = 0.78f * p), Offset(0f, y), Size(size.width, size.height - y))
                clipRect(top = y) { this@drawWithContent.drawContent() }
            }
            .then(if (peek.open) Modifier.pointerInput(Unit) { detectTapGestures { peek.open = false } } else Modifier),
    ) {
        val top = with(density) { (peek.rule.bottom - origin.y).toDp() }
        val room = maxHeight - top - with(density) { WindowInsets.safeDrawing.getBottom(this).toDp() } - 12.dp
        val head = (CARD_PAD + l.eventsHead).dp
        SideEffect { peek.head = with(density) { head.toPx() } }
        Column(
            Modifier.offset(x = with(density) { (peek.rule.left - origin.x).toDp() }, y = top).width(with(density) { peek.rule.width.toDp() })
                .graphicsLayer { translationY = (p - 1f) * (size.height + 12.dp.toPx()) }
                .drawBehind {
                    // Its upper end stays under the rule, so it has no edge there.
                    val r = CornerRadius(8.dp.toPx()); val up = 24.dp.toPx(); val b = 1.dp.toPx()
                    for (i in 1..6) drawRoundRect((if (ink.dark) Color.Black else ink.ink).copy(alpha = 0.045f), Offset(0f, i * 1.7f.dp.toPx() - up), Size(size.width, size.height + up), r)
                    drawRoundRect(ink.card, Offset(0f, -up), Size(size.width, size.height + up), r)
                    drawRoundRect(ink.ink.copy(alpha = 0.82f), Offset(b, -up), Size(size.width - 2 * b, size.height + up - b), r, style = Stroke(2 * b))
                }
                .pointerInput(Unit) {
                    var y = 0f
                    // From the unfolded one on, wherever the finger came down.
                    detectVerticalDragGestures(onDragStart = { y = (peek.on + 0.5f) * peek.high / minOf(peek.fits, peek.stories.size).coerceAtLeast(1) }) { c, by ->
                        c.consume(); y = (y + by).coerceIn(0f, peek.high); go(peek.at(y))
                    }
                },
        ) {
            Row(Modifier.fillMaxWidth().height(head), verticalAlignment = Alignment.CenterVertically) {
                Eyebrow("Top stories", Modifier.padding(start = CARD_PAD.dp))
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxHeight().tap(label = "All the news") { peek.open = false; act.news() }.padding(horizontal = CARD_PAD.dp), contentAlignment = Alignment.Center) {
                    Eyebrow("All news ›", color = ink.accent)
                }
            }
            Stories(peek, m.now, room - head - CARD_PAD.dp, l) { i -> if (i == peek.on) { peek.open = false; act.article(peek.stories[i].url) } else go(i) }
            Spacer(Modifier.height((CARD_PAD - 4).dp))
        }
    }
}

/**
 * The stories, one unfolded. All of them are laid out whole from the start, and only uncovered: no
 * word moves to another line on the way. The place that is unfolded slides as one number, so what one
 * story gives up the next takes, and the light glides from one to the other.
 */
@Composable
private fun Stories(peek: NewsPeek, now: Long, room: Dp, l: Lines, tap: (Int) -> Unit) {
    val ink = LocalInk.current
    val at = animateFloatAsState(peek.on.toFloat(), spring(dampingRatio = 0.9f, stiffness = 520f), label = "story")
    fun part(i: Int) = (1f - abs(at.value - i)).coerceIn(0f, 1f)
    val line = with(LocalDensity.current) { 22.sp.toPx() }
    val low = with(LocalDensity.current) { ROOM.dp.toPx() } + line
    val stories = peek.stories
    /** How high each is unfolded, from the last measuring. */
    val highs = remember(stories) { FloatArray(stories.size) }
    /** The light's height where it is now: on its way it is between the two. */
    fun lit(): Float { val i = at.value.toInt().coerceIn(0, highs.lastIndex); return lerp(highs[i], highs[minOf(i + 1, highs.lastIndex)], (at.value - i).coerceIn(0f, 1f)) }
    Layout(
        modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_PAD.dp).drawBehind {
            // As a lit line of Today.
            val out = 8.dp.toPx()
            drawRoundRect(ink.accent.copy(alpha = 0.2f), Offset(-out, at.value * low), Size(size.width + out * 2, lit()), CornerRadius(6.dp.toPx()))
        },
        content = {
            stories.forEachIndexed { i, s ->
                val hush = Modifier.clearAndSetSemantics {}
                T(short(s.at, now), hush, size = 14.sp, lineHeight = 22.sp, color = ink.muted, maxLines = 1, role = Role.Readout)
                // Whole, in its lines: only seen as it is uncovered.
                T(s.title, hush.drawWithContent {
                    val t = part(i); val side = 12.dp.toPx()
                    if (t > 0f) clipRect(-side, -side, size.width + side, line + (size.height + side - line) * t) { this@drawWithContent.drawContent() }
                }, size = 16.sp, lineHeight = 22.sp, maxLines = 3, role = Role.Title, fx = Fx.Press)
                // Folded, on one line that runs out softly at the edge, as the headline above does. Its first words lie on the other's.
                var wide by remember { mutableIntStateOf(0) }
                Box(hush.fillMaxWidth().graphicsLayer { alpha = 1f - part(i); compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                    drawContent()
                    if (wide > size.width) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - 44.dp.toPx(), size.width), blendMode = BlendMode.DstIn)
                }) {
                    T(s.title, Modifier.wrapContentWidth(Alignment.Start, unbounded = true).onSizeChanged { wide = it.width }, size = 16.sp, lineHeight = 22.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
                }
                // They come once there is room, and up with the story's lower edge: never over the next one.
                val fades = hush.graphicsLayer { val t = part(i); alpha = ((t - 0.65f) / 0.35f).coerceIn(0f, 1f); translationY = (t - 1f) * (highs[i] - low) }
                T(s.summary, fades, size = 14.sp, lineHeight = 20.sp, maxLines = 3)
                Row(fades.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    T(s.source, size = 13.sp, weight = FontWeight.SemiBold, color = ink.accent, maxLines = 1)
                    if (s.sources > 1) T(" · ${s.sources} outlets", size = 13.sp, color = ink.muted, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Eyebrow("Read ›", color = ink.accent)
                }
                val on = i == peek.on
                Box(Modifier.semantics {
                    contentDescription = listOf(s.title, s.source, s.summary.takeIf { on }.orEmpty()).filter { it.isNotBlank() }.joinToString(". ")
                    selected = on
                }.clickable(remember { MutableInteractionSource() }, null, onClickLabel = if (on) "Read it" else "Unfold") { tap(i) })
            }
        },
    ) { all, c ->
        val w = c.maxWidth; val left = ((4 + 38 * l.fs).dp).roundToPx(); val pad = PAD.dp.toPx(); val gap = 5.dp.toPx(); val half = ROOM.dp.toPx() / 2
        val free = c.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
        val text = free.copy(maxWidth = w - left)
        val rows = all.chunked(6).map { r -> r.take(5).mapIndexed { k, it -> it.measure(if (k == 0) free else text) } }
        rows.forEachIndexed { i, (_, title, _, about, foot) -> highs[i] = pad * 2 + title.height + gap * 1.4f + foot.height + if (stories[i].summary.isBlank()) 0f else about.height + gap }
        val n = (((room.toPx() - (highs.maxOrNull() ?: 0f)) / low).toInt() + 1).coerceIn(1, rows.size.coerceAtLeast(1))
        peek.fits = n; peek.high = low * (n - 1) + (highs.take(n).minOrNull() ?: 0f)
        val keys = all.chunked(6).take(n).mapIndexed { i, r -> r[5].measure(Constraints.fixed(w, (if (i == peek.on) highs[i] else low).roundToInt())) }
        layout(w, (low * (n - 1) + if (rows.isEmpty()) 0f else lit()).roundToInt()) {
            var y = 0f
            rows.take(n).forEachIndexed { i, (age, title, one, about, foot) ->
                val t = part(i); val first = (y + half + (pad - half) * t).roundToInt()
                // On the headline's own line, whatever the two faces' measures.
                age.place(0, first + title[FirstBaseline] - age[FirstBaseline])
                title.place(left, first); if (t < 1f) one.place(left, first)
                if (t > 0f) {
                    val under = first + title.height + gap
                    if (stories[i].summary.isNotBlank()) about.place(left, under.roundToInt())
                    foot.place(left, (first - pad + highs[i] - pad - foot.height).roundToInt())
                }
                keys[i].place(0, (i * low + if (i > peek.on) highs[peek.on.coerceAtMost(n - 1)] - low else 0f).roundToInt())
                y += low + (highs[i] - low) * t
            }
        }
    }
}

/** "9m", "2h": how old a story is, as narrow as Today's times. */
private fun short(at: Long, now: Long): String = ((now - at) / 60_000).let { if (it < 1) "now" else if (it < 60) "${it}m" else "${it / 60}h" }
