package net.jkos.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Color as AColor
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import net.jkos.launcher.jkos.Auth
import net.jkos.launcher.jkos.Jkos
import net.jkos.launcher.tonearm.AppBridge
import net.jkos.launcher.tonearm.Deck
import net.jkos.launcher.tonearm.HealthLink
import net.jkos.launcher.tonearm.HubLink
import net.jkos.launcher.plex.Plex
import net.jkos.launcher.tonearm.Playing
import net.jkos.launcher.tonearm.Starter
import net.jkos.launcher.tonearm.Resume
import net.jkos.launcher.tonearm.Sessions
import net.jkos.launcher.tonearm.Watch
import net.jkos.launcher.tonearm.WatchState
import org.json.JSONObject
import java.util.Locale
import net.jkos.launcher.tonearm.Transport

/** Whether a watch is in reach. */
sealed interface Reach {
    data object Looking : Reach
    /** This phone has no Wear support to ask. */
    data object NoWear : Reach
    data class Found(val names: List<String>) : Reach
}

/** Everything Tonearm draws: a plain value, so the screenshot test can build one. */
data class TonearmModel(
    val playing: Playing? = null, val allowed: Boolean = true, val player: String? = null,
    val reach: Reach = Reach.Looking,
    val manifest: JSONObject? = null, val health: JSONObject? = null, val lesson: JSONObject? = null,
    /** Null while Plex's sign-in is still being read. */
    val plex: Boolean? = null, val plexWaiting: Boolean = false, val plexSays: String? = null,
    /** Each way to start a favorite: its name, how it stands, whether it works. */
    val ways: List<Triple<String, String, Boolean>> = emptyList(),
    val apps: List<String> = emptyList(), val now: Long = System.currentTimeMillis(),
)

interface TonearmActions {
    fun close() {}
    fun allow() {}
    fun appInfo() {}
    fun music(cmd: String) {}
    fun player() {}
    fun check() {}
    fun refreshFace() {}
    fun plexIn() {}
    fun plexOut() {}
    fun plexStop() {}
    fun tryAgain() {}
}

/**
 * Tonearm: its own icon, its own card in Recents, inside this app. It wears the launcher's look.
 * Only this screen talks to the watch from Home's process, and only while it is open; the listening
 * is done in :tonearm.
 */
class TonearmActivity : ComponentActivity() {
    private lateinit var deck: Deck
    private lateinit var watch: WatchState
    private var reach by mutableStateOf<Reach>(Reach.Looking)
    private var apps by mutableStateOf<List<String>>(emptyList())
    private var ways by mutableStateOf<List<Triple<String, String, Boolean>>>(emptyList())
    private var player by mutableStateOf<String?>(null)
    private var config by mutableStateOf(Config())
    private var now by mutableStateOf(System.currentTimeMillis())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Auth.init(this); Jkos.warm(); Plex.init(this)
        deck = Deck(this); watch = WatchState(this)
        config = Prefs(this).load().worn()
        setContent {
            val c = config
            CompositionLocalProvider(LocalInk provides c.ink(Jkos.look), LocalVoice provides Voice.of(c.type), LocalFx provides c.fx) {
                val ink = LocalInk.current
                Box(Modifier.fillMaxSize().glass(ink, c.glass).einkPanel(ink, c.texture)) {
                    TonearmView(TonearmModel(deck.now, deck.allowed, player, reach, watch.manifest, watch.health, watch.lesson,
                        Plex.signedIn, Plex.waiting, Plex.message, ways, apps, now), actions)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        config = Prefs(this).load().worn()
        val dark = config.ink(Jkos.look).dark
        val bars = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        watch.start()
    }

    /** Here, not in onStart: the person may be back from Android's page for notification access. */
    override fun onResume() { super.onResume(); deck.start(); check() }
    override fun onStop() { super.onStop(); deck.stop(); watch.stop() }

    private fun nameOf(pkg: String) = runCatching { packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)

    private fun check() {
        now = System.currentTimeMillis()
        apps = AppBridge.listeners(this).map(::nameOf)
        ways = if (deck.allowed && packageManager.getLaunchIntentForPackage(Sessions.PLEXAMP) != null) Starter.report(this) else emptyList()
        player = Resume.any(this)?.let(::nameOf)
        lifecycleScope.launch {
            reach = Watch.connected(this@TonearmActivity)?.let { Reach.Found(it) } ?: Reach.NoWear
            if ((reach as? Reach.Found)?.names.isNullOrEmpty()) return@launch
            HubLink.hello(this@TonearmActivity)
            HealthLink.pull(this@TonearmActivity)
        }
    }

    private val actions = object : TonearmActions {
        override fun close() = finish()
        override fun allow() = askForMusic(this@TonearmActivity)
        override fun appInfo() { runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) } }
        override fun music(cmd: String) = musicCommand(this@TonearmActivity, cmd)
        override fun player() = openPlayer(this@TonearmActivity, deck.now?.pkg)
        override fun check() { reach = Reach.Looking; this@TonearmActivity.check() }
        override fun refreshFace() { lifecycleScope.launch { HubLink.refresh(this@TonearmActivity) } }
        override fun plexIn() = Plex.signIn(this@TonearmActivity)
        override fun plexOut() = Plex.signOut()
        override fun plexStop() = Plex.stopWaiting()
        override fun tryAgain() { Starter.forget(this@TonearmActivity); this@TonearmActivity.check() }
    }
}

