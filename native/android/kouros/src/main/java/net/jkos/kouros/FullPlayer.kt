package net.jkos.kouros

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.media3.common.Player
import kotlinx.coroutines.launch
import net.jkos.app.alpha.kouros.BookInfo
import net.jkos.app.alpha.kouros.BookLayout
import net.jkos.app.alpha.kouros.PlayPolicy
import net.jkos.app.alpha.kouros.Rates
import net.jkos.app.alpha.kouros.formatTime
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Over { None, Queue, Devices, Sleep, Chapters }

/**
 * The player. The cover, out of focus, is the room; the cover itself is the subject. It settles
 * back when paused. Drag it sideways for the next song or the last, drag the page down to close.
 */
@Composable
fun FullPlayer(p: Playing, close: () -> Unit) {
    val act = LocalActions.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val f = p.face
    val book = f.book
    val tint = rememberTint(p.cover)
    var over by remember { mutableStateOf(Over.None) }
    val drop = remember { Animatable(0f) }

    Box(
        Modifier.fillMaxSize().offset { IntOffset(0, drop.value.roundToInt()) }
            .pointerInput(Unit) {
                val far = 120.dp.toPx()
                detectDragGestures(
                    onDrag = { change, d -> change.consume(); scope.launch { drop.snapTo((drop.value + d.y).coerceAtLeast(0f)) } },
                    onDragEnd = { if (drop.value > far) close() else scope.launch { drop.animateTo(0f, spring(0.8f, 500f)) } },
                    onDragCancel = { scope.launch { drop.animateTo(0f) } },
                )
            }
            .clip(RoundedCornerShape(topStart = with(density) { (drop.value / 6).toDp() }.coerceAtMost(28.dp), topEnd = with(density) { (drop.value / 6).toDp() }.coerceAtMost(28.dp))),
    ) {
        BlurredArt(p.cover, tint, Modifier.fillMaxSize())
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
            val art = min(maxWidth - 48.dp, maxHeight * 0.46f)
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconKey(Glyphs.Down, "Close the player", size = 30.dp, onClick = close)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Line(f.output?.let { "Playing on $it" } ?: if (book != null) "Audiobook" else f.album, Type.label.copy(color = if (f.output != null) LocalAccent.current else Ink.text.copy(alpha = 0.8f)), Modifier.padding(horizontal = 8.dp))
                    }
                    if (book != null) IconKey(Glyphs.Book, "Open this book") { act.go(Page.Book(book.bookId, f.title)) }
                    else IconKey(Glyphs.More, "More about ${f.title}") { f.asTrack()?.let { act.menu(it, null) } }
                }
                Spacer(Modifier.weight(0.7f))
                Subject(p, art, Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.weight(1f))
                if (book != null) BookPart(p, book, { over = it }) else SongPart(p)
                Spacer(Modifier.weight(0.45f))
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 6.dp, bottom = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    IconKey(Glyphs.Devices, "Choose where to listen", tint = if (f.output != null) LocalAccent.current else Ink.text.copy(alpha = 0.75f)) { over = Over.Devices }
                    if (book != null) {
                        Word(Rates.label(f.rate), color = Ink.text) { p.controls.rate() }
                        IconKey(Glyphs.Chapters, "Chapters", tint = Ink.text.copy(alpha = 0.75f), enabled = book.chapters.isNotEmpty()) { over = Over.Chapters }
                    } else {
                        IconKey(Glyphs.Radio, "Start a station from this song", tint = Ink.text.copy(alpha = 0.75f)) { f.trackId?.let { id -> scope.launch { act.say(p.controls.station(id)) } } }
                        IconKey(Glyphs.Queue, "Queue", tint = Ink.text.copy(alpha = 0.75f)) { over = Over.Queue }
                    }
                }
            }
        }
    }
    when (over) {
        Over.Queue -> QueueSheet { over = Over.None }
        Over.Devices -> DevicesSheet { over = Over.None }
        Over.Sleep -> SleepSheet(p) { over = Over.None }
        Over.Chapters -> if (book != null) ChaptersSheet(p, book) { over = Over.None }
        Over.None -> Unit
    }
}

