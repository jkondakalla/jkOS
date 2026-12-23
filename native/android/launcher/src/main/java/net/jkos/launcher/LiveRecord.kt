package net.jkos.launcher

import android.app.KeyguardManager
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jkos.launcher.jkos.Auth
import net.jkos.launcher.jkos.Jkos
import net.jkos.launcher.tonearm.SessionWatcher
import net.jkos.launcher.tonearm.Sessions

/**
 * The live lock screen, ready to draw. What doesn't change is painted once; the record's turning moves the rest.
 * [advance] and [draw] belong to the main thread, making one doesn't.
 */
internal abstract class LivePicture(protected val w: Int, protected val h: Int, private val ink: Ink, protected val chip: Boolean, radius: Float) {
    protected val u = w / LockPlan.WIDE
    protected val cx = LockPlan.disc.x * u; protected val cy = LockPlan.disc.y * u; protected val r = radius * u
    private var record: Bitmap? = null
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val turn = Matrix()
    /** How far all of it has gone, in degrees of the record. */
    protected var way = 0.0; private set

    /** On the graphics chip, so that drawing it costs next to nothing. */
    protected fun hard(b: Bitmap) = if (!chip) b else b.copy(Bitmap.Config.HARDWARE, false)?.also { b.recycle() } ?: b
    protected fun copy(b: Bitmap) = if (!chip) b else b.copy(Bitmap.Config.HARDWARE, false) ?: b.copy(Bitmap.Config.ARGB_8888, false)
    protected fun compose(c: Canvas, on: DrawScope.() -> Unit) =
        CanvasDrawScope().draw(Density(u), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(w.toFloat(), h.toFloat()), on)
    /** A clear sheet of [w] by [h] px, on which the screen's corner is at [corner] dp. */
    protected fun sheet(w: Int, h: Int, corner: Offset, on: DrawScope.() -> Unit): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { compose(Canvas(it).apply { translate(corner.x * u, corner.y * u) }, on) }

    /** Presses the cover on the whole record: the phone's disc would hide it on a label. [src] null: bare vinyl. */
    fun press(src: Bitmap?) {
        val n = (2 * r).toInt() + 4; val c = n / 2f
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val on = Canvas(b)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val vinyl = if (ink.dark) 0xFF14130F.toInt() else 0xFF26211B.toInt()
        paint.color = vinyl; on.drawCircle(c, c, r, paint)
        if (src != null) {
            val cover = Sessions.square(src, n)
            paint.shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            on.drawCircle(c, c, r - 3.5f * u, paint); paint.shader = null; cover.recycle()
        }
        // Grooves over the print, a wider gap between two tracks: without them it is a round picture, not a record.
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 0.7f * u
        var g = r - 6f * u; var i = 0
        while (g > (LockPlan.DISC + 4f) * u) {
            paint.color = if (src == null) Color.argb(34, 255, 255, 255) else Color.argb(46, 0, 0, 0)
            on.drawCircle(c, c, g, paint); i++; g -= (if (i % 6 == 0) 6f else 3.2f) * u
        }
        record?.recycle(); record = hard(b)
    }

    fun unpress() { record?.recycle(); record = null }
    protected val pressed get() = record != null

    protected fun record(c: Canvas, angle: Float) {
        val disc = record ?: return
        turn.setTranslate(cx - disc.width / 2f, cy - disc.height / 2f); turn.postRotate(angle, cx, cy)
        c.drawBitmap(disc, turn, smooth)
    }

    /** [degrees] is how far the record's clock went on in these [seconds]. */
    open fun advance(seconds: Float, degrees: Float) { way += degrees }
    abstract fun draw(c: Canvas, angle: Float)
    open fun close() { unpress() }

