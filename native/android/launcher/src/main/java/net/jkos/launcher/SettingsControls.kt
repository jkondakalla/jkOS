package net.jkos.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role as A11y
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Large text: side-by-side controls stack instead of clipping. */
@Composable
internal fun bigText() = LocalDensity.current.fontScale > 1.3f

internal fun Modifier.option(on: Boolean) = semantics { role = A11y.RadioButton; selected = on }

private val Soft = RoundedCornerShape(5.dp)

@Composable
internal fun Group(name: String, content: @Composable ColumnScope.() -> Unit) {
    Spacer(Modifier.height(14.dp))
    Panel(padding = 0.dp) {
        Eyebrow(name, Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp).semantics { heading() })
        content()
        Spacer(Modifier.height(8.dp))
    }
}

/** A symbol that is a button: a full touch target, and a name for TalkBack. */
@Composable
internal fun GlyphKey(glyph: String, label: String, size: TextUnit = 14.sp, color: Color = LocalInk.current.ink, onClick: () -> Unit) {
    Box(Modifier.defaultMinSize(48.dp, 48.dp).semantics { role = A11y.Button }.tap(label = label, onClick = onClick), contentAlignment = Alignment.Center) {
        T(glyph, size = size, color = color)
    }
}

/** Name over its note. */
@Composable
private fun Words(name: String, note: String?, modifier: Modifier, noteColor: Color = LocalInk.current.muted) {
    Column(modifier) {
        T(name, size = 16.sp, role = Role.Title, fx = Fx.Press)
        if (!note.isNullOrBlank()) { Spacer(Modifier.height(2.dp)); T(note, size = 13.sp, color = noteColor) }
    }
}

/** Leads somewhere: the arrow says so. [out] leaves the launcher. */
@Composable
internal fun NavRow(name: String, note: String? = null, out: Boolean = false, onClick: () -> Unit) {
    val ink = LocalInk.current
    Row(
        Modifier.fillMaxWidth().semantics { role = A11y.Button }.tap(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(name, note, Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        T(if (out) "↗" else "›", size = if (out) 16.sp else 22.sp, color = ink.accent, weight = FontWeight.SemiBold)
    }
}

/** On or off, drawn as a sliding switch with the knob on the side it's set to. */
@Composable
internal fun SwitchRow(name: String, on: Boolean, note: String? = null, flip: () -> Unit) {
    val ink = LocalInk.current
    Row(
        Modifier.fillMaxWidth().semantics { role = A11y.Switch; toggleableState = ToggleableState(on) }.tap(onClick = flip)
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(name, note, Modifier.weight(1f))
        Spacer(Modifier.width(14.dp))
        Box(
            Modifier.size(46.dp, 26.dp).background(if (on) ink.accent else ink.paper2, Soft)
                .border(2.dp, if (on) ink.ink else ink.muted, Soft).padding(5.dp),
            contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
        ) { Box(Modifier.size(16.dp).background(if (on) ink.paper else ink.muted, RoundedCornerShape(2.dp))) }
    }
}

/** Two to four short choices, all in view, the current one inked. */
@Composable
internal fun <V> Segments(name: String?, options: List<Pair<V, String>>, current: V, note: String? = null, pick: (V) -> Unit) {
    val ink = LocalInk.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
        if (name != null) { Words(name, note, Modifier); Spacer(Modifier.height(8.dp)) }
        @Composable fun cell(v: V, label: String, m: Modifier) {
            val on = v == current
            Box(
                m.option(on).tap { pick(v) }.heightIn(min = 44.dp).background(if (on) ink.ink else Color.Transparent, Soft).padding(horizontal = 6.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) { T(label, size = 14.sp, maxLines = 1, color = if (on) ink.paper else ink.ink, weight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
        }
        val frame = Modifier.fillMaxWidth().border(2.dp, ink.ink.copy(alpha = 0.82f), RoundedCornerShape(7.dp)).padding(3.dp).selectableGroup()
        if (bigText()) Column(frame) { options.forEach { (v, l) -> cell(v, l, Modifier.fillMaxWidth()) } }
        else Row(frame) { options.forEach { (v, l) -> cell(v, l, Modifier.weight(1f)) } }
    }
}

/** More choices than fit one bar: wrapped chips, the current one inked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <V> Chips(options: List<Pair<V, String>>, current: V, pick: (V) -> Unit) {
    val ink = LocalInk.current
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (v, label) ->
            val on = v == current
            Box(
                Modifier.option(on).tap { pick(v) }.heightIn(min = 44.dp).defaultMinSize(minWidth = 52.dp)
                    .background(if (on) ink.ink else ink.paper2, Soft).border(1.5.dp, if (on) ink.ink else ink.faint, Soft)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) { T(label, size = 14.sp, maxLines = 1, color = if (on) ink.paper else ink.ink, weight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
        }
    }
}

/** One of a list you pick from: its mark is lit when it's the one. */
@Composable
internal fun PickRow(name: String, on: Boolean, note: String? = null, side: String? = null, onClick: () -> Unit) {
    val ink = LocalInk.current
    Row(
        Modifier.fillMaxWidth().option(on).tap(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Led(on, color = ink.accent)
        Spacer(Modifier.width(14.dp))
        Words(name, note, Modifier.weight(1f))
        if (side != null) { Spacer(Modifier.width(10.dp)); T(side, size = 14.sp, color = ink.muted, maxLines = 1, role = Role.Readout) }
    }
}

/** A line to type in, with a ✕ to empty it. */
@Composable
internal fun Field(q: String, hint: String, ime: ImeAction = ImeAction.Done, onIme: (() -> Unit)? = null, set: (String) -> Unit) {
    val ink = LocalInk.current
    Row(
        Modifier.fillMaxWidth().border(2.dp, ink.ink.copy(alpha = 0.82f), PanelShape).heightIn(min = 50.dp).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (q.isEmpty()) T(hint, size = 16.sp, color = ink.faint, maxLines = 1)
            BasicTextField(
                q, set, Modifier.fillMaxWidth().semantics { contentDescription = hint }, singleLine = true,
                textStyle = TextStyle(color = ink.ink, fontSize = 16.sp, fontFamily = Type.Mono), cursorBrush = SolidColor(ink.accent),
                keyboardOptions = KeyboardOptions(imeAction = ime),
                keyboardActions = if (onIme != null) KeyboardActions(onAny = { onIme() }) else KeyboardActions.Default,
            )
        }
        if (q.isNotEmpty()) GlyphKey("✕", "Clear") { set("") } else Spacer(Modifier.width(14.dp))
    }
}
