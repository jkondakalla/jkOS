package net.jkos.launcher

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jkos.launcher.jkos.Auth
import net.jkos.launcher.jkos.JkLook
import net.jkos.launcher.jkos.Jkos
import net.jkos.launcher.tonearm.Sessions

// Settings: a short front page of categories, each saying how it stands, over pages whose
// controls show every option at once. Nothing here steps blindly to "the next value".
//   SettingsUi.kt        the front page, the frame every page sits in, and where Back goes
//   SettingsPages.kt     the pages
//   SettingsControls.kt  switch, segments, chips, picker rows, search field

data class SettingsStatus(
    val calendar: Boolean,
    val location: Boolean,
    /** "granted", "grant" or "missing" (Health Connect isn't on the phone). */
    val health: String,
    val jkUser: String?,
    val jkEnv: String,
    val jkMessage: String?,
    val apps: List<Tile>,
    val version: String,
    val isDefaultHome: Boolean = true,
    val weatherIssue: WeatherIssue? = null,
    /** Notification access, which shows Tonearm what the record apps play. */
    val music: Boolean = false,
    /** The lock screen wears the launcher's picture. */
    val lock: Boolean = false,
    /** The live record is on the lock screen. */
    val live: Boolean = false,
)

interface SettingsHost {
    fun update(f: (Config) -> Config)
    /** Puts something more on Home, or says that Home is full. */
    fun add(f: (Config) -> Config) = update(f)
    /** A page id, or "home" to leave Settings. */
    fun go(page: String)
    fun action(id: String)
    /** "Name, Region|lat|lon" entries; null when the search couldn't be asked. */
    suspend fun searchPlaces(q: String): List<String>?
    fun widgetName(id: Int): String = "Widget"
    suspend fun widgets(): List<WidgetOption> = emptyList()
    fun addWidget(w: WidgetOption) {}
    fun adjustWidget(id: Int) {}
    fun removeBlock(b: Block) {}
    fun askClaude(brief: String) {}
    fun copy(text: String) {}
}

/** The page Back leads to from [page]; null leaves Settings for Home. */
fun settingsParent(page: String): String? = when (page) {
    "main" -> null
    "pinned", "blocks" -> "homescreen"
    "widgets", "claude" -> "blocks"
    "hidden" -> "gestures"
    "focus" -> "less"
    "zone", "place" -> "region"
    "lock" -> "look"
    else -> "main"
}

internal fun settingsTitle(page: String) = when (page) {
    "look" -> "Look"; "homescreen" -> "Home screen"; "gestures" -> "Apps & gestures"
    "less" -> "Less phone time"; "jkos" -> "jkOS account"; "region" -> "Region & weather"
    "phone" -> "Phone access"; "about" -> "About"
    "pinned" -> "Apps on Home"; "focus" -> "Focus apps"; "hidden" -> "Hidden apps"
    "lock" -> "Lock screen"; "zone" -> "World clock"; "place" -> "Weather place"
    "blocks" -> "Blocks"; "widgets" -> "Add a widget"; "claude" -> "Design with Claude"; else -> "Settings"
}

