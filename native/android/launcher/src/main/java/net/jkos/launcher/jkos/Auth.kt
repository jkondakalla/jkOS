package net.jkos.launcher.jkos

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.jkos.launcher.R
import org.json.JSONObject
import java.io.IOException

/** The facts this build was generated with (src/<debug|release>/res/values/shell.xml). */
class ShellConfig(
    /** App id → its API base (`${base}/api/…`). jkOS Launcher reaches BeigeBoard alone. */
    val apiBases: Map<String, String>,
    val authOrigin: String,
    val clientId: String,
    val redirectUri: String,
    val environment: String,
) {
    companion object {
        fun load(context: Context) = ShellConfig(
            apiBases = context.resources.getStringArray(R.array.api_apps)
                .zip(context.resources.getStringArray(R.array.api_bases)).toMap(),
            authOrigin = context.getString(R.string.auth_origin),
            clientId = context.getString(R.string.client_id),
            redirectUri = context.getString(R.string.redirect_uri),
            environment = context.getString(R.string.environment),
        )
    }
}

class SignedOutException : IOException("signed out")

/**
 * The launcher's jkOS session — jkAuth's native sign-in (apps/jkauth/src/routes/native.js),
 * the same protocol jkOS Alpha speaks, under this app's own client id.
 *
 *  · Sign-in: PKCE + state, sealed to disk before the browser opens, so the redirect can be
 *    finished by a process that did not start it.
 *  · The refresh token lives only in [SessionStore] (Keystore-sealed, no-backup). The access
 *    token lives only in memory.
 *  · ⚠️ REFRESH IS SERIALISED by [mutex]: jkAuth rotates refresh tokens, and two concurrent
 *    refreshes would spend one twice and burn the session. The new refresh token is written
 *    BEFORE the new access token is used.
 */
object Auth {
    lateinit var config: ShellConfig
        private set
    internal lateinit var store: SessionStore
        private set

    var user by mutableStateOf<User?>(null)
        private set
    var aud by mutableStateOf<Set<String>>(emptySet())
        private set
    var message by mutableStateOf<String?>(null)

    private val mutex = Mutex()
    private var access: String? = null
    private var accessExpiresAtMs = 0L
    private const val PENDING_MAX_MS = 15 * 60 * 1000L
    private const val RENEW_BEFORE_MS = 60_000L

    fun init(context: Context) {
        if (::config.isInitialized) return
        config = ShellConfig.load(context)
        store = SessionStore(context)
        store.readSession()?.let { user = it.user; aud = it.aud }
    }

