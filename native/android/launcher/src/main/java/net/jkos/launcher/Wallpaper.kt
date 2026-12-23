package net.jkos.launcher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The home-screen wallpaper, printed on the launcher's own stock: the face's paper colour, its
 * grain and the colour-filter mesh, exactly as [einkPanel] paints the panel. Swiping up to
 * Recents shows the wallpaper behind the cards, so a matching one keeps the face from
 * cutting to someone else's photo there.
 *
 * Set only when what it would draw changes (the key is kept in prefs), never on a plain resume,
 * and only on the home screen: the lock screen is [LockScreen]'s, and only when asked. SET_WALLPAPER is
 * an install-time permission; turning "Match wallpaper" off stops this and leaves the last one.
 */
object Wallpaper {
    private const val KEY = "wallpaperKey"

    suspend fun sync(ctx: Context, ink: Ink, texture: Int, enabled: Boolean) {
        val sp = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        // Off: forget the last one, so turning matching back on sets it again at once.
        if (!enabled) { sp.edit().remove(KEY).apply(); return }
        val wm = WallpaperManager.getInstance(ctx)
        if (!wm.isWallpaperSupported || !wm.isSetWallpaperAllowed) return
        // The live record is on the home screen too: a still one here would throw it out.
        if (LiveRecordService.on(ctx) and WallpaperManager.FLAG_SYSTEM != 0) { sp.edit().remove(KEY).apply(); return }
        val key = "${ink.paper.toArgb()}|${ink.dark}|$texture|1"
        if (sp.getString(KEY, null) == key) return
        withContext(Dispatchers.Default) {
            val (w, h) = screenSize(ctx)
            val bmp = paint(w, h, ink, texture)
            runCatching { wm.setBitmap(bmp, null, true, WallpaperManager.FLAG_SYSTEM) }
                .onSuccess { sp.edit().putString(KEY, key).apply() }
            bmp.recycle()
        }
    }

    /** Portrait, whichever way the phone is held: the key doesn't change when it turns. */
    internal fun screenSize(ctx: Context): Pair<Int, Int> {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val (a, b) = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else DisplayMetrics().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }
        return maxOf(minOf(a, b), 1) to maxOf(a, b, 1)
    }

    internal fun paint(w: Int, h: Int, ink: Ink, texture: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(ink.paper.toArgb())
        if (texture > 0) {
            fun tile(src: Bitmap, alpha: Float) = Paint().apply {
                shader = BitmapShader(src, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                this.alpha = (alpha * 255).toInt().coerceIn(0, 255)
            }
            val grain = (if (ink.dark) Textures.grainLight else Textures.grainDark).asAndroidBitmap()
            c.drawPaint(tile(grain, if (texture == 2) 1f else 0.6f))
            c.drawPaint(tile(Textures.mesh.asAndroidBitmap(), (if (ink.dark) 0.022f else 0.035f) * texture))
        }
        return bmp
    }
}
