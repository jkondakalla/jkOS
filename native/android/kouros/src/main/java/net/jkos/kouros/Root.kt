package net.jkos.kouros

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jkos.app.alpha.Load
import net.jkos.app.alpha.activity
import net.jkos.app.alpha.attempt
import net.jkos.app.alpha.auth.AccountApi
import net.jkos.app.alpha.auth.Auth
import net.jkos.app.alpha.auth.AuthState
import net.jkos.app.alpha.kouros.HomeMix
import net.jkos.app.alpha.kouros.KourosApi
import net.jkos.app.alpha.kouros.PlayerControls
import net.jkos.app.alpha.kouros.PlayerFace
import net.jkos.app.alpha.kouros.Signals
import net.jkos.app.alpha.kouros.Track
import net.jkos.app.alpha.kouros.playQueue
import net.jkos.app.alpha.kouros.rememberController
import net.jkos.app.alpha.kouros.rememberIsRemote
import net.jkos.app.alpha.kouros.rememberLocal
import net.jkos.app.alpha.kouros.rememberNowPlaying
import net.jkos.app.alpha.kouros.rememberRemote

// The app's frame: sign-in, three tabs with a back stack each, the mini player floating over
// them, and the full player that rises from it.

sealed interface Page {
    data object Home : Page
    data object Search : Page
    data object Library : Page
    data object Settings : Page
    data class Album(val album: String, val artist: String) : Page
    data class Artist(val name: String) : Page
    data class Playlist(val id: Long, val name: String) : Page
    data class Mix(val mix: HomeMix) : Page
    data class Book(val id: Long, val title: String) : Page
}

/** One place in a tab's stack. What it loaded and what was typed stay with it, so coming back
 *  finds it as it was. */
class Place(val page: Page, val id: Int) { val kept = HashMap<String, Any>() }

private enum class Tab(val label: String, val glyph: ImageVector, val root: Page) {
    Home("Home", Glyphs.Home, Page.Home), Search("Search", Glyphs.Search, Page.Search), Library("Library", Glyphs.Library, Page.Library)
}

/** What plays, wherever it plays: this phone, or the device this phone is a remote for. */
data class Playing(val face: PlayerFace, val position: Long, val controls: PlayerControls) {
    val cover: Cover? get() = face.coverId?.let { Cover(it, face.book != null) }
}

/** What every screen can do. */
class Actions(
    val controller: MediaController?,
    val trackId: Long?,
    val playing: Boolean,
    val go: (Page) -> Unit,
    val back: () -> Unit,
    val menu: (Track, Page.Playlist?) -> Unit,
    val say: (String) -> Unit,
) {
    fun play(tracks: List<Track>, start: Int, context: String?, surface: String? = null) {
        if (tracks.isEmpty()) return say("Nothing to play here.")
        controller?.playQueue(tracks, start, context, surface) ?: say("The player is still starting.")
    }
    fun shuffle(tracks: List<Track>, context: String?, surface: String? = null) = play(tracks.shuffled(), 0, context, surface)
}

val LocalActions = staticCompositionLocalOf<Actions> { error("no Actions") }
val LocalPlace = staticCompositionLocalOf<Place> { error("no Place") }
/** What plays now, for the page that shows the same thing. Read it low: it moves with the song. */
val LocalPlaying = compositionLocalOf<Playing?> { null }
/** Room a page leaves at its foot for the bar and the mini player floating over it. */
val LocalFoot = compositionLocalOf { 0.dp }

/** A page's data: loaded once per visit, kept with the place. */
@Composable
fun <T> loaded(key: String, load: suspend () -> T): Pair<Load<T>, () -> Unit> {
    val place = LocalPlace.current
    @Suppress("UNCHECKED_CAST")
    val state = place.kept.getOrPut(key) { mutableStateOf<Load<T>>(Load.Loading) } as androidx.compose.runtime.MutableState<Load<T>>
    var turn by remember(place, key) { mutableIntStateOf(0) }
    LaunchedEffect(place, key, turn) {
        if (state.value is Load.Ready && turn == 0) return@LaunchedEffect
        if (state.value is Load.Failed) state.value = Load.Loading
        val next = attempt(load)
        // A refresh that fails leaves what is on screen alone.
        if (next is Load.Ready || state.value !is Load.Ready) state.value = next
    }
    return state.value to { turn++ }
}

