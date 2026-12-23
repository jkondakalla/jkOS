package net.jkos.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.format.TextStyle
import java.util.Locale

/**
 * The jkOS masthead: the date tab and temperature on their rule, the clock, and what is
 * beside it: the record, else (no player on the phone, or no access to it) battery and alarm. The one fixed part of Home, the same on every arrangement and above every widget, so
 * whatever the person builds below still reads as jkOS. It is not a [Block], and no setting
 * moves, sizes or hides it; it only takes the face's colours and type. (Jag's call, 2026-12-21.)
 */
@Composable
internal fun Masthead(m: HomeModel, act: HomeActions, swipe: RecordSwipe) {
    val ink = LocalInk.current
    val c = m.config
    val t = Instant.ofEpochMilli(m.now).atZone(m.zone)
    // Date tape and the temperature, on a rule.
    Row(verticalAlignment = Alignment.CenterVertically) {
        val date = t.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US) + " " +
            t.month.getDisplayName(TextStyle.SHORT, Locale.US) + " " + t.dayOfMonth
        // As high in every look, whatever its type's own line: the rule and all under it stay put.
        val tab = 14.dp + with(LocalDensity.current) { 19.sp.toDp() } * 1.246f
        Box(Modifier.background(ink.ink, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)).height(tab)
            .padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            T(date, size = 19.sp, weight = FontWeight.SemiBold, role = Role.Title, fx = Fx.Knockout, color = if (ink.dark) ink.paper else ink.onInk)
        }
        Spacer(Modifier.weight(1f))
        // A reading hours old isn't the temperature now.
        m.weather?.takeIf { m.now - it.at < 4 * 3_600_000L }?.let { T(temp(it.tempF, c.units), size = 19.sp, weight = FontWeight.Medium, role = Role.Readout, fx = Fx.Press) }
    }
    Box(Modifier.fillMaxWidth().height(2.dp).background(ink.ink))

    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
        Row(Modifier.tap(onClick = act::clock), verticalAlignment = Alignment.Bottom) {
            BigTime(HM.format(t), 92)
            // Just above the figures' own line, in the same place in every look.
            val row = with(LocalDensity.current) { 92.sp.toDp() }
            T(if (t.hour < 12) "AM" else "PM", Modifier.padding(start = 6.dp).standing(row, row * FOOT - 3.dp), size = 15.sp,
                weight = FontWeight.SemiBold, color = ink.muted, spacing = 0.15.em)
        }
        val near = with(LocalDensity.current) { 16.dp.toPx() }
        // Out to the screen's edge, and a little past the band: that much a thumb misses by.
        val zone = if (m.playing == null) Modifier else Modifier.onGloballyPositioned { val b = it.boundsInRoot(); swipe.zone = Rect(b.left, b.top - near, b.right + near * 1.5f, b.bottom + near) }
        DisposableEffect(m.playing == null) { onDispose { swipe.zone = null } }
        BoxWithConstraints(zone.weight(1f).height(with(LocalDensity.current) { 92.sp.toDp() }).padding(start = 8.dp), contentAlignment = Alignment.BottomEnd) {
            if (m.playing != null) MastheadPlayer(m.playing, m.shelf, maxWidth.value, maxHeight, act, swipe) else MastheadInfo(m)
        }
    }
}

/** The lines beside the clock while there is no record. */
@Composable
private fun MastheadInfo(m: HomeModel) {
    val ink = LocalInk.current
    Column(Modifier.padding(bottom = 16.dp), horizontalAlignment = Alignment.End) {
        if (m.battery >= 0) Row(verticalAlignment = Alignment.CenterVertically) {
            if (m.charging) { Led(true); Spacer(Modifier.width(6.dp)) }
            Eyebrow("Batt ${m.battery}%", color = if (m.battery <= 15 && !m.charging) ink.danger else ink.muted)
        }
        Spacer(Modifier.height(5.dp))
        Eyebrow(m.alarm?.let { "Alarm " + shortTime(it, m.zone) } ?: "No alarm")
    }
}
