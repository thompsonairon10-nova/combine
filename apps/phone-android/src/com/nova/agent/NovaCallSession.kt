package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * vc225 (build 34) — LEG 7 CALL RECORDS, token half
 * (bundle call-runtime/INTEGRATION.md: "Implement
 * per-user scoped session tokens before mobile
 * deployment. Never embed the server admin token in the
 * APK. Android uses Keystore-backed credentials.").
 *
 * NovaCallSession holds the two tokens the live/call legs
 * authenticate with, and NOTHING else:
 *  - the DEVICE token: the per-device credential for the
 *    owner's private backend (the existing Nova Powers
 *    pairing is inspected + retained — no replacement
 *    pairing is generated here). It is stored ONLY as a
 *    NovaKeyVault "enc1:" token in settings; the plaintext
 *    never touches the store JSON, a log, or the APK's
 *    assets. It arrives by the owner's pairing step
 *    (CREDENTIAL-CHECKLIST.md B3); until he pairs it,
 *    [deviceToken] is "" and the live/call legs refuse
 *    cleanly instead of inventing a credential.
 *  - the SCOPED SESSION token: short-lived, minted by the
 *    backend's POST /v1/session (deploy server), scoped to
 *    one purpose (e.g. "calls:read"), cached encrypted
 *    with its expiry and refreshed on expiry or on a 401.
 *    The Android side uses it for GET /messages and
 *    GET /messages/{id}/recording. The server ADMIN token
 *    is NEVER requested, stored, or sent from the APK.
 *
 * Android-bound only at the Keystore edge (NovaKeyVault
 * needs a Context for getOrCreateKey); the token-shape +
 * expiry decisions are pure and fixture-pinnable.
 */
object NovaCallSession {

    /** Settings key: the device token, as an "enc1:" token. */
    const val DEVICE_TOKEN_KEY = "liveDeviceToken"

    /** Settings key: the cached scoped token as JSON
     *  {"token":"enc1:…","scope":"…","expires_at":…}. */
    const val SCOPED_TOKEN_KEY = "callScopedToken"

    const val CALLS_READ_SCOPE = "calls:read"

    data class ScopedToken(
        val token: String,
        val scope: String,
        val expiresAtMs: Long
    )

    /** A scoped token is expired at its expiry (30 s of
     *  clock grace). Expired tokens are never sent
     *  (ACCEPTANCE.md #9). */
    fun isExpired(token: ScopedToken, nowMs: Long = System.currentTimeMillis()): Boolean =
        token.expiresAtMs > 0 && nowMs + 30_000L >= token.expiresAtMs

    /** The stored device token (plaintext, transient), or
     *  "" when the backend has not been paired yet. */
    fun deviceToken(ctx: Context): String {
        return try {
            val enc = NovaStore.settings().optString(DEVICE_TOKEN_KEY, "")
            if (enc.isEmpty()) return ""
            val key = NovaKeyVault.getOrCreateKey(ctx)
            NovaKeyVault.decrypt(key, enc)
        } catch (e: Exception) {
            ""
        }
    }

    /** Store a device token the owner supplied at pairing
     *  time. Returns false when the token is blank or the
     *  Keystore write fails — nothing is stored half-way. */
    fun storeDeviceToken(ctx: Context, token: String): Boolean {
        if (token.isBlank()) return false
        return try {
            val key = NovaKeyVault.getOrCreateKey(ctx)
            val enc = NovaKeyVault.encrypt(key, token)
            NovaStore.mutate {
                NovaStore.settings().put(DEVICE_TOKEN_KEY, enc)
            }
            NovaStore.saveNow()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Forget the device token (unpair the backend). */
    fun clearDeviceToken() {
        try {
            NovaStore.mutate {
                NovaStore.settings().remove(DEVICE_TOKEN_KEY)
                NovaStore.settings().remove(SCOPED_TOKEN_KEY)
            }
            NovaStore.saveNow()
        } catch (e: Exception) { }
    }

    /** The cached scoped token for [scope], or null when
     *  none is cached or it is expired. The cache is
     *  decrypted transiently; the plaintext never lands in
     *  the store JSON. */
    fun cachedScopedToken(ctx: Context, scope: String): ScopedToken? {
        return try {
            val raw = NovaStore.settings().optString(SCOPED_TOKEN_KEY, "")
            if (raw.isEmpty()) return null
            val obj = JSONObject(raw)
            if (obj.optString("scope", "") != scope) return null
            val enc = obj.optString("token", "")
            if (enc.isEmpty()) return null
            val key = NovaKeyVault.getOrCreateKey(ctx)
            val token = NovaKeyVault.decrypt(key, enc)
            val expires = obj.optLong("expires_at", 0L)
            val scoped = ScopedToken(token, scope, expires)
            if (isExpired(scoped)) null else scoped
        } catch (e: Exception) {
            null
        }
    }

    /** A usable scoped token for [scope]: the cached one
     *  when it is fresh, otherwise a freshly minted one
     *  from the backend. Returns "" when no device token is
     *  paired or the backend will not mint one — the caller
     *  refuses cleanly instead of sending the admin token. */
    fun scopedToken(ctx: Context, backendUrl: String, scope: String = CALLS_READ_SCOPE): String {
        cachedScopedToken(ctx, scope)?.let { return it.token }
        val device = deviceToken(ctx)
        if (device.isEmpty() || backendUrl.isBlank()) return ""
        val minted = requestScopedToken(backendUrl, device, scope) ?: return ""
        try {
            val key = NovaKeyVault.getOrCreateKey(ctx)
            val enc = NovaKeyVault.encrypt(key, minted.token)
            val obj = JSONObject()
                .put("token", enc)
                .put("scope", minted.scope)
                .put("expires_at", minted.expiresAtMs)
            NovaStore.mutate {
                NovaStore.settings().put(SCOPED_TOKEN_KEY, obj.toString())
            }
            NovaStore.saveSoon()
        } catch (e: Exception) {
            return ""
        }
        return minted.token
    }

    /**
     * POST {backendUrl}/v1/session {scope} — mint a
     * short-lived scoped token with the device token.
     * Returns null on any failure. The deploy server's
     * /v1/session mints these (admin-minted, stored
     * server-side, expiry enforced); the APK never sees
     * the admin token in this exchange.
     */
    fun requestScopedToken(backendUrl: String, deviceToken: String, scope: String): ScopedToken? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(backendUrl.trimEnd('/') + "/v1/session")
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = NovaLiveStream.CONNECT_TIMEOUT_MS
            conn.readTimeout = NovaLiveStream.READ_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $deviceToken")
            val body = JSONObject().put("scope", scope)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode != 200) return null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val obj = JSONObject(text)
            val token = obj.optString("token", "").ifEmpty { obj.optString("session_token", "") }
            if (token.isEmpty()) return null
            var expires = obj.optLong("expires_at", 0L)
            if (expires in 1 until 1_000_000_000_000L) expires *= 1000L // seconds -> ms
            ScopedToken(token, obj.optString("scope", scope), expires)
        } catch (e: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }
}
