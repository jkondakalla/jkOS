package net.jkos.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Pixel glyphs: '#' is ink, '+' is the glyph's hue, '*' its second hue, r o y g t b v name a
// pigment outright (for an official multi-colour mark), anything else is paper.
// 16×16, drawn on whole device pixels so they stay crisp at any density.

object Glyphs {
    private fun g(vararg rows: String): List<String> = rows.map { it.padEnd(16, '.').take(16) }

    val phone = g(
        "................",
        "................",
        "...##########...",
        "..############..",
        ".####++++++####.",
        ".###..####..###.",
        ".....######.....",
        "....##++++##....",
        "...##+####+##...",
        "..##++#..#++##..",
        "..##++####++##..",
        "..##++++++++##..",
        "..############..",
        "................",
    )
    val message = g(
        "................",
        "................",
        ".##############.",
        ".#++++++++++++#.",
        ".#+##########+#.",
        ".#++++++++++++#.",
        ".#+########+++#.",
        ".#++++++++++++#.",
        ".#+######+++++#.",
        ".#++++++++++++#.",
        ".##############.",
        "..###...........",
        "..##............",
        "..#.............",
    )
    val chat = g(
        "................",
        "....########....",
        "..###++++++###..",
        ".##++++++++++##.",
        ".#++##++++++++#.",
        "##++##+++++++++#",
        "#+++###++++++++#",
        "#++++###+++++++#",
        "#+++++####+##++#",
        "#++++++#######+#",
        ".#++++++++##++#.",
        ".##++++++++++##.",
        "###+#######++#..",
        "##...........#..",
    )
    // WhatsApp: a round bubble, tail bottom left, its handset knocked out in paper and outlined
    // in ink (earpiece top left, mouthpiece bottom right), centred in the round of the bubble.
    val whatsapp = g(
        ".....######.....",
        "...##++++++##...",
        "..#++++++++++#..",
        ".#++##++++++++#.",
        ".#+#..#+++++++#.",
        "#++#..#++++++++#",
        "#+++#.#++++++++#",
        "#+++#..#++##+++#",
        "#++++#..##..#++#",
        "#+++++#.....#++#",
        ".#+++++#####+++#",
        ".#++++++++++++#.",
        "#++++++++++++#..",
        "#++##+++++++#...",
        "####..######....",
        "................",
    )
    // Camera: a rangefinder recreated pixel for pixel from a reference icon: cream top plate and
    // silver trim become paper, the leather ochre ('y'), the stitching and lugs orange ('o'), and a
    // ringed lens with ink glass and a catch-light.
    val camera = g(
        "................",
        "................",
        "..........####..",
        "################",
        "#..............#",
        "#.###..........#",
        "################",
        "#yyooyy#....#yy#",
        "#yyyyy#.####.#y#",
        "#yyyyy#.#.##.#y#",
        "#yyyyy#.####.#y#",
        "#yyyyy#.####.#y#",
        "#y#yyyy#....#yy#",
        "#oyyyyyy####yoy#",
        "################",
        "................",
    )
    val browser = g(
        "................",
        ".....######.....",
        "...##+#++#+##...",
        "..#++#++++#++#..",
        ".#++#++++++#++#.",
        ".##############.",
        "#+++#++++++#+++#",
        "#+++#++++++#+++#",
        "#+++#++++++#+++#",
        ".##############.",
        ".#++#++++++#++#.",
        "..#++#++++#++#..",
        "...##+#++#+##...",
        ".....######.....",
    )
    val mail = g(
        "................",
        "................",
        "................",
        ".##############.",
        ".###++++++++###.",
        ".#+##++++++##+#.",
        ".#++##++++##++#.",
        ".#+++##++##+++#.",
        ".#++++####++++#.",
        ".#++++++++++++#.",
        ".#++++++++++++#.",
        ".##############.",
    )
    val map = g(
        "................",
        "......####......",
        ".....#++++#.....",
        "....#++##++#....",
        "....#+#..#+#....",
        "....#++##++#....",
        ".....#++++#.....",
        ".....#++++#.....",
        "......#++#......",
        "..####.##.####..",
        ".#++++#..#++++#.",
        ".#+++++##+++++#.",
        ".##############.",
    )
    val music = g(
        "................",
        "......#########.",
        "......#########.",
        "......##+++++##.",
        "......#.......#.",
        "......#.......#.",
        "......#.......#.",
        "......#.......#.",
        "......#....####.",
        "...####...#####.",
        "..#####...#++##.",
        "..#++##....###..",
        "...###..........",
    )
    val video = g(
        "................",
        "................",
        ".##############.",
        ".#++++++++++++#.",
        ".#++++##++++++#.",
        ".#++++###+++++#.",
        ".#++++####++++#.",
        ".#++++###+++++#.",
        ".#++++##++++++#.",
        ".#++++++++++++#.",
        ".##############.",
        "......####......",
        "....########....",
    )
    val calendar = g(
        "................",
        "...#......#.....",
        ".##############.",
        ".#++++++++++++#.",
        ".##############.",
        ".#............#.",
        ".#.##.##.##...#.",
        ".#............#.",
        ".#.##.##.++.#.#.",
        ".#.......++...#.",
        ".#.##.##.##...#.",
        ".#............#.",
        ".##############.",
    )
    val clock = g(
        ".....######.....",
        "...##++++++##...",
        "..#++++##++++#..",
        ".#++++++++++++#.",
        ".#+++#++++++++#.",
        "#+++++#++++#+++#",
        "#+++++#+++#++++#",
        "#+#++++###+++#+#",
        "#+#++++##++++#+#",
        "#++++++++++++++#",
        "#++++++++++++++#",
        ".#++++++++++++#.",
        ".#++++++++++++#.",
        "..#++++##++++#..",
        "...##++++++##...",
        ".....######.....",
    )
    val settings = g(
        "................",
        "......####......",
        "..##..#++#..##..",
        "..#+###++###+#..",
        "...#++++++++#...",
        ".###+++##+++###.",
        ".#++++#..#++++#.",
        ".#++++#..#++++#.",
        ".###+++##+++###.",
        "...#++++++++#...",
        "..#+###++###+#..",
        "..##..#++#..##..",
        "......####......",
    )
    val photos = g(
        "................",
        "................",
        ".##############.",
        ".#............#.",
        ".#........##..#.",
        ".#.......#++#.#.",
        ".#........##..#.",
        ".#....#.......#.",
        ".#...#+#...#..#.",
        ".#..#+++#.#+#.#.",
        ".#.#+++++#+++##.",
        ".##############.",
    )
    val spark = g(
        "................",
        "......#.........",
        "......#.........",
        ".....###........",
        ".....###........",
        "...#######......",
        ".###########....",
        "...#######......",
        ".....###........",
        ".....###....+...",
        "......#....+++..",
        "......#.....+...",
    )
    // Claude: an uneven burst of single-pixel rays round a small core. (Its 16 px favicon,
    // traced, came out a splat: the rays are anti-aliased to mush at that size.)
    val claude = g(
        ".......+........",
        "....+..+........",
        "....+..+...+....",
        "..+..+.+..+.....",
        "...+.+.+..+.....",
        "....+.++.+...++.",
        ".....++++..++...",
        "++++..+++++.....",
        "....+++++++.....",
        ".....++++..+++++",
        "...++.++.+......",
        ".++..+.+..+.....",
        ".....+..+..+....",
        "....+...+...+...",
        "....+...+.......",
        "........+.......",
    )
    // Firefox: traced from Firefox's own 16×16 icon (browser/branding/official/default16.png in
    // Mozilla's source), its fox the hue and its globe the second hue ('*'), with ink at the
    // silhouette and where the fox wraps the globe.
    val firefox = g(
        ".........##.....",
        "........#++#....",
        "........#++#....",
        "..#.##..#+++##..",
        ".#+#++####++++#.",
        ".#++++#***#+++#.",
        "#++++++#**#++++#",
        "#++++###***#+++#",
        "#+++#******#+++#",
        "#+++#******#+++#",
        "#++++#****#++++#",
        ".#++++####++++#.",
        ".#++++++++++++#.",
        "..#++++++++++#..",
        "...##++++++##...",
        ".....######.....",
    )
    // Chrome and Gmail: traced from Google's own 16×16 icons (google.com/chrome's
    // favicon-16x16.png, Gmail's gmail.ico), each colour snapped to the nearest pigment, with
    // ink at the silhouette. YouTube: its wide rounded tile and paper play triangle, redrawn
    // (the favicon traced to an oval).
    val chrome = g(
        ".....######.....",
        "...##rrrrrr##...",
        "..#rrrrrrrrrr#..",
        ".#rrrr####rrrr#.",
        ".#rrr#....#####.",
        "##rr#.####.#yyy#",
        "#g##.#bbbb#.#yy#",
        "#gg#.#bbbb#.#yy#",
        "#gg#.#bbbb#.#yy#",
        "#gg#.#bbbb#.#yy#",
        "#ggg#.####.#yyy#",
        ".#ggg#....#yyy#.",
        ".#gggg####yyyy#.",
        "..#ggggg#yyyy#..",
        "...##gg#yyy##...",
        ".....######.....",
    )
    val youtube = g(
        "................",
        "................",
        "................",
        "..############..",
        ".#rrrrrrrrrrrr#.",
        "#rrrrr..rrrrrrr#",
        "#rrrrr...rrrrrr#",
        "#rrrrr....rrrrr#",
        "#rrrrr....rrrrr#",
        "#rrrrr...rrrrrr#",
        "#rrrrr..rrrrrrr#",
        ".#rrrrrrrrrrrr#.",
        "..############..",
        "................",
        "................",
        "................",
    )
    val gmail = g(
        "................",
        "................",
        "................",
        ".###........###.",
        ".#rr#......#yy#.",
        ".#rrr##..##ryy#.",
        ".#brrrr##rrryg#.",
        ".#bb#rrrrrr#gg#.",
        ".#b#.##rr##.#g#.",
        ".#b#...##...#g#.",
        ".#b#........#g#.",
        ".#b#........#g#.",
        ".###........###.",
        "................",
        "................",
        "................",
    )
    val store = g(
        "................",
        "......####......",
        ".....#....#.....",
        ".....#....#.....",
        "..############..",
        "..#++++++++++#..",
        "..#++######++#..",
        "..#++#++++#++#..",
        "..#++#++++#++#..",
        "..#++######++#..",
        "..#++++++++++#..",
        "..############..",
    )
    val folder = g(
        "................",
        "................",
        ".#####..........",
        ".#+++#####......",
        ".##############.",
        ".#++++++++++++#.",
        ".#++++++++++++#.",
        ".#++++++++++++#.",
        ".#++++++++++++#.",
        ".#++++++++++++#.",
        ".##############.",
    )
    val note = g(
        "................",
        "..##########....",
        "..#++++++++##...",
        "..#+######+#+#..",
        "..#++++++++####.",
        "..#+########+#..",
        "..#+++++++++#...",
        "..#+########+#..",
        "..#+++++++++#...",
        "..#+######++#...",
        "..#+++++++++#...",
        "..###########...",
    )
    val person = g(
        "................",
        "......####......",
        ".....#++++#.....",
        "....#++++++#....",
        "....#++++++#....",
        "....#++++++#....",
        ".....#++++#.....",
        "......####......",
        "...##########...",
        "..#++++++++++#..",
        ".#++++++++++++#.",
        ".##############.",
    )
    /** Plexamp: a record on the platter, tonearm resting on it. */
    // Plexamp: a record with its tonearm (Plexamp is the music player).
    val plexamp = g(
        "..............##",
        "....######...#+#",
        "..##++++++##.#+#",
        ".#++######++##+.",
        ".#+##++++##+##..",
        "#+#++####++###..",
        "#+#+##..##+##+#.",
        "#+#+#.##.#+#+#..",
        "#+#+##..##+#+#..",
        "#+#++####++#+#..",
        ".#+##++++##+#...",
        ".#++######++#...",
        "..##++++++##....",
        "....######......",
    )
    // Tonearm: a record on its deck, the arm across it from the corner.
    val tonearm = g(
        "................",
        "....#####...###.",
        "..##+++++##.#w#.",
        ".#+++++++++####.",
        ".#+++###+++#.#..",
        "#+++#***#+++##..",
        "#++#*****#++##..",
        "#++#**#**#++#...",
        "#++#*****#+##...",
        "#+++#***#+###...",
        ".#+++###++##....",
        ".#+++++++++#....",
        "..##+++++##.....",
        "....#####.......",
    )
    // News: a folded paper, its headline, its picture and its columns.
    val news = g(
        "................",
        ".############...",
        ".#wwwwwwwwww#...",
        ".#w########w###.",
        ".#wwwwwwwwww#+#.",
        ".#w****w###w#+#.",
        ".#w****wwwww#+#.",
        ".#w****w###w#+#.",
        ".#wwwwwwwwww#+#.",
        ".#w########w#+#.",
        ".#wwwwwwwwww#+#.",
        ".#w#####w##w###.",
        ".#wwwwwwwwww##..",
        ".############...",
    )
    // Plex: the bold curved chevron of Plex's mark, without its dark tile; the record above
    // keeps Plexamp apart from it.
    val plex = g(
        "................",
        "...#####........",
        "...#yyyy#.......",
        "...##yyyy#......",
        "....##yyyy#.....",
        ".....##yyyy#....",
        "......##yyyy#...",
        ".......#yyyyy#..",
        ".......#yyyyy#..",
        "......##yyyy#...",
        ".....##yyyy#....",
        "....##yyyy#.....",
        "...##yyyy#......",
        "...#yyyy#.......",
        "...#####........",
        "................",
    )
    val calc = g(
        "................",
        "...##########...",
        "...#++++++++#...",
        "...#+######+#...",
        "...#++++++++#...",
        "...#+##+##+##...",
        "...#++++++++#...",
        "...#+##+##+##...",
        "...#++++++++#...",
        "...#+##+##+##...",
        "...#++++++++#...",
        "...##########...",
    )

