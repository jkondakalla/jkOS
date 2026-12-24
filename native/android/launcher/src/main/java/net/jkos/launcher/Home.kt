package net.jkos.launcher

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import net.jkos.launcher.tonearm.Resume
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.jkos.launcher.jkos.Auth
import net.jkos.launcher.jkos.BoardItem
import net.jkos.launcher.jkos.Jkos
import net.jkos.launcher.jkos.News
import net.jkos.launcher.jkos.Pictures
import net.jkos.launcher.jkos.peekable
import net.jkos.launcher.jkos.Story
import net.jkos.launcher.plex.Plex
import net.jkos.launcher.tonearm.Fav
import net.jkos.launcher.tonearm.Favorites
import net.jkos.launcher.tonearm.Playing
import net.jkos.launcher.tonearm.Sessions
import net.jkos.launcher.tonearm.Shelf
import net.jkos.launcher.tonearm.watchDay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** One app on Home or in the drawer, as the screen draws it. */
data class Tile(val key: String, val label: String, val pkg: String, val work: Boolean = false)

/** Everything Home draws: a plain value, so the screenshot test can build one. */
data class HomeModel(
    val config: Config,
    val now: Long,
    val zone: ZoneId,
    val events: List<Event>,
    val board: List<BoardItem>,
    val boardLinked: Boolean,
    val weather: Weather?,
    val steps: Long?,
    val calories: Int?,
    val battery: Int,
    val charging: Boolean,
    val alarm: Long?,
    val dnd: Boolean,
    val breakMs: Long?,
    val pinned: List<Tile>,
    val calendarDenied: Boolean,
    val weatherIssue: WeatherIssue? = null,
    val offline: Boolean = false,
    /** On the record, or last on it. Null where there is no record: no player, or no access to one. */
    val playing: Playing? = null,
    val shelf: Shelf = Shelf(),
    /** A story's picture, fetched when its page comes up. */
    val photo: suspend (Story) -> android.graphics.Bitmap? = { null },
    /** The news beside the date; null with it switched off, or before there is any. */
    val headline: Story? = null,
    /** What a hold on the headline lets down, the headline first. */
    val stories: List<Story> = emptyList(),
    /** The record app is on its way: started, and not heard yet. */
    val waking: Boolean = false,
    /** Goes up each time the person comes back to Home. */
    val visit: Int = 0,
)

interface HomeActions {
    fun open(key: String)
    fun hold(key: String)
    fun drawer()
    fun settings()
    fun shade()
    fun toggle(item: BoardItem)
    fun calendarAt(ms: Long)
    fun clock()
    fun grantCalendar()
    fun grantHealth()
    fun fixWeather(issue: WeatherIssue) {}
    /** The bare paper, held. */
    fun holdPaper() {}
    fun holdWidget(id: Int) {}
    /** Every line of the day, when Home has room for only some. */
    fun wholeDay(lines: List<Pair<String, () -> Unit>>) {}
    fun arrange() {}
    /** "toggle", "previous" or "next", to the app on the record. */
    fun music(cmd: String) {}
    fun player() {}
    fun start(f: Fav) {}
    fun favorites() {}
    fun article(url: String) {}
    fun news() {}
    /** The room Home was drawn in, upright. */
    fun measured(room: HomeRoom) {}
}

