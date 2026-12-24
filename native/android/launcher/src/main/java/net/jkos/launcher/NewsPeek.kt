package net.jkos.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import net.jkos.launcher.jkos.Story

/** The list that the headline lets down, and which of its stories is unfolded. */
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
    /** How far the next story comes up as it unfolds: scrolled by this, the list goes on by one and stays under the finger. */
    var step = 1f
    val last get() = (minOf(fits, stories.size) - 1).coerceAtLeast(0)
    /** The heading over them. */
    var head = 0f

    fun show(all: List<Story>) { stories = all; on = 0; open = true }

    /**
     * The story at [y] from the first one's top. Each has an equal share of the height, and so the
     * unfolded one is always the one under the finger, wherever the others have moved to.
     */
    fun at(y: Float): Int { val n = minOf(fits, stories.size); return if (n < 1) 0 else (y / high * n).toInt().coerceIn(0, n - 1) }
}

/** A tap lets the list down; so does a hold, and then the same finger goes on into it. A swipe is left to Home. */
internal fun Modifier.newsTouch(all: List<Story>, peek: NewsPeek): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val ink = LocalInk.current
    val list by rememberUpdatedState(all)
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
                if (up && list.isNotEmpty()) peek.show(list)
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

/**
 * The story a scroll comes to rest on, let go at [place] with enough speed for [glide] more. A flick
 * always goes on by one at least from the story it began [from], however short it was.
 */
internal fun landing(place: Float, from: Int, glide: Float, last: Int): Int {
    val to = (place + glide).roundToInt()
    val flick = if (to == from && abs(glide) > 0.12f && (place - from) * glide > 0f) from + (if (glide > 0) 1 else -1) else to
    return flick.coerceIn(0, last)
}

/** In dp: the paper a folded story has round its line; an unfolded one's page, at most and at least. */
private const val ROOM = 11f
private const val PAGE = 470f
private const val LEAST_PAGE = 380f

/**
 * The day's top stories on a sheet of Today's own make, drawn out from under the masthead's rule. One
 * is unfolded, and they scroll as any list does: under the finger, on with a flick, and to rest with
 * one of them whole. A tap unfolds one, a tap on the unfolded one opens its article, and a tap beside the sheet, Back or coming home closes it.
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
    // Where the list is, counted in stories. The finger moves it; let go, it comes to rest on one.
    val place = remember { Animatable(peek.on.toFloat()) }
    var dragged by remember { mutableStateOf(false) }
    var from by remember { mutableIntStateOf(0) }
    var speed by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val decay = remember(density) { splineBasedDecay<Float>(density) }
    LaunchedEffect(peek.on, dragged) {
        if (dragged) return@LaunchedEffect
        val v = speed; speed = 0f
        place.animateTo(peek.on.toFloat(), spring(dampingRatio = 0.95f, stiffness = 420f), v)
    }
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
                .draggable(
                    rememberDraggableState { by ->
                        scope.launch(start = CoroutineStart.UNDISPATCHED) { place.snapTo((place.value - by / peek.step).coerceIn(0f, peek.last.toFloat())) }
                        go(place.value.roundToInt())
                    },
                    Orientation.Vertical,
                    onDragStarted = { from = peek.on; dragged = true },
                    onDragStopped = { v ->
                        speed = -v / peek.step
                        go(landing(place.value, from, -decay.calculateTargetValue(0f, v) / peek.step, peek.last))
                        dragged = false
                    },
                ),
        ) {
            Row(Modifier.fillMaxWidth().height(head), verticalAlignment = Alignment.CenterVertically) {
                Eyebrow("Top stories", Modifier.padding(start = CARD_PAD.dp))
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxHeight().tap(label = "All the news") { peek.open = false; act.news() }.padding(horizontal = CARD_PAD.dp), contentAlignment = Alignment.Center) {
                    Eyebrow("All news ›", color = ink.accent)
                }
            }
            Stories(peek, place.asState(), m.now, room - head - CARD_PAD.dp, l) { i -> if (i == peek.on) { peek.open = false; act.article(peek.stories[i].url) } else go(i) }
            Spacer(Modifier.height((CARD_PAD - 4).dp))
        }
    }
}

/**
 * The stories: one is a page of its own that takes most of the sheet, the others are lines above and
 * under it. The place that is unfolded slides as one number, so what one story gives up the next
 * takes and the sheet keeps its height; each page is laid out once and only uncovered.
 */
