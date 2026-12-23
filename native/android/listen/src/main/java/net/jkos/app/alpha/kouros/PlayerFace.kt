package net.jkos.app.alpha.kouros

import net.jkos.app.alpha.*

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

// What a player screen draws and every verb it has, whoever plays: this phone, or the device
// this phone is a remote for. An app draws a PlayerFace its own way and never asks which it is.

/** A sleep timer as the face shows it: its mode, and for a timed one what's left. */
data class SleepView(val mode: String = SleepState.OFF, val remainingMs: Long? = null) {
    val on get() = mode != SleepState.OFF
    val label get() = when {
        mode == SleepState.CHAPTER -> "End of chapter"
        on -> formatTime(remainingMs ?: 0)
        else -> "Sleep"
    }
}

/** What the player's face shows, local or remote. A book's times are the whole book's. */
data class PlayerFace(
    val title: String,
    val artist: String,
    val album: String,
    /** The album's artist: the album page is found by it. */
    val albumArtist: String,
    val coverId: Long?,
    val trackId: Long?,
    /** The book playing (null: a track): its id, chapters and length. */
    val book: BookInfo?,
    val playing: Boolean,
    val buffering: Boolean,
    val durationMs: Long,
    val hasNext: Boolean,
    val hasPrevious: Boolean,
    val shuffle: Boolean,
    val canShuffle: Boolean,
    /** Player.REPEAT_MODE_*. */
    val repeat: Int,
    /** "3 of 14" for a track; a book shows its chapter instead. */
    val place: String,
    val upNext: QueueEntry?,
    val rate: Float,
    val sleep: SleepView,
    val error: String?,
    /** The other device's name while this phone is its remote; null when this phone plays. */
    val output: String?,
)

/** Every verb of the face. Local: the player here. Remote: a command to the session's output. */
interface PlayerControls {
    fun toggle()
    /** For a book, a position in the whole book. */
    fun seek(ms: Long)
    fun next()
    fun previous()
    /** A book's ±30 s. */
    fun skip(deltaMs: Long)
    /** A book's chapter on or back. */
    fun chapter(next: Boolean)
    fun shuffle(on: Boolean)
    fun repeat(mode: Int)
    /** A book's rate, one preset on. */
    fun rate()
    fun sleep(mode: String)
    fun retry()
    /** Keep this track playing and make a station around it the rest of the queue. A note for the listener. */
    suspend fun station(seedTrackId: Long): String
}

/** Draws a face without a player (the renders). */
object NoControls : PlayerControls {
    override fun toggle() {}
    override fun seek(ms: Long) {}
    override fun next() {}
    override fun previous() {}
    override fun skip(deltaMs: Long) {}
    override fun chapter(next: Boolean) {}
    override fun shuffle(on: Boolean) {}
    override fun repeat(mode: Int) {}
    override fun rate() {}
    override fun sleep(mode: String) {}
    override fun retry() {}
    override suspend fun station(seedTrackId: Long) = ""
}

/** The player here, through its MediaController. Reads the player's live state at each call. */
class LocalControls(private val c: MediaController) : PlayerControls {
    private fun book() = c.currentMediaItem?.bookInfo()
    private fun global(b: BookInfo) = b.offsetMs + c.currentPosition

    override fun toggle() { if (c.isPlaying) c.pause() else { if (c.playerError != null) c.prepare(); c.play() } }
    override fun seek(ms: Long) { val b = book(); if (b != null) c.seekBook(b, ms) else c.seekTo(ms.coerceAtLeast(0)) }
    // Through the session's player, so a book's next is its next chapter here exactly as on a headset.
    override fun next() { c.seekToNext() }
    override fun previous() { c.seekToPrevious() }
    override fun skip(deltaMs: Long) { book()?.let { b -> c.seekBook(b, global(b) + deltaMs) } ?: c.seekTo((c.currentPosition + deltaMs).coerceAtLeast(0)) }
    override fun chapter(next: Boolean) { book()?.let { c.chapterStep(it, next) } }
    override fun shuffle(on: Boolean) { c.shuffleModeEnabled = on }
    override fun repeat(mode: Int) { c.repeatMode = mode }
    override fun rate() { val r = Rates.next(c.playbackParameters.speed); BookRate.set(r); c.setPlaybackSpeed(r) }
    override fun sleep(mode: String) { val b = book(); SleepTimer.set(mode, System.currentTimeMillis(), b?.layoutChapterEnd(global(b))) }
    override fun retry() { c.prepare(); c.play() }
    override suspend fun station(seedTrackId: Long): String = when (val r = attempt { KourosApi.radio(seedTrackId) }) {
        is Load.Ready -> { c.continueAsStation(seedTrackId, r.value); if (r.value.isEmpty()) "No station for this track yet." else "Station: ${r.value.size} tracks queued." }
        is Load.Failed -> r.message
        Load.Loading -> ""
    }
}