@Composable
fun HomeScreen(a: MainActivity) {
    // The minute, ticking on the minute, and re-read on every resume.
    val now by produceState(System.currentTimeMillis(), a.resumes) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000 - value % 60_000 + 50)
        }
    }
    val f = a.feeds
    val c = a.config
    // The watch counts too: it stands in while Health Connect has nothing to say.
    val day = watchDay(a.watch.health, Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate(), ZoneId.systemDefault())
    val model = HomeModel(
        config = c, now = now, zone = ZoneId.systemDefault(),
        events = f.events.filter { it.end > now },
        board = Jkos.today, boardLinked = Auth.user != null,
        weather = f.weather, steps = f.steps ?: day?.steps?.toLong(), calories = f.calories ?: day?.kcal,
        battery = f.battery, charging = f.charging, alarm = f.alarm, dnd = f.dnd,
        breakMs = f.longestBreak(now),
        pinned = c.pinned.map { Tile(it, a.labelOf(it), AppRepo.pkgOf(it)) },
        calendarDenied = f.calendarDenied, weatherIssue = f.weatherIssue, offline = Jkos.offline,
        playing = a.deck.last, shelf = Favorites.shelf(),
        headline = News.headline.takeIf { Ticker.on }, stories = remember(News.stories, News.headline, now) { peekable(News.stories, News.headline, now) },
        photo = Pictures::of,
        waking = Resume.starting != null, visit = a.resumes,
    )
    // Only while Home is drawn: nothing here runs, or fetches, behind another app.
    LaunchedEffect(now, Ticker.on, Ticker.every, Ticker.following) { if (Ticker.on) News.beat(now, Ticker.every, Ticker.following) }
    LaunchedEffect(a.deck.last, Favorites.starting, Favorites.list) { Favorites.heard(a.deck.last) }
    LaunchedEffect(a.deck.now) { if (a.deck.now?.pkg == Sessions.AUDIBLE) Favorites.reread() }
    LaunchedEffect(Favorites.trouble) {
        Favorites.trouble?.let { t ->
            val pkg = if (t.startsWith("Audible")) Sessions.AUDIBLE else Sessions.PLEXAMP
            a.notice = Notice(t, "Open it") { openPlayer(a, pkg) }; Favorites.trouble = null
        }
    }
    HomeView(model, object : HomeActions {
        override fun article(url: String) { a.intent(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        override fun news() = a.openNews()
        override fun open(key: String) = a.open(key)
        override fun hold(key: String) = a.appSheet(key, fromHome = true)
        override fun drawer() { a.screen = Screen.Drawer }
        override fun settings() = a.openSettings()
        override fun shade() = a.expandNotifications()
        override fun toggle(item: BoardItem) = Jkos.toggle(item) { a.notice = Notice("BeigeBoard didn't save that") }
        override fun calendarAt(ms: Long) {
            a.intent(Intent(Intent.ACTION_VIEW, ContentUris.appendId(CalendarContract.CONTENT_URI.buildUpon().appendPath("time"), ms).build()))
        }
        override fun clock() { a.intent(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        override fun grantCalendar() = a.ask(Manifest.permission.READ_CALENDAR)
        override fun fixWeather(issue: WeatherIssue) = when (issue) {
            WeatherIssue.NeedsPermission -> a.ask(Manifest.permission.ACCESS_COARSE_LOCATION)
            WeatherIssue.NoLocation -> a.openSettings("place")
            WeatherIssue.Failed -> f.refreshWeather(c.place)
        }
        override fun holdPaper() {
            a.sheet = SheetSpec("Home", listOf(
                "Add a widget" to { a.openSettings("widgets") },
                "Arrange blocks" to { a.openSettings("blocks") },
                "Arrange Home apps" to { a.openSettings("pinned") },
                "All settings" to { a.openSettings() },
            ))
        }
        override fun holdWidget(id: Int) = a.widgetSheet(id)
        override fun wholeDay(lines: List<Pair<String, () -> Unit>>) { a.sheet = SheetSpec("Today", lines) }
        override fun arrange() = a.openSettings("blocks")
        override fun measured(room: HomeRoom) { a.homeRoom = room }
        override fun music(cmd: String) = musicCommand(a, cmd)
        override fun player() = openPlayer(a, a.deck.last?.pkg)
        override fun start(f: Fav) = Favorites.start(f)
        override fun favorites() { Plex.refresh(); a.crate = true }
        override fun grantHealth() = a.askHealth()
    })
}

// ── Formatting ───────────────────────────────────────────────────────────────

internal val HM = DateTimeFormatter.ofPattern("h:mm", Locale.US)

/** "2:58p": the house's short time. */
fun shortTime(t: ZonedDateTime): String = HM.format(t) + if (t.hour < 12) "a" else "p"

fun shortTime(ms: Long, z: ZoneId): String = shortTime(Instant.ofEpochMilli(ms).atZone(z))

fun duration(ms: Long): String {
    val m = (ms / 60_000).toInt()
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
}

internal fun deg(f: Int, units: String) = if (units == "c") "${((f - 32) * 5.0 / 9).roundToInt()}°" else "$f°"

val STAT_OPTIONS = listOf("zone", "steps", "calories", "break", "tasks", "battery", "alarm", "none")

fun statName(id: String, zone: String) = when (id) {
    "zone" -> zone.substringAfterLast('/').replace('_', ' ')
    "steps" -> "Steps"; "calories" -> "Calories"; "break" -> "Free block"; "tasks" -> "Tasks"
    "battery" -> "Battery"; "alarm" -> "Next alarm"; else -> "Off"
}

// ── The screen ───────────────────────────────────────────────────────────────

@Composable
fun HomeView(m: HomeModel, act: HomeActions) {
    val c = m.config
    val swipe = with(LocalDensity.current) { 70.dp.toPx() }
    val haptics = LocalHapticFeedback.current
    val actions by rememberUpdatedState(act)
    val screen = LocalConfiguration.current
    val record = remember { RecordSwipe() }
    val scope = rememberCoroutineScope()
    var settling by remember { mutableStateOf<Job?>(null) }
    var root by remember { mutableStateOf(Offset.Zero) }
    val wide = screen.screenWidthDp > screen.screenHeightDp
    val peek = remember { NewsPeek() }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { root = it.positionInRoot() }
            // Apps and keys take their own touches, so this only sees bare paper.
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); actions.holdPaper() })
            }
            .pointerInput(c.swipeUp, c.swipeDown) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Told by where the finger landed, not by where it had got to when this became a swipe.
                    val its = record.owns(root + down.position)
                    var dy = 0f
                    var past = 0f
                    val first = awaitVerticalTouchSlopOrCancellation(down.id) { change, over -> change.consume(); past = over } ?: return@awaitEachGesture
                    if (its) { settling?.cancel(); record.begin(); record.drag(past) } else dy = past
                    val whole = verticalDrag(first.id) { val d = it.positionChange().y; if (its) record.drag(d) else dy += d; it.consume() }
                    when {
                        its -> settling = scope.launch { record.end() }
                        !whole -> {}
                        dy < -swipe && c.swipeUp -> actions.drawer()
                        dy > swipe && c.swipeDown -> actions.shade()
                    }
                }
            }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp, bottom = 6.dp),
    ) {
        if (c.pager && m.dnd) { PagerView(m, act); return@Column }

        val lines = lines()
        if (wide) Row(Modifier.weight(1f)) {
            // What the clock's column can't hold goes over the apps.
            var left by remember { mutableFloatStateOf(0f) }
            val blocks = c.blocks
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Masthead(m, act, record, peek)
                BoxWithConstraints(Modifier.weight(1f)) {
                    val room = maxHeight.value
                    SideEffect { left = room }
                    BlockRows(fitRows(blocks, room, lines), m, act, lines)
                }
            }
            Spacer(Modifier.width(28.dp))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                BoxWithConstraints(Modifier.weight(1f)) {
                    val rows = minOf(appRows(m.pinned.size, c.columns), (maxHeight.value / lines.app(c.columns)).toInt().coerceAtLeast(1))
                    val apps = rows * lines.app(c.columns)
                    val above = maxHeight.value - apps
                    val rest = if (left == 0f) emptyList() else fitRows(blocks, left, lines).over
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) { Blocks(rest, m, act, lines, above, m.pinned.size - rows * c.columns) }
                        Column(Modifier.height(apps.dp)) { AppGrid(m.pinned, c, act, rows) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Footer(act)
            }
        } else {
            Masthead(m, act, record, peek)
            BoxWithConstraints(Modifier.weight(1f)) {
                val room = HomeRoom(maxHeight.value, lines)
                SideEffect { actions.measured(room) }
                val rows = minOf(appRows(m.pinned.size, c.columns), room.maxAppRows(c.columns))
                Column(Modifier.fillMaxSize()) {
                    val apps = rows * lines.app(c.columns)
                    Box(Modifier.weight(1f)) { Blocks(c.blocks, m, act, lines, room.dp - apps, m.pinned.size - rows * c.columns) }
                    Column(Modifier.height(apps.dp)) { AppGrid(m.pinned, c, act, rows) }
                }
            }
            Spacer(Modifier.height(10.dp))
            Footer(act)
        }
    }
    NewsList(peek, m, act)
    }
}

