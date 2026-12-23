package net.jkos.launcher

import android.content.Context
import android.content.SharedPreferences
import net.jkos.launcher.jkos.JkLook

/**
 * Every setting, as one immutable value. Read synchronously from SharedPreferences before the
 * first frame (a few hundred bytes from a file the OS already has in memory), so the home
 * screen draws in its final state on its first frame: no spinner, no reflow.
 */
data class Config(
    val styling: String = "journal", // journal (card and vinyl) | deck (a device's screen)
    val color: String = "", // light | dark | "" = as jkOS is
    val scheme: String = "jkos",
    val texture: Int = 1,
    val flash: Boolean = false,
    val icons: String = "glyph", // glyph | ink | color
    val type: String = "mono", // mono | jkos
    val lock: String = "hole", // which [LockArt] the lock screen wears, once it is asked to
    val transition: String = "slide", // slide | eink | off
    val glass: Boolean = true, // dark faces sit a layer below the glass
    val fx: Boolean = false, // jkOS text effects: letterpress on paper, halation on the tube
    val matchWallpaper: Boolean = true, // print the home wallpaper on the face's stock
    val columns: Int = 4,
    /** What Home shows under the masthead, in order. */
    val blocks: List<Block> = Block.BUILT_IN.map { Block(it) },
    val stats: List<String> = listOf("zone", "steps", "break"),
    val zone: String = "America/Chicago",
    val units: String = "both", // f | c | both
    val place: String = "", // "" = automatic, else "Name|lat|lon"
    val swipeUp: Boolean = true,
    val swipeDown: Boolean = true,
    val pager: Boolean = true,
    val appsCode: Boolean = true, // an app opened from Apps asks for a code first; Home never does
    val searchKeyboard: Boolean = false, // Apps opens with the keyboard up
    val focusDelay: Int = 10,
    val pinned: List<String> = emptyList(),
    val distracting: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
)

val Config.deck get() = styling == "deck"
fun Config.dark(jk: JkLook?) = if (color.isEmpty()) jk?.dark == true else color == "dark"
fun Config.ink(jk: JkLook?) = Looks.ink(Looks.face(deck, dark(jk)), scheme, jk)

/** As it is drawn: a Deck is a plain screen, so card grain, pressed type and the like stay with Journal. */
fun Config.worn() = if (deck) copy(type = "mono", fx = false, texture = 0, glass = false) else this

/** The styling and colour that stand for a face chosen before there were stylings. */
fun fromFace(face: String?): Pair<String, String> = when (face) {
    "moss" -> "deck" to "light"
    "kraft", "newsprint" -> "journal" to "light"
    "tube", "night" -> "journal" to "dark"
    else -> "journal" to ""
}

class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    fun load(): Config {
        val d = Config()
        val was = fromFace(sp.getString("face", null))
        return Config(
            styling = sp.getString("styling", was.first)!!,
            color = sp.getString("color", was.second)!!,
            scheme = sp.getString("scheme", d.scheme)!!,
            texture = sp.getInt("texture", d.texture),
            flash = sp.getBoolean("flash", d.flash),
            icons = sp.getString("icons", d.icons)!!,
            type = sp.getString("type", d.type)!!,
            glass = sp.getBoolean("underGlass", d.glass),
            fx = sp.getBoolean("fx", d.fx),
            matchWallpaper = sp.getBoolean("matchWallpaper", d.matchWallpaper),
            lock = sp.getString("lock", d.lock)!!,
            transition = sp.getString("transition", d.transition)!!,
            columns = sp.getInt("columns", d.columns),
            // Before blocks, switches said the same thing.
            blocks = sp.getString("blocks", null)?.split(',')?.mapNotNull(Block::parse) ?: d.blocks.filter { b ->
                val was = mapOf("today" to "showToday", "weather" to "showWeather")[b.kind]
                was == null || sp.getBoolean(was, true)
            },
            stats = sp.getString("stats", null)?.split(',')?.takeIf { it.size == 3 } ?: d.stats,
            zone = sp.getString("zone", d.zone)!!,
            units = sp.getString("units", d.units)!!,
            place = sp.getString("place", d.place)!!,
            swipeUp = sp.getBoolean("swipeUp", d.swipeUp),
            swipeDown = sp.getBoolean("swipeDown", d.swipeDown),
            pager = sp.getBoolean("pager", d.pager),
            appsCode = sp.getBoolean("appsCode", d.appsCode),
            searchKeyboard = sp.getBoolean("searchKeyboard", d.searchKeyboard),
            focusDelay = sp.getInt("focusDelay", d.focusDelay),
            pinned = sp.getString("pinned", "")!!.split('\n').filter { it.isNotBlank() },
            distracting = sp.getStringSet("distracting", emptySet())!!.toSet(),
            hidden = sp.getStringSet("hidden", emptySet())!!.toSet(),
        )
    }

    fun save(c: Config) {
        sp.edit()
            .putString("styling", c.styling).putString("color", c.color).putString("scheme", c.scheme).putInt("texture", c.texture).putBoolean("underGlass", c.glass)
            .putBoolean("flash", c.flash).putString("icons", c.icons).putString("type", c.type).putBoolean("fx", c.fx).putBoolean("matchWallpaper", c.matchWallpaper).putString("transition", c.transition).putString("lock", c.lock).putInt("columns", c.columns)
            .putString("blocks", c.blocks.joinToString(",") { it.encode() }).putString("stats", c.stats.joinToString(","))
            .putString("zone", c.zone).putString("units", c.units).putString("place", c.place)
            .putBoolean("swipeUp", c.swipeUp).putBoolean("swipeDown", c.swipeDown)
            .putBoolean("pager", c.pager).putBoolean("appsCode", c.appsCode).putBoolean("searchKeyboard", c.searchKeyboard).putInt("focusDelay", c.focusDelay)
            .putString("pinned", c.pinned.joinToString("\n"))
            .putStringSet("distracting", c.distracting).putStringSet("hidden", c.hidden)
            .apply()
    }

    val seeded: Boolean get() = sp.getBoolean("seeded", false)
    fun markSeeded() = sp.edit().putBoolean("seeded", true).apply()

    /** Home has said, once, that it can show what's playing. */
    val musicOffered: Boolean get() = sp.getBoolean("playingOffered", false)
    fun markMusicOffered() = sp.edit().putBoolean("playingOffered", true).apply()

    // Labels of pinned apps, so Home draws them before the package manager has answered.
    fun labels(): Map<String, String> =
        sp.getString("labels", "")!!.split('\n').mapNotNull { l ->
            val i = l.indexOf('\t'); if (i <= 0) null else l.substring(0, i) to l.substring(i + 1)
        }.toMap()

    fun saveLabels(m: Map<String, String>) =
        sp.edit().putString("labels", m.entries.joinToString("\n") { "${it.key}\t${it.value}" }).apply()

    /** Opens of a focus-guarded app today: shown on the pause screen. */
    fun bumpOpens(pkg: String, day: String): Int {
        val k = "opens:$pkg"
        val v = sp.getString(k, "")!!
        val n = if (v.startsWith("$day:")) v.substringAfter(':').toIntOrNull() ?: 0 else 0
        sp.edit().putString(k, "$day:${n + 1}").apply()
        return n + 1
    }

    fun raw(): SharedPreferences = sp
}
