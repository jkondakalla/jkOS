package net.jkos.launcher

import android.content.Intent
import android.graphics.Color as AColor
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.jkos.launcher.jkos.Auth
import net.jkos.launcher.jkos.Cited
import net.jkos.launcher.jkos.Jkos
import net.jkos.launcher.jkos.News
import net.jkos.launcher.jkos.NewsAccount
import net.jkos.launcher.jkos.NewsFrom
import net.jkos.launcher.jkos.Report
import net.jkos.launcher.jkos.Story

/** The parts of the paper: AngelOS's own names for them, and ours. */
internal val SECTIONS = listOf("top" to "Today", "following" to "Following", "world" to "World", "us" to "US", "politics" to "Politics",
    "business" to "Business", "tech" to "Tech", "science" to "Science", "health" to "Health", "sports" to "Sports", "culture" to "Culture")

/** Everything News draws: a plain value, so the screenshot test can build one. */
data class NewsModel(
    val section: String = "top", val stories: List<Story>? = null, val from: NewsFrom = NewsFrom.Nowhere, val signedIn: Boolean = false,
    val failed: Boolean = false, val account: NewsAccount? = null, val says: String? = null,
    val on: Boolean = true, val every: Int = 15, val following: Boolean = false, val now: Long = System.currentTimeMillis(),
)

/** One story, open: its report as soon as there is one. */
data class OpenStory(val story: Story, val report: Report? = null, val failed: Boolean = false)

interface NewsActions {
    fun back() {}
    fun section(id: String) {}
    fun open(s: Story) {}
    fun article(url: String) {}
    fun settings() {}
    fun retry() {}
    fun signIn() {}
    fun ticker(on: Boolean? = null, every: Int? = null, following: Boolean? = null) {}
    fun topics(l: List<String>) {}
    fun ai(on: Boolean) {}
}

/**
 * News: its own icon, its own card in Recents, inside this app, like Tonearm. The day's stories, each
 * written up by AngelOS with its sources, and every setting the news has, the headline on Home included.
 */
