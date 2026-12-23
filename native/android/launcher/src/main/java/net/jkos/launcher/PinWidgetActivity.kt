package net.jkos.launcher

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.jkos.launcher.jkos.Auth
import net.jkos.launcher.jkos.Jkos

/**
 * "Add to home screen" in another app (Claude's widget card is one) lands here, by the system's
 * CONFIRM_PIN_APPWIDGET. It has to be exported to be found, so it trusts nothing it is handed:
 * the request must still be open, its provider must be one the phone really has, and nothing is
 * placed until the person presses Add.
 */
class PinWidgetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Widgets.init(this)
        Auth.init(this)
        Jkos.warm()
        val req = runCatching { getSystemService(LauncherApps::class.java).getPinItemRequest(intent) }.getOrNull()
        val info = req?.takeIf { it.isValid && it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET }
            ?.let { runCatching { it.getAppWidgetProviderInfo(this) }.getOrNull() }?.takeIf(Widgets::offered)
        if (req == null || info == null) { finish(); return }

        val pm = packageManager
        val name = runCatching { info.loadLabel(pm) }.getOrNull() ?: "Widget"
        val from = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString() }.getOrDefault(info.provider.packageName)

        val c = Prefs(this).load().worn()
        val ink = c.ink(Jkos.look)
        val bars = if (ink.dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            CompositionLocalProvider(LocalInk provides ink, LocalVoice provides Voice.of(c.type), LocalFx provides c.fx) {
                Column(Modifier.fillMaxSize().einkPanel(ink, c.texture).windowInsetsPadding(WindowInsets.safeDrawing).padding(28.dp), verticalArrangement = Arrangement.Center) {
                    Tape("New widget")
                    Spacer(Modifier.height(18.dp))
                    T("Add $name to Home?", size = 28.sp, family = headingFace(), weight = FontWeight.SemiBold, fx = Fx.Press)
                    Spacer(Modifier.height(10.dp))
                    T("From $from. You can move, resize or remove it by holding it.", size = 15.sp, color = ink.muted, lineHeight = 21.sp)
                    Spacer(Modifier.height(26.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Key("Not now", Modifier.weight(1f)) { finish() }
                        Key("Add", Modifier.weight(1f), primary = true) { add(req) }
                    }
                }
            }
        }
    }

    private fun add(req: LauncherApps.PinItemRequest) {
        val id = Widgets.host.allocateAppWidgetId()
        val info = req.getAppWidgetProviderInfo(this) ?: return finish()
        if (Widgets.bind(id, info)) { accept(req, id); return }
        // The first widget from an app: the system asks too, and can be told to always allow.
        asked = { ok -> if (ok) accept(req, id) else { Widgets.drop(id); finish() } }
        runCatching { ask.launch(Widgets.askToBind(id, info)) }.onFailure { asked(false) }
    }

    private var asked: (Boolean) -> Unit = {}
    private val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { asked(it.resultCode == RESULT_OK) }

    /** Bound to us by now: tell the app that asked, and leave it for Home to place. */
    private fun accept(req: LauncherApps.PinItemRequest, id: Int) {
        val ok = runCatching { req.isValid && req.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id) }) }.getOrDefault(false)
        if (ok) {
            Widgets.incoming += id
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else Widgets.drop(id)
        finish()
    }
}
