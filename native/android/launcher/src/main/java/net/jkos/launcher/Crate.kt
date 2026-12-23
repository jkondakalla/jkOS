package net.jkos.launcher

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role as A11y
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jkos.launcher.plex.Plex
import net.jkos.launcher.plex.Names
import net.jkos.launcher.plex.PlexItem
import net.jkos.launcher.plex.sameName
import net.jkos.launcher.tonearm.Disc
import net.jkos.launcher.tonearm.Fav
import net.jkos.launcher.tonearm.Favorites
import net.jkos.launcher.tonearm.Playing
import net.jkos.launcher.tonearm.Sessions
import net.jkos.launcher.tonearm.kindName

// The favorites: the crate that a hold on the record opens, and the page that fills it.

// ── The crate ────────────────────────────────────────────────────────────────

interface CrateActions {
    fun close() {}
    fun start(f: Fav) {}
    fun remove(f: Fav) {}
    fun move(from: Int, to: Int) {}
    /** The order is settled: keep it. */
    fun moved() {}
    fun search() {}
    fun addThis() {}
}

/** What is on the record and could be kept: a whole album, playlist or book, never one song. [fav] is null until Plex can be asked. */
data class Offer(val kind: String, val title: String, val art: ImageBitmap? = null, val fav: Fav? = null, val thumb: String? = null)

/**
 * The offer for [p]. A playlist where the player names it, else the song's album. With the library
 * here, what isn't on the server is not offered, nor an album of a single song: that is a track.
 */
internal fun offerOf(p: Playing, list: List<Fav>, names: Names?, server: String): Offer? {
    if (p.pkg == Sessions.AUDIBLE) return if (list.any { it.kind == Fav.BOOK }) null else Offer(Fav.BOOK, p.title, p.art, Fav.book)
    val i = names?.let { it.playlist(p.queue) ?: it.album(p.album, p.artist) }
    if (names != null) {
        if (i == null || (i.kind == "album" && i.count == 1)) return null
        val f = Fav(i.kind, i.title, i.by, i.key, server)
        return if (list.any { it.id == f.id }) null else Offer(i.kind, i.title, p.art, f, i.thumb)
    }
    return if (p.album.isBlank() || list.any { it.kind == "album" && sameName(it.title, p.album) }) null else Offer("album", p.album, p.art)
}

@Composable
fun CrateScreen(a: MainActivity) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val p = a.deck.last
    var asking by remember { mutableStateOf(false) }
    val offer = remember(p, Favorites.list, Plex.names) { p?.let { offerOf(it, Favorites.list, Plex.names, Plex.server) } }
    CrateView(Favorites.shelf().discs, offer, object : CrateActions {
        override fun close() { a.crate = false }
        override fun start(f: Fav) { a.crate = false; Favorites.start(f) }
        override fun remove(f: Fav) = Favorites.remove(f)
        override fun move(from: Int, to: Int) = Favorites.move(from, to)
        override fun moved() = Favorites.save()
        override fun search() { a.crate = false; a.screen = Screen.AddFavorite }
        override fun addThis() {
            val o = offer ?: return
            if (asking) return
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            if (o.fav != null) { Favorites.add(o.fav, o.thumb, o.art, first = true); return }
            if (Plex.signedIn != true || p == null) { search(); return }
            // The titles aren't on the phone yet, so the server is asked, and the record says so meanwhile.
            asking = true
            scope.launch {
                val it = try { Plex.album(p.album, p.artist) } finally { asking = false }
                if (it == null || it.count == 1) a.notice = Notice("Couldn't find ${p.album} on your server", "Search") { search() }
                else Favorites.add(Favorites.of(it), it.thumb, o.art, first = true)
            }
        }
    }, asking = asking)
}

