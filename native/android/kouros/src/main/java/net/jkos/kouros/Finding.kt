package net.jkos.kouros

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jkos.app.alpha.Load
import net.jkos.app.alpha.attempt
import net.jkos.app.alpha.kouros.Album
import net.jkos.app.alpha.kouros.Artist
import net.jkos.app.alpha.kouros.Book
import net.jkos.app.alpha.kouros.KourosApi
import net.jkos.app.alpha.kouros.PlayContext
import net.jkos.app.alpha.kouros.Playlist
import net.jkos.app.alpha.kouros.Signal
import net.jkos.app.alpha.kouros.Signals
import net.jkos.app.alpha.kouros.Track
import java.util.Calendar

// Search and Library: the two ways to something you already have in mind.

/** A value that stays with the place, so coming back finds it. */
@Composable
fun <T : Any> kept(key: String, start: T): MutableState<T> {
    val place = LocalPlace.current
    @Suppress("UNCHECKED_CAST")
    return remember(place, key) { place.kept.getOrPut(key) { mutableStateOf(start) } as MutableState<T> }
}

// ── search ─────────────────────────────────────────────────────────────────────

private data class Found(val term: String, val artists: List<Artist>, val albums: List<Album>, val tracks: List<Track>, val books: List<Book>) {
    val count get() = artists.size + albums.size + tracks.size + books.size
}

private suspend fun find(term: String): Found = coroutineScope {
    val artists = async { KourosApi.artists(term, limit = 12) }
    val albums = async { KourosApi.albums(term, limit = 20) }
    val tracks = async { KourosApi.searchTracks(term) }
    val books = async { KourosApi.books(title = term) }
    Found(term, artists.await(), albums.await(), tracks.await().take(40), books.await())
}

@Composable
fun SearchPage() {
    val act = LocalActions.current
    var term by kept("term", "")
    var found by kept<Load<Found?>>("found", Load.Ready(null))
    LaunchedEffect(term) {
        val t = term.trim()
        if (t.length < 2) { found = Load.Ready(null); return@LaunchedEffect }
        if ((found as? Load.Ready)?.value?.term == t) return@LaunchedEffect
        delay(220)
        found = attempt { find(t) }
        // Noted once the typing has settled, not at every letter.
        delay(1300)
        (found as? Load.Ready)?.value?.let { Signals.note(Signal("search", "search", value = it.count.toLong(), text = t)) }
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = LocalFoot.current)) {
        item("field") {
            Column(Modifier.statusBarsPadding().padding(horizontal = Edge)) {
                Line("Search", Type.hero, Modifier.padding(top = 18.dp, bottom = 14.dp))
                Field(term, "Songs, albums, artists, books") { term = it }
            }
        }
        when (val f = found) {
            Load.Loading -> Unit
            is Load.Failed -> item { Quiet(f.message) }
            is Load.Ready -> {
                val r = f.value
                if (r == null) { item("idle") { Idle() }; return@LazyColumn }
                if (r.count == 0) { item { Quiet("Nothing called “${r.term}”. Songs and books match from the start of their title.") }; return@LazyColumn }
                if (r.artists.isNotEmpty()) item("artists") {
                    Head("Artists")
                    Rail { items(r.artists) { a -> Tile(a.coverId?.let { Cover(it) }, a.artist, null, 104.dp, CircleShape, center = true) { act.go(Page.Artist(a.artist)) } } }
                }
                if (r.albums.isNotEmpty()) item("albums") {
                    Head("Albums")
                    Rail { items(r.albums) { a -> Tile(a.coverId?.let { Cover(it) }, a.album, a.artist, 136.dp) { act.go(Page.Album(a.album, a.artist)) } } }
                }
                if (r.books.isNotEmpty()) item("books") {
                    Head("Audiobooks")
                    Rail { items(r.books) { b -> Tile(if (b.hasCover) Cover(b.id, true) else null, b.title, b.author, 136.dp, book = true) { act.go(Page.Book(b.id, b.title)) } } }
                }
                if (r.tracks.isNotEmpty()) {
                    item("songs") { Head("Songs") }
                    items(r.tracks, key = { "t${it.id}" }) { t ->
                        TrackRow(t, act.trackId == t.id, act.playing, sub = listOfNotNull(t.artist ?: t.albumArtist, t.album).joinToString(" · "), onMore = { act.menu(t, null) }) {
                            act.play(r.tracks, r.tracks.indexOf(t), null, "search")
                        }
                    }
                }
            }
        }
    }
}

