package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject
import java.net.URLEncoder

/**
 * NovaSettingsGithub — vc118-B Track C1: the GitHub door.
 *
 * The AgentMail pattern (NovaSettingsEmail), over the shared
 * connector platform (NovaConnectorDoor): a named door, setup
 * in chat on the generic connector card, the credential in
 * her vault as ONE versioned token record, and Connected
 * claimed only when GitHub itself answers a live check.
 *
 * Two connect roads (Track E §1.2):
 *  (a) DEVICE FLOW — the primary road, and the only one-tap
 *      road: POST https://github.com/login/device/code with
 *      the registered app's public client_id (build-injected
 *      via NovaBakedClients; an identifier, not a secret —
 *      the device flow needs NO client secret, at connect or
 *      at refresh). She shows the user code, polls the token
 *      endpoint at GitHub's own interval until the user
 *      approves, the code expires (900 s), or GitHub refuses.
 *      This road exists only when this build carries the
 *      registered app id; absent is NOT_CONFIGURED, stated
 *      plainly on the page and the card — never a broken
 *      button, never a fake flow.
 *  (b) PAT PASTE — the fallback, always available: the user
 *      creates a personal access token in their own GitHub
 *      settings and pastes it on the card. The full-power
 *      road is a CLASSIC token with its scopes on — that is
 *      the token that carries the account's full reach
 *      (merge, repositories, releases, settings); a
 *      fine-grained token also connects, and reaches exactly
 *      what it was scoped to. The card says this in plain
 *      words and does not steer to fine-grained as the only
 *      road. The token is stored as the minimal token record
 *      ({"v":1,"at":…}) through the platform codec and
 *      verified live, exactly like the AgentMail key road.
 *      [connectWithPat] is the one driver, mirroring
 *      connectWithKey.
 *
 * The verify truth: GET https://api.github.com/user with the
 * live record's Bearer. Connected ONLY on a 2xx whose body
 * names "login"; the identity shown everywhere is that
 * login, from the response. [verify] writes the verified
 * flag + identity on success and CLEARS the flag on ANY
 * failure (the AgentMail rule) — a dead credential never
 * keeps a stale Connected face. Saving a credential connects
 * nothing.
 *
 * Disconnect removes the credential from this phone only.
 * There is NO service-side revoke call: deleting an app
 * token at GitHub needs the app secret, which this design
 * never holds. The page says the honest remainder.
 *
 * The pure seams — [doorState] (delegating to the platform),
 * [parseVerifyResponse], [parseDeviceCodeResponse],
 * [parsePollResponse] — are Android-free so the host fixture
 * (Vc118BGithubFixture) drives their truth tables.
 */
object NovaSettingsGithub {

    /** Vault slot for the GitHub token record. */
    const val SLOT = "github"

    /** Settings key: true only after a live verification
     *  named a login. Never set by saving a credential alone. */
    const val KEY_VERIFIED = "githubVerified"

    /** Settings key: the login the verification response
     *  itself named (display + status only). */
    const val KEY_IDENTITY = "githubIdentity"

    const val USER_URL = "https://api.github.com/user"
    const val API_BASE = "https://api.github.com"
    const val DEVICE_CODE_URL = "https://github.com/login/device/code"
    const val TOKEN_URL = "https://github.com/login/oauth/access_token"
    const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"

    /** The scopes the device flow requests (Track E §1.2:
     *  the classic names the operations need — repos, gists,
     *  notifications). */
    const val DEVICE_SCOPES = "repo gist notifications"

    /** The honest remainder, stated on the page and in the
     *  connector doc: disconnect is local; revocation at
     *  GitHub is the user's own step there. */
    const val REVOKE_HONESTY =
        "Disconnect removes the credential from this phone. It does not revoke it at GitHub itself — to revoke at GitHub itself, visit your GitHub settings → Applications (for the device sign-in) or → Developer settings → Personal access tokens (for a pasted token)."

    /** The plain line shown when this build carries no
     *  registered GitHub app id: the one-tap road is not
     *  configured in this build; the PAT road stands. */
    const val DEVICE_NOT_CONFIGURED =
        "The one-tap device sign-in is not configured in this build (no registered GitHub app id is built in) — paste a personal access token instead; that road is fully available. For the full reach of your account, paste a classic token with its scopes on."

    // ---------- the one state seam ----------

