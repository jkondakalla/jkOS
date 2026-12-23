package net.jkos.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role as A11y
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.jkos.launcher.jkos.JkLook
import java.time.Instant
import java.time.ZoneId

// ── Look ─────────────────────────────────────────────────────────────────────

@Composable
internal fun LookPage(c: Config, s: SettingsStatus, host: SettingsHost, look: JkLook?) {
    Preview(c, s)
    val dark = c.dark(look)
    Group("Styling") {
        Grid(listOf(false, true), 2) { deck, m ->
            FaceCard(if (deck) "Deck" else "Journal", remember(deck, dark, c.scheme, look) { Looks.ink(Looks.face(deck, dark), c.scheme, look) }, deck == c.deck, m) {
                host.update { it.copy(styling = if (deck) "deck" else "journal") }
            }
        }
        Note(if (c.deck) "A device's screen, with icons set into it" else "Cardstock, with matte vinyl pins")
    }
    Group("Color") {
        Grid(listOf(false, true), 2) { d, m ->
            FaceCard(if (d) "Dark" else "Light", remember(d, c.deck, c.scheme, look) { Looks.ink(Looks.face(c.deck, d), c.scheme, look) }, d == dark, m) {
                host.update { it.copy(color = if (d) "dark" else "light") }
            }
        }
        if (look != null) SwitchRow("Same as jkOS", c.color.isEmpty(), "Light or dark, as your jkOS is") {
            host.update { it.copy(color = if (it.color.isEmpty()) (if (look.dark) "dark" else "light") else "") }
        }
    }
    Group("Accent") {
        Grid(Looks.schemes, if (bigText()) 1 else 2) { sc, m ->
            val k = remember(c.deck, dark, sc.id, look) { Looks.ink(Looks.face(c.deck, dark), sc.id, look) }
            AccentCard(if (sc.id == "jkos") "Your jkOS" else sc.label, k, sc.id == c.scheme, m) { host.update { it.copy(scheme = sc.id) } }
        }
    }
    Group(if (c.deck) "Icons" else "Type and icons") {
        if (!c.deck) Segments("Type", listOf("mono" to "Mono", "jkos" to "jkOS"), c.type) { v -> host.update { it.copy(type = v) } }
        Segments(if (c.deck) "Drawn as" else "Icons", listOf("glyph" to "Pixel", "ink" to "Ink", "color" to "Color"), c.icons,
            when (c.icons) { "glyph" -> if (c.deck) "Pixel icons set into the screen" else "Pixel icons as vinyl pins"; "ink" -> "Each app's own icon, in ink dots"; else -> "Each app's own icon, in the panel's colors" }) { v ->
            host.update { it.copy(icons = v) }
        }
        if (!c.deck) SwitchRow("Text effects", c.fx, "Pressed type on paper, a glow on dark") { host.update { it.copy(fx = !it.fx) } }
    }
    Group("Lock screen") {
        NavRow("Lock screen", if (s.live) "Live, in this look" else if (s.lock) "A still picture, in this look" else "Match it to this look") { host.go("lock") }
    }
    Group("Panel and motion") {
        if (dark && !c.deck) SwitchRow("Under glass", c.glass, "The panel sits a layer below the glass") { host.update { it.copy(glass = !it.glass) } }
        if (!c.deck) Segments("Paper texture", listOf(0 to "Off", 1 to "Fine", 2 to "Heavy"), c.texture) { v -> host.update { it.copy(texture = v) } }
        Segments("Moving between screens", listOf("slide" to "Slide", "eink" to "E-ink", "off" to "None"), c.transition) { v -> host.update { it.copy(transition = v) } }
        SwitchRow("Refresh flash", c.flash, "Blink like a panel when the screen changes") { host.update { it.copy(flash = !it.flash) } }
        SwitchRow("Match wallpaper", c.matchWallpaper, "Make the home wallpaper the same as Home") { host.update { it.copy(matchWallpaper = !it.matchWallpaper) } }
    }
}

