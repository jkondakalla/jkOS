package net.jkos.kouros

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import net.jkos.app.alpha.Load
import net.jkos.app.alpha.attempt
import net.jkos.app.alpha.kouros.BookDetail
import net.jkos.app.alpha.kouros.BookLayout
import net.jkos.app.alpha.kouros.BookModels
import net.jkos.app.alpha.kouros.BookRate
import net.jkos.app.alpha.kouros.KourosApi
import net.jkos.app.alpha.kouros.PlayContext
import net.jkos.app.alpha.kouros.Playlist
import net.jkos.app.alpha.kouros.Progress
import net.jkos.app.alpha.kouros.Track
import net.jkos.app.alpha.kouros.durationMs
import net.jkos.app.alpha.kouros.formatTime
import net.jkos.app.alpha.kouros.playBook

// The pages things open into: an album, an artist, a playlist, a mix, a book. All one shape: the
// art and its colour on top, what to do about it, then the list.

/** "48 min", "2 h 10 min". */
fun spell(ms: Long): String { val m = (ms + 30_000) / 60_000; return if (m < 60) "$m min" else if (m % 60 == 0L) "${m / 60} h" else "${m / 60} h ${m % 60} min" }

/** The list with the colour running up behind its head and a bar that appears once the head has gone. */
@Composable
private fun Sleeve(title: String, tint: Color, end: @Composable RowScope.() -> Unit = {}, content: LazyListScope.() -> Unit) {
    val act = LocalActions.current
    val list = rememberLazyListState()
    val gone by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = LocalFoot.current), content = content)
        Row(Modifier.fillMaxWidth().background(if (gone) lerp(tint, Ink.ground, 0.62f) else Color.Transparent).statusBarsPadding().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconKey(Glyphs.Back, "Back", onClick = act.back)
            Line(if (gone) title else "", Type.row.copy(fontWeight = Type.label.fontWeight), Modifier.weight(1f).padding(horizontal = 6.dp))
            end()
        }
    }
}

@Composable
private fun Crown(tint: Color, title: String, sub: String?, meta: String?, onSub: (() -> Unit)? = null, art: @Composable () -> Unit, keys: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to lerp(tint, Ink.ground, 0.12f), 1f to Ink.ground)).statusBarsPadding().padding(top = 52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        art()
        Column(Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 22.dp)) {
            Line(title, Type.title, lines = 3)
            if (!sub.isNullOrEmpty()) Line(sub, Type.row.copy(color = Ink.text.copy(alpha = 0.85f)), (if (onSub != null) Modifier.press(onClick = onSub) else Modifier).padding(top = 5.dp), lines = 2)
            if (!meta.isNullOrEmpty()) Line(meta, Type.mono, Modifier.padding(top = 7.dp))
        }
        Row(Modifier.fillMaxWidth().padding(start = Edge - 12.dp, end = Edge, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, content = keys)
    }
}

@Composable
private fun Hanging(cover: Cover?, book: Boolean = false) = Art(cover, Modifier.shadow(28.dp, RoundedCornerShape(10.dp)).size(236.dp), RoundedCornerShape(10.dp), large = true, book = book)

/** Shuffle, a station, and play at the end of the row under the thumb. */
@Composable
private fun RowScope.Keys(tracks: List<Track>, context: String?, surface: String?, more: @Composable RowScope.() -> Unit = {}) {
    val act = LocalActions.current
    IconKey(Glyphs.Shuffle, "Shuffle", tint = Ink.soft, size = 26.dp) { act.shuffle(tracks, context, surface) }
    more()
    Spacer(Modifier.weight(1f))
    val here = tracks.any { it.id == act.trackId }
    val now = LocalPlaying.current
    // On this phone or on the device it steers: the same key stops what it started.
    PlayKey(here && act.playing) { if (here && now != null) now.controls.toggle() else act.play(tracks, 0, context, surface) }
}

private fun meta(vararg parts: String?) = parts.filter { !it.isNullOrEmpty() }.joinToString(" · ")