    /** The pure door-state derivation — the platform's, so
     *  every connector door derives state identically.
     *  Callers pass the two facts; the live wrapper reads
     *  them. Fail-closed by the platform's construction. */
    fun doorState(credentialSaved: Boolean, verified: Boolean): String =
        NovaConnectorDoor.doorState(credentialSaved, verified)

    /** A credential is saved when the vault slot's plaintext
     *  DECODES as a token record — a field that does not
     *  decode is no credential (the platform codec rule). */
    fun credentialSaved(): Boolean = try {
        NovaConnectorDoor.decodeRecord(NovaVault.plainKey(SLOT)) != null
    } catch (e: Exception) {
        false
    }

    /** The saved record, decoded, or null. */
    fun savedRecord(): TokenRecord? = try {
        NovaConnectorDoor.decodeRecord(NovaVault.plainKey(SLOT))
    } catch (e: Exception) {
        null
    }

    fun isVerifiedFlag(): Boolean = try {
        NovaStore.isLoaded() && NovaStore.settings().optBoolean(KEY_VERIFIED, false)
    } catch (e: Exception) {
        false
    }

    /** Connected means: a decodable record saved AND a live
     *  verification has named a login. */
    fun isConnected(): Boolean = credentialSaved() && isVerifiedFlag()

    /** The live door state, from the vault + settings. */
    fun doorState(): String = doorState(credentialSaved(), isConnected())