@Composable
fun Root() {
    val auth by Auth.state.collectAsState()
    Box(Modifier.fillMaxSize().background(Ink.ground)) {
        when (val a = auth) {
            AuthState.SignedOut -> SignIn()
            is AuthState.SignedIn -> SignedIn(a.user.id)
        }
    }
}

@Composable
private fun SignIn() {
    val context = LocalContext.current
    val message by Auth.message.collectAsState()
    val accent = LocalAccent.current
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to lerp(accent, Ink.ground, 0.62f), 0.62f to Ink.ground))) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(28.dp), Arrangement.Bottom) {
            Text("KourOS", style = Type.name.copy(fontSize = Type.name.fontSize * 2.4f, lineHeight = Type.name.lineHeight * 2.4f))
            Text("Your music and audiobooks.", style = Type.head.copy(color = Ink.soft))
            Spacer(Modifier.height(36.dp))
            Box(
                Modifier.fillMaxWidth().height(56.dp).press { context.activity()?.let { Auth.beginSignIn(it) } }.clip(CircleShape).background(accent),
                contentAlignment = Alignment.Center,
            ) { Text("Sign in with jkOS", style = Type.row.copy(color = Ink.ground, fontWeight = Type.label.fontWeight)) }
            Text(message ?: "Opens in your browser. Your password never enters this app.", Modifier.fillMaxWidth().padding(vertical = 16.dp),
                style = Type.sub.copy(color = if (message != null) Ink.bad else Ink.soft), textAlign = TextAlign.Center)
        }
    }
}

private val BarHeight = 60.dp
private val MiniHeight = 62.dp

@Composable
private fun SignedIn(userId: Long) {
    var ids by remember { mutableIntStateOf(Tab.entries.size) }
    val stacks = remember(userId) { Tab.entries.associateWith { t -> mutableStateListOf(Place(t.root, t.ordinal)) as SnapshotStateList<Place> } }
    var tab by remember { mutableStateOf(Tab.Home) }
    var open by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<Pair<Track, Page.Playlist?>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val stack = stacks.getValue(tab)

    // The person's look, and whether they let KourOS note how they listen. Until the server says
    // yes to someone who has seen the notice, nothing is noted (Signals is off).
    LaunchedEffect(userId) { runCatching { Auth.lookSeen(AccountApi.profile().look) } }
    LaunchedEffect(userId) { runCatching { KourosApi.signalSettings() }.onSuccess { Signals.allow(it.recording && it.noticed) } }
    LaunchedEffect(note) { if (note != null) { delay(2800); note = null } }

    val controller = rememberController()
    val now = rememberNowPlaying(controller)
    val held = if (rememberIsRemote()) rememberRemote() else rememberLocal(controller, now)
    val playing = held?.let { Playing(it.first, it.second, it.third) }

    val asked by MainActivity.playerAsked.collectAsState()
    LaunchedEffect(asked, playing != null) { if (asked && playing != null) { open = true; MainActivity.playerAsked.value = false } }

    val actions = remember(controller, playing?.face?.trackId, playing?.face?.playing, tab) {
        Actions(
            controller, playing?.face?.trackId, playing?.face?.playing == true,
            go = { p -> open = false; if (stack.last().page != p) stack.add(Place(p, ids++)) },
            back = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
            menu = { t, from -> menu = t to from },
            say = { note = it },
        )
    }

    BackHandler(enabled = stack.size > 1 || tab != Tab.Home) { if (stack.size > 1) actions.back() else tab = Tab.Home }

    val below = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val foot = below + BarHeight + (if (playing != null) MiniHeight + 8.dp else 0.dp) + 20.dp
    val saver = rememberSaveableStateHolder()
    CompositionLocalProvider(LocalActions provides actions, LocalPlaying provides playing, LocalFoot provides foot) {
        Crossfade(stack.last(), animationSpec = tween(180), label = "page") { place ->
            saver.SaveableStateProvider(place.id) {
                CompositionLocalProvider(LocalPlace provides place) { Draw(place.page) }
            }
        }

        // The clock stays readable over whatever scrolls under it.
        Box(Modifier.fillMaxWidth().height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 14.dp).background(Brush.verticalGradient(listOf(Ink.ground.copy(alpha = 0.6f), Ink.ground.copy(alpha = 0f)))))

        // The foot: the page fades into it rather than being cut by a bar.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Ink.ground.copy(alpha = 0f), 0.3f to Ink.ground.copy(alpha = 0.9f), 0.6f to Ink.ground.copy(alpha = 0.98f), 1f to Ink.ground)).padding(top = 26.dp)) {
                note?.let { Said(it) }
                if (playing != null) Mini(playing) { open = true }
                Row(Modifier.fillMaxWidth().padding(bottom = below).height(BarHeight)) {
                    for (t in Tab.entries) {
                        val on = t == tab
                        Column(
                            Modifier.weight(1f).height(BarHeight).press(role = Role.Tab) {
                                if (on) while (stack.size > 1) stack.removeAt(stack.lastIndex) else tab = t
                            },
                            Arrangement.Center, Alignment.CenterHorizontally,
                        ) {
                            Icon(t.glyph, null, Modifier.size(25.dp), tint = if (on) Ink.text else Ink.faint)
                            Text(t.label, style = Type.sub.copy(fontSize = Type.sub.fontSize * 0.86f, color = if (on) Ink.text else Ink.faint))
                        }
                    }
                }
            }
        }

        AnimatedVisibility(open && playing != null, enter = slideInVertically(spring(0.9f, 380f)) { it } + fadeIn(tween(120)), exit = slideOutVertically(tween(260)) { it } + fadeOut(tween(260))) {
            val last = remember { mutableStateOf(playing) }.also { if (playing != null) it.value = playing }
            BackHandler { open = false }
            last.value?.let { FullPlayer(it, close = { open = false }) }
        }

        menu?.let { (t, from) -> TrackMenu(t, from) { menu = null } }
    }
}

