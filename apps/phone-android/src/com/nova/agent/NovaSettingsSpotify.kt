package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * NovaSettingsSpotify — vc118-B Track C3: the Spotify door.
 *
 * The AgentMail pattern (NovaSettingsEmail) carried onto the
 * connector platform (Track D §2 / Track E §3): a named door,
 * credentials in the vault as a versioned token record
 * (NovaConnectorDoor's codec), Connected claimed ONLY when
 * Spotify itself answers a live check and names the account.
 * The tool that works the account lives in NovaToolSpotify.
 *
 * THE ROAD (Track E §3.1): Authorization Code + PKCE, exactly
 * as Spotify documents it for mobile — the system browser
 * signs the user in on Spotify's own page, the code returns
 * through Nova's app link, NovaOAuth exchanges it with the
 * code verifier and NO client secret anywhere (there is none
 * in this design, and none is baked). The only build-time
 * fact is the app's public client_id
 * (NovaBakedClients.clientIdFor("spotify")) — an identifier,
 * not a credential. When the build carries no client_id, the
 * connect leg reads NOT_CONFIGURED plainly (page + card) and
 * no fake Connect is offered.
 *
 * THE GATES, named as theirs (Track E §3.2): Spotify lets a
 * limited number of named users connect to an app in
 * Development Mode — if Spotify refuses a user, that gate is
 * Spotify's, not Nova's, and the copy below says so without
 * apologising for it as Nova's limit. Playback CONTROL
 * additionally needs the user's own Premium and an active
 * device; the read + playlist + library surface does not.
 *
 * THE TRUTH RULE: a stored record is KEY_SAVED, never
 * CONNECTED, until [verify] runs GET /v1/me against Spotify
 * and the response names the account. [parseVerifyResponse]
 * is pure and Android-free so the fixture drives the truth
 * table on the host. Verify clears the flag on ANY failure.
 *
 * REFRESH: access tokens live an hour; the record's refresh
 * token mints a fresh one at the token endpoint with
 * grant_type=refresh_token + the client_id — the PKCE road
 * again, no secret. [buildRefreshBody] is the pure shape of
 * that request; [refreshRecord] is the lambda
 * NovaConnectorDoor.liveRecord drives.
 *
 * DISCONNECT: Spotify offers no public-client revocation
 * endpoint, so disconnect is LOCAL removal (vault record +
 * flags + journal) and the page says the honest remainder —
 * revoking at Spotify itself happens on Spotify's own Apps
 * page. Nothing here claims a revocation that did not happen.
 *
 * T1 dispatch contract: page(act, inner, refresh) — the
 * emailPage shape; the Connectors detail arm renders it
 * inline (PATCHES.md packet).
 */
object NovaSettingsSpotify {

    /** Vault slot for the Spotify token record. The
     *  coordinator adds "spotify" -> "spotifyKey" to
     *  NovaVault.KEY_SLOTS (+ the "spotifyKey" settings
     *  default) when landing the packet; every accessor here
     *  is fail-closed until it exists. */
    const val SLOT = "spotify"

    /** Settings key: true only after a live verification
     *  named the account. Never set by saving a record alone. */
    const val KEY_VERIFIED = "spotifyVerified"

    /** Settings key: the account identity the verification
     *  response itself named (display name, or the account
     *  id when no display name is carried; the product rides
     *  in parentheses when the response names it). */
    const val KEY_IDENTITY = "spotifyIdentity"

    const val AUTHORIZE_URL = "https://accounts.spotify.com/authorize"
    const val TOKEN_URL = "https://accounts.spotify.com/api/token"
    const val ME_URL = "https://api.spotify.com/v1/me"
    const val API_BASE = "https://api.spotify.com/v1"

    /** The full Track E §3.3 scope set, space-joined — the
     *  exact string the authorize request carries and the
     *  fixture set-pins (every Track E scope, no others). */
    const val SCOPES: String =
        "user-read-private user-read-email user-read-playback-state user-read-currently-playing " +
            "playlist-read-private playlist-read-collaborative user-library-read user-read-recently-played " +
            "user-top-read user-follow-read user-read-playback-position " +
            "playlist-modify-private playlist-modify-public user-library-modify user-follow-modify " +
            "ugc-image-upload user-modify-playback-state"

    /** The not-configured wording, verbatim — the page, the
     *  card state and the connect driver all read this one
     *  line when the build carries no Spotify client_id. */
    const val NOT_CONFIGURED_TEXT =
        "Spotify sign-in is not configured in this build — the app's client ID is added at build time."

    /** The disconnect remainder, verbatim: what local removal
     *  does and does not do, named plainly. */
    const val DISCONNECT_NOTE =
        "Removed from this phone; to revoke at Spotify itself, visit your Spotify account's Apps page."

    /** The OAuth spec the fixture reads. The client_id is
     *  read live from the baked-clients seam on every access,
     *  so a build (or a fixture override) is always answered
     *  with the truth of this build. */
    val OAUTH_SPEC: NovaOAuth.Spec
        get() = NovaOAuth.Spec(
            connectorId = SLOT,
            clientId = NovaBakedClients.clientIdFor(SLOT),
            authorizeUrl = AUTHORIZE_URL,
            tokenUrl = TOKEN_URL,
            scopes = SCOPES,
            redirectUri = "com.nova.agent:/oauth2redirect",
            extraAuthorizeParams = emptyMap(),
            pkce = true
        )

    /** The generic chat setup card's spec for this door
     *  (Track D §2.1: one generic card, per-connector step
     *  copy; the card reads state through these same seams). */
    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = SLOT,
        title = "Spotify",
        subtitle = "Your Spotify account — playback, playlists, library and search.",
        steps = listOf(
            "Sign in to Spotify in your browser",
            "Approve Nova",
            "Nova verifies the account live"
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { act, _ ->
            // The Cabinet build (confirmation fix): the
            // verify verdict reaches the card seam, which
            // speaks it once in the chat — this callback
            // stood EMPTY, so Spotify's card never landed
            // its end state either.
            connect(act) { ok, reason ->
                if (ok) NovaConnectorCard.markConnected(verifiedIdentity())
                else NovaConnectorCard.markFailed(reason)
            }
        }
    )

    // ---------- pure verification layer (Android-free, fixture-driven) ----------

    /** The outcome of one verification response. [identity]
     *  is set only when [ok] is true, and always comes FROM
     *  the response body. [reason] is the plain
     *  not-connected reason when [ok] is false. */
    data class VerifyResult(val ok: Boolean, val identity: String, val reason: String)

    /** Spotify's own plain failure message from a body, or "". */
    fun providerMessage(body: String): String = try {
        val root = JSONObject(body)
        val err = root.optJSONObject("error")
        when {
            err != null && err.optString("message", "").isNotEmpty() -> err.optString("message", "")
            root.optString("error_description", "").isNotEmpty() -> root.optString("error_description", "")
            root.optString("message", "").isNotEmpty() -> root.optString("message", "")
            else -> ""
        }
    } catch (e: Exception) {
        ""
    }

    /**
     * The verification truth table, pure: connected ONLY on
     * a 2xx whose body names an account — display_name when
     * the response carries one, else the account id; the
     * product (e.g. premium) rides in parentheses when
     * present. Everything else is not-connected with a plain
     * reason: the HTTP status, an unparseable body, or a 2xx
     * that names no account (a token Spotify accepts for
     * nothing is not a connection).
     */
    fun parseVerifyResponse(code: Int, body: String): VerifyResult {
        if (code !in 200..299) {
            val msg = providerMessage(body)
            val base = "Spotify answered HTTP $code — the sign-in was not accepted."
            return VerifyResult(false, "", if (msg.isEmpty()) base else "$base Spotify said: $msg")
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return VerifyResult(false, "", "Spotify answered, but the response could not be read — not connected.")
        }
        val name = root.optString("display_name", "").trim()
        val id = root.optString("id", "").trim()
        val named = if (name.isNotEmpty()) name else id
        if (named.isEmpty()) {
            return VerifyResult(false, "", "Spotify answered, but the response named no account — not connected.")
        }
        val product = root.optString("product", "").trim()
        val identity = if (product.isNotEmpty()) "$named ($product)" else named
        return VerifyResult(true, identity, "")
    }

    // ---------- pure connect / refresh seams (fixture-driven) ----------

    /** The connect plan for a build carrying [clientId]:
     *  "NOT_CONFIGURED" when the build has no client_id (the
     *  leg cannot launch and says so), "LAUNCH" otherwise.
     *  Pure — the fixture pins the not-configured leg over
     *  this seam and over the live override below. */
    fun connectPlan(clientId: String): String =
        if (clientId.isBlank()) "NOT_CONFIGURED" else "LAUNCH"

    /** The connect plan for THIS build, read live. */
    fun connectPlan(): String = connectPlan(NovaBakedClients.clientIdFor(SLOT))

    private fun formEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** The refresh request body, pure: grant_type=
     *  refresh_token + the record's refresh token + the
     *  app's public client_id. No client secret exists in
     *  this design — the PKCE road needs none, and the
     *  fixture string-pins its absence from the body. */
    fun buildRefreshBody(refreshToken: String, clientId: String): String =
        "grant_type=refresh_token" +
            "&refresh_token=" + formEncode(refreshToken) +
            "&client_id=" + formEncode(clientId)

    /**
     * The refresh lambda NovaConnectorDoor.liveRecord
     * drives: POST the pure body to the token endpoint (form
     * road, no secret), parse the answer through the
     * platform's token-response parser, and keep the old
     * refresh token when Spotify's answer carries no new
     * one (Spotify rotates only sometimes). Null on any
     * failure — liveRecord then reads the sign-in as
     * expired and the tool refuses with the reconnect path.
     */
    fun refreshRecord(old: TokenRecord): TokenRecord? {
        val clientId = NovaBakedClients.clientIdFor(SLOT)
        val rt = old.rt
        if (clientId.isBlank() || rt.isNullOrBlank()) return null
        val (code, body) = try {
            ConnectorHttp.request(
                "POST", TOKEN_URL, buildRefreshBody(rt, clientId), null,
                mapOf("Content-Type" to "application/x-www-form-urlencoded")
            )
        } catch (e: Exception) {
            return null
        }
        val parsed = when (val outcome = NovaConnectorDoor.parseTokenResponse(code, body, System.currentTimeMillis())) {
            is TokenOutcome.Ok -> outcome.record
            is TokenOutcome.Err -> return null
        }
        return if (parsed.rt.isNullOrBlank()) parsed.copy(rt = rt) else parsed
    }

    // ---------- live state ----------

    /** A credential is saved: the vault slot's plaintext
     *  DECODES as a token record (the platform rule for
     *  OAuth doors — an undecodable record is no credential,
     *  never a KEY_SAVED claim). */
    fun credentialSaved(): Boolean = try {
        NovaConnectorDoor.decodeRecord(NovaVault.plainKey(SLOT)) != null
    } catch (e: Exception) {
        false
    }

    /** The verified flag only [verify] sets. */
    fun verifiedFlag(): Boolean = try {
        NovaStore.isLoaded() && NovaStore.settings().optBoolean(KEY_VERIFIED, false)
    } catch (e: Exception) {
        false
    }

    /** The ONE door-state derivation, through the platform
     *  scaffold: fail-closed (a verified flag without a
     *  decodable record is NOT_CONNECTED, never CONNECTED). */
    fun doorState(): String = NovaConnectorDoor.doorState(credentialSaved(), verifiedFlag())

    /** Connected means: record saved AND a live verification
     *  has named the account (the flag only [verify] sets). */
    fun isConnected(): Boolean = doorState() == "CONNECTED"

    /** The verified account identity, as Spotify named it. */
    fun verifiedIdentity(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_IDENTITY, "") else ""
    } catch (e: Exception) {
        ""
    }

    /** The tile/page/card status line, computed live — the
     *  same wording every surface reads. The
     *  not-configured build states its fact here too. */
    fun statusText(): String = when {
        isConnected() -> {
            val id = verifiedIdentity()
            if (id.isNotEmpty()) "Connected — $id (verified with Spotify)"
            else "Connected — verified with Spotify"
        }
        credentialSaved() -> "Sign-in saved — not verified yet"
        !NovaBakedClients.hasClient(SLOT) -> "Not connected — $NOT_CONFIGURED_TEXT"
        else -> "Not connected"
    }

    // ---------- verification call ----------

    /**
     * Verify the saved record against Spotify and record the
     * outcome: the record is taken live through the platform
     * (an expired access token is refreshed first, through
     * [refreshRecord]), then GET /v1/me answers with the
     * fresh Bearer. On success the verified flag + the
     * response's own identity land in settings; on ANY
     * failure the flag is cleared (never a stale Connected).
     * [done] runs on the worker thread with the result — UI
     * callers marshal to the UI thread themselves.
     */
    fun verify(done: (VerifyResult) -> Unit) {
        Thread {
            val result = try {
                val rec = NovaConnectorDoor.liveRecord(SLOT) { old -> refreshRecord(old) }
                if (rec == null) {
                    VerifyResult(false, "", "No Spotify sign-in is saved on this phone.")
                } else {
                    val (code, body) = ConnectorHttp.get(ME_URL, rec.at)
                    parseVerifyResponse(code, body)
                }
            } catch (e: Exception) {
                VerifyResult(false, "", "Spotify could not be reached: ${e.message}")
            }
            try {
                val s = NovaStore.settings()
                if (result.ok) {
                    s.put(KEY_VERIFIED, true)
                    s.put(KEY_IDENTITY, result.identity)
                } else {
                    s.put(KEY_VERIFIED, false)
                    s.put(KEY_IDENTITY, "")
                }
                NovaStore.saveNow()
            } catch (e: Exception) {
                // A store failure must not fake the result the
                // caller shows — it reports what Spotify said.
            }
            NovaJournal.logAction(
                if (result.ok) "Spotify connected (verified — the service named the account)" else "Spotify verification failed: ${result.reason}",
                if (result.ok) "done" else "failed"
            )
            done(result)
        }.start()
    }

    /** [verify] for worker threads (the tool's 401 leg):
     *  blocks until the live check answers, with a bound so
     *  a dead network cannot park a turn forever. */
    fun verifyBlocking(): VerifyResult {
        val latch = CountDownLatch(1)
        val box = arrayOfNulls<VerifyResult>(1)
        verify { r ->
            box[0] = r
            latch.countDown()
        }
        val answered = try {
            latch.await(45, TimeUnit.SECONDS)
        } catch (e: Exception) {
            false
        }
        return if (answered && box[0] != null) box[0]!!
        else VerifyResult(false, "", "Spotify could not be reached in time.")
    }

    // ---------- the connect driver ----------

    /**
     * The ONE connect driver — the page and the card both
     * call this. A build with no client_id ends here with
     * the NOT_CONFIGURED wording and launches nothing (never
     * a fake Connect). Otherwise NovaOAuth runs the PKCE
     * flow in the system browser; on its success the door's
     * own [verify] is the only thing that may claim
     * Connected, and on its failure the plain reason is
     * surfaced. [done] receives (connected, line) — the line
     * is the wording the caller shows.
     */
    fun connect(act: NovaMainActivity, done: (Boolean, String) -> Unit) {
        if (connectPlan() == "NOT_CONFIGURED") {
            NovaJournal.logAction("Spotify connect attempted on a build with no client ID — not configured, nothing launched", "failed")
            done(false, NOT_CONFIGURED_TEXT)
            return
        }
        NovaOAuth.launch(act, OAUTH_SPEC) { ok, reason ->
            if (!ok) {
                done(false, reason)
            } else {
                verify { r ->
                    if (r.ok) done(true, "Connected — ${r.identity} (verified with Spotify)")
                    else done(false, r.reason)
                }
            }
        }
    }

    /**
     * Remove the sign-in from this phone: the vault record
     * and every verified trace of it. Spotify offers no
     * public-client revocation endpoint, so this is local
     * removal — [DISCONNECT_NOTE] is the honest remainder,
     * shown on the page and journalled here; no revocation
     * at Spotify is claimed.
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
        NovaJournal.logAction("Spotify disconnected — the saved sign-in was removed from this phone (no revocation at Spotify was claimed)", "done")
    }

    // ---------- the page (T1 dispatch: page(act, inner, refresh)) ----------

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "One door: Spotify. Connect it and Nova works your Spotify account in chat through her spotify tool — playback, playlists, your library, search and your listening history. Sign-in happens in your browser, on Spotify's own page; Nova never sees your Spotify password, and Connected is shown only after Spotify itself answers and names the account. Two gates are Spotify's, stated plainly: Spotify lets a limited number of named users connect to an app in Development Mode — if Spotify refuses you, that gate is Spotify's. And playback control needs your Premium and an active device (some Spotify app open somewhere); reading, playlists and your library work without Premium."
        )
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(), 13.5f, act.theme.text)
        inner.addView(status)

        if (isConnected()) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.mutedText(act, inner, "Re-verify against Spotify right now — if the sign-in has stopped working, this page will say not-connected and why.")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with Spotify…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, DISCONNECT_NOTE)
            NovaScreens.dangerButton(act, inner, "Disconnect Spotify (remove the saved sign-in)") {
                disconnect()
                NovaChat.surfaceNote("Spotify disconnected — $DISCONNECT_NOTE")
                refresh()
            }
            return
        }

        if (connectPlan() == "NOT_CONFIGURED") {
            // Never a fake Connect: the leg cannot launch on
            // this build, and the page says so in the same
            // words the card state and the driver use.
            NovaScreens.section(act, inner, "Connect")
            NovaScreens.mutedText(act, inner, NOT_CONFIGURED_TEXT)
            return
        }

        NovaScreens.section(act, inner, "Connect")
        NovaScreens.mutedText(act, inner, "Tap Connect and Spotify's own sign-in opens in your browser — approve there, and Nova verifies the account live when you come back. Setup can also be driven in chat, on the connect card; the state above is the one state the card, this page and the Connectors door all read.")
        NovaScreens.actionButton(act, inner, "Connect") {
            status.text = "Opening Spotify sign-in in your browser…"
            connect(act) { ok, line ->
                act.runOnUiThread {
                    status.text = if (ok) statusText() else "Not connected — $line"
                    refresh()
                }
            }
        }
        if (credentialSaved()) {
            NovaScreens.section(act, inner, "Saved sign-in")
            NovaScreens.mutedText(act, inner, "A sign-in is saved but Spotify has not verified it yet — verify it here, or connect again above to replace it.")
            NovaScreens.secondaryButton(act, inner, "Verify the saved sign-in") {
                status.text = "Checking with Spotify…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, DISCONNECT_NOTE)
            NovaScreens.dangerButton(act, inner, "Remove the saved sign-in") {
                disconnect()
                refresh()
            }
        }
    }
}
