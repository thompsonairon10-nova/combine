package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject

/**
 * NovaSettingsX — vc206 (Section C): the X door,
 * in the connect-door pattern over the shared platform
 * (NovaConnectorDoor) and the vc206 OAuth door engine
 * (NovaOAuthDoorEngine). HER door to HIS X account through X's own API (OAuth 2.0 with PKCE — the public-client road, no secret).
 *
 * The verify truth: GET api.twitter.com/2/users/me with the live record's Bearer. Connected ONLY on a 2xx
 * whose body names the account; the identity shown
 * everywhere is the one the response itself named.
 * [NovaOAuthDoorEngine.verify] writes the verified flag +
 * identity on success and CLEARS the flag on ANY failure —
 * a dead credential never keeps a stale Connected face.
 * Saving a credential connects nothing.
 */
object NovaSettingsX {

    const val SLOT = "x"
    const val KEY_VERIFIED = "xVerified"
    const val KEY_IDENTITY = "xIdentity"

    const val AUTHORIZE_URL = "https://twitter.com/i/oauth2/authorize"
    const val TOKEN_URL = "https://api.twitter.com/2/oauth2/token"
    const val VERIFY_URL = "https://api.twitter.com/2/users/me"
    const val SCOPES = "tweet.read tweet.write users.read like.write follows.write offline.access"

    const val NOT_CONFIGURED_TEXT =
        "X sign-in is not configured in this build — the app's X client ID is added at build time."

    const val DISCONNECT_NOTE =
        "Removed from this phone; to revoke at X itself, visit your X settings' connected-apps page."

    val SPEC: NovaOAuthDoorEngine.DoorSpec = NovaOAuthDoorEngine.DoorSpec(
        slot = SLOT,
        name = "X",
        oauthSpec = {
            NovaOAuth.Spec(
                connectorId = SLOT,
                clientId = NovaBakedClients.clientIdFor(SLOT),
                authorizeUrl = AUTHORIZE_URL,
                tokenUrl = TOKEN_URL,
                scopes = SCOPES,
                extraAuthorizeParams = emptyMap(),
                pkce = true
            )
        },
        hasClient = { NovaBakedClients.hasClient(SLOT) },
        verifyUrl = VERIFY_URL,
        parseVerify = { code, body -> parseVerifyResponse(code, body) },
        notConfiguredText = NOT_CONFIGURED_TEXT,
        disconnectNote = DISCONNECT_NOTE,
        intro = "One door: X — HIS X account, through X's own API. Connect it and Nova reads his timeline and posts, searches, posts, replies and likes in chat through her x tool. Sign-in happens in his browser, on X's own page; Nova never sees his X password, and Connected is shown only after X itself answers and names the account. X's own gates stand: some reads are limited by the API plan the account's app carries, and X says so when it refuses.",
        cardSubtitle = "His X — timeline, posts, search, replies and likes",
        cardSteps = listOf(
            "Sign in to X in your browser",
            "Approve Nova",
            "Nova verifies the account live"
        )
    )

    // ---------- the pure verify parser (fixture-driven) ----------

    fun parseVerifyResponse(code: Int, body: String): NovaOAuthDoorEngine.VerifyResult {
        if (code !in 200..299) {
            val msg = NovaOAuthDoorEngine.providerMessage(body)
            val base = "X answered HTTP $code — the sign-in was not accepted."
            return NovaOAuthDoorEngine.VerifyResult(false, "", if (msg.isEmpty()) base else "$base X said: $msg")
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return NovaOAuthDoorEngine.VerifyResult(false, "", "X answered, but the response could not be read — not connected.")
        }
        val data = root.optJSONObject("data")
        val uname = data?.optString("username", "")?.trim() ?: ""
        val dname = data?.optString("name", "")?.trim() ?: ""
        if (uname.isEmpty() && dname.isEmpty()) {
            return NovaOAuthDoorEngine.VerifyResult(false, "", "X answered, but the response named no account — not connected.")
        }
        val named = if (uname.isNotEmpty()) "@$uname" else dname
        return NovaOAuthDoorEngine.VerifyResult(true, named, "")
    }

    // ---------- the one state seam (the engine's) ----------

    fun doorState(): String = NovaOAuthDoorEngine.doorState(SPEC)
    fun statusText(): String = NovaOAuthDoorEngine.statusText(SPEC)
    fun isConnected(): Boolean = NovaOAuthDoorEngine.isConnected(SPEC)
    fun verifiedIdentity(): String = NovaOAuthDoorEngine.verifiedIdentity(SPEC)
    fun disconnect() = NovaOAuthDoorEngine.disconnect(SPEC)

    val CARD_SPEC: CardSpec
        get() = NovaOAuthDoorEngine.cardSpec(SPEC)

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) =
        NovaOAuthDoorEngine.page(SPEC, act, inner, refresh)
}