// ── album ──────────────────────────────────────────────────────────────────────

@Composable
fun AlbumPage(p: Page.Album) {
    val act = LocalActions.current
    val (state, retry) = loaded("album") { KourosApi.albumTracks(p.album, p.artist) }
    val tracks = (state as? Load.Ready)?.value.orEmpty()
    val cover = tracks.firstOrNull { it.hasCover }?.let { Cover(it.id) }
    val tint = rememberTint(cover)
    val context = PlayContext.album(p.artist, p.album)
    Sleeve(p.album, tint) {
        item("crown") {
            Crown(tint, p.album, p.artist, meta(tracks.firstOrNull()?.year?.toString(), plural(tracks.size, "song"), spell(tracks.sumOf { it.durationMs })).takeIf { tracks.isNotEmpty() },
                onSub = { act.go(Page.Artist(p.artist)) }, art = { Hanging(cover) }) { Keys(tracks, context, "album") }
        }
        if (state is Load.Failed) item { Quiet(state.message); Word("Try again", Modifier.padding(start = Edge), onClick = retry) }
        val discs = tracks.mapNotNull { it.discNo }.distinct().size
        itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
            if (discs > 1 && t.discNo != tracks.getOrNull(i - 1)?.discNo) Text("Disc ${t.discNo ?: 1}", Modifier.padding(start = Edge, top = 18.dp, bottom = 4.dp), style = Type.mono)
            TrackRow(t, act.trackId == t.id, act.playing, number = t.trackNo ?: (i + 1), sub = t.artist?.takeIf { it != p.artist }, onMore = { act.menu(t, null) }) { act.play(tracks, i, context, "album") }
        }
    }
}

// ── artist ─────────────────────────────────────────────────────────────────────

@Composable
fun ArtistPage(p: Page.Artist) {
    val act = LocalActions.current
    val scope = rememberCoroutineScope()
    val (state, retry) = loaded("artist") { KourosApi.albums(artist = p.name, sort = "year", limit = 200) }
    val albums = (state as? Load.Ready)?.value.orEmpty()
    val cover = albums.firstOrNull { it.coverId != null }?.coverId?.let { Cover(it) }
    val tint = rememberTint(cover)
    fun station() = scope.launch {
        val seed = albums.randomOrNull()?.anchorId ?: return@launch
        when (val r = attempt { KourosApi.radio(seed) }) {
            is Load.Ready -> { act.play(r.value, 0, PlayContext.station(seed), "station"); act.say("A station around ${p.name}") }
            is Load.Failed -> act.say(r.message)
            Load.Loading -> Unit
        }
    }
    Sleeve(p.name, tint) {
        item("crown") {
            Box(Modifier.fillMaxWidth().height(380.dp)) {
                Art(cover, Modifier.fillMaxSize(), RoundedCornerShape(0.dp), large = true)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Ink.ground.copy(alpha = 0.45f), 0.35f to Color.Transparent, 1f to Ink.ground)))
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = Edge).padding(bottom = 6.dp)) {
                    Line(p.name, Type.hero.copy(fontSize = Type.hero.fontSize * 1.2f, lineHeight = Type.hero.lineHeight * 1.15f), lines = 2)
                    if (albums.isNotEmpty()) Line(meta(plural(albums.size, "album"), plural(albums.sumOf { it.tracks }, "song")), Type.mono, Modifier.padding(top = 6.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Edge, vertical = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Chip("Start a station", false) { station() }
                PlayKey(false) {
                    scope.launch {
                        val r = attempt { coroutineScope { albums.take(12).map { a -> async { KourosApi.albumTracks(a.album, a.artist) } }.flatMap { it.await() } } }
                        if (r is Load.Ready) act.shuffle(r.value, PlayContext.artist(p.name), "artist") else act.say("Couldn't load ${p.name}.")
                    }
                }
            }
        }
        if (state is Load.Failed) item { Quiet(state.message); Word("Try again", Modifier.padding(start = Edge), onClick = retry) }
        items(albums) { a -> Entry(a.coverId?.let { Cover(it) }, a.album, meta(a.year?.toString(), plural(a.tracks, "song"))) { act.go(Page.Album(a.album, a.artist)) } }
    }
}

