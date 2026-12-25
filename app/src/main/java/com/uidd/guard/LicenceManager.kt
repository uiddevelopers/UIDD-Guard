package com.uidd.guard

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The one place that decides "is the app licensed?". Every screen asks [isLicensed].
 *
 * Server: POST https://uiddevelopers.com/api/licence/verify  {key, app, device}  → JSON.
 * No secrets live in the app. The key and last good answer are kept in EncryptedSharedPreferences.
 */
object LicenceManager {
    private const val TAG = "LicenceManager"
    const val VERIFY_URL = "https://uiddevelopers.com/api/licence/verify"
    const val APP_ID = "uidd-guard"
    const val BUY_URL = "https://uiddevelopers.com/apps/uidd-guard#buy"
    const val HELP_URL = "https://uiddevelopers.com/contact"
    const val PRICE_LABEL = "LKR 5,000"

    private const val RECHECK_AFTER_MS = 24L * 60 * 60 * 1000        // silent re-check after 24 h
    private const val OFFLINE_GRACE_MS = 7L * 24 * 60 * 60 * 1000    // keep working offline for 7 days
    private const val TIMEOUT_MS = 15_000

    private val KEY_RE = Regex("^UIDD(-[A-HJ-NP-Z2-9]{5}){4}$")

    /** Whether this build requires a licence (GitHub edition: yes; Google Play edition: no, Play billing rules). */
    val required: Boolean get() = BuildConfig.LICENCE_REQUIRED

    // ---------------------------------------------------------------- storage

    @Volatile private var prefsCache: SharedPreferences? = null

    private fun prefs(c: Context): SharedPreferences {
        prefsCache?.let { return it }
        synchronized(this) {
            prefsCache?.let { return it }
            val ctx = c.applicationContext
            val p = try { encrypted(ctx) } catch (e: Exception) {
                // A broken keystore entry (rare, e.g. after a device restore): start again with a fresh store.
                Log.w(TAG, "Encrypted prefs unreadable, resetting", e)
                ctx.deleteSharedPreferences("uidd_licence")
                encrypted(ctx)
            }
            prefsCache = p
            return p
        }
    }

