package net.jkos.launcher

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** A finger's place on the hours: [at] in hours from the first. Null when nothing is held. */
@Stable
internal class Peek {
    var at by mutableStateOf<Float?>(null)
    /** What the finger felt last: the third of an hour, and the hour. */
    var third = -1
    var hour = 0L
}

/** The least the hours can be read in, and what they like, in dp. */
private const val PEEK = 278f
/** Beside the first and the last hour, so that their labels stay in the card. */
private const val INSET = 6f

/**
 * Today with the weather as one line at its foot. A swipe on the line goes through the days and
 * snaps; a hold opens that day's hours inside the card, and the finger, slid sideways, is the time.
 * What is on in that hour is lit in the list, which moves if it has to. Letting go closes it, and
 * coming back to Home starts at today again.
 */
@Composable
internal fun DayAndWeather(m: HomeModel, act: HomeActions, l: Lines, inner: Float) {
    val ink = LocalInk.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val date = Instant.ofEpochMilli(m.now).atZone(m.zone).toLocalDate()
    val days = m.weather?.let { daysFrom(it.days, date) }.orEmpty()
    var picked by remember(m.visit, date) { mutableIntStateOf(0) }
    val i = picked.coerceIn(0, maxOf(days.lastIndex, 0))
    val hours = remember(m.weather, i, days, m.now) { days.getOrNull(i)?.let { hoursOf(m.weather?.hours.orEmpty(), it.date, m.now, m.zone) }.orEmpty() }
    val shown by rememberUpdatedState(hours)
    val rows = dayRows(m, act)

    val peek = remember { Peek() }
    val last = remember { mutableFloatStateOf(0f) }
    peek.at?.let { last.floatValue = it }
    val open = peek.at != null && hours.size > 1
    val p by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 230 else 180, easing = FastOutSlowInEasing), label = "hours")
    val spot = last.floatValue.coerceIn(0f, maxOf(hours.lastIndex, 0).toFloat())
    val hour = hours.getOrNull(spot.roundToInt())

    val foot = l.rule + l.day + CARD_PAD
    val tall = minOf(PEEK + 40 * (l.fs - 1).coerceAtLeast(0f), inner - l.eventsHead - l.event).coerceAtLeast(150f).coerceAtMost(inner)
    val room = eventsIn(inner - l.eventsHead - foot, l, rows.size)
    val left = ((inner - tall - l.eventsHead) / l.event).toInt()
    val lit: (DayRow) -> Boolean = { r -> open && hour != null && during(r.from, r.to, hour.at) }

    // Texture under the finger: faint at each third of an hour, firmer on the hour, twice where something is on.
    val third = if (open) (spot * 3).roundToInt() else -1
    LaunchedEffect(third) {
        val was = peek.third; peek.third = third
        // The hold itself was felt already.
        if (third < 0 || was < 0) { peek.hour = hour?.at ?: 0; return@LaunchedEffect }
        if (hour == null || peek.hour == hour.at) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        else {
            peek.hour = hour.at
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            if (rows.any(lit)) { delay(70); haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
        }
    }

    val swipe = remember { RecordSwipe() }
    var settling by remember { mutableStateOf<Job?>(null) }
    val travel = with(density) { 44.dp.toPx() }
    swipe.travel = travel; swipe.many = days.size > 1
    swipe.can = { by -> picked + by in days.indices }
    swipe.step = { by -> picked = (picked + by).coerceIn(days.indices); haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }

    Column(Modifier.fillMaxSize()) {
        val clip = p > 0f
        Box(Modifier.weight(1f).fillMaxWidth().then(if (clip) Modifier.drawWithContent {
            // The lit row reaches past the words, so only the foot is cut.
            clipRect(left = -CARD_PAD.dp.toPx(), right = size.width + CARD_PAD.dp.toPx()) { this@drawWithContent.drawContent() }
        } else Modifier)) {
            Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)) { TodayBlock(rows, room, m, act, l, lit, if (clip) left else null) }
        }
        val high = foot + (tall - foot) * p
        val issue = m.weatherIssue
        val name = days.getOrNull(i)?.let { dayName(it.date, date) }
        Box(
            Modifier.fillMaxWidth().height(high.dp)
                .then(if (days.isEmpty()) (if (issue != null) Modifier.tap { act.fixWeather(issue) } else Modifier) else Modifier
                    .semantics {
                        val d = days[i]
                        contentDescription = "$name: ${Glyphs.weather(d.code).first}, ${deg(d.lo, m.config.units)} to ${deg(d.hi, m.config.units)}"
                        customActions = listOfNotNull(
                            if (i < days.lastIndex) CustomAccessibilityAction("Next day") { picked = i + 1; true } else null,
                            if (i > 0) CustomAccessibilityAction("Previous day") { picked = i - 1; true } else null)
                    }
                    // Never keyed on the hours: another day has another number of them, and the finger would be dropped on the way there.
                    .pointerInput(Unit) {
                        val inset = INSET.dp.toPx()
                        fun at(x: Float) = maxOf(shown.lastIndex, 0).let { n -> ((x - inset) / (size.width - 2 * inset) * n).coerceIn(0f, n.toFloat()) }
                        awaitEachGesture {
                            // Taken from the first touch on, so neither Home's own hold nor its swipes answer too.
                            val down = awaitFirstDown(); down.consume()
                            var past = 0f; var held = false
                            val first = try {
                                withTimeout(viewConfiguration.longPressTimeoutMillis) { awaitVerticalTouchSlopOrCancellation(down.id) { c, over -> c.consume(); past = over } }
                            } catch (_: PointerEventTimeoutCancellationException) { held = true; null }
                            if (held && shown.size > 1) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                try {
                                    peek.at = at(down.position.x)
                                    while (true) {
                                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        c.consume()
                                        if (!c.pressed) break
                                        peek.at = at(c.position.x)
                                    }
                                } finally { peek.at = null }
                            } else if (first != null) {
                                settling?.cancel(); swipe.begin(); swipe.drag(past)
                                try { verticalDrag(first.id) { swipe.drag(it.positionChange().y); it.consume() } }
                                finally { settling = scope.launch { swipe.end() } }
                            }
                        }
                    }),
        ) {
            if (p < 1f) Column(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - p }) {
                Spacer(Modifier.height(14.dp)); Perf()
                Box(Modifier.fillMaxSize().clipToBounds()) {
                    if (days.isEmpty()) Box(Modifier.padding(top = 12.dp).height(l.day.dp), contentAlignment = Alignment.CenterStart) {
                        T(noForecast(issue), size = 15.sp, color = ink.muted, maxLines = 1)
                    } else for (k in -1..1) {
                        val d = days.getOrNull(i + k) ?: continue
                        if (k != 0 && swipe.at * k >= 0f) continue
                        Box(Modifier.padding(top = 12.dp).graphicsLayer { translationY = (swipe.at + k) * (l.day + 14).dp.toPx() }) { DayLine(d, date, m, l) }
                    }
                }
            }
            if (p > 0f && hour != null) Box(Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = p }) {
                Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(tall.dp).padding(top = 6.dp, bottom = 12.dp)) {
                    Hours(hours, spot, hour, if (i == 0) null else name, m, l)
                }
            }
            // Which day, in the margin beside the card, as at the record.
            val seen by animateFloatAsState(if (swipe.held) 1f else 0f, tween(if (swipe.held) 80 else 700), label = "dots")
            if (seen > 0f) Canvas(Modifier.align(Alignment.CenterEnd).offset(x = (CARD_PAD + 11).dp).size(4.dp, 56.dp).graphicsLayer { alpha = seen }) {
                val r = 2.dp.toPx(); val gap = 8.dp.toPx(); val long = 7.dp.toPx(); val top = size.height / 2 - gap * days.lastIndex / 2
                days.indices.forEach { n ->
                    val y = top + gap * n
                    if (n == i) drawLine(ink.accent, Offset(r, y - long / 2), Offset(r, y + long / 2), r * 2, StrokeCap.Round)
                    else drawCircle(ink.muted, r * 0.8f, Offset(r, y))
                }
            }
        }
    }
}