    /** The glyph for a package, or null to fall back on the app's own icon, dithered. */
    fun forPackage(pkg: String, label: String): List<String>? {
        val p = pkg.lowercase()
        val l = label.lowercase()
        return when {
            l == "tonearm" -> tonearm
            l == "news" -> news
            p.contains("plexamp") -> plexamp
            p.contains("plexapp") -> plex
            p.contains("youtube.music") || p.contains("spotify") ||
                p.contains("music") || p.contains("tidal") || p.contains("qobuz") || p.contains("kouros") -> music
            p.contains("youtube") -> youtube
            p.contains("netflix") || p.contains("plexapp") || p.contains("twitch") ||
                p.contains("video") || p.contains("jellyfin") -> video
            p.contains("whatsapp") -> whatsapp
            p.contains("telegram") || p.contains("discord") || p.contains("slack") ||
                p.contains("facebook.orca") -> chat
            p.contains("messaging") || p.contains("mms") || p.endsWith(".sms") || p.contains("thoughtcrime") -> message
            p.contains("dialer") || p == "com.android.phone" || l == "phone" -> phone
            p.contains("contacts") -> person
            p.contains("camera") -> camera
            p.contains("firefox") || p.contains("fenix") -> firefox
            p.contains("chrome") -> chrome
            p.contains("browser") || p.contains("brave") ||
                p.contains("duckduckgo") || p.contains("vivaldi") || p.contains("opera") || p.contains("emmx") -> browser
            p == "com.google.android.gm" -> gmail
            p.contains("mail") || p.contains("outlook") || p.contains("proton.android") -> mail
            p.contains("maps") || p.contains("waze") -> map
            p.contains("calendar") -> calendar
            p.contains("deskclock") || l == "clock" -> clock
            p == "com.android.settings" || l == "settings" -> settings
            p.contains("photos") || p.contains("gallery") -> photos
            p.contains("anthropic") -> claude
            p.contains("openai") || p.contains("bard") || p.contains("gemini") -> spark
            p.contains("vending") || p.contains("store") -> store
            p.contains("documentsui") || p.contains("files") -> folder
            p.contains("keep") || p.contains("notes") || p.contains("obsidian") -> note
            p.contains("calculator") -> calc
            else -> null
        }
    }