/** The lock screen's picture, and the one switch that puts it there. */
@Composable
internal fun LockPage(c: Config, s: SettingsStatus, host: SettingsHost) {
    val ink = LocalInk.current
    Spacer(Modifier.height(10.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val art = LockArt.of(c.lock)
        // Worked out off the main thread; the last one stays up until the next is ready.
        val picture by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, ink, art, c.texture) {
            value = withContext(Dispatchers.Default) { LockScreen.still(570, 1272, ink, c.texture, art).asImageBitmap() }
        }
        Box(Modifier.width(190.dp).height(424.dp).clip(RoundedCornerShape(14.dp)).background(ink.paper)
            .border(1.5.dp, ink.line, RoundedCornerShape(14.dp)).semantics { contentDescription = "The lock screen's picture, ${art.title}" }) {
            picture?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize()) }
        }
    }
    Group("On this phone") {
        Segments("Design", LockArt.entries.map { it.id to it.title }, LockArt.of(c.lock).id) { v -> host.update { it.copy(lock = v) } }
        NavRow("Live lock screen", if (s.live) "On your lock screen" else if (s.lock) "A still picture is on now. Tap for the one that moves" else if (s.music) "It moves, and the record turns with your music" else "It moves. For your music's record, allow Tonearm") { host.action("live") }
        SwitchRow("Still picture instead", s.lock, "The same design, not moving") { host.action(if (s.lock) "lock-off" else "lock") }
    }
    Group("Your phone adds") {
        Note("The clock, date and weather, the unlock disc and your shortcut. The picture is made to fit the Weather clock.")
        Note(if (ink.dark) "For the clock, pick a light color in Wallpaper & style." else "For the clock, pick a dark color in Wallpaper & style, or it may be hard to read.")
    }
}

@Composable
private fun Note(text: String) = T(text, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), size = 13.sp, color = LocalInk.current.muted)

/** A corner of Home as it will look: the clock, a readout and a few of the person's apps. */
@Composable
private fun Preview(c: Config, s: SettingsStatus) {
    val ink = LocalInk.current
    val apps = remember(c.pinned, s.apps) { c.pinned.mapNotNull { k -> s.apps.firstOrNull { it.key == k } }.ifEmpty { s.apps }.take(4) }
    Spacer(Modifier.height(10.dp))
    Panel(Modifier.semantics(mergeDescendants = true) {}, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BigTime("2:58", 56)
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Eyebrow("Preview")
                Spacer(Modifier.height(4.dp))
                T("48°F", size = 19.sp, weight = FontWeight.Medium, role = Role.Readout, fx = Fx.Press)
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(2.dp).background(ink.ink))
        Spacer(Modifier.height(10.dp))
        Row {
            apps.forEach { t ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    AppIcon(t, 36.dp, c.icons)
                    Spacer(Modifier.height(4.dp))
                    T(t.label, size = 12.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
                }
            }
        }
    }
}

