package net.jkos.launcher

import android.content.Intent
import android.net.Uri

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DrawerScreen(a: MainActivity) {
    val c = a.config
    val tiles = remember(AppRepo.apps, c.hidden) {
        AppRepo.apps.filter { it.key !in c.hidden }.map { Tile(it.key, it.label, it.pkg, it.work) }
    }
    DrawerView(
        tiles = tiles, iconStyle = c.icons, loading = AppRepo.apps.isEmpty(),
        focus = c.distracting,
        back = { a.screen = Screen.Home },
        open = { a.openFromApps(it) },
        hold = { a.appSheet(it, fromHome = false) },
        keyboard = c.searchKeyboard,
        store = { q -> a.intent(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(q)))) },
    )
}

/**
 * Every app, A to Z, with a search line and a letter rail. Enter opens the first match; pulling
 * down from the top puts the list away, the way swiping up brought it.
 */
@Composable
fun DrawerView(
    tiles: List<Tile>, iconStyle: String, loading: Boolean, focus: Set<String>,
    back: () -> Unit, open: (String) -> Unit, hold: (String) -> Unit, initialQuery: String = "",
    keyboard: Boolean = false, store: (String) -> Unit = {},
) {
    val ink = LocalInk.current
    var q by rememberSaveable { mutableStateOf(initialQuery) }
    val searching = q.isNotBlank()
    // Headings and apps in one list. Each heading appears once: a repeated key would crash it.
    val rows = remember(tiles, q) {
        if (searching) searchApps(tiles, q) { it.label }
        else tiles.groupBy { sectionOf(it.label) }.flatMap { (h, t) -> listOf<Any>(h) + t }
    }
    val heads = remember(rows) { rows.mapIndexedNotNull { i, r -> (r as? Char)?.let { it to i } } }
    val list = rememberLazyListState()
    val focuser = remember { FocusRequester() }
    val ime = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        // After the slide, so the keyboard doesn't fight it for frames.
        if (keyboard) { delay(SLIDE_MS.toLong()); focuser.requestFocus(); ime?.show() }
    }
    LaunchedEffect(q) { list.scrollToItem(0) }

    val pull = with(LocalDensity.current) { 90.dp.toPx() }
    val close by rememberUpdatedState(back)
    val pullDown = remember(list, pull) {
        object : NestedScrollConnection {
            var began = false; var fromTop = false; var dy = 0f
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && !began) {
                    began = true; dy = 0f; fromTop = !list.canScrollBackward
                    ime?.hide()
                }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) dy += available.y + consumed.y
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                val away = fromTop && dy > pull
                began = false
                if (away) close()
                return Velocity.Zero
            }
        }
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
        PageHeader("Apps", "Back", back) {
            Row(
                Modifier.fillMaxWidth().background(ink.card, PanelShape).border(2.dp, ink.ink.copy(alpha = 0.82f), PanelShape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (q.isEmpty()) T(if (loading) "Reading apps" else "Search ${tiles.size} apps", size = 15.sp, color = ink.muted, maxLines = 1)
                    BasicTextField(
                        q, { q = it }, Modifier.fillMaxWidth().focusRequester(focuser).semantics { contentDescription = "Search apps" }, singleLine = true,
                        textStyle = TextStyle(color = ink.ink, fontSize = 15.sp, fontFamily = Type.Mono),
                        cursorBrush = SolidColor(ink.accent),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (searching) (rows.firstOrNull() as? Tile)?.let { open(it.key) } }),
                    )
                }
                if (q.isNotEmpty()) T("✕", Modifier.tap(label = "Clear search") { q = "" }.padding(horizontal = 14.dp, vertical = 8.dp), size = 15.sp, color = ink.muted)
            }
        }
        if (searching && rows.isEmpty()) {
            T("No app called \"${q.trim()}\"", Modifier.padding(start = 24.dp, end = 24.dp, top = underHeader() + 8.dp), size = 16.sp, color = ink.muted)
            T("Search the Play Store ›", Modifier.padding(horizontal = 12.dp).tap { store(q.trim()) }.padding(12.dp), size = 16.sp, color = ink.accent)
            return@Column
        }
        Row(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight().nestedScroll(pullDown), list, contentPadding = PaddingValues(top = underHeader() - 10.dp, bottom = aboveFoot())) {
                items(rows, key = { if (it is Tile) it.key else "h$it" }, contentType = { it is Tile }) { row ->
                    if (row is Tile) AppRow(row, iconStyle, row.pkg in focus, { hold(row.key) }) { open(row.key) }
                    else Eyebrow(row.toString(), Modifier.padding(start = 24.dp, top = 14.dp, bottom = 2.dp).semantics { heading() }, color = ink.muted)
                }
            }
            if (heads.size > 4) Rail(heads.map { it.first }) { i -> ime?.hide(); scope.launch { list.scrollToItem(heads[i].second) } }
        }
    }
}

@Composable
private fun AppRow(t: Tile, iconStyle: String, paused: Boolean, hold: () -> Unit, open: () -> Unit) {
    val ink = LocalInk.current
    Row(
        Modifier.fillMaxWidth().tap(onLongClick = hold, onClick = open).padding(horizontal = 20.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(t, 28.dp, iconStyle)
        Spacer(Modifier.width(16.dp))
        T(t.label, Modifier.weight(1f), size = 17.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
        if (paused) { Eyebrow("focus", color = ink.accent); Spacer(Modifier.width(8.dp)) }
        if (t.work) Tape("work", color = ink.secondary)
    }
}

/** The letters down the right edge: touch or slide to jump. TalkBack has the headings instead. */
@Composable
private fun Rail(letters: List<Char>, jump: (Int) -> Unit) {
    val ink = LocalInk.current
    val haptics = LocalHapticFeedback.current
    val go by rememberUpdatedState(jump)
    var at by remember(letters) { mutableIntStateOf(-1) }
    Column(
        Modifier.width(36.dp).fillMaxHeight().padding(top = underHeader(), bottom = aboveFoot() - 16.dp).clearAndSetSemantics {}
            .pointerInput(letters) {
                awaitEachGesture {
                    fun pick(y: Float) {
                        val i = (y / size.height * letters.size).toInt().coerceIn(letters.indices)
                        if (i != at) { at = i; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); go(i) }
                    }
                    val d = awaitFirstDown()
                    d.consume(); pick(d.position.y)
                    drag(d.id) { it.consume(); pick(it.position.y) }
                    at = -1
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        letters.forEachIndexed { i, l ->
            Box(Modifier.weight(1f).fillMaxWidth().then(if (i == at) Modifier.background(ink.ink, PanelShape) else Modifier), contentAlignment = Alignment.Center) {
                // Sized in dp: the rail has one screen's height whatever the text size is.
                T(l.toString(), size = with(LocalDensity.current) { 11.dp.toSp() }, color = if (i == at) ink.onInk else ink.muted,
                    family = Type.Mono, weight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}