/** The line heights at this phone's text size. Android scales large text less, so it is asked at 16 sp. */
@Composable
private fun lines(): Lines = Lines(with(LocalDensity.current) { 16.sp.toDp().value / 16f })

/**
 * The person's blocks, filling [room] dp exactly: nothing scrolls and nothing is cut. If the text
 * size or a turned phone leaves too little for them all, the last ones give way and a line says so.
 */
@Composable
private fun Blocks(blocks: List<Block>, m: HomeModel, act: HomeActions, l: Lines, room: Float, appsOver: Int) {
    val all = fitRows(blocks, room - BELOW, l)
    val fit = if (all.over.isEmpty() && appsOver <= 0) all else fitRows(blocks, room - BELOW - 12 - 16 * l.fs, l)
    BlockRows(fit, m, act, l) {
        val hidden = fit.over.size
        if (hidden > 0 || appsOver > 0) {
            val what = listOfNotNull(
                fit.over.singleOrNull()?.let(::blockName) ?: if (hidden > 0) "$hidden blocks" else null,
                if (appsOver > 0) "$appsOver app${if (appsOver > 1) "s" else ""}" else null,
            ).joinToString(" and ")
            Eyebrow("No room for $what ›", Modifier.tap(onClick = act::arrange).padding(vertical = 6.dp), color = LocalInk.current.muted)
        }
    }
}

