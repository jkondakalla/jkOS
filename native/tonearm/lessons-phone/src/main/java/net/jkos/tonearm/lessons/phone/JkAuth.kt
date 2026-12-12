package net.jkos.tonearm.lessons.phone

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * jkAuth's native sign-in (apps/jkauth/src/routes/native.js), the same flow jkOS Alpha uses
 * (native/android/ordeck/.../auth): PKCE and state in a Custom Tab, then a code for tokens.
 *
 * The refresh token is sealed with a Keystore key and kept in no-backup storage; the access
 * token only in memory. Refresh is serialised, because jkAuth rotates refresh tokens and two
 * refreshes racing would spend the same one twice and sign the person out.
 */
class JkAuth internal constructor(private val context: Context, private val config: LessonsConfig) {
    private val mutex = Mutex()
    private val dir = File(context.noBackupFilesDir, "sylibos-auth").apply { mkdirs() }
    private val box = KeystoreBox("sylibos-session")
    @Volatile private var access: String? = null
    @Volatile private var accessExpiresAt = 0L

    val signedIn: Boolean get() = File(dir, SESSION).exists()

    fun beginSignIn(activity: Activity) {
        val verifier = b64(random(32))
        val state = b64(random(16))
        write(PENDING, JSONObject().put("verifier", verifier).put("state", state).put("at", System.currentTimeMillis()))
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val url = "${config.authOrigin}/auth/native/authorize?response_type=code" +
            "&client_id=${enc(config.clientId)}&redirect_uri=${enc(config.redirectUri)}" +
            "&code_challenge=${enc(challenge)}&code_challenge_method=S256&state=${enc(state)}"
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(activity, Uri.parse(url))
    }

    /** The redirect, from [RedirectActivity]. Returns null on success, or what went wrong. */
    suspend fun completeSignIn(raw: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!raw.startsWith("${config.redirectUri}?")) return@withLock "That sign-in link wasn't for this app."
            val q = Uri.parse(raw)
            val pending = read(PENDING)
            File(dir, PENDING).delete() // one attempt, one redirect
            val state = q.getQueryParameter("state")
            if (pending == null || state == null ||
                !MessageDigest.isEqual(state.toByteArray(), pending.getString("state").toByteArray()) ||
                System.currentTimeMillis() - pending.getLong("at") > 10 * 60_000
            ) return@withLock "That sign-in didn't come from this app. Try again."
            q.getQueryParameter("error")?.let { return@withLock if (it == "access_denied") "Sign-in cancelled." else "Sign-in failed ($it)." }
            val code = q.getQueryParameter("code") ?: return@withLock "Sign-in returned no code."
            val res = Http.post("${config.authOrigin}/auth/native/token", JSONObject()
                .put("grant_type", "authorization_code").put("code", code)
                .put("code_verifier", pending.getString("verifier"))
                .put("client_id", config.clientId).put("redirect_uri", config.redirectUri).toString())
            if (res.code != 200) return@withLock "jkOS refused the sign-in (${res.code})."
            adopt(JSONObject(res.text))
            null
        }
    }

    /** A live access token, renewed a minute before it runs out. Throws [SignedOut] when there is no session. */
    suspend fun accessToken(): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val a = access
            if (a != null && System.currentTimeMillis() < accessExpiresAt - 60_000) a else refreshLocked()
        }
    }

    /** After a 401: renew once, unless someone else already did. */
    suspend fun renewAfter(rejected: String): String = withContext(Dispatchers.IO) {
        mutex.withLock { if (access != null && access != rejected) access!! else refreshLocked() }
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val refresh = read(SESSION)?.getString("refresh_token")
            if (refresh != null) runCatching {
                Http.post("${config.authOrigin}/auth/native/revoke", JSONObject().put("client_id", config.clientId).put("token", refresh).toString())
            }
            File(dir, SESSION).delete()
            access = null
        }
    }

    private fun refreshLocked(): String {
        val refresh = read(SESSION)?.getString("refresh_token") ?: throw SignedOut()
        val res = Http.post("${config.authOrigin}/auth/native/token", JSONObject()
            .put("grant_type", "refresh_token").put("refresh_token", refresh).put("client_id", config.clientId).toString())
        if (res.code == 400 || res.code == 401) { File(dir, SESSION).delete(); access = null; throw SignedOut() }
        if (res.code != 200) throw IOException("jkAuth answered ${res.code}")
        return adopt(JSONObject(res.text))
    }

    private fun adopt(grant: JSONObject): String {
        val token = grant.getString("access_token")
        write(SESSION, JSONObject().put("refresh_token", grant.getString("refresh_token")))
        access = token
        accessExpiresAt = System.currentTimeMillis() + grant.getLong("expires_in") * 1000
        return token
    }

    private fun write(name: String, o: JSONObject) {
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(box.seal(o.toString().toByteArray()))
        tmp.renameTo(File(dir, name))
    }

    private fun read(name: String): JSONObject? = File(dir, name).takeIf { it.exists() }
        ?.let { box.open(it.readBytes()) }?.let { JSONObject(String(it)) }

    private companion object {
        const val SESSION = "session"
        const val PENDING = "pending"
        val rng = SecureRandom()
        fun random(n: Int) = ByteArray(n).also(rng::nextBytes)
        fun b64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
    }
}

class SignedOut : IOException("signed out of jkOS")

/** AES-GCM with a key that never leaves the Keystore. A blob that won't open reads as absent. */
internal class KeystoreBox(private val alias: String) {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }

    fun seal(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return byteArrayOf(c.iv.size.toByte()) + c.iv + c.doFinal(plain)
    }

    fun open(blob: ByteArray): ByteArray? = runCatching {
        val n = blob[0].toInt()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 1, n))
        c.doFinal(blob, 1 + n, blob.size - 1 - n)
    }.getOrNull()
}
