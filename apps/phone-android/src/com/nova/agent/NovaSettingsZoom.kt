package com.nova.agent

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.LinearLayout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * NovaSettingsZoom — vc118-B Track C5: the Zoom connect door.
 *
 * TWO roads into the same slot, one truth rule:
 *
 *  - Road A (primary) — one-tap sign-in through the shared
 *    secret-less PKCE road (NovaOAuth) against the build's
 *    baked PUBLIC client ID (NovaBakedClients, "Use Public
 *    Client OAuth" on the Marketplace app). Zoom's public
 *    client has NO secret and its token exchange carries NO
 *    Authorization header — NovaOAuth's exchange is
 *    secret-less by construction (client_id + code_verifier
 *    in the form body), which is exactly this shape. When
 *    this build carries no public client ID, Road A reads
 *    NOT_CONFIGURED honestly (see [NOT_CONFIGURED_TEXT]) and
 *    never claims a road it cannot launch.
 *    VERIFICATION DEBT, stated plainly: this road is built
 *    to Zoom's current documentation (the public-client PKCE
 *    announcement + the OAuth reference); its ONE live proof
 *    — a real secret-less exchange against a staged public
 *    client ID — is still owed, because no public client ID
 *    is staged in this build. The door copy says so.
 *  - Road B (fallback, always available) — the user creates
 *    their OWN Zoom Marketplace OAuth app and pastes its
 *    Client ID + Client Secret here. Those are the user's
 *    own app credentials, vault-held in this slot's wrapper
 *    record, never baked, never anyone else's. The exchange
 *    is confidential (Authorization: Basic), so it cannot
 *    ride NovaOAuth's secret-less exchange: the door runs
 *    its own authorize launch + return listener (the
 *    NovaSettingsWallet idiom) and its own exchange POST.
 *
 * Server-to-Server OAuth is rejected by name for this
 * connector: it mints account-level tokens from admin-issued
 * credentials with no user consent in the loop — the wrong
 * shape for "the person holding the phone connects their
 * Zoom". It is not built, in any form.
 *
 * THE SLOT RECORD is a door-side wrapper JSON (pure codec in
 * this file), because the vault holds ONE string and this
 * door needs the token record PLUS the road it came by:
 *   {"v":1,"mode":"public"|"ownapp","tok":{…},"cid":"…","sec":"…"}
 * "tok" is a TokenRecord in the platform
 * codec's field shape; "cid"/"sec" are present ONLY in
 * ownapp mode. Decode fails closed on any defect. NovaOAuth
 * stores a BARE TokenRecord under the slot on Road A; the
 * door's [decodeSlot] reconciles that shape as mode
 * "public" and [rewrapIfBare] re-wraps it on the next store,
 * so the slot converges on the wrapper.
 *
 * Truth rule (the connect-door rule, platform law): saving a
 * credential connects NOTHING. Connected is claimed only
 * when Zoom itself answers GET /v2/users/me in [verify] and
 * names an identity; any verify failure clears the flag.
 *
 * T1 dispatch contract: NovaSettingsZoom.page(act, inner,
 * refresh) — same shape as the other connect doors' pages.
 */
object NovaSettingsZoom {

    /** Vault slot for the Zoom credential (the wrapper JSON). */
    const val SLOT = "zoom"

    /** Settings key: true only after a live verification
     *  named an identity. Never set by saving alone. */
    const val KEY_VERIFIED = "zoomVerified"

    /** Settings key: the identity the verification response
     *  itself named (email preferred). */
    const val KEY_IDENTITY = "zoomIdentity"

    const val MODE_PUBLIC = "public"
    const val MODE_OWNAPP = "ownapp"

    const val AUTHORIZE_URL = "https://zoom.us/oauth/authorize"
    const val TOKEN_URL = "https://zoom.us/oauth/token"
    const val REVOKE_URL = "https://zoom.us/oauth/revoke"
    const val API_BASE = "https://api.zoom.us/v2"
    const val ME_URL = "$API_BASE/users/me"
    const val REDIRECT_URI = "com.nova.agent:/oauth2redirect"

    /** Route names for the connect decision (pure seam). */
    const val ROUTE_A = "ROAD_A"
    const val ROUTE_B = "ROAD_B"
    const val ROUTE_NOT_CONFIGURED = "NOT_CONFIGURED"

    /** Road A's not-configured wording, verbatim-pinned by
     *  the fixture: plain, and it points at the road that
     *  DOES work in this build. */
    const val NOT_CONFIGURED_TEXT =
        "Zoom's one-tap sign-in is not configured in this build yet — you can still connect with your own Zoom app below."

    /** The verification-pending truth Road A's copy carries
     *  until the live exchange lands. */
    const val VERIFICATION_PENDING_TEXT =
        "This sign-in road is built to Zoom's current documentation; its one live proof is still owed."