class NewsActivity : ComponentActivity() {
    private var config by mutableStateOf(Config())
    private var model by mutableStateOf(NewsModel())
    private var open by mutableStateOf<OpenStory?>(null)
    private var settings by mutableStateOf(false)
    private var list = LazyListState()
    private var listing: Job? = null
    private var reading: Job? = null
    private var readAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Auth.init(this); Jkos.warm(); Ticker.init(this)
        config = Prefs(this).load().worn()
        savedInstanceState?.let { settings = it.getBoolean("settings"); model = model.copy(section = it.getString("section", "top")) }
        setContent {
            val c = config
            CompositionLocalProvider(LocalInk provides c.ink(Jkos.look), LocalVoice provides Voice.of(c.type), LocalFx provides c.fx) {
                val ink = LocalInk.current
                BackHandler(settings || open != null) { actions.back() }
                Box(Modifier.fillMaxSize().glass(ink, c.glass).einkPanel(ink, c.texture)) {
                    val m = model.copy(signedIn = News.linked, on = Ticker.on, every = Ticker.every, following = Ticker.following)
                    val o = open
                    when {
                        settings -> NewsSettingsView(m, actions)
                        o != null -> StoryView(o, m.now, actions)
                        else -> NewsView(m, actions, list)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("settings", settings); outState.putString("section", model.section)
    }

    override fun onStart() {
        super.onStart()
        config = Prefs(this).load().worn()
        val dark = config.ink(Jkos.look).dark
        val bars = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        // Back from an article a minute later, the list stays as it was.
        if (model.stories == null || System.currentTimeMillis() - readAt > 10 * 60_000) load()
        open?.let { if (it.report?.state != "idle") read(it.story) }
    }

    override fun onStop() { super.onStop(); listing?.cancel(); reading?.cancel() }

    /** The list; and, for today's, the reports it is still short of. */
    private fun load() {
        listing?.cancel()
        val section = model.section
        model = model.copy(now = System.currentTimeMillis(), failed = false)
        listing = lifecycleScope.launch {
            if (News.linked) try {
                show(News.stories(section), NewsFrom.Angelos)
                runCatching { model = model.copy(account = News.account()) }.onFailure { if (it is CancellationException) throw it }
                if (section != "top") return@launch
                News.write()
                // The reports come in one after another: the list takes them up for a couple of minutes.
                repeat(14) {
                    if (model.stories.orEmpty().take(6).all { it.report }) return@launch
                    delay(9_000)
                    show(News.stories(section), NewsFrom.Angelos)
                }
                return@launch
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                if (model.from == NewsFrom.Angelos && !model.stories.isNullOrEmpty()) return@launch
            }
            try { show(News.wire(), NewsFrom.Wire) } catch (e: CancellationException) { throw e } catch (_: Exception) { model = model.copy(failed = true) }
        }
    }

    private fun show(l: List<Story>, from: NewsFrom) {
        readAt = System.currentTimeMillis()
        model = model.copy(stories = l, from = from, now = readAt, failed = false)
    }

    /** Asks for the report, then follows it being written. */
    private fun read(s: Story) {
        reading?.cancel()
        reading = lifecycleScope.launch {
            try {
                runCatching { News.write(s.id) }.onFailure { if (it is CancellationException) throw it }
                while (true) {
                    val r = News.report(s.id)
                    open = open?.takeIf { it.story.id == s.id }?.copy(report = r, failed = false) ?: return@launch
                    if (r.state == "idle") return@launch
                    delay(1_500)
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { open = open?.copy(failed = true) }
        }
    }

    private fun save(f: suspend () -> NewsAccount) {
        lifecycleScope.launch {
            try { model = model.copy(account = f(), says = null); News.again() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { model = model.copy(says = "AngelOS didn't save that") }
        }
    }

    private val actions = object : NewsActions {
        override fun back() {
            when {
                settings -> settings = false
                open != null -> { reading?.cancel(); open = null }
                else -> finish()
            }
        }
        override fun section(id: String) { if (id == model.section) return; model = model.copy(section = id, stories = null); list = LazyListState(); load() }
        override fun open(s: Story) { if (model.from == NewsFrom.Angelos) { open = OpenStory(s); read(s) } else article(s.url) }
        override fun article(url: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        override fun settings() { settings = true }
        override fun retry() { model = model.copy(stories = null); load() }
        override fun signIn() = Auth.beginSignIn(this@NewsActivity)
        override fun ticker(on: Boolean?, every: Int?, following: Boolean?) = Ticker.set(this@NewsActivity, on ?: Ticker.on, every ?: Ticker.every, following ?: Ticker.following)
        override fun topics(l: List<String>) = save { News.save(topics = l) }
        override fun ai(on: Boolean) = save { News.save(ai = on) }
    }
}

private fun ago(at: Long, now: Long): String = if (now - at < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString().lowercase()
private fun carried(s: Story) = if (s.sources > 1) "${s.source} and ${s.sources - 1} more" else s.source

@Composable
private fun NewsPage(title: String, back: String, act: NewsActions, side: @Composable () -> Unit = {}, body: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) { PageHeader(title, back, act::back, side = { side() }); body() }
}

@Composable
fun NewsView(m: NewsModel, act: NewsActions, state: LazyListState = remember { LazyListState() }) = NewsPage("News", "Close", act, side = {
    Box(Modifier.tap(onClick = act::settings).heightIn(min = 40.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) { T("Settings", size = 15.sp, weight = FontWeight.Medium) }
}) {
    val ink = LocalInk.current
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = underHeader() - 6.dp, bottom = aboveFoot())) {
        if (m.from == NewsFrom.Angelos || (m.signedIn && m.stories == null && !m.failed)) item(key = "sections") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 4.dp)) {
                SECTIONS.forEach { (id, name) ->
                    val on = id == m.section
                    Box(Modifier.option(on).tap { act.section(id) }.heightIn(min = 44.dp).padding(vertical = 5.dp)
                        .background(if (on) ink.ink else Color.Transparent, RoundedCornerShape(5.dp)).padding(horizontal = 12.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
                        T(name, size = 15.sp, maxLines = 1, color = if (on) ink.paper else ink.ink, weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
        if (m.from == NewsFrom.Wire && m.stories != null) item(key = "wire") {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp)) {
                Panel(padding = 0.dp) {
                    Spacer(Modifier.height(9.dp))
                    Say(if (m.signedIn) "Headlines straight from AP, Reuters, BBC and NPR. AngelOS isn't answering, so there are no written reports yet."
                        else "Headlines straight from AP, Reuters, BBC and NPR. Written reports come with your jkOS account.", small = true)
                    NavRow(if (m.signedIn) "Try AngelOS again" else "Sign in to jkOS", out = !m.signedIn) { if (m.signedIn) act.retry() else act.signIn() }
                }
            }
        }
        val l = m.stories
        when {
            m.failed -> item(key = "failed") { Column(Modifier.padding(20.dp)) { T("No news source answered. Check the connection.", size = 16.sp, color = ink.muted); Spacer(Modifier.height(14.dp)); Key("Try again", Modifier.fillMaxWidth(), onClick = act::retry) } }
            l == null -> item(key = "wait") { T("Getting the news", Modifier.padding(20.dp), size = 16.sp, color = ink.muted) }
            l.isEmpty() -> item(key = "none") { NothingHere(m, act) }
            else -> itemsIndexed(l, key = { _, s -> s.id }) { i, s ->
                Column(Modifier.fillMaxWidth().tap { act.open(s) }.padding(horizontal = 20.dp)) {
                    if (i > 0) Perf()
                    Spacer(Modifier.height(14.dp))
                    val lead = i == 0
                    T(s.title, Modifier.semantics { heading() }, size = if (lead) 26.sp else 19.sp, family = headingFace(), weight = FontWeight.SemiBold, lineHeight = if (lead) 31.sp else 24.sp, fx = Fx.Press)
                    if (s.summary.isNotBlank()) { Spacer(Modifier.height(6.dp)); T(s.summary, size = if (lead) 16.sp else 14.sp, lineHeight = if (lead) 23.sp else 20.sp, maxLines = if (lead) 7 else 3) }
                    Spacer(Modifier.height(7.dp))
                    T("${carried(s)} · ${ago(s.at, m.now)}", size = 13.sp, color = ink.muted, maxLines = 1)
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
    }
}

@Composable
private fun NothingHere(m: NewsModel, act: NewsActions) = Column(Modifier.padding(20.dp)) {
    val none = m.section == "following" && m.account?.topics.isNullOrEmpty()
    T(if (none) "Follow a topic, and its stories come here." else if (m.section == "following") "Nothing new on your topics." else "No stories here right now.", size = 16.sp, color = LocalInk.current.muted)
    if (none) { Spacer(Modifier.height(14.dp)); Key("Follow a topic", Modifier.fillMaxWidth(), primary = true, onClick = act::settings) }
}

/** A report's sources by name; each opens its article. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Sources(refs: List<Int>, cited: List<Cited>, act: NewsActions) {
    val named = refs.mapNotNull { n -> cited.firstOrNull { it.n == n } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        named.take(3).forEach { c ->
            Box(Modifier.tap(label = "${c.source}: ${c.title}. Opens the article") { act.article(c.url) }.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
                T(c.source, size = 13.sp, color = LocalInk.current.accent, weight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        if (named.size > 3) Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) { T("+${named.size - 3}", size = 13.sp, color = LocalInk.current.muted) }
    }
}

@Composable
fun StoryView(o: OpenStory, now: Long, act: NewsActions) = NewsPage("Report", "Back to the news", act) {
    val ink = LocalInk.current
    val r = o.report
    val s = r?.story ?: o.story
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = underHeader(), bottom = aboveFoot())) {
        T(s.title, Modifier.semantics { heading() }, size = 28.sp, family = headingFace(), weight = FontWeight.SemiBold, lineHeight = 33.sp, fx = Fx.Press)
        Spacer(Modifier.height(10.dp))
        val doing = when (r?.state) { "gathering" -> "Reading the coverage"; "waking", "waiting" -> "Waiting for your PC"; "writing" -> "Writing your report"; else -> null }
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("${if (s.sources == 1) "1 outlet" else "${s.sources} outlets"} · ${ago(s.at, now)}", size = 13.sp, color = ink.muted, maxLines = 1)
            if (doing != null) { Spacer(Modifier.width(14.dp)); Led(true, color = ink.accent); Spacer(Modifier.width(7.dp)); T(doing, size = 13.sp, color = ink.muted, maxLines = 1) }
        }
        Spacer(Modifier.height(14.dp))
        T(s.summary, size = 18.sp, lineHeight = 27.sp)
        r?.points?.forEach { (text, refs) ->
            Spacer(Modifier.height(14.dp)); Perf(); Spacer(Modifier.height(14.dp))
            T(text, size = 16.sp, lineHeight = 23.sp)
            Sources(refs, r.cited, act)
        }
        r?.quotes?.forEach { q ->
            Spacer(Modifier.height(18.dp))
            Column(Modifier.padding(start = 18.dp)) {
                T("“${q.text}”", size = 20.sp, family = headingFace(), lineHeight = 27.sp)
                Spacer(Modifier.height(4.dp))
                T(q.who, size = 13.sp, color = ink.muted)
                Sources(listOf(q.ref), r.cited, act)
            }
        }
        if (r != null && r.differ.isNotBlank()) Group("Where accounts differ") { Told(r.differ) }
        if (r != null && r.unclear.isNotBlank()) Group("Not known yet") { Told(r.unclear) }
        if (o.failed) { Spacer(Modifier.height(16.dp)); T("AngelOS isn't answering, so this is the headline alone.", size = 14.sp, color = ink.muted) }
        Spacer(Modifier.height(18.dp))
        Key("Read it at ${s.source}", Modifier.fillMaxWidth(), primary = true) { act.article(s.url) }
        if (r == null) return@Column
        Coverage(r, act)
        if (r.how != null) {
            Spacer(Modifier.height(14.dp))
            T(if (r.how == "written") "Written by your AI ${r.writtenAt?.let { ago(it, now) } ?: ""} from the sources named here. It can be wrong: open one to check." else "In the outlets' own words. No AI has summed this up.",
                Modifier.padding(horizontal = 4.dp), size = 13.sp, color = ink.muted, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun Told(text: String) = T(text, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), size = 16.sp, lineHeight = 23.sp)

@Composable
private fun Coverage(r: Report, act: NewsActions) = Group("All coverage") {
    var whole by rememberSaveable(r.story.id) { mutableStateOf(false) }
    (if (whole) r.coverage else r.coverage.take(4)).forEach { c -> NavRow(c.source, c.title, out = true) { act.article(c.url) } }
    if (!whole && r.coverage.size > 4) NavRow("${r.coverage.size - 4} more") { whole = true }
    if (r.left + r.center + r.right >= 3) Say("Estimated leaning of the outlets: ${r.left} left, ${r.center} center, ${r.right} right", small = true)
}

@Composable
fun NewsSettingsView(m: NewsModel, act: NewsActions) = NewsPage("News settings", "Back to the news", act) {
    val ink = LocalInk.current
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = underHeader(), bottom = aboveFoot())) {
        Group("On Home") {
            SwitchRow("Headline beside the date", m.on, "Tap it for the top stories") { act.ticker(on = !m.on) }
            if (m.on) {
                Segments("A new one every", listOf(15 to "15 min", 30 to "30 min", 60 to "Hour"), m.every) { act.ticker(every = it) }
                if (m.account != null) Segments("Taken from", listOf(false to "Top stories", true to "Your topics"), m.following) { act.ticker(following = it) }
            }
        }
        val a = m.account
        if (a != null) {
            Group("Topics you follow") {
                var draft by rememberSaveable { mutableStateOf("") }
                val add = { if (draft.isNotBlank()) { act.topics(a.topics + draft.trim().take(60)); draft = "" } }
                a.topics.forEach { t ->
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        T(t, Modifier.weight(1f), size = 16.sp, maxLines = 1, role = Role.Title, fx = Fx.Press)
                        GlyphKey("✕", "Stop following $t", color = ink.danger) { act.topics(a.topics - t) }
                    }
                }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Field(draft, "A topic, a place, a name", ImeAction.Done, add) { draft = it }
                    if (draft.isNotBlank()) { Spacer(Modifier.height(10.dp)); Key("Follow", Modifier.fillMaxWidth(), primary = true, onClick = add) }
                }
            }
            Group("Reports") {
                SwitchRow("Written by your AI", a.ai, if (!a.aiReady) "No AI is set up yet, so reports use the outlets' own sentences" else if (a.ai) "Opening News uses your PC's graphics card" else "Reports use the outlets' own sentences") { act.ai(!a.ai) }
            }
        }
        Group("Connection") {
            when {
                a != null -> Fact("AngelOS", "Connected", true)
                m.signedIn -> { Fact("AngelOS", "Not answering", false); Say("It writes the reports and keeps your topics. Until then the headlines come straight from AP, Reuters, BBC and NPR.", small = true) }
                else -> { Say("Written reports and topics to follow come with your jkOS account.", small = true); NavRow("Sign in to jkOS", out = true, onClick = act::signIn) }
            }
            Say("AP and Reuters headlines reach you through Google News, so their links pass through Google.", small = true)
            Say(if (a != null) "Photos come through AngelOS, so no outlet hears from this phone until you open an article." else "Photos come straight from BBC and NPR.", small = true)
        }
        m.says?.let { Spacer(Modifier.height(12.dp)); T(it, Modifier.padding(horizontal = 4.dp), size = 14.sp, color = ink.danger) }
    }
}
