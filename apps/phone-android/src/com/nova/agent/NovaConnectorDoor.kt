package com.nova.agent

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * NovaConnectorDoor — vc118-B Track C0: the shared connector
 * PLATFORM scaffold (track-d-platform.md §2, design §4). It
 * carries everything about a connector door that is SHAPE —
 * the tri-state derivation, the vault token-record codec,
 * the shared token-endpoint response parser, the refresh
 * discipline and the synchronous HTTP transport — and
 * nothing that is TRUTH: no URL, no scope list, no claim
 * about what "connected" means for a service. Each
 * connector's verify parser and verify call stay bespoke in
 * its own door file (NovaSettings<Name>), pure and
 * fixture-driven like the former mail door's parseVerifyResponse.
 *
 * The truth rule this scaffold exists to serve (the
 * connect-door rule, generalised): a stored credential is
 * KEY_SAVED, never CONNECTED, until the service itself
 * answers a live check. Failures carry plain reasons.
 */

/** One OAuth credential record — the plaintext shape that
 *  rides inside one NovaVault slot (the vault encrypts the
 *  whole string; see the codec below). A pasted-token door
 *  stores the same record with only [at] set. The account
 *  identity is NEVER part of the record: it lives in the
 *  door's `<id>Identity` settings key, written only from a
 *  verify response. */
data class TokenRecord(
    val at: String,
    val rt: String? = null,
    val exp: Long? = null,
    val scp: String? = null,
    val tt: String? = null
)

/** The outcome of parsing one token-endpoint response. */
sealed class TokenOutcome {
    data class Ok(val record: TokenRecord) : TokenOutcome()
    data class Err(val reason: String) : TokenOutcome()
}

object NovaConnectorDoor {

    /** How close to expiry a record may run before it is
     *  treated as stale and refreshed (track-d §2.4: 60 s). */
    const val REFRESH_WINDOW_MS = 60_000L

    // ---------- the tri-state (one derivation, every door) ----------

    /**
     * The ONE door-state derivation, identical logic to
     * the former mail door's doorState — moved here so there is
     * exactly one derivation in the shipped file for the
     * connector doors, not nine copies. Pure: callers pass
     * the two facts. Fail-closed: a verified flag without a
     * saved credential is NOT_CONNECTED, never CONNECTED.
     * For OAuth doors, "credential saved" means "a record
     * DECODES" (see [decodeRecord]), not "the field is
     * non-empty" — a bare legacy value in a new slot reads
     * as no credential, never KEY_SAVED.
     */
    fun doorState(credentialSaved: Boolean, verified: Boolean): String = when {
        credentialSaved && verified -> "CONNECTED"
        credentialSaved -> "KEY_SAVED"
        else -> "NOT_CONNECTED"
    }

    // ---------- the token-record codec (pure) ----------

    /**
     * Encode a record as the design's compact JSON:
     * {"v":1,"at","rt","exp","scp","tt"} — fields absent
     * when the service did not issue them. Built field by
     * field in a fixed order (JSONObject.quote for string
     * escaping) so the encoding is byte-stable: a
     * decode→encode round-trip reproduces the same string.
     */
    fun encodeRecord(rec: TokenRecord): String {
        val sb = StringBuilder()
        sb.append("{\"v\":1")
        sb.append(",\"at\":").append(JSONObject.quote(rec.at))
        if (rec.rt != null) sb.append(",\"rt\":").append(JSONObject.quote(rec.rt))
        if (rec.exp != null) sb.append(",\"exp\":").append(rec.exp)
        if (rec.scp != null) sb.append(",\"scp\":").append(JSONObject.quote(rec.scp))
        if (rec.tt != null) sb.append(",\"tt\":").append(JSONObject.quote(rec.tt))
        sb.append("}")
        return sb.toString()
    }