    /** The paid-plan truth the door and the recordings
     *  results both carry. */
    const val PAID_PLAN_TEXT =
        "Recordings need a paid Zoom plan — free accounts have no cloud recordings to read."

    /** Disconnect's honest remainder on the public road:
     *  Zoom's revocation endpoint requires the confidential
     *  Basic credential a public client does not have, so no
     *  revoke call is faked there. */
    const val PUBLIC_REVOKE_REMAINDER =
        "Removed from this phone. To revoke at Zoom itself, remove Nova from your Zoom Marketplace added-apps / library page — the public sign-in road has no secret Zoom would accept for a revoke call, so none was made."

    /**
     * The granular scopes this door requests — Zoom's current
     * scope names, each evidenced against Zoom's own granular
     * scopes reference (developers.zoom.us, read 2026-11-20):
     * user read + settings read/update, meetings list/read/
     * create/update/delete, recordings list (by user + by
     * meeting) and single-file recording delete. User-level
     * (no :admin suffix = the authorising user's own data),
     * except list-users, which Zoom offers only at :admin —
     * the `users` operation therefore works only where the
     * authorising user is an account admin, and says so when
     * Zoom refuses.
     */
    val SCOPES: List<String> = listOf(
        "user:read:user",
        "user:read:list_users:admin",
        "user:read:settings",
        "user:update:settings",
        "meeting:read:list_meetings",
        "meeting:read:meeting",
        "meeting:write:meeting",
        "meeting:update:meeting",
        "meeting:delete:meeting",
        "cloud_recording:read:list_user_recordings",
        "cloud_recording:read:list_recording_files",
        "cloud_recording:delete:recording_file"
    )

    /** Road A's OAuth spec, built at call time so the client
     *  ID is the one this build actually carries. */
    val OAUTH_SPEC: NovaOAuth.Spec
        get() = NovaOAuth.Spec(
            connectorId = SLOT,
            clientId = NovaBakedClients.clientIdFor(SLOT),
            authorizeUrl = AUTHORIZE_URL,
            tokenUrl = TOKEN_URL,
            scopes = SCOPES.joinToString(" "),
            redirectUri = REDIRECT_URI
        )

    /** The chat-card spec (NovaConnectorCard): Road B's two
     *  fields ride the generic card; [routeConnect] decides
     *  the road from the submitted values. */
    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = SLOT,
        title = "Zoom",
        subtitle = "Connect your Zoom account — meetings and recordings.",
        steps = listOf("Sign in with Zoom, or use your own Zoom app", "Zoom names your account", "Connected"),
        fields = listOf(
            FieldSpec(key = "client_id", label = "Client ID", hint = "Your Zoom app's Client ID (only for your own app)", password = false),
            FieldSpec(key = "client_secret", label = "Client Secret", hint = "Your Zoom app's Client Secret (only for your own app)", password = true)
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { _, values -> routeConnect(values) }
    )

    // ================= the wrapper codec (pure) =================

    /** One decoded slot record: the token record plus the
     *  road it came by. [clientId]/[clientSecret] are
     *  non-empty ONLY in ownapp mode. */
    data class ZoomRecord(
        val mode: String,
        val token: TokenRecord,
        val clientId: String,
        val clientSecret: String
    )

    /** Encode a slot record to the wrapper JSON. Public mode
     *  NEVER carries cid/sec, whatever the record holds. */
    fun encodeSlot(rec: ZoomRecord): String {
        val tokJson = try {
            JSONObject(NovaConnectorDoor.encodeRecord(rec.token))
        } catch (e: Exception) {
            JSONObject()
        }
        val root = JSONObject()
            .put("v", 1)
            .put("mode", rec.mode)
            .put("tok", tokJson)
        if (rec.mode == MODE_OWNAPP) {
            root.put("cid", rec.clientId)
            root.put("sec", rec.clientSecret)
        }
        return root.toString()
    }

