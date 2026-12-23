package net.jkos.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import net.jkos.launcher.jkos.Auth
import net.jkos.launcher.jkos.Jkos
import net.jkos.launcher.jkos.News

/**
 * Where jkAuth's sign-in returns (`<applicationId>:/oauth2redirect?code&state`). It hands the
 * URI to Auth — which holds the path, the state and the PKCE verifier — and goes Home.
 */
class RedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Auth.init(applicationContext)
        intent?.dataString?.let { raw ->
            scope.launch { Auth.completeSignIn(raw); News.again(); Jkos.refresh() }
        }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    companion object { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main) }
}

/** Health Connect shows this when asked why the launcher wants steps and calories. */
class HealthRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = Prefs(this).load().worn()
        val ink = c.ink(null)
        setContent {
            CompositionLocalProvider(LocalInk provides ink) {
                Column(Modifier.fillMaxSize().einkPanel(ink, c.texture).windowInsetsPadding(WindowInsets.safeDrawing).padding(28.dp)) {
                    Tape("Health data")
                    Spacer(Modifier.height(18.dp))
                    T("Steps and calories, today only", size = 24.sp, family = headingFace(), weight = FontWeight.SemiBold)
                    Spacer(Modifier.height(14.dp))
                    T("jkOS Launcher reads two totals from Health Connect, today's steps and calories burned, to show them on the home screen. " +
                        "It reads nothing else, writes nothing, and sends neither total anywhere: not to jkOS, not to any server.",
                        size = 15.sp, color = ink.muted, lineHeight = 22.sp)
                }
            }
        }
    }
}