/** Android's own page for notification access; the person decides there. */
fun askForMusic(c: Context) {
    val all = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    val ours = if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, Sessions.listener(c).flattenToString()) else all
    runCatching { c.startActivity(ours) }.recoverCatching { c.startActivity(all) }
}

fun musicCommand(c: Context, cmd: String) = when (cmd) {
    "next" -> Transport.next(c); "previous" -> Transport.previous(c); else -> Transport.toggle(c)
}

fun openPlayer(c: Context, pkg: String?) {
    (pkg ?: Resume.any(c))?.let { c.packageManager.getLaunchIntentForPackage(it) }?.let { runCatching { c.startActivity(it) } }
}

@Composable
fun TonearmView(m: TonearmModel, act: TonearmActions) {
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
            PageHeader("Tonearm", "Close", act::close)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = underHeader(), bottom = aboveFoot())) {
                OnTheRecord(m, act)
                PlexGroup(m, act)
                WatchGroup(m, act)
                HealthGroup(m)
                LessonGroup(m)
                AppsGroup(m)
            }
        }
    }
}

@Composable
internal fun Say(text: String, small: Boolean = false) = T(text, Modifier.padding(horizontal = 16.dp, vertical = 5.dp), size = if (small) 13.sp else 15.sp,
    color = LocalInk.current.muted, lineHeight = if (small) 18.sp else 21.sp)

@Composable
private fun OnTheRecord(m: TonearmModel, act: TonearmActions) = Group("On the record") {
    val p = m.playing
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Record(p?.art, p?.playing == true, 156.dp, Modifier.padding(start = 26.dp))
        Spacer(Modifier.height(16.dp))
        T(p?.title ?: if (m.allowed) "Nothing playing" else "Nothing on the record", size = 20.sp, maxLines = 1, role = Role.Title, weight = FontWeight.SemiBold, fx = Fx.Press)
        Spacer(Modifier.height(3.dp))
        val under = when {
            p != null -> listOf(p.artist, p.app).filter { it.isNotBlank() }.joinToString(" · ")
            !m.allowed -> "Tonearm can't see what's playing yet"
            else -> m.player ?: "Needs Plexamp or Audible"
        }
        T(under, size = 14.sp, maxLines = 1, color = LocalInk.current.muted)
        if (m.allowed && (p != null || m.player != null)) Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(20.dp)) {
            if (p != null) TransportKey(Press.Previous, 18.dp) { act.music("previous") }
            TransportKey(if (p?.playing == true) Press.Pause else Press.Play, 24.dp) { act.music("toggle") }
            if (p != null) TransportKey(Press.Next, 18.dp) { act.music("next") }
        }
    }
    if (!m.allowed) {
        Say("Android calls this notification access. Tonearm uses it to see and control Plexamp and Audible, and reads no notifications.")
        Key("Allow", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), primary = true, onClick = act::allow)
        NavRow("The switch is greyed out?", "Open App info, then the menu: Allow restricted settings", out = true, onClick = act::appInfo)
    } else if (p != null || m.player != null) NavRow("Open ${p?.app ?: m.player}", out = true, onClick = act::player)
}