    /**
     * Decode a slot string, fail-closed on ANY defect:
     * garbage, wrong version, unknown mode, an undecodable
     * token record, ownapp without both credentials, or a
     * public record carrying a secret all read as NO record.
     * A BARE TokenRecord (what NovaOAuth stores on Road A)
     * reconciles as mode "public" with no own-app
     * credentials — the seam [rewrapIfBare] converges.
     */
    fun decodeSlot(raw: String?): ZoomRecord? {
        if (raw.isNullOrEmpty()) return null
        val root = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return null
        }
        if (!root.has("mode")) {
            // Not the wrapper — try the bare TokenRecord shape.
            val bare = NovaConnectorDoor.decodeRecord(raw) ?: return null
            if (bare.at.isEmpty()) return null
            return ZoomRecord(MODE_PUBLIC, bare, "", "")
        }
        if (root.optInt("v", -1) != 1) return null
        val mode = root.optString("mode", "")
        if (mode != MODE_PUBLIC && mode != MODE_OWNAPP) return null
        val tokObj = root.optJSONObject("tok") ?: return null
        val tok = NovaConnectorDoor.decodeRecord(tokObj.toString()) ?: return null
        if (tok.at.isEmpty()) return null
        val cid = root.optString("cid", "")
        val sec = root.optString("sec", "")
        return when (mode) {
            MODE_PUBLIC -> {
                if (sec.isNotEmpty()) null // a secret never rides the public road
                else ZoomRecord(mode, tok, "", "")
            }
            else -> {
                if (cid.isEmpty() || sec.isEmpty()) null
                else ZoomRecord(mode, tok, cid, sec)
            }
        }
    }

    /** True when [raw] decodes as a bare TokenRecord rather
     *  than the wrapper (the post-NovaOAuth, pre-rewrap
     *  state). Pure. */
    fun isBareRecord(raw: String?): Boolean {
        if (raw.isNullOrEmpty()) return false
        val root = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return false
        }
        return !root.has("mode") && NovaConnectorDoor.decodeRecord(raw) != null
    }

    // ================= pure auth helpers =================

    /** The confidential Basic header for Road B, pure:
     *  "Basic " + base64("id:secret"). The fixture pins the
     *  known vector. (java.util.Base64 — the NovaKeyVault
     *  precedent — so the encoding is the same on the host
     *  fixtures as on the phone.) */
    fun buildBasicAuth(clientId: String, clientSecret: String): String =
        "Basic " + java.util.Base64.getEncoder().encodeToString("$clientId:$clientSecret".toByteArray(Charsets.UTF_8))

    /** A PKCE verifier (43–128 chars, RFC 7636): 32 random
     *  bytes, base64url without padding. */
    fun newCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** The S256 challenge for a verifier, pure. */
    fun pkceChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    /** One form value, form-encoded. Pure. */
    private fun formEncode(v: String): String = URLEncoder.encode(v, "UTF-8")

    /** The Road B authorize URL (same redirect + PKCE shape
     *  as Road A; the difference is only whose client it
     *  names). Pure. */
    fun buildAuthorizeUrl(clientId: String, state: String, challenge: String): String {
        val sb = StringBuilder(AUTHORIZE_URL)
        sb.append("?response_type=code")
        sb.append("&client_id=").append(formEncode(clientId))
        sb.append("&redirect_uri=").append(formEncode(REDIRECT_URI))
        sb.append("&state=").append(formEncode(state))
        sb.append("&scope=").append(formEncode(SCOPES.joinToString(" ")))
        sb.append("&code_challenge=").append(formEncode(challenge))
        sb.append("&code_challenge_method=S256")
        return sb.toString()
    }

    /**
     * The refresh form for a record, pure: grant + refresh
     * token always; client_id ONLY in public mode (the
     * secret-less shape — no secret exists, none is sent).
     * Ownapp mode authenticates by header instead — see
     * [refreshAuthHeader].
     */
    fun buildRefreshForm(rec: ZoomRecord): Map<String, String> {
        val form = linkedMapOf(
            "grant_type" to "refresh_token",
            "refresh_token" to (rec.token.rt ?: "")
        )
        if (rec.mode == MODE_PUBLIC) {
            val cid = NovaBakedClients.clientIdFor(SLOT)
            if (cid.isNotEmpty()) form["client_id"] = cid
        }
        return form
    }

    /** The Authorization header a refresh carries: Basic in
     *  ownapp mode, NONE (null) in public mode. Pure. */
    fun refreshAuthHeader(rec: ZoomRecord): String? =
        if (rec.mode == MODE_OWNAPP) buildBasicAuth(rec.clientId, rec.clientSecret) else null

    /** The token-endpoint response through the platform
     *  parser — the ONE call site for it in this door, so the
     *  platform contract has exactly one seam here. */
    fun parseExchangedToken(code: Int, body: String): TokenRecord? =
        when (val outcome = NovaConnectorDoor.parseTokenResponse(code, body, System.currentTimeMillis())) {
            is TokenOutcome.Ok -> outcome.record
            is TokenOutcome.Err -> null
        }

    // ================= verify parser (pure) =================

    /** The outcome of one verification response. [identity]
     *  is set only when [ok], and always comes FROM the
     *  response (email preferred, then display name, then
     *  first+last name, then the account id). */
    data class VerifyResult(val ok: Boolean, val identity: String, val reason: String)

    /**
     * The verification truth table, pure: connected ONLY on
     * a 2xx from GET /v2/users/me whose body names an
     * identity. Everything else is not-connected with a
     * plain reason.
     */
    fun parseVerifyResponse(code: Int, body: String): VerifyResult {
        if (code !in 200..299) {
            val msg = try {
                JSONObject(body).optString("message", "")
            } catch (e: Exception) {
                ""
            }
            return VerifyResult(
                false, "",
                if (msg.isNotEmpty()) "Zoom answered HTTP $code — $msg" else "Zoom answered HTTP $code — the sign-in was not accepted."
            )
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return VerifyResult(false, "", "Zoom answered, but the account response could not be read — not connected.")
        }
        val email = root.optString("email", "")
        if (email.contains("@")) return VerifyResult(true, email, "")
        val display = root.optString("display_name", "")
        if (display.isNotEmpty()) return VerifyResult(true, display, "")
        val first = root.optString("first_name", "")
        val last = root.optString("last_name", "")
        val full = (first + " " + last).trim()
        if (full.isNotEmpty()) return VerifyResult(true, full, "")
        val id = root.optString("id", "")
        if (id.isNotEmpty()) return VerifyResult(true, id, "")
        return VerifyResult(false, "", "Zoom answered, but the response named no account identity — not connected.")
    }

    // ================= the connect decision (pure seam) =================

    /** True when this build carries a Zoom public client ID. */
    fun hasPublicClient(): Boolean = try {
        NovaBakedClients.hasClient(SLOT)
    } catch (e: Exception) {
        false
    }

    /**
     * Which road a connect attempt takes, pure: filled
     * own-app fields → Road B; empty fields with a baked
     * public client → Road A; empty fields and no client →
     * NOT_CONFIGURED. The fixture pins this table, including
     * the no-client seam behind [NOT_CONFIGURED_TEXT].
     */
    fun connectRoute(hasPublicClient: Boolean, clientIdField: String, clientSecretField: String): String = when {
        clientIdField.trim().isNotEmpty() && clientSecretField.trim().isNotEmpty() -> ROUTE_B
        hasPublicClient -> ROUTE_A
        else -> ROUTE_NOT_CONFIGURED
    }

    /** The card's connect routing: the same table over the
     *  card's submitted field values. Returns the route
     *  outcome text the card shows; the live launches happen
     *  on the page (which holds the Activity). */
    fun routeConnect(values: Map<String, String>): String {
        val id = values["client_id"] ?: ""
        val sec = values["client_secret"] ?: ""
        return when (connectRoute(hasPublicClient(), id, sec)) {
            ROUTE_B -> "Use the Zoom page in Connectors to finish connecting with your own app — its Client ID and Secret are entered there and kept in the vault on this phone."
            ROUTE_A -> "Use the Zoom page in Connectors and tap Connect with Zoom — sign-in opens in your browser."
            else -> NOT_CONFIGURED_TEXT
        }
    }

    // ================= live state =================

    /** The raw slot string (decrypted, in memory only). */
    private fun slotRaw(): String = try {
        NovaVault.plainKey(SLOT)
    } catch (e: Exception) {
        ""
    }

    /** The live slot record, wrapper-reconciled, or null
     *  when nothing decodable is saved. This door's
     *  liveRecord: it supersedes the platform's bare-record
     *  reader for this slot because the slot carries the
     *  wrapper (mode + own-app credentials) around the
     *  TokenRecord. */
    fun liveRecord(): ZoomRecord? = decodeSlot(slotRaw())

    /** A credential record is saved (decodable) — presence
     *  only; saving connects nothing. */
    fun recordSaved(): Boolean = liveRecord() != null

    /** Connected means: a record is saved AND a live
     *  verification has named an identity (the flag only
     *  [verify] sets). */
    fun isConnected(): Boolean = try {
        recordSaved() && NovaStore.isLoaded() && NovaStore.settings().optBoolean(KEY_VERIFIED, false)
    } catch (e: Exception) {
        false
    }

    /** The ONE door-state derivation (platform scaffold):
     *  the tile, the page, the card and the tool all read
     *  state through this seam. */
    fun doorState(): String = NovaConnectorDoor.doorState(recordSaved(), isConnected())

    /** The verified identity, as Zoom's response named it. */
    fun verifiedIdentity(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_IDENTITY, "") else ""
    } catch (e: Exception) {
        ""
    }

    /** The tile/page status line, computed live. Road A's
     *  not-configured state is named here too, so every
     *  surface that reads status tells the same truth. */
    fun statusText(): String = when {
        isConnected() -> {
            val id = verifiedIdentity()
            if (id.isNotEmpty()) "Connected — $id (verified with Zoom)" else "Connected — verified with Zoom"
        }
        recordSaved() -> "Sign-in saved — not verified yet"
        !hasPublicClient() -> "Not connected — one-tap sign-in is not configured in this build; your own Zoom app still connects below"
        else -> "Not connected"
    }

    /** Store a record through the vault (encrypted,
     *  fail-closed). Returns false when nothing was saved. */
    private fun storeRecord(rec: ZoomRecord): Boolean = try {
        NovaVault.storeKey(SLOT, encodeSlot(rec))
    } catch (e: Exception) {
        false
    }

    /** Converge the slot on the wrapper: after NovaOAuth
     *  stores a bare TokenRecord (Road A), re-wrap it as a
     *  public record. No-op when the slot already holds the
     *  wrapper or nothing decodable. */
    fun rewrapIfBare() {
        val raw = slotRaw()
        if (!isBareRecord(raw)) return
        val rec = decodeSlot(raw) ?: return
        storeRecord(rec)
    }

    private fun setVerified(ok: Boolean, identity: String) {
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, ok)
            s.put(KEY_IDENTITY, if (ok) identity else "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    // ================= transport (door-local legs) =================

    /** Test seam (null in production): replaces the door's
     *  own HTTP legs — the own-app form posts and the Bearer
     *  GET — in host fixtures: (method, url, body, authHeader)
     *  -> (code, body). */
    @Volatile
    var transportOverride: ((method: String, url: String, body: String?, authHeader: String?) -> Pair<Int, String>)? = null

    /** One form POST (the tree's HttpURLConnection idiom),
     *  with an optional Authorization header (Road B's Basic;
     *  null on the secret-less legs). Worker thread only. */
    fun httpFormPost(url: String, form: Map<String, String>, authHeader: String?): Pair<Int, String> {
        transportOverride?.let { return it("POST", url, form.entries.joinToString("&") { "${it.key}=${it.value}" }, authHeader) }
        val body = form.entries.joinToString("&") { (k, v) -> "${formEncode(k)}=${formEncode(v)}" }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.setRequestProperty("Accept", "application/json")
        if (authHeader != null) conn.setRequestProperty("Authorization", authHeader)
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        return code to text
    }

    /** One Bearer GET through the platform transport (or the
     *  fixture seam). Worker thread only. */
    fun httpBearerGet(url: String, token: String): Pair<Int, String> {
        transportOverride?.let { return it("GET", url, null, "Bearer $token") }
        return ConnectorHttp.get(url, token)
    }

    // ================= refresh =================

    /**
     * Refresh the record's token once, per its road: public
     * mode posts client_id + refresh_token with NO header
     * and NO secret; ownapp mode posts the grant with the
     * Basic header. On success the new record replaces the
     * old in the vault (a returned refresh token rotates in;
     * an absent one keeps the old). On failure the verified
     * flag is cleared and null returns — a dead sign-in
     * never keeps a stale Connected face. Blocking; worker
     * thread only.
     */
    fun refreshBlocking(rec: ZoomRecord): ZoomRecord? {
        if (rec.token.rt.isNullOrEmpty()) {
            setVerified(false, "")
            return null
        }
        val (code, body) = try {
            if (rec.mode == MODE_PUBLIC) {
                ConnectorHttp.postForm(TOKEN_URL, buildRefreshForm(rec))
            } else {
                httpFormPost(TOKEN_URL, buildRefreshForm(rec), refreshAuthHeader(rec))
            }
        } catch (e: Exception) {
            setVerified(false, "")
            return null
        }
        val parsed = parseExchangedToken(code, body)
        if (parsed == null || parsed.at.isEmpty()) {
            setVerified(false, "")
            NovaJournal.logAction("Zoom sign-in refresh failed (HTTP $code) — reconnect from the Zoom door", "failed")
            return null
        }
        val merged = if (parsed.rt.isNullOrEmpty()) parsed.copy(rt = rec.token.rt) else parsed
        val next = rec.copy(token = merged)
        storeRecord(next)
        return next
    }

    /** A usable access token for a tool call: the live
     *  record's token, refreshed once first when the
     *  platform clock says it needs it. "" when there is no
     *  usable token. Blocking; worker thread only. */
    fun freshAccessToken(): String {
        val rec = liveRecord() ?: return ""
        if (!NovaConnectorDoor.needsRefresh(rec.token, System.currentTimeMillis())) return rec.token.at
        return refreshBlocking(rec)?.token?.at ?: ""
    }

    // ================= verify =================

    /**
     * Verify the saved record against Zoom and record the
     * outcome: GET /v2/users/me with the live Bearer. On
     * success the verified flag + the response's own
     * identity land in settings; on ANY failure the flag is
     * cleared. Blocking; worker thread only.
     */
    fun verifyBlocking(): VerifyResult {
        val rec = liveRecord() ?: return VerifyResult(false, "", "No Zoom sign-in is saved on this phone.")
        val token = freshAccessToken()
        if (token.isEmpty()) {
            setVerified(false, "")
            return VerifyResult(false, "", "The saved Zoom sign-in could not be refreshed — reconnect from the Zoom door.")
        }
        val result = try {
            val (code, body) = httpBearerGet(ME_URL, token)
            parseVerifyResponse(code, body)
        } catch (e: Exception) {
            VerifyResult(false, "", "Zoom could not be reached: ${e.message}")
        }
        setVerified(result.ok, result.identity)
        NovaJournal.logAction(
            if (result.ok) "Zoom connected (verified — Zoom named the account)" else "Zoom verification failed: ${result.reason}",
            if (result.ok) "done" else "failed"
        )
        return result
    }

    /** Verify on a worker thread; [done] runs there with the
     *  truth — UI callers marshal themselves. */
    fun verify(done: (VerifyResult) -> Unit) {
        Thread { done(verifyBlocking()) }.start()
    }

    // ================= Road A — public-client PKCE =================

    /**
     * Connect through Road A. NOT_CONFIGURED is a plain
     * result, not an error: when this build carries no
     * public client ID the launch never happens and the
     * caller shows [NOT_CONFIGURED_TEXT]. Otherwise the
     * shared secret-less launch runs; on its success the
     * bare record NovaOAuth stored is re-wrapped and the
     * door verifies before anything claims Connected.
     */
    fun connectPublic(act: NovaMainActivity, done: (String) -> Unit) {
        if (!hasPublicClient()) {
            done(NOT_CONFIGURED_TEXT)
            return
        }
        val attempt = System.currentTimeMillis()
        NovaOAuth.launch(act, OAUTH_SPEC) { ok, detail ->
            if (!ok) {
                // The Cabinet build (confirmation fix): the
                // failure speaks once in the chat too — the
                // page text below was the only road before.
                NovaConfirm.postConnect(
                    "connect:zoom:$attempt", "Zoom", "", ok = false,
                    reason = "Zoom sign-in did not finish${if (detail.isNotEmpty()) ": $detail" else ""}. Nothing was connected."
                )
                done("Zoom sign-in did not finish${if (detail.isNotEmpty()) ": $detail" else ""}. Nothing was connected.")
                return@launch
            }
            rewrapIfBare()
            verify { r ->
                // The verdict speaks once in the chat
                // (confirmation fix) beside the page text.
                if (r.ok) {
                    NovaConfirm.postConnect(
                        "connect:zoom:$attempt", "Zoom", r.identity, ok = true, reason = ""
                    )
                } else {
                    NovaConfirm.postConnect(
                        "connect:zoom:$attempt", "Zoom", "", ok = false,
                        reason = "Zoom sign-in returned, but verification failed: ${r.reason}"
                    )
                }
                done(
                    if (r.ok) "Connected — ${r.identity} (verified with Zoom)"
                    else "Zoom sign-in returned, but verification failed: ${r.reason}"
                )
            }
        }
    }

    // ================= Road B — the user's own app =================

    private const val FLOW_TTL_MS = 5 * 60 * 1000L
    private const val OWNAPP_STATE = "nova-zoom-ownapp"

    // The one open own-app flow, if any (the Wallet idiom):
    // its credentials are held in memory only until the
    // exchange lands them in the vault wrapper; the PKCE
    // verifier never outlives the flow and is never logged.
    private var flowClientId: String = ""
    private var flowClientSecret: String = ""
    private var flowVerifier: String = ""
    private var flowStartedAt: Long = 0L
    private var flowListener: ((String, Array<out Any?>) -> Unit)? = null
    private var flowDone: ((String) -> Unit)? = null

    private fun endFlow() {
        flowListener?.let { NovaEvents.listeners.remove(it) }
        flowListener = null
        flowClientId = ""
        flowClientSecret = ""
        flowVerifier = ""
        flowStartedAt = 0L
        flowDone = null
    }

    /**
     * Connect through Road B: open Zoom's authorize page for
     * the user's OWN app (ACTION_VIEW, the same redirect +
     * PKCE), consume the return through a one-shot,
     * state-discriminated NovaEvents listener (the Wallet
     * idiom — NovaOAuth's pending machinery cannot be reused
     * here because its exchange is secret-less by
     * construction and this road's exchange is confidential),
     * then run the door's own exchange POST with the Basic
     * header. [done] runs with the outcome text.
     */
    fun connectOwnApp(act: NovaMainActivity, clientId: String, clientSecret: String, done: (String) -> Unit) {
        val cid = clientId.trim()
        val sec = clientSecret.trim()
        if (cid.isEmpty() || sec.isEmpty()) {
            done("Both the Client ID and the Client Secret from your own Zoom app are needed — nothing was connected.")
            return
        }
        val now = System.currentTimeMillis()
        if (flowListener != null && now - flowStartedAt < FLOW_TTL_MS) {
            done("A Zoom sign-in with your own app is already open — finish it in the browser, or wait a few minutes and try again.")
            return
        }
        endFlow()
        flowClientId = cid
        flowClientSecret = sec
        flowVerifier = newCodeVerifier()
        flowStartedAt = now
        flowDone = done
        val listenerRef = arrayOfNulls<(String, Array<out Any?>) -> Unit>(1)
        val listener: (String, Array<out Any?>) -> Unit = { event, args ->
            if (event == "oauth.result") {
                val code = args.getOrNull(0) as? String
                val state = args.getOrNull(1) as? String
                val error = args.getOrNull(2) as? String
                // STATE DISCRIMINATION (the Wallet rule): only
                // this door's state, only while this door's
                // flow is open. Anything else is never ours.
                if (state == OWNAPP_STATE && flowListener != null) {
                    NovaEvents.listeners.remove(listenerRef[0])
                    val finish = flowDone
                    val exCid = flowClientId
                    val exSec = flowClientSecret
                    val exVerifier = flowVerifier
                    endFlow()
                    when {
                        !error.isNullOrEmpty() -> {
                            NovaJournal.logAction("Zoom sign-in (own app) did not finish: $error — nothing connected", "failed")
                            finish?.invoke("Zoom sign-in did not finish: $error. Nothing was connected.")
                        }
                        code.isNullOrEmpty() -> {
                            NovaJournal.logAction("Zoom sign-in (own app) returned no code — nothing connected", "failed")
                            finish?.invoke("Zoom sign-in returned no code — nothing was connected.")
                        }
                        else -> exchangeOwnApp(code, exCid, exSec, exVerifier) { msg -> finish?.invoke(msg) }
                    }
                }
            }
        }
        listenerRef[0] = listener
        flowListener = listener
        NovaEvents.listeners.add(listener)
        val url = buildAuthorizeUrl(cid, OWNAPP_STATE, pkceChallenge(flowVerifier))
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            NovaJournal.logAction("Zoom sign-in opened (own app)", "done")
        } catch (e: Exception) {
            endFlow()
            NovaJournal.logAction("Zoom sign-in (own app) could not open", "failed")
            done("Could not open Zoom sign-in: ${e.message}")
        }
    }

    /** Road B's own exchange: form + Authorization: Basic
     *  against the returned code. On success the wrapper
     *  record (mode ownapp, the user's own credentials
     *  vault-held) is stored and the door verifies. */
    private fun exchangeOwnApp(code: String, cid: String, sec: String, verifier: String, done: (String) -> Unit) {
        Thread {
            val form = linkedMapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to REDIRECT_URI,
                "code_verifier" to verifier
            )
            val (httpCode, body) = try {
                httpFormPost(TOKEN_URL, form, buildBasicAuth(cid, sec))
            } catch (e: Exception) {
                done("Zoom sign-in failed — Zoom could not be reached: ${e.message}. Nothing was connected.")
                return@Thread
            }
            val parsed = parseExchangedToken(httpCode, body)
            if (parsed == null || parsed.at.isEmpty()) {
                NovaJournal.logAction("Zoom sign-in (own app) exchange failed (HTTP $httpCode) — nothing connected", "failed")
                done("Zoom did not accept the sign-in exchange (HTTP $httpCode) — check the Client ID and Secret from your Zoom app and try again. Nothing was connected.")
                return@Thread
            }
            // A new credential voids any earlier verification
            // until it verifies on its own.
            setVerified(false, "")
            if (!storeRecord(ZoomRecord(MODE_OWNAPP, parsed, cid, sec))) {
                done("Zoom answered, but its credential could not be encrypted on this phone — it was NOT saved. Nothing was connected.")
                return@Thread
            }
            val r = verifyBlocking()
            done(
                if (r.ok) "Connected — ${r.identity} (verified with Zoom, through your own app)"
                else "Your app's credential was saved, but verification failed: ${r.reason}"
            )
        }.start()
    }

    // ================= disconnect =================

    /**
     * Disconnect: local removal + journal, always, and never
     * waiting on the network to stop calling itself
     * disconnected. In ownapp mode the door ALSO calls
     * Zoom's revocation endpoint (POST /oauth/revoke, Basic
     * header, token in the form body — Zoom's documented
     * shape) best-effort on a worker thread. On the public
     * road there is no secret Zoom would accept for that
     * call, so none is faked: the remainder is named in
     * [PUBLIC_REVOKE_REMAINDER] and on the page.
     */
    fun disconnect() {
        val rec = liveRecord()
        if (rec != null && rec.mode == MODE_OWNAPP && rec.token.at.isNotEmpty()) {
            val at = rec.token.at
            val auth = buildBasicAuth(rec.clientId, rec.clientSecret)
            Thread {
                try {
                    httpFormPost(REVOKE_URL, mapOf("token" to at), auth)
                    NovaJournal.logAction("Zoom token revoked at Zoom (own app)", "done")
                } catch (e: Exception) {
                    NovaJournal.logAction("Zoom revoke at Zoom did not answer (own app) — the local removal stands", "failed")
                }
            }.start()
        }
        NovaVault.removeKey(SLOT)
        setVerified(false, "")
        NovaJournal.logAction("Zoom disconnected — the saved sign-in was removed from this phone", "done")
    }

    // ================= the page (T1 dispatch shape) =================

    // Own-app field drafts, held on the object so they
    // survive the refresh() re-render (the Wallet idiom).
    // Memory only — they reach the vault solely through a
    // completed exchange's wrapper record.
    private var draftClientId: String = ""
    private var draftClientSecret: String = ""
    private var pageStatus: String = ""

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "One door: Zoom. Connect it and Nova works your Zoom in chat through her zoom tool — your profile, meetings and recordings, creating and changing meetings with your approval where the tool's gates say so. Connected is shown only after Zoom itself answers and names your account. $PAID_PLAN_TEXT"
        )
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(), 13.5f, act.theme.text)
        inner.addView(status)
        if (pageStatus.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, pageStatus)
        }

        if (isConnected()) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.mutedText(act, inner, "Re-verify against Zoom right now — if the sign-in has stopped working, this page will say not-connected and why.")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with Zoom…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            val rec = liveRecord()
            NovaScreens.mutedText(
                act, inner,
                if (rec?.mode == MODE_OWNAPP) {
                    "Disconnect removes the saved sign-in from this phone and asks Zoom to revoke the token. Your own app's Client ID and Secret are removed with it."
                } else {
                    PUBLIC_REVOKE_REMAINDER
                }
            )
            NovaScreens.dangerButton(act, inner, "Disconnect Zoom (remove the saved sign-in)") {
                disconnect()
                NovaChat.surfaceNote("Zoom disconnected — the saved sign-in was removed from the vault.")
                refresh()
            }
            return
        }

        if (recordSaved()) {
            NovaScreens.section(act, inner, "Saved sign-in")
            NovaScreens.mutedText(act, inner, "A Zoom sign-in is saved but Zoom has not verified it yet — verify it here, or connect again below.")
            NovaScreens.secondaryButton(act, inner, "Verify the saved sign-in") {
                status.text = "Checking with Zoom…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
        }

        // Road A — one-tap sign-in, or its honest absence.
        NovaScreens.section(act, inner, "Connect with Zoom")
        if (hasPublicClient()) {
            NovaScreens.mutedText(act, inner, "Sign in on Zoom's own page in your browser — Zoom hands Nova a token, never your Zoom password. $VERIFICATION_PENDING_TEXT")
            NovaScreens.actionButton(act, inner, "Connect with Zoom") {
                pageStatus = "Opened Zoom sign-in in your browser — approve there, and the result lands back here."
                connectPublic(act) { msg ->
                    act.runOnUiThread {
                        pageStatus = msg
                        refresh()
                    }
                }
                refresh()
            }
        } else {
            NovaScreens.mutedText(act, inner, NOT_CONFIGURED_TEXT)
            NovaScreens.mutedText(act, inner, VERIFICATION_PENDING_TEXT)
        }

        // Road B — the user's own Zoom app, always available.
        NovaScreens.section(act, inner, "Connect with your own Zoom app")
        NovaScreens.mutedText(
            act, inner,
            "If you have a Zoom Marketplace OAuth app of your own (Develop › Build App › General app), paste its Client ID and Client Secret here. They are your own app's credentials: they are kept encrypted in the vault on this phone, used only to sign in as you, and removed when you disconnect. Add this redirect to your app's allow list: $REDIRECT_URI"
        )
        val idIn = NovaScreens.styledInput(act)
        idIn.hint = "Client ID (your Zoom app)"
        idIn.setText(draftClientId)
        idIn.setTextColor(act.theme.text)
        inner.addView(idIn)
        val secIn = NovaScreens.styledInput(act)
        secIn.hint = "Client Secret (your Zoom app)"
        secIn.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        secIn.setText(draftClientSecret)
        secIn.setTextColor(act.theme.text)
        inner.addView(secIn)
        NovaScreens.actionButton(act, inner, "Connect with my own app") {
            draftClientId = idIn.text.toString()
            draftClientSecret = secIn.text.toString()
            pageStatus = "Opened Zoom sign-in in your browser — approve there, and the result lands back here."
            connectOwnApp(act, draftClientId, draftClientSecret) { msg ->
                act.runOnUiThread {
                    pageStatus = msg
                    // The drafts have done their job either way:
                    // on success they live in the vault wrapper;
                    // they are never kept as page state beyond it.
                    draftClientSecret = ""
                    refresh()
                }
            }
            refresh()
        }
        if (recordSaved()) {
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.dangerButton(act, inner, "Remove the saved sign-in") {
                disconnect()
                refresh()
            }
        }
    }
}
