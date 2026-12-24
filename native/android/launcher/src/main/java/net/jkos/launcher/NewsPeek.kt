package net.jkos.launcher

import android.text.format.DateUtils
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import net.jkos.launcher.jkos.Story

/** The headlines under a held finger: as many places side by side as there are stories, across the whole masthead. */
@Stable
internal class NewsPeek {
    var open by mutableStateOf(false)
    /** As they were when the hold began: a new headline coming in must not move them. Kept while the card closes. */
    var stories by mutableStateOf<List<Story>>(emptyList())
    var on by mutableIntStateOf(0)
    /** The masthead's own left edge and width in the root, in pixels. */
    var left = 0f
    var wide = 1f

    fun place(x: Float, n: Int) = ((x - left) / wide * n).toInt().coerceIn(0, n - 1)

    fun begin(now: Story, all: List<Story>, x: Float) {
        val i = all.indexOfFirst { it.id == now.id }
        val l = if (i < 0) listOf(now) + all.dropLast(1) else all
        on = place(x, l.size)
        stories = turned(l, maxOf(i, 0), on)
        open = true
    }
}

/** [l] turned round until the one at [from] stands at [to]: the headline is under the finger wherever that came down. */
internal fun <T> turned(l: List<T>, from: Int, to: Int): List<T> = List(l.size) { l[(it - to + from).mod(l.size)] }

/**
 * A tap opens the article; a hold drops the card, and the finger, slid sideways, is the story. The one
 * let go on is [pick]ed. A swipe is left alone, so that the shade still opens from here.
 */
internal fun Modifier.newsTouch(s: Story, all: List<Story>, peek: NewsPeek, open: () -> Unit, pick: (Story) -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val ink = LocalInk.current
    val now by rememberUpdatedState(s); val list by rememberUpdatedState(all)
    val tapped by rememberUpdatedState(open); val picked by rememberUpdatedState(pick)
    var pressed by remember { mutableStateOf(false) }
    val at = remember { floatArrayOf(0f) }
    onGloballyPositioned { at[0] = it.positionInRoot().x }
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
                if (!held) return@awaitEachGesture
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                peek.begin(now, list, at[0] + down.position.x)
                var done = false
                try {
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        // Taken by something else, or by the system: nobody let go.
                        if (c.isConsumed) break
                        c.consume()
                        if (!c.pressed) { done = true; break }
                        val i = peek.place(at[0] + c.position.x, peek.stories.size)
                        if (i != peek.on) { peek.on = i; haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
                    }
                } finally { peek.open = false }
                if (done) peek.stories.getOrNull(peek.on)?.let { if (it.id != now.id) picked(it) }
            }
        }
}

/** The card's height at the usual text size, in dp. */
private const val CARD = 262f

/** The story under the finger, on a card let down from the masthead's rule, over what is below it. It takes no room of its own. */
@Composable
internal fun NewsCard(peek: NewsPeek, now: Long) {
    val p by animateFloatAsState(if (peek.open) 1f else 0f, tween(if (peek.open) 230 else 180, easing = FastOutSlowInEasing), label = "news")
    val s = peek.stories.getOrNull(peek.on)
    val ink = LocalInk.current
    val fs = with(LocalDensity.current) { 16.sp.toDp().value / 16f }
    val shape = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
    Box(Modifier.zIndex(2f).fillMaxWidth().onGloballyPositioned { peek.left = it.positionInRoot().x; peek.wide = it.size.width.toFloat() }
        .layout { m, c -> val it = m.measure(c.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)); layout(it.width, 0) { it.place(0, 0) } }) {
        if (p == 0f || s == null) return@Box
        Box(
            Modifier.fillMaxWidth()
                .drawWithContent { clipRect(-20.dp.toPx(), 0f, size.width + 20.dp.toPx(), (size.height + 12.dp.toPx()) * p) { this@drawWithContent.drawContent() } }
                .drawWithContent {
                    // The shade it throws on what it covers.
                    for (i in 1..5) drawRoundRect((if (ink.dark) androidx.compose.ui.graphics.Color.Black else ink.ink).copy(alpha = 0.05f), Offset(0f, i * 1.6f.dp.toPx()), size, androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
                    drawContent()
                }
                .background(ink.card, shape).border(2.dp, ink.ink.copy(alpha = 0.82f), shape)
                .height((CARD * fs).dp).padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 14.dp)
                .graphicsLayer { alpha = p },
        ) {
            Column(Modifier.fillMaxWidth()) {
                Places(peek)
                T(s.title, Modifier.padding(top = 10.dp), size = 21.sp, lineHeight = 26.sp, weight = FontWeight.SemiBold, maxLines = 4, role = Role.Title, fx = Fx.Press)
                T(listOfNotNull(s.source, age(s.at, now), if (s.sources > 1) "${s.sources} outlets" else null).joinToString(" · "),
                    Modifier.padding(top = 7.dp), size = 13.sp, weight = FontWeight.SemiBold, color = ink.accent, maxLines = 1)
                T(s.summary.ifBlank { "Let go, then tap the line to read it at ${s.source}." }, Modifier.padding(top = 7.dp).weight(1f),
                    size = 15.sp, lineHeight = 21.sp, color = if (s.summary.isBlank()) ink.muted else ink.ink)
            }
        }
    }
}

/** Where the finger is among the stories: a mark for each, right under its place. */
@Composable
private fun Places(peek: NewsPeek) {
    val ink = LocalInk.current
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        val n = peek.stories.size
        if (n < 2) return@Canvas
        // The places run the masthead's whole width; the card's own padding is taken off again.
        val side = 16.dp.toPx(); val step = (size.width + 2 * side) / n
        for (i in 0 until n) {
            val x = step * (i + 0.5f) - side; val on = i == peek.on
            val half = (if (on) 13f else 6f).dp.toPx()
            drawLine(if (on) ink.accent else ink.muted.copy(alpha = 0.6f), Offset(x - half, size.height / 2), Offset(x + half, size.height / 2), (if (on) 6f else 2f).dp.toPx(), StrokeCap.Round)
        }
    }
}

private fun age(at: Long, now: Long): String = if (now - at < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString().lowercase()