    /**
     * Decode a stored record. Returns null on ANY defect —
     * bad JSON, a missing or wrong `v`, an empty `at`, a
     * field of the wrong type — because an undecodable
     * record reads as NO credential saved (the doorState
     * seam then fails closed). Unknown fields are tolerated
     * (forward compatibility); absent optional fields read
     * as null.
     */
    fun decodeRecord(raw: String): TokenRecord? {
        if (raw.isEmpty()) return null
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return null
        }
        if (!o.has("v")) return null
        val v = try {
            o.getInt("v")
        } catch (e: Exception) {
            return null
        }
        if (v != 1) return null
        val at = try {
            if (o.has("at")) o.getString("at") else ""
        } catch (e: Exception) {
            return null
        }
        if (at.isEmpty()) return null
        // Optional string fields: absent (or JSON null) reads
        // as null; present but not a string is a defect.
        fun optStr(key: String): String? {
            if (!o.has(key) || o.isNull(key)) return null
            return try {
                o.getString(key)
            } catch (e: Exception) {
                throw RecordDefect()
            }
        }
        var exp: Long? = null
        if (o.has("exp") && !o.isNull("exp")) {
            exp = try {
                o.getLong("exp")
            } catch (e: Exception) {
                return null
            }
        }
        return try {
            TokenRecord(at, optStr("rt"), exp, optStr("scp"), optStr("tt"))
        } catch (e: RecordDefect) {
            null
        }
    }

    /** Internal control flow for [decodeRecord]: one
     *  malformed optional field refuses the whole record. */
    private class RecordDefect : Exception()

    // ---------- the shared token-endpoint parser (pure) ----------

    /**
     * The RFC token-endpoint response shape shared by the
     * PKCE exchanges (Spotify / Dropbox / Zoom) and the
     * GitHub device-flow poll: on a 2xx, `access_token` is
     * required; `expires_in` (seconds) becomes the absolute
     * expiry [TokenRecord.exp] = nowMs + expires_in*1000;
     * `refresh_token` / `scope` / `token_type` are captured
     * when present. An error body (`error` /
     * `error_description`), a non-2xx, an unparseable body
     * or a missing access token is an [TokenOutcome.Err]
     * with a plain reason. Android-free, fixture-driven.
     */
    fun parseTokenResponse(code: Int, body: String, nowMs: Long): TokenOutcome {
        val o = try {
            JSONObject(body)
        } catch (e: Exception) {
            null
        }
        val err = o?.optString("error", "") ?: ""
        val errDesc = o?.optString("error_description", "") ?: ""
        if (code !in 200..299) {
            val detail = when {
                errDesc.isNotEmpty() -> errDesc
                err.isNotEmpty() -> err
                else -> ""
            }
            return TokenOutcome.Err(
                if (detail.isNotEmpty()) "The token exchange was refused (HTTP $code): $detail"
                else "The token exchange was refused (HTTP $code)."
            )
        }
        if (o == null) {
            return TokenOutcome.Err("The token exchange answered with a response that could not be read — nothing was saved.")
        }
        if (err.isNotEmpty()) {
            val detail = if (errDesc.isNotEmpty()) errDesc else err
            return TokenOutcome.Err("The token exchange was refused: $detail")
        }
        val at = o.optString("access_token", "")
        if (at.isEmpty()) {
            return TokenOutcome.Err("The token exchange answered without an access token — nothing was saved.")
        }
        var exp: Long? = null
        if (o.has("expires_in") && !o.isNull("expires_in")) {
            val secs = try {
                o.getLong("expires_in")
            } catch (e: Exception) {
                return TokenOutcome.Err("The token exchange answered with an unreadable expiry — nothing was saved.")
            }
            exp = nowMs + secs * 1000L
        }
        val rt = o.optString("refresh_token", "").ifEmpty { null }
        val scp = o.optString("scope", "").ifEmpty { null }
        val tt = o.optString("token_type", "").ifEmpty { null }
        return TokenOutcome.Ok(TokenRecord(at, rt, exp, scp, tt))
    }

    // ---------- refresh discipline ----------

    /** True when the record carries an expiry that is past,
     *  or within [REFRESH_WINDOW_MS] of [nowMs]. A record
     *  with no expiry never needs refresh. */
    fun needsRefresh(rec: TokenRecord, nowMs: Long): Boolean =
        rec.exp != null && rec.exp - nowMs <= REFRESH_WINDOW_MS

    /**
     * The live record for [slot], refreshed once when stale
     * (track-d §2.4): decode the vault value; no value or an
     * undecodable record → null; a fresh record → itself; a
     * stale record with no refresh token → null (the door
     * drops to KEY_SAVED and says sign-in has expired); a
     * stale record → [refresh] runs ONCE — on success the
     * new record is stored through NovaVault.storeKey and
     * returned, on failure null. [refresh] is the door's own
     * per-service leg (its token URL + client id live there,
     * never here). Rotation is the refresh leg's business:
     * the record it returns replaces the old one whole.
     * Call from a worker thread only.
     */
    fun liveRecord(slot: String, refresh: (TokenRecord) -> TokenRecord?): TokenRecord? {
        val raw = try {
            NovaVault.plainKey(slot)
        } catch (e: Exception) {
            return null
        }
        if (raw.isEmpty()) return null
        val rec = decodeRecord(raw) ?: return null
        if (!needsRefresh(rec, System.currentTimeMillis())) return rec
        if (rec.rt.isNullOrEmpty()) return null
        val fresh = try {
            refresh(rec)
        } catch (e: Exception) {
            null
        } ?: return null
        try {
            NovaVault.storeKey(slot, encodeRecord(fresh))
        } catch (e: Exception) {
            // The refreshed record is still returned for this
            // call; the next call re-runs the refresh.
        }
        return fresh
    }
}

