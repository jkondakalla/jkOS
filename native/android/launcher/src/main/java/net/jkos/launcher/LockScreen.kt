package net.jkos.launcher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot

/**
 * The lock screen: a picture printed to fit what Android puts on it. An app can't draw a clock
 * there, nor learn where the clock is, so the places below were measured: the full view from Jag's
 * Pixel 11 Pro with the Weather clock, the view with notifications from Android 16's own lock screen
 * (out/lockscreen-research.md). Nothing is
 * drawn where either puts its words, and the unlock disc, which never moves, is the record's label. The picture has no words, and no weather or
 * bell of its own: those are the clock's to say.
 *
 * All sizes are dp on a 426.67 dp wide screen.
 */
internal object LockPlan {
    const val WIDE = 426.67f
    // The small clock and its date end by 190; notifications start at 205, 16 from the sides. In the full
    // view the date is left of 80, the weather and alarm above 300, the temperature right of 345 from 480 down.
    /** Where the phone draws its unlock disc, and how big. */
    val disc = Offset(213.3f, 697.2f)
    const val DISC = 38.7f
    val wallet = Offset(385.2f, 893.9f)

    /** Everything the phone writes: its status bar, the big clock and round it the date, weather, alarm and temperature. */
    val words = listOf(Rect(20f, 18f, 110f, 50f), Rect(300f, 18f, 392f, 50f), Rect(20f, 60f, 250f, 192f), Rect(24f, 230f, 84f, 614f),
        Rect(105f, 233f, 173f, 283f), Rect(330f, 238f, 397f, 298f), Rect(343f, 480f, 401f, 614f))

    /** Whether a disc of [r] at [p] keeps off all of that, and off the wallet. */
    fun free(p: Offset, r: Float) = hypot(p.x - wallet.x, p.y - wallet.y) > r + 34f &&
        words.none { hypot(maxOf(it.left - p.x, 0f, p.x - it.right), maxOf(it.top - p.y, 0f, p.y - it.bottom)) <= r + 6f }
}

/** The two designs: the record as a black hole, or raked into a garden. */
enum class LockArt(val id: String, val title: String) {
    Hole("hole", "Black hole"), Garden("garden", "Zen garden");
    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: Hole }
}

/**
 * Puts the picture on the lock screen, only when the person asks: it replaces theirs, and Android
 * lets no app read that one back to keep it. While it's on it follows the look. If the person sets
 * another lock wallpaper since, that one stays and this turns itself off.
 */
object LockScreen {
    private const val KEY = "lockKey"
    private const val ID = "lockId"
    /** Raise it when the picture changes, so phones wearing the old one get the new. */
    private const val DRAWING = 4

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private fun key(ink: Ink, texture: Int, art: LockArt) = "${art.id}|${ink.paper.toArgb()}|${ink.ink.toArgb()}|${ink.accent.toArgb()}|$texture|$DRAWING"

    /** Ours, and still there. */
    fun on(ctx: Context): Boolean {
        val id = prefs(ctx).getInt(ID, 0)
        return id > 0 && WallpaperManager.getInstance(ctx).getWallpaperId(WallpaperManager.FLAG_LOCK) == id
    }

    suspend fun sync(ctx: Context, ink: Ink, texture: Int, art: LockArt) {
        val sp = prefs(ctx)
        if (!sp.contains(ID)) return
        if (!on(ctx)) { forget(ctx); return }
        if (sp.getString(KEY, null) != key(ink, texture, art)) set(ctx, ink, texture, art)
    }

    /** False when the phone wouldn't take it. */
    suspend fun set(ctx: Context, ink: Ink, texture: Int, art: LockArt): Boolean = withContext(Dispatchers.Default) {
        val wm = WallpaperManager.getInstance(ctx)
        if (!wm.isWallpaperSupported || !wm.isSetWallpaperAllowed) return@withContext false
        val (w, h) = Wallpaper.screenSize(ctx)
        val bmp = still(w, h, ink, texture, art, zoom())
        // Kept out of the phone's backup: a restored phone may have another screen.
        val id = runCatching { wm.setBitmap(bmp, null, false, WallpaperManager.FLAG_LOCK) }.getOrDefault(0)
        bmp.recycle()
        if (id > 0) prefs(ctx).edit().putInt(ID, id).putString(KEY, key(ink, texture, art)).apply()
        id > 0
    }