@Composable
private fun Draw(page: Page) = when (page) {
    Page.Home -> HomePage()
    Page.Search -> SearchPage()
    Page.Library -> LibraryPage()
    Page.Settings -> SettingsPage()
    is Page.Album -> AlbumPage(page)
    is Page.Artist -> ArtistPage(page)
    is Page.Playlist -> PlaylistPage(page)
    is Page.Mix -> MixPage(page)
    is Page.Book -> BookPage(page)
}

@Composable
private fun Said(text: String) {
    Text(text, Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.text).padding(horizontal = 16.dp, vertical = 12.dp),
        style = Type.label.copy(color = Ink.ground))
}

/** What is playing, in the cover's own colour. Tap or flick up for the player. */
@Composable
private fun Mini(p: Playing, onOpen: () -> Unit) {
    val tint = rememberTint(p.cover)
    val length = p.face.durationMs.coerceAtLeast(1)
    Box(
        Modifier.padding(horizontal = 10.dp).padding(bottom = 4.dp).fillMaxWidth().height(MiniHeight)
            .pointerInput(Unit) { var up = 0f; detectVerticalDragGestures(onDragStart = { up = 0f }) { _, d -> up += d; if (up < -30) { up = 0f; onOpen() } } }
            .press(onClick = onOpen).clip(RoundedCornerShape(14.dp)).background(lerp(tint, Ink.ground, 0.38f)),
    ) {
        Row(Modifier.fillMaxSize().padding(start = 9.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(p.cover, Modifier.size(44.dp), RoundedCornerShape(8.dp), book = p.face.book != null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Line(p.face.title, Type.label)
                Line(p.face.output?.let { "On $it" } ?: p.face.error ?: p.face.artist, Type.sub.copy(color = if (p.face.output != null) LocalAccent.current else Ink.text.copy(alpha = 0.72f)))
            }
            IconKey(if (p.face.playing) Glyphs.Pause else Glyphs.Play, if (p.face.playing) "Pause" else "Play", size = 30.dp) { p.controls.toggle() }
            if (p.face.book == null) IconKey(Glyphs.Next, "Next", size = 28.dp, enabled = p.face.hasNext) { p.controls.next() }
        }
        Meter(p.position.toFloat() / length, Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp).padding(bottom = 3.dp).fillMaxWidth().graphicsLayer { scaleY = 0.7f }, Ink.text)
    }
}
