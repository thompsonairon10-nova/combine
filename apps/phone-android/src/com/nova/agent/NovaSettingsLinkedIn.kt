package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject

/**
 * NovaSettingsLinkedIn — vc206 (Section C): the LinkedIn
 * door, in the connect-door pattern over the shared platform.
 *
 * LinkedIn's developer road is a CONFIDENTIAL-client OAuth
 * road: the token exchange requires the client_secret of
 * an app registration, and no public identifier can be
 * baked for it (a secret is not an identifier, and none
 * was supplied to the build). The honest road the service
 * itself offers is therefore the one this door takes: HE
 * creates an app in LinkedIn's developer console (his
 * account), pastes its client ID + client secret on this
 * door's card — both stored only in her vault, as one app
 * record — and the sign-in then runs LinkedIn's own OAuth
 * flow in his browser, the exchange carrying the secret
 * from the vault at exchange time through NovaOAuth's
 * extraTokenParams hook (never baked, never in the tree,
 * never in a log). The redirect URI the app registration
 * must carry is the app's own: com.nova.agent:/oauth2redirect
 * — the page says so, plainly, where he pastes.
 *
 * The verify truth: GET api.linkedin.com/v2/userinfo with
 * the live record's Bearer. Connected ONLY on a 2xx whose
 * body names the account (the OIDC name / email).
 */
object NovaSettingsLinkedIn {

    const val SLOT = "linkedin"
    const val APP_SLOT = "linkedinapp"
    const val KEY_VERIFIED = "linkedinVerified"
    const val KEY_IDENTITY = "linkedinIdentity"

    const val AUTHORIZE_URL = "https://www.linkedin.com/oauth/v2/authorization"
    const val TOKEN_URL = "https://www.linkedin.com/oauth/v2/accessToken"
    const val VERIFY_URL = "https://api.linkedin.com/v2/userinfo"
    const val SCOPES = "openid profile email w_member_social"
    const val REDIRECT_URI = "com.nova.agent:/oauth2redirect"

    const val NOT_CONFIGURED_TEXT =
        "LinkedIn sign-in needs your own LinkedIn app first: LinkedIn's road asks for an app registration's client ID and secret, and no secret can be built into the app. Create the app at linkedin.com/developers (sign-in with LinkedIn + Share on LinkedIn products), add the redirect URI com.nova.agent:/oauth2redirect to it, and paste its client ID and secret on the card above — they are kept only in Nova's vault on this phone."

    const val DISCONNECT_NOTE =
        "Removed from this phone; to revoke at LinkedIn itself, visit your LinkedIn settings' permitted-services page."

    // ---------- the app record (his registration, vault-held) ----------