// ── mix and playlist ───────────────────────────────────────────────────────────

@Composable
fun MixPage(p: Page.Mix) {
    val act = LocalActions.current
    val scope = rememberCoroutineScope()
    val m = p.mix
    val tint = rememberTint(m.cover)
    Sleeve(m.title, tint) {
        item("crown") {
            Crown(tint, m.title, null, m.meta, art = { Box(Modifier.shadow(28.dp, RoundedCornerShape(14.dp)).size(236.dp, 270.dp).clip(RoundedCornerShape(14.dp))) { MixFace(m, "Today's mix", large = true) } }) {
                Keys(m.tracks, null, "mix") {
                    IconKey(Glyphs.Add, "Save as a playlist", tint = Ink.soft, size = 28.dp) {
                        scope.launch {
                            when (val r = attempt { KourosApi.createPlaylist(m.title, m.tracks.map { it.id }) }) {
                                is Load.Ready -> act.say("Saved to your playlists.")
                                is Load.Failed -> act.say(r.message)
                                Load.Loading -> Unit
                            }
                        }
                    }
                }
            }
        }
        itemsIndexed(m.tracks, key = { _, t -> t.id }) { i, t -> TrackRow(t, act.trackId == t.id, act.playing, onMore = { act.menu(t, null) }) { act.play(m.tracks, i, null, "mix") } }
    }
}

@Composable
fun PlaylistPage(p: Page.Playlist) {
    val act = LocalActions.current
    val scope = rememberCoroutineScope()
    val (state, retry) = loaded<Pair<Playlist?, List<Track>>>("playlist") {
        val list = KourosApi.playlists().firstOrNull { it.id == p.id }
        list to (list?.let { KourosApi.tracksByIds(it.trackRefs) } ?: emptyList())
    }
    var sure by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    // A song taken out from its menu is gone from here at once.
    LaunchedEffect(playlistEdits.value) { if (playlistEdits.value > 0) retry() }
    val list = (state as? Load.Ready)?.value?.first
    val tracks = (state as? Load.Ready)?.value?.second.orEmpty()
    val name = list?.name ?: p.name
    val cover = tracks.firstOrNull { it.hasCover }?.let { Cover(it.id) }
    val tint = rememberTint(cover)
    Sleeve(name, tint) {
        item("crown") {
            Crown(tint, name, list?.description, meta(plural(tracks.size, "song"), spell(tracks.sumOf { it.durationMs })).takeIf { state is Load.Ready }, art = { Hanging(cover) }) {
                Keys(tracks, PlayContext.playlist(p.id), "playlist") {
                    Word("Rename", Modifier.padding(horizontal = 6.dp), Ink.soft) { naming = true }
                    Word(if (sure) "Delete for good?" else "Delete", Modifier.padding(horizontal = 6.dp), if (sure) Ink.bad else Ink.soft) {
                        if (!sure) sure = true else scope.launch {
                            val r = attempt { KourosApi.deletePlaylist(p.id) }
                            if (r is Load.Failed) act.say(r.message) else { act.say("Deleted $name."); act.back() }
                        }
                    }
                }
            }
        }
        if (state is Load.Failed) item { Quiet(state.message); Word("Try again", Modifier.padding(start = Edge), onClick = retry) }
        if (state is Load.Ready && list == null) item { Quiet("This playlist is gone.") }
        else if (state is Load.Ready && tracks.isEmpty()) item { Quiet("Nothing here yet. Add songs from their ⋮ menu.") }
        itemsIndexed(tracks) { i, t -> TrackRow(t, act.trackId == t.id, act.playing, onMore = { act.menu(t, Page.Playlist(p.id, name)) }) { act.play(tracks, i, PlayContext.playlist(p.id), "playlist") } }
    }
    if (naming) NameSheet("Rename playlist", name, { naming = false }) { next ->
        scope.launch { val r = attempt { KourosApi.updatePlaylist(p.id, name = next) }; if (r is Load.Failed) act.say(r.message) else playlistEdits.value++ }
    }
}

