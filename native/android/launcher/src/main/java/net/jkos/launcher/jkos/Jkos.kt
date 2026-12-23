package net.jkos.launcher.jkos

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** One of today's BeigeBoard items, as Home's Today panel shows it. */
data class BoardItem(val id: Long, val title: String, val kind: String, val time: String?, val end: String?, val done: Boolean) {
    val checkable: Boolean get() = kind != "event"
}

/** The person's suite look (`preferences.theme`: the flat { mode, primary, secondary }). */
data class JkLook(val dark: Boolean, val primary: String, val secondary: String)

/**
 * What the launcher reads from jkOS: today's BeigeBoard items and the person's look.
 *
 * Reaches BeigeBoard's API at the derived base only (`${base}/api/…`, shell.xml), and jkAuth's
 * own `/auth/profile`. Each answer is kept sealed (SessionStore.writePref) so Home draws the last
 * known day before the network answers — and forgotten on sign-out.
 */
object Jkos {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var today by mutableStateOf<List<BoardItem>>(emptyList()); private set
    var look by mutableStateOf<JkLook?>(null); private set
    /** False until BeigeBoard has answered at least once on this install (or the cache had a day). */
    var loaded by mutableStateOf(false); private set
    var offline by mutableStateOf(false); private set
    /** The suite's one AI switch (`preferences.ai.enabled`). */
    internal var ai = true; private set

    private val board get() = BearerClient("beigeboard") { "${Auth.config.apiBases.getValue("beigeboard")}/api/" }
    private val account get() = BearerClient("jkAuth") { "${Auth.config.authOrigin}/auth/" }

    private val canBoard: Boolean get() = "beigeboard" in Auth.config.apiBases && (Auth.aud.isEmpty() || "beigeboard" in Auth.aud)

    /** Reads the sealed cache. Call after Auth.init, before the first frame. */
    fun warm() {
        if (Auth.user == null) return
        val day = LocalDate.now().toString()
        runCatching {
            Auth.store.readPref("today")?.let { JSONObject(it) }?.takeIf { it.optString("day") == day }?.let {
                today = parseItems(it.getJSONArray("items"), day)
                loaded = true
            }
        }
        ai = Auth.store.readPref("ai") != "off"
        runCatching { Auth.store.readPref("look")?.let { look = parseLook(JSONObject(it)) } }
    }

    fun clear() { News.clear(); ai = true; today = emptyList(); look = null; loaded = false; offline = false; ticking.clear() }

    private var day = LocalDate.now()

    /** After midnight, yesterday's list goes at once: it must not pass for today's while offline. */
    fun rollover() {
        val d = LocalDate.now()
        if (d == day) return
        day = d; today = emptyList(); loaded = false
    }

    /** Ticks BeigeBoard hasn't confirmed yet: laid over any answer that was already on its way. */
    private val ticking = HashMap<Long, Boolean>()

    /** Only today's rows are kept, never the whole board. */
    private suspend fun keep(items: List<BoardItem>, day: String) {
        val rows = JSONArray(items.map { JSONObject().put("id", it.id).put("title", it.title).put("kind", it.kind)
            .put("scheduled_time", it.time ?: JSONObject.NULL).put("scheduled_end", it.end ?: JSONObject.NULL)
            .put("completed", it.done).put("due_date", day) })
        withContext(Dispatchers.IO) { Auth.store.writePref("today", JSONObject().put("day", day).put("items", rows).toString()) }
    }

    fun refresh() {
        rollover()
        if (Auth.user == null) return
        scope.launch {
            val day = LocalDate.now().toString()
            if (canBoard) {
                runCatching {
                    withContext(Dispatchers.IO) { JSONArray(board.call("GET", "${Auth.config.apiBases.getValue("beigeboard")}/api/items").text) }
                }.onSuccess { all ->
                    // Signed out, or past midnight, while this was on its way: not ours to show.
                    if (Auth.user == null || day != LocalDate.now().toString()) return@onSuccess
                    today = parseItems(all, day).map { i -> ticking[i.id]?.let { i.copy(done = it) } ?: i }
                    loaded = true; offline = false
                    keep(today, day)
                }.onFailure { if (it is SignedOutException) clear() else offline = true }
            }
            runCatching {
                withContext(Dispatchers.IO) { JSONObject(account.call("GET", "${Auth.config.authOrigin}/auth/profile").text) }
            }.onSuccess { p ->
                val on = p.optJSONObject("preferences")?.optJSONObject("ai")?.opt("enabled") != false
                if (on != ai) { ai = on; withContext(Dispatchers.IO) { Auth.store.writePref("ai", if (on) "on" else "off") } }
                val t = p.optJSONObject("preferences")?.optJSONObject("theme")
                if (t != null) {
                    val pair = if (t.has("primary")) t else t.optJSONObject("dark") ?: t
                    val l = JkLook(t.optString("mode") == "dark", hex(pair.optString("primary")) ?: "#ffb000", hex(pair.optString("secondary")) ?: "#4ecdc4")
                    look = l
                    withContext(Dispatchers.IO) {
                        Auth.store.writePref("look", JSONObject().put("dark", l.dark).put("primary", l.primary).put("secondary", l.secondary).toString())
                    }
                }
            }
        }
    }

    /** Tick a task off (or back on) from Home: shown at once, put back (and [failed] told) if BeigeBoard refuses. */
    fun toggle(item: BoardItem, failed: () -> Unit) {
        if (!item.checkable || item.id in ticking) return
        val want = !item.done
        fun show(done: Boolean) { today = today.map { if (it.id == item.id) it.copy(done = done) else it } }
        ticking[item.id] = want
        show(want)
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    board.call("PATCH", "${Auth.config.apiBases.getValue("beigeboard")}/api/items/${item.id}",
                        JSONObject().put("completed", want).toString())
                }
            }.onSuccess {
                ticking.remove(item.id)
                if (Auth.user != null) keep(today, LocalDate.now().toString())
            }.onFailure {
                ticking.remove(item.id)
                if (it is SignedOutException) clear() else show(item.done)
                failed()
            }
        }
    }

    private fun hex(s: String?): String? = s?.trim()?.takeIf { Regex("^#[0-9a-fA-F]{6}$").matches(it) }

    private fun parseLook(o: JSONObject) = JkLook(o.getBoolean("dark"), o.getString("primary"), o.getString("secondary"))

    private fun JSONObject.str(k: String): String? = if (isNull(k) || !has(k)) null else optString(k).takeIf { it.isNotBlank() }

    private fun bool(v: Any?): Boolean = when (v) { is Boolean -> v; is Number -> v.toInt() != 0; else -> false }

    /** Anything due or ending today, timed first (as ORDECK's selectToday), routines excluded. */
    private fun parseItems(a: JSONArray, day: String): List<BoardItem> = (0 until a.length()).mapNotNull { i ->
        val o = a.getJSONObject(i)
        if (o.str("due_date") != day && o.str("end_date") != day) return@mapNotNull null
        val kind = o.str("kind") ?: "task"
        if (kind == "routine" || kind == "goal") return@mapNotNull null
        BoardItem(o.getLong("id"), o.optString("title", ""), kind, o.str("scheduled_time")?.take(5), o.str("scheduled_end")?.take(5), bool(o.opt("completed")))
    }.sortedBy { it.time ?: "99" }
}