@Composable
fun CrateView(discs: List<Disc>, now: Offer?, act: CrateActions, edit: Boolean = false, asking: Boolean = false) {
    val ink = LocalInk.current
    var editing by remember { mutableStateOf(edit) }
    val away by rememberUpdatedState(act::close)
    val pull = with(LocalDensity.current) { 50.dp.toPx() }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(if (ink.dark) Color.Black.copy(alpha = 0.55f) else ink.ink.copy(alpha = 0.4f)).tap(label = "Close", onClick = act::close),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val shape = if (ink.deck) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
        Column(
            Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(max = maxHeight * 0.86f)
                // The inked line runs along the top alone: its sides and foot lie off the screen.
                .background(ink.ink, shape).padding(top = 2.dp).background(ink.paper2, shape)
                .pointerInput(Unit) { detectTapGestures { } }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
        ) {
            Row(
                Modifier.fillMaxWidth().pointerInput(Unit) {
                    var dy = 0f
                    detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = { if (dy > pull) away() }) { _, d -> dy += d }
                }.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                T("Favorites", Modifier.weight(1f).semantics { heading() }, size = 24.sp, family = headingFace(), weight = FontWeight.SemiBold, maxLines = 1, fx = Fx.Press)
                if (discs.isNotEmpty()) SmallKey(if (editing) "Done" else "Edit") { editing = !editing }
            }
            if (!editing) Row(
                Modifier.padding(horizontal = 20.dp).fillMaxWidth().background(ink.card, PanelShape).border(2.dp, ink.ink.copy(alpha = 0.82f), PanelShape)
                    .semantics { role = A11y.Button }.tap(onClick = act::search).heightIn(min = 48.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(17.dp)) {
                    val r = size.width * 0.36f; val w = 2.2f.dp.toPx(); val c = Offset(r + w / 2, r + w / 2)
                    drawCircle(ink.ink, r, c, style = Stroke(w)); drawLine(ink.ink, c + Offset(r * 0.74f, r * 0.74f), Offset(size.width - w / 2, size.height - w / 2), w, StrokeCap.Round)
                }
                Spacer(Modifier.width(12.dp))
                T("Search Plexamp", size = 16.sp, color = ink.muted, maxLines = 1)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = if (editing) 6.dp else 18.dp, bottom = 12.dp)) {
                if (discs.isEmpty() && now == null) T("Search for an album, an artist or a playlist to keep here. Then swipe the record to play it.",
                    Modifier.padding(horizontal = 8.dp).padding(bottom = 12.dp), size = 15.sp, color = ink.muted, lineHeight = 21.sp)
                Grid(discs, now.takeIf { !editing }, editing, asking, act) { editing = true }
            }
        }
    }
}

/** Three across, each in its place by number, so that they slide when the order changes. */
@Composable
private fun Grid(discs: List<Disc>, now: Offer?, editing: Boolean, asking: Boolean, act: CrateActions, edit: () -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val dense = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val w = maxWidth / 3
    val disc = minOf(92.dp, w - 18.dp)
    val h = disc + 26.dp + with(dense) { 36.sp.toDp() }
    val first = if (now != null) 1 else 0
    val cw = with(dense) { w.toPx() }; val ch = with(dense) { h.toPx() }
    fun place(i: Int) = Offset(i % 3 * cw, (i / 3) * ch)
    var held by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val order by rememberUpdatedState(discs)
    val lead by rememberUpdatedState(first)
    val actions by rememberUpdatedState(act)
    val begin by rememberUpdatedState(edit)

    Spacer(Modifier.height(h * ((discs.size + first + 2) / 3)))
    if (now != null) Cell(if (asking) "Adding…" else "Add " + kindName(now.kind).lowercase(), now.title, w, h, Modifier.semantics { role = A11y.Button }.tap(onClick = act::addThis)) {
        val ink = LocalInk.current
        Box(contentAlignment = Alignment.Center) {
            Record(now.art, false, disc, Modifier.alpha(if (asking) 0.8f else 0.42f), arm = false)
            if (!asking) Canvas(Modifier.size(disc + 8.dp)) {
                val s = 2.dp.toPx(); val d = 5.dp.toPx()
                drawCircle(ink.ink, size.width / 2 - s, style = Stroke(s, pathEffect = PathEffect.dashPathEffect(floatArrayOf(d, d))))
                val a = 11.dp.toPx()
                drawLine(ink.ink, center - Offset(a, 0f), center + Offset(a, 0f), 3.dp.toPx()); drawLine(ink.ink, center - Offset(0f, a), center + Offset(0f, a), 3.dp.toPx())
            }
        }
    }
    discs.forEachIndexed { i, d ->
        val id = d.fav.id
        key(id) {
            val lifted = held == id
            val at by animateValueAsState(if (lifted) finger else place(i + first), Offset.VectorConverter, if (lifted) snap() else tween(180), label = "place")
            Cell(if (d.fav.kind == Fav.BOOK) "Current book" else d.title, if (d.fav.kind == Fav.BOOK && d.title != "Current book") d.title else d.under, w, h,
                Modifier.offset { IntOffset(at.x.toInt(), at.y.toInt()) }.zIndex(if (lifted) 1f else 0f).graphicsLayer { if (lifted) { scaleX = 1.06f; scaleY = 1.06f } }
                    .pointerInput(id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                // The offer leaves as editing begins, and everything moves up one.
                                finger = place(order.indexOfFirst { it.fav.id == id }); held = id; begin()
                            },
                            onDragEnd = { held = null; actions.moved() }, onDragCancel = { held = null; actions.moved() },
                        ) { change, by ->
                            change.consume(); finger += by
                            val from = order.indexOfFirst { it.fav.id == id }
                            val mid = finger + Offset(cw / 2, ch / 2)
                            val to = ((mid.y / ch).toInt().coerceAtLeast(0) * 3 + (mid.x / cw).toInt().coerceIn(0, 2)).coerceIn(order.indices)
                            if (from >= 0 && to != from && lead == 0) { actions.move(from, to); haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        }
                    }
                    .then(if (editing) Modifier else Modifier.semantics { role = A11y.Button }.tap { act.start(d.fav) }),
            ) {
                Box {
                    Record(d.cover, false, disc, arm = false)
                    if (editing) Box(Modifier.align(Alignment.TopEnd).offset(10.dp, (-10).dp).size(44.dp).semantics { role = A11y.Button }.tap(label = "Remove ${d.title}") { act.remove(d.fav) }, contentAlignment = Alignment.Center) { Mark("-") }
                }
            }
        }
    }
}