    companion object {
        fun of(w: Int, h: Int, ink: Ink, texture: Int, art: LockArt, chip: Boolean = true): LivePicture = when {
            art == LockArt.Garden -> LiveGarden(w, h, ink, texture, chip)
            Build.VERSION.SDK_INT >= 33 -> LiveHole(w, h, ink, texture, chip)
            // No way to bend light there: the still one.
            else -> object : LivePicture(w, h, ink, chip, 66f) {
                private val still = hard(LockScreen.paint(w, h, ink, texture, art))
                override fun draw(c: Canvas, angle: Float) { c.drawBitmap(still, 0f, 0f, null) }
                override fun close() { still.recycle(); super.close() }
            }
        }
    }
}

/**
 * jkOS on the lock screen: a record that turns while music plays, and a picture that its turning moves. With
 * no music the picture goes on at a crawl. It draws only while it is seen: hidden or in the always-on display
 * (where Android reports it hidden) there is no frame, no timer and no session watched.
 */
class LiveRecordService : WallpaperService() {
    override fun onCreateEngine(): Engine = Turntable()

    private inner class Turntable : Engine(), SharedPreferences.OnSharedPreferenceChangeListener {
        private val main = Handler(Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val prefs = Prefs(this@LiveRecordService)
        private val motion = Spin()
        private var picture: LivePicture? = null
        private var painting: Job? = null
        private var wearing = ""
        private var w = 0; private var h = 0
        private var seen = false
        private var playing = false
        private var cover: Bitmap? = null
        private var music = false
        /** An app may name the next track before it hands over its cover: the last one stays up a moment. */
        private var waited = false
        private var last = 0L
        private var ticking = false
        private val read = Runnable { listen() }
        private val watcher = SessionWatcher(this@LiveRecordService) { metadata -> main.removeCallbacks(read); main.postDelayed(read, if (metadata) 120 else 40) }

        private val tick = object : Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (!seen || !ticking) return
                // Half the panel's 60: a slow turn looks the same, for half the work.
                if (last == 0L || now - last >= FRAME) {
                    val s = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, 0.1f); last = now
                    picture?.advance(s, motion.step(s, playing)); show()
                }
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            runCatching { Auth.init(applicationContext); Jkos.warm() }
            prefs.raw().registerOnSharedPreferenceChangeListener(this)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            if (width != w || height != h) { w = width; h = height; wearing = "" }
            dress()
        }