@Composable
private fun Stories(peek: NewsPeek, at: State<Float>, now: Long, room: Dp, l: Lines, tap: (Int) -> Unit) {
    val ink = LocalInk.current
    fun part(i: Int) = (1f - abs(at.value - i)).coerceIn(0f, 1f)
    val stories = peek.stories
    val low = ROOM + 21 * l.fs
    val n = (((room.value - LEAST_PAGE * l.fs) / low).toInt() + 1).coerceIn(1, stories.size.coerceAtLeast(1))
    val page = (room.value - low * (n - 1)).coerceAtMost(PAGE * l.fs)
    val lowPx = with(LocalDensity.current) { low.dp.toPx() }; val pagePx = with(LocalDensity.current) { page.dp.toPx() }
    SideEffect { peek.fits = n; peek.high = lowPx * (n - 1) + pagePx; peek.step = (pagePx - lowPx).coerceAtLeast(1f) }
    fun tall(i: Int) = lowPx + (pagePx - lowPx) * part(i)
    Box(Modifier.fillMaxWidth().height((low * (n - 1) + page).dp)) {
        stories.take(n).forEachIndexed { i, s ->
            val on = i == peek.on
            val near by remember(i) { derivedStateOf { part(i) > 0f || abs(i - peek.on) <= 1 } }
            Box(
                Modifier.fillMaxWidth().padding(horizontal = (CARD_PAD - 8).dp)
                    .layout { m, c -> val it = m.measure(c.copy(minHeight = 0, maxHeight = tall(i).roundToInt())); layout(it.width, it.height) { var y = 0f; for (k in 0 until i) y += tall(k); it.place(0, y.roundToInt()) } }
                    .fillMaxHeight()
                    .semantics {
                        contentDescription = listOf(s.title, s.source, s.summary.takeIf { on }.orEmpty()).filter { it.isNotBlank() }.joinToString(". ")
                        selected = on
                    }
                    .clickable(remember { MutableInteractionSource() }, null, onClickLabel = if (on) "Read it" else "Unfold") { tap(i) },
            ) {
                if (near) Box(
                    Modifier.fillMaxWidth().clearAndSetSemantics {}
                        .drawWithContent {
                            // A window on the page, as high as its place is now.
                            val t = part(i); if (t == 0f) return@drawWithContent
                            val hole = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, tall(i), CornerRadius(8.dp.toPx()))) }
                            clipPath(hole) { drawRect(ink.accent.copy(alpha = 0.2f * t)); this@drawWithContent.drawContent() }
                        }
                        .graphicsLayer { alpha = ((part(i) - 0.25f) / 0.6f).coerceIn(0f, 1f) }
                        .wrapContentHeight(Alignment.Top, unbounded = true).height(page.dp),
                ) { Page(s, now, l.fs) { part(i) } }
                Folded(s, now, l.fs, low) { ((0.35f - part(i)) / 0.35f).coerceIn(0f, 1f) }
            }
        }
    }
}

/** A story on one line that runs out softly at the edge, as the headline above does. */
@Composable
private fun Folded(s: Story, now: Long, fs: Float, high: Float, seen: () -> Float) {
    var wide by remember { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(high.dp).padding(horizontal = 8.dp).clearAndSetSemantics {}.graphicsLayer { alpha = seen() }, verticalAlignment = Alignment.CenterVertically) {
        T(short(s.at, now), Modifier.width((4 + 36 * fs).dp).alignByBaseline(), size = 13.sp, color = LocalInk.current.muted, maxLines = 1, role = Role.Readout)
        Box(Modifier.weight(1f).alignByBaseline().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            if (wide > size.width) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - 44.dp.toPx(), size.width), blendMode = BlendMode.DstIn)
        }) {
            T(s.title, Modifier.wrapContentWidth(Alignment.Start, unbounded = true).onSizeChanged { wide = it.width }, size = 15.sp, lineHeight = 21.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
        }
    }
}

/**
 * A story as a page: a sun in the corner with its age on it, a dot on the orbits for every outlet that
 * has it, the headline as large as it goes, and what it is about in a narrow column at the foot.
 */
