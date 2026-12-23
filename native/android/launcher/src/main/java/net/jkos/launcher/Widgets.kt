package net.jkos.launcher

import android.annotation.SuppressLint
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.UserManager
import android.util.SizeF
import android.util.SparseIntArray
import android.view.ContextThemeWrapper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs

/** A widget an app offers, as the picker lists it. */
class WidgetOption(val app: String, val name: String, val note: String, val info: AppWidgetProviderInfo)

/**
 * Other apps' widgets on Home, Claude's among them. A widget is drawn by its own app and only
 * hosted here: it gets no permission of ours, and we get none of its data. The system binds one
 * only after the person agrees in its own dialog, so the launcher doesn't ask for BIND_APPWIDGET.
 */
object Widgets {
    private const val HOST = 0x6a6b
    private lateinit var app: Context
    private lateinit var manager: AppWidgetManager
    lateinit var host: AppWidgetHost; private set

    /** Bumped when a widget's app is installed, updated or removed. */
    var version by mutableIntStateOf(0); private set

    /** Pinned from another app and not yet on Home: MainActivity collects them when it's next in front. */
    val incoming = ArrayDeque<Int>()

    private class Held(val dark: Boolean, val view: InkWidgetView)
    private val views = HashMap<Int, Held>()

    fun init(ctx: Context) {
        if (::host.isInitialized) return
        app = ctx.applicationContext
        manager = AppWidgetManager.getInstance(app)
        host = object : AppWidgetHost(app, HOST) {
            override fun onCreateView(c: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView = InkWidgetView(c)
            override fun onProvidersChanged() { version++ }
        }
    }

    fun info(id: Int): AppWidgetProviderInfo? = runCatching { manager.getAppWidgetInfo(id) }.getOrNull()

    fun nameOf(id: Int): String = info(id)?.let { runCatching { it.loadLabel(app.packageManager) }.getOrNull() } ?: "Widget"

    fun bind(id: Int, info: AppWidgetProviderInfo): Boolean = manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)

    /** The system's own "let jkOS Launcher show this widget?" */
    fun askToBind(id: Int, info: AppWidgetProviderInfo): Intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)

    /** Every widget the phone's apps offer for a home screen. Binder calls and labels: off the main thread. */
    fun options(): List<WidgetOption> {
        val pm = app.packageManager
        val d = app.resources.displayMetrics.density
        return app.getSystemService(UserManager::class.java).userProfiles.flatMap { manager.getInstalledProvidersForProfile(it) }
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .filter { Build.VERSION.SDK_INT < 28 || it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0 }
            .map { i ->
                val owner = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(i.provider.packageName, 0)).toString() }.getOrDefault(i.provider.packageName)
                val about = if (Build.VERSION.SDK_INT >= 31) runCatching { i.loadDescription(app)?.toString() }.getOrNull() else null
                WidgetOption(owner, i.loadLabel(pm), about?.takeIf { it.isNotBlank() } ?: "At least ${(i.minWidth / d).toInt()} × ${(i.minHeight / d).toInt()} dp", i)
            }.sortedWith(compareBy<WidgetOption, String>(byLabel) { it.app }.thenBy(byLabel) { it.name })
    }

    /** Really one of the phone's providers? A pin request is only as good as whoever built it. */
    fun offered(info: AppWidgetProviderInfo): Boolean =
        runCatching { manager.getInstalledProvidersForProfile(info.profile).any { it.provider == info.provider } }.getOrDefault(false)

    /** The block a new widget starts as, from the least room its app asks for. */
    fun blockFor(id: Int, info: AppWidgetProviderInfo?): Block {
        val d = app.resources.displayMetrics.density
        val w = (info?.minWidth ?: 0) / d; val h = (info?.minHeight ?: 0) / d
        // Claude's are made to a brief in the face's own colours; anyone else's is printed in our ink.
        val ours = info?.provider?.packageName?.startsWith("com.anthropic.") == true
        return Block("widget", id, half = w <= 170, height = if (h <= 90) Block.SHORT else if (h <= 220) Block.MEDIUM else Block.TALL,
            colors = if (ours) Block.MATCH else Block.INK)
    }

    fun drop(id: Int) { views.remove(id); runCatching { host.deleteAppWidgetId(id) } }

    /** Ids the system still holds for a widget that never made it to Home. */
    fun dropStrays(kept: Set<Int>) {
        if (Build.VERSION.SDK_INT < 26 || incoming.isNotEmpty()) return
        runCatching { host.appWidgetIds.filter { it !in kept }.forEach(::drop) }
    }

    /** The activity is going: its views hold it. */
    fun forgetViews() = views.clear()

    internal fun view(ctx: Context, id: Int, info: AppWidgetProviderInfo, ink: Ink): InkWidgetView {
        views[id]?.takeIf { it.dark == ink.dark }?.let { h -> (h.view.parent as? ViewGroup)?.removeView(h.view); return h.view }
        // Light or dark by the face, not by the phone: a widget's day and night colours follow it.
        val themed = ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault_DayNight).apply {
            applyOverrideConfiguration(Configuration().apply {
                uiMode = if (ink.dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            })
        }
        val v = host.createView(themed, id, info) as InkWidgetView
        v.setPadding(0, 0, 0, 0)
        views[id] = Held(ink.dark, v)
        return v
    }
}

