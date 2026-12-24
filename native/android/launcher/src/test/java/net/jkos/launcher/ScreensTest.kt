package net.jkos.launcher

import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.updateTransition
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.github.takahirom.roborazzi.captureRoboImage as captureNode
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.Shadows
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.github.takahirom.roborazzi.captureRoboImage
import net.jkos.launcher.plex.PlexItem
import net.jkos.launcher.tonearm.Disc
import net.jkos.launcher.tonearm.Fav
import net.jkos.launcher.tonearm.Shelf
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import net.jkos.launcher.jkos.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as RConfig
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Renders of the launcher's screens, drawn by the real Compose code on Robolectric with sample
 * data, so they can be looked at before the app is on a phone. Not a gate: run with
 *   pnpm android:build -- :launcher:testDebugUnitTest -Pjkos.screens
 * and the PNGs land in native/android/launcher/build/screens/.
 */
// The Pixel 11 Pro, the phone this is built for: 1280 × 2856 at 480 dpi.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RConfig(sdk = [36], qualifiers = "w427dp-h952dp-xxhdpi")
class ScreensTest {
    private val dir = System.getProperty("jkos.screensDir") ?: "build/screens"
    private fun out(name: String) = File(dir, "$name.png").path

    private val zone = ZoneId.of("America/Chicago")
    private val today = LocalDate.now(zone)
    private fun at(h: Int, m: Int) = today.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val now = at(14, 58)

    private val pinned = listOf(
        Tile("m", "Messages", "com.google.android.apps.messaging"),
        Tile("p", "Phone", "com.google.android.dialer"),
        Tile("y", "YouTube", "com.google.android.youtube"),
        Tile("x", "Plexamp", "tv.plex.labs.plexamp"),
        Tile("w", "WhatsApp", "com.whatsapp"),
        Tile("c", "Claude", "com.anthropic.claude"),
        Tile("k", "Camera", "com.android.camera"),
        Tile("f", "Firefox", "org.mozilla.firefox"),
    )

    private val weather = Weather(48.0, 3, listOf(
        Day(today.toString(), 3, 48, 31), Day(today.plusDays(1).toString(), 3, 45, 30), Day(today.plusDays(2).toString(), 53, 55, 41),
    ), now, "auto", hours = List(72) { i ->
        val h = i % 24; val wet = maxOf(0, 70 - 18 * kotlin.math.abs(h - 19))
        Hour(at(0, 0) + i * 3_600_000L, 41 + (8 * kotlin.math.cos((h - 14) / 24.0 * 2 * Math.PI)).toInt(), if (wet > 50) 61 else if (wet > 20) 51 else 3, wet)
    })

    private fun story(id: String, title: String, about: String, source: String, n: Int, min: Int) = Story(id, title, about, "https://example.com/$id", source, now - min * 60_000L, n, true)
    private val paper = listOf(
        story("a", "Harbor bridge closes for six weeks after inspectors find cracks in its steel", "The city shut the harbor bridge on Monday after a yearly inspection found 14 cracks in the main span. Ferries will run every ten minutes while engineers replace the damaged beams, and trucks must take the ring road.", "AP News", 26, 9),
        story("b", "Central bank holds rates steady and hints at a cut in the spring", "Policymakers left the rate unchanged for a third meeting, citing slower price rises and a cooling job market.", "Reuters", 14, 21),
        story("c", "Two-day storm leaves thousands without power along the coast", "Crews from four states are repairing lines, and most homes should have power again by Friday.", "BBC", 11, 48),
        story("d", "New telescope returns its first pictures of a nearby planet", "", "NPR", 5, 130),
        story("e", "Museum returns forty bronzes to the town they were taken from", "The pieces go on show there in March.", "The Guardian", 4, 200),
    )

    private fun model(config: Config = Config(pinned = pinned.map { it.key }), dnd: Boolean = false) = HomeModel(
        config = config, now = now, zone = zone,
        events = listOf(
            Event("Design review", at(15, 30), at(16, 0), false, 0),
            Event("Dinner with Sam", at(19, 0), at(20, 30), false, 0),
        ),
        board = listOf(
            BoardItem(1, "Ship launcher alpha", "task", "14:30", "15:15", false),
            BoardItem(2, "Gym: push day", "task", "17:30", null, true),
            BoardItem(3, "Call the NAS vendor", "task", null, null, false),
        ),
        boardLinked = true, weather = weather, steps = 6412, calories = 976,
        battery = 82, charging = false, alarm = at(7, 0) + 86_400_000, dnd = dnd,
        breakMs = 107 * 60_000L, pinned = pinned, calendarDenied = false, headline = paper[0], stories = paper,
    )

    private object NoActions : HomeActions {
        override fun open(key: String) {}
        override fun hold(key: String) {}
        override fun drawer() {}
        override fun settings() {}
        override fun shade() {}
        override fun toggle(item: BoardItem) {}
        override fun calendarAt(ms: Long) {}
        override fun clock() {}
        override fun grantCalendar() {}
        override fun grantHealth() {}
    }

    @Composable
    private fun Face(face: String, scheme: String = "jkos", texture: Int = 1, dark: Boolean = false, type: String = "mono", fx: Boolean = false, glass: Boolean = true, body: @Composable () -> Unit) {
        val ink = Looks.ink(if (face == "jkos") Looks.face(false, dark) else face, scheme, JkLook(dark, "#ffb000", "#4ecdc4"))
        CompositionLocalProvider(LocalInk provides ink, LocalVoice provides Voice.of(type), LocalFx provides fx) {
            Box(Modifier.fillMaxSize().glass(ink, glass).einkPanel(ink, texture)) { body() }
        }
    }

    private fun home(name: String, face: String, scheme: String = "jkos", config: Config = Config(pinned = pinned.map { it.key }), dnd: Boolean = false, dark: Boolean = false) =
        config.copy(styling = if (face == "moss" || face == "oled") "deck" else "journal").worn().let { c ->
            captureRoboImage(out(name)) { Face(face, scheme, c.texture, dark, c.type, c.fx, c.glass) { HomeView(model(c, dnd), NoActions) } }
        }