/** This phone's player as a face. */
fun localFace(now: NowPlaying, sleep: SleepState, nowMs: Long): PlayerFace = PlayerFace(
    title = now.title,
    artist = now.artist,
    album = now.album.takeIf { now.book == null } ?: "",
    albumArtist = now.albumArtist,
    coverId = now.coverId,
    trackId = now.trackId,
    book = now.book,
    playing = now.isPlaying,
    buffering = now.buffering,
    durationMs = now.book?.totalMs ?: now.durationMs,
    hasNext = now.hasNext,
    hasPrevious = now.hasPrevious,
    shuffle = now.shuffle,
    canShuffle = now.canShuffle,
    repeat = now.repeat,
    place = now.place,
    upNext = now.upNext,
    rate = now.rate,
    sleep = SleepView(sleep.mode, sleep.remainingMs(nowMs)),
    error = now.error,
    output = null,
)

/** The phone's own player, ticking: the face, where it is, and its controls; null while nothing is queued. */
@Composable
fun rememberLocal(controller: MediaController?, now: NowPlaying?): Triple<PlayerFace, Long, PlayerControls>? {
    val sleep by SleepTimer.state.collectAsState()
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sleep) { while (sleep.deadlineMs != null) { clock = System.currentTimeMillis(); delay(1000) } }
    val position = rememberPosition(controller, now?.isPlaying == true)
    if (now == null || controller == null) return null
    val controls = remember(controller) { LocalControls(controller) }
    return Triple(localFace(now, sleep, clock), (now.book?.offsetMs ?: 0L) + position, controls)
}

// ── the phone as a remote ──
/** What the output is playing, resolved for drawing. */
data class RemoteNow(
    val itemRef: String,
    val title: String,
    /** A track's artist, a book's author. */
    val artist: String,
    val album: String,
    val albumArtist: String,
    val trackId: Long?,
    val bookId: Long?,
    val coverId: Long?,
    val durationMs: Long,
    val chapters: List<Chapter>,
) {
    val isBook get() = bookId != null
}

/** True while this phone is a remote: the screens then draw the session, not the local player. */
@Composable
fun rememberIsRemote(): Boolean = SessionLink.role.collectAsState().value == SessionMode.REMOTE

/** The session's current item, resolved (a track's row, or a book's detail), or null. */
@Composable
fun rememberRemoteNow(): RemoteNow? {
    val st by SessionLink.state.collectAsState()
    val ref = st.session?.itemRef
    val now by produceState<RemoteNow?>(null, ref) {
        value = ref?.let { r -> runCatching { resolveNow(r) }.getOrNull() }
    }
    return now?.takeIf { it.itemRef == ref }
}

private suspend fun resolveNow(ref: String): RemoteNow? {
    val book = ref.takeIf { it.startsWith("book:") }?.removePrefix("book:")?.toLongOrNull()
    if (book != null) {
        val d = KourosApi.book(book)
        return RemoteNow(ref, d.book.title, d.book.author ?: "", "", "", null, d.book.id, d.book.id.takeIf { d.book.hasCover }, BookLayout(d.files, d.chapters).totalMs, d.chapters)
    }
    val id = (ref.removePrefix("kouros:")).toLongOrNull() ?: return null
    val t = KourosApi.tracksByIds(listOf(id)).firstOrNull() ?: return null
    return RemoteNow(ref, t.title, t.artist ?: t.albumArtist ?: "", t.album ?: "", t.albumArtist ?: t.artist ?: "", t.id, null, t.id.takeIf { t.hasCover }, t.durationMs, emptyList())
}