@Composable
private fun Page(s: Story, now: Long, fs: Float, part: () -> Float) {
    val ink = LocalInk.current
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width - 50.dp.toPx(), 48.dp.toPx())
            val turn = (1f - part()) * 0.7f
            ORBITS.forEach { r -> drawCircle(ink.ink.copy(alpha = 0.22f), r.dp.toPx(), c, style = Stroke(1.dp.toPx())) }
            outlets(s.sources).forEach { (orbit, a) ->
                val r = ORBITS[orbit].dp.toPx(); val t = a + turn * (1.4f - orbit * 0.4f)
                drawCircle(ink.ink, 3.4f.dp.toPx(), c + Offset(cos(t) * r, sin(t) * r))
            }
            drawCircle(ink.accent, SUN.dp.toPx(), c)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(end = (50 - SUN).dp, top = (48 - SUN).dp).size((SUN * 2).dp), contentAlignment = Alignment.Center) {
            T(short(s.at, now), size = (19 / fs.coerceAtLeast(1f)).sp, weight = FontWeight.SemiBold, color = if (ink.dark) ink.paper else ink.card, maxLines = 1, role = Role.Title)
        }
        Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 16.dp)) {
            Column(Modifier.height(108.dp)) {
                T(s.source, size = 17.sp, weight = FontWeight.SemiBold, color = ink.accent, maxLines = 1)
                T(if (s.sources > 1) "${s.sources} outlets" else "Only here so far", Modifier.padding(top = 2.dp), size = 13.sp, color = ink.muted, maxLines = 1)
            }
            Large(s.title, Modifier.weight(1f).fillMaxWidth().padding(bottom = 16.dp))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(0.3f), contentAlignment = Alignment.BottomStart) { Eyebrow("Read ›", color = ink.accent) }
                if (s.summary.isNotBlank()) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(ink.accent))
                    T(s.summary, Modifier.weight(0.7f).padding(start = 12.dp), size = 15.sp, lineHeight = 21.sp, maxLines = if (fs > 1.2f) 3 else 5)
                }
            }
        }
    }
}

/** [text] as large as its place lets it be, with no word broken. */
@Composable
private fun Large(text: String, modifier: Modifier) = BoxWithConstraints(modifier) {
    val v = LocalVoice.current; val ink = LocalInk.current; val d = LocalDensity.current
    val weight = if (ink.deck) FontWeight.SemiBold else v.titleWeight
    val measurer = rememberTextMeasurer(0)
    val size = remember(text, constraints, v, weight, d) {
        val longest = text.split(' ').maxBy { it.length }
        fun style(n: Int) = TextStyle(fontSize = n.sp, lineHeight = (n * LEADING).sp, fontFamily = v.title, fontWeight = weight, letterSpacing = v.titleSpacing)
        // In whole sizes, by halves: the largest that fits.
        var low = 16; var high = 50
        while (low < high) {
            val n = (low + high + 1) / 2
            val fits = measurer.measure(longest, style(n), maxLines = 1, softWrap = false).size.width <= constraints.maxWidth &&
                measurer.measure(text, style(n), constraints = Constraints(maxWidth = constraints.maxWidth)).size.height <= constraints.maxHeight
            if (fits) low = n else high = n - 1
        }
        low
    }
    T(text, size = size.sp, lineHeight = (size * LEADING).sp, weight = weight, role = Role.Title, fx = Fx.Press)
}
private const val LEADING = 1.1f

/** From the sun's middle, in dp. */
private const val SUN = 29
private val ORBITS = listOf(43, 57, 71)

/** One dot for every outlet, as many as there is sky for: which orbit, and where on it, from straight under the sun round to its left. */
internal fun outlets(n: Int): List<Pair<Int, Float>> {
    val room = ORBITS.map { (it * ARC / 11f).toInt() }
    val all = room.flatMapIndexed { o, k -> List(k) { o to it } }
    // Spread over the orbits by their length, so that few of them are not all on the first.
    val many = n.coerceIn(1, all.size)
    val each = IntArray(ORBITS.size).also { e -> repeat(many) { e[room.indices.filter { o -> e[o] < room[o] }.minBy { o -> (e[o] + 0.5f) / room[o] }]++ } }
    return each.flatMapIndexed { o, k -> List(k) { o to (1.15f + ARC * (it + 0.5f + o * 0.13f) / k.coerceAtLeast(1)) } }
}
private const val ARC = 2.1f

/** "9m", "2h": how old a story is, as narrow as Today's times. */
private fun short(at: Long, now: Long): String = ((now - at) / 60_000).let { if (it < 1) "now" else if (it < 60) "${it}m" else "${it / 60}h" }
