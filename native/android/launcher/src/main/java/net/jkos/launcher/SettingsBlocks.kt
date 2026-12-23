package net.jkos.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// What Home is made of, and where new parts come from: the phone's apps, or Claude.

internal val BLOCK_NAMES = mapOf("stats" to "Readouts", "today" to "Today", "weather" to "Weather")

internal fun blockName(b: Block) = BLOCK_NAMES[b.kind] ?: Widgets.nameOf(b.id)

@Composable
internal fun BlocksPage(c: Config, host: SettingsHost) {
    val ink = LocalInk.current
    T("Home is one page. These share the room under the clock, and fill it.", Modifier.padding(horizontal = 4.dp, vertical = 8.dp), size = 13.sp, color = ink.muted)
    Group("On Home, in order") {
        if (c.blocks.isEmpty()) T("Only the clock and your apps.", Modifier.padding(16.dp), size = 15.sp, color = ink.muted)
        c.blocks.forEachIndexed { i, b ->
            val name = BLOCK_NAMES[b.kind] ?: host.widgetName(b.id)
            fun move(d: Int) = host.update { cfg ->
                val l = cfg.blocks.toMutableList(); val from = l.indexOf(b); val to = from + d
                if (from < 0 || to !in l.indices) cfg else { l.add(to, l.removeAt(from)); cfg.copy(blocks = l) }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column((if (b.isWidget) Modifier.tap { host.adjustWidget(b.id) } else Modifier).weight(1f).padding(vertical = 8.dp)) {
                    T(name, size = 16.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
                    if (b.isWidget) T("Size and colors ›", size = 13.sp, color = ink.muted, maxLines = 1)
                }
                GlyphKey("▲", "Move $name up", color = if (i == 0) ink.faint else ink.ink) { move(-1) }
                GlyphKey("▼", "Move $name down", color = if (i == c.blocks.lastIndex) ink.faint else ink.ink) { move(1) }
                GlyphKey("✕", "Remove $name", color = ink.danger) { host.removeBlock(b) }
            }
        }
    }
    Group("Add") {
        Block.BUILT_IN.filter { k -> c.blocks.none { it.kind == k } }.forEach { k ->
            NavRow(BLOCK_NAMES.getValue(k), "Built in") { host.add { it.copy(blocks = it.blocks + Block(k)) } }
        }
        NavRow("A widget from an app", "Anything your apps offer") { host.go("widgets") }
        NavRow("A widget made by Claude", "Say what you want, in this launcher's look") { host.go("claude") }
    }
}

@Composable
internal fun WidgetsPage(host: SettingsHost) {
    val ink = LocalInk.current
    var q by rememberSaveable { mutableStateOf("") }
    val all by produceState<List<WidgetOption>?>(null, Widgets.version) { value = host.widgets() }
    val shown = remember(all, q) { all?.let { l -> if (q.isBlank()) l else searchApps(l, q) { "${it.app} ${it.name}" } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPad()) {
        item(key = "field") { Field(q, "Find a widget") { q = it }; Spacer(Modifier.height(8.dp)) }
        val l = shown
        if (l == null) item(key = "wait") { T("Looking…", Modifier.padding(16.dp), size = 15.sp, color = ink.muted) }
        else if (l.isEmpty()) item(key = "none") { T("No widget matches.", Modifier.padding(16.dp), size = 15.sp, color = ink.muted) }
        else l.groupBy { it.app }.forEach { (app, ws) ->
            item(key = "app:$app") { Eyebrow(app, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 2.dp).semantics { heading() }) }
            items(ws, key = { "${it.info.provider.flattenToString()}@${it.info.profile.hashCode()}" }) { w -> NavRow(w.name, w.note) { host.addWidget(w) } }
        }
    }
}

private val IDEAS = listOf("the weather hour by hour", "a habit tracker I can tick off", "a countdown to a date", "sunrise, sunset and the moon")

@Composable
internal fun ClaudePage(c: Config, host: SettingsHost) {
    val ink = LocalInk.current
    var want by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf(WidgetSize.Wide) }
    val brief = claudeBrief(want, size, c, ink)
    Group("What should it show?") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { Field(want, "A widget that shows…") { want = it } }
        Chips(IDEAS.map { it to it }, want) { want = it }
        Segments("Best at", WidgetSize.entries.map { it to it.label }, size) { size = it }
    }
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Key("Open in Claude", Modifier.fillMaxWidth(), primary = true, enabled = want.isNotBlank()) { host.askClaude(brief) }
        Key("Copy the brief", Modifier.fillMaxWidth(), enabled = want.isNotBlank()) { host.copy(brief) }
    }
    Group("Then") {
        T("Claude makes the widget and shows a card. Press “Add to home screen” on it, and it comes here.",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), size = 15.sp, color = ink.muted, lineHeight = 21.sp)
    }
    Group("The brief Claude gets") {
        T(brief, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), size = 12.sp, color = ink.muted, lineHeight = 17.sp)
    }
}