    /**
     * The pigments an app's glyph is printed in: its brand's colour where it has a well-known
     * one, otherwise what the glyph is (calls green, video red, music orange...). Never random,
     * so two unrelated apps don't end up the same odd colour.
     */
    fun pigments(pkg: String, label: String): Pair<Pigment, Pigment> {
        val p = pkg.lowercase()
        val brand = when {
            p.contains("whatsapp") || p.contains("spotify") || p.contains("vending") -> Pigment.Green
            p.contains("youtube") || p.contains("netflix") || p == "com.google.android.gm" -> Pigment.Red
            p.contains("plex") -> Pigment.Ochre
            label.equals("tonearm", true) || label.equals("news", true) -> Pigment.Blue
            p.contains("anthropic") || p.contains("firefox") || p.contains("fenix") || p.contains("duckduckgo") -> Pigment.Orange
            p.contains("telegram") || p.contains("thoughtcrime") || p.contains("chrome") || p.contains("outlook") ||
                p.contains("gemini") || p.contains("messaging") -> Pigment.Blue
            p.contains("discord") || p.contains("slack") || p.contains("obsidian") || p.contains("twitch") -> Pigment.Violet
            p.contains("openai") || p.contains("waze") -> Pigment.Teal
            p.contains("kouros") -> Pigment.Orange
            else -> null
        }
        val kind = when (forPackage(pkg, label)) {
            phone, chat, whatsapp, map, store -> Pigment.Green
            message, browser, calendar -> Pigment.Blue
            video, mail -> Pigment.Red
            music, claude, spark -> Pigment.Orange
            clock, folder, note, plexamp, plex, camera -> Pigment.Ochre
            photos, person -> Pigment.Violet
            else -> Pigment.Teal
        }
        // The second hue ('*') is glass or a globe: Firefox's globe.
        val second = when (forPackage(pkg, label)) { firefox -> Pigment.Blue; tonearm, news -> Pigment.Ochre; else -> brand ?: kind }
        return (brand ?: kind) to second
    }