@Composable
private fun BlockRows(fit: Fit, m: HomeModel, act: HomeActions, l: Lines, foot: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxSize()) {
        // The first block sits right under the clock, whose own line already leaves the room.
        fit.rows.forEachIndexed { i, (row, h) ->
            if (i > 0) Spacer(Modifier.height(GAP.dp))
            BlockRow(row, m, act, l, Modifier.height(h.dp))
        }
        foot()
    }
}

/** Clear paper between the last block and the apps. */
private const val BELOW = 8f

@Composable
private fun BlockRow(row: List<Block>, m: HomeModel, act: HomeActions, l: Lines, size: Modifier) {
    when (row[0].kind) {
        "stats" -> StatsBlock(m, act, size)
        "widget" -> Row(size.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { b -> WidgetBlock(b, { act.holdWidget(b.id) }, Modifier.weight(1f).fillMaxHeight()) }
            if (row.size == 1 && row[0].half) Spacer(Modifier.weight(1f))
        }
        else -> DayCard(row, m, act, l, size)
    }
}

/** Today with the weather at its foot when they are neighbours, or either one alone, with as many lines as the card holds. */
@Composable
private fun DayCard(row: List<Block>, m: HomeModel, act: HomeActions, l: Lines, size: Modifier) {
    val ink = LocalInk.current
    val both = row.size == 2
    BoxWithConstraints(
        size.fillMaxWidth().background(ink.card, PanelShape).border(2.dp, ink.ink.copy(alpha = 0.82f), PanelShape)
            // The weather line keeps the foot's own room, so that a finger low on it still finds it.
            .padding(start = CARD_PAD.dp, top = CARD_PAD.dp, end = CARD_PAD.dp, bottom = if (both) 0.dp else CARD_PAD.dp),
    ) {
        val high = maxHeight.value
        if (both) { DayAndWeather(m, act, l, high); return@BoxWithConstraints }
        Column(Modifier.fillMaxSize()) {
            if (row[0].kind == "today") dayRows(m, act).let { TodayBlock(it, eventsIn(high - l.eventsHead, l, it.size), m, act, l) }
            else {
                val days = m.weather?.let { daysFrom(it.days, Instant.ofEpochMilli(m.now).atZone(m.zone).toLocalDate()) }.orEmpty()
                WeatherBlock(days.take(((high - l.daysHead) / l.day).toInt().coerceAtLeast(1)), m, act, l)
            }
        }
    }
}

