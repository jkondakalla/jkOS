package net.jkos.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.util.concurrent.Executors

data class App(val key: String, val label: String, val pkg: String, val component: ComponentName, val user: UserHandle, val work: Boolean,
    /** Part of the phone's own image, so it can't be uninstalled. */
    val system: Boolean = false)

/** One of an app's own shortcuts ("New tab", "Compose"), offered when its icon is held. */
class Shortcut(val label: String, val open: () -> Unit)

/**
 * The installed apps, from LauncherApps (every profile, so a work profile shows too). Loaded
 * off the main thread; Home never waits for it, because pinned apps carry their own label
 * (Prefs.labels) and can be launched from their key alone.
 */
object AppRepo {
    var apps by mutableStateOf<List<App>>(emptyList())
        private set
    val icons = mutableStateMapOf<String, ImageBitmap>()

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var la: LauncherApps
    private lateinit var um: UserManager
    private var own = ""
    private lateinit var iconDir: File
    private var iconStyle = ""
    private var inkKey = ""

    fun init(ctx: Context) {
        if (::la.isInitialized) return
        own = ctx.packageName
        la = ctx.getSystemService(LauncherApps::class.java)
        um = ctx.getSystemService(UserManager::class.java)
        iconDir = File(ctx.cacheDir, "icons").apply { mkdirs() }
        la.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(p: String, u: UserHandle) = reload()
            override fun onPackageAdded(p: String, u: UserHandle) = reload()
            override fun onPackageChanged(p: String, u: UserHandle) { forgetIcon(p); reload() }
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload()
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload()
        }, main)
    }

    fun keyOf(pkg: String, cls: String, user: UserHandle) = "$pkg/$cls@${um.getSerialNumberForUser(user)}"
    fun pkgOf(key: String) = key.substringBefore('/')

    /** Runs on the main thread after every reload, the first one included. */
    var onReload: () -> Unit = {}

    fun reload() {
        io.execute {
            val me = android.os.Process.myUserHandle()
            val list = la.profiles.flatMap { u ->
                la.getActivityList(null, u).map { a ->
                    App(keyOf(a.componentName.packageName, a.componentName.className, u), a.label.toString(),
                        a.componentName.packageName, a.componentName, u, u != me,
                        a.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0)
                }
            }.filter { (it.pkg == own && it.component.className != MainActivity::class.java.name) || (it.pkg != "net.jkos.launcher" && !it.pkg.startsWith("net.jkos.launcher.")) } // Of these, only our own Tonearm and News.
                .sortedWith(compareBy(byLabel) { it.label })
            main.post { apps = list; onReload() }
        }
    }

    fun find(key: String): App? = apps.firstOrNull { it.key == key }

    /** Really uninstalled (or its profile removed), not just paused or on storage that's away. */
    fun gone(key: String): Boolean {
        val (cn, user) = parse(key) ?: return true
        return try { la.getApplicationInfo(cn.packageName, 0, user); false }
        catch (e: PackageManager.NameNotFoundException) { true } catch (e: Exception) { false }
    }

    /** An app's own shortcuts. Android answers only the default home app; a few binder calls, so off main. */
    fun shortcuts(key: String): List<Shortcut> = runCatching {
        val (cn, user) = parse(key) ?: return emptyList()
        if (!la.hasShortcutHostPermission()) return emptyList()
        val q = LauncherApps.ShortcutQuery().setPackage(cn.packageName)
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
        la.getShortcuts(q, user).orEmpty().filter { it.isEnabled && it.activity.let { a -> a == null || a == cn } }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank })).take(4)
            .mapNotNull { s ->
                val label = s.shortLabel?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Shortcut(label) { runCatching { la.startShortcut(s, null, null) } }
            }
    }.getOrDefault(emptyList())

    private fun parse(key: String): Pair<ComponentName, UserHandle>? {
        val comp = key.substringBefore('@')
        val serial = key.substringAfter('@', "").toLongOrNull() ?: return null
        val user = um.getUserForSerialNumber(serial) ?: return null
        val cn = ComponentName.unflattenFromString(comp) ?: return null
        return cn to user
    }

    fun launch(key: String, bounds: Rect? = null): Boolean = try {
        val (cn, user) = find(key)?.let { it.component to it.user } ?: parse(key) ?: return false
        la.startMainActivity(cn, user, bounds, null)
        true
    } catch (e: Exception) { false }

    fun info(key: String) {
        val (cn, user) = find(key)?.let { it.component to it.user } ?: parse(key) ?: return
        runCatching { la.startAppDetailsActivity(cn, user, null, null) }
    }

    fun uninstall(ctx: Context, key: String) {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${pkgOf(key)}"))
                .apply { parse(key)?.let { putExtra(Intent.EXTRA_USER, it.second) } }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    // ── Dithered icons ───────────────────────────────────────────────────────

    /** A new style or palette invalidates every rendered icon. */
    fun setStyle(style: String, ink: Ink) {
        val k = "$style|${ink.hashCode()}"
        if (k == inkKey) return
        val first = inkKey.isEmpty()
        inkKey = k; iconStyle = style
        currentInk = ink
        if (!first) {
            icons.clear()
            io.execute { iconDir.listFiles()?.forEach { it.delete() } }
        }
    }

    @Volatile private var currentInk: Ink? = null
    private val pending = HashSet<String>()

    private fun fileFor(key: String) = File(iconDir, inkKey.hashCode().toString(16) + "_" + key.hashCode().toString(16) + ".png")

    /** Synchronously decodes already-rendered icons (tiny PNGs) for the keys Home shows first. */
    fun warm(keys: List<String>) {
        for (k in keys) {
            if (icons.containsKey(k)) continue
            val f = fileFor(k)
            if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { icons[k] = it.asImageBitmap() }
        }
    }

    /** An updated app may have a new icon: drop the old render, and the screen asks again. */
    private fun forgetIcon(pkg: String) {
        val keys = apps.filter { it.pkg == pkg }.map { it.key }
        io.execute {
            keys.forEach { fileFor(it).delete() }
            main.post { keys.forEach { icons.remove(it) } }
        }
    }

    fun request(key: String) {
        if (icons.containsKey(key) || !pending.add(key)) return
        val style = iconStyle
        val ink = currentInk ?: return
        val tag = inkKey
        io.execute {
            val f = fileFor(key)
            val bmp = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
            val img = bmp?.asImageBitmap() ?: run {
                val (cn, user) = parse(key) ?: return@execute
                val info = la.resolveActivity(Intent(Intent.ACTION_MAIN).setComponent(cn), user) ?: return@execute
                val d = info.getIcon(0)
                val out = if (style == "glyph") smallIcon(d) else Dither.render(d, ink, color = style == "color")
                runCatching { f.outputStream().use { out.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) } }
                out
            }
            // The face changed while this was drawing: draw it again in the new one.
            main.post { pending.remove(key); if (tag == inkKey) icons[key] = img else request(key) }
        }
    }
}
