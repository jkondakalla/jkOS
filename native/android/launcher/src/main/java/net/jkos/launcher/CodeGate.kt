package net.jkos.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role as A11y
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * What stands between the Apps list and an app: copy the four digits shown, on a keypad whose
 * digits are somewhere else every time. Apps on Home open at once, so what's worth a tap is
 * what the person put there.
 */
@Composable
fun CodeView(label: String, lock: Lock, back: () -> Unit, open: () -> Unit) {
    val ink = LocalInk.current
    var typed by remember(lock) { mutableStateOf("") }
    var wrong by remember(lock) { mutableStateOf(false) }
    fun press(d: Int) {
        if (typed.length >= 4) return
        wrong = false
        typed += d
        if (typed.length < 4) return
        if (typed == lock.code) open() else { typed = ""; wrong = true }
    }
    val screen = LocalConfiguration.current
    val wide = screen.screenWidthDp > screen.screenHeightDp

    @Composable fun ask(m: Modifier) = Column(m, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        T("Open $label", size = 26.sp, family = headingFace(), weight = FontWeight.SemiBold, maxLines = 2, fx = Fx.Press)
        Spacer(Modifier.height(if (wide) 8.dp else 18.dp))
        Row(Modifier.clearAndSetSemantics { contentDescription = "Code " + lock.code.toList().joinToString(" ") }, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            lock.code.forEach { T(it.toString(), size = 60.sp, family = Type.clock(ink.dark), weight = FontWeight.SemiBold, color = ink.accent, lineHeight = 64.sp, fx = Fx.Raise) }
        }
        Spacer(Modifier.height(if (wide) 8.dp else 18.dp))
        Row(Modifier.clearAndSetSemantics { contentDescription = "${typed.length} of 4 entered"; liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(4) { i ->
                Box(Modifier.size(38.dp, 44.dp).background(ink.card, PanelShape).border(2.dp, if (wrong) ink.danger else if (i == typed.length) ink.accent else ink.faint, PanelShape), contentAlignment = Alignment.Center) {
                    typed.getOrNull(i)?.let { T(it.toString(), size = 20.sp, family = Type.Mono, weight = FontWeight.SemiBold) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Always a line, so nothing moves under a thumb when it appears.
        T(if (wrong) "Not that one. Try again" else "Copy the code to open it", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            size = 13.sp, color = if (wrong) ink.danger else ink.muted)
    }

    @Composable fun pad(m: Modifier) = Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val keyH = if (wide) 58.dp else 68.dp
        @Composable fun digit(d: Int, k: Modifier) = Box(
            k.height(keyH).semantics { role = A11y.Button }.tap { press(d) }.background(ink.card, PanelShape).border(2.dp, ink.ink.copy(alpha = 0.82f), PanelShape),
            contentAlignment = Alignment.Center,
        ) { T(d.toString(), size = 26.sp, family = Type.Mono, weight = FontWeight.Medium) }
        lock.pad.take(9).chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { digit(it, Modifier.weight(1f)) } }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f).height(keyH).semantics { role = A11y.Button }.tap(onClick = back), contentAlignment = Alignment.Center) { T("Cancel", size = 14.sp, color = ink.muted, maxLines = 1) }
            digit(lock.pad[9], Modifier.weight(1f))
            Box(Modifier.weight(1f).height(keyH).semantics { role = A11y.Button }.tap(label = "Delete a digit") { typed = typed.dropLast(1); wrong = false }, contentAlignment = Alignment.Center) { T("Del", size = 14.sp, color = ink.muted) }
        }
    }

    val room = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
    if (wide) Row(room.padding(horizontal = 28.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        ask(Modifier.weight(1f).fillMaxHeight()); pad(Modifier.weight(1f))
    } else Column(room.padding(horizontal = 36.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The keypad sits low, where the thumb is.
        ask(Modifier.weight(1f)); pad(Modifier.widthIn(max = 380.dp))
    }
}