    /** The pasted app registration, or null. Pure parse. */
    fun parseAppRecord(raw: String): Pair<String, String>? {
        if (raw.isEmpty()) return null
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return null
        }
        val id = o.optString("id", "").trim()
        val appKey = o.optString("secret", "").trim()
        return if (id.isNotEmpty() && appKey.isNotEmpty()) id to appKey else null
    }

    fun appRecord(): Pair<String, String>? = try {
        parseAppRecord(NovaVault.plainKey(APP_SLOT))
    } catch (e: Exception) {
        null
    }

    fun saveAppRecord(id: String, appKey: String): Boolean {
        val clean = JSONObject()
            .put("id", id.trim())
            .put("secret", appKey.trim())
            .toString()
        return try {
            NovaVault.storeKey(APP_SLOT, clean)
        } catch (e: Exception) {
            false
        }
    }

    fun hasApp(): Boolean = appRecord() != null

    // ---------- the door spec (the engine's shape) ----------

    val SPEC: NovaOAuthDoorEngine.DoorSpec = NovaOAuthDoorEngine.DoorSpec(
        slot = SLOT,
        name = "LinkedIn",
        oauthSpec = {
            NovaOAuth.Spec(
                connectorId = SLOT,
                clientId = appRecord()?.first ?: "",
                authorizeUrl = AUTHORIZE_URL,
                tokenUrl = TOKEN_URL,
                scopes = SCOPES,
                redirectUri = REDIRECT_URI,
                pkce = false,
                extraTokenParams = {
                    val appKey = appRecord()?.second ?: ""
                    if (appKey.isNotEmpty()) mapOf("client_secret" to appKey) else emptyMap()
                }
            )
        },
        hasClient = { hasApp() },
        verifyUrl = VERIFY_URL,
        parseVerify = { code, body -> parseVerifyResponse(code, body) },
        notConfiguredText = NOT_CONFIGURED_TEXT,
        disconnectNote = DISCONNECT_NOTE,
        intro = "One door: LinkedIn — HIS LinkedIn account, through LinkedIn's own API. Connect it and Nova reads his profile and posts to his feed in chat through her linkedin tool. LinkedIn's road needs his own app registration (the card above): its ID and secret stay in Nova's vault on this phone, the sign-in itself happens in his browser on LinkedIn's own page, and Connected is shown only after LinkedIn itself answers and names the account.",
        cardSubtitle = "His LinkedIn — profile and posting to his feed",
        cardSteps = listOf(
            "Create a LinkedIn app and paste its ID + secret",
            "Sign in to LinkedIn in your browser and approve",
            "Nova verifies the account live"
        ),
        refreshExtra = {
            val appKey = appRecord()?.second ?: ""
            if (appKey.isNotEmpty()) mapOf("client_secret" to appKey) else emptyMap()
        }
    )

    // ---------- the pure verify parser (fixture-driven) ----------

    fun parseVerifyResponse(code: Int, body: String): NovaOAuthDoorEngine.VerifyResult {
        if (code !in 200..299) {
            val msg = NovaOAuthDoorEngine.providerMessage(body)
            val base = "LinkedIn answered HTTP $code — the sign-in was not accepted."
            return NovaOAuthDoorEngine.VerifyResult(false, "", if (msg.isEmpty()) base else "$base LinkedIn said: $msg")
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return NovaOAuthDoorEngine.VerifyResult(false, "", "LinkedIn answered, but the response could not be read — not connected.")
        }
        val name = root.optString("name", "").trim()
        val email = root.optString("email", "").trim()
        val named = if (name.isNotEmpty()) name else email
        if (named.isEmpty()) {
            return NovaOAuthDoorEngine.VerifyResult(false, "", "LinkedIn answered, but the response named no account — not connected.")
        }
        return NovaOAuthDoorEngine.VerifyResult(true, named, "")
    }

    // ---------- the one state seam (the engine's) ----------

    fun doorState(): String = NovaOAuthDoorEngine.doorState(SPEC)
    fun statusText(): String = NovaOAuthDoorEngine.statusText(SPEC)
    fun isConnected(): Boolean = NovaOAuthDoorEngine.isConnected(SPEC)
    fun verifiedIdentity(): String = NovaOAuthDoorEngine.verifiedIdentity(SPEC)

    /** Disconnect removes BOTH records: the sign-in and the
     *  app registration — his secret leaves the phone with
     *  the connection it served. */
    fun disconnect() {
        NovaOAuthDoorEngine.disconnect(SPEC)
        try {
            NovaVault.removeKey(APP_SLOT)
        } catch (e: Exception) {
        }
        NovaJournal.logAction("LinkedIn app registration removed from this phone with the disconnect", "done")
    }

    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = SLOT,
        title = "LinkedIn",
        subtitle = "His LinkedIn — profile and posting to his feed",
        steps = listOf(
            "Create a LinkedIn app and paste its ID + secret",
            "Sign in to LinkedIn in your browser and approve",
            "Nova verifies the account live"
        ),
        fields = listOf(
            FieldSpec("client_id", "LinkedIn app client ID", password = false,
                hint = "From your app at linkedin.com/developers. Add the redirect URI com.nova.agent:/oauth2redirect to the app first."),
            FieldSpec("client_secret", "LinkedIn app client secret", password = true,
                hint = "Kept only in Nova's vault on this phone; LinkedIn's exchange requires it. It is never built into the app and never leaves the phone except to LinkedIn's own token endpoint.")
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { act, fields ->
            val id = fields["client_id"]?.trim() ?: ""
            val appKey = fields["client_secret"]?.trim() ?: ""
            if (id.isNotEmpty() && appKey.isNotEmpty()) saveAppRecord(id, appKey)
            NovaOAuthDoorEngine.connect(SPEC, act) { ok, reason ->
                if (ok) NovaConnectorCard.markConnected(verifiedIdentity())
                else NovaConnectorCard.markFailed(reason)
            }
        }
    )

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        // The app-registration card stands first: without it
        // the door cannot launch, and the engine page below
        // says exactly that in the same words.
        NovaScreens.section(act, inner, "Your LinkedIn app")
        val appCard = NovaScreens.v14Card(act, inner)
        val app = appRecord()
        NovaScreens.bodyText(
            act, appCard,
            if (app != null) "App saved — client ID ${app.first.take(6)}… (the secret is in the vault; it is never shown)"
            else "No app saved yet — LinkedIn's road needs one (see the Connect section below for where it comes from)"
        )
        val idInput = NovaScreens.styledInput(act)
        idInput.hint = "Client ID"
        appCard.addView(idInput)
        val secretInput = NovaScreens.styledInput(act)
        secretInput.hint = "Client secret"
        secretInput.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        appCard.addView(secretInput)
        NovaScreens.actionButton(act, appCard, "Save app registration") {
            val id = idInput.text.toString().trim()
            val appKey = secretInput.text.toString().trim()
            if (id.isEmpty() || appKey.isEmpty()) {
                NovaChat.surfaceNote("LinkedIn app not saved: both the client ID and the client secret are needed.")
            } else if (saveAppRecord(id, appKey)) {
                NovaChat.surfaceNote("LinkedIn app saved — now tap Connect below and approve in your browser.")
                refresh()
            } else {
                NovaChat.surfaceNote("LinkedIn app could not be saved to the vault — nothing was stored.")
            }
        }
        if (app != null) {
            NovaScreens.dangerButton(act, appCard, "Remove app registration") {
                try {
                    NovaVault.removeKey(APP_SLOT)
                } catch (e: Exception) {
                }
                NovaChat.surfaceNote("LinkedIn app registration removed from this phone.")
                refresh()
            }
        }
        NovaOAuthDoorEngine.page(SPEC, act, inner, refresh)
    }
}