    // ── Weather glyphs, 12×12 ────────────────────────────────────────────────
    private fun w(vararg rows: String) = rows.map { it.padEnd(12, '.').take(12) }

    val sun = w("....#..#....", ".#........#.", "....####....", "...#++++#...", "..#++++++#..",
        "#.#++++++#.#", "..#++++++#..", "...#++++#...", "....####....", ".#........#.", "....#..#....")
    val partly = w("..#.........", "....###.....", "...#+++#....", "..#++######.", "...##++++++#",
        "..#++++++++#", ".#+++++++++#", ".#+++++++++#", "..#########.")
    val cloud = w("............", "....####....", "...#++++#...", "..#++++++##.", ".#++++++++#.",
        "#++++++++++#", "#++++++++++#", ".##########.")
    val fog = w("............", "............", ".##########.", "............", "..########..",
        "............", ".##########.", "............", "...######...")
    val rain = w("....####....", "...#++++#...", "..#++++++##.", ".#++++++++#.", "#++++++++++#",
        ".##########.", "............", "..+...+...+.", ".+...+...+..", "+...+...+...")
    val snow = w("....####....", "...#++++#...", "..#++++++##.", ".#++++++++#.", "#++++++++++#",
        ".##########.", "............", ".#...#...#..", "#+#.#+#.#+#.", ".#...#...#..")
    val storm = w("....####....", "...#++++#...", "..#++++++##.", ".#++++++++#.", "#++++++++++#",
        ".####++####.", ".....++.....", "....++......", "...++++.....", ".....++.....", "....++......")