@Composable
fun SettingsScreen(a: MainActivity, page: String) {
    a.resumes // Back from a system screen: read the permissions and the default home app again.
    fun has(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    @Suppress("DEPRECATION")
    val status = SettingsStatus(
        calendar = has(Manifest.permission.READ_CALENDAR),
        location = has(Manifest.permission.ACCESS_COARSE_LOCATION),
        health = if (!a.feeds.healthAvailable) "missing" else if (a.feeds.healthGranted) "granted" else "grant",
        jkUser = Auth.user?.let { it.name ?: it.email },
        jkEnv = Auth.config.environment,
        jkMessage = Auth.message,
        apps = AppRepo.apps.map { Tile(it.key, it.label, it.pkg, it.work) },
        version = runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull() ?: "",
        isDefaultHome = a.isDefaultHome,
        weatherIssue = a.feeds.weatherIssue,
        music = Sessions.allowed(a),
        lock = LockScreen.on(a),
        live = LiveRecordService.on(a) and android.app.WallpaperManager.FLAG_LOCK != 0,
    )
    SettingsView(page, a.config, status, object : SettingsHost {
        override fun update(f: (Config) -> Config) = a.update(f)
        override fun add(f: (Config) -> Config) { a.add(f) }
        override fun go(page: String) { a.screen = if (page == "home") Screen.Home else Screen.Settings(page) }
        override fun action(id: String) {
            when (id) {
                "signin" -> Auth.beginSignIn(a)
                "signout" -> a.sheet = SheetSpec("Sign out of jkOS?", listOf(
                    "Sign out" to { RedirectActivity.scope.launch { Auth.signOut(); Jkos.clear() } },
                    "Stay signed in" to {},
                ))
                "calendar" -> a.ask(Manifest.permission.READ_CALENDAR)
                "location" -> a.ask(Manifest.permission.ACCESS_COARSE_LOCATION)
                "health" -> a.askHealth()
                "music" -> askForMusic(a)
                "tonearm" -> a.openTonearm()
                "news" -> a.openNews()
                "lock" -> a.sheet = SheetSpec("Replace your lock screen wallpaper? Android won't let an app keep a copy of the one you have.", listOf(
                    "Replace it" to { a.setLock(true) },
                    "Keep mine" to {},
                ))
                "lock-off" -> a.setLock(false)
                "live" -> a.intent(LiveRecordService.preview(a))
                "default" -> a.homeSettings()
                "phone" -> a.intent(Intent(Settings.ACTION_SETTINGS))
                "appinfo" -> a.intent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
                "weather" -> a.feeds.refresh(force = true, place = a.config.place)
                "sync" -> Jkos.refresh()
            }
        }
        override suspend fun searchPlaces(q: String) = a.feeds.searchPlaces(q)
        override fun widgetName(id: Int) = Widgets.nameOf(id)
        override suspend fun widgets() = withContext(Dispatchers.IO) { Widgets.options() }
        override fun addWidget(w: WidgetOption) = a.addWidget(w.info)
        override fun adjustWidget(id: Int) = a.widgetSheet(id)
        override fun removeBlock(b: Block) = a.removeBlock(b)
        override fun askClaude(brief: String) = a.askClaude(brief)
        override fun copy(text: String) { a.copy(text); a.notice = Notice("Brief copied") }
    }, Jkos.look, a.settingsScroll)
}

@Composable
fun SettingsView(
    page: String, c: Config, s: SettingsStatus, host: SettingsHost,
    look: JkLook? = null, mainScroll: ScrollState = rememberScrollState(),
) {
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Held to a readable measure, so a turned phone doesn't stretch every row.
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
            val parent = settingsParent(page)
            PageHeader(settingsTitle(page), if (parent == null) "Back to Home" else "Back to ${settingsTitle(parent)}", { host.go(parent ?: "home") })
            when (page) {
                "look" -> Page { LookPage(c, s, host, look) }
                "lock" -> Page { LockPage(c, s, host) }
                "homescreen" -> Page { HomePage(c, host) }
                "gestures" -> Page { GesturesPage(c, host) }
                "less" -> Page { LessPage(c, host) }
                "jkos" -> Page { AccountPage(s, host) }
                "region" -> Page { RegionPage(c, s, host) }
                "phone" -> Page { PhonePage(s, host) }
                "about" -> Page { AboutPage(s) }
                "pinned" -> PinnedPage(c, s, host)
                "blocks" -> Page { BlocksPage(c, host) }
                "widgets" -> WidgetsPage(host)
                "claude" -> Page { ClaudePage(c, host) }
                "focus" -> TogglePage(s.apps, c, "These wait behind the focus pause.", { it.pkg in c.distracting }) { t ->
                    host.update { it.copy(distracting = if (t.pkg in it.distracting) it.distracting - t.pkg else it.distracting + t.pkg) }
                }
                "hidden" -> TogglePage(s.apps, c, "These stay out of the Apps list.", { it.key in c.hidden }) { t ->
                    host.update { it.copy(hidden = if (t.key in it.hidden) it.hidden - t.key else it.hidden + t.key) }
                }
                "zone" -> ZonePage(c, host)
                "place" -> PlacePage(c, s, host)
                else -> Page(mainScroll) { FrontPage(c, s, host) }
            }
        }
    }
}

@Composable
private fun Page(scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 20.dp).padding(top = underHeader(), bottom = aboveFoot()), content = content)

private fun plural(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

/** Settings that live in an app of their own, inside this one. */
private val OWN_APPS = setOf("news", "tonearm")

@Composable
private fun FrontPage(c: Config, s: SettingsStatus, host: SettingsHost) {
    if (!s.isDefaultHome) {
        Spacer(Modifier.height(10.dp))
        Panel(padding = 0.dp) { NavRow("Make this your home app", "The Home button opens another one now") { host.action("default") } }
    }
    val face = "${if (c.deck) "Deck" else "Journal"}, ${if (LocalInk.current.dark) "dark" else "light"}"
    val accent = Looks.schemes.firstOrNull { it.id == c.scheme }?.label ?: "jkOS"
    val allowed = listOf(s.calendar, s.location, s.health == "granted", s.music).count { it }
    val rows = listOf(
        Triple("look", "Look", "$face, $accent accent"),
        Triple("homescreen", "Home screen", "${plural(c.pinned.size, "app")}, ${c.columns} columns"),
        Triple("gestures", "Apps & gestures", listOfNotNull(
            if (c.swipeUp || c.swipeDown) "Swipe " + listOfNotNull("up".takeIf { c.swipeUp }, "down".takeIf { c.swipeDown }).joinToString(" and ") else "Swipes off",
            if (c.hidden.isNotEmpty()) "${c.hidden.size} hidden" else null).joinToString(", ")),
        Triple("less", "Less phone time", listOfNotNull("Code in Apps".takeIf { c.appsCode }, if (c.focusDelay == 0) "pause off" else "${plural(c.distracting.size, "focus app")}").joinToString(", ")),
        Triple("region", "Region & weather", "${zoneCity(c.zone)}, ${placeName(c.place)}"),
        Triple("news", "News", if (Ticker.on) "A headline beside the date, every ${if (Ticker.every == 60) "hour" else "${Ticker.every} minutes"}" else "Not on Home"),
        Triple("tonearm", "Tonearm", "Your music and your watch"),
        Triple("jkos", "jkOS account", s.jkUser ?: "Not signed in"),
        Triple("phone", "Phone access", "$allowed of 4 allowed"),
        Triple("about", "About", s.version),
    )
    Spacer(Modifier.height(10.dp))
    Panel(padding = 0.dp) {
        rows.forEachIndexed { i, (id, name, now) ->
            if (i > 0) Perf(Modifier.padding(horizontal = 16.dp))
            NavRow(name, now, out = id in OWN_APPS) { if (id in OWN_APPS) host.action(id) else host.go(id) }
        }
    }
}

internal fun zoneCity(id: String) = id.substringAfterLast('/').replace('_', ' ')
internal fun placeName(place: String) = if (place.isBlank()) "automatic place" else place.substringBefore('|').substringBefore(',')