/** The three readouts. */
@Composable
private fun StatsBlock(m: HomeModel, act: HomeActions, size: Modifier) {
    val ink = LocalInk.current
    Row(
        size.fillMaxWidth().background(ink.card, PanelShape)
            .border(2.dp, ink.ink.copy(alpha = 0.82f), PanelShape),
    ) {
        m.config.stats.forEachIndexed { i, id ->
            if (i > 0) VDots()
            Stat(id, m, act)
        }
    }
}

@Composable
private fun VDots() {
    val ink = LocalInk.current
    Box(Modifier.width(2.dp).fillMaxHeight().padding(vertical = 6.dp).drawBehind {
        drawLine(ink.faint, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), size.width,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(size.width, size.width * 1.6f)))
    })
}

@Composable
private fun RowScope.Stat(id: String, m: HomeModel, act: HomeActions) {
    val ink = LocalInk.current
    val c = m.config
    val there = runCatching { ZoneId.of(c.zone) }.getOrDefault(m.zone)
    val (value, onTap) = when (id) {
        "zone" -> shortTime(Instant.ofEpochMilli(m.now).atZone(there)) to null
        "steps" -> (m.steps?.let { "%,d".format(it) } ?: "—") to (if (m.steps == null) act::grantHealth else null)
        "calories" -> (m.calories?.let { "%,d".format(it) } ?: "—") to (if (m.calories == null) act::grantHealth else null)
        "break" -> (m.breakMs?.let(::duration) ?: "—") to (if (m.calendarDenied) act::grantCalendar else null)
        "tasks" -> (if (m.board.isEmpty()) "—" else "${m.board.count { it.done }} / ${m.board.count { it.checkable }}") to null
        "battery" -> (if (m.battery >= 0) "${m.battery}%" else "—") to null
        "alarm" -> (m.alarm?.let { shortTime(it, m.zone) } ?: "none") to act::clock
        else -> "" to null
    }
    Column(
        Modifier.weight(1f).fillMaxHeight().then(if (onTap != null) Modifier.tap(onClick = onTap) else Modifier).padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val ahead = if (id == "zone") dayOffset(m.now, m.zone, there) else 0
        Eyebrow(statName(id, c.zone) + when { ahead > 0 -> " +1"; ahead < 0 -> " -1"; else -> "" }, color = ink.muted)
        Spacer(Modifier.height(3.dp))
        T(value, size = 21.sp, weight = FontWeight.Medium, maxLines = 1, role = Role.Readout, fx = Fx.Press)
    }
}

/** One line of the day: a phone calendar event or a BeigeBoard item. */
internal data class DayRow(val time: String, val sort: String, val title: String, val tag: String?, val done: Boolean?,
                          val now: Boolean, val onTap: (() -> Unit)?,
                          val from: Long? = null, val to: Long? = null)

internal fun dayRows(m: HomeModel, act: HomeActions): List<DayRow> {
    val date = Instant.ofEpochMilli(m.now).atZone(m.zone).toLocalDate()
    fun at(t: String) = date.atTime(t.take(2).toInt(), t.drop(3).toInt()).atZone(m.zone)
    val hm = Instant.ofEpochMilli(m.now).atZone(m.zone).let { "%02d:%02d".format(it.hour, it.minute) }
    return buildList {
        m.events.forEach { e ->
            val b = Instant.ofEpochMilli(e.begin).atZone(m.zone)
            add(DayRow(if (e.allDay) "all day" else shortTime(b), if (e.allDay) "00:00" else "%02d:%02d".format(b.hour, b.minute),
                e.title, null, null, !e.allDay && e.begin <= m.now && m.now < e.end, { act.calendarAt(e.begin) },
                e.begin.takeIf { !e.allDay }, e.end))
        }
        m.board.forEach { b ->
            val isNow = b.time != null && !b.done && (if (b.end != null) hm >= b.time && hm < b.end else false)
            add(DayRow(b.time?.let { tm -> shortTime(at(tm)) } ?: "today",
                b.time ?: "99", b.title, if (b.kind == "event") "jk·event" else "jk", if (b.checkable) b.done else null, isNow,
                if (b.checkable) ({ act.toggle(b) }) else null,
                b.time?.let { at(it).toInstant().toEpochMilli() }, b.end?.let { at(it).toInstant().toEpochMilli() }))
        }
    }.sortedBy { it.sort }
}