    /** Open jkAuth's authorize page in the browser (its engine, never ours: no WebView here). */
    fun beginSignIn(activity: Activity) {
        val pkce = Pkce.create()
        store.writePending(pkce, System.currentTimeMillis())
        message = null
        val url = authorizeUrl(config.authOrigin, config.clientId, config.redirectUri, pkce)
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        }.onFailure { message = "No browser to sign in with." }
    }

    /** RedirectActivity hands the whole redirect URI here. */
    suspend fun completeSignIn(raw: String): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            val q = parseRedirect(raw, config.redirectUri) ?: return@withLock
            val pending = store.readPending()
            store.clearPending()
            val state = q["state"]
            if (pending == null || state == null || !constantTimeEquals(state, pending.state)
                || System.currentTimeMillis() - pending.createdAtMs > PENDING_MAX_MS
            ) {
                message = "That sign-in didn't come from this launcher. Try again."
                return@withLock
            }
            q["error"]?.let { e ->
                message = if (e == "access_denied") "Sign-in cancelled." else "Sign-in failed ($e)."
                return@withLock
            }
            val code = q["code"] ?: run { message = "Sign-in returned no code."; return@withLock }
            val body = JSONObject()
                .put("grant_type", "authorization_code").put("code", code)
                .put("code_verifier", pending.verifier).put("client_id", config.clientId)
                .put("redirect_uri", config.redirectUri)
            val res = try {
                Http.request("POST", "${config.authOrigin}/auth/native/token", json = body.toString())
            } catch (e: IOException) {
                message = "Couldn't reach jkOS: ${e.message}"
                return@withLock
            }
            if (!res.ok) {
                message = if (res.code == 400) "jkOS doesn't know this launcher yet (deploy jkAuth)." else "jkOS refused the sign-in (${res.code})."
                return@withLock
            }
            adopt(AuthModels.tokenGrant(res.text))
            message = null
        }
    }

    suspend fun accessToken(): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val a = access
            if (a != null && System.currentTimeMillis() < accessExpiresAtMs - RENEW_BEFORE_MS) a else refreshLocked()
        }
    }

    suspend fun renewAfterRejection(rejected: String): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val a = access
            if (a != null && a != rejected && System.currentTimeMillis() < accessExpiresAtMs - RENEW_BEFORE_MS) a else refreshLocked()
        }
    }

    /** Sign out here AND on the server (revoke), then forget everything jkOS gave us. */
    suspend fun signOut(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            store.readSession()?.let { s ->
                try {
                    Http.request("POST", "${config.authOrigin}/auth/native/revoke",
                        json = JSONObject().put("client_id", config.clientId).put("token", s.refreshToken).toString())
                } catch (_: IOException) {
                    // Offline: the server-side session ends at its own idle timeout.
                }
            }
            forgetLocked()
        }
    }

    private fun refreshLocked(): String {
        val session = store.readSession() ?: run { forgetLocked(); throw SignedOutException() }
        val body = JSONObject().put("grant_type", "refresh_token")
            .put("refresh_token", session.refreshToken).put("client_id", config.clientId)
        val res = Http.request("POST", "${config.authOrigin}/auth/native/token", json = body.toString())
        when {
            res.ok -> return adopt(AuthModels.tokenGrant(res.text))
            res.code == 400 || res.code == 401 -> {
                forgetLocked()
                message = "You were signed out of jkOS."
                throw SignedOutException()
            }
            else -> throw IOException("token refresh failed (${res.code})")
        }
    }

    private fun adopt(grant: TokenGrant): String {
        val a = Claims.audOf(grant.accessToken)
        store.writeSession(grant.refreshToken, grant.user, a, grant.familyId) // FIRST: the old one is spent
        access = grant.accessToken
        accessExpiresAtMs = System.currentTimeMillis() + grant.expiresInSec * 1000
        user = grant.user
        aud = a
        return grant.accessToken
    }

    private fun forgetLocked() {
        access = null
        accessExpiresAtMs = 0
        store.clearSession()
        store.clearPending()
        store.clearPrefs()
        user = null
        aud = emptySet()
    }
}

class ApiException(val service: String, val code: Int) : IOException("$service answered $code")

/**
 * ⚠️ THE ONE PLACE A REQUEST GETS THE TOKEN. A client is built for one [root] and attaches
 * `Authorization: Bearer` only to URLs that start with it, so no stray URL can carry the token
 * to another host or service. Redirects are never followed (Http); a 401 or 3xx renews once.
 */
class BearerClient(private val service: String, private val root: () -> String) {
    fun authorized(url: String): Boolean = url.startsWith(root())

    private fun refused(r: HttpResult) = r.code == 401 || r.code in 300..399

    internal suspend fun call(method: String, target: String, json: String? = null): HttpResult = withContext(Dispatchers.IO) {
        check(authorized(target))
        val headers = { t: String -> mapOf("Authorization" to "Bearer $t", "Accept" to "application/json") }
        var token = Auth.accessToken()
        var r = Http.request(method, target, headers(token), json, 20_000)
        if (refused(r)) {
            token = Auth.renewAfterRejection(token)
            r = Http.request(method, target, headers(token), json, 20_000)
        }
        if (!r.ok) throw ApiException(service, r.code)
        r
    }
}