/** Before anything is typed: the artists and the new things, as somewhere to start. */
@Composable
private fun Idle() {
    val act = LocalActions.current
    val (state, _) = loaded("idle") { KourosApi.home(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) }
    val home = (state as? Load.Ready)?.value ?: return Quiet("Everything in your library, by name.")
    val artists = home.deepIn.take(9)
    if (artists.isEmpty()) return Quiet("Everything in your library, by name.")
    Head("Your artists")
    Column(Modifier.padding(horizontal = Edge), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        for (row in artists.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (a in row) Box(Modifier.weight(1f)) { Tile(a.anchorId.takeIf { a.hasCover }?.let { Cover(it) }, a.artist, null, null, CircleShape, center = true) { act.go(Page.Artist(a.artist)) } }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
fun Field(value: String, hint: String, modifier: Modifier = Modifier, glyph: Boolean = true, onDone: (() -> Unit)? = null, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    Row(modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(12.dp)).background(Ink.raised).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (glyph) { Icon(Glyphs.Search, null, Modifier.size(22.dp), tint = Ink.soft); Spacer(Modifier.width(10.dp)) }
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Line(hint, Type.row.copy(color = Ink.faint))
            BasicTextField(
                value, onChange, Modifier.fillMaxWidth(), textStyle = Type.row, singleLine = true, cursorBrush = SolidColor(LocalAccent.current),
                keyboardOptions = KeyboardOptions(imeAction = if (glyph) ImeAction.Search else ImeAction.Done),
                keyboardActions = KeyboardActions { focus.clearFocus(); onDone?.invoke() },
            )
        }
        if (value.isNotEmpty() && glyph) IconKey(Glyphs.Close, "Clear", tint = Ink.soft, size = 20.dp) { onChange("") }
    }
}

// ── library ────────────────────────────────────────────────────────────────────

private enum class Shelf(val label: String) { Albums("Albums"), Artists("Artists"), Playlists("Playlists"), Books("Audiobooks") }

@Composable
fun LibraryPage() {
    var shelf by kept("shelf", Shelf.Albums)
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Line("Library", Type.hero, Modifier.padding(start = Edge, top = 18.dp, bottom = 14.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Edge), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in Shelf.entries) Chip(s.label, s == shelf) { shelf = s }
        }
        Spacer(Modifier.height(14.dp))
        when (shelf) {
            Shelf.Albums -> Albums()
            Shelf.Artists -> Artists()
            Shelf.Playlists -> Playlists()
            Shelf.Books -> Books()
        }
    }
}

/** A long list asked for a page at a time, as it is scrolled. */
private class Paged<T>(private val size: Int, private val load: suspend (offset: Int, limit: Int) -> List<T>) {
    val rows: SnapshotStateList<T> = mutableStateListOf()
    var first by mutableStateOf<Load<Unit>>(Load.Loading)
    private var ended = false
    private var busy = false

    suspend fun more() {
        if (ended || busy) return
        busy = true
        try {
            when (val r = attempt { load(rows.size, size) }) {
                is Load.Ready -> { rows += r.value; ended = r.value.size < size; first = Load.Ready(Unit) }
                is Load.Failed -> if (rows.isEmpty()) first = r
                Load.Loading -> Unit
            }
        } finally { busy = false }
    }
}

@Composable
private fun <T> pagedOf(key: String, size: Int, load: suspend (Int, Int) -> List<T>): Paged<T> {
    val place = LocalPlace.current
    @Suppress("UNCHECKED_CAST")
    val p = remember(place, key) { place.kept.getOrPut(key) { Paged(size, load) } as Paged<T> }
    LaunchedEffect(p) { if (p.rows.isEmpty()) p.more() }
    return p
}

private val SORTS = listOf("added" to "Recently added", "artist" to "By artist", "year" to "By year")

@Composable
private fun Albums() {
    val act = LocalActions.current
    var sort by kept("sort", SORTS.first().first)
    val albums = pagedOf("albums:$sort", 120) { offset, limit -> KourosApi.albums(sort = sort, limit = limit, offset = offset) }
    val scope = rememberCoroutineScope()
    Whole(albums.first, { scope.launch { albums.first = Load.Loading; albums.more() } }) {
        LazyVerticalGrid(
            GridCells.Adaptive(152.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Edge, end = Edge, bottom = LocalFoot.current),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Word(SORTS.first { it.first == sort }.second + "  ⇅", color = Ink.soft) { sort = SORTS[(SORTS.indexOfFirst { it.first == sort } + 1) % SORTS.size].first }
            }
            itemsIndexed(albums.rows) { i, a ->
                if (i >= albums.rows.size - 24) LaunchedEffect(albums.rows.size) { albums.more() }
                Tile(a.coverId?.let { Cover(it) }, a.album, listOfNotNull(a.artist, a.year?.toString()).joinToString(" · "), width = null) { act.go(Page.Album(a.album, a.artist)) }
            }
        }
    }
}