/**
 * ConnectorHttp — the synchronous transport every connector
 * call rides: HttpURLConnection in the tree's idiom (the
 * connect doors' httpBearer shape), 30 s timeouts,
 * worker-thread only. Credentials travel ONLY in the
 * Authorization header a caller passes as [bearer]; nothing
 * here logs anything, ever. [callCountForTests] counts every
 * attempted call so fixtures can pin "zero network on
 * refusal" against it.
 */
object ConnectorHttp {

    @Volatile
    var callCountForTests: Int = 0

    fun get(url: String, bearer: String? = null, headers: Map<String, String> = emptyMap()): Pair<Int, String> =
        requestBytes("GET", url, null, null, bearer, headers)

    fun postJson(url: String, json: String, bearer: String? = null, headers: Map<String, String> = emptyMap()): Pair<Int, String> =
        requestBytes("POST", url, json.toByteArray(Charsets.UTF_8), "application/json", bearer, headers)

    fun postForm(url: String, form: Map<String, String>, headers: Map<String, String> = emptyMap()): Pair<Int, String> =
        requestBytes("POST", url, formEncode(form).toByteArray(Charsets.UTF_8), "application/x-www-form-urlencoded", null, headers)

    fun postBytes(url: String, bytes: ByteArray, headers: Map<String, String> = emptyMap()): Pair<Int, String> =
        requestBytes("POST", url, bytes, "application/octet-stream", null, headers)

    /**
     * The generic-method call (coordinator addendum, from
     * Track C1 — the GitHub tool's callApi rides it):
     * any method (GET / POST / PUT / PATCH / DELETE), a
     * string body when the method carries one (written as
     * UTF-8; a JSON content type is set when a body is
     * present and the caller did not name one in [headers]),
     * the bearer in the Authorization header only. Counts
     * toward [callCountForTests] like every other call, and
     * its response headers land in [lastHeaders] like every
     * other call's.
     */
    fun request(method: String, url: String, body: String?, bearer: String?, headers: Map<String, String>, timeoutMs: Int = 30_000): Pair<Int, String> =
        requestBytes(
            method, url,
            body?.toByteArray(Charsets.UTF_8),
            if (body != null) "application/json" else null,
            bearer, headers, timeoutMs
        )

    /** Response headers of the MOST RECENT call through
     *  this object, captured at response time. KEY CASING
     *  (of record): keys are LOWERCASED ("x-ratelimit-remaining",
     *  "x-ratelimit-reset", "content-type", …); a header
     *  sent more than once joins its values with ", ".
     *  Empty before the first call. Header VALUES are the
     *  server's own response metadata — no credential a
     *  caller sent ever appears here (request headers are
     *  never recorded). */
    @Volatile
    private var lastResponseHeaders: Map<String, String> = emptyMap()

    fun lastHeaders(): Map<String, String> = lastResponseHeaders

    /** application/x-www-form-urlencoded encoding of a form
     *  map, in the map's own order. Pure; shared with
     *  NovaOAuth's token-body seam so the pinned body and
     *  the sent body are the same string. */
    fun formEncode(form: Map<String, String>): String =
        form.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }

    private fun requestBytes(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        bearer: String?,
        headers: Map<String, String>,
        timeoutMs: Int = 30_000
    ): Pair<Int, String> {
        callCountForTests++
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = minOf(30_000, timeoutMs)
        conn.readTimeout = timeoutMs
        if (bearer != null) conn.setRequestProperty("Authorization", "Bearer $bearer")
        conn.setRequestProperty("Accept", "application/json")
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        if (body != null) {
            conn.doOutput = true
            if (contentType != null) conn.setRequestProperty("Content-Type", contentType)
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        // Capture the response headers for lastHeaders():
        // keys lowercased, repeats joined with ", " (the
        // casing contract documented at lastHeaders).
        val captured = LinkedHashMap<String, String>()
        try {
            for ((k, values) in conn.headerFields) {
                if (k.isNullOrEmpty() || values == null) continue
                captured[k.lowercase()] = values.joinToString(", ")
            }
        } catch (e: Exception) {
            // Headers are metadata; a capture failure never
            // fails the call itself.
        }
        lastResponseHeaders = captured
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        return code to text
    }
}