    private fun encrypted(ctx: Context): SharedPreferences {
        val master = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(ctx, "uidd_licence", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    data class Licence(
        val key: String, val plan: String, val holder: String, val expiresOn: String?,
        val devices: Int, val maxDevices: Int, val checkedAt: Long,
    )

    fun saved(c: Context): Licence? {
        val p = prefs(c)
        val key = p.getString("key", null) ?: return null
        return Licence(key, p.getString("plan", "") ?: "", p.getString("holder", "") ?: "",
            p.getString("expires_on", null), p.getInt("devices", 1), p.getInt("max_devices", 1), p.getLong("checked_at", 0L))
    }

    private fun save(c: Context, key: String, j: JSONObject) {
        prefs(c).edit()
            .putString("key", key)
            .putString("plan", j.optString("plan", ""))
            .putString("holder", j.optString("holder", ""))
            .putString("expires_on", if (j.isNull("expires_on")) null else j.optString("expires_on").takeIf { it.isNotBlank() })
            .putInt("devices", j.optInt("devices", 1))
            .putInt("max_devices", j.optInt("max_devices", 1))
            .putLong("checked_at", System.currentTimeMillis())
            .apply()
    }

    /** Removes the licence from this phone (does not free the device slot on the server). */
    fun remove(c: Context, message: String? = null) {
        prefs(c).edit().clear().apply()
        pendingMessage = message
    }

    /** A message for the activation screen (why the licence was removed or locked). */
    @Volatile var pendingMessage: String? = null

    // ---------------------------------------------------------------- state

    enum class State { LICENSED, NO_LICENCE, EXPIRED, NEEDS_CONNECTION }

    fun state(c: Context): State {
        if (!required) return State.LICENSED
        val l = saved(c) ?: return State.NO_LICENCE
        if (isExpired(l.expiresOn)) return State.EXPIRED
        val age = System.currentTimeMillis() - l.checkedAt
        // A check "in the future" means the clock was moved back: treat it as needing a fresh check.
        if (age < -RECHECK_AFTER_MS || age > OFFLINE_GRACE_MS) return State.NEEDS_CONNECTION
        return State.LICENSED
    }

    fun isLicensed(c: Context) = state(c) == State.LICENSED

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** expires_on null = never expires. Locked once today is after the expiry date. */
    fun isExpired(expiresOn: String?): Boolean = expiresOn != null && today() > expiresOn

    fun stateMessage(c: Context): String? = when (state(c)) {
        State.EXPIRED -> message("expired")
        State.NEEDS_CONNECTION -> "Connect to the internet so UIDD Guard can check your licence. It has not been checked for over 7 days."
        else -> null
    }

    // ---------------------------------------------------------------- key helpers

    /** Normalises what the user typed or pasted into UIDD-XXXXX-XXXXX-XXXXX-XXXXX form. */
    fun format(input: String): String {
        val raw = input.uppercase(Locale.US).filter { it in 'A'..'Z' || it in '0'..'9' }
        if (raw.isEmpty()) return ""
        if ("UIDD".startsWith(raw)) return raw                    // still typing the prefix
        val body = (if (raw.startsWith("UIDD")) raw.substring(4) else raw).take(20)
        return "UIDD-" + body.chunked(5).joinToString("-")
    }

    fun looksValid(key: String) = KEY_RE.matches(key.trim().uppercase(Locale.US))

    /** UIDD-*****-*****-*****-AB123 */
    fun masked(key: String): String {
        val parts = key.split('-')
        if (parts.size != 5) return "UIDD-*****-*****-*****-*****"
        return "UIDD-*****-*****-*****-" + parts[4]
    }

    /**
     * Stable per-phone ID: SHA-256(ANDROID_ID + package name), hex. ANDROID_ID survives reinstalls of an app signed
     * with the same key, so a reinstall does not use up a second device slot. No permission needed.
     */
    @SuppressLint("HardwareIds")
    fun deviceId(c: Context): String {
        var id = Settings.Secure.getString(c.contentResolver, Settings.Secure.ANDROID_ID)
        if (id.isNullOrBlank() || id == "9774d56d682e549c") {
            // Very old/buggy devices: fall back to an ID kept in the licence store.
            val p = prefs(c)
            id = p.getString("fallback_id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("fallback_id", it).apply() }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest((id + c.packageName).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // ---------------------------------------------------------------- server

    sealed class Result {
        data class Valid(val licence: Licence) : Result()
        data class Invalid(val reason: String, val message: String) : Result()
        object Offline : Result()
        data class ServerError(val code: Int) : Result()
    }

    fun message(reason: String?): String = when (reason) {
        "unknown_key" -> "This licence key is not correct. Check it and try again."
        "wrong_app" -> "This key is for a different UIDD app."
        "revoked" -> "This licence was cancelled. Contact UIDD."
        "expired" -> "This licence has expired. Buy a new one to continue."
        "device_limit" -> "This key is already used on the maximum number of devices."
        "too_many_requests" -> "Too many tries. Wait 10 minutes and try again."
        "offline" -> "No internet connection"
        else -> "The licence could not be checked. Try again later."
    }

    /** One request to the server. Never call this in a loop: the server allows ~60 checks per 10 minutes per network. */
    fun verify(c: Context, keyInput: String): Result {
        val key = keyInput.trim().uppercase(Locale.US)
        val body = JSONObject().put("key", key).put("app", APP_ID).put("device", deviceId(c)).toString()
        val conn: HttpURLConnection
        val code: Int
        val text: String
        try {
            conn = URL(VERIFY_URL).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "UIDD-Guard/${BuildConfig.VERSION_NAME}")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            code = conn.responseCode
            text = ((if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }) ?: ""
            conn.disconnect()
        } catch (e: IOException) {
            return Result.Offline
        }
        if (code == 429) return Result.Invalid("too_many_requests", message("too_many_requests"))
        val j = try { JSONObject(text) } catch (_: Exception) { return Result.ServerError(code) }
        if (!j.has("valid")) return Result.ServerError(code)
        if (j.optBoolean("valid")) {
            if (j.optString("app", APP_ID) != APP_ID) return Result.Invalid("wrong_app", message("wrong_app"))
            save(c, key, j)
            return Result.Valid(saved(c)!!)
        }
        val reason = if (j.isNull("reason")) "unknown" else j.optString("reason")
        return Result.Invalid(reason, message(reason))
    }

    /** Reasons that mean the saved licence is no longer good and must be removed. */
    private val REMOVE_REASONS = setOf("revoked", "expired", "wrong_app", "unknown_key")

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var checking = false

    /**
     * Silent re-check at app start when the last good check is older than 24 hours. Runs at most once at a time.
     * [onLocked] is called (on a background thread) if the licence was removed.
     */
    fun recheckIfStale(c: Context, onLocked: (String) -> Unit) {
        if (!required || checking) return
        val l = saved(c) ?: return
        if (System.currentTimeMillis() - l.checkedAt in 0..RECHECK_AFTER_MS) return
        checking = true
        val app = c.applicationContext
        executor.execute {
            try {
                when (val r = verify(app, l.key)) {
                    is Result.Valid -> Unit                                   // saved data updated in verify()
                    is Result.Invalid -> if (r.reason in REMOVE_REASONS) { remove(app, r.message); onLocked(r.message) }
                    else -> Unit                                              // offline / server error: keep the 7-day grace
                }
            } finally { checking = false }
        }
    }
}