@Composable
private fun Cell(title: String, under: String, w: Dp, h: Dp, modifier: Modifier, disc: @Composable () -> Unit) =
    Column(modifier.size(w, h).padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        disc()
        Spacer(Modifier.weight(1f))
        T(title, Modifier.padding(horizontal = 5.dp), size = 15.sp, maxLines = 1, role = Role.Title, fx = Fx.Press, lineHeight = 19.sp)
        T(under, Modifier.padding(horizontal = 5.dp).padding(bottom = 14.dp), size = 13.sp, maxLines = 1, color = LocalInk.current.muted, lineHeight = 16.sp)
    }

/** A ring with a sign in it: "+" to add, "-" to take away, "✓" filled, for one that's in. */
@Composable
private fun Mark(sign: String) {
    val ink = LocalInk.current
    Canvas(Modifier.size(26.dp)) {
        val s = 2.dp.toPx(); val r = size.width / 2; val a = r * 0.44f; val on = sign == "✓"
        drawCircle(if (on) ink.ink else ink.card, r - s / 2)
        drawCircle(ink.ink, r - s / 2, style = Stroke(s))
        if (on) drawPath(Path().apply { moveTo(r * 0.58f, r * 1.04f); lineTo(r * 0.88f, r * 1.34f); lineTo(r * 1.44f, r * 0.7f) }, if (ink.dark) ink.paper else ink.onInk, style = Stroke(s * 1.15f))
        else {
            drawLine(ink.ink, center - Offset(a, 0f), center + Offset(a, 0f), s)
            if (sign == "+") drawLine(ink.ink, center - Offset(0f, a), center + Offset(0f, a), s)
        }
    }
}

@Composable
internal fun SmallKey(label: String, onClick: () -> Unit) = Box(
    Modifier.border(2.dp, LocalInk.current.ink, PanelShape).semantics { role = A11y.Button }.tap(onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 16.dp),
    contentAlignment = Alignment.Center,
) { T(label, size = 15.sp, role = Role.Title, maxLines = 1) }

/** The label of a book not heard yet. */
internal val bookArt: ImageBitmap by lazy {
    ImageBitmap(256, 256).also { b ->
        val c = Canvas(b); val p = Paint()
        p.color = Color(0xFFDCCDAF); c.drawRect(0f, 0f, 256f, 256f, p)
        p.color = Color(0xFF8A4032)
        for (side in intArrayOf(-1, 1)) c.drawPath(Path().apply {
            fun x(v: Float) = 128f + side * v
            moveTo(x(4f), 92f); quadraticTo(x(38f), 68f, x(80f), 80f); lineTo(x(80f), 172f); quadraticTo(x(38f), 160f, x(4f), 184f); close()
        }, p)
    }
}

internal val Disc.cover: ImageBitmap? get() = art ?: bookArt.takeIf { fav.kind == Fav.BOOK }