/** The cover. A song's can be thrown aside for the next one or the one before. */
@Composable
private fun Subject(p: Playing, side: Dp, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val shift = remember { Animatable(0f) }
    val controls by rememberUpdatedState(p.controls)
    val face by rememberUpdatedState(p.face)
    val rest by animateFloatAsState(if (p.face.playing || p.face.buffering) 1f else 0.9f, spring(0.72f, 260f), label = "rest")
    val throwable = if (p.face.book != null) Modifier else Modifier.pointerInput(Unit) {
        val far = 90.dp.toPx()
        detectHorizontalDragGestures(
            onDragEnd = {
                val x = shift.value
                scope.launch {
                    if (abs(x) > far && (if (x < 0) face.hasNext else face.hasPrevious)) {
                        val out = size.width * 1.3f
                        shift.animateTo(if (x < 0) -out else out, spring(1f, 900f))
                        if (x < 0) controls.next() else controls.previous()
                        shift.snapTo(if (x < 0) out * 0.5f else -out * 0.5f)
                    }
                    shift.animateTo(0f, spring(0.82f, 420f))
                }
            },
            onDragCancel = { scope.launch { shift.animateTo(0f) } },
        ) { change, d -> change.consume(); scope.launch { shift.snapTo(shift.value + d) } }
    }
    Box(modifier.then(throwable).graphicsLayer { translationX = shift.value; rotationZ = shift.value / size.width * 3f; scaleX = rest; scaleY = rest }) {
        Art(p.cover, Modifier.shadow(36.dp, RoundedCornerShape(14.dp)).size(side), RoundedCornerShape(14.dp), large = true, book = p.face.book != null)
    }
}

@Composable
private fun SongPart(p: Playing) {
    val act = LocalActions.current
    val f = p.face
    val accent = LocalAccent.current
    Column(Modifier.padding(horizontal = 24.dp)) {
        Line(f.title, Type.title, Modifier.press(enabled = f.album.isNotEmpty() && f.albumArtist.isNotEmpty()) { act.go(Page.Album(f.album, f.albumArtist)) })
        Line(f.artist, Type.row.copy(color = Ink.text.copy(alpha = 0.76f)), Modifier.press(enabled = f.albumArtist.isNotEmpty()) { act.go(Page.Artist(f.albumArtist)) }.padding(top = 2.dp))
        Spacer(Modifier.height(20.dp))
        Scrub(p.position, f.durationMs) { p.controls.seek(it) }
        Trouble(p)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconKey(Glyphs.Shuffle, if (f.shuffle) "Shuffle is on" else "Shuffle", tint = if (f.shuffle) accent else Ink.text.copy(alpha = 0.7f), size = 26.dp, enabled = f.canShuffle) { p.controls.shuffle(!f.shuffle) }
            IconKey(Glyphs.Previous, "Previous", size = 40.dp) { p.controls.previous() }
            PlayKey(f.playing, 74.dp, Ink.text, busy = f.buffering) { p.controls.toggle() }
            IconKey(Glyphs.Next, "Next", size = 40.dp, enabled = f.hasNext) { p.controls.next() }
            IconKey(
                if (f.repeat == Player.REPEAT_MODE_ONE) Glyphs.RepeatOne else Glyphs.Repeat,
                when (f.repeat) { Player.REPEAT_MODE_ALL -> "Repeating the queue"; Player.REPEAT_MODE_ONE -> "Repeating this song"; else -> "Repeat" },
                tint = if (f.repeat != Player.REPEAT_MODE_OFF) accent else Ink.text.copy(alpha = 0.7f), size = 26.dp,
            ) { p.controls.repeat(PlayPolicy.nextRepeat(f.repeat)) }
        }
    }
}