internal fun dayName(day: String, today: LocalDate): String =
    if (day == today.toString()) "Today" else LocalDate.parse(day).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)

internal fun noForecast(issue: WeatherIssue?) = when (issue) {
    null -> "Getting the forecast"
    WeatherIssue.NeedsPermission -> "Tap to use this phone's location"
    WeatherIssue.NoLocation -> "No location yet. Tap to pick a place"
    WeatherIssue.Failed -> "No forecast. Tap to try again"
}

/** One day: its low on the left, its high on the right. */
@Composable
internal fun DayLine(d: Day, today: LocalDate, m: HomeModel, l: Lines) {
    val ink = LocalInk.current
    val (text, glyph) = Glyphs.weather(d.code)
    Row(Modifier.fillMaxWidth().height(l.day.dp), verticalAlignment = Alignment.CenterVertically) {
        T(dayName(d.date, today), Modifier.width((58 * l.fs).dp), size = 14.sp, color = ink.muted, maxLines = 1)
        T(text, Modifier.weight(1f), size = 16.sp, maxLines = 1)
        Glyph(glyph, 22.dp, Glyphs.weatherPigment(d.code))
        Box(Modifier.width((48 * l.fs).dp), contentAlignment = Alignment.CenterEnd) { T(deg(d.lo, m.config.units), size = 15.sp, color = ink.muted, maxLines = 1, role = Role.Readout) }
        Box(Modifier.width((50 * l.fs).dp), contentAlignment = Alignment.CenterEnd) {
            T(deg(d.hi, m.config.units), size = 17.sp, weight = FontWeight.SemiBold, maxLines = 1, role = Role.Readout, fx = Fx.Press)
        }
    }
}

