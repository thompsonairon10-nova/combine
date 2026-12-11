package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * NovaSettingsDropbox — vc118-B Track C4: the Dropbox door.
 * Set up like the AgentMail door (NovaSettingsEmail): a named
 * door object owning the vault slot, the settings keys, the
 * one state seam, a pure verify parser, the live verify, the
 * connect driver and disconnect — with the truth bespoke to
 * Dropbox, per the platform ruling (scaffold the shape,
 * bespoke the truth).
 *
 * The road (Track E §4): authorization code + PKCE against
 * Dropbox's documented public-client flow — no client secret
 * exists anywhere in this file or in the flow. The baked
 * value is only the app key (a public identifier) via
 * NovaBakedClients; when no key is baked, the door reads
 * NOT_CONFIGURED plainly and offers no connect action it
 * cannot launch.
 *
 * LOAD-BEARING: [OAUTH_SPEC] always carries
 * token_access_type=offline in its extra authorize params.
 * Without it Dropbox issues NO refresh token and the
 * connection dies with the ~4-hour access token. The spec
 * val carries it and the fixture pins it.
 *
 * FULL DROPBOX, STATED PLAINLY: the app registration this
 * door connects through is a Full Dropbox app — connecting
 * gives Nova access to the user's WHOLE Dropbox, not one
 * folder. The page copy says so where the user connects,
 * never buried.
 *
 * Stored is not connected: the vault record (the platform
 * token record in NovaConnectorDoor's codec) is only a
 * credential until [verify] hears Dropbox itself name the
 * account — POST /2/users/get_current_account, whose
 * response's own name/email becomes the recorded identity.
 * A failed verify clears the verified flag, exactly as the
 * mail door's does.
 *
 * Binary content calls (download / thumbnail / upload) do
 * not fit ConnectorHttp's string-body shape, so this door
 * carries its own bytes helper, [httpContent], in the
 * tree's HttpURLConnection idiom — it returns the response
 * BYTES plus the Dropbox-API-Result header, and is the one
 * transport NovaToolDropbox's content operations ride.
 */
object NovaSettingsDropbox {

    /** Vault slot for the Dropbox token record. */
    const val SLOT = "dropbox"

    /** Settings key: true only after a live verification
     *  named the account. Never set by a saved record alone. */
    const val KEY_VERIFIED = "dropboxVerified"

    /** Settings key: the account identity the verification
     *  response itself named (display name, else email). */
    const val KEY_IDENTITY = "dropboxIdentity"

    const val AUTHORIZE_URL = "https://www.dropbox.com/oauth2/authorize"
    const val TOKEN_URL = "https://api.dropboxapi.com/oauth2/token"
    const val API_BASE = "https://api.dropboxapi.com/2"
    const val CONTENT_BASE = "https://content.dropboxapi.com/2"
    const val ACCOUNT_URL = "$API_BASE/users/get_current_account"

    /** The scope set requested at connect — the operations'
     *  needs and nothing wider (Track E §4.2/§4.4). */
    const val SCOPES =
        "account_info.read files.metadata.read files.content.read files.content.write sharing.read sharing.write file_requests.write"

    /**
     * The OAuth spec this door launches with. token_access_
     * type=offline is LOAD-BEARING (see the file header):
     * it is what makes Dropbox issue a refresh token at all.
     */
    val OAUTH_SPEC: NovaOAuth.Spec = NovaOAuth.Spec(
        connectorId = SLOT,
        clientId = try {
            NovaBakedClients.clientIdFor(SLOT)
        } catch (e: Exception) {
            ""
        },
        authorizeUrl = AUTHORIZE_URL,
        tokenUrl = TOKEN_URL,
        scopes = SCOPES,
        extraAuthorizeParams = mapOf("token_access_type" to "offline")
    )

    /** The generic setup card's spec for this door — the
     *  step copy names the Full-Dropbox truth on the card
     *  too, before the browser ever opens. */
    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = SLOT,
        title = "Dropbox",
        subtitle = "Connect your Dropbox so Nova can list, read, download, upload and organise your files.",
        steps = listOf(
            "Open Dropbox sign-in in your browser",
            "Sign in and allow Nova — this grants access to your whole Dropbox, not one folder",
            "Nova verifies the connection with Dropbox itself"
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { act, _ -> connect(act) }
    )

    // ---------- pure verification layer (Android-free, fixture-driven) ----------

    /** The outcome of one verification response. [identity]
     *  is set only when [ok] is true, and always comes FROM
     *  the response body. */
    data class VerifyResult(val ok: Boolean, val identity: String, val reason: String)

    /**
     * The verification truth table, pure: connected ONLY on
     * a 2xx whose body names the account — name.display_name
     * first, the account email as the fallback identity.
     * Everything else is not-connected with a plain reason.
     */
    fun parseVerifyResponse(code: Int, body: String): VerifyResult {
        if (code !in 200..299) {
            return VerifyResult(false, "", "Dropbox answered HTTP $code — the sign-in was not accepted.")
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return VerifyResult(false, "", "Dropbox answered, but the account response could not be read — not connected.")
        }
        val display = root.optJSONObject("name")?.optString("display_name", "") ?: ""
        if (display.isNotEmpty()) return VerifyResult(true, display, "")
        val email = root.optString("email", "")
        if (email.isNotEmpty()) return VerifyResult(true, email, "")
        return VerifyResult(false, "", "Dropbox answered, but the response named no account — not connected.")
    }

    /** The refresh form body, pure: grant_type=refresh_token
     *  + the record's refresh token + the public client id.
     *  NO secret rides it — the token this door holds was
     *  PKCE-originated, and Dropbox's refresh for such
     *  tokens takes no secret. The fixture pins the shape. */
    fun buildRefreshForm(refreshToken: String, clientId: String): String {
        fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
        return "grant_type=refresh_token&refresh_token=" + enc(refreshToken) + "&client_id=" + enc(clientId)
    }

    // ---------- live state ----------

    /** A credential is saved when the vault slot's string
     *  DECODES as a platform token record — an undecodable
     *  value is no credential (the platform codec rule). */
    fun credentialSaved(): Boolean = try {
        NovaConnectorDoor.decodeRecord(NovaVault.plainKey(SLOT)) != null
    } catch (e: Exception) {
        false
    }

    /** Connected means: a decodable record saved AND a live
     *  verification has named the account (the flag only
     *  [verify] / [reverifyBlocking] set). */
    fun isConnected(): Boolean = try {
        credentialSaved() && NovaStore.isLoaded() && NovaStore.settings().optBoolean(KEY_VERIFIED, false)
    } catch (e: Exception) {
        false
    }

    /** The one door-state seam — the platform derivation over
     *  this door's two facts, read by the tile, the page, the
     *  card and the tool alike. */
    fun doorState(): String = NovaConnectorDoor.doorState(credentialSaved(), isConnected())

    /** True when this build carries a Dropbox app key and
     *  the OAuth road can actually launch. */
    fun hasClient(): Boolean = try {
        NovaBakedClients.hasClient(SLOT)
    } catch (e: Exception) {
        false
    }

    /** The verified account identity, as Dropbox named it. */
    fun identity(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_IDENTITY, "") else ""
    } catch (e: Exception) {
        ""
    }

    /** The tile/page status line, computed live. NOT_
     *  CONFIGURED is a plain state of its own: no baked app
     *  key means no road, and the door says so instead of
     *  offering a Connect it cannot launch. */
    fun statusText(): String = when {
        isConnected() -> {
            val id = identity()
            if (id.isNotEmpty()) "Connected — $id (verified with Dropbox)" else "Connected — verified with Dropbox"
        }
        !hasClient() -> "Not configured in this build — no Dropbox app key is baked in, so there is no sign-in road to offer"
        credentialSaved() -> "Sign-in saved — not verified yet"
        else -> "Not connected"
    }

    // ---------- token access (refresh rides the scaffold) ----------

    /**
     * The refresh lambda the scaffold's liveRecord drives:
     * POST the refresh form to the token URL (no secret —
     * PKCE-originated), parse the answer through the
     * platform token parser, and keep the old refresh token
     * when the answer rotates in none (Dropbox does not
     * rotate on every refresh). Null on any failure — the
     * scaffold then clears verified and the door reports
     * the reconnect path.
     */
    fun refreshRecord(record: TokenRecord): TokenRecord? {
        val rt = record.rt
        if (rt.isNullOrEmpty()) return null
        val clientId = try {
            NovaBakedClients.clientIdFor(SLOT)
        } catch (e: Exception) {
            ""
        }
        if (clientId.isEmpty()) return null
        val (code, body) = try {
            ConnectorHttp.request(
                "POST", TOKEN_URL, buildRefreshForm(rt, clientId), null,
                mapOf("Content-Type" to "application/x-www-form-urlencoded")
            )
        } catch (e: Exception) {
            return null
        }
        val parsed = when (val outcome = NovaConnectorDoor.parseTokenResponse(code, body, System.currentTimeMillis())) {
            is TokenOutcome.Ok -> outcome.record
            is TokenOutcome.Err -> return null
        }
        return if (parsed.rt.isNullOrEmpty()) parsed.copy(rt = rt) else parsed
    }

    /** A live (refreshed when due) token record, or null
     *  when no usable credential exists. */
    fun liveRecord(): TokenRecord? = try {
        NovaConnectorDoor.liveRecord(SLOT) { rec -> refreshRecord(rec) }
    } catch (e: Exception) {
        null
    }

    /** The current access token for a tool call, or "" —
     *  refreshed through the scaffold when it is due. */
    fun accessToken(): String = liveRecord()?.at ?: ""

    // ---------- verification call ----------

    /**
     * Verify the saved credential against Dropbox, blocking:
     * POST get_current_account with the live token (Dropbox
     * RPC wants a body — the literal "null"). On success the
     * verified flag + the response's own identity land in
     * settings; on ANY failure the flag is cleared (never a
     * stale Connected). Also the tool layer's 401 re-verify:
     * it calls this once and reports what it answers.
     */
    fun reverifyBlocking(): VerifyResult {
        val token = accessToken()
        val result = if (token.isEmpty()) {
            VerifyResult(false, "", "No Dropbox sign-in is saved on this phone.")
        } else {
            try {
                val (code, body) = ConnectorHttp.postJson(
                    ACCOUNT_URL, "null", token
                )
                parseVerifyResponse(code, body)
            } catch (e: Exception) {
                VerifyResult(false, "", "Dropbox could not be reached: ${e.message}")
            }
        }
        try {
            val s = NovaStore.settings()
            if (result.ok) {
                s.put(KEY_VERIFIED, true)
                s.put(KEY_IDENTITY, result.identity)
            } else {
                s.put(KEY_VERIFIED, false)
            }
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A store failure must not fake the result the
            // caller shows — it reports what Dropbox said.
        }
        NovaJournal.logAction(
            if (result.ok) "Dropbox connected (verified — Dropbox named the account)" else "Dropbox verification failed: ${result.reason}",
            if (result.ok) "done" else "failed"
        )
        return result
    }

    /** Verify on a worker thread; [done] runs there with the
     *  truth — UI callers marshal to the UI thread. */
    fun verify(done: (VerifyResult) -> Unit) {
        Thread { done(reverifyBlocking()) }.start()
    }

    // ---------- connect / disconnect ----------

    /**
     * The one connect driver: launch the platform OAuth flow
     * (browser sign-in, PKCE, offline access per [OAUTH_SPEC];
     * the scaffold exchanges and stores the token record),
     * then verify — the connection is claimed only when
     * Dropbox itself names the account.
     */
    fun connect(act: NovaMainActivity) {
        if (!hasClient()) return
        // The Cabinet build (confirmation fix): this driver
        // serves the card AND the page, so the verdict posts
        // through NovaConfirm directly (once per attempt) —
        // before this build the verify result was dropped
        // here entirely and a failed sign-in reached only
        // the journal.
        val attempt = System.currentTimeMillis()
        NovaOAuth.launch(act, OAUTH_SPEC) { ok, _ ->
            if (ok) {
                verify { r ->
                    NovaConfirm.postConnect(
                        "connect:dropbox:$attempt", "Dropbox",
                        identity(), r.ok, r.reason
                    )
                }
            } else {
                NovaJournal.logAction("Dropbox sign-in did not complete — nothing was connected", "failed")
                NovaConfirm.postConnect(
                    "connect:dropbox:$attempt", "Dropbox", "",
                    ok = false,
                    reason = "Dropbox sign-in did not complete — nothing was connected."
                )
            }
        }
    }

    /**
     * Disconnect: the local removal + the honest remainder.
     * Dropbox offers this door no in-flow revocation call it
     * performs here, so the copy names the truth — the grant
     * itself stays live at Dropbox until the user revokes it
     * at dropbox.com/account/security.
     */
    fun disconnect() {
        NovaVault.removeKey(SLOT)
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_IDENTITY, "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        NovaJournal.logAction(
            "Dropbox disconnected — the saved sign-in was removed from this phone; the grant at Dropbox itself stays live until revoked at dropbox.com/account/security",
            "done"
        )
    }

    // ---------- binary content transport (door-side, bytes) ----------

    /** One content-host answer: the HTTP [code], the raw
     *  response [bytes] (the file/thumbnail payload on 2xx),
     *  the Dropbox-API-Result header (the call's metadata
     *  JSON), and the error body as text when not 2xx. */
    data class ContentResponse(val code: Int, val bytes: ByteArray, val apiResult: String, val errorText: String)

    /**
     * One Dropbox content-host call, bytes in and bytes out,
     * in the tree's HttpURLConnection idiom: POST to the
     * content host with the Bearer token, the Dropbox-API-Arg
     * header (already ASCII-escaped by the caller's builder)
     * and an application/octet-stream body ([body] null for
     * download-shaped calls, which carry no request body).
     * ConnectorHttp's calls return the body as a String,
     * which cannot carry a binary download honestly — this
     * helper exists for exactly that gap. Worker thread only.
     */
    fun httpContent(url: String, apiArg: String, token: String, body: ByteArray?): ContentResponse {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 60_000
        conn.readTimeout = 120_000
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Dropbox-API-Arg", apiArg)
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        val apiResult = conn.getHeaderField("Dropbox-API-Result") ?: ""
        return if (code in 200..299) {
            val bytes = conn.inputStream.use { inp ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            ContentResponse(code, bytes, apiResult, "")
        } else {
            val text = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            ContentResponse(code, ByteArray(0), apiResult, text)
        }
    }

    // ---------- the page (T1 dispatch shape, as emailPage) ----------

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "One door: Dropbox. Connecting gives Nova access to your WHOLE Dropbox — every file and folder in the account, not one app folder — so she can list, read, download, upload and organise your files in chat through her dropbox tool. Sign-in happens in your browser on Dropbox's own page; Nova never sees your Dropbox password. The tokens stay encrypted in her vault on this phone, and Connected is shown only after Dropbox itself answers and names the account."
        )
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(), 13.5f, act.theme.text)
        inner.addView(status)

        if (isConnected()) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.mutedText(act, inner, "Re-verify against Dropbox right now — if the sign-in has stopped working, this page will say not-connected and why.")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with Dropbox…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, "Disconnect removes the saved sign-in from this phone. The grant at Dropbox itself stays live until you revoke it at dropbox.com/account/security.")
            NovaScreens.dangerButton(act, inner, "Disconnect Dropbox (remove the saved sign-in)") {
                disconnect()
                NovaChat.surfaceNote("Dropbox disconnected — the saved sign-in was removed from this phone. To revoke the grant at Dropbox itself, visit dropbox.com/account/security.")
                refresh()
            }
            return
        }

        if (!hasClient()) {
            NovaScreens.section(act, inner, "Connect")
            NovaScreens.mutedText(act, inner, "This build carries no Dropbox app key, so there is no sign-in road to offer — the door reads not configured, plainly, rather than offering a Connect that cannot launch.")
            return
        }

        NovaScreens.section(act, inner, "Connect")
        NovaScreens.mutedText(act, inner, "Tap Connect and sign in on Dropbox's own page in your browser. Connecting grants Nova access to your whole Dropbox, not one folder. Setup can also be driven from chat, on the Dropbox connect card — the state above is the one state the card, this page and the Connectors door all read.")
        NovaScreens.actionButton(act, inner, "Connect Dropbox") {
            connect(act)
        }
        if (credentialSaved()) {
            NovaScreens.section(act, inner, "Saved sign-in")
            NovaScreens.mutedText(act, inner, "A sign-in is saved but Dropbox has not verified it yet — verify it here, or connect again above to replace it.")
            NovaScreens.secondaryButton(act, inner, "Verify the saved sign-in") {
                status.text = "Checking with Dropbox…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.dangerButton(act, inner, "Remove the saved sign-in") {
                disconnect()
                refresh()
            }
        }
    }
}
