package net.jkos.launcher

import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as AColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.border
import androidx.compose.animation.core.updateTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.delay
import net.jkos.launcher.jkos.Auth
import net.jkos.launcher.jkos.Jkos
import net.jkos.launcher.jkos.News
import net.jkos.launcher.tonearm.Deck
import net.jkos.launcher.tonearm.Resume
import net.jkos.launcher.tonearm.WatchState
import net.jkos.launcher.plex.Plex
import net.jkos.launcher.tonearm.Favorites
import java.time.LocalDate

sealed interface Screen {
    data object Home : Screen
    data object Drawer : Screen
    data object AddFavorite : Screen
    data class Settings(val page: String = "main") : Screen
    data class Pause(val key: String, val label: String, val opens: Int) : Screen
    /** The Apps list's keypad. [shortcut] is opened instead of the app when that's what was picked. */
    data class Code(val key: String, val label: String, val lock: Lock, val shortcut: Shortcut? = null) : Screen
}

/** [selected]: the option in force, when the sheet is a choice rather than a list of actions. */
data class SheetSpec(val title: String, val options: List<Pair<String, () -> Unit>>, val selected: Int? = null)

/** One line at the foot of the screen for a few seconds, with at most one thing to do about it. */
class Notice(val text: String, val action: String? = null, val act: () -> Unit = {})

/**
 * The home screen. One activity, one Compose tree, no navigation library.
 *
 * Why it opens at once: everything the first frame needs (settings, the cached day, the cached
 * weather, the pinned apps' labels and pre-rendered icons, the sealed jkOS cache) is read
 * synchronously from small local files before setContent; nothing on the first frame waits
 * for the package manager, a provider, Health Connect or the network. The activity also
 * handles every configuration change itself, so rotating or switching dark mode never
 * rebuilds it.
 */
class MainActivity : ComponentActivity() {
    lateinit var prefs: Prefs
    lateinit var feeds: Feeds
    lateinit var deck: Deck
    lateinit var watch: WatchState

    var config by mutableStateOf(Config())
        private set
    var screen by mutableStateOf<Screen>(Screen.Home)
    var sheet by mutableStateOf<SheetSpec?>(null)
    /** The favorites, over Home. */
    var crate by mutableStateOf(false)
    var notice by mutableStateOf<Notice?>(null)
    /** The settings front page's place, kept while its pages are open. */
    var settingsScroll = ScrollState(0)
        private set
    /** Bumped on every resume, so the clock and "now" re-read the time at once. */
    var resumes by mutableIntStateOf(0)
        private set

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        // Refused twice, Android answers "no" without asking. Its settings are the only way left.
        val silent = SystemClock.elapsedRealtime() - askedAt < 400
        if (silent && got.isNotEmpty() && got.values.none { it }) {
            intent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        feeds.refresh(force = true, place = config.place)
    }
    private val healthPermissions = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        feeds.refreshHealth()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        config = prefs.load()
        Auth.init(this)
        Jkos.warm(); News.warm(); Ticker.init(this)
        AppRepo.init(this)
        Plex.init(this); Favorites.init(this)
        Widgets.init(this)
        Widgets.dropStrays(config.blocks.filter { it.isWidget }.map { it.id }.toSet())
        feeds = Feeds(this)
        deck = Deck(this)
        watch = WatchState(this)

        val ink = config.ink(Jkos.look)
        paint(ink)
        AppRepo.setStyle(config.icons, ink)
        AppRepo.warm(config.pinned)
        AppRepo.onReload = { seedIfNeeded(); reconcile(); saveLabels() }
        AppRepo.reload()
        feeds.onClockSet = { resumes++ }
        feeds.onNewDay = { resumes++; Jkos.refresh() }
        feeds.start()
        if (savedInstanceState == null) fromIcon(intent)