/** The output's position now, ticking while it plays: the server's report, extrapolated on its clock. */
@Composable
fun rememberRemotePosition(): Long {
    val st by SessionLink.state.collectAsState()
    val s = st.session ?: return 0L
    var pos by remember(s.rev) { mutableLongStateOf(s.positionAt(SessionLink.serverNow())) }
    LaunchedEffect(s.rev, s.playing) {
        while (s.playing) {
            pos = s.positionAt(SessionLink.serverNow())
            delay(500)
        }
        pos = s.positionAt(SessionLink.serverNow())
    }
    return pos
}

fun send(op: String, args: JSONObject = SessionCore.Commands.simple()) {
    AppWork.scope.launch { SessionLink.command(op, args) }
}

fun outputName(st: LinkState): String =
    st.devices.firstOrNull { it.id == st.session?.activeDevice }?.name ?: "another device"

/** Every verb as a command to the output (validate.js COMMANDS). */
object RemoteControls : PlayerControls {
    override fun toggle() = send(if (SessionLink.state.value.session?.playing == true) "pause" else "play")
    override fun seek(ms: Long) = send("seek", SessionCore.Commands.seek(ms))
    override fun next() = send("next")
    override fun previous() = send("prev")
    override fun skip(deltaMs: Long) = send("skip", SessionCore.Commands.skip(deltaMs))
    override fun chapter(next: Boolean) = send("segment", SessionCore.Commands.segment(next))
    override fun shuffle(on: Boolean) = send("shuffle", SessionCore.Commands.shuffle(on))
    override fun repeat(mode: Int) = send("repeat", SessionCore.Commands.repeat(PlayPolicy.repeatName(mode)))
    override fun rate() = send("rate")
    override fun sleep(mode: String) = send("sleep", SessionCore.Commands.sleep(mode))
    override fun retry() = send("play")

    /** The station loads on the output from where the seed is now, so it carries on without a gap. */
    override suspend fun station(seedTrackId: Long): String = when (val r = attempt { KourosApi.radio(seedTrackId) }) {
        is Load.Ready -> {
            val rest = r.value.filter { it.id != seedTrackId }
            if (rest.isEmpty()) "No station for this track yet." else {
                val s = SessionLink.state.value.session
                val at = s?.positionAt(SessionLink.serverNow())
                SessionLink.command("load", SessionCore.Commands.load(listOf("kouros:$seedTrackId") + rest.map { "kouros:${it.id}" }, 0, at, PlayContext.station(seedTrackId)))
                "Station: ${rest.size} tracks queued."
            }
        }
        is Load.Failed -> r.message
        Load.Loading -> ""
    }
}

/** The session's output as a face, where it is now, and its controls; null until its item resolves. */
@Composable
fun rememberRemote(): Triple<PlayerFace, Long, PlayerControls>? {
    val st by SessionLink.state.collectAsState()
    val s = st.session
    val now = rememberRemoteNow()
    val position = rememberRemotePosition()
    if (s == null || now == null) return null
    val book = now.bookId?.let { BookInfo(it, 0L, now.durationMs, now.chapters) }
    val n = s.items.size
    val face = PlayerFace(
        title = now.title, artist = now.artist, album = now.album, albumArtist = now.albumArtist,
        coverId = now.coverId, trackId = now.trackId, book = book,
        playing = s.playing, buffering = false, durationMs = now.durationMs,
        hasNext = s.cursor in 0 until n - 1 || s.repeat == "all", hasPrevious = true,
        shuffle = s.shuffle, canShuffle = book == null && n > 1,
        repeat = PlayPolicy.repeatOf(s.repeat),
        place = if (n > 1 && s.cursor >= 0) "${s.cursor + 1} of $n" else "Now playing",
        upNext = null, rate = s.rate.toFloat(),
        sleep = SleepView(s.sleepMode ?: SleepState.OFF, s.sleepRemainingMs),
        error = null, output = outputName(st),
    )
    return Triple(face, position, RemoteControls)
}