/** [lit] marks the lines of one hour; [seen] is how many can be seen while the weather's hours cover the rest. */
@Composable
internal fun TodayBlock(rows: List<DayRow>, room: Int, m: HomeModel, act: HomeActions, l: Lines, lit: (DayRow) -> Boolean = { false }, seen: Int? = null) {
    val ink = LocalInk.current
    val over = rows.size - room
    val whole = { act.wholeDay(rows.map { r -> "${r.time}  ${r.title}${if (r.done == true) " (done)" else ""}" to (r.onTap ?: {}) }) }
    Row(
        Modifier.fillMaxWidth().height(l.eventsHead.dp).then(if (over > 0) Modifier.tap(label = "Today, $over more", onClick = whole) else Modifier),
        verticalAlignment = Alignment.Top,
    ) {
        Eyebrow("Today")
        if (over > 0) { Spacer(Modifier.width(12.dp)); Eyebrow("+$over more ›", color = ink.accent) }
        Spacer(Modifier.weight(1f))
        if (m.boardLinked) {
            val left = m.board.count { it.checkable && !it.done }
            Eyebrow(if (m.offline) "Offline" else if (left > 0) "$left to do" else "BeigeBoard", color = ink.faint)
        }
    }
    when {
        rows.isEmpty() && m.calendarDenied && !m.boardLinked ->
            T("Tap to show your calendar", Modifier.tap(onClick = act::grantCalendar).padding(vertical = 6.dp), size = 15.sp, color = ink.muted, maxLines = 1)
        rows.isEmpty() -> T("Nothing else today", Modifier.padding(vertical = 6.dp), size = 16.sp, color = ink.muted, maxLines = 1)
        else -> {
            // Under the hours every line can be reached, and the list moves to the lit one.
            val shown = if (seen != null && rows.size > room) rows else pickDay(rows, room) { it.done == true }
            val firstNow = shown.indexOfFirst { it.now }
            val lead = if (seen == null) 0 else (shown.indexOfFirst(lit).takeIf { it >= 0 }?.let { minOf(shown.indexOfLast(lit) - seen + 1, it) } ?: 0).coerceAtLeast(0)
            val moved by animateFloatAsState(lead * l.event, tween(200), label = "list")
            Column(if (seen == null) Modifier else Modifier.under().graphicsLayer { translationY = -moved.dp.toPx() }) { shown.forEachIndexed { i, r ->
                val glow by animateFloatAsState(if (lit(r)) 1f else 0f, tween(140), label = "lit")
                Row(Modifier.fillMaxWidth().height(l.event.dp).drawBehind {
                    if (glow > 0f) { val out = 8.dp.toPx(); val by = 1.dp.toPx()
                        drawRoundRect(ink.accent.copy(alpha = 0.2f * glow), Offset(-out, by), Size(size.width + out * 2, size.height - by * 2), CornerRadius(6.dp.toPx())) }
                }.then(r.onTap?.let { Modifier.tap(onClick = it) } ?: Modifier), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(16.dp)) { if (i == firstNow) Led(true, color = ink.accent) }
                    T(r.time, Modifier.width((10 + 62 * l.fs).dp), size = 14.sp, color = ink.muted, maxLines = 1, role = Role.Readout)
                    T(r.title, Modifier.weight(1f), size = 16.sp, maxLines = 1, role = Role.Title, fx = if (r.done == true) Fx.None else Fx.Press,
                        color = if (r.done == true) ink.faint else ink.ink)
                    r.done?.let { Check(it) }
                    if (r.done == null && r.tag != null) Eyebrow("jk", color = ink.secondary)
                }
            } }
        }
    }
}

/** A BeigeBoard tick box, inked when done. */
@Composable
private fun Check(done: Boolean) {
    val ink = LocalInk.current
    val s = androidx.compose.foundation.shape.RoundedCornerShape(3.dp)
    Box(Modifier.size(18.dp).background(if (done) ink.fill(Pigment.Green) else ink.paper2, s).border(2.dp, ink.ink, s), contentAlignment = Alignment.Center) {
        // Plex Mono has no ✓, so the tick is drawn: two strokes.
        if (done) androidx.compose.foundation.Canvas(Modifier.size(10.dp)) {
            val w = size.width; val st = w * 0.22f
            val tick = if (ink.dark) ink.line(Pigment.Green) else ink.ink
            drawLine(tick, Offset(w * 0.08f, w * 0.52f), Offset(w * 0.4f, w * 0.84f), st)
            drawLine(tick, Offset(w * 0.4f, w * 0.84f), Offset(w * 0.94f, w * 0.18f), st)
        }
    }
}