    /** Sun is ochre, rain blue, snow teal, storms violet; plain cloud and fog stay quiet teal. */
    fun weatherPigment(code: Int): Pigment = when (code) {
        0, 1, 2 -> Pigment.Ochre
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> Pigment.Blue
        95, 96, 99 -> Pigment.Violet
        else -> Pigment.Teal
    }

    fun weather(code: Int): Pair<String, List<String>> = when (code) {
        0 -> "Clear" to sun
        1 -> "Mostly clear" to partly
        2 -> "Partly cloudy" to partly
        3 -> "Cloudy" to cloud
        45, 48 -> "Fog" to fog
        51, 53, 55, 56, 57 -> "Drizzle" to rain
        61, 63, 66 -> "Rain" to rain
        65, 67 -> "Heavy rain" to rain
        71, 73, 77 -> "Snow" to snow
        75 -> "Heavy snow" to snow
        80, 81 -> "Showers" to rain
        82 -> "Downpour" to rain
        85, 86 -> "Snow showers" to snow
        95, 96, 99 -> "Storms" to storm
        else -> "—" to cloud
    }
}

@Composable
fun BitmapIcon(bmp: ImageBitmap, size: Dp, modifier: Modifier = Modifier) {
    Image(bmp, null, modifier.size(size), filterQuality = FilterQuality.None)
}

