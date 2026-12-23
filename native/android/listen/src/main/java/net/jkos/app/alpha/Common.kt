package net.jkos.app.alpha

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import net.jkos.app.alpha.auth.SignedOutException

// What every app built on this library shares: sign-in (auth/), KourOS's player and API
// (kouros/), and the few things below. An app brings its own screens and look.

object AppWork {
    /** Work that must outlive a screen or the service (posting a listen, finishing sign-in). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The extra the playback notification's intent carries. Naming a screen is all it can do. */
    const val EXTRA_OPEN = "net.jkos.app.alpha.open"
    const val OPEN_NOW_PLAYING = "now-playing"
}

fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Something to load, with its loading and failed states drawn the same way everywhere. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

suspend fun <T> attempt(block: suspend () -> T): Load<T> = try {
    Load.Ready(block())
} catch (e: CancellationException) {
    throw e
} catch (e: SignedOutException) {
    Load.Failed("Signed out.")
} catch (e: Exception) {
    Load.Failed(e.message ?: "Something went wrong.")
}
