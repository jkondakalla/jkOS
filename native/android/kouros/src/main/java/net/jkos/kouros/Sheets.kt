package net.jkos.kouros

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.jkos.app.alpha.Load
import net.jkos.app.alpha.ReorderList
import net.jkos.app.alpha.attempt
import net.jkos.app.alpha.kouros.BookInfo
import net.jkos.app.alpha.kouros.BookLayout
import net.jkos.app.alpha.kouros.KourosApi
import net.jkos.app.alpha.kouros.LinkStatus
import net.jkos.app.alpha.kouros.PlayerFace
import net.jkos.app.alpha.kouros.Playlist
import net.jkos.app.alpha.kouros.SessionLink
import net.jkos.app.alpha.kouros.SleepState
import net.jkos.app.alpha.kouros.Track
import net.jkos.app.alpha.kouros.enqueue
import net.jkos.app.alpha.kouros.formatTime
import net.jkos.app.alpha.kouros.playStation
import net.jkos.app.alpha.kouros.rememberIsRemote
import net.jkos.app.alpha.kouros.rememberQueue

// Everything that rises from the bottom: a song's menu, the queue, devices, sleep, chapters.

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Rise(title: String?, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.card, contentColor = Ink.text, tonalElevation = 0.dp) {
        Column(Modifier.imePadding().navigationBarsPadding().padding(bottom = 12.dp)) {
            if (title != null) Line(title, Type.head, Modifier.padding(start = Edge, end = Edge, bottom = 12.dp))
            content()
        }
    }
}

@Composable
private fun Do(glyph: ImageVector, label: String, tint: Color = Ink.text, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().press(onClick = onClick).padding(horizontal = Edge, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(glyph, null, Modifier.size(24.dp), tint = if (tint == Ink.text) Ink.soft else tint)
        Spacer(Modifier.width(18.dp))
        Line(label, Type.row.copy(color = tint))
    }
}

/** The song playing, as a row the menu can act on. */
fun PlayerFace.asTrack(): Track? = trackId?.let {
    Track(it, title, artist, album.takeIf(String::isNotEmpty), albumArtist.takeIf(String::isNotEmpty), null, null, null, durationMs / 1000.0, coverId != null)
}

@Composable
fun TrackMenu(t: Track, from: Page.Playlist?, close: () -> Unit) {
    val act = LocalActions.current
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<List<Playlist>?>(null) }
    var naming by remember { mutableStateOf(false) }
    val artist = t.albumArtist ?: t.artist
    fun add(p: Playlist) = scope.launch {
        val r = attempt { KourosApi.updatePlaylist(p.id, trackRefs = p.trackRefs + t.id) }
        act.say(if (r is Load.Failed) r.message else "Added to ${p.name}."); playlistEdits.value++; close()
    }
    if (naming) return NameSheet("New playlist", "", close) { name ->
        net.jkos.app.alpha.AppWork.scope.launch { val r = attempt { KourosApi.createPlaylist(name, listOf(t.id)) }; act.say(if (r is Load.Failed) r.message else "Added to $name.") }
    }
    Rise(null, close) {
        Row(Modifier.padding(start = Edge, end = Edge, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(if (t.hasCover) Cover(t.id) else null, Modifier.size(54.dp))
            Spacer(Modifier.width(14.dp))
            Column { Line(t.title, Type.row); Line(listOfNotNull(t.artist ?: t.albumArtist, t.album).joinToString(" · "), Type.sub) }
        }
        val shown = lists
        if (shown != null) {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item { NewRow("New playlist") { naming = true } }
                items(shown, key = Playlist::id) { p -> Entry(p.trackRefs.firstOrNull()?.let { Cover(it) }, p.name, plural(p.trackRefs.size, "song")) { add(p) } }
            }
            return@Rise
        }
        Do(Glyphs.Next, "Play next") { act.controller?.enqueue(listOf(t), true, null); act.say("Playing next."); close() }
        Do(Glyphs.Queue, "Add to queue") { act.controller?.enqueue(listOf(t), false, null); act.say("Added to the queue."); close() }
        Do(Glyphs.Radio, "Start a station") {
            net.jkos.app.alpha.AppWork.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                when (val r = attempt { KourosApi.radio(t.id) }) {
                    is Load.Ready -> { act.controller?.playStation(t, r.value); act.say("A station around ${t.title}") }
                    is Load.Failed -> act.say(r.message)
                    Load.Loading -> Unit
                }
            }
            close()
        }
        Do(Glyphs.Add, "Add to a playlist") { scope.launch { when (val r = attempt { KourosApi.playlists() }) { is Load.Ready -> lists = r.value; is Load.Failed -> { act.say(r.message); close() }; Load.Loading -> Unit } } }
        if (from != null) Do(Glyphs.Close, "Remove from ${from.name}") {
            scope.launch {
                val r = attempt { KourosApi.playlists().first { it.id == from.id }.let { p -> KourosApi.updatePlaylist(p.id, trackRefs = p.trackRefs - t.id) } }
                act.say(if (r is Load.Failed) r.message else "Removed."); playlistEdits.value++; close()
            }
        }
        if (t.album != null && artist != null) Do(Glyphs.Library, "Go to the album") { close(); act.go(Page.Album(t.album!!, artist)) }
        if (artist != null) Do(Glyphs.Note, "Go to $artist") { close(); act.go(Page.Artist(artist)) }
    }
}

