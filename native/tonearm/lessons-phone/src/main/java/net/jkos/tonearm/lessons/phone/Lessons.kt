package net.jkos.tonearm.lessons.phone

import android.app.Activity
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Where Tonearm's companion talks to the lesson half.
 *
 *     Lessons.init(this, LessonsConfig(...))      // Application.onCreate
 *     Lessons.signIn(activity)                    // a "Sign in to jkOS" button
 *     Lessons.syncNow(context)                    // pull to refresh, and after sign-in
 *
 * Everything else happens on its own: a sync every few hours on any network, and one whenever
 * the watch sends answers or asks for fresh lessons.
 */
data class LessonsConfig(
    /** SylibOS's API base, e.g. https://sylibos.jkos.net (requests go to `$apiBase/api/…`). */
    val apiBase: String,
    /** jkAuth's origin, e.g. https://auth.jkos.net. */
    val authOrigin: String,
    /** Tonearm's jkAuth native client id, and the redirect it registered. */
    val clientId: String,
    val redirectUri: String,
    /** How this phone names itself to SylibOS's device list. */
    val deviceName: String = "Tonearm phone",
    val syncEveryHours: Long = 4,
)

object Lessons {
    @Volatile private var cfg: LessonsConfig? = null
    internal val config: LessonsConfig get() = cfg ?: error("Lessons.init was not called")
    internal lateinit var auth: JkAuth
        private set

    fun init(context: Context, config: LessonsConfig) {
        cfg = config
        auth = JkAuth(context.applicationContext, config)
        val periodic = PeriodicWorkRequestBuilder<SyncWorker>(config.syncEveryHours, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("sylibos-sync", ExistingPeriodicWorkPolicy.KEEP, periodic)
    }

    fun signIn(activity: Activity) = auth.beginSignIn(activity)

    val signedIn: Boolean get() = auth.signedIn

    suspend fun signOut() = auth.signOut()

    /** Sync as soon as there is a network. Repeated calls fold into one. */
    fun syncNow(context: Context) {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("sylibos-sync-now", ExistingWorkPolicy.REPLACE, req)
    }
}