// ── Adding one ───────────────────────────────────────────────────────────────

/** What the page draws: a plain value, so the screenshot test can build one. */
data class AddModel(
    val signedIn: Boolean? = true, val waiting: Boolean = false, val message: String? = null,
    val recent: List<PlexItem> = emptyList(), val playlists: List<PlexItem> = emptyList(),
    /** Null while nothing is typed, or nothing has been looked for yet. */
    val found: List<PlexItem>? = null,
    val has: (PlexItem) -> Boolean = { false }, val book: Boolean = false, val hasBook: Boolean = false, val bookTitle: String? = null, val bookCover: ImageBitmap? = null,
    val cover: @Composable (String?) -> ImageBitmap? = { null },
)

interface AddActions {
    fun back() {}
    fun signIn() {}
    fun stop() {}
    fun flip(i: PlexItem) {}
    fun flipBook() {}
}

@Composable
fun AddScreen(a: MainActivity) {
    var q by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf<List<PlexItem>?>(null) }
    LaunchedEffect(Plex.signedIn) { Plex.refresh() }
    LaunchedEffect(q, Plex.library, Plex.playlists) {
        if (q.isBlank()) { found = null; return@LaunchedEffect }
        // The titles are on the phone. Until they are, each search is a question to the server.
        if (Plex.library.isEmpty()) delay(250)
        found = Plex.search(q)
    }
    AddView(q, { q = it }, AddModel(Plex.signedIn, Plex.waiting, Plex.message, Plex.recent, Plex.playlists, found,
        { Favorites.has(Favorites.of(it).id) }, Favorites.hasBook, Favorites.has(Fav.BOOK), Favorites.book?.title, Favorites.book?.art, { coverOf(it) }),
        object : AddActions {
            override fun back() { a.screen = Screen.Home; a.crate = true }
            override fun signIn() = Plex.signIn(a)
            override fun stop() = Plex.stopWaiting()
            override fun flip(i: PlexItem) { val f = Favorites.of(i); if (Favorites.has(f.id)) Favorites.remove(f) else Favorites.add(f, i.thumb) }
            override fun flipBook() { if (Favorites.has(Fav.BOOK)) Favorites.remove(Fav.book) else Favorites.add(Fav.book) }
        })
}

@Composable
private fun coverOf(thumb: String?): ImageBitmap? {
    val got by produceState(Plex.held(thumb), thumb) { value = Plex.held(thumb) ?: Plex.cover(thumb) }
    return got
}

@Composable
fun AddView(q: String, type: (String) -> Unit, m: AddModel, act: AddActions) {
    val ink = LocalInk.current
    val list = rememberLazyListState()
    LaunchedEffect(q) { list.scrollToItem(0) }
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
            PageHeader("Add a favorite", "Back to favorites", act::back) { SmallKey("Done", act::back) }
            if (m.signedIn == true) Box(Modifier.padding(horizontal = 20.dp).padding(top = underHeader(), bottom = 10.dp)) { Field(q, "Search Plexamp", set = type) }
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = if (m.signedIn == true) 4.dp else underHeader(), bottom = aboveFoot())) {
                val found = m.found
                if (m.signedIn == true && found != null) {
                    if (found.isEmpty()) item { T("Nothing called \"${q.trim()}\"", Modifier.padding(4.dp), size = 16.sp, color = ink.muted) }
                    itemsIndexed(found, key = { _, i -> i.kind + i.key }) { n, i -> ItemRow(i, n == 0, n == found.lastIndex, m, act) }
                    return@LazyColumn
                }
                if (m.signedIn == false) item {
                    Panel(padding = 0.dp) { Spacer(Modifier.height(8.dp)); PlexSignIn(m.waiting, m.message, act::signIn, act::stop); Spacer(Modifier.height(8.dp)) }
                    Spacer(Modifier.height(16.dp))
                }
                if (m.signedIn == true && m.message != null) item { T(m.message, Modifier.padding(horizontal = 4.dp).padding(bottom = 12.dp), size = 14.sp, color = ink.muted) }
                if (m.recent.isNotEmpty()) item {
                    Heading("Recently played")
                    Row(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
                        val few = m.recent.take(4)
                        few.forEach { i ->
                            val on = m.has(i)
                            Column(Modifier.weight(1f).semantics { role = A11y.Checkbox; stateDescription = if (on) "Favorite" else "Not a favorite" }.tap { act.flip(i) }) {
                                Box {
                                    Art(m.cover(i.thumb), Modifier.fillMaxWidth().aspectRatio(1f))
                                    if (on) Box(Modifier.align(Alignment.BottomEnd).padding(5.dp)) { Mark("✓") }
                                }
                                T(i.title, Modifier.padding(top = 6.dp), size = 13.sp, maxLines = 1, role = Role.Title)
                            }
                        }
                        repeat(4 - few.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                if (m.book) item {
                    Heading("Audible")
                    AddRow("Current book", m.bookTitle ?: "Goes on where you stopped", m.bookCover ?: bookArt, false, true, true, m.hasBook, act::flipBook)
                    Spacer(Modifier.height(16.dp))
                }
                if (m.playlists.isNotEmpty()) item { Heading("Your playlists") }
                itemsIndexed(m.playlists, key = { _, i -> i.key }) { n, i -> ItemRow(i, n == 0, n == m.playlists.lastIndex, m, act) }
            }
        }
    }
}