/** Where favorites come from, and how Plexamp has taken them so far. */
@Composable
private fun PlexGroup(m: TonearmModel, act: TonearmActions) = Group("Favorites") {
    if (m.plex == true) {
        Fact("Plex", "Signed in", true)
        NavRow("Sign out of Plex", "Ends it at Plex too. Your favorites stay", onClick = act::plexOut)
    } else PlexSignIn(m.plexWaiting, null, act::plexIn, act::plexStop)
    m.plexSays?.let { Say(it, small = true) }
    if (m.ways.isEmpty()) return@Group
    Spacer(Modifier.height(6.dp))
    Say("Plexamp doesn't document how to start an album from outside. A favorite tries these and keeps to the one that works.", small = true)
    m.ways.forEach { (name, state, ok) -> Fact(name, state, ok) }
    NavRow("Forget what was tried", onClick = act::tryAgain)
}

private fun ago(at: Long, now: Long): String = if (now - at < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString().lowercase()

@Composable
private fun WatchGroup(m: TonearmModel, act: TonearmActions) = Group("Watch") {
    val names = (m.reach as? Reach.Found)?.names
    val man = m.manifest
    when {
        m.reach is Reach.Looking -> Say("Looking for your watch")
        m.reach is Reach.NoWear -> Say("This phone isn't set up for a watch. Pair it in the watch's own app first.")
        names.isNullOrEmpty() -> Say("No watch in reach")
        else -> {
            Fact(names.joinToString(), "In reach", true)
            if (man == null) Say("It hasn't answered. This Tonearm needs the watch app made with it; the older one can't hear it.")
        }
    }
    if (man != null) {
        val mods = man.optJSONArray("modules")
        for (i in 0 until (mods?.length() ?: 0)) mods?.optJSONObject(i)?.let {
            val ready = it.optBoolean("ready")
            Fact(title(it.optString("id")), if (ready) "Ready" else "Needs access on the watch", ready)
        }
        Say("Tonearm ${man.optString("app")} on the watch, heard ${ago(man.optLong("heard_at_ms"), m.now)}", small = true)
    }
    NavRow("Check again", onClick = act::check)
    if (man != null && !names.isNullOrEmpty()) NavRow("Refresh the watch face", onClick = act::refreshFace)
}

/** A name and how it stands. */
@Composable
internal fun Fact(name: String, state: String, ok: Boolean) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Led(ok)
        Spacer(Modifier.width(10.dp))
        T(name, Modifier.weight(1f), size = 16.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
        T(state, size = 14.sp, color = LocalInk.current.muted, maxLines = 1)
    }

@Composable
private fun HealthGroup(m: TonearmModel) = Group("Health") {
    val h = m.health
    if (h == null) { Say("Steps and heart rate show here once the watch sends them"); return@Group }
    fun n(k: String) = if (h.has(k)) h.optInt(k) else null
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        listOf(
            "Steps" to n("steps")?.let { "%,d".format(it) }, "Heart" to n("bpm")?.takeIf { it > 0 }?.toString(),
            "Calories" to n("kcal")?.let { "%,d".format(it) }, "km" to n("distance_m")?.let { "%.1f".format(Locale.getDefault(), it / 1000f) },
        ).forEach { (name, v) ->
            Column(Modifier.weight(1f)) {
                Eyebrow(name)
                Spacer(Modifier.height(3.dp))
                T(v ?: "—", size = 21.sp, weight = FontWeight.Medium, maxLines = 1, role = Role.Readout, fx = Fx.Press)
            }
        }
    }
    h.optLong("updated_at_ms").takeIf { it > 0 }?.let { Say("From the watch, ${ago(it, m.now)}", small = true) }
}

@Composable
private fun LessonGroup(m: TonearmModel) = Group("Chinese lessons") {
    Say("The watch shows a sample lesson until the learning program is made")
    m.lesson?.let { Fact("Started on the watch", ago(it.optLong("heard_at_ms"), m.now), true) }
}

@Composable
private fun AppsGroup(m: TonearmModel) = Group("Your own apps") {
    if (m.apps.isEmpty()) Say("Apps you sign with this app's key can talk to the watch through it. None yet.")
    else m.apps.forEach { Fact(it, "Listening", true) }
}

private fun title(id: String) = when (id) { "lesson" -> "Chinese lessons"; else -> id.replaceFirstChar { it.uppercase() } }