/** What moves up goes under the heading, not over it. */
private fun Modifier.under() = drawWithContent {
    val side = CARD_PAD.dp.toPx()
    clipRect(left = -side, right = size.width + side) { this@drawWithContent.drawContent() }
}

/** The weather on a card of its own, where Today isn't its neighbour: as many days as it holds. */
@Composable
private fun WeatherBlock(days: List<Day>, m: HomeModel, act: HomeActions, l: Lines) {
    val today = Instant.ofEpochMilli(m.now).atZone(m.zone).toLocalDate()
    Box(Modifier.height(l.daysHead.dp)) { Eyebrow("Weather") }
    val issue = m.weatherIssue
    if (days.isEmpty()) T(noForecast(issue), (if (issue != null) Modifier.tap { act.fixWeather(issue) } else Modifier).padding(vertical = 6.dp),
        size = 15.sp, color = LocalInk.current.muted, maxLines = 1)
    days.forEach { DayLine(it, today, m, l) }
}

@Composable
fun AppIcon(tile: Tile, size: Dp, style: String) {
    val ink = LocalInk.current
    val glyph = if (style == "glyph") Glyphs.forPackage(tile.pkg, tile.label) else null
    if (glyph != null) {
        val (a, b) = Glyphs.pigments(tile.pkg, tile.label)
        Glyph(glyph, size, a, b)
        return
    }
    val bmp: ImageBitmap? = AppRepo.icons[tile.key]
    LaunchedEffect(tile.key, bmp == null) { if (bmp == null) AppRepo.request(tile.key) }
    if (bmp != null && style == "glyph") {
        // No drawn glyph: the app's own icon, traced into one.
        val (rows, main) = remember(bmp) { traceIcon(bmp) }
        Glyph(rows, size, main)
    } else if (bmp != null) BitmapIcon(bmp, size)
    else Box(Modifier.size(size).padding(size / 6).border(2.dp, ink.faint, PanelShape))
}