@Composable
fun NameSheet(title: String, start: String, close: () -> Unit, done: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    fun finish() { val n = name.trim(); if (n.isNotEmpty()) { done(n); close() } }
    Rise(title, close) {
        Field(name, "Name", Modifier.padding(horizontal = Edge), glyph = false, onDone = ::finish) { name = it.take(120) }
        Word("Save", Modifier.padding(horizontal = Edge - 4.dp, vertical = 4.dp)) { finish() }
    }
}

// ── the queue ──────────────────────────────────────────────────────────────────

/** What is next. Drag the grip to reorder, tap to jump, × to take out; what has played is dimmed above. */
@Composable
fun QueueSheet(close: () -> Unit) {
    val act = LocalActions.current
    val queue = rememberQueue(act.controller)
    val remote = rememberIsRemote()
    Rise("Queue", close) {
        if (remote) { Quiet("Another device is playing. Change its queue there, or move playback to this phone."); return@Rise }
        if (queue.entries.isEmpty()) { Quiet("Nothing in the queue."); return@Rise }
        Line(if (queue.upNext > 0) "${queue.upNext} up next · ${spell(queue.remainingMs)}" else "This is the last one", Type.mono, Modifier.padding(start = Edge, bottom = 8.dp))
        // Only from the current song on: the rest is history, and this sheet opens on what matters.
        val from = queue.current.coerceAtLeast(0)
        ReorderList(
            queue.entries.drop(from), key = { i, e -> "${e.mediaId}:${i + from}" },
            onMove = { a, b -> act.controller?.moveMediaItem(a + from, b + from) }, modifier = Modifier.heightIn(max = 560.dp), contentPadding = PaddingValues(bottom = 8.dp),
        ) { i, e, grip, lifted ->
            val on = i == 0
            Row(Modifier.fillMaxWidth().press { act.controller?.let { it.seekTo(i + from, 0L); it.play() } }.padding(start = Edge, end = 4.dp).height(62.dp).alpha(if (lifted) 0.85f else 1f), verticalAlignment = Alignment.CenterVertically) {
                Art(e.coverId.takeIf { e.hasArtwork }?.let { Cover(it, e.isBook) }, Modifier.size(46.dp), RoundedCornerShape(6.dp), book = e.isBook)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Line(e.title, if (on) Type.row.copy(color = LocalAccent.current) else Type.row)
                    Line(e.artist, Type.sub)
                }
                if (on) Box(Modifier.padding(end = 16.dp)) { Bars(act.playing) }
                else {
                    IconKey(Glyphs.Close, "Take ${e.title} out", tint = Ink.faint, size = 18.dp) { act.controller?.removeMediaItem(i + from) }
                    Box(grip.size(44.dp, 48.dp), contentAlignment = Alignment.Center) { Icon(Glyphs.Handle, "Move ${e.title}", Modifier.size(20.dp), tint = Ink.faint) }
                }
            }
        }
    }
}

