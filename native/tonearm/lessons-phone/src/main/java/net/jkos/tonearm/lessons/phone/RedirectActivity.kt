package net.jkos.tonearm.lessons.phone

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Where jkAuth's redirect lands. Finishes the sign-in, starts a sync, and closes itself. */
class RedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = intent?.dataString
        if (raw == null) { finish(); return }
        val app = applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            val problem = Lessons.auth.completeSignIn(raw)
            if (problem == null) {
                Lessons.syncNow(app)
                Toast.makeText(app, "Signed in to jkOS. Lessons are on their way to your watch.", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(app, problem, Toast.LENGTH_LONG).show()
            }
            finish()
        }
    }
}