@Composable
private fun AppGrid(tiles: List<Tile>, c: Config, act: HomeActions, rows: Int) {
    val ink = LocalInk.current
    if (tiles.isEmpty()) {
        T("Hold an app in Apps to add it here", Modifier.fillMaxWidth().padding(vertical = 18.dp), size = 14.sp, color = ink.faint)
        return
    }
    tiles.chunked(c.columns).take(rows).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { tile ->
                Column(
                    Modifier.weight(1f).tap(onLongClick = { act.hold(tile.key) }) { act.open(tile.key) }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppIcon(tile, if (c.columns >= 5) 40.dp else 46.dp, c.icons)
                    Spacer(Modifier.height(6.dp))
                    T(tile.label, size = if (c.columns >= 5) 12.sp else 13.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
                }
            }
            repeat(c.columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Footer(act: HomeActions) {
    val ink = LocalInk.current
    Box(Modifier.fillMaxWidth().height(2.dp).background(ink.ink))
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        FooterKey("Settings", Alignment.Start, act::settings)
        Spacer(Modifier.weight(1f))
        FooterKey("Apps", Alignment.End, act::drawer)
    }
}

@Composable
private fun FooterKey(label: String, align: Alignment.Horizontal, onClick: () -> Unit) {
    val ink = LocalInk.current
    Column(Modifier.tap(onClick = onClick).padding(vertical = 10.dp), horizontalAlignment = align) {
        val v = LocalVoice.current
        T(label.uppercase(), size = 13.sp, weight = v.labelWeight, family = v.label, spacing = 0.22.em)
        Spacer(Modifier.height(7.dp))
        Box(Modifier.width(76.dp).height(8.dp).background(ink.ink, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)))
    }
}

/** Pager: with Do Not Disturb on, Home is a pager — the time, and the few apps that matter. */
@Composable
private fun PagerView(m: HomeModel, act: HomeActions) {
    val ink = LocalInk.current
    val t = Instant.ofEpochMilli(m.now).atZone(m.zone)
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tape("Pager", color = ink.accent)
            Spacer(Modifier.width(10.dp))
            Led(true, color = ink.accent)
            Spacer(Modifier.width(8.dp))
            Eyebrow("Do not disturb")
        }
        Spacer(Modifier.weight(1f))
        BigTime(HM.format(t), 150)
        T(t.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US)), size = 18.sp, color = ink.muted)
        Spacer(Modifier.height(26.dp))
        Panel(padding = 0.dp) {
            m.pinned.take(4).forEachIndexed { i, tile ->
                if (i > 0) Perf(Modifier.padding(horizontal = 16.dp))
                Row(Modifier.fillMaxWidth().tap { act.open(tile.key) }.padding(horizontal = 16.dp, vertical = 15.dp)) {
                    T("›", Modifier.width(22.dp), size = 18.sp, color = ink.accent, weight = FontWeight.SemiBold)
                    T(tile.label, size = 18.sp, role = Role.Title, fx = Fx.Press)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        T("Turn off Do Not Disturb to see everything.", size = 13.sp, color = ink.faint)
        Spacer(Modifier.height(8.dp))
        Footer(act)
    }
}

/**
 * The big readout. Its face follows the look: Fraunces on light, Josefin Slab on
 * dark. A Journal prints it in the accent, pressed or glowing; a Deck sets it flat in its ink.
 * Either way it fills one box: figures [FIGURE] em high, each in the cell the same figure takes in
 * Fraunces, standing on one line at [FOOT]. So nothing beside it or under it moves with the look.
 * (Jag's call, 2026-12-21.) The sizes are each font's own figure height, read from the files.
 */
private const val FIGURE = 0.661f
const val FOOT = 0.865f
private const val FRAUNCES = FIGURE / 0.700f
private const val SLAB = FIGURE / 0.650f
/** Fraunces's advances at [FRAUNCES] em, tracked -0.01 em. */
private val CELL = mapOf(
    '0' to 0.6013f, '1' to 0.3918f, '2' to 0.5470f, '3' to 0.5022f, '4' to 0.5579f,
    '5' to 0.5206f, '6' to 0.5532f, '7' to 0.4687f, '8' to 0.5404f, '9' to 0.5570f, ':' to 0.2148f, 'O' to 0.74f, 'K' to 0.72f,
)

/** Stands text on a line [foot] of the way down a row [row] high, whatever its font's own metrics. */
fun Modifier.standing(row: Dp, foot: Dp) = layout { m, _ ->
    val p = m.measure(androidx.compose.ui.unit.Constraints())
    val base = p[androidx.compose.ui.layout.FirstBaseline].takeIf { it != androidx.compose.ui.layout.AlignmentLine.Unspecified } ?: p.height
    layout(p.width, row.roundToPx()) { p.place(0, foot.roundToPx() - base) }
}

@Composable
fun BigTime(text: String, sizeSp: Int) {
    val ink = LocalInk.current
    val em = with(LocalDensity.current) { sizeSp.sp.toDp() }
    Row(Modifier.height(em).clearAndSetSemantics { this.text = AnnotatedString(text) }) {
        text.forEach { ch ->
            Box(Modifier.width(em * (CELL[ch] ?: 0.6f)).wrapContentWidth(unbounded = true).standing(em, em * FOOT)) {
                val c = ch.toString()
                // On a Journal it is the accent: the raised lip and both shades are mixed from it, and in ink they would vanish.
                val color = if (ink.deck) ink.ink else ink.accent
                if (ink.dark) T(c, size = (sizeSp * SLAB).sp, family = Type.Slab, weight = FontWeight.Bold, color = color, fx = Fx.Raise, maxLines = 1)
                else T(c, size = (sizeSp * FRAUNCES).sp, family = Type.Serif, weight = FontWeight.SemiBold, color = color, features = "lnum, tnum", fx = Fx.Raise, maxLines = 1)
            }
        }
    }
}