        setContent { Root(this) }
    }

    /** Opened by its icon while another app is Home: to the page that starts with "Make this your home app". */
    private fun fromIcon(i: Intent) { if (i.hasCategory(Intent.CATEGORY_LAUNCHER) && !isDefaultHome) openSettings() }

    override fun onStart() {
        super.onStart()
        runCatching { Widgets.host.startListening() }
        watch.start()
    }

    override fun onStop() {
        super.onStop()
        runCatching { Widgets.host.stopListening() }
        watch.stop(); deck.stop(); Favorites.front = false
    }

    override fun onDestroy() {
        super.onDestroy()
        Widgets.forgetViews()
    }

    // ── Widgets ──────────────────────────────────────────────────────────────

    private var binding = 0
    private val bindWidget = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val id = binding
        if (r.resultCode == RESULT_OK) setUp(id) else Widgets.drop(id)
    }

    /** The system asks the person before it lets a home screen show an app's widget. */
    fun addWidget(info: AppWidgetProviderInfo) {
        val id = Widgets.host.allocateAppWidgetId()
        if (Widgets.bind(id, info)) { setUp(id); return }
        binding = id
        runCatching {
            bindWidget.launch(Widgets.askToBind(id, info))
        }.onFailure { Widgets.drop(id); notice = Notice("This phone doesn't let widgets be added") }
    }

    /** The widget's own set-up screen, if it can't do without one; then it's on Home. */
    private fun setUp(id: Int) {
        val info = Widgets.info(id)
        val optional = Build.VERSION.SDK_INT >= 28 &&
            (info?.widgetFeatures ?: 0) and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info?.configure == null || optional) { place(id); return }
        binding = id
        runCatching { Widgets.host.startAppWidgetConfigureActivityForResult(this, id, 0, CONFIGURE, null) }
            .onFailure { Widgets.drop(id); notice = Notice("That widget couldn't be set up") }
    }

    @Deprecated("AppWidgetHost only reports a set-up screen's result this way")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(code, result, data)
        if (code == CONFIGURE) { if (result == RESULT_OK) place(binding) else Widgets.drop(binding) }
    }

    private fun place(id: Int) {
        val b = Widgets.blockFor(id, Widgets.info(id))
        val name = Widgets.nameOf(id)
        fun put(blocks: List<Block>) {
            update { it.copy(blocks = blocks) }
            notice = Notice("$name is on Home", "Adjust") { widgetSheet(id) }
        }
        screen = Screen.Home
        val now = config.blocks
        fun fits(l: List<Block>) = fitsHome(config.copy(blocks = l))
        if (fits(now + b)) { put(now + b); return }
        // One page: it takes something's place, or it stays off. Turned down, its id is dropped.
        val swaps = now.indices.map { i -> now[i] to now.toMutableList().also { it[i] = b } }.filter { fits(it.second) }
        sheet = SheetSpec("Home is full", swaps.map { (old, l) ->
            "Put it in place of ${blockName(old)}" to { put(l); if (old.isWidget) Widgets.drop(old.id) }
        } + ("Leave $name off" to { Widgets.drop(id) }))
    }

    /** Holding a widget: its size, its colours, its place. */
    fun widgetSheet(id: Int) {
        val at = config.blocks.indexOfFirst { it.isWidget && it.id == id }
        val b = config.blocks.getOrNull(at) ?: return
        fun set(n: Block): Unit = Unit.also { add { c -> c.copy(blocks = c.blocks.map { if (it.isWidget && it.id == id) n else it }) } }
        fun choose(title: String, now: Int, vararg o: Pair<String, Block>) {
            sheet = SheetSpec(title, o.map { (l, n) -> l to { set(n) } }, now)
        }
        sheet = SheetSpec(Widgets.nameOf(id), listOf(
            "Width" to { choose("Width", if (b.half) 1 else 0, "Full" to b.copy(half = false), "Half" to b.copy(half = true)) },
            "Height" to {
                val h = listOf(Block.SHORT, Block.MEDIUM, Block.TALL)
                choose("Height", h.indexOf(b.height), "Short" to b.copy(height = h[0]), "Medium" to b.copy(height = h[1]), "Tall" to b.copy(height = h[2]))
            },
            "Colors" to {
                val k = listOf(Block.MATCH, Block.INK, Block.OWN)
                choose("Colors", k.indexOf(b.colors), "The face's theme colors" to b.copy(colors = k[0]), "Re-inked: all of it" to b.copy(colors = k[1]), "As its app made it" to b.copy(colors = k[2]))
            },
            "Move it" to { openSettings("blocks") },
            "Remove" to { removeBlock(b) },
        ))
    }

    /** A widget's app may forget what it kept for it, so that one is asked first. */
    fun removeBlock(b: Block) {
        if (!b.isWidget) { update { it.copy(blocks = it.blocks - b) }; return }
        sheet = SheetSpec("Remove ${Widgets.nameOf(b.id)}?", listOf(
            "Remove it, and what it saved" to { update { c -> c.copy(blocks = c.blocks.filterNot { it.isWidget && it.id == b.id }) }; Widgets.drop(b.id) },
            "Keep it" to {},
        ))
    }

    /** Hands [brief] to the Claude app; copied too, in case it opens on an empty chat. */
    fun askClaude(brief: String) {
        copy(brief)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, brief)
        if (!intent(Intent(send).setPackage("com.anthropic.claude"))) intent(Intent.createChooser(send, null))
    }

    fun copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Widget brief", text))

    override fun onResume() {
        super.onResume()
        resumes++
        while (Widgets.incoming.isNotEmpty()) setUp(Widgets.incoming.removeFirst())
        deck.start(); Favorites.front = true
        offerMusic(); offerLive()
        Jkos.rollover()
        feeds.refresh(place = config.place)
        val now = System.currentTimeMillis()
        if (now - lastJkos > 60_000) { lastJkos = now; Jkos.refresh() }
    }

    private var lastJkos = 0L

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while we're already in front: back to the top, nothing else.
        if (intent.hasCategory(Intent.CATEGORY_HOME)) { sheet = null; crate = false; screen = Screen.Home }
        fromIcon(intent)
    }

    fun openSettings(page: String = "main") {
        if (screen !is Screen.Settings) settingsScroll = ScrollState(0)
        screen = Screen.Settings(page)
    }

    /** How much Home holds, from its last upright drawing. */
    var homeRoom: HomeRoom? = null

    fun fitsHome(c: Config) = homeRoom?.fits(c.blocks, c.pinned.size, c.columns) ?: true

    /** Once, and only with a record app on the phone: Android wants the person's word first. */
    private fun offerMusic() {
        if (deck.allowed || prefs.musicOffered || Resume.any(this) == null) return
        prefs.markMusicOffered()
        notice = Notice("Tonearm can show your music here", "Allow") { askForMusic(this) }
    }

    /** Once: who wears the still picture may not know that there is one that moves. Android lets only the person put that on. */
    private fun offerLive() {
        if (prefs.raw().getBoolean("liveOffered", false)) return
        lifecycleScope.launch {
            // On its way in from the lock screen nobody sees it yet, and a notice goes away by itself.
            delay(900)
            if (!hasWindowFocus() || notice != null || !LockScreen.on(this@MainActivity) || LiveRecordService.on(this@MainActivity) != 0) return@launch
            prefs.raw().edit().putBoolean("liveOffered", true).apply()
            notice = Notice("Your lock screen is a still picture", "Make it move") { intent(LiveRecordService.preview(this@MainActivity)) }
        }
    }

    fun setLock(on: Boolean) {
        val c = config.worn(); val ink = c.ink(Jkos.look)
        lifecycleScope.launch {
            if (!on) LockScreen.remove(this@MainActivity)
            notice = Notice(when { !on -> "Your home wallpaper is on the lock screen"; LockScreen.set(this@MainActivity, ink, c.texture, LockArt.of(c.lock)) -> "It's on your lock screen, not moving"; else -> "This phone wouldn't take it" })
            resumes++
        }
    }

    fun openNews() { startActivity(Intent(this, NewsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun openTonearm() { startActivity(Intent(this, TonearmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    /** Something more on Home. It is one page, so what wouldn't fit isn't put there. */
    fun add(f: (Config) -> Config): Boolean {
        val next = f(config)
        if (!fitsHome(next) && fitsHome(config)) { notice = Notice("Home is full. Take something off first", "Arrange") { openSettings("homescreen") }; return false }
        update { next }
        return true
    }

    fun update(f: (Config) -> Config) {
        config = f(config)
        prefs.save(config)
        saveLabels()
    }

    /** Window ground and bar icons for a palette: no flash of another colour on a cold start. */
    fun paint(ink: Ink) {
        painted = ink
        window.setBackgroundDrawable(ColorDrawable(ink.paper.toArgb()))
        val bars = if (ink.dark) SystemBarStyle.dark(AColor.TRANSPARENT)
        else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        // Said outright too: a second enableEdgeToEdge doesn't reliably flip the icons.
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = !ink.dark
            isAppearanceLightNavigationBars = !ink.dark
        }
    }

    private var painted: Ink? = null

    /** The bars belong to the face, not to the system's light or dark: put them back after a change. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window.decorView.post { painted?.let(::paint) }
    }

    private fun reconcile() {
        val now = reconcilePins(config.pinned, AppRepo.apps.map { it.key }, AppRepo::gone)
        if (now != config.pinned) update { it.copy(pinned = now) }
    }

    private fun saveLabels() {
        val have = prefs.labels()
        prefs.saveLabels(config.pinned.associateWith { k -> AppRepo.find(k)?.label ?: have[k] ?: AppRepo.pkgOf(k) })
    }

    fun labelOf(key: String): String = AppRepo.find(key)?.label ?: prefs.labels()[key] ?: AppRepo.pkgOf(key).substringAfterLast('.')

    /** First run: the phone's own defaults on Home — dialer, messages, browser, camera — and a few favourites. */
    private fun seedIfNeeded() {
        if (prefs.seeded || config.pinned.isNotEmpty()) { prefs.markSeeded(); return }
        val pm = packageManager
        fun resolve(i: Intent) = runCatching { pm.resolveActivity(i, 0)?.activityInfo?.packageName }.getOrNull()?.takeIf { it != "android" }
        val wanted = listOfNotNull(
            runCatching { getSystemService(TelecomManager::class.java).defaultDialerPackage }.getOrNull(),
            runCatching { Telephony.Sms.getDefaultSmsPackage(this) }.getOrNull(),
            "com.whatsapp", "com.google.android.youtube", "tv.plex.labs.plexamp", "com.anthropic.claude",
            resolve(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)),
            resolve(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
        ).distinct()
        val keys = wanted.mapNotNull { p -> AppRepo.apps.firstOrNull { it.pkg == p && !it.work }?.key }.take(8)
        if (keys.isNotEmpty()) update { it.copy(pinned = keys) }
        prefs.markSeeded()
    }

    // ── Opening things ───────────────────────────────────────────────────────

    /** From the Apps list: the code first (if it's on), then the focus pause for a marked app. */
    fun openFromApps(key: String, shortcut: Shortcut? = null, passed: Boolean = false) {
        if (!passed && config.appsCode) {
            screen = Screen.Code(key, shortcut?.label?.let { "${labelOf(key)}: $it" } ?: labelOf(key), newLock(), shortcut)
            return
        }
        if (shortcut != null) { shortcut.open(); screen = Screen.Home; return }
        val pkg = AppRepo.pkgOf(key)
        if (config.focusDelay > 0 && pkg in config.distracting) {
            val n = prefs.bumpOpens(pkg, LocalDate.now().toString())
            screen = Screen.Pause(key, labelOf(key), n)
            return
        }
        open(key)
    }

    /** Opens it, now: what a tap on Home does. */
    fun open(key: String) {
        if (AppRepo.launch(key)) {
            // Come back to Home, not to the drawer we left from.
            screen = Screen.Home
        } else {
            sheet = null
            notice = Notice("Couldn't open ${labelOf(key)}", "App info") { AppRepo.info(key) }
        }
    }

    fun intent(i: Intent) = runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    @SuppressLint("WrongConstant")
    fun expandNotifications() {
        runCatching {
            val sbm = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sbm)
        }
    }

    private var askedAt = 0L

    fun ask(vararg wanted: String) {
        askedAt = SystemClock.elapsedRealtime()
        permissions.launch(arrayOf(*wanted))
    }

    /** By role, not by asking which app opens Home: Android hides other launchers from this one, so that always said "this". */
    val isDefaultHome: Boolean
        get() = if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        else packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == packageName

    fun askHealth() {
        if (feeds.healthAvailable) healthPermissions.launch(feeds.healthPerms)
        else intent(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata")))
    }

    private val homeRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> resumes++; if (r.resultCode == RESULT_OK) screen = Screen.Home else if (!isDefaultHome) homeList() }
    private fun homeList() = intent(Intent(Settings.ACTION_HOME_SETTINGS))
    /** Android's own question, one tap; its list of home apps when that isn't offered, or when this is Home already. */
    fun homeSettings() {
        val ask = if (Build.VERSION.SDK_INT >= 29 && !isDefaultHome) getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME) else null
        if (ask == null || runCatching { homeRole.launch(ask) }.isFailure) homeList()
    }

    fun appSheet(key: String, fromHome: Boolean) {
        val pkg = AppRepo.pkgOf(key)
        val focus = pkg in config.distracting
        val name = labelOf(key)
        lifecycleScope.launch {
            // A shortcut would step round the focus pause, so a marked app offers none in Apps.
            val shortcuts = if (focus && !fromHome) emptyList() else withContext(Dispatchers.IO) { AppRepo.shortcuts(key) }
            val pinned = key in config.pinned
            sheet = SheetSpec(name, shortcuts.map { s -> s.label to { if (fromHome) { s.open(); screen = Screen.Home } else openFromApps(key, s) } } + listOfNotNull(
                (if (pinned) "Remove from Home" else "Add to Home") to {
                    val before = config.pinned
                    if (pinned) {
                        update { c -> c.copy(pinned = c.pinned - key) }
                        notice = Notice("$name is off Home", "Undo") { update { it.copy(pinned = before) } }
                    } else if (add { c -> c.copy(pinned = c.pinned + key) }) notice = Notice("$name is on Home")
                },
                if (fromHome) "Arrange Home apps" to { openSettings("pinned") } else null,
                (if (focus) "Stop the focus pause" else "Focus pause when opened from Apps") to {
                    update { c -> c.copy(distracting = if (focus) c.distracting - pkg else c.distracting + pkg) }
                },
                if (!fromHome) "Hide from Apps" to {
                    update { c -> c.copy(hidden = c.hidden + key) }
                    notice = Notice("$name is hidden", "Undo") { update { it.copy(hidden = it.hidden - key) } }
                } else null,
                "App info" to { AppRepo.info(key) },
                // Tonearm and News are part of this app: uninstalling one would take Home with it.
                if (AppRepo.find(key)?.system != true && pkg != packageName) "Uninstall" to { AppRepo.uninstall(this@MainActivity, key) } else null,
            ))
        }
    }
}

private const val CONFIGURE = 0x6a6c

// ── The tree ─────────────────────────────────────────────────────────────────

@Composable
fun Root(a: MainActivity) {
    val c = a.config.worn()
    val jk = Jkos.look
    val ink = remember(c.styling, c.color, c.scheme, jk) { c.ink(jk) }
    SideEffect { AppRepo.setStyle(c.icons, ink) }
    LaunchedEffect(ink) { a.paint(ink) }
    LaunchedEffect(ink, c.texture, c.matchWallpaper) { Wallpaper.sync(a, ink, c.texture, c.matchWallpaper) }
    LaunchedEffect(ink, c.texture, c.lock) { LockScreen.sync(a, ink, c.texture, LockArt.of(c.lock)) }

    // Always on: an unhandled Back finishes the activity, and Home would be rebuilt from nothing.
    BackHandler {
        when {
            a.sheet != null -> a.sheet = null
            a.crate -> a.crate = false
            a.screen == Screen.AddFavorite -> { a.screen = Screen.Home; a.crate = true }
            a.screen is Screen.Code -> a.screen = Screen.Drawer
            else -> a.screen = (a.screen as? Screen.Settings)?.let { settingsParent(it.page) }?.let { Screen.Settings(it) } ?: Screen.Home
        }
    }

    // The refresh flash: one inverted frame, then paper, as a panel does on a full repaint.
    var flash by remember { mutableIntStateOf(0) }
    LaunchedEffect(a.screen::class, c.flash) {
        if (!c.flash) return@LaunchedEffect
        flash = 1; delay(70); flash = 2; delay(60); flash = 0
    }

    CompositionLocalProvider(LocalInk provides ink, LocalVoice provides Voice.of(c.type), LocalFx provides c.fx) {
        Box(Modifier.fillMaxSize().background(ink.paper).glass(ink, c.glass)) {
            ScreenHost(updateTransition(a.screen, label = "screen"), c.transition, ink, c.texture) { s ->
                when (s) {
                    Screen.Home -> HomeScreen(a)
                    Screen.Drawer -> DrawerScreen(a)
                    Screen.AddFavorite -> AddScreen(a)
                    is Screen.Settings -> SettingsScreen(a, s.page)
                    is Screen.Pause -> PauseScreen(a, s)
                    is Screen.Code -> CodeView(s.label, s.lock, { a.screen = Screen.Drawer }) { a.openFromApps(s.key, s.shortcut, passed = true) }
                }
            }
            if (a.crate && a.screen == Screen.Home) CrateScreen(a)
            a.notice?.let { NoticeBar(it, Modifier.align(Alignment.BottomCenter)) { a.notice = null } }
            a.sheet?.let { Sheet(it) { a.sheet = null } }
            if (flash != 0) Box(Modifier.fillMaxSize().background(if (flash == 1) ink.ink else ink.paper))
        }
    }
}

/** A bottom sheet of options: no slide, it's simply there. */
@Composable
fun Sheet(spec: SheetSpec, dismiss: () -> Unit) {
    val ink = LocalInk.current
    Box(Modifier.fillMaxSize().background(if (ink.dark) Color.Black.copy(alpha = 0.55f) else ink.ink.copy(alpha = 0.28f)).tap(label = "Close", onClick = dismiss), contentAlignment = Alignment.BottomCenter) {
        Panel(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(14.dp).widthIn(max = 520.dp).pointerInput(Unit) { detectTapGestures { } }, padding = 0.dp) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) { Tape(spec.title) }
            Box(Modifier.fillMaxWidth().height(2.dp).background(ink.ink.copy(alpha = 0.82f)))
            // Scrolls when it's taller than the screen: large text, landscape, many shortcuts.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            spec.options.forEachIndexed { i, (label, act) ->
                if (i > 0) Perf(Modifier.padding(horizontal = 18.dp))
                Row(Modifier.fillMaxWidth().tap { dismiss(); act() }.padding(horizontal = 18.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(label, Modifier.weight(1f), size = 16.sp)
                    if (spec.selected != null) Led(i == spec.selected, color = ink.accent)
                }
            }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/** What just happened, and the way back from it. Gone by itself after five seconds. */
@Composable
fun NoticeBar(n: Notice, modifier: Modifier = Modifier, dismiss: () -> Unit) {
    val ink = LocalInk.current
    LaunchedEffect(n) { delay(5000); dismiss() }
    Row(
        modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(14.dp).widthIn(max = 520.dp).fillMaxWidth()
            .background(ink.ink, PanelShape).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(n.text, Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 15.dp), size = 15.sp, color = ink.onInk, maxLines = 2)
        n.action?.let { label ->
            T(label, Modifier.tap { dismiss(); n.act() }.padding(horizontal = 16.dp, vertical = 15.dp), size = 15.sp, color = ink.onInk,
                weight = FontWeight.SemiBold)
        }
    }
}

/** Focus: a pause before a distracting app, counted down in segment digits. */
@Composable
fun PauseScreen(a: MainActivity, s: Screen.Pause) {
    var left by remember(s) { mutableIntStateOf(a.config.focusDelay) }
    LaunchedEffect(s) { while (left > 0) { delay(1000); left-- } }
    PauseView(s.label, s.opens, left, { a.screen = Screen.Home }, { a.open(s.key) })
}

@Composable
fun PauseView(label: String, opens: Int, left: Int, notNow: () -> Unit, open: () -> Unit) {
    val ink = LocalInk.current
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Tape("Focus", color = ink.accent)
        Spacer(Modifier.height(22.dp))
        T("Open $label?", size = 30.sp, family = headingFace(), weight = FontWeight.SemiBold, fx = Fx.Press)
        Spacer(Modifier.height(8.dp))
        val nth = when { opens % 100 in 11..13 -> "th"; opens % 10 == 1 -> "st"; opens % 10 == 2 -> "nd"; opens % 10 == 3 -> "rd"; else -> "th" }
        T("$opens$nth time today", size = 14.sp, color = ink.muted)
        Spacer(Modifier.height(30.dp))
        if (LocalFx.current) BigTime(if (left > 0) left.toString() else "OK", 120)
        else T(if (left > 0) left.toString() else "OK", size = 120.sp, family = Type.clock(LocalInk.current.dark), weight = FontWeight.SemiBold,
            color = if (left > 0) ink.ink else ink.accent)
        Spacer(Modifier.height(30.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Key("Not now", primary = true, modifier = Modifier.weight(1f), onClick = notNow)
            Key("Open", enabled = left == 0, modifier = Modifier.weight(1f), onClick = open)
        }
    }
}

/** A hardware key: a bordered slab, filled with ink when it's the one to press. */
@Composable
fun Key(label: String, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val ink = LocalInk.current
    val fg = when { !enabled -> ink.faint; primary -> ink.onInk; else -> ink.ink }
    Box(
        modifier
            .background(if (primary && enabled) ink.ink else Color.Transparent, PanelShape)
            .border(2.dp, if (enabled) ink.ink else ink.faint, PanelShape)
            .then(if (enabled) Modifier.tap(onClick = onClick) else Modifier)
            .padding(vertical = 16.dp, horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        val v = LocalVoice.current
        T(label.uppercase(), size = 13.sp, color = if (primary && enabled && ink.dark) Color(0xFF15130F) else fg, weight = v.labelWeight,
            family = v.label, spacing = 2.sp, maxLines = 1)
    }
}
