package net.jkos.launcher

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    /** What the list last had room for, and how high its stories are together, in pixels. */
    var fits = 1
    var high = 1f

    fun show(all: List<Story>) { stories = all; on = 0; open = true }

    /**
     * The story at [y] from the list's top. Each has an equal share of the whole height, and so the
     * unfolded one is always the one under the finger, wherever the others have moved to.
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
                    peek.at(y).let { if (it != peek.on) { peek.on = it; haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
                }
            }
        }
}

/** At the usual text size, in dp: a folded story, the unfolded one, and the way to the rest. */
private const val FOLDED = 44f
private const val UNFOLDED = 178f
private const val REST = 46f

/**
 * The day's top stories, hung from the masthead's rule over the rest of Home. One is unfolded; a
 * finger drawn down or up goes through them. A tap unfolds one, a tap on the unfolded one opens its
 * article, and a tap beside the list, Back or coming home closes it.
 */
@Composable
internal fun NewsList(peek: NewsPeek, m: HomeModel, act: HomeActions) {
    val p by animateFloatAsState(if (peek.open) 1f else 0f, tween(if (peek.open) 260 else 180, easing = FastOutSlowInEasing), label = "news")
    LaunchedEffect(m.visit) { peek.open = false }
    if (p == 0f && !peek.open) return
    BackHandler(peek.open) { peek.open = false }
    val ink = LocalInk.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val fs = with(density) { 16.sp.toDp().value / 16f }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
            // What is under it steps back.
            .drawBehind { val y = peek.rule.bottom - origin.y; drawRect(ink.paper.copy(alpha = 0.72f * p), Offset(0f, y), Size(size.width, size.height - y)) }
            .then(if (peek.open) Modifier.pointerInput(Unit) { detectTapGestures { peek.open = false } } else Modifier),
    ) {
        val top = with(density) { (peek.rule.bottom - origin.y).toDp() }
        val room = maxHeight - top - with(density) { WindowInsets.safeDrawing.getBottom(this).toDp() } - 12.dp
        val fits = (((room.value - (UNFOLDED + REST) * fs) / (FOLDED * fs)).toInt() + 1).coerceAtLeast(1)
        val stories = peek.stories.take(fits)
        val high = (FOLDED * (stories.size - 1) + UNFOLDED) * fs
        SideEffect { peek.fits = fits; peek.high = with(density) { high.dp.toPx() } }
        val shape = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
        fun go(i: Int) { if (i != peek.on) { peek.on = i; haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) } }
        Column(
            Modifier.offset(x = with(density) { (peek.rule.left - origin.x).toDp() }, y = top).width(with(density) { peek.rule.width.toDp() })
                .drawWithContent { clipRect(-20.dp.toPx(), 0f, size.width + 20.dp.toPx(), (size.height + 12.dp.toPx()) * p) { this@drawWithContent.drawContent() } }
                .drawBehind { for (i in 1..5) drawRoundRect((if (ink.dark) Color.Black else ink.ink).copy(alpha = 0.05f), Offset(0f, i * 1.6f.dp.toPx()), size, CornerRadius(8.dp.toPx())) }
                .background(ink.card, shape).border(2.dp, ink.ink.copy(alpha = 0.82f), shape)
                .pointerInput(Unit) {
                    var y = 0f
                    // From the unfolded one on, wherever the finger came down.
                    detectVerticalDragGestures(onDragStart = { y = (peek.on + 0.5f) * peek.high / minOf(peek.fits, peek.stories.size).coerceAtLeast(1) }) { c, by ->
                        c.consume(); y = (y + by).coerceIn(0f, peek.high); go(peek.at(y))
                    }
                },
        ) {
            Column(Modifier.fillMaxWidth().height(high.dp).clipToBounds()) {
                stories.forEachIndexed { i, s ->
                    StoryRow(s, i == peek.on.coerceAtMost(stories.lastIndex), i > 0, m.now, fs) { if (i == peek.on) { peek.open = false; act.article(s.url) } else go(i) }
                }
            }
            Perf(Modifier.padding(horizontal = 16.dp))
            Box(Modifier.fillMaxWidth().height((REST * fs - 2).dp).tap { peek.open = false; act.news() }.padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                T("All the news ›", size = 14.sp, weight = FontWeight.SemiBold, color = ink.accent, maxLines = 1)
            }
        }
    }
}

/** One story: its headline on one line, and unfolded the whole of it, who has it, and what it is about. */
@Composable
private fun StoryRow(s: Story, on: Boolean, line: Boolean, now: Long, fs: Float, tap: () -> Unit) {
    val ink = LocalInk.current
    val p by animateFloatAsState(if (on) 1f else 0f, tween(170, easing = FastOutSlowInEasing), label = "story")
    Box(
        Modifier.fillMaxWidth().height(((FOLDED + (UNFOLDED - FOLDED) * p) * fs).dp).clipToBounds()
            .drawBehind {
                if (line) drawLine(ink.faint.copy(alpha = 0.5f), Offset(16.dp.toPx(), 0f), Offset(size.width - 16.dp.toPx(), 0f), 1.dp.toPx())
                drawRect(ink.accent.copy(alpha = 0.10f * p))
                drawRect(ink.accent.copy(alpha = p), size = Size(5.dp.toPx(), size.height))
            }
            .tap(onClick = tap),
    ) {
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).padding(start = 16.dp, end = 16.dp, top = (11 * fs).dp)) {
            T(s.title, size = 17.sp, lineHeight = 22.sp, weight = FontWeight.SemiBold, maxLines = if (on) 3 else 1, role = Role.Title)
            if (p > 0f) Column(Modifier.graphicsLayer { alpha = p }) {
                T(listOfNotNull(s.source, age(s.at, now), if (s.sources > 1) "${s.sources} outlets" else null).joinToString(" · "),
                    Modifier.padding(top = 5.dp), size = 13.sp, weight = FontWeight.SemiBold, color = ink.accent, maxLines = 1)
                T(s.summary.ifBlank { "Tap to read it at ${s.source}" }, Modifier.padding(top = 5.dp),
                    size = 14.sp, lineHeight = 20.sp, color = if (s.summary.isBlank()) ink.muted else ink.ink, maxLines = 3)
            }
        }
    }
}

private fun age(at: Long, now: Long): String = if (now - at < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString().lowercase()