// ── devices, sleep, chapters ───────────────────────────────────────────────────

@Composable
fun DevicesSheet(close: () -> Unit) {
    val st by SessionLink.state.collectAsState()
    val scope = rememberCoroutineScope()
    val act = LocalActions.current
    LaunchedEffect(Unit) { SessionLink.refreshSnapshot() }
    Rise("Where to listen", close) {
        if (st.status != LinkStatus.LIVE) Quiet("Looking for your devices…")
        // One that is off can't be chosen, and old browsers pile up: they are counted, not listed.
        val (here, off) = st.devices.partition { it.online || it.id == st.session?.activeDevice || it.id == SessionLink.deviceId }
        for (d in here.sortedWith(compareByDescending<net.jkos.app.alpha.kouros.SessionDevice> { it.id == st.session?.activeDevice }.thenByDescending { it.online }.thenBy { it.name })) {
            val on = d.id == st.session?.activeDevice
            val mine = d.id == SessionLink.deviceId
            Row(
                Modifier.fillMaxWidth().alpha(if (d.online || on) 1f else 0.45f).press(enabled = d.online && !on) {
                    scope.launch { if (SessionLink.transfer(d.id, play = if (mine) true else null)) close() else act.say("Couldn't move playback to ${d.name}.") }
                }.padding(horizontal = Edge, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Line(if (mine) "This phone" else d.name, Type.row.copy(color = if (on) LocalAccent.current else Ink.text))
                    Line(if (on) "Playing" else if (d.online) "Ready" else "Offline", Type.sub)
                }
                if (on) Bars(st.session?.playing == true)
            }
        }
        if (off.isNotEmpty()) Quiet(if (off.size == 1) "${off[0].name} is offline." else "${off.size} other devices are offline.")
    }
}

@Composable
fun SleepSheet(p: Playing, close: () -> Unit) {
    val now = p.face.sleep.mode
    Rise("Sleep timer", close) {
        val choices = listOf(SleepState.OFF to "Off", SleepState.CHAPTER to "At the end of this chapter") + SleepState.TIMED.map { it to "In $it minutes" }
        for ((mode, label) in choices) {
            if (mode == SleepState.CHAPTER && p.face.book?.chapters.isNullOrEmpty()) continue
            Row(Modifier.fillMaxWidth().press { p.controls.sleep(mode); close() }.padding(horizontal = Edge, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Line(label, Type.row, Modifier.weight(1f))
                if (mode == now) Icon(Glyphs.Check, "Chosen", Modifier.size(22.dp), tint = LocalAccent.current)
            }
        }
    }
}

@Composable
fun ChaptersSheet(p: Playing, book: BookInfo, close: () -> Unit) {
    val at = remember(book) { BookLayout(emptyList(), book.chapters) }.chapterAt(p.position)
    val scope = rememberCoroutineScope()
    val act = LocalActions.current
    Rise("Chapters", close) {
        Do(Glyphs.Bookmark, "Bookmark ${formatTime(p.position)}") {
            scope.launch { val r = attempt { KourosApi.addBookmark(book.bookId, p.position, book.chapters.getOrNull(at)?.title) }; act.say(if (r is Load.Failed) r.message else "Bookmarked."); close() }
        }
        LazyColumn(Modifier.heightIn(max = 520.dp), rememberLazyListState((at - 2).coerceAtLeast(0))) {
            itemsIndexed(book.chapters) { i, c -> ChapterRow(c.title, ((c.endSec - c.startSec) * 1000).toLong(), i == at) { p.controls.seek((c.startSec * 1000).toLong()); close() } }
        }
    }
}