@Composable
private fun <V> Grid(list: List<V>, cols: Int, cell: @Composable (V, Modifier) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        list.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { cell(it, Modifier.weight(1f)) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private val Card = RoundedCornerShape(6.dp)

/** A face as a chip of its own stock, in its own ink. */
@Composable
private fun FaceCard(label: String, k: Ink, on: Boolean, m: Modifier, pick: () -> Unit) {
    val outer = LocalInk.current
    Column(m.option(on).tap(onClick = pick).border(if (on) 3.dp else 1.5.dp, if (on) outer.accent else outer.faint, Card).padding(5.dp)) {
        CompositionLocalProvider(LocalInk provides k) {
            Column(Modifier.fillMaxWidth().background(k.paper, RoundedCornerShape(3.dp)).border(1.dp, k.line, RoundedCornerShape(3.dp)).padding(horizontal = 9.dp, vertical = 8.dp)) {
                T("2:58", size = 22.sp, family = Type.clock(k.dark), weight = FontWeight.SemiBold, color = k.ink, maxLines = 1)
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(k.ink, k.accent, k.secondary).forEach { Box(Modifier.size(11.dp).background(it, RoundedCornerShape(2.dp))) }
                }
            }
        }
        T(label, Modifier.padding(start = 2.dp, top = 5.dp), size = 13.sp, maxLines = 1, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** An accent pair as this face prints it. */
@Composable
private fun AccentCard(label: String, k: Ink, on: Boolean, m: Modifier, pick: () -> Unit) {
    val ink = LocalInk.current
    Row(
        m.option(on).tap(onClick = pick).border(if (on) 3.dp else 1.5.dp, if (on) k.accent else ink.faint, Card).heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(13.dp, 24.dp).background(k.accent))
        Box(Modifier.size(13.dp, 24.dp).background(k.secondary))
        Spacer(Modifier.width(9.dp))
        // One colour per line, so a pair's name never clips.
        T(label.replace(" · ", "\n"), size = 13.sp, maxLines = 2, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
    }
}

// ── Home screen ──────────────────────────────────────────────────────────────

@Composable
internal fun HomePage(c: Config, host: SettingsHost) {
    Group("Apps") {
        NavRow("Apps on Home", if (c.pinned.isEmpty()) "None yet" else "${c.pinned.size} apps: add, remove, reorder") { host.go("pinned") }
        Segments("Columns", listOf(4 to "4", 5 to "5"), c.columns) { v -> host.update { it.copy(columns = v) } }
    }
    Group("Blocks") {
        val w = c.blocks.count { it.isWidget }
        NavRow("What Home shows", "Readouts, day, weather and widgets" + when (w) { 0 -> ""; 1 -> ": 1 widget"; else -> ": $w widgets" }) { host.go("blocks") }
    }
    Group("Readouts") {
        var slot by rememberSaveable { mutableIntStateOf(0) }
        val names = listOf("Left", "Middle", "Right")
        T("The three figures under the clock. Pick a place, then what it shows.", Modifier.padding(horizontal = 16.dp, vertical = 2.dp), size = 13.sp, color = LocalInk.current.muted)
        Segments(null, names.mapIndexed { i, n -> i to n }, slot) { slot = it }
        Chips(STAT_OPTIONS.map { it to if (it == "zone") "Clock: ${statName(it, c.zone)}" else statName(it, c.zone) }, c.stats[slot]) { v ->
            host.update { cfg -> cfg.copy(stats = cfg.stats.toMutableList().also { it[slot] = v }) }
        }
    }
}

// ── Apps & gestures ──────────────────────────────────────────────────────────

@Composable
internal fun GesturesPage(c: Config, host: SettingsHost) {
    Group("On Home") {
        SwitchRow("Swipe up for Apps", c.swipeUp) { host.update { it.copy(swipeUp = !it.swipeUp) } }
        SwitchRow("Swipe down for notifications", c.swipeDown) { host.update { it.copy(swipeDown = !it.swipeDown) } }
    }
    Group("The Apps list") {
        SwitchRow("Keyboard opens with Apps", c.searchKeyboard, "Start typing to search at once") { host.update { it.copy(searchKeyboard = !it.searchKeyboard) } }
        NavRow("Hidden apps", if (c.hidden.isEmpty()) "None" else "${c.hidden.size} hidden") { host.go("hidden") }
    }
}

// ── Less phone time ──────────────────────────────────────────────────────────

@Composable
internal fun LessPage(c: Config, host: SettingsHost) {
    Group("Opening from Apps") {
        SwitchRow("Ask for a code", c.appsCode, "Copy four digits on a shuffled keypad. Apps on Home open at once") { host.update { it.copy(appsCode = !it.appsCode) } }
    }
    Group("Focus pause") {
        T("A further wait before a distracting app opens from Apps.", Modifier.padding(horizontal = 16.dp, vertical = 2.dp), size = 13.sp, color = LocalInk.current.muted)
        Chips(listOf(0 to "Off", 5 to "5 s", 10 to "10 s", 20 to "20 s", 30 to "30 s"), c.focusDelay) { v -> host.update { it.copy(focusDelay = v) } }
        NavRow("Focus apps", if (c.distracting.isEmpty()) "None chosen yet" else "${c.distracting.size} chosen") { host.go("focus") }
    }
    Group("Pager") {
        SwitchRow("Pager on Do Not Disturb", c.pager, "Home becomes the time and your first four apps") { host.update { it.copy(pager = !it.pager) } }
    }
}

// ── jkOS account ─────────────────────────────────────────────────────────────

@Composable
internal fun AccountPage(s: SettingsStatus, host: SettingsHost) {
    val ink = LocalInk.current
    Group(if (s.jkEnv == "production") "jkOS" else "jkOS ${s.jkEnv}") {
        if (s.jkUser != null) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Led(true)
                Spacer(Modifier.width(12.dp))
                Column { T(s.jkUser, size = 18.sp, role = Role.Title); T("Signed in", size = 13.sp, color = ink.muted) }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Key("Refresh now", Modifier.fillMaxWidth()) { host.action("sync") }
                Key("Sign out", Modifier.fillMaxWidth()) { host.action("signout") }
            }
        } else {
            T("Sign in to see your BeigeBoard day on Home, tick it off there, and follow your jkOS look.",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), size = 15.sp, color = ink.muted, lineHeight = 21.sp)
            Key("Sign in", Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(), primary = true) { host.action("signin") }
        }
        s.jkMessage?.let { T(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, size = 13.sp, color = ink.danger) }
    }
}

// ── Region & weather ─────────────────────────────────────────────────────────

internal fun issueText(w: WeatherIssue?) = when (w) {
    WeatherIssue.NeedsPermission -> "Needs location access, or a place you pick"
    WeatherIssue.NoLocation -> "The phone has no location yet"
    WeatherIssue.Failed -> "The last forecast didn't arrive"
    null -> null
}

@Composable
internal fun RegionPage(c: Config, s: SettingsStatus, host: SettingsHost) {
    Group("Time") { NavRow("World clock", zoneCity(c.zone)) { host.go("zone") } }
    Group("Weather") {
        val name = if (c.place.isBlank()) "Automatic" else c.place.substringBefore('|')
        NavRow("Weather place", listOfNotNull(name, issueText(s.weatherIssue)).joinToString("\n")) { host.go("place") }
        Segments("Temperature", listOf("f" to "°F", "c" to "°C"), if (c.units == "c") "c" else "f") { v -> host.update { it.copy(units = v) } }
    }
}

private val ZONES = listOf(
    "Pacific/Honolulu", "America/Anchorage", "America/Los_Angeles", "America/Denver", "America/Chicago", "America/New_York",
    "America/Sao_Paulo", "Atlantic/Reykjavik", "Europe/London", "Europe/Paris", "Europe/Berlin", "Africa/Lagos",
    "Africa/Johannesburg", "Europe/Moscow", "Asia/Dubai", "Asia/Karachi", "Asia/Kolkata", "Asia/Dhaka", "Asia/Bangkok",
    "Asia/Singapore", "Asia/Shanghai", "Asia/Tokyo", "Australia/Sydney", "Pacific/Auckland", "UTC",
)
private val REGIONS = setOf("Africa", "America", "Antarctica", "Arctic", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")
private val ALL_ZONES by lazy { ZoneId.getAvailableZoneIds().filter { it.substringBefore('/') in REGIONS }.sortedBy(::zoneCity) + "UTC" }

@Composable
internal fun listPad() = PaddingValues(start = 20.dp, end = 20.dp, top = underHeader(), bottom = aboveFoot())

@Composable
internal fun ZonePage(c: Config, host: SettingsHost) {
    var q by rememberSaveable { mutableStateOf("") }
    val now = remember { System.currentTimeMillis() }
    val shown = remember(q, c.zone) {
        if (q.isBlank()) (listOf(c.zone) + ZONES).distinct() else searchApps(ALL_ZONES, q, ::zoneCity)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPad()) {
        item(key = "field") { Field(q, "Search every city") { q = it }; Spacer(Modifier.height(8.dp)) }
        if (shown.isEmpty()) item(key = "none") { Note("No time zone is named after “${q.trim()}”. Try a bigger city nearby.") }
        items(shown, key = { it }) { z ->
            val id = remember(z) { runCatching { ZoneId.of(z) }.getOrDefault(ZoneId.systemDefault()) }
            val days = dayOffset(now, ZoneId.systemDefault(), id)
            PickRow(zoneCity(z), z == c.zone, side = shortTime(Instant.ofEpochMilli(now).atZone(id)) + when { days > 0 -> " +1"; days < 0 -> " −1"; else -> "" }) {
                host.update { it.copy(zone = z) }; host.go("region")
            }
        }
    }
}

private sealed interface Search {
    data object Idle : Search
    data object Asking : Search
    data object Failed : Search
    data class Found(val q: String, val places: List<String>) : Search
}

@Composable
internal fun PlacePage(c: Config, s: SettingsStatus, host: SettingsHost) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var q by rememberSaveable { mutableStateOf("") }
    var state by remember { mutableStateOf<Search>(Search.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun choose(place: String) { host.update { it.copy(place = place) }; host.action("weather") }
    // Only on Search, never while typing: a half-typed place needn't leave the phone.
    fun ask() {
        val want = q.trim()
        if (want.isEmpty()) return
        focus.clearFocus()
        job?.cancel()
        state = Search.Asking
        job = scope.launch { state = host.searchPlaces(want)?.let { Search.Found(want, it) } ?: Search.Failed }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPad()) {
        item(key = "now") {
            Panel(padding = 0.dp) {
                Spacer(Modifier.height(6.dp))
                PickRow("Automatic", c.place.isBlank(), if (s.location) "This phone's rough location" else "Needs location access") {
                    choose(""); if (!s.location) host.action("location")
                }
                if (c.place.isNotBlank()) PickRow(c.place.substringBefore('|'), true) {}
                Spacer(Modifier.height(6.dp))
            }
            Spacer(Modifier.height(16.dp))
            Field(q, "Search a city", ImeAction.Search, ::ask) { q = it; if (it.isEmpty()) { job?.cancel(); state = Search.Idle } }
            Spacer(Modifier.height(10.dp))
            Key("Search", Modifier.fillMaxWidth(), enabled = q.isNotBlank() && state != Search.Asking) { ask() }
            Spacer(Modifier.height(8.dp))
        }
        when (val st = state) {
            Search.Idle -> {}
            Search.Asking -> item(key = "asking") { Note("Searching…") }
            Search.Failed -> item(key = "failed") { Note("Couldn't reach the city search. Check the connection and try again.", bad = true) }
            is Search.Found -> {
                if (st.places.isEmpty()) item(key = "none") { Note("Nothing found for “${st.q}”.") }
                items(st.places.distinct(), key = { it }) { r ->
                    PickRow(r.substringBefore('|'), r == c.place) { choose(r); host.go("region") }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String, bad: Boolean = false) {
    val ink = LocalInk.current
    T(text, Modifier.padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, size = 15.sp, color = if (bad) ink.danger else ink.muted, lineHeight = 21.sp)
}

// ── Phone access ─────────────────────────────────────────────────────────────

@Composable
internal fun PhonePage(s: SettingsStatus, host: SettingsHost) {
    Group("May read") {
        AccessRow("Calendar", "Today's events, on Home", if (s.calendar) "granted" else "grant") { host.action(if (s.calendar) "appinfo" else "calendar") }
        AccessRow("Location", "Rough only, for the forecast", if (s.location) "granted" else "grant") { host.action(if (s.location) "appinfo" else "location") }
        AccessRow("Health Connect", "Today's steps and calories", s.health) { host.action("health") }
        AccessRow("What's playing", "Plexamp and Audible, for the record", if (s.music) "granted" else "grant") { host.action("music") }
    }
    Group("This phone") {
        NavRow("Default home app", if (s.isDefaultHome) "jkOS Launcher" else "Another app. Tap to choose", out = true) { host.action("default") }
        NavRow("Phone settings", out = true) { host.action("phone") }
    }
}

@Composable
private fun AccessRow(name: String, why: String, state: String, onClick: () -> Unit) {
    val ink = LocalInk.current
    Row(
        Modifier.fillMaxWidth().semantics { role = A11y.Button }.tap(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            T(name, size = 16.sp, role = Role.Title, fx = Fx.Press)
            Spacer(Modifier.height(2.dp))
            T(why, size = 13.sp, color = ink.muted)
        }
        Spacer(Modifier.width(12.dp))
        if (state == "granted") { Led(true); Spacer(Modifier.width(8.dp)); T("Allowed", size = 14.sp, color = ink.muted) }
        else Tape(if (state == "missing") "Install" else "Allow", color = ink.accent)
    }
}

// ── Lists of apps ────────────────────────────────────────────────────────────

@Composable
internal fun PinnedPage(c: Config, s: SettingsStatus, host: SettingsHost) {
    val ink = LocalInk.current
    var q by rememberSaveable { mutableStateOf("") }
    val byKey = remember(s.apps) { s.apps.associateBy { it.key } }
    val rest = remember(s.apps, c.pinned, q) { s.apps.filter { it.key !in c.pinned }.let { l -> if (q.isBlank()) l else searchApps(l, q) { it.label } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPad()) {
        item(key = "h1") { Eyebrow("On Home, in order", Modifier.padding(vertical = 6.dp)) }
        if (c.pinned.isEmpty()) item(key = "empty") { Note("Nothing yet. Add apps below.") }
        itemsIndexed(c.pinned, key = { _, k -> "p$k" }) { i, k ->
            val t = byKey[k] ?: Tile(k, k.substringBefore('/').substringAfterLast('.'), k.substringBefore('/'))
            fun move(d: Int) = host.update { cfg ->
                val l = cfg.pinned.toMutableList(); val at = l.indexOf(k); val to = at + d
                if (at < 0 || to !in l.indices) cfg else { l.add(to, l.removeAt(at)); cfg.copy(pinned = l) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(t, 28.dp, c.icons)
                Spacer(Modifier.width(12.dp))
                T(t.label, Modifier.weight(1f), size = 16.sp, maxLines = 1, role = Role.Title)
                GlyphKey("▲", "Move ${t.label} earlier", color = if (i == 0) ink.faint else ink.ink) { move(-1) }
                GlyphKey("▼", "Move ${t.label} later", color = if (i == c.pinned.lastIndex) ink.faint else ink.ink) { move(1) }
                GlyphKey("✕", "Remove ${t.label} from Home", color = ink.danger) { host.update { it.copy(pinned = it.pinned - k) } }
            }
        }
        item(key = "h2") {
            Spacer(Modifier.height(14.dp)); Perf(); Spacer(Modifier.height(14.dp))
            Eyebrow("Add an app"); Spacer(Modifier.height(8.dp))
            Field(q, "Find an app") { q = it }
            Spacer(Modifier.height(6.dp))
        }
        if (rest.isEmpty() && q.isNotBlank()) item(key = "none") { Note("No app matches “${q.trim()}”.") }
        items(rest, key = { "a${it.key}" }) { t ->
            Row(
                Modifier.fillMaxWidth().semantics { role = A11y.Button }.tap(label = "Add ${t.label} to Home") { host.add { if (t.key in it.pinned) it else it.copy(pinned = it.pinned + t.key) } }
                    .heightIn(min = 48.dp).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(t, 28.dp, c.icons)
                Spacer(Modifier.width(12.dp))
                T(t.label, Modifier.weight(1f), size = 16.sp, maxLines = 1, role = Role.Title)
                if (t.work) { Tape("work", color = ink.secondary); Spacer(Modifier.width(8.dp)) }
                T("+", Modifier.padding(horizontal = 16.dp), size = 20.sp, color = ink.accent, weight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun TogglePage(apps: List<Tile>, c: Config, about: String, on: (Tile) -> Boolean, flip: (Tile) -> Unit) {
    val ink = LocalInk.current
    var q by rememberSaveable { mutableStateOf("") }
    // Chosen ones first, as they stood on opening: a row doesn't jump away when it's tapped.
    val first = remember(apps) { apps.filter(on).map { it.key }.toSet() }
    val shown = remember(apps, q, first) { if (q.isBlank()) apps.sortedBy { it.key !in first } else searchApps(apps, q) { it.label } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPad()) {
        item(key = "field") {
            T(about, size = 14.sp, color = ink.muted); Spacer(Modifier.height(12.dp))
            Field(q, "Find an app") { q = it }
            Spacer(Modifier.height(8.dp))
        }
        if (shown.isEmpty()) item(key = "none") { Note(if (q.isBlank()) "Reading your apps…" else "No app matches “${q.trim()}”.") }
        items(shown, key = { it.key }) { t ->
            val v = on(t)
            Row(
                Modifier.fillMaxWidth().semantics { role = A11y.Checkbox; toggleableState = ToggleableState(v) }.tap { flip(t) }.heightIn(min = 50.dp).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(t, 28.dp, c.icons)
                Spacer(Modifier.width(12.dp))
                T(t.label, Modifier.weight(1f), size = 16.sp, maxLines = 1, role = Role.Title)
                if (t.work) { Tape("work", color = ink.secondary); Spacer(Modifier.width(10.dp)) }
                Check(v)
            }
        }
    }
}

/** A tick box, inked when set. */
@Composable
private fun Check(on: Boolean) {
    val ink = LocalInk.current
    val shape = RoundedCornerShape(3.dp)
    Box(Modifier.padding(end = 4.dp).size(22.dp).background(if (on) ink.accent else ink.paper2, shape).border(2.dp, if (on) ink.ink else ink.muted, shape), contentAlignment = Alignment.Center) {
        if (on) Box(Modifier.size(10.dp).background(ink.paper, RoundedCornerShape(1.dp)))
    }
}

// ── About ────────────────────────────────────────────────────────────────────

@Composable
internal fun AboutPage(s: SettingsStatus) {
    val ink = LocalInk.current
    Group("jkOS Launcher") {
        listOf(
            "Version" to s.version,
            "jkOS" to s.jkEnv,
            "Weather" to "Open-Meteo, location rounded to ~1 km",
            "Type" to "IBM Plex, Fraunces, Josefin Slab (SIL OFL 1.1)",
        ).forEach { (k, v) ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) {}) {
                T(k, size = 13.sp, color = ink.muted)
                Spacer(Modifier.height(2.dp))
                T(v, size = 15.sp)
            }
        }
    }
}