/** Holds a widget: a long press is ours, a list inside it keeps its own scrolling. */
@SuppressLint("ViewConstructor")
class InkWidgetView(ctx: Context) : AppWidgetHostView(ctx) {
    var onHold: () -> Unit = {}
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var x0 = 0f; private var y0 = 0f; private var held = false
    private var sized = ""; private var inked = ""

    private val hold = Runnable {
        held = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val t = SystemClock.uptimeMillis()
        MotionEvent.obtain(t, t, MotionEvent.ACTION_CANCEL, x0, y0, 0).let { super.dispatchTouchEvent(it); it.recycle() }
        onHold()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = false; x0 = e.x; y0 = e.y
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                if (scrollsAt(this, e.x, e.y)) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (abs(e.x - x0) > slop || abs(e.y - y0) > slop) removeCallbacks(hold)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(hold)
        }
        if (!held) super.dispatchTouchEvent(e)
        return true
    }

    private fun scrollsAt(v: View, x: Float, y: Float): Boolean {
        if (v !== this && (v.canScrollVertically(1) || v.canScrollVertically(-1))) return true
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) {
            val c = v.getChildAt(i)
            val cx = x - c.left + v.scrollX; val cy = y - c.top + v.scrollY
            if (c.visibility == VISIBLE && cx >= 0 && cy >= 0 && cx < c.width && cy < c.height && scrollsAt(c, cx, cy)) return true
        }
        return false
    }

    /** Tells the app its room, once per change. */
    fun room(w: Float, h: Float) {
        val k = "$w×$h"
        if (k == sized) return
        sized = k
        if (Build.VERSION.SDK_INT >= 31) updateAppWidgetSize(Bundle(), listOf(SizeF(w, h)))
        else @Suppress("DEPRECATION") updateAppWidgetSize(null, w.toInt(), h.toInt(), w.toInt(), h.toInt())
    }

    fun print(ink: Ink, colors: String) {
        val k = "$colors|${ink.hashCode()}"
        if (k == inked) return
        inked = k
        if (Build.VERSION.SDK_INT >= 31) { if (colors == Block.OWN) resetColorResources() else setColorResources(themeColors(ink)) }
        if (colors == Block.INK) setLayerType(LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(inkMatrix(ink)) })
        else setLayerType(LAYER_TYPE_NONE, null)
    }
}

// Where white and black land on this face.
private fun lightEnd(ink: Ink) = if (ink.dark) ink.ink else ink.card
private fun darkEnd(ink: Ink) = if (ink.dark) ink.card else ink.ink