/**
 * An app's own icon, re-inked for the panel: drawn small (24 px), then ordered-dithered with a
 * Bayer 4×4 matrix. "ink" gives two levels (ink or paper); "color" snaps it to the panel's gamut
 * (paper, ink, the pigments and their tints), which is what a colour e-ink panel does to a logo.
 */
/** The few colours a colour e-ink panel can actually show, for snapping an icon to them. */
private class Gamut(ink: Ink) {
    private val colors: IntArray
    private val rgb: FloatArray
    init {
        val all = listOf(ink.paper, ink.ink, lerp(ink.ink, ink.paper, 0.5f)) +
            ink.pigments + ink.pigments.map { lerp(it, ink.paper, 0.5f) }
        colors = IntArray(all.size) { all[it].argbInt() }
        rgb = FloatArray(all.size * 3) { all[it / 3].let { c -> when (it % 3) { 0 -> c.red; 1 -> c.green; else -> c.blue } } }
    }
    fun nearest(r: Float, g: Float, b: Float): Int {
        var best = 0; var bd = Float.MAX_VALUE
        for (k in colors.indices) {
            val dr = r - rgb[k * 3]; val dg = g - rgb[k * 3 + 1]; val db = b - rgb[k * 3 + 2]
            // Weighted toward green, as the eye is.
            val d = 0.3f * dr * dr + 0.59f * dg * dg + 0.11f * db * db
            if (d < bd) { bd = d; best = k }
        }
        return colors[best]
    }
}

object Dither {
    private val bayer = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
    const val N = 24

    fun render(d: Drawable, ink: Ink, color: Boolean): ImageBitmap {
        val src = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
        val c = Canvas(src)
        d.setBounds(0, 0, N, N)
        d.draw(c)
        val px = IntArray(N * N)
        src.getPixels(px, 0, N, 0, 0, N, N)
        val inkArgb = ink.ink.argbInt()
        val gamut = Gamut(ink)
        for (i in px.indices) {
            val p = px[i]
            val a = (p ushr 24) and 0xff
            if (a < 110) { px[i] = 0; continue }
            val r = (p shr 16) and 0xff; val g = (p shr 8) and 0xff; val b = p and 0xff
            val t = (bayer[(i / N % 4) * 4 + (i % N % 4)] + 0.5f) / 16f
            if (!color) {
                var lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                if (ink.dark) lum = 1f - lum
                px[i] = if (lum < t * 0.92f + 0.04f) inkArgb else 0
            } else {
                // Snap to the panel's own gamut (paper, ink, the seven pigments and their tints),
                // nudged by the Bayer threshold so in-between colours dither rather than band.
                val n = (t - 0.5f) * 0.16f
                px[i] = gamut.nearest(r / 255f + n, g / 255f + n, b / 255f + n)
            }
        }
        src.setPixels(px, 0, N, 0, 0, N, N)
        return src.asImageBitmap()
    }
}

