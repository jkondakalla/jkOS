package net.jkos.kouros

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import net.jkos.app.alpha.AppWork
import net.jkos.app.alpha.auth.Auth
import net.jkos.app.alpha.kouros.PlaybackService

class KourosApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Auth.init(this)
    }
}

class MainActivity : ComponentActivity() {
    companion object {
        /** The playback notification was tapped: the root opens the player once, and clears this. */
        val playerAsked = MutableStateFlow(false)
    }

    /** Only the one screen name is read from an intent; anything else is ignored. */
    private fun take(intent: Intent?) {
        if (intent?.getStringExtra(AppWork.EXTRA_OPEN) == AppWork.OPEN_NOW_PLAYING) playerAsked.value = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        // Always the dark face, so the system bars' icons are always light.
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            val look by Auth.look.collectAsState()
            KourosTheme(look) { Root() }
        }
    }

    override fun onStop() {
        super.onStop()
        PlaybackService.checkpoint()
    }
}

/**
 * The sign-in redirect lands here. It hands the URI to Auth, which checks the path, the state and
 * the pending attempt before anything is exchanged, and brings MainActivity back over the tab.
 */
class RedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.dataString?.let { raw -> AppWork.scope.launch { Auth.completeSignIn(raw) } }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