    // Headers with something scrolled under them.
    private fun edge(name: String, page: Boolean, dark: Boolean, deck: Boolean = false) {
        rule.setContent {
            Face(Looks.face(deck, dark), texture = if (deck) 0 else 1) {
                if (page) SettingsView("look", Config(pinned = pinned.map { it.key }), status, NoHost)
                else { fakeIcons(LocalInk.current); DrawerView(drawerTiles, "glyph", false, emptySet(), {}, {}, {}) }
            }
        }
        rule.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.62f, durationMillis = 600) }
        rule.onRoot().captureNode(out(name))
    }
    @Test fun edgeJournal() = edge("31-edge-journal", true, false)
    @Test fun edgeJournalApps() = edge("32-edge-journal-apps", false, false)
    @Test fun edgeJournalDark() = edge("33-edge-journal-dark", true, true)
    @Test fun edgeDeck() = edge("34-edge-deck", true, false, deck = true)
    @Test fun edgeDeckDark() = edge("35-edge-deck-dark", true, true, deck = true)
    @Test fun edgeDeckApps() = edge("36-edge-deck-dark-apps", false, true, deck = true)

    // Home at its limits: large text, a turned phone, a small phone.
    @Test @RConfig(qualifiers = "w427dp-h952dp-xxhdpi", fontScale = 1.5f)
    fun homeLargeText() = home("26-home-large-text", "jkos")
    @Test @RConfig(qualifiers = "w952dp-h427dp-land-xxhdpi")
    fun homeWide() = home("27-home-landscape", "jkos", dark = true)
    @Test @RConfig(qualifiers = "w360dp-h640dp-xxhdpi")
    fun homeSmall() = home("28-home-small-phone", "jkos")
    @Test fun homeKraft() = home("01-home-kraft", "jkos")
    @Test fun homeTube() = home("02-home-tube", "jkos", dark = true)
    @Test fun homeMoss() = home("04-home-moss", "moss")
    @Test fun homeOled() = home("05-home-oled", "oled")
    // jkOS's own text styles (Settings → Type → jkOS).
    private val jkType = Config(pinned = pinned.map { it.key }, type = "jkos")
    @Test fun homeKraftJkType() = home("11-home-kraft-jkos-type", "jkos", config = jkType)
    @Test fun homeTubeJkType() = home("12-home-tube-jkos-type", "jkos", config = jkType, dark = true)
    @Test fun drawerJkType() = captureRoboImage(out("13-drawer-jkos-type")) {
        Face("jkos", type = "jkos") { fakeIcons(LocalInk.current); DrawerView(drawerTiles, "glyph", false, setOf("com.google.android.youtube"), {}, {}, {}) }
    }
    @Test @RConfig(qualifiers = "w427dp-h1900dp-xxhdpi")
    fun settingsJkType() = captureRoboImage(out("14-settings-jkos-type")) {
        Face("jkos", type = "jkos") { SettingsView("main", jkType, status, NoHost) }
    }
    @Test fun pauseJkType() = captureRoboImage(out("15-focus-pause-jkos-type")) {
        Face("jkos", type = "jkos") { PauseView("YouTube", 3, 7, {}, {}) }
    }

    // jkOS's text effects (Settings → Text effects → jkOS), with jkOS type.
    private val jkFx = Config(pinned = pinned.map { it.key }, type = "jkos", fx = true)
    @Test fun homeKraftFx() = home("16-home-kraft-jkos-effects", "jkos", config = jkFx)
    @Test fun homeTubeFx() = home("17-home-tube-jkos-effects", "jkos", config = jkFx, dark = true)
    @Test fun pagerTubeFx() = home("18-pager-tube-jkos-effects", "jkos", config = jkFx, dnd = true, dark = true)
    @Test fun drawerFx() = captureRoboImage(out("19-drawer-jkos-effects")) {
        Face("jkos", type = "jkos", fx = true) { fakeIcons(LocalInk.current); DrawerView(drawerTiles, "glyph", false, setOf("com.google.android.youtube"), {}, {}, {}) }
    }
    @Test fun drawerTubeFx() = captureRoboImage(out("20-drawer-tube-jkos-effects")) {
        Face("jkos", type = "jkos", fx = true, dark = true) { fakeIcons(LocalInk.current); DrawerView(drawerTiles, "glyph", false, emptySet(), {}, {}, {}) }
    }
    @Test fun pauseFx() = captureRoboImage(out("21-focus-pause-tube-jkos-effects")) {
        Face("jkos", type = "jkos", fx = true, dark = true) { PauseView("YouTube", 3, 7, {}, {}) }
    }

    // ── Transitions, frame by frame (stitched into GIFs by the caller) ──────────
    @Composable
    private fun ScreenFor(s: Screen) {
        when (s) {
            Screen.Home -> HomeView(model(Config(pinned = pinned.map { it.key }, type = "jkos", fx = true)), NoActions)
            Screen.Drawer -> { fakeIcons(LocalInk.current); DrawerView(drawerTiles, "glyph", false, emptySet(), {}, {}, {}) }
            is Screen.Settings -> if (s.page == "main") SettingsView("main", Config(pinned = pinned.map { it.key }, type = "jkos", fx = true), status, NoHost)
                else SettingsView(s.page, Config(pinned = pinned.map { it.key }, type = "jkos", fx = true), status, NoHost)
            is Screen.Pause -> PauseView(s.label, s.opens, 7, {}, {})
            is Screen.Code -> CodeView(s.label, s.lock, {}, {})
            Screen.AddFavorite -> AddView("", {}, adding, object : AddActions {})
        }
    }

    // The compose rule hosts a bare ComponentActivity; register it with Robolectric here rather
    // than pull in ui-test-manifest, which would add an activity to the shipped debug manifest.
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<android.app.Application>()
            Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(rule)

    /** Real clock, frame by frame: flip the screen, then step [ms] at a time and capture. */
    private fun frames(name: String, from: Screen, to: Screen, style: String, n: Int = 10) {
        var screen by mutableStateOf(from)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Face("jkos", type = "jkos", fx = true) {
                ScreenHost(updateTransition(screen, label = "screen"), style, LocalInk.current, 1) { ScreenFor(it) }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        screen = to
        val total = if (style == "eink") EINK_MS else SLIDE_MS
        for (i in 0..n) {
            rule.mainClock.advanceTimeByFrame()
            rule.onRoot().captureNode(out("motion/$name/%02d".format(i)))
            rule.mainClock.advanceTimeBy((total / n).toLong())
        }
    }

    @Test fun motionDrawer() = frames("home-to-apps", Screen.Home, Screen.Drawer, "slide")
    @Test fun motionSettings() = frames("home-to-settings", Screen.Home, Screen.Settings(), "slide")
    @Test fun motionSettingsPage() = frames("settings-to-page", Screen.Settings(), Screen.Settings("pinned"), "slide")
    @Test fun motionPause() = frames("home-to-pause", Screen.Home, Screen.Pause("y", "YouTube", 3), "slide")
    @Test fun motionEink() = frames("home-to-apps-eink", Screen.Home, Screen.Drawer, "eink")

    @Test fun pager() = home("06-pager", "jkos", dnd = true)

    private val drawerTiles = (pinned + listOf(
        Tile("b", "Chrome", "com.android.chrome"),
        Tile("cal", "Calendar", "com.google.android.calendar"),
        Tile("clk", "Clock", "com.google.android.deskclock"),
        Tile("gm", "Gmail", "com.google.android.gm"),
        Tile("ks", "KourOS", "net.jkos.kouros"),
        Tile("jk", "jkOS Alpha", "net.jkos.app.alpha"),
        Tile("bk", "Bank", "com.example.bank"),
        Tile("ta", "Tonearm", "net.jkos.launcher"), Tile("ne", "News", "net.jkos.launcher"),
        Tile("st", "Steam", "com.valvesoftware.android.steam.community"),
        Tile("ms", "Maps", "com.google.android.apps.maps"),
        Tile("sl", "Slack", "com.Slack", work = true),
        Tile("ph", "Photos", "com.google.android.apps.photos"),
        Tile("se", "Settings", "com.android.settings"),
    )).sortedBy { it.label.lowercase() }

    /** A couple of apps with no glyph, so the dithered fallback shows. */
    private fun fakeIcons(ink: Ink) {
        fun d(c1: Int, c2: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply { cornerRadius = 6f }
        AppRepo.icons["jk"] = Dither.render(d(0xFF1C1408.toInt(), 0xFFFFB000.toInt()), ink, color = false)
        AppRepo.icons["bk"] = Dither.render(d(0xFF0B5FFF.toInt(), 0xFF7FD0FF.toInt()), ink, color = true)
        AppRepo.icons["st"] = Dither.render(d(0xFF171A21.toInt(), 0xFF66C0F4.toInt()), ink, color = false)
    }

    @Test fun drawer() = captureRoboImage(out("07-drawer")) {
        Face("jkos") {
            fakeIcons(LocalInk.current)
            DrawerView(drawerTiles, "glyph", false, setOf("com.google.android.youtube"), {}, {}, {})
        }
    }

    // The four looks' Apps and Look pages, with two apps' own icons traced.
    private fun looks(name: String, deck: Boolean, dark: Boolean, body: @Composable (Config) -> Unit) {
        val c = Config(pinned = pinned.map { it.key }, styling = if (deck) "deck" else "journal", color = if (dark) "dark" else "light", type = "jkos", fx = true)
        val w = c.worn()
        captureRoboImage(out(name)) { Face(Looks.face(deck, dark), texture = w.texture, dark = dark, type = w.type, fx = w.fx, glass = w.glass) { body(c) } }
    }
    private fun apps(name: String, deck: Boolean, dark: Boolean) = looks(name, deck, dark) {
        fun logo(plate: Int, mark: Int) = android.graphics.drawable.LayerDrawable(arrayOf(
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(plate) },
            android.graphics.drawable.InsetDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(mark) }, 0.28f)))
        AppRepo.icons["bk"] = smallIcon(logo(0xFFFFFFFF.toInt(), 0xFF4285F4.toInt()))
        AppRepo.icons["st"] = smallIcon(logo(0xFF1A73E8.toInt(), 0xFFFFFFFF.toInt()))
        AppRepo.icons["jk"] = smallIcon(logo(0xFF1C1408.toInt(), 0xFFFFB000.toInt()))
        DrawerView(drawerTiles, "glyph", false, emptySet(), {}, {}, {})
    }
    @Test fun appsJournalLight() = apps("40-apps-journal-light", false, false)
    @Test fun appsJournalDark() = apps("41-apps-journal-dark", false, true)
    @Test fun appsDeckLight() = apps("42-apps-deck-light", true, false)
    @Test fun appsDeckDark() = apps("43-apps-deck-dark", true, true)
    @Test @RConfig(qualifiers = "w427dp-h1500dp-xxhdpi")
    fun lookJournal() = looks("44-look-journal", false, false) { SettingsView("look", it, status, NoHost) }
    @Test @RConfig(qualifiers = "w427dp-h1500dp-xxhdpi")
    fun lookDeck() = looks("45-look-deck", true, true) { SettingsView("look", it, status, NoHost) }

    @Test fun drawerColour() = captureRoboImage(out("08-drawer-colour-dither")) {
        Face("kraft", "gold-mint") {
            val ink = LocalInk.current
            fun d(c1: Int, c2: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply { cornerRadius = 6f }
            val colours = listOf(0xFFE53935 to 0xFFFFB300, 0xFF1E88E5 to 0xFF00ACC1, 0xFF43A047 to 0xFFC0CA33, 0xFF8E24AA to 0xFFEC407A)
            drawerTiles.forEachIndexed { i, t ->
                val (a, b) = colours[i % colours.size]
                AppRepo.icons[t.key] = Dither.render(d(a.toInt(), b.toInt()), ink, color = true)
            }
            DrawerView(drawerTiles, "color", false, emptySet(), {}, {}, {})
        }
    }

    private val status = SettingsStatus(true, true, "granted", "Jag", "staging", null, drawerTiles, "0.2.0-alpha-staging")

    private object NoHost : SettingsHost {
        override fun update(f: (net.jkos.launcher.Config) -> net.jkos.launcher.Config) {}
        override fun go(page: String) {}
        override fun action(id: String) {}
        override suspend fun searchPlaces(q: String) = emptyList<String>()
    }

    @Test @RConfig(qualifiers = "w427dp-h1900dp-xxhdpi")
    fun settings() = captureRoboImage(out("09-settings")) {
        Face("jkos") { SettingsView("main", Config(pinned = pinned.map { it.key }, distracting = setOf("com.google.android.youtube")), status, NoHost) }
    }

    @Test fun pause() = captureRoboImage(out("10-focus-pause")) {
        Face("jkos") { PauseView("YouTube", 3, 7, {}, {}) }
    }

    // The Apps list's keypad, and what settings the launcher's blocks and Claude's brief.
    private val lock = newLock(kotlin.random.Random(3))
    @Test fun code() = captureRoboImage(out("22-code")) { Face("jkos") { CodeView("YouTube", lock, {}, {}) } }
    @Test @RConfig(qualifiers = "w891dp-h411dp-xxhdpi")
    fun codeWide() = captureRoboImage(out("23-code-landscape")) { Face("tube", type = "jkos", fx = true) { CodeView("YouTube", lock, {}, {}) } }
    @Test @RConfig(qualifiers = "w427dp-h1500dp-xxhdpi")
    fun claude() = captureRoboImage(out("24-design-with-claude")) { Face("jkos") { SettingsView("claude", Config(), status, NoHost) } }
    @Test fun blocks() = captureRoboImage(out("25-blocks")) { Face("jkos") { SettingsView("blocks", Config(), status, NoHost) } }

    // ── Tonearm: the record on Home, and its own screen, in the four looks ──────
    private fun cover(): androidx.compose.ui.graphics.ImageBitmap {
        val b = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b); val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFFE8B04A.toInt())
        p.color = 0xFFD9542B.toInt(); c.drawCircle(128f, 150f, 78f, p)
        p.color = 0xFF1F3B57.toInt(); c.drawRect(0f, 168f, 256f, 256f, p)
        p.color = 0xFFF4E6C8.toInt(); c.drawRect(0f, 160f, 256f, 168f, p)
        return b.asImageBitmap()
    }
    private val song = net.jkos.launcher.tonearm.Playing("Harvest Moon", "Neil Young", "Plexamp", "tv.plex.labs.plexamp", true, null)
    private fun music(name: String, deck: Boolean, dark: Boolean, f: (HomeModel) -> HomeModel = { it }) = looks(name, deck, dark) {
        HomeView(f(model(it).copy(playing = song.copy(art = cover()), shelf = Shelf(discs))), NoActions)
    }
    @Test fun musicJournalLight() = music("50-music-journal-light", false, false)
    @Test fun musicJournalDark() = music("51-music-journal-dark", false, true)
    @Test fun musicDeckLight() = music("52-music-deck-light", true, false)
    @Test fun musicDeckDark() = music("53-music-deck-dark", true, true)
    @Test fun musicPaused() = music("54-music-paused", false, false) { it.copy(playing = it.playing!!.copy(playing = false, art = null)) }
    @Test fun musicNone() = music("55-music-none", true, true) { it.copy(playing = null) }
    @Test fun musicPausedDeck() = music("59-music-paused-deck", true, true) { it.copy(playing = it.playing!!.copy(playing = false)) }

    // Favorites: the crate, the page that fills it, and a finger halfway between two records.
    private fun sleeve(a: Long, b: Long, n: Int): androidx.compose.ui.graphics.ImageBitmap {
        val m = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(m); val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        c.drawColor(a.toInt()); p.color = b.toInt()
        when (n) { 0 -> c.drawCircle(160f, 100f, 50f, p); 1 -> c.drawRect(60f, 0f, 110f, 256f, p); else -> { p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 16f; for (i in 1..4) c.drawCircle(128f, 230f, i * 45f, p) } }
        return m.asImageBitmap()
    }
    private val discs by lazy { listOf(
        Disc(Fav.book, null), Disc(Fav("playlist", "Sunday soul", "", "1", "s"), sleeve(0xFF2D6B66, 0xFFF08A45, 0)), Disc(Fav("album", "Slow water", "Slow Tide", "2", "s"), sleeve(0xFF24427A, 0xFFA8CCF0, 2)),
        Disc(Fav("album", "Field days", "Moonfield", "3", "s"), sleeve(0xFF5E8A4E, 0xFFD8A93C, 1)), Disc(Fav("artist", "The Moons", "", "4", "s"), sleeve(0xFFC9546B, 0xFFF4D9B8, 0))) }
    private val adding by lazy { AddModel(
        recent = listOf("Harvest Moon", "Slow water", "Two circles", "Field days").mapIndexed { i, t -> PlexItem("r$i", "album", t, "Someone", "t$i") },
        playlists = listOf("Sunday soul", "Night drive", "Kitchen", "Long walks").mapIndexed { i, t -> PlexItem("p$i", "playlist", t, "", "t${i + 1}", count = 20 + i * 9) },
        has = { it.key in setOf("r1", "p0", "p1", "f2") }, book = true, hasBook = true, bookTitle = "The Long Way", cover = { t -> t?.last()?.digitToInt()?.let { if (it == 0) cover() else discs[(it - 1) % 4 + 1].art } }) }
    private fun crate(name: String, deck: Boolean, dark: Boolean, edit: Boolean = false, some: List<Disc>? = null) = looks(name, deck, dark) {
        HomeView(model(it).copy(playing = song.copy(art = cover())), NoActions)
        CrateView(some ?: discs, Offer("album", "Harvest Moon", cover()), object : CrateActions {}, edit)
    }
    @Test fun crateJournalLight() = crate("70-crate-journal-light", false, false)
    @Test fun crateJournalDark() = crate("71-crate-journal-dark", false, true)
    @Test fun crateDeckLight() = crate("72-crate-deck-light", true, false)
    @Test fun crateDeckDark() = crate("73-crate-deck-dark", true, true)
    @Test fun crateEdit() = crate("74-crate-edit", false, false, edit = true)
    @Test fun crateNew() = crate("75-crate-new", true, true, some = emptyList())
    private fun add(name: String, deck: Boolean, dark: Boolean, q: String = "", f: (AddModel) -> AddModel = { it }) = looks(name, deck, dark) { AddView(q, {}, f(adding), object : AddActions {}) }
    private val moons = listOf(PlexItem("f0", "album", "Harvest Moon", "Neil Young", "t0"), PlexItem("f1", "playlist", "Moonlit", "", "t1", count = 42), PlexItem("f2", "album", "Moon water", "Slow Tide", "t2"), PlexItem("f3", "artist", "The Moons", "", "t4"))
    @Test fun addJournalLight() = add("76-add-journal-light", false, false)
    @Test fun addDeckDark() = add("77-add-deck-dark", true, true)
    @Test fun addSearch() = add("78-add-search-journal-dark", false, true, "moon") { it.copy(found = moons) }
    @Test fun addSearchDeck() = add("79-add-search-deck-light", true, false, "moon") { it.copy(found = moons) }
    @Test fun addSignIn() = add("80-add-sign-in", false, false) { AddModel(signedIn = false, book = true) }
    @Test fun swiping() {
        var started: Fav? = null
        val c = Config(pinned = pinned.map { it.key }, styling = "journal", color = "light", type = "jkos", fx = true).worn()
        rule.setContent { Face(Looks.face(false, false), texture = c.texture, type = c.type, fx = c.fx, glass = c.glass) {
            HomeView(model(c).copy(playing = song.copy(art = cover()), shelf = Shelf(discs)), object : HomeActions by NoActions { override fun start(f: Fav) { started = f }; override fun drawer() = error("the swipe reached Home") })
        } }
        val disc = rule.onNodeWithContentDescription("Harvest Moon, Neil Young")
        disc.performTouchInput { down(center); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, -6.dp.toPx())) } }
        rule.waitForIdle()
        rule.onRoot().captureNode(out("81-swiping"))
        disc.performTouchInput { repeat(3) { moveBy(androidx.compose.ui.geometry.Offset(0f, -6.dp.toPx())) } }
        // The first swipe up goes to the first favorite; it starts once it is left alone.
        rule.onNodeWithContentDescription("Current book, Audiobook").performTouchInput { up() }
        org.junit.Assert.assertNull(started)
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
        org.junit.Assert.assertEquals(Fav.book, started)
        // A short one is enough, and down goes the other way round.
        disc.performTouchInput { down(center); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, 5.dp.toPx()), 25) }; up() }
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
        org.junit.Assert.assertEquals("The Moons", started?.title)
    }
    // The weather line: a swipe is a day, a hold opens the hours, and neither reaches Home.
    private fun line(face: String, deck: Boolean, events: Int = 0, body: () -> Unit) {
        val c = Config(pinned = pinned.map { it.key }.take(4), styling = if (deck) "deck" else "journal").worn()
        val more = List(events) { BoardItem(10L + it, "Something else ${it + 1}", "task", null, null, false) }
        rule.setContent { Face(face, texture = c.texture, type = c.type, fx = c.fx, glass = c.glass) {
            HomeView(model(c).let { it.copy(board = it.board + more, pinned = pinned.take(4)) }, object : HomeActions by NoActions {
                override fun drawer() = error("the swipe reached Home"); override fun shade() = error("the swipe reached Home")
                override fun holdPaper() = error("the hold reached Home")
            })
        } }
        body()
    }
    private fun day(says: String) = rule.onNodeWithContentDescription(says)
    private val nowDay = "Today: Cloudy, 31° to 48°"
    private fun swipeDays(name: String, face: String, deck: Boolean) = line(face, deck) {
        val next = today.plusDays(1).dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US)
        rule.onRoot().captureNode(out("$name-rest"))
        day(nowDay).performTouchInput { down(center); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, -4.dp.toPx())) } }
        rule.waitForIdle()
        rule.onRoot().captureNode(out("$name-swiping"))
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle()
        day("$next: Cloudy, 30° to 45°").performTouchInput { down(center); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(0f, 8.dp.toPx())) }; up() }
        rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle()
        // Down again at the first day goes nowhere.
        day(nowDay).performTouchInput { down(center); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(0f, 8.dp.toPx())) }; up() }
        rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle()
        day(nowDay).assertExists()
    }
    // One finger, never lifted: through the days to the last, against the end, and back to today.
    @Test fun weatherSwipeThereAndBack() = line("jkos", false) {
        fun name(d: Long) = today.plusDays(d).dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US)
        fun move(dy: Int, times: Int) = repeat(times) { rule.onRoot().performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, dy.dp.toPx())) }; rule.waitForIdle() }
        val at = day(nowDay).fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(at) }
        move(-8, 7); day("${name(1)}: Cloudy, 30° to 45°").assertExists()
        move(-8, 6); day("${name(2)}: Drizzle, 41° to 55°").assertExists()
        move(-8, 15); day("${name(2)}: Drizzle, 41° to 55°").assertExists()
        // However far past the end, the way back begins at once.
        move(8, 5); day("${name(1)}: Cloudy, 30° to 45°").assertExists()
        move(8, 6); day(nowDay).assertExists()
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle(); day(nowDay).assertExists()
    }
    private fun holdDay(name: String, face: String, deck: Boolean, share: Float, events: Int = 0) = line(face, deck, events) {
        day(nowDay).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(700); rule.waitForIdle()
        rule.onRoot().performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(width * share, height * 0.8f)) }
        rule.mainClock.advanceTimeBy(700); rule.waitForIdle()
        rule.onRoot().captureNode(out(name))
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(700); rule.waitForIdle()
        day(nowDay).assertExists()
    }
    @Test fun weatherSwipe() = swipeDays("98-weather-journal", "jkos", false)
    @Test fun weatherSwipeDeck() = swipeDays("99-weather-deck-dark", "oled", true)
    @Test fun weatherHold() = holdDay("100-weather-hold-journal", "jkos", false, 0.49f)
    @Test fun weatherHoldDeck() = holdDay("101-weather-hold-deck-dark", "oled", true, 0.49f)
    @Test fun weatherHoldLong() = holdDay("102-weather-hold-long-list", "night", false, 0.49f, events = 12)
    @Test fun weatherHoldNow() = holdDay("103-weather-hold-moss", "moss", true, 0.02f)
    @Test @RConfig(qualifiers = "w427dp-h952dp-xxhdpi", fontScale = 1.5f)
    fun weatherHoldLarge() = holdDay("104-weather-hold-large-text", "jkos", false, 0.7f)

    // A hold on the headline lets the top stories down; the finger goes on through them and each unfolds. It stays to be read, and closes on request.
    private fun holdNews(name: String, face: String, deck: Boolean, dark: Boolean = false) {
        val c = Config(pinned = pinned.map { it.key }, styling = if (deck) "deck" else "journal").worn()
        val more = listOf("City council votes to widen the river path", "Rail strike called off after late talks", "Farmers report the best apple crop in ten years", "Chess title goes to a seventeen-year-old", "Library opens its doors all night for exams")
            .mapIndexed { i, t -> story("m$i", t, "What it is about, in a sentence or two for number $i.", "NPR", 3, 240 + i) }
        val all = paper + more
        val did = mutableListOf<String>(); var visit by mutableStateOf(0)
        rule.setContent { Face(face, dark = dark, texture = c.texture, type = if (deck) c.type else "jkos", fx = c.fx, glass = c.glass) {
            HomeView(model(c).copy(playing = song.copy(art = cover()), stories = all, visit = visit), object : HomeActions by NoActions {
                override fun article(url: String) { did += url.substringAfterLast('/') }
                override fun news() { did += "News" }
                override fun shade() { did += "shade" }
                override fun drawer() { did += "Apps" }
                override fun holdPaper() { did += "paper" }
            })
        } }
        val line = rule.onNodeWithContentDescription("${paper[0].source}: ${paper[0].title}. Opens the top stories")
        fun wait(ms: Long = 700) = repeat(2) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
        fun row(s: Story) = rule.onNodeWithContentDescription("${s.title}. ${s.source}", substring = true)
        fun unfolded() = rule.onAllNodes(androidx.compose.ui.test.isSelected()).fetchSemanticsNodes().map { n -> n.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single().let { d -> all.single { d.startsWith(it.title + ". ") }.id } }
        fun root(f: androidx.compose.ui.test.TouchInjectionScope.() -> Unit) { rule.onRoot().performTouchInput(f) }
        val peekLine = line.fetchSemanticsNode().boundsInRoot.center.y
        fun tap() { line.performTouchInput { down(center); up() }; wait() }
        fun hold() { line.performTouchInput { down(center) }; wait() }
        fun off(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x, y)
        rule.mainClock.autoAdvance = false
        hold()
        org.junit.Assert.assertEquals("its own story first", listOf("a"), unfolded())
        // Down the list in one go: every one that is there unfolds in turn, and always under the finger.
        val seen = LinkedHashSet<String>()
        val d = rule.density.density
        for (y in 110..900 step 10) {
            root { moveTo(off(width * 0.7f, y * d)) }; wait(300)
            val id = unfolded().single(); seen += id
            val b = row(all.first { it.id == id }).fetchSemanticsNode().boundsInRoot
            val last = rule.onAllNodes(androidx.compose.ui.test.isSelectable()).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
            if (y * d > b.top && y * d < last) org.junit.Assert.assertTrue("$id under the finger at $y", y * d <= b.bottom) else org.junit.Assert.assertTrue("$id at $y", id == "a" || y * d >= last)
        }
        if (rule.density.fontScale == 1f) org.junit.Assert.assertEquals(all.map { it.id }, seen.toList()) else org.junit.Assert.assertEquals(all.map { it.id }.take(seen.size), seen.toList())
        root { moveTo(off(width * 0.7f, 260 * d)) }; wait()
        val on = unfolded().single()
        // On its way to the next: the light is between the two.
        if (rule.density.fontScale == 1f) { root { moveTo(off(width * 0.7f, 380 * d)) }; repeat(8) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }; rule.onRoot().captureNode(out("$name-moving")); root { moveTo(off(width * 0.7f, 260 * d)) }; wait() }
        root { up() }; wait()
        rule.onRoot().captureNode(out(name))
        org.junit.Assert.assertEquals("it stays to be read", listOf(on), unfolded()); org.junit.Assert.assertEquals(emptyList<String>(), did)
        // A new touch scrolls: what is under the finger stays there.
        fun nth(id: String) = all.indexOfFirst { it.id == id }
        fun high(s: Story) = row(s).fetchSemanticsNode().boundsInRoot.top
        val from = nth(on)
        root { down(off(width * 0.5f, 600 * d)); repeat(3) { moveBy(off(0f, -10 * d)) } }; wait(300)
        val y0 = high(all[from + 1])
        root { repeat(8) { moveBy(off(0f, -10 * d)) } }; wait(300)
        org.junit.Assert.assertEquals("it follows the finger", y0 - 80 * d, high(all[from + 1]), 3f)
        // Held still and let go there, it falls back; flicked, it goes on by one, and the other way comes back.
        root { up() }; wait()
        org.junit.Assert.assertEquals(from, nth(unfolded().single()))
        fun flick(dy: Float) { root { down(off(width * 0.5f, 600 * d)); repeat(5) { moveBy(off(0f, dy * d), 12) }; up() }; wait() }
        flick(-14f); org.junit.Assert.assertEquals(from + 1, nth(unfolded().single()))
        flick(14f); org.junit.Assert.assertEquals(from, nth(unfolded().single()))
        // Hard and long, it is one still; and beside the sheet it is the same.
        fun fling(dy: Float, x: Float) { root { down(off(x, (if (dy < 0) 850 else 200) * d)); repeat(8) { moveBy(off(0f, dy * d), 8) }; up() }; wait() }
        fling(-80f, 200 * d); org.junit.Assert.assertEquals("one", from + 1, nth(unfolded().single()))
        fling(80f, 4 * d); org.junit.Assert.assertEquals("and back", from, nth(unfolded().single()))
        // Held first, it is no quick swipe: thrown hard from there it runs on past several.
        fun held(dy: Float) { root { down(off(width * 0.5f, (if (dy < 0) 850 else 200) * d)); moveBy(off(0f, dy * d)); moveBy(off(0f, dy * d)) }; wait(400); root { repeat(6) { moveBy(off(0f, dy * d), 8) }; up() }; wait(1500) }
        held(-80f); org.junit.Assert.assertTrue("held, past several: ${nth(unfolded().single())} from $from", nth(unfolded().single()) > from + 1)
        while (nth(unfolded().single()) > from) flick(14f)
        org.junit.Assert.assertEquals("scrolling opens nothing", emptyList<String>(), did)
        // A tap unfolds another, and one on the unfolded opens it.
        if (unfolded() == listOf("b")) flick(-14f)
        row(paper[1]).performTouchInput { down(center); up() }; wait()
        org.junit.Assert.assertEquals(listOf("b"), unfolded()); org.junit.Assert.assertEquals(emptyList<String>(), did)
        row(paper[1]).performTouchInput { down(center); up() }; wait()
        org.junit.Assert.assertEquals(listOf("b") to emptyList<String>(), did.toList() to unfolded())
        did.clear()
        // Closed by a touch beside it, by Back, by coming home, and by going back up to the line.
        tap(); org.junit.Assert.assertEquals(listOf("a"), unfolded())
        root { down(off(4 * d, 500 * d)); up() }; wait(); org.junit.Assert.assertEquals("beside", emptyList<String>(), unfolded())
        tap(); androidx.test.espresso.Espresso.pressBack(); wait(); org.junit.Assert.assertEquals("Back", emptyList<String>(), unfolded())
        tap(); visit++; wait(); org.junit.Assert.assertEquals("home", emptyList<String>(), unfolded())
        hold(); root { moveTo(off(width * 0.7f, 300 * d)) }; wait(); root { moveTo(off(width * 0.7f, 30 * d)); up() }; wait(); org.junit.Assert.assertEquals("line", emptyList<String>(), unfolded())
        tap(); rule.onNodeWithContentDescription("All the news").performTouchInput { down(center); up() }; wait()
        org.junit.Assert.assertEquals(listOf("News"), did); did.clear()
        // A tap opens it with its own story unfolded, and a second one there closes it. A swipe is still Home's.
        tap(); org.junit.Assert.assertEquals("tap", listOf("a"), unfolded()); org.junit.Assert.assertEquals(emptyList<String>(), did)
        root { down(off(width * 0.8f, peekLine)); up() }; wait(); org.junit.Assert.assertEquals("again", emptyList<String>(), unfolded())
        line.performTouchInput { down(center); repeat(8) { moveBy(off(0f, 20 * d)) }; up() }; wait()
        org.junit.Assert.assertEquals(listOf("shade"), did)
    }
    @Test fun newsHold() = holdNews("105-news-hold-journal", "jkos", false)
    @Test fun newsHoldDark() = holdNews("106-news-hold-journal-dark", "jkos", false, dark = true)
    @Test fun newsHoldDeckDark() = holdNews("107-news-hold-deck-dark", "oled", true, dark = true)
    @Test @RConfig(qualifiers = "w427dp-h952dp-xxhdpi", fontScale = 1.5f) fun newsHoldLarge() = holdNews("108-news-hold-large-text", "jkos", false)

    /** A photo as they come: a pale sky over a dark street, one lit window, a red coat. */
    private fun street(): android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(800, 450, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
        val c = android.graphics.Canvas(b); val p = android.graphics.Paint()
        fun box(color: Long, x0: Int, y0: Int, x1: Int, y1: Int) { p.color = color.toInt(); c.drawRect(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat(), p) }
        box(0xFFF4F6FF, 0, 0, 800, 450); box(0xFF10131A, 0, 300, 800, 450)
        for (i in 0..7) box(if (i % 2 == 0) 0xFF39404E else 0xFF6B7385, i * 100, 90 + i * 37 % 110, i * 100 + 92, 310)
        box(0xFFFFFFFF, 430, 200, 470, 250); box(0xFFC01818, 520, 230, 560, 400); p.color = 0xFF2A1A12.toInt(); c.drawCircle(540f, 215f, 22f, p)
    }

    private fun photoNews(name: String, face: String, deck: Boolean, dark: Boolean, by: String = "AP News") {
        val c = Config(pinned = pinned.map { it.key }, styling = if (deck) "deck" else "journal").worn()
        val all = listOf(paper[0].copy(picture = net.jkos.launcher.jkos.Picture(by)), paper[1].copy(picture = net.jkos.launcher.jkos.Picture("BBC"))) + paper.drop(2)
        val asked = mutableListOf<String>()
        rule.setContent { Face(face, dark = dark, texture = c.texture, type = if (deck) c.type else "jkos", fx = c.fx, glass = c.glass) {
            HomeView(model(c).copy(playing = song.copy(art = cover()), stories = all, photo = { s -> asked += s.id; if (s.id == "a") street() else null }), NoActions)
        } }
        fun line() = rule.onNodeWithContentDescription("${paper[0].source}: ${paper[0].title}. Opens the top stories")
        org.junit.Assert.assertEquals("no photo before the list is open", emptyList<String>(), asked)
        line().performTouchInput { down(center); up() }
        // The print is made off the main thread.
        repeat(20) { rule.mainClock.advanceTimeBy(100); rule.waitForIdle(); Thread.sleep(20) }
        org.junit.Assert.assertEquals("the page and the one next to it", listOf("a", "b"), asked)
        rule.onRoot().captureNode(out(name))
    }
    @Test fun newsPhoto() = photoNews("109-news-photo-journal", "jkos", false, false)
    @Test fun newsPhotoDark() = photoNews("110-news-photo-journal-dark", "jkos", false, true, by = "BBC")
    @Test fun newsPhotoDeckDark() = photoNews("111-news-photo-deck-dark", "oled", true, true)
    @Test @RConfig(qualifiers = "w427dp-h952dp-xxhdpi", fontScale = 1.5f) fun newsPhotoLarge() = photoNews("112-news-photo-large-text", "jkos", false, false)

    // The song always has a place among the favorites, wherever it came from.
    @Test fun theSongIsAlwaysInTheRing() {
        val started = mutableListOf<String>(); var toggled = 0
        val c = Config(pinned = pinned.map { it.key }).worn()
        val soul = discs[1].fav.id
        var shelf by mutableStateOf(Shelf(discs, on = soul))
        rule.setContent { Face(Looks.face(false, false), texture = c.texture) {
            HomeView(model(c).copy(playing = song, shelf = shelf), object : HomeActions by NoActions {
                override fun start(f: Fav) { started += f.title }
                override fun music(cmd: String) { toggled++ }
            })
        } }
        fun disc(says: String) = rule.onNodeWithContentDescription(says)
        fun androidx.compose.ui.test.SemanticsNodeInteraction.swipe(dy: Int, wait: Long = 1_500) {
            performTouchInput { down(center); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, (dy / 8f).dp.toPx())) }; up() }
            rule.mainClock.advanceTimeBy(wait); rule.waitForIdle()
        }
        // It plays from the playlist: that is right before the song, and can be started again.
        disc("Harvest Moon, Neil Young").swipe(40)
        org.junit.Assert.assertEquals(listOf("Sunday soul"), started)
        disc("Harvest Moon, Neil Young").swipe(-40)
        org.junit.Assert.assertEquals(listOf("Sunday soul", "Slow water"), started)
        // Away and back to the song starts nothing.
        rule.mainClock.autoAdvance = false
        disc("Harvest Moon, Neil Young").swipe(-40, 300)
        disc("Slow water, Album").swipe(40, 300)
        rule.mainClock.autoAdvance = true; rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle()
        disc("Harvest Moon, Neil Young").assertExists()
        org.junit.Assert.assertEquals(2, started.size)
        // A tap on the one swiped to starts it there and then, and doesn't pause the song.
        rule.mainClock.autoAdvance = false
        disc("Harvest Moon, Neil Young").swipe(-40, 300)
        disc("Slow water, Album").performTouchInput { down(center); up() }
        rule.mainClock.advanceTimeBy(100)
        org.junit.Assert.assertEquals(listOf("Slow water") to 0, started.drop(2) to toggled)
        rule.mainClock.autoAdvance = true; rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle()
        org.junit.Assert.assertEquals(3, started.size)
        // On its way: the favorite's own name. Then the song's.
        shelf = Shelf(discs, on = soul, starting = soul); rule.waitForIdle()
        disc("Sunday soul, Playlist").assertExists()
        shelf = Shelf(discs, on = soul); rule.waitForIdle()
        disc("Harvest Moon, Neil Young").performTouchInput { down(center); up() }
        rule.waitForIdle()
        org.junit.Assert.assertEquals(1, toggled)
    }

    // A thumb is seldom right on the disc. Every one of these used to open Apps or the shade instead.
    @Test fun swipesNearTheRecordAreItsOwn() {
        val started = mutableListOf<String>()
        val c = Config(pinned = pinned.map { it.key }).worn()
        var shelf by mutableStateOf(Shelf(discs))
        rule.setContent { Face(Looks.face(false, false), texture = c.texture) {
            HomeView(model(c).copy(playing = song, shelf = shelf), object : HomeActions by NoActions {
                override fun start(f: Fav) { started += f.title }
                override fun drawer() { started += "Apps" }
                override fun shade() { started += "shade" }
            })
        } }
        val disc = rule.onNodeWithContentDescription("Harvest Moon, Neil Young").fetchSemanticsNode().boundsInRoot
        fun swipe(x: Float, y: Float, dy: Int): String {
            started.clear()
            rule.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(x, y)); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(1f, (dy / 8).dp.toPx())) }; up() }
            rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle()
            return started.joinToString()
        }
        val d = disc.width / 75
        val got = mapOf("title" to swipe(disc.left - 60 * d, disc.top + 12 * d, -80), "margin" to swipe(disc.right + 12 * d, disc.center.y, -80), "above" to swipe(disc.center.x, disc.top - 14 * d, 80),
            "below" to swipe(disc.center.x, disc.bottom + 14 * d, -80), "keys" to swipe(disc.left - 20 * d, disc.bottom - 20 * d, 80), "long" to swipe(disc.center.x, disc.center.y, -140))
        org.junit.Assert.assertEquals(mapOf("title" to "Current book", "margin" to "Current book", "above" to "The Moons", "below" to "Current book", "keys" to "The Moons", "long" to "Sunday soul"), got)
        // With no favorites yet the record gives a little and goes back. Home's own swipes are where they were.
        shelf = Shelf(); rule.waitForIdle()
        org.junit.Assert.assertEquals("", swipe(disc.center.x, disc.center.y, -80))
        org.junit.Assert.assertEquals("Apps", swipe(disc.center.x, disc.bottom + 300 * d, -160))
        org.junit.Assert.assertEquals("shade", swipe(60 * d, disc.center.y, 160))
    }
    // 10:00 is the widest hour, and the words and keys once gave way to it. They stay all day, in both of the clock's types.
    private fun wordsAllDay() {
        var now by mutableStateOf(at(0, 0)); var dark by mutableStateOf(false)
        val c = Config(pinned = pinned.map { it.key }).worn()
        rule.setContent { Face(Looks.face(false, dark), texture = c.texture) {
            Column(Modifier.padding(horizontal = 20.dp)) { Masthead(model(c).copy(now = now, playing = song, headline = null), NoActions, remember { RecordSwipe() }) }
        } }
        val gone = mutableListOf<String>()
        for (night in listOf(false, true)) for (i in 0 until 1440) {
            now = at(i / 60, i % 60); dark = night; rule.waitForIdle()
            val there = listOf("Previous", "Next").all { rule.onAllNodesWithContentDescription(it).fetchSemanticsNodes().singleOrNull()?.boundsInRoot?.let { b -> b.width >= 23 * rule.density.density } == true } &&
                rule.onAllNodesWithText("Harvest Moon").fetchSemanticsNodes().isNotEmpty()
            if (!there) gone += "%d:%02d%s".format(i / 60, i % 60, if (night) " dark" else "")
        }
        org.junit.Assert.assertEquals("${gone.size} minutes without words", "", gone.joinToString())
    }
    @Test fun musicWidest() = music("59b-music-widest", false, false) { it.copy(now = at(10, 0)) }
    @Test @RConfig(qualifiers = "w411dp-h915dp-xxhdpi") fun musicWidestNarrower() = music("59c-music-widest-narrower", false, true) { it.copy(now = at(10, 0)) }
    @Test fun recordKeepsItsWordsAllDay() = wordsAllDay()
    @Test @RConfig(qualifiers = "w411dp-h915dp-xxhdpi") fun recordKeepsItsWordsOnANarrowerScreen() = wordsAllDay()
    @Test fun musicAsk() = music("56-music-late", false, true) { it.copy(now = at(12, 58), playing = it.playing!!.copy(title = "A Very Long Track Title (Live, 1974)", artist = "The Orchestra of the Whole City")) }
    @Test @RConfig(qualifiers = "w427dp-h952dp-xxhdpi", fontScale = 1.5f)
    fun musicLargeText() = music("57-music-large-text", false, false)

    @Test @RConfig(qualifiers = "w360dp-h640dp-xxhdpi") fun musicSmall() = music("58-music-small-phone", false, false) { it.copy(now = at(12, 58)) }

    private fun tonearm(name: String, deck: Boolean, dark: Boolean, m: TonearmModel) = looks(name, deck, dark) { TonearmView(m, object : TonearmActions {}) }
    private val linked = TonearmModel(song.copy(art = cover()), player = "Plexamp", reach = Reach.Found(listOf("Galaxy Watch")), now = now,
        manifest = org.json.JSONObject("""{"app":"0.1.0","heard_at_ms":$now,"modules":[{"id":"music","ready":true},{"id":"calendar","ready":true},{"id":"health","ready":false},{"id":"lesson","ready":true}]}"""),
        health = org.json.JSONObject("""{"steps":6412,"bpm":72,"kcal":976,"distance_m":4830,"updated_at_ms":${now - 240_000}}"""))
    @Test @RConfig(qualifiers = "w427dp-h1200dp-xxhdpi") fun tonearmJournalLight() = tonearm("60-tonearm-journal-light", false, false, linked)
    @Test @RConfig(qualifiers = "w427dp-h1200dp-xxhdpi") fun tonearmJournalDark() = tonearm("61-tonearm-journal-dark", false, true, linked)
    @Test @RConfig(qualifiers = "w427dp-h1200dp-xxhdpi") fun tonearmDeckLight() = tonearm("62-tonearm-deck-light", true, false, linked)
    @Test @RConfig(qualifiers = "w427dp-h1200dp-xxhdpi") fun tonearmDeckDark() = tonearm("63-tonearm-deck-dark", true, true, linked)
    @Test @RConfig(qualifiers = "w427dp-h1200dp-xxhdpi") fun tonearmNew() = tonearm("64-tonearm-new", false, false, TonearmModel(allowed = false, reach = Reach.Found(listOf("Galaxy Watch")), now = now))

    // ── News: the list, a report, its settings, and the list with no AngelOS behind it ──
    private val cited = listOf("AP News", "Reuters", "BBC", "The Hill", "CNBC").mapIndexed { i, n -> Cited(i + 1, n, "Harbor bridge closes after cracks are found in the main span", "https://example.com/$i") }
    private val report = Report(paper[0], "idle", "written", now - 120_000L, listOf(
        "Inspectors found 14 cracks in the main span during a yearly check on Sunday night." to listOf(1, 2, 3, 4), "Ferries will run every ten minutes from 5 in the morning until midnight." to listOf(2),
        "Trucks over 12 tons must take the ring road, which adds about 40 minutes." to listOf(3, 5)),
        listOf(Quote("We found damage we could not leave open to traffic", "Ana Ruiz, the mayor", 1)), "", "Who pays for the repairs has not been decided.",
        cited, cited + cited.map { it.copy(source = it.source + " 2") }, 6, 12, 5)
    private val account = NewsAccount(listOf("Chicago", "Space"), true, true)
    private fun news(name: String, deck: Boolean, dark: Boolean, m: NewsModel) = looks(name, deck, dark) { NewsView(m, object : NewsActions {}) }
    private val full = NewsModel(stories = paper, from = NewsFrom.Angelos, signedIn = true, account = account, now = now)
    @Test fun newsJournal() = news("90-news-journal", false, false, full)
    @Test fun newsJournalDark() = news("91-news-journal-dark", false, true, full)
    @Test fun newsDeckDark() = news("92-news-deck-dark", true, true, full)
    @Test fun newsWire() = news("93-news-wire", false, false, NewsModel(stories = paper.map { it.copy(report = false, sources = 2) }, from = NewsFrom.Wire, now = now))
    @Test @RConfig(qualifiers = "w427dp-h1500dp-xxhdpi") fun newsReport() = looks("94-news-report", false, false) { StoryView(OpenStory(paper[0], report), now, object : NewsActions {}) }
    @Test fun newsReportWriting() = looks("95-news-report-writing", true, false) { StoryView(OpenStory(paper[1], report.copy(story = paper[1], state = "writing", how = null, points = emptyList(), quotes = emptyList(), unclear = "")), now, object : NewsActions {}) }
    @Test fun newsSettings() = looks("96-news-settings", false, false) { NewsSettingsView(full, object : NewsActions {}) }
    @Test fun newsSettingsAlone() = looks("97-news-settings-alone", true, true) { NewsSettingsView(NewsModel(from = NewsFrom.Wire, now = now), object : NewsActions {}) }

    // The lock screen's picture alone: the phone's own clock, disc and keys go on top of it.
    private fun lock(name: String, deck: Boolean, dark: Boolean) {
        val c = Config(styling = if (deck) "deck" else "journal", color = if (dark) "dark" else "light").worn()
        val f = File(out(name)).apply { parentFile?.mkdirs() }
        fun save(tag: String, b: android.graphics.Bitmap) = File(f.parentFile, "$name-$tag.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        LockArt.entries.forEach { save(it.id, LockScreen.still(1280, 2856, c.ink(null), c.texture, it)) }
    }
    // Shaders are only drawn by the renderer the screen uses, never on a plain bitmap.
    private fun onChip(w: Int, h: Int, draw: (android.graphics.Canvas) -> Unit): android.graphics.Bitmap {
        val node = android.graphics.RenderNode("live").apply { setPosition(0, 0, w, h) }; draw(node.beginRecording(w, h)); node.endRecording()
        val reader = android.media.ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 1)
        val renderer = android.graphics.HardwareRenderer().apply { setContentRoot(node); setSurface(reader.surface); start() }
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val image = reader.acquireNextImage(); val plane = image.planes[0]
        val b = android.graphics.Bitmap.createBitmap(plane.rowStride / plane.pixelStride, h, android.graphics.Bitmap.Config.ARGB_8888); b.copyPixelsFromBuffer(plane.buffer)
        image.close(); renderer.destroy(); reader.close()
        return android.graphics.Bitmap.createBitmap(b, 0, 0, w, h)
    }
    // The live one: both pictures as they start, and after a while of playing.
    private fun live(name: String, deck: Boolean, dark: Boolean) {
        val c = Config(styling = if (deck) "deck" else "journal", color = if (dark) "dark" else "light").worn()
        for (art in LockArt.entries) {
            val p = LivePicture.of(1280, 2856, c.ink(null), c.texture, art, chip = false).also { it.press(cover().asAndroidBitmap()) }
            var a = 0f
            for ((tag, seconds) in listOf("early" to 14f, "later" to 6f, "long" to 300f)) {
                var s = 0f; while (s < seconds) { p.advance(0.1f, 2.4f); a += 2.4f; s += 0.1f }
                if (tag == "later" && p is LiveHole) p.shoot(0.6f)
                val b = onChip(1280, 2856) { p.draw(it, a) }
                File(File(out(name)).apply { parentFile?.mkdirs() }.parentFile, "$name-${art.id}-$tag.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
    @Test fun liveJournalLight() = live("75-live-journal-light", false, false)
    @Test fun liveJournalDark() = live("76-live-journal-dark", false, true)
    @Test fun liveDeckLight() = live("77-live-deck-light", true, false)
    @Test fun liveDeckDark() = live("78-live-deck-dark", true, true)
    @Test fun lockPage() = looks("74-lock-settings", false, false) { SettingsView("lock", it, status, NoHost) }
    @Test fun lockJournalLight() = lock("70-lock-journal-light", false, false)
    @Test fun lockJournalDark() = lock("71-lock-journal-dark", false, true)
    @Test fun lockDeckLight() = lock("72-lock-deck-light", true, false)
    @Test fun lockDeckDark() = lock("73-lock-deck-dark", true, true)
}