    /** The home wallpaper shows on the lock screen again. Never clears one that isn't ours. */
    suspend fun remove(ctx: Context) = withContext(Dispatchers.Default) {
        if (on(ctx)) runCatching { WallpaperManager.getInstance(ctx).clear(WallpaperManager.FLAG_LOCK) }
        forget(ctx)
    }

    /**
     * Android shows a wallpaper this much larger than it is, about the middle, so that it can pull back
     * when the shade opens. The picture is drawn smaller by as much, or the label would miss the disc.
     */
    private fun zoom(): Float = runCatching {
        val r = android.content.res.Resources.getSystem()
        android.util.TypedValue().also { r.getValue(r.getIdentifier("config_wallpaperMaxScale", "dimen", "android"), it, true) }.float
    }.getOrNull()?.takeIf { it in 1f..1.5f } ?: 1.1f

    private fun forget(ctx: Context) = prefs(ctx).edit().remove(ID).remove(KEY).apply()

    /**
     * The live picture, held still, for the lock screen and for its preview in Settings: one drawing for both, so they
     * can't come apart. The margin that only shows while the shade opens is the picture mirrored.
     */
    internal fun still(w: Int, h: Int, ink: Ink, texture: Int, art: LockArt, zoom: Float = 1f): Bitmap {
        val p = LivePicture.of(w, h, ink, texture, art, chip = false)
        val b = try { if (p is LiveGarden || Build.VERSION.SDK_INT < 33) Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { p.draw(android.graphics.Canvas(it), 0f) } else onChip(w, h) { p.draw(it, 0f) } }
            finally { p.close() }
        val whole = b ?: paint(w, h, ink, texture, art)
        if (zoom == 1f) return whole
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val fit = android.graphics.Matrix().apply { setScale(1 / zoom, 1 / zoom, w / 2f, h / 2f) }
        android.graphics.Canvas(out).drawPaint(Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(whole, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply { setLocalMatrix(fit) } })
        whole.recycle(); return out
    }

    /** Draws where shaders run, and brings it back to memory. Null when the phone won't. */
    @RequiresApi(33)
    private fun onChip(w: Int, h: Int, draw: (android.graphics.Canvas) -> Unit): Bitmap? = runCatching {
        val node = RenderNode("still").apply { setPosition(0, 0, w, h) }
        try { draw(node.beginRecording(w, h)) } finally { node.endRecording() }
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_CPU_READ_OFTEN)
        val renderer = HardwareRenderer().apply { setContentRoot(node); setSurface(reader.surface); start() }
        try {
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            reader.acquireNextImage().use { image ->
                val plane = image.planes[0]; val wide = plane.rowStride / plane.pixelStride
                val b = Bitmap.createBitmap(wide, h, Bitmap.Config.ARGB_8888); b.copyPixelsFromBuffer(plane.buffer)
                if (wide == w) b else Bitmap.createBitmap(b, 0, 0, w, h).also { b.recycle() }
            }
        } finally { renderer.destroy(); reader.close(); node.discardDisplayList() }
    }.getOrNull()

    /** The picture without shaders, for phones that have none, [w] by [h] px. Seconds of work at full size: never on the main thread. */
    internal fun paint(w: Int, h: Int, ink: Ink, texture: Int, art: LockArt, zoom: Float = 1f): Bitmap {
        val bmp = Wallpaper.paint(w, h, if (art == LockArt.Garden) ink.copy(paper = LockGarden.sand(ink)) else ink, texture)
        CanvasDrawScope().draw(Density(w / LockPlan.WIDE), LayoutDirection.Ltr, Canvas(bmp.asImageBitmap()), Size(w.toFloat(), h.toFloat())) {
            val u = w / LockPlan.WIDE
            scale(1 / zoom) { if (art == LockArt.Garden) with(LockGarden) { garden(ink, u) } else { with(LockSky) { sky(ink, u) }; with(LockHole) { shadow(ink, u) } } }
        }
        if (art == LockArt.Garden) return bmp
        val disc = Bitmap.createBitmap(LockHole.disc(w, h, zoom, ink), w, h, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bmp).drawBitmap(disc, 0f, 0f, null); disc.recycle()
        return bmp
    }
}
