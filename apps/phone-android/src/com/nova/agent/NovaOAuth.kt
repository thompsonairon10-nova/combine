package com.nova.agent

import android.content.Intent
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * NovaOAuth — vc118-B Track C0: the ONE generic OAuth leg
 * for the connector platform (track-d-platform.md §2.2,
 * design §4.4). The tree's redirect machinery already
 * exists (OAuthRedirect parses com.nova.agent:/oauth2redirect;
 * .MainActivity → NovaBridgeHost postbox → the NovaEvents
 * "oauth.result" broadcast, code/state/error positionally);
 * the Wallet doors are its only consumers today and no real
 * exchange ever ran on it. This file is the exchange:
 *
 *   launch → per-attempt state (+ PKCE where the service
 *   supports it) → a pending-flow record in settings (one
 *   flow at a time, globally; 5-minute TTL, the shipped
 *   Wallet precedent) → ACTION_VIEW to the system browser
 *   (there is no Custom Tab or WebView in her face, and the
 *   design keeps it that way) → the standing listener
 *   consumes ONLY a result whose state equals the pending
 *   record's state → worker-thread exchange at the token
 *   URL → the record lands through NovaVault.storeKey →
 *   the CALLER (the connector's door) verifies against the
 *   service before anything claims Connected.
 *
 * The client-secret decision, as platform law: this
 * scaffold is a PUBLIC-client flow — PKCE instead of a
 * secret. No client secret is ever sent, in a body or an
 * Authorization header, anywhere in this file. A service
 * that offers only a confidential flow falls back to a
 * user-issued pasted token in its door (design §4.4(C)),
 * never to a baked secret.
 *
 * The PKCE verifier lives only in the pending record and
 * is cleared on every terminal outcome; it is never logged.
 */
object NovaOAuth {

    /** One connector's OAuth shape. The values live in the
     *  connector's door file (its client id comes from
     *  NovaBakedClients — a public identifier, injected at
     *  build time, never a literal in the tree). */
    data class Spec(
        val connectorId: String,
        val clientId: String,
        val authorizeUrl: String,
        val tokenUrl: String,
        val scopes: String,
        val redirectUri: String = "com.nova.agent:/oauth2redirect",
        val extraAuthorizeParams: Map<String, String> = emptyMap(),
        val pkce: Boolean = true,
        // vc206 (Section C): extra fields for the LIVE token
        // exchange only, supplied at exchange time by the door
        // (LinkedIn's road: the client_secret of the owner's
        // own app registration, read from his vault record at
        // that moment — never baked, never in the tree, never
        // in the pure seams below: [tokenFormMap] and
        // [buildTokenBody] are untouched and still carry no
        // secret, exactly as pinned).
        val extraTokenParams: () -> Map<String, String> = { emptyMap() }
    )

    /** A parsed pending-flow record (settings key
     *  [KEY_PENDING]): which connector, the CSRF state, the
     *  PKCE verifier ("" when the flow uses no PKCE) and
     *  when the flow started. Holds no credential. */
    data class Pending(
        val connectorId: String,
        val state: String,
        val verifier: String,
        val startedAt: Long
    )

    const val KEY_PENDING = "oauthPending"

    /** The shipped flow TTL (NovaSettingsWallet's
     *  FLOW_TTL_MS precedent): a pending flow older than
     *  five minutes is dead and its return is ignored. */
    const val FLOW_TTL_MS = 300_000L

    // ---------- pure seams (Android-free apart from Base64, fixture-driven) ----------

    private fun b64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /** A fresh CSRF state: 128 bits from [rng], base64url —
     *  per attempt, compared exactly, single-use. */
    fun newState(rng: SecureRandom): String {
        val b = ByteArray(16)
        rng.nextBytes(b)
        return b64Url(b)
    }

    /**
     * A PKCE pair: the verifier is 32 random bytes as
     * base64url (43 chars, inside the 43–128 window, drawn
     * from the unreserved charset); the challenge is
     * base64url(SHA-256(verifier)) — the S256 method.
     */
    fun pkcePair(rng: SecureRandom): Pair<String, String> {
        val b = ByteArray(32)
        rng.nextBytes(b)
        val verifier = b64Url(b)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return verifier to b64Url(digest)
    }

    private fun q(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    /**
     * The authorize URL for one attempt: response_type=code,
     * client_id, redirect_uri, scope (when the spec carries
     * one), state, the PKCE pair (when [challenge] is
     * given) and the spec's extra authorize params (e.g.
     * Dropbox's token_access_type=offline). Built as a
     * string (not Uri.Builder) so the seam stays pure and
     * fixture-drivable on the host.
     */
    fun buildAuthorizeUrl(spec: Spec, state: String, challenge: String?): String {
        val params = mutableListOf<Pair<String, String>>()
        params.add("response_type" to "code")
        params.add("client_id" to spec.clientId)
        params.add("redirect_uri" to spec.redirectUri)
        if (spec.scopes.isNotEmpty()) params.add("scope" to spec.scopes)
        params.add("state" to state)
        if (challenge != null) {
            params.add("code_challenge" to challenge)
            params.add("code_challenge_method" to "S256")
        }
        for ((k, v) in spec.extraAuthorizeParams) params.add(k to v)
        val sep = if (spec.authorizeUrl.contains("?")) "&" else "?"
        return spec.authorizeUrl + sep + params.joinToString("&") { (k, v) -> "${q(k)}=${q(v)}" }
    }

    /** The token-exchange form fields, in order. Shared by
     *  [buildTokenBody] (the pinned string seam) and the
     *  live exchange (which posts this same map through
     *  ConnectorHttp.postForm), so the pinned body and the
     *  sent body cannot drift. NO secret, ever. */
    fun tokenFormMap(spec: Spec, code: String, verifier: String?): Map<String, String> {
        val m = linkedMapOf<String, String>()
        m["grant_type"] = "authorization_code"
        m["code"] = code
        m["redirect_uri"] = spec.redirectUri
        m["client_id"] = spec.clientId
        if (!verifier.isNullOrEmpty()) m["code_verifier"] = verifier
        return m
    }

    /** The token-exchange body string for (spec, code,
     *  verifier) — the form encoding of [tokenFormMap]. */
    fun buildTokenBody(spec: Spec, code: String, verifier: String?): String =
        ConnectorHttp.formEncode(tokenFormMap(spec, code, verifier))

    /**
     * Parse a pending-flow record: null on any defect (bad
     * JSON, a missing field) and null when the record is
     * older than [FLOW_TTL_MS] at [nowMs] (or stamped in the
     * future). The verifier may be "" (a no-PKCE flow); the
     * connector id and state may not be empty.
     */
    fun parsePending(rawJson: String, nowMs: Long): Pending? {
        if (rawJson.isEmpty()) return null
        val o = try {
            JSONObject(rawJson)
        } catch (e: Exception) {
            return null
        }
        val connectorId = o.optString("connectorId", "")
        val state = o.optString("state", "")
        if (connectorId.isEmpty() || state.isEmpty()) return null
        if (!o.has("startedAt")) return null
        val startedAt = try {
            o.getLong("startedAt")
        } catch (e: Exception) {
            return null
        }
        val age = nowMs - startedAt
        if (age < 0 || age > FLOW_TTL_MS) return null
        return Pending(connectorId, state, o.optString("verifier", ""), startedAt)
    }

    /** The pending record's JSON, exactly the four fields. */
    fun pendingJson(p: Pending): String = JSONObject()
        .put("connectorId", p.connectorId)
        .put("state", p.state)
        .put("verifier", p.verifier)
        .put("startedAt", p.startedAt)
        .toString()

    // ---------- live flow ----------

    /** Specs seen by [launch], by connector id — the cold
     *  return's exchange leg resolves its spec here when the
     *  process (and with it the callback) is gone but the
     *  flow's own process-lifetime registry survives; a door
     *  may also pre-register via [registerSpec]. A truly
     *  cold process with no registered spec cannot exchange
     *  (the pending record carries no token URL by design);
     *  that outcome clears the flow and journals the plain
     *  reason rather than storing anything. */
    private val specsById = java.util.concurrent.ConcurrentHashMap<String, Spec>()

    /** An extra spec resolver a door track may install for
     *  the cold-return leg (e.g. resolving from its own
     *  door constants at first touch). Defaults to the
     *  built-in resolver over the three NovaOAuth doors'
     *  OAUTH_SPEC constants (coordinator integration fix
     *  INT-2, vc118-B: no door track registered its spec,
     *  so a truly cold return could never resolve one; the
     *  lambda body runs only at cold-return time, when the
     *  door objects initialise safely). */
    @Volatile
    var specResolver: ((String) -> Spec?)? = { id ->
        when (id) {
            "spotify" -> NovaSettingsSpotify.OAUTH_SPEC
            "dropbox" -> NovaSettingsDropbox.OAUTH_SPEC
            "zoom" -> NovaSettingsZoom.OAUTH_SPEC
            else -> null
        }
    }

    fun registerSpec(spec: Spec) {
        specsById[spec.connectorId] = spec
    }

    private fun resolveSpec(connectorId: String): Spec? =
        specsById[connectorId] ?: try {
            specResolver?.invoke(connectorId)
        } catch (e: Exception) {
            null
        }

    @Volatile
    private var pendingCallback: ((Boolean, String) -> Unit)? = null

    @Volatile
    private var listenerRegistered = false

    private fun readPendingRaw(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_PENDING, "") else ""
    } catch (e: Exception) {
        ""
    }

    private fun writePending(p: Pending) {
        try {
            val s = NovaStore.settings()
            s.put(KEY_PENDING, pendingJson(p))
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    /** Clear the pending record (the verifier dies with it)
     *  and drop the in-memory callback. Called on EVERY
     *  terminal outcome — success, error, expiry, exchange
     *  failure, unresolvable cold return. */
    private fun clearPending() {
        pendingCallback = null
        try {
            val s = NovaStore.settings()
            s.put(KEY_PENDING, "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    /**
     * The standing listener, Wallet mechanics: ONE listener
     * on NovaEvents.listeners for the process lifetime,
     * consuming "oauth.result" (code, state, error —
     * positionally, as NovaBridgeHost delivers them) only
     * when a pending record exists and the result's state
     * equals the record's state. A foreign, stateless or
     * stale result is ignored and never stored. Idempotent —
     * safe to call from [launch] and from the face's
     * buildFace beside the postbox drain.
     */
    fun ensureListener() {
        if (listenerRegistered) return
        synchronized(this) {
            if (listenerRegistered) return
            val listener: (String, Array<out Any?>) -> Unit = { event, args ->
                if (event == "oauth.result") {
                    val code = args.getOrNull(0) as? String
                    val state = args.getOrNull(1) as? String
                    val error = args.getOrNull(2) as? String
                    onResult(code, state, error)
                }
            }
            NovaEvents.listeners.add(listener)
            listenerRegistered = true
        }
    }

    private fun onResult(code: String?, state: String?, error: String?) {
        val raw = readPendingRaw()
        if (raw.isEmpty()) return
        // The record's own state first (an expired record is
        // still OURS to clear; a foreign state is not ours
        // at all and the flow stays armed).
        val rec = try {
            JSONObject(raw)
        } catch (e: Exception) {
            clearPending()
            return
        }
        val recState = rec.optString("state", "")
        if (state.isNullOrEmpty() || state != recState) return
        val callback = pendingCallback
        val pending = parsePending(raw, System.currentTimeMillis())
        if (pending == null) {
            clearPending()
            callback?.invoke(false, "That sign-in took too long and expired — start it again from the setup card.")
            return
        }
        if (!error.isNullOrEmpty()) {
            clearPending()
            NovaJournal.logAction("Connector sign-in did not finish (${pending.connectorId}): $error — nothing connected", "failed")
            callback?.invoke(false, "Sign-in did not finish: $error. Nothing was connected.")
            return
        }
        if (code.isNullOrEmpty()) {
            clearPending()
            callback?.invoke(false, "Sign-in returned no code — nothing was connected.")
            return
        }
        val spec = resolveSpec(pending.connectorId)
        if (spec == null) {
            clearPending()
            NovaJournal.logAction("Connector sign-in returned (${pending.connectorId}) but its sign-in shape is not available in this process — nothing was stored; reconnect from the setup card", "failed")
            callback?.invoke(false, "Sign-in returned, but Nova could not finish the exchange in this process — reconnect from the setup card. Nothing was stored.")
            return
        }
        // Terminal for the pending record whatever the
        // exchange does: clear first (verifier single-use),
        // then exchange on a worker thread.
        clearPending()
        Thread {
            val outcome = try {
                val (httpCode, body) = ConnectorHttp.postForm(spec.tokenUrl, tokenFormMap(spec, code, pending.verifier.ifEmpty { null }) + spec.extraTokenParams())
                NovaConnectorDoor.parseTokenResponse(httpCode, body, System.currentTimeMillis())
            } catch (e: Exception) {
                TokenOutcome.Err("The token exchange could not be reached: ${e.message}")
            }
            when (outcome) {
                is TokenOutcome.Err -> {
                    NovaJournal.logAction("Connector token exchange failed (${spec.connectorId}): ${outcome.reason}", "failed")
                    callback?.invoke(false, outcome.reason)
                }
                is TokenOutcome.Ok -> {
                    val stored = try {
                        NovaVault.storeKey(spec.connectorId, NovaConnectorDoor.encodeRecord(outcome.record))
                    } catch (e: Exception) {
                        false
                    }
                    if (!stored) {
                        NovaJournal.logAction("Connector token exchange answered (${spec.connectorId}) but the record could not be encrypted — NOT saved, nothing connected", "failed")
                        callback?.invoke(false, "The service answered, but its credential could not be encrypted on this phone — it was NOT saved. Nothing was connected.")
                    } else {
                        NovaJournal.logAction("Connector credential saved (${spec.connectorId}) — the door verifies it before claiming Connected", "done")
                        // Warm return: the caller (the door)
                        // now verifies. Cold return (no
                        // callback — the process restarted
                        // mid-flow): the record stands saved
                        // and UNVERIFIED; the door reads
                        // KEY_SAVED and its own verify is the
                        // next step. Verified is never touched
                        // here either way.
                        callback?.invoke(true, "")
                    }
                }
            }
        }.start()
    }

    /**
     * Start one connector's sign-in. Refuses plainly when a
     * flow is already pending (one flow at a time, globally
     * — the redirect channel is a single postbox). An
     * expired pending record is cleared and the new flow
     * proceeds. On launch the authorize URL opens in the
     * system browser via ACTION_VIEW; [onResult] fires with
     * (true, "") after the exchanged record is stored — the
     * caller then runs its own verify — or (false, plain
     * reason) with nothing stored.
     */
    fun launch(act: NovaMainActivity, spec: Spec, onResult: (Boolean, String) -> Unit) {
        ensureListener()
        registerSpec(spec)
        val now = System.currentTimeMillis()
        val existingRaw = readPendingRaw()
        if (existingRaw.isNotEmpty()) {
            val existing = parsePending(existingRaw, now)
            if (existing != null) {
                onResult(false, "A sign-in is already open — finish it in the browser, or wait a few minutes and try again.")
                return
            }
            clearPending()
        }
        val rng = SecureRandom()
        val state = newState(rng)
        var verifier = ""
        var challenge: String? = null
        if (spec.pkce) {
            val pair = pkcePair(rng)
            verifier = pair.first
            challenge = pair.second
        }
        writePending(Pending(spec.connectorId, state, verifier, now))
        pendingCallback = onResult
        val url = buildAuthorizeUrl(spec, state, challenge)
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            NovaJournal.logAction("Connector sign-in opened (${spec.connectorId})", "done")
        } catch (e: Exception) {
            clearPending()
            NovaJournal.logAction("Connector sign-in could not open (${spec.connectorId})", "failed")
            onResult(false, "Could not open the sign-in page: ${e.message}")
        }
    }
}