/** The hours of a day under the finger: the one it is on in large, above the hand, then the curve, the rain and the scale. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Hours(hours: List<Hour>, spot: Float, on: Hour, day: String?, m: HomeModel, l: Lines) {
    val ink = LocalInk.current
    val (text, glyph) = Glyphs.weather(on.code)
    val rain = ink.fill(Pigment.Blue)
    Perf()
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).height((50 * l.fs).dp), verticalAlignment = Alignment.CenterVertically) {
        T(hourName(on.at, m.zone), Modifier.width((90 * l.fs).dp), size = 27.sp, weight = FontWeight.SemiBold, color = ink.accent, maxLines = 1, role = Role.Title, fx = Fx.Press)
        Column(Modifier.weight(1f)) {
            T(text, size = 16.sp, maxLines = 1)
            T(listOfNotNull(day, if (on.rain > 0) "${on.rain}% chance" else "No rain").joinToString(" · "), size = 13.sp, color = ink.muted, maxLines = 1)
        }
        Glyph(glyph, 34.dp, Glyphs.weatherPigment(on.code))
        Box(Modifier.width((62 * l.fs).dp), contentAlignment = Alignment.CenterEnd) {
            T(deg(on.f, m.config.units), size = 30.sp, weight = FontWeight.SemiBold, maxLines = 1, role = Role.Readout, fx = Fx.Press)
        }
    }
    val low = hours.minOf { it.f }; val span = maxOf(hours.maxOf { it.f } - low, 8)
    val near = spot.roundToInt()
    Canvas(Modifier.fillMaxWidth().weight(1f)) {
        val x0 = INSET.dp.toPx(); val step = (size.width - 2 * x0) / hours.lastIndex
        val top = 14.dp.toPx(); val deep = size.height * 0.72f - top
        fun y(f: Int) = top + (1f - (f - low).toFloat() / span) * deep
        val wide = minOf(step * 0.55f, 20.dp.toPx())
        hours.forEachIndexed { i, h ->
            val tall = size.height * 0.45f * h.rain / 100f
            if (h.rain > 0) drawRect(rain.copy(alpha = if (i == near) 0.95f else 0.42f), Offset(x0 + step * i - wide / 2, size.height - tall), Size(wide, tall))
        }
        val path = Path().apply {
            moveTo(x0, y(hours[0].f))
            for (i in 1..hours.lastIndex) {
                val a = x0 + step * (i - 1); val mid = a + step / 2
                cubicTo(mid, y(hours[i - 1].f), mid, y(hours[i].f), a + step, y(hours[i].f))
            }
        }
        drawPath(path, ink.ink, style = Stroke(2.2f.dp.toPx(), cap = StrokeCap.Round))
        val x = x0 + step * spot
        val from = spot.toInt().coerceAtMost(hours.lastIndex - 1); val t = spot - from
        // The curve's own height there: its control points stand halfway, so it eases in and out.
        val dot = y(hours[from].f) + (y(hours[from + 1].f) - y(hours[from].f)) * eased(t)
        drawLine(ink.accent, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        drawCircle(ink.card, 7.5f.dp.toPx(), Offset(x, dot)); drawCircle(ink.accent, 5.5f.dp.toPx(), Offset(x, dot))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp).height((18 * l.fs).dp)) {
        val step = (maxWidth.value - 2 * INSET) / hours.lastIndex
        for (i in hours.indices step 3) {
            val word = if (i == 0 && day == null) "Now" else shortHour(hours[i].at, m.zone)
            // Centered on its hour, and kept inside the card at both ends.
            Box(Modifier.offset(x = (INSET + step * i - 20).coerceIn(-4f, maxWidth.value - 36).dp).width(40.dp).wrapContentWidth(unbounded = true)) {
                T(word, size = 12.sp, color = if (i == near) ink.ink else ink.muted, maxLines = 1, role = Role.Readout)
            }
        }
    }
    Canvas(Modifier.fillMaxWidth().padding(top = 6.dp).height(34.dp)) {
        val x0 = INSET.dp.toPx(); val step = (size.width - 2 * x0) / hours.lastIndex; val y = size.height / 2
        for (i in 0..hours.lastIndex * 3) {
            val whole = i % 3 == 0; val h = (if (whole) 8.5f else 4.5f).dp.toPx(); val x = x0 + step * i / 3
            drawLine(ink.muted.copy(alpha = if (whole) 1f else 0.55f), Offset(x, y - h), Offset(x, y + h), (if (whole) 1.8f else 1.2f).dp.toPx())
        }
        val x = x0 + step * spot
        drawLine(ink.accent, Offset(x, y - 13.dp.toPx()), Offset(x, y + 13.dp.toPx()), 7.dp.toPx(), StrokeCap.Round)
    }
}
