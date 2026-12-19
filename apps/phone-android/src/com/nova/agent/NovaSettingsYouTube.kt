package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject

/**
 * NovaSettingsYouTube — vc206 (Section C): the YouTube door,
 * in the connect-door pattern over the shared platform
 * (NovaConnectorDoor) and the vc206 OAuth door engine
 * (NovaOAuthDoorEngine). HER door to HIS YouTube account through Google's own API — no connection to any workshop or PC-side agent stands in this road.
 *
 * The verify truth: GET youtube/v3/channels?mine=true with the live record's Bearer. Connected ONLY on a 2xx
 * whose body names the account; the identity shown
 * everywhere is the one the response itself named.
 * [NovaOAuthDoorEngine.verify] writes the verified flag +
 * identity on success and CLEARS the flag on ANY failure —
 * a dead credential never keeps a stale Connected face.
 * Saving a credential connects nothing.
 */
object NovaSettingsYouTube {

    const val SLOT = "youtube"
    const val KEY_VERIFIED = "youtubeVerified"
    const val KEY_IDENTITY = "youtubeIdentity"

    const val AUTHORIZE_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    const val VERIFY_URL = "https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true"
    const val SCOPES = "openid email https://www.googleapis.com/auth/youtube"

    const val NOT_CONFIGURED_TEXT =
        "YouTube sign-in is not configured in this build — the app's Google client ID is added at build time."

    const val DISCONNECT_NOTE =
        "Removed from this phone; to revoke at Google itself, visit your Google Account's third-party access page."

    val SPEC: NovaOAuthDoorEngine.DoorSpec = NovaOAuthDoorEngine.DoorSpec(
        slot = SLOT,
        name = "YouTube",
        oauthSpec = {
            NovaOAuth.Spec(
                connectorId = SLOT,
                clientId = NovaBakedClients.clientIdFor(SLOT),
                authorizeUrl = AUTHORIZE_URL,
                tokenUrl = TOKEN_URL,
                scopes = SCOPES,
                extraAuthorizeParams = mapOf("access_type" to "offline", "prompt" to "consent"),
                pkce = true
            )
        },
        hasClient = { NovaBakedClients.hasClient(SLOT) },
        verifyUrl = VERIFY_URL,
        parseVerify = { code, body -> parseVerifyResponse(code, body) },
        notConfiguredText = NOT_CONFIGURED_TEXT,
        disconnectNote = DISCONNECT_NOTE,
        intro = "One door: YouTube — HIS channel and account, through Google's own API. Connect it and Nova reads his channel and videos, searches YouTube, reads and posts comments and rates videos in chat through her youtube tool. Sign-in happens in his browser, on Google's own page; Nova never sees his Google password, and Connected is shown only after YouTube itself answers and names the channel. This is her door to his Google account — nothing here connects Nova to any workshop or PC.",
        cardSubtitle = "His YouTube — channel, videos, search, comments and ratings",
        cardSteps = listOf(
            "Sign in to YouTube in your browser",
            "Approve Nova",
            "Nova verifies the account live"
        )
    )

    // ---------- the pure verify parser (fixture-driven) ----------

    fun parseVerifyResponse(code: Int, body: String): NovaOAuthDoorEngine.VerifyResult {
        if (code !in 200..299) {
            val msg = NovaOAuthDoorEngine.providerMessage(body)
            val base = "YouTube answered HTTP $code — the sign-in was not accepted."
            return NovaOAuthDoorEngine.VerifyResult(false, "", if (msg.isEmpty()) base else "$base YouTube said: $msg")
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return NovaOAuthDoorEngine.VerifyResult(false, "", "YouTube answered, but the response could not be read — not connected.")
        }
        val items = root.optJSONArray("items")
        val first = if (items != null && items.length() > 0) items.optJSONObject(0) else null
        val title = first?.optJSONObject("snippet")?.optString("title", "")?.trim() ?: ""
        if (title.isEmpty()) {
            return NovaOAuthDoorEngine.VerifyResult(false, "", "YouTube answered, but the response named no channel — not connected.")
        }
        return NovaOAuthDoorEngine.VerifyResult(true, title, "")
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