/** An app's own icon, off its pale plate, filling the square, small and smoothed: what [traceIcon] reads. */
fun smallIcon(d: Drawable, n: Int = 16): ImageBitmap {
    val w = n * 8
    val big = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
    d.setBounds(0, 0, w, w)
    d.draw(Canvas(big))
    val px = IntArray(w * w).also { big.getPixels(it, 0, w, 0, 0, w, w) }
    offPlate(px, w)
    big.setPixels(px, 0, w, 0, 0, w, w)
    val on = px.indices.filter { px[it] ushr 24 > 127 }
    if (on.isEmpty()) return Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
    val x0 = on.minOf { it % w }; val y0 = on.first() / w
    val bw = on.maxOf { it % w } - x0 + 1; val bh = on.last() / w - y0 + 1
    val side = max(bw, bh)
    var b = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
    val at = android.graphics.RectF((side - bw) / 2f, (side - bh) / 2f, (side + bw) / 2f, (side + bh) / 2f)
    val k = w.toFloat() / side
    Canvas(b).apply { scale(k, k) }.drawBitmap(big, android.graphics.Rect(x0, y0, x0 + bw, y0 + bh), at, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    // Halved step by step, so every pixel counts.
    while (b.width > n) b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
    return b.asImageBitmap()
}

private fun pale(p: Int): Boolean {
    val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
    val hi = maxOf(r, g, b)
    return hi > 128 && hi - minOf(r, g, b) < hi * 0.24f
}

/** Clears the pale plate a logo sits on, reached from the edges, unless next to nothing would be left. */
internal fun offPlate(px: IntArray, w: Int) {
    val h = px.size / w
    fun plate(i: Int) = px[i] ushr 24 < 128 || pale(px[i])
    val seen = BooleanArray(px.size)
    val q = ArrayDeque(px.indices.filter { (it % w == 0 || it % w == w - 1 || it / w == 0 || it / w == h - 1) && plate(it) })
    q.forEach { seen[it] = true }
    while (q.isNotEmpty()) {
        val i = q.removeFirst(); val x = i % w
        for (n in intArrayOf(if (x > 0) i - 1 else -1, if (x < w - 1) i + 1 else -1, i - w, i + w)) {
            if (n in px.indices && !seen[n] && plate(n)) { seen[n] = true; q += n }
        }
    }
    if (seen.count { !it } >= px.size * 0.04f) px.indices.forEach { if (seen[it]) px[it] = 0 }
}

fun traceIcon(bmp: ImageBitmap): Pair<List<String>, Pigment> {
    val b = bmp.asAndroidBitmap()
    val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    return trace(px, b.width)
}

/**
 * Icon pixels as a glyph's rows, and the pigment there is most of. Strong colours go to the
 * nearest pigment, greys to line or pale. The shape gets a line round it, as the drawn glyphs have.
 */
internal fun trace(px: IntArray, w: Int): Pair<List<String>, Pigment> {
    val h = px.size / w
    val g = Array(h + 2) { CharArray(w + 2) { '.' } }
    for (y in 0 until h) for (x in 0 until w) {
        val p = px[y * w + x]
        if ((p ushr 24) < 128) continue
        val r = p shr 16 and 255; val gr = p shr 8 and 255; val b = p and 255
        val hi = maxOf(r, gr, b); val lo = minOf(r, gr, b)
        g[y + 1][x + 1] = when {
            hi < 56 -> '#'
            pale(p) -> 'w'
            hi - lo < hi * 0.24f -> '#'
            else -> {
                val hue = Oklch.hue(Color(r, gr, b))
                Pigment.entries.minBy { val d = kotlin.math.abs(it.hue - hue); min(d, 360 - d) }.code
            }
        }
    }
    val sides = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    fun at(a: Array<CharArray>, x: Int, y: Int) = a.getOrNull(y)?.getOrNull(x) ?: '.'

    val out = Array(h + 2) { g[it].copyOf() }
    for (y in 0..h + 1) for (x in 0..w + 1) {
        if (g[y][x] == '.' && sides.any { (dx, dy) -> at(g, x + dx, y + dy).let { it != '.' && it != '#' } }) out[y][x] = '#'
    }
    val main = Pigment.entries.maxBy { p -> g.sumOf { r -> r.count { it == p.code } } }
        .takeIf { p -> g.any { p.code in it } } ?: Pigment.Blue
    return out.map { String(it) } to main
}
