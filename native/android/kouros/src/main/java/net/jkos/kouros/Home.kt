package net.jkos.kouros

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.jkos.app.alpha.Load
import net.jkos.app.alpha.auth.Auth
import net.jkos.app.alpha.auth.AuthState
import net.jkos.app.alpha.kouros.DiscoverHome
import net.jkos.app.alpha.kouros.HomeMix
import net.jkos.app.alpha.kouros.HomeRecent
import net.jkos.app.alpha.kouros.KourosApi
import net.jkos.app.alpha.kouros.PlayContext
import net.jkos.app.alpha.kouros.Signal
import net.jkos.app.alpha.kouros.Signals
import java.util.Calendar

/** Where something was played from, as the page it opens; null for a station, which has none. */
fun pageOf(route: String): Page? = when (val p = PlayContext.parse(route)) {
    is PlayContext.Place.Album -> Page.Album(p.album, p.artist)
    is PlayContext.Place.Artist -> Page.Artist(p.artist)
    is PlayContext.Place.Playlist -> Page.Playlist(p.id, "")
    is PlayContext.Place.Book -> Page.Book(p.id, "")
    is PlayContext.Place.Station, null -> null
}

@Composable
fun HomePage() {
    val (state, retry) = loaded("home") { KourosApi.home(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) }
    val place = LocalPlace.current
    LaunchedEffect(state is Load.Ready) {
        val home = (state as? Load.Ready)?.value ?: return@LaunchedEffect
        if (home.mixes.isNotEmpty() && place.kept.put("shown", true) == null) Signals.note(Signal("shown", "mix", value = home.mixes.size.toLong()))
    }
    // What was played and what is new move on while you are elsewhere: read it again on the way back.
    LaunchedEffect(Unit) { if (state is Load.Ready) retry() }
    Whole(state, retry) { HomeBody(it) }
}