@Composable
private fun Heading(s: String) = Eyebrow(s, Modifier.padding(start = 2.dp, bottom = 8.dp).semantics { heading() })

@Composable
private fun ItemRow(i: PlexItem, first: Boolean, last: Boolean, m: AddModel, act: AddActions) =
    AddRow(i.title, listOf(kindName(i.kind), if (i.kind == "playlist") (if (i.count == 1) "1 song" else "${i.count} songs") else i.by).filter { it.isNotBlank() }.joinToString(" · "),
        m.cover(i.thumb), i.kind == "artist", first, last, m.has(i)) { act.flip(i) }

/** One row of a panel that is as long as the list: it draws only its own piece of the frame. */
@Composable
private fun AddRow(title: String, under: String, art: ImageBitmap?, round: Boolean, first: Boolean, last: Boolean, on: Boolean, flip: () -> Unit) {
    val ink = LocalInk.current
    val line = ink.ink.copy(alpha = 0.82f)
    val shape = RoundedCornerShape(if (first) 8.dp else 0.dp, if (first) 8.dp else 0.dp, if (last) 8.dp else 0.dp, if (last) 8.dp else 0.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(ink.card).drawBehind {
            // Past the row's own ends where the panel goes on, so only its real corners show.
            val s = 2.dp.toPx(); val over = 24.dp.toPx(); val r = 8.dp.toPx() - s / 2
            val top = if (first) s / 2 else -over; val foot = if (last) size.height - s / 2 else size.height + over
            drawRoundRect(line, Offset(s / 2, top), Size(size.width - s, foot - top), androidx.compose.ui.geometry.CornerRadius(r), Stroke(s))
            if (!first) drawLine(ink.faint, Offset(s, 0f), Offset(size.width - s, 0f), 1.dp.toPx())
        }.semantics { role = A11y.Checkbox; stateDescription = if (on) "Favorite" else "Not a favorite" }.tap(onClick = flip).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(art, Modifier.size(50.dp), round)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            T(title, size = 16.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
            T(under, size = 13.sp, maxLines = 1, color = ink.muted)
        }
        Spacer(Modifier.width(12.dp))
        Mark(if (on) "✓" else "+")
    }
}

/** A cover, or its place while it is on its way. */
@Composable
private fun Art(b: ImageBitmap?, modifier: Modifier, round: Boolean = false) {
    val m = modifier.clip(if (round) CircleShape else RoundedCornerShape(4.dp))
    if (b == null) Box(m.background(LocalInk.current.faint.copy(alpha = 0.5f))) else Image(b, null, m, contentScale = ContentScale.Crop)
}

/** Signing in to Plex, for the page above and for Tonearm's. */
@Composable
internal fun PlexSignIn(waiting: Boolean, message: String?, go: () -> Unit, stop: () -> Unit) = Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
    val ink = LocalInk.current
    T(if (waiting) "Waiting for you to sign in on Plex's page" else "Sign in to Plex once to search your music with its covers. Plex asks for your password on its own page; this app never sees it.",
        size = 15.sp, color = ink.muted, lineHeight = 21.sp)
    if (message != null) T(message, Modifier.padding(top = 8.dp), size = 14.sp, color = ink.danger)
    Spacer(Modifier.height(12.dp))
    if (waiting) Key("Cancel", Modifier.fillMaxWidth(), onClick = stop) else Key("Sign in to Plex", Modifier.fillMaxWidth(), primary = true, onClick = go)
}