/** One line of the library: a picture, a name, something about it. */
@Composable
fun Entry(cover: Cover?, title: String, sub: String?, round: Boolean = false, book: Boolean = false, under: @Composable () -> Unit = {}, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().press(onClick = onClick).padding(horizontal = Edge, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(cover, Modifier.size(60.dp), if (round) CircleShape else RoundedCornerShape(8.dp), book = book)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Line(title, Type.row)
            if (!sub.isNullOrEmpty()) Line(sub, Type.sub)
            under()
        }
    }
}

@Composable
private fun Artists() {
    val act = LocalActions.current
    val artists = pagedOf("artists", 300) { offset, limit -> KourosApi.artists(limit = limit, offset = offset) }
    val scope = rememberCoroutineScope()
    Whole(artists.first, { scope.launch { artists.first = Load.Loading; artists.more() } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFoot.current)) {
            items(artists.rows.size) { i ->
                val a = artists.rows[i]
                if (i >= artists.rows.size - 40) LaunchedEffect(artists.rows.size) { artists.more() }
                Entry(a.coverId?.let { Cover(it) }, a.artist, plural(a.albums, "album"), round = true) { act.go(Page.Artist(a.artist)) }
            }
        }
    }
}

fun plural(n: Int, one: String) = if (n == 1) "1 $one" else "%,d %ss".format(n, one)

@Composable
private fun Playlists() {
    val act = LocalActions.current
    val (state, retry) = loaded("playlists") { KourosApi.playlists() }
    var naming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // A playlist made or deleted on another page is here when you come back.
    LaunchedEffect(Unit) { if (state is Load.Ready) retry() }
    Whole(state, retry) { lists ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFoot.current)) {
            item { NewRow("New playlist") { naming = true } }
            items(lists, key = Playlist::id) { p ->
                Entry(p.trackRefs.firstOrNull()?.let { Cover(it) }, p.name, plural(p.trackRefs.size, "song")) { act.go(Page.Playlist(p.id, p.name)) }
            }
        }
    }
    if (naming) NameSheet("New playlist", "", { naming = false }) { name ->
        scope.launch {
            when (val r = attempt { KourosApi.createPlaylist(name) }) {
                is Load.Ready -> act.go(Page.Playlist(r.value.id, r.value.name))
                is Load.Failed -> act.say(r.message)
                Load.Loading -> Unit
            }
        }
    }
}

@Composable
fun NewRow(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().press(onClick = onClick).padding(horizontal = Edge, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(60.dp).clip(RoundedCornerShape(8.dp)).background(Ink.raised), contentAlignment = Alignment.Center) { Icon(Glyphs.Add, null, Modifier.size(28.dp), tint = LocalAccent.current) }
        Spacer(Modifier.width(14.dp))
        Line(label, Type.row)
    }
}

@Composable
private fun Books() {
    val (state, retry) = loaded("books") {
        coroutineScope {
            val books = async { KourosApi.books() }
            val progress = async { KourosApi.progress() }
            val at = progress.await().associateBy { it.bookId }
            // Under way first, then unread, then finished.
            books.await().map { it to at[it.id] }.sortedBy { (_, p) -> when { p == null -> 1; p.finished -> 2; else -> 0 } }
        }
    }
    val act = LocalActions.current
    Whole(state, retry) { books ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFoot.current)) {
            if (books.isEmpty()) item { Quiet("No audiobooks in the library yet.") }
            items(books, key = { it.first.id }) { (b, p) ->
                val done = p?.finished == true
                Entry(if (b.hasCover) Cover(b.id, true) else null, b.title, listOfNotNull(b.author, if (done) "Finished" else null).joinToString(" · "), book = true, under = {
                    if (p != null && !done && b.durationSec > 0) Meter((p.positionSec / b.durationSec).toFloat(), Modifier.padding(top = 7.dp).fillMaxWidth(0.7f))
                }) { act.go(Page.Book(b.id, b.title)) }
            }
        }
    }
}