@Composable
private fun HomeBody(home: DiscoverHome) {
    val act = LocalActions.current
    val auth by Auth.state.collectAsState()
    val initial = (auth as? AuthState.SignedIn)?.user?.let { (it.name ?: it.email).take(1).uppercase() } ?: "?"
    val wash = rememberTint(home.mixes.firstOrNull()?.cover ?: home.freshAlbums.firstOrNull { it.hasCover }?.anchorId?.let { Cover(it) })
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFoot.current)) {
        item("top") {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(lerp(wash, Ink.ground, 0.4f), Ink.ground))).statusBarsPadding().padding(horizontal = Edge)) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Line("KourOS", Type.name, Modifier.weight(1f))
                    Box(Modifier.size(48.dp).press { act.go(Page.Settings) }, contentAlignment = Alignment.CenterEnd) {
                        Box(Modifier.size(34.dp).clip(CircleShape).background(LocalAccent.current), contentAlignment = Alignment.Center) { Text(initial, style = Type.label.copy(color = Ink.ground)) }
                    }
                }
                Line(home.greeting.takeIf { it != "Home" } ?: "Welcome", Type.hero, Modifier.padding(top = 14.dp, bottom = 16.dp))
                // A book being read has its own shelf below, with how far it has got.
                val reading = home.continueBooks.map { "book/${it.id}" }.toSet()
                Jump(home.recent.filter { pageOf(it.route) != null && it.route !in reading }.take(6))
            }
        }
        item("notice") { Notice() }
        if (home.mixes.isNotEmpty()) item("mixes") {
            Head("Made for you", "New every day, from the music you play")
            Rail { itemsIndexed(home.mixes, key = { _, m -> m.id }) { i, m -> MixCard(m, i + 1) } }
        }
        if (home.continueBooks.isNotEmpty()) item("books") {
            Head("Pick up where you left off")
            Rail {
                items(home.continueBooks, key = { it.id }) { b ->
                    Row(Modifier.width(290.dp).press { act.go(Page.Book(b.id, b.title)) }.clip(RoundedCornerShape(12.dp)).background(Ink.card).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Art(if (b.hasCover) Cover(b.id, true) else null, Modifier.size(76.dp), book = true)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Line(b.title, Type.label, lines = 2)
                            Line(b.author ?: "", Type.sub)
                            Spacer(Modifier.height(8.dp))
                            Meter((b.positionSec / b.durationSec.coerceAtLeast(1.0)).toFloat(), Modifier.fillMaxWidth())
                            Line(b.remainingLabel, Type.mono.copy(fontSize = Type.mono.fontSize * 0.92f), Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
        }
        if (home.timeOfDay.isNotEmpty()) item("picks") {
            Head(picksHead(home.slot), if (home.basis == "features") "Picked by how it sounds" else null)
            Rail {
                items(home.timeOfDay.take(18).chunked(3)) { col ->
                    Column(Modifier.width(308.dp)) {
                        for (t in col) TrackRow(t, act.trackId == t.id, act.playing, inset = 0.dp, onMore = { act.menu(t, null) }) {
                            Signals.note(Signal("picked", "time-of-day", t.id))
                            act.play(home.timeOfDay, home.timeOfDay.indexOf(t), null, "time-of-day")
                        }
                    }
                }
            }
        }
        if (home.runs.isNotEmpty()) item("runs") {
            Head("Sets to put on", "Sequenced from what you've played lately")
            Rail {
                items(home.runs, key = { it.id }) { r ->
                    Tile(r.tracks.firstOrNull { it.hasCover }?.let { Cover(it.id) }, r.title, r.blurb.ifEmpty { r.meta }, 172.dp) {
                        Signals.note(Signal("picked", "run", r.tracks.first().id))
                        act.play(r.tracks, 0, r.seedId?.let { PlayContext.station(it) }, "run")
                        act.say("Playing ${r.title}")
                    }
                }
            }
        }
        if (home.freshAlbums.isNotEmpty()) item("fresh") {
            Head("New in your library")
            Rail { items(home.freshAlbums) { a -> Tile(a.anchorId.takeIf { a.hasCover }?.let { Cover(it) }, a.album, a.artist) { act.go(Page.Album(a.album, a.artist)) } } }
        }
        if (home.deepIn.isNotEmpty()) item("artists") {
            Head("Artists you keep coming back to")
            Rail { items(home.deepIn) { a -> Tile(a.anchorId.takeIf { a.hasCover }?.let { Cover(it) }, a.artist, null, 116.dp, CircleShape, center = true) { act.go(Page.Artist(a.artist)) } } }
        }
        if (home.mixes.isEmpty() && home.recent.isEmpty()) item("start") {
            Head("Your mixes start here")
            Quiet("Play a few things. Once KourOS knows what you like, a new set of mixes waits here every morning.")
        }
    }
}

private fun picksHead(slot: String?) = when (slot) {
    "morning" -> "For this morning"
    "working" -> "For while you work"
    "evening" -> "For this evening"
    "late" -> "For late tonight"
    else -> "For right now"
}

/** The last few things played, two to a row: the quickest way back in. */
@Composable
private fun Jump(recent: List<HomeRecent>) {
    val act = LocalActions.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (pair in recent.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in pair) Row(Modifier.weight(1f).height(56.dp).press { pageOf(r.route)?.let(act.go) }.clip(RoundedCornerShape(8.dp)).background(Ink.text.copy(alpha = 0.09f)), verticalAlignment = Alignment.CenterVertically) {
                Art(r.coverId?.let { Cover(it, r.coverIsBook) }, Modifier.size(56.dp), RoundedCornerShape(0.dp), book = r.kind == "book")
                Line(r.title, Type.sub.copy(color = Ink.text, fontWeight = Type.label.fontWeight), Modifier.padding(horizontal = 10.dp), lines = 2)
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

val HomeMix.cover: Cover? get() = tracks.firstOrNull { it.hasCover }?.let { Cover(it.id) }

/** A mix is a poster: one sleeve, its colour rising over it, the name in the suite's serif. */
@Composable
private fun MixCard(m: HomeMix, n: Int) {
    val act = LocalActions.current
    Box(Modifier.size(172.dp, 216.dp).press {
        Signals.note(Signal("picked", "mix", m.tracks.first().id))
        act.go(Page.Mix(m))
    }.clip(RoundedCornerShape(14.dp))) { MixFace(m, "Mix $n") }
}

@Composable
fun MixFace(m: HomeMix, over: String?, large: Boolean = false) {
    val tint = rememberTint(m.cover)
    Art(m.cover, Modifier.fillMaxSize(), RoundedCornerShape(0.dp), large = large)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to tint.copy(alpha = 0.05f), 0.38f to tint.copy(alpha = 0.3f), 0.72f to lerp(tint, Ink.ground, 0.42f).copy(alpha = 0.95f), 1f to lerp(tint, Ink.ground, 0.55f))))
    Column(Modifier.fillMaxSize().padding(14.dp), Arrangement.Bottom) {
        if (over != null) Line(over, Type.mono.copy(color = Ink.text.copy(alpha = 0.8f)))
        Line(m.title.removeSuffix(" mix"), Type.name, lines = 2)
        Line(m.subtitle, Type.sub.copy(color = Ink.text.copy(alpha = 0.78f)), Modifier.padding(top = 3.dp), lines = 2)
    }
}

/** What KourOS notes about how you listen, said before any of it is. Shown until answered, once
 *  per person: the server remembers (CONTROLS.md AC-16). */
@Composable
private fun Notice() {
    val (state, _) = loaded("signals") { KourosApi.signalSettings() }
    val place = LocalPlace.current
    val answered = remember(place) { place.kept.getOrPut("answered") { androidx.compose.runtime.mutableStateOf(false) } as androidx.compose.runtime.MutableState<Boolean> }
    val scope = rememberCoroutineScope()
    val act = LocalActions.current
    val s = (state as? Load.Ready)?.value ?: return
    if (s.noticed || answered.value) return
    fun answer(on: Boolean) = scope.launch {
        runCatching { KourosApi.setRecording(on) }.onSuccess { Signals.allow(it.recording); answered.value = true }.onFailure { act.say("That didn't save. Try again.") }
    }
    Column(Modifier.padding(start = Edge, end = Edge, top = 24.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ink.card).padding(16.dp)) {
        Text("KourOS learns from how you listen", style = Type.row.copy(fontWeight = Type.label.fontWeight))
        Text(SIGNALS_WHAT, Modifier.padding(top = 6.dp), style = Type.sub)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Word("OK") { answer(true) }
            Word("Turn it off", color = Ink.soft) { answer(false) }
        }
    }
}

/** The web's own words (apps/kouros/src/components/SignalsPanel.tsx). */
const val SIGNALS_WHAT = "KourOS records what you skip, finish, pick and search for, and when something breaks. It uses this for your mixes and stations. " +
    "Only you can see it. The admin sees totals over three or more people, never who. You can turn it off or delete it in Settings."