/** A book is steered by its chapter: the bar is the chapter's, and the whole book is a line of text. */
@Composable
private fun BookPart(p: Playing, book: BookInfo, show: (Over) -> Unit) {
    val f = p.face
    val at = remember(book.bookId, book.chapters) { BookLayout(emptyList(), book.chapters) }.chapterAt(p.position)
    val chapter = book.chapters.getOrNull(at)
    val from = ((chapter?.startSec ?: 0.0) * 1000).toLong()
    val to = chapter?.let { (it.endSec * 1000).toLong() } ?: f.durationMs
    Column(Modifier.padding(horizontal = 24.dp)) {
        Line(f.title, Type.title, lines = 2)
        Line(chapter?.title ?: f.artist, Type.row.copy(color = Ink.text.copy(alpha = 0.76f)), Modifier.press(enabled = chapter != null) { show(Over.Chapters) }.padding(top = 2.dp))
        Spacer(Modifier.height(20.dp))
        Scrub(p.position - from, to - from) { p.controls.seek(from + it) }
        Trouble(p)
        Text("${spell(((f.durationMs - p.position) / f.rate.coerceAtLeast(0.1f)).toLong())} left in the book", Modifier.fillMaxWidth().padding(top = 2.dp), style = Type.mono.copy(color = Ink.text.copy(alpha = 0.6f)), textAlign = TextAlign.Center)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconKey(Glyphs.Previous, "Previous chapter", size = 28.dp, enabled = book.chapters.isNotEmpty()) { p.controls.chapter(false) }
            Turn30(false) { p.controls.skip(-30_000) }
            PlayKey(f.playing, 74.dp, Ink.text, busy = f.buffering) { p.controls.toggle() }
            Turn30(true) { p.controls.skip(30_000) }
            IconKey(Glyphs.Next, "Next chapter", size = 28.dp, enabled = book.chapters.isNotEmpty()) { p.controls.chapter(true) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) { Pill(Glyphs.Sleep, if (f.sleep.on) f.sleep.label else "Sleep timer", f.sleep.on) { show(Over.Sleep) } }
    }
}

@Composable
private fun Pill(glyph: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val color = if (on) LocalAccent.current else Ink.text.copy(alpha = 0.75f)
    Row(Modifier.padding(top = 6.dp).press(onClick = onClick).clip(CircleShape).background(Ink.text.copy(alpha = 0.1f)).padding(horizontal = 14.dp, vertical = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(glyph, null, Modifier.size(16.dp), tint = color)
        Text(label, style = Type.sub.copy(color = color))
    }
}

@Composable
private fun Turn30(forward: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).press(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Glyphs.Turn, if (forward) "Forward 30 seconds" else "Back 30 seconds", Modifier.size(42.dp).graphicsLayer { scaleX = if (forward) -1f else 1f }, tint = Ink.text)
        Text("30", Modifier.padding(top = 5.dp), style = Type.mono.copy(fontSize = Type.mono.fontSize * 0.86f, color = Ink.text))
    }
}

@Composable
private fun Trouble(p: Playing) {
    val e = p.face.error ?: return
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(e, Modifier.weight(1f), style = Type.sub.copy(color = Ink.bad))
        Word("Try again") { p.controls.retry() }
    }
}

/** Where the song is. The line thickens under the thumb, and the time under it is where you'd land. */
@Composable
private fun Scrub(position: Long, duration: Long, onSeek: (Long) -> Unit) {
    val length = duration.coerceAtLeast(1)
    var held by remember { mutableStateOf<Float?>(null) }
    val seek by rememberUpdatedState(onSeek)
    val span by rememberUpdatedState(length)
    val at = held ?: (position.toFloat() / length).coerceIn(0f, 1f)
    val thick by animateFloatAsState(if (held != null) 10f else 5f, label = "thick")
    Column {
        Box(
            Modifier.fillMaxWidth().height(36.dp)
                .semantics {
                    contentDescription = "Position"
                    progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f)
                    setProgress { seek((it * span).toLong()); true }
                }
                .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width * span).toLong()) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { held = (it.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { held?.let { h -> seek((h * span).toLong()) }; held = null },
                        onDragCancel = { held = null },
                    ) { change, d -> change.consume(); held = ((held ?: 0f) + d / size.width).coerceIn(0f, 1f) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(thick.dp).clip(CircleShape).background(Ink.text.copy(alpha = 0.2f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(at).clip(CircleShape).background(Ink.text))
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            val here = (at * length).toLong()
            Text(formatTime(here), style = Type.mono.copy(color = if (held != null) Ink.text else Ink.text.copy(alpha = 0.65f)))
            Text("-" + formatTime(length - here), style = Type.mono.copy(color = Ink.text.copy(alpha = 0.65f)))
        }
    }
}