/** Counts edits made from a menu, so an open playlist knows to read itself again. */
val playlistEdits = mutableStateOf(0)

// ── book ───────────────────────────────────────────────────────────────────────

@Composable
fun BookPage(p: Page.Book) {
    val act = LocalActions.current
    val (state, retry) = loaded<Pair<BookDetail, Progress?>>("book") {
        coroutineScope {
            val book = async { KourosApi.book(p.id) }
            val at = async { KourosApi.progress().firstOrNull { it.bookId == p.id } }
            book.await() to at.await()
        }
    }
    // Where you are moves while you listen: read it again on the way back in.
    LaunchedEffect(Unit) { if (state is Load.Ready) retry() }
    val detail = (state as? Load.Ready)?.value?.first
    val progress = (state as? Load.Ready)?.value?.second
    val cover = if (detail?.book?.hasCover == true) Cover(p.id, true) else null
    val tint = rememberTint(cover)
    val now = LocalPlaying.current
    fun play(ms: Long) { if (detail != null) act.controller?.playBook(detail, ms, BookRate.get()) ?: act.say("The player is still starting.") }
    Sleeve(detail?.book?.title ?: p.title, tint) {
        if (state is Load.Failed) item { Quiet(state.message, Modifier.statusBarsPadding().padding(top = 60.dp)); Word("Try again", Modifier.padding(start = Edge), onClick = retry) }
        if (detail == null) return@Sleeve
        val layout = BookLayout(detail.files, detail.chapters)
        // While this book plays, the page follows it; otherwise it is where the server last heard.
        val live = now?.takeIf { it.face.book?.bookId == p.id }
        val at = live?.position ?: progress?.takeIf { !it.finished }?.let { (it.positionSec * 1000).toLong() } ?: 0L
        val current = if (at > 0 || live != null) layout.chapterAt(at) else -1
        item("crown") {
            Crown(tint, detail.book.title, BookModels.byline(detail.book), meta(detail.book.series, spell(layout.totalMs), detail.book.year?.toString()), art = { Hanging(cover, book = true) }) {
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 20.dp)) {
                    if (at > 0) { Meter(at.toFloat() / layout.totalMs.coerceAtLeast(1), Modifier.fillMaxWidth()); Line("${spell(layout.totalMs - at)} left", Type.mono, Modifier.padding(top = 7.dp)) }
                    else if (live == null) Line(if (progress?.finished == true) "Finished" else "Not started", Type.mono)
                }
                PlayKey(live?.face?.playing == true, busy = live?.face?.buffering == true) { if (live != null) live.controls.toggle() else play(at) }
            }
        }
        BookModels.plain(detail.description)?.let { about ->
            item("about") {
                var whole by remember { mutableStateOf(false) }
                Text(about, Modifier.press { whole = !whole }.padding(horizontal = Edge, vertical = 6.dp), style = Type.sub.copy(lineHeight = Type.sub.lineHeight * 1.15f), maxLines = if (whole) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
            }
        }
        if (detail.chapters.isNotEmpty()) item { Head("Chapters") }
        itemsIndexed(detail.chapters) { i, c ->
            ChapterRow(c.title, ((c.endSec - c.startSec) * 1000).toLong(), i == current) { play((c.startSec * 1000).toLong()) }
        }
    }
}

@Composable
fun ChapterRow(title: String, lengthMs: Long, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().press(onClick = onClick).padding(horizontal = Edge, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Line(title, if (on) Type.row.copy(color = LocalAccent.current) else Type.row, Modifier.weight(1f), lines = 2)
        Text(formatTime(lengthMs), Modifier.padding(start = 12.dp), style = Type.mono.copy(color = Ink.faint), textAlign = TextAlign.End)
    }
}