    /** The verified login, as GitHub's response named it. */
    fun verifiedIdentity(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_IDENTITY, "") else ""
    } catch (e: Exception) {
        ""
    }

    /** The tile/page/card status line, computed live. The
     *  connected line names the verified login. */
    fun statusText(): String = when {
        isConnected() -> {
            val id = verifiedIdentity()
            if (id.isNotEmpty()) "Connected as $id" else "Connected — verified with GitHub"
        }
        credentialSaved() -> "Credential saved — not verified yet"
        else -> "Not connected"
    }

    // ---------- the live record (refresh wired) ----------

    /**
     * The record to act with right now: the platform's
     * liveRecord applies the refresh discipline (expired or
     * near-expired + a refresh token → refresh once, the new
     * record replaces the old in the vault). The refresh
     * lambda is the device-flow shape: grant_type=
     * refresh_token + the refresh token + the public
     * client_id — NO secret, ever (the device-flow rule).
     * A build with no registered app id cannot refresh; the
     * lambda then returns null and the platform clears the
     * verified face per its discipline.
     */
    fun liveRecord(): TokenRecord? =
        NovaConnectorDoor.liveRecord(SLOT) { rec -> refreshRecord(rec) }

    /** One refresh exchange. Pure transport, no state writes
     *  (the platform re-stores the returned record). */
    fun refreshRecord(rec: TokenRecord): TokenRecord? {
        val rt = rec.rt ?: return null
        if (!NovaBakedClients.hasClient(SLOT)) return null
        val clientId = NovaBakedClients.clientIdFor(SLOT)
        if (clientId.isEmpty()) return null
        val form = "grant_type=refresh_token" +
            "&refresh_token=" + formEncode(rt) +
            "&client_id=" + formEncode(clientId)
        val (code, body) = try {
            ConnectorHttp.request(
                "POST", TOKEN_URL, form, null,
                mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded")
            )
        } catch (e: Exception) {
            return null
        }
        return when (val o = NovaConnectorDoor.parseTokenResponse(code, body, System.currentTimeMillis())) {
            is TokenOutcome.Ok -> o.record
            is TokenOutcome.Err -> null
        }
    }

    // ---------- pure verification layer (Android-free, fixture-driven) ----------

    /** The outcome of one verification response. [identity]
     *  is set only when [ok] is true, and always comes FROM
     *  the response body (the "login" it names). [reason] is
     *  the plain not-connected reason when [ok] is false. */
    data class VerifyResult(val ok: Boolean, val identity: String, val reason: String)

    /**
     * The verification truth table, pure: connected ONLY on
     * a 2xx whose body names a "login". Everything else is
     * not-connected with a plain reason — an HTTP error
     * status, an unparseable body, or a 2xx that names no
     * login (a token GitHub accepts for nothing is not a
     * connection).
     */
    fun parseVerifyResponse(code: Int, body: String): VerifyResult {
        if (code !in 200..299) {
            return VerifyResult(false, "", "GitHub answered HTTP $code — the credential was not accepted.")
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return VerifyResult(false, "", "GitHub answered, but the response could not be read — not connected.")
        }
        val login = root.optString("login", "")
        if (login.isEmpty()) {
            return VerifyResult(false, "", "GitHub answered, but the response named no account login — not connected.")
        }
        return VerifyResult(true, login, "")
    }

    // ---------- device flow: pure parsers ----------

    /** A device-code response, parsed pure. */
    sealed class DeviceCodeOutcome {
        data class Ok(
            val deviceCode: String, val userCode: String, val verificationUri: String,
            val intervalSec: Int, val expiresInSec: Int
        ) : DeviceCodeOutcome()

        data class Err(val reason: String) : DeviceCodeOutcome()
    }

    /**
     * POST /login/device/code's answer, pure: the full body
     * names device_code, user_code, verification_uri,
     * interval and expires_in. An error body (GitHub names
     * "error" / "error_description") or a body missing the
     * user code is an Err with the plain reason — a flow
     * she cannot show a code for is not a flow.
     */
    fun parseDeviceCodeResponse(code: Int, body: String): DeviceCodeOutcome {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return DeviceCodeOutcome.Err("GitHub answered HTTP $code, but the device sign-in response could not be read.")
        }
        val err = root.optString("error", "")
        if (err.isNotEmpty()) {
            val desc = root.optString("error_description", "")
            return DeviceCodeOutcome.Err(
                if (desc.isNotEmpty()) "GitHub refused the device sign-in: $desc"
                else "GitHub refused the device sign-in ($err)."
            )
        }
        if (code !in 200..299) {
            return DeviceCodeOutcome.Err("GitHub answered HTTP $code — the device sign-in could not start.")
        }
        val deviceCode = root.optString("device_code", "")
        val userCode = root.optString("user_code", "")
        if (deviceCode.isEmpty() || userCode.isEmpty()) {
            return DeviceCodeOutcome.Err("GitHub answered, but the response named no user code — the device sign-in could not start.")
        }
        val uri = root.optString("verification_uri", "").ifEmpty { "https://github.com/login/device" }
        val interval = if (root.has("interval")) root.optInt("interval", 5) else 5
        val expires = if (root.has("expires_in")) root.optInt("expires_in", 900) else 900
        return DeviceCodeOutcome.Ok(
            deviceCode, userCode, uri,
            if (interval > 0) interval else 5,
            if (expires > 0) expires else 900
        )
    }

    /** One poll of the token endpoint, classified pure. */
    sealed class PollOutcome {
        data class Ok(val record: TokenRecord) : PollOutcome()
        object Pending : PollOutcome()
        object SlowDown : PollOutcome()
        object Denied : PollOutcome()
        object Expired : PollOutcome()
        data class Err(val reason: String) : PollOutcome()
    }

    /**
     * POST /login/oauth/access_token (device grant)'s answer,
     * pure: a token body rides the platform's token parser
     * (so the record shape — expiry arithmetic included — is
     * the platform's one shape); GitHub's in-progress errors
     * classify as Pending ("authorization_pending") and
     * SlowDown ("slow_down"); the terminal refusals are
     * Denied ("access_denied") and Expired ("expired_token");
     * anything else is an Err with the plain reason.
     */
    fun parsePollResponse(code: Int, body: String, nowMs: Long): PollOutcome {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return PollOutcome.Err("GitHub answered HTTP $code, but the sign-in response could not be read.")
        }
        if (root.optString("access_token", "").isNotEmpty()) {
            return when (val o = NovaConnectorDoor.parseTokenResponse(code, body, nowMs)) {
                is TokenOutcome.Ok -> PollOutcome.Ok(o.record)
                is TokenOutcome.Err -> PollOutcome.Err(o.reason)
            }
        }
        return when (val err = root.optString("error", "")) {
            "authorization_pending" -> PollOutcome.Pending
            "slow_down" -> PollOutcome.SlowDown
            "access_denied" -> PollOutcome.Denied
            "expired_token" -> PollOutcome.Expired
            "" -> PollOutcome.Err("GitHub answered HTTP $code without a token or a reason — the sign-in did not complete.")
            else -> {
                val desc = root.optString("error_description", "")
                PollOutcome.Err(
                    if (desc.isNotEmpty()) "GitHub refused the sign-in: $desc"
                    else "GitHub refused the sign-in ($err)."
                )
            }
        }
    }

    /** A form field value (application/x-www-form-urlencoded). Pure. */
    fun formEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

    // ---------- verification call ----------

    /**
     * One blocking verification against GitHub with the live
     * record: GET /user with its Bearer. Pure transport +
     * parser; NO state writes — [verify] owns the record of
     * the outcome. Call from a worker thread only.
     */
    fun verifyOnce(): VerifyResult {
        val rec = liveRecord() ?: return VerifyResult(false, "", "No GitHub credential is saved on this phone.")
        if (rec.at.isEmpty()) return VerifyResult(false, "", "The saved GitHub credential could not be read.")
        val (code, body) = try {
            ConnectorHttp.get(
                USER_URL,
                rec.at,
                mapOf(
                    "Accept" to "application/vnd.github+json",
                    "X-GitHub-Api-Version" to "2022-11-28"
                )
            )
        } catch (e: Exception) {
            return VerifyResult(false, "", "GitHub could not be reached: ${e.message}")
        }
        return parseVerifyResponse(code, body)
    }

    /**
     * Verify the saved credential and record the outcome:
     * on success the verified flag + the response's own
     * login land in settings; on ANY failure the flag is
     * CLEARED (never a stale Connected). [done] runs on the
     * worker thread with the result — UI callers marshal to
     * the UI thread themselves.
     */
    fun verify(done: (VerifyResult) -> Unit) {
        Thread {
            val result = verifyOnce()
            writeVerifyOutcome(result)
            NovaJournal.logAction(
                if (result.ok) "GitHub connected (verified — GitHub named the account)" else "GitHub verification failed: ${result.reason}",
                if (result.ok) "done" else "failed"
            )
            done(result)
        }.start()
    }

    /** Verify NOW on the calling thread and record the
     *  outcome (the tool layer's 401 rule rides this: one
     *  re-check, reported, never a blind retry). */
    fun verifyAndRecord(): VerifyResult {
        val result = verifyOnce()
        writeVerifyOutcome(result)
        return result
    }

    private fun writeVerifyOutcome(result: VerifyResult) {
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
            // caller shows — it reports what GitHub said.
        }
    }

    /** Void any standing verification (a new credential must
     *  verify on its own — the connect drivers' first step). */
    private fun voidVerification() {
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_IDENTITY, "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    // ---------- connect road (b): the PAT paste ----------

    /**
     * The ONE PAT connect driver, mirroring connectWithKey:
     * trim → void any earlier verification → store the
     * minimal record through the platform codec (fail
     * closed: a record the vault cannot encrypt is not
     * saved and nothing is connected) → verify live.
     * [done] runs on the worker thread (verify's contract).
     */
    fun connectWithPat(raw: String, done: (VerifyResult) -> Unit) {
        val v = raw.trim()
        if (v.isEmpty()) {
            done(VerifyResult(false, "", "No token was entered — paste your personal access token first."))
            return
        }
        voidVerification()
        val record = TokenRecord(v, null, null, null, null)
        if (!NovaVault.storeKey(SLOT, NovaConnectorDoor.encodeRecord(record))) {
            done(VerifyResult(false, "", "That token could not be encrypted — it was not saved, and nothing was connected."))
            return
        }
        verify(done)
    }

    // ---------- connect road (a): the device flow ----------

    @Volatile
    private var pendingDeviceCode: String = ""

    @Volatile
    private var pendingUserCodeValue: String = ""

    @Volatile
    private var pendingVerificationUri: String = ""

    /** The user code of the device flow currently polling,
     *  or null when no flow is live — the card's detailText
     *  reads this to show him the code to enter. */
    fun pendingUserCode(): String? = pendingUserCodeValue.ifEmpty { null }

    /** The address the pending code is entered at. */
    fun pendingVerificationUri(): String = pendingVerificationUri

    private fun clearPending() {
        pendingDeviceCode = ""
        pendingUserCodeValue = ""
        pendingVerificationUri = ""
    }

    /**
     * Start the device flow (the card's connect action when
     * this build carries the registered app id): ask GitHub
     * for a device + user code, expose the user code via
     * [pendingUserCode], then poll on a worker thread at
     * GitHub's returned interval until success, denial or
     * expiry. On success the record is stored through the
     * vault (fail closed) and verified live — the same
     * save → verify → claim sequence as every road.
     * [done] runs on a worker thread with the final truth.
     */
    fun startDeviceFlow(done: (VerifyResult) -> Unit) {
        if (!NovaBakedClients.hasClient(SLOT)) {
            done(VerifyResult(false, "", DEVICE_NOT_CONFIGURED))
            return
        }
        val clientId = NovaBakedClients.clientIdFor(SLOT)
        Thread {
            val form = "client_id=" + formEncode(clientId) +
                "&scope=" + formEncode(DEVICE_SCOPES)
            val (code, body) = try {
                ConnectorHttp.request(
                    "POST", DEVICE_CODE_URL, form, null,
                    mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded")
                )
            } catch (e: Exception) {
                done(VerifyResult(false, "", "GitHub could not be reached: ${e.message}"))
                return@Thread
            }
            when (val o = parseDeviceCodeResponse(code, body)) {
                is DeviceCodeOutcome.Err -> done(VerifyResult(false, "", o.reason))
                is DeviceCodeOutcome.Ok -> {
                    pendingDeviceCode = o.deviceCode
                    pendingUserCodeValue = o.userCode
                    pendingVerificationUri = o.verificationUri
                    pollDeviceFlow(clientId, o, done)
                }
            }
        }.start()
    }

    /** The poll loop: at the returned interval (slow_down
     *  adds 5 s, per GitHub's rule) until the deadline the
     *  device code itself named. Runs on the worker thread
     *  [startDeviceFlow] spawned. */
    private fun pollDeviceFlow(clientId: String, start: DeviceCodeOutcome.Ok, done: (VerifyResult) -> Unit) {
        var intervalSec = start.intervalSec
        val deadlineMs = System.currentTimeMillis() + start.expiresInSec * 1000L
        while (System.currentTimeMillis() < deadlineMs) {
            try {
                Thread.sleep(intervalSec * 1000L)
            } catch (e: InterruptedException) {
                clearPending()
                done(VerifyResult(false, "", "The GitHub device sign-in was interrupted before it completed."))
                return
            }
            if (pendingDeviceCode != start.deviceCode) {
                // The flow was superseded or disconnected
                // while polling — stop quietly; the newer
                // flow owns the outcome.
                return
            }
            val form = "client_id=" + formEncode(clientId) +
                "&device_code=" + formEncode(start.deviceCode) +
                "&grant_type=" + formEncode(DEVICE_GRANT)
            val (code, body) = try {
                ConnectorHttp.request(
                    "POST", TOKEN_URL, form, null,
                    mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded")
                )
            } catch (e: Exception) {
                clearPending()
                done(VerifyResult(false, "", "GitHub could not be reached while waiting for the sign-in: ${e.message}"))
                return
            }
            when (val o = parsePollResponse(code, body, System.currentTimeMillis())) {
                is PollOutcome.Pending -> Unit // keep polling at the same interval
                is PollOutcome.SlowDown -> intervalSec += 5
                is PollOutcome.Denied -> {
                    clearPending()
                    done(VerifyResult(false, "", "GitHub sign-in was denied — the authorisation was not approved."))
                    return
                }
                is PollOutcome.Expired -> {
                    clearPending()
                    done(VerifyResult(false, "", "The GitHub device code expired before it was approved — start the sign-in again."))
                    return
                }
                is PollOutcome.Err -> {
                    clearPending()
                    done(VerifyResult(false, "", o.reason))
                    return
                }
                is PollOutcome.Ok -> {
                    clearPending()
                    voidVerification()
                    if (!NovaVault.storeKey(SLOT, NovaConnectorDoor.encodeRecord(o.record))) {
                        done(VerifyResult(false, "", "GitHub approved the sign-in, but the token could not be encrypted — it was not saved, and nothing was connected."))
                        return
                    }
                    verify(done)
                    return
                }
            }
        }
        clearPending()
        done(VerifyResult(false, "", "The GitHub device code expired before it was approved — start the sign-in again."))
    }

    // ---------- disconnect ----------

    /**
     * Remove the credential and every verified trace of it
     * from this phone. NO service-side revoke call is made
     * (see the header: it would need the app secret this
     * design never holds) — [REVOKE_HONESTY] is the copy
     * that says so wherever disconnect is offered.
     */
    fun disconnect() {
        clearPending()
        NovaVault.removeKey(SLOT)
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_IDENTITY, "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        NovaJournal.logAction("GitHub disconnected — the saved credential was removed from this phone (not revoked at GitHub)", "done")
    }

    // ---------- the card spec (the generic connector card) ----------

    /** The pending-code line the card shows while a device
     *  flow polls, or the not-configured line when this
     *  build carries no registered app id, or "" otherwise. */
    fun detailText(): String {
        val code = pendingUserCode()
        if (code != null) {
            val uri = pendingVerificationUri().ifEmpty { "github.com/login/device" }
            return "Enter this code at $uri: $code"
        }
        if (!NovaBakedClients.hasClient(SLOT)) return DEVICE_NOT_CONFIGURED
        return ""
    }

    /**
     * The spec the generic connector card renders for this
     * door. onConnect: the device flow when this build is
     * configured and no token was pasted; the PAT driver
     * when the field carries a token (a pasted token is the
     * user's explicit choice of road, configured or not).
     */
    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = SLOT,
        title = "GitHub",
        subtitle = "Your GitHub account — repositories, issues, pull requests, gists and notifications",
        steps = listOf(
            "Create or sign in to GitHub in your browser",
            "Approve Nova (or paste a token)",
            "Nova verifies the account live"
        ),
        fields = listOf(
            FieldSpec(
                "pat", "Personal access token (classic — full access)", password = true,
                hint = "Full-power road: in GitHub settings → Developer settings → Personal access tokens → Tokens (classic), create a token with the scopes on (repo covers repositories, issues, pull requests and releases) — Nova then works the full reach of your account. A fine-grained token also works, but only reaches what you scoped it to."
            )
        ),
        connectLabel = "Connect",
        doorState = { doorState() },
        statusText = { statusText() },
        detailText = { detailText() },
        onConnect = { _, fields ->
            // The Cabinet build (confirmation fix): the
            // verify verdict reaches the card seam, which
            // speaks it once in the chat — these callbacks
            // stood EMPTY, so GitHub's card sat in its
            // connecting dress until a settled re-render
            // quietly swapped in the muted status line.
            val done: (VerifyResult) -> Unit = { r ->
                if (r.ok) NovaConnectorCard.markConnected(
                    if (r.identity.isNotEmpty()) r.identity else verifiedIdentity()
                ) else NovaConnectorCard.markFailed(r.reason)
            }
            val pat = fields["pat"]?.trim().orEmpty()
            if (pat.isNotEmpty()) {
                connectWithPat(pat, done)
            } else if (NovaBakedClients.hasClient(SLOT)) {
                startDeviceFlow(done)
            } else {
                // No token pasted and no device road in this
                // build: the card's field is the road — its
                // detail line already states this plainly.
                connectWithPat("", done)
            }
        }
    )

    // ---------- the page (standing switch; detail-page arm renders it) ----------

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "One door: GitHub. Connect it and Nova works your GitHub in chat through her github tool — repositories (create, settings, delete), issues, pull requests (including merge), files, releases, gists, notifications and search. Writes are governed by GitHub's own switch on the Permissions page (the GitHub card there) — Free acts, Ask first asks, Never refuses. This page is the standing switch for that door; setup itself happens in her chat, on the connect card. The credential is a token record encrypted in the vault, and Connected is shown only after GitHub itself answers and names your login."
        )
        if (!NovaBakedClients.hasClient(SLOT)) {
            NovaScreens.mutedText(act, inner, DEVICE_NOT_CONFIGURED)
        }
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(), 13.5f, act.theme.text)
        inner.addView(status)

        if (isConnected()) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.mutedText(act, inner, "Re-verify against GitHub right now — if the credential has stopped working, this page will say not-connected and why.")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with GitHub…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, REVOKE_HONESTY)
            NovaScreens.dangerButton(act, inner, "Disconnect GitHub (remove the saved credential)") {
                disconnect()
                NovaChat.surfaceNote("GitHub disconnected — the saved credential was removed from this phone.")
                refresh()
            }
            return
        }

        NovaScreens.section(act, inner, "Connect")
        NovaScreens.mutedText(act, inner, "Tap Connect and she drives the setup in chat, on a card — the device sign-in when this build carries it, or a pasted personal access token (a classic token with its scopes on carries the full reach of your account). The state above is the one state the card, this page and the Connectors door all read.")
        NovaScreens.actionButton(act, inner, "Connect") {
            NovaConnectorCard.postCard("github")
            act.show("chat")
        }
        if (credentialSaved()) {
            NovaScreens.section(act, inner, "Saved credential")
            NovaScreens.mutedText(act, inner, "A credential is saved but GitHub has not verified it yet — verify it here, or replace it on the card in chat (tap Connect above).")
            NovaScreens.secondaryButton(act, inner, "Verify the saved credential") {
                status.text = "Checking with GitHub…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, REVOKE_HONESTY)
            NovaScreens.dangerButton(act, inner, "Remove the saved credential") {
                disconnect()
                refresh()
            }
        }
    }
}