        /** Android waits for this one: the screen is about to be shown. */
        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) { show() }

        override fun onVisibilityChanged(visible: Boolean) {
            seen = visible
            if (visible) { dress(); if (Sessions.allowed(this@LiveRecordService)) watcher.start(); listen() }
            else { watcher.stop(); main.removeCallbacks(read); rest() }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) { seen = false; watcher.stop(); rest(); super.onSurfaceDestroyed(holder) }

        override fun onDestroy() {
            prefs.raw().unregisterOnSharedPreferenceChangeListener(this)
            watcher.stop(); main.removeCallbacks(read); rest(); scope.cancel(); picture?.close(); picture = null
            super.onDestroy()
        }

        override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) { if (key in LOOKS) dress() }

        /** Paints the picture for the look the launcher wears now, off the main thread, if it isn't up already. */
        private fun dress() {
            if (w == 0 || h == 0) return
            val c = prefs.load().worn(); val ink = c.ink(Jkos.look); val art = LockArt.of(c.lock)
            val key = "$w|$h|${art.id}|${ink.paper.toArgb()}|${ink.ink.toArgb()}|${ink.accent.toArgb()}|${c.texture}"
            if (key == wearing) return
            wearing = key; painting?.cancel()
            if (picture == null) show(ink.paper.toArgb())
            painting = scope.launch {
                val src = cover; val on = music
                val next = withContext(Dispatchers.Default) { LivePicture.of(w, h, ink, c.texture, art).also { if (on) it.press(src) } }
                if (key != wearing) { next.close(); return@launch }
                val was = picture; picture = next; was?.close()
                // The music may have changed while it was painted.
                if (music != on || cover !== src) press()
                if (seen) show()
            }
        }

        private fun press() { picture?.run { if (music) press(cover) else unpress() } }

        /** On the home screen alone it is a still picture: the record belongs to the lock screen. */
        private fun onLock() = isPreview || Build.VERSION.SDK_INT < 34 || wallpaperFlags and WallpaperManager.FLAG_LOCK != 0 ||
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

        /** Android may say which screen this is for only after it is shown. Asked just once, it would lie still until the next look. */
        override fun onWallpaperFlagsChanged(which: Int) { super.onWallpaperFlagsChanged(which); listen() }

        /** What plays now. Only a new cover is pressed again; play and pause only change the speed. */
        private fun listen() {
            if (!seen) return
            val m = Sessions.now(this@LiveRecordService).firstOrNull()?.takeIf(Sessions::live)
                ?.takeIf { onLock() }
            val art = m?.metadata?.let(Sessions::art)
            if (m != null && art == null && cover != null && !waited) { waited = true; main.postDelayed(read, 800); playing = m.playbackState?.state in Sessions.PLAYING; go(); return }
            waited = false
            val new = (m != null) != music || (art == null) != (cover == null) || (art != null && cover?.sameAs(art) != true)
            music = m != null; playing = m?.playbackState?.state in Sessions.PLAYING
            if (new) { cover = art; press() }
            if (onLock()) go() else { rest(); show() }
        }

        private fun go() {
            if (ticking || !seen) return
            ticking = true; last = 0L
            pace(30f)
            Choreographer.getInstance().postFrameCallback(tick)
        }

        private fun rest() {
            if (ticking) { ticking = false; Choreographer.getInstance().removeFrameCallback(tick); pace(0f) }
        }

        /** Tells the panel how often this changes, so it needn't run faster for it. */
        private fun pace(rate: Float) {
            if (Build.VERSION.SDK_INT >= 30) runCatching { surfaceHolder.surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
        }

        private fun show(plain: Int? = null) {
            val s = surfaceHolder.surface; if (!s.isValid) return
            val p = picture; if (p == null && plain == null) return
            val c = runCatching { surfaceHolder.lockHardwareCanvas() }.getOrNull() ?: return
            try { if (p != null) p.draw(c, motion.angle) else c.drawColor(plain!!) } finally { runCatching { surfaceHolder.unlockCanvasAndPost(c) } }
        }
    }

    companion object {
        private const val FRAME = 30_000_000L // ns; a little under 1/30 s, so a frame is never missed by a hair
        private val LOOKS = setOf("styling", "color", "scheme", "texture", "lock")

        private fun name(c: Context) = ComponentName(c, LiveRecordService::class.java)

        /** Which of the phone's screens it is on: FLAG_SYSTEM and FLAG_LOCK, or 0. */
        fun on(c: Context): Int {
            val wm = WallpaperManager.getInstance(c)
            fun at(which: Int) = runCatching { (if (Build.VERSION.SDK_INT >= 34) wm.getWallpaperInfo(which) else wm.wallpaperInfo)?.component == name(c) }.getOrDefault(false)
            return (if (at(WallpaperManager.FLAG_SYSTEM)) WallpaperManager.FLAG_SYSTEM else 0) or (if (at(WallpaperManager.FLAG_LOCK)) WallpaperManager.FLAG_LOCK else 0)
        }

        /** Android's own preview, where the person puts it on: no app can do that for them. */
        fun preview(c: Context): Intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, name(c))
    }
}

/** How the record turns: up to speed and down again as a platter does. */
internal class Spin {
    var angle = 0f; private set
    private var speed = 0f

    /** Goes on by [s] seconds. Returns how far the picture's clock went: with the record, and at a crawl when it rests. */
    fun step(s: Float, playing: Boolean): Float {
        speed = if (playing) (speed + s * FULL / 1.6f).coerceAtMost(FULL) else (speed - s * FULL / 1.8f).coerceAtLeast(0f)
        angle = (angle + speed * s) % 360f
        return (FULL * CRAWL + speed * (1 - CRAWL)) * s
    }

    companion object {
        const val FULL = 24f // degrees a second: a turn in fifteen
        const val CRAWL = 0.5f // less than this looks like a picture that hangs
    }
}