/** Brightness runs from the face's ink to its paper, and a third of the widget's own colour is kept. */
private fun inkMatrix(ink: Ink): ColorMatrix {
    val lo = darkEnd(ink); val hi = lightEnd(ink)
    val w = floatArrayOf(0.299f, 0.587f, 0.114f)
    val keep = 0.35f; val gain = 1.2f
    fun row(i: Int, a: Float, b: Float) = FloatArray(5) { j ->
        when (j) {
            3 -> 0f
            4 -> (a - (b - a) * (gain - 1) / 2) * 255
            else -> (b - a) * gain * w[j] + keep * ((if (i == j) 1f else 0f) - w[j])
        }
    }
    return ColorMatrix(row(0, lo.red, hi.red) + row(1, lo.green, hi.green) + row(2, lo.blue, hi.blue) + floatArrayOf(0f, 0f, 0f, 1f, 0f))
}

/** The phone's wallpaper colours ("Material You"), swapped for the face's inside a widget. */
private fun themeColors(ink: Ink) = SparseIntArray().apply {
    if (Build.VERSION.SDK_INT < 31) return@apply
    val tones = listOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)
    val a = Oklch.hue(ink.accent); val b = Oklch.hue(ink.secondary); val v = Pigment.Violet.hue
    // The framework numbers each ramp's thirteen tones in a row.
    fun ramp(first: Int, color: (Float) -> Color) = tones.forEachIndexed { i, t -> put(first + i, color(t / 1000f).argbInt()) }
    listOf(android.R.color.system_neutral1_0, android.R.color.system_neutral2_0).forEach { f ->
        ramp(f) { t -> lerp(lightEnd(ink), darkEnd(ink), (t / 0.9f).coerceAtMost(1f)) }
    }
    fun hue(h: Float): (Float) -> Color = { t -> Oklch.color(0.97f - 0.77f * t, if (t < 0.15f) 0.035f else 0.08f, h) }
    ramp(android.R.color.system_accent1_0, hue(a))
    ramp(android.R.color.system_accent2_0, hue(b))
    ramp(android.R.color.system_accent3_0, hue(v))
    if (Build.VERSION.SDK_INT >= 34) {
        fun both(light: Int, dark: Int, c: Color) { put(light, c.argbInt()); put(dark, c.argbInt()) }
        both(android.R.color.system_surface_light, android.R.color.system_surface_dark, ink.card)
        both(android.R.color.system_surface_container_light, android.R.color.system_surface_container_dark, ink.card)
        both(android.R.color.system_surface_container_high_light, android.R.color.system_surface_container_high_dark, ink.paper2)
        both(android.R.color.system_on_surface_light, android.R.color.system_on_surface_dark, ink.ink)
        both(android.R.color.system_on_surface_variant_light, android.R.color.system_on_surface_variant_dark, ink.muted)
        both(android.R.color.system_outline_light, android.R.color.system_outline_dark, ink.faint)
        both(android.R.color.system_primary_light, android.R.color.system_primary_dark, ink.accent)
        both(android.R.color.system_on_primary_light, android.R.color.system_on_primary_dark, ink.paper)
        both(android.R.color.system_secondary_light, android.R.color.system_secondary_dark, ink.secondary)
        both(android.R.color.system_on_secondary_light, android.R.color.system_on_secondary_dark, ink.paper)
    }
}

/** A widget in the launcher's own frame. The page sets the size. */
@Composable
fun WidgetBlock(b: Block, hold: () -> Unit, modifier: Modifier = Modifier) {
    val ink = LocalInk.current
    BoxWithConstraints(modifier.clip(PanelShape).background(ink.card).border(2.dp, ink.ink.copy(alpha = 0.82f), PanelShape).padding(2.dp)) {
        Widgets.version
        val info = if (LocalInspectionMode.current) null else Widgets.info(b.id)
        if (info == null) {
            Box(Modifier.fillMaxSize().tap(onLongClick = hold, onClick = hold).padding(14.dp), contentAlignment = Alignment.Center) {
                T("This widget's app isn't here", size = 14.sp, color = ink.muted)
            }
            return@BoxWithConstraints
        }
        val ctx = LocalContext.current
        val w = maxWidth.value; val h = maxHeight.value
        key(b.id, ink.dark) {
            AndroidView({ Widgets.view(ctx, b.id, info, ink) }, Modifier.fillMaxSize()) { v ->
                v.onHold = hold
                v.print(ink, b.colors)
                v.room(w, h)
            }
        }
    }
}
