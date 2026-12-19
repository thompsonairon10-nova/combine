package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * NovaSettingsPlaid — vc118-B Track C2: the Plaid (Finance)
 * connector door. Plaid is the one connector in the set that
 * is BRING-YOUR-OWN DEVELOPER ACCOUNT ONLY (design
 * INSPECTION-AND-DESIGN.md §5.2, Track E §2.4 Shape B):
 *
 *  - This connects YOUR OWN Plaid developer account. The
 *    client_id + secret pasted on the setup card are the
 *    user's own Plaid team credentials; they live only in
 *    this phone's vault (slot [SLOT]).
 *  - Nova never ships Plaid credentials. No Plaid credential
 *    is baked into the build, and the creator's Plaid account
 *    is never the road — it is excluded from the baked set
 *    by design.
 *  - Plaid here reads accounts and moves NO money. The
 *    surface is accounts, balances, transactions, identity,
 *    liabilities, investments and statements — read, refresh
 *    and disconnect. Nothing in this door or its tool can
 *    pay, move or send money anywhere.
 *
 * THE RECORD (coordinator ruling, LANE-REGISTER-B): the
 * slot's plaintext is ONE JSON record holding the developer
 * credentials AND every linked Item, packed by the bespoke
 * pure codec in this file:
 *
 *   {"v":1,"clientId","secret","env":"sandbox|production",
 *    "items":[{"at","item","inst","cursor"}]}
 *
 * ("at" = the Item's access_token, "item" = its item_id,
 * "inst" = the institution name Plaid's own responses named,
 * "cursor" = the transactions/sync cursor for that Item,
 * present once a sync has succeeded.) An undecodable record
 * or a wrong "v" reads as NO credential — the doorState seam
 * takes credentialSaved from "the record decodes", never
 * from "the field is non-empty". This supersedes Track E
 * §2.6's slot-per-Item sketch, named here so the fence can
 * carry it.
 *
 * THE VERIFY TRUTH (bespoke, per Track D §2.1 — Plaid has no
 * user token to introspect): POST
 * https://<env>.plaid.com/institutions/search with the
 * PLAID-CLIENT-ID / PLAID-SECRET headers and the documented
 * body {query, country_codes} (Plaid API reference,
 * /institutions/search — a read-only search, no side
 * effects). Connected is claimed ONLY on a 2xx whose body
 * carries an institutions array; the identity recorded is
 * "Plaid developer account (<env>)". An error body is
 * not-connected with its error_code named (INVALID_API_KEYS
 * reads as "Plaid rejected those credentials"). Saving
 * credentials connects nothing; only Plaid's own answer
 * connects, and any failed verify clears the verified flag.
 *
 * The pure layer ([encodeRecord] / [decodeRecord],
 * [parsePlaidVerify], [plaidHost], [statusLine]) is
 * Android-free so the fixture drives it on the host.
 */
object NovaSettingsPlaid {

    /** Vault slot for the packed Plaid record. The
     *  coordinator adds "plaid" -> "plaidKey" to
     *  NovaVault.KEY_SLOTS (PATCHES.md packet) when landing;
     *  every accessor here is fail-closed until it exists. */
    const val SLOT = "plaid"

    /** Settings key: true only after a live verify answered
     *  with an institutions array. Never set by saving
     *  credentials alone. */
    const val KEY_VERIFIED = "plaidVerified"

    /** Settings key: the identity the verify established —
     *  "Plaid developer account (<env>)", from the record's
     *  own env, written only by [verify] on success. */
    const val KEY_IDENTITY = "plaidIdentity"

    /** Settings key: the stable per-install client_user_id
     *  Plaid link tokens are minted for — generated once,
     *  random, carrying no personal data. */
    const val KEY_CLIENT_USER_ID = "plaidClientUserId"

    /** Settings key: the link_token of the most recent
     *  link_start, kept so link_exchange can retrieve the
     *  session's public_token via /link/token/get (the
     *  documented Hosted Link retrieval leg — see
     *  NovaToolPlaid's header). Cleared on exchange. */
    const val KEY_PENDING_LINK_TOKEN = "plaidPendingLinkToken"

    /** The only environments a URL may ever be built for. */
    val ENVS: List<String> = listOf("sandbox", "production")

    // ---------- the packed record (pure, bespoke codec) ----------

    /** One linked bank login (a Plaid Item). [cursor] is the
     *  transactions/sync cursor, "" until a sync succeeds. */
    data class PlaidItem(
        val accessToken: String,
        val itemId: String,
        val institution: String,
        val cursor: String = ""
    )

    /** The whole slot plaintext, decoded. */
    data class PlaidRecord(
        val clientId: String,
        val secret: String,
        val env: String,
        val items: List<PlaidItem>
    )

    /** Encode a record to the slot's JSON plaintext. Pure. */
    fun encodeRecord(record: PlaidRecord): String {
        val items = JSONArray()
        for (it in record.items) {
            val o = JSONObject()
                .put("at", it.accessToken)
                .put("item", it.itemId)
                .put("inst", it.institution)
            if (it.cursor.isNotEmpty()) o.put("cursor", it.cursor)
            items.put(o)
        }
        return JSONObject()
            .put("v", 1)
            .put("clientId", record.clientId)
            .put("secret", record.secret)
            .put("env", record.env)
            .put("items", items)
            .toString()
    }

    /**
     * Decode the slot's plaintext. Pure and fail-closed:
     * blank, malformed JSON, a wrong "v", a missing/blank
     * clientId or secret, or an env outside [ENVS] all read
     * as NO credential (null). Item entries missing their
     * access_token or item_id are dropped, never invented.
     */
    fun decodeRecord(raw: String): PlaidRecord? {
        if (raw.isBlank()) return null
        val root = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return null
        }
        if (root.optInt("v", -1) != 1) return null
        val clientId = root.optString("clientId", "")
        val secret = root.optString("secret", "")
        val env = root.optString("env", "")
        if (clientId.isEmpty() || secret.isEmpty()) return null
        if (env !in ENVS) return null
        val items = mutableListOf<PlaidItem>()
        val arr = root.optJSONArray("items")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val at = o.optString("at", "")
                val item = o.optString("item", "")
                if (at.isEmpty() || item.isEmpty()) continue
                items.add(
                    PlaidItem(at, item, o.optString("inst", ""), o.optString("cursor", ""))
                )
            }
        }
        return PlaidRecord(clientId, secret, env, items)
    }

    /** The record with one Item appended (or replaced, when
     *  the same item_id links again). Pure. */
    fun addItem(record: PlaidRecord, item: PlaidItem): PlaidRecord =
        record.copy(items = record.items.filter { it.itemId != item.itemId } + item)

    /** The record with one Item removed by item_id. Pure. */
    fun removeItem(record: PlaidRecord, itemId: String): PlaidRecord =
        record.copy(items = record.items.filter { it.itemId != itemId })

    /** The record with one Item's sync cursor advanced.
     *  Pure — the tool calls this ONLY after a fully
     *  successful sync, so a failed sync never moves the
     *  cursor past data nobody saw. */
    fun updateItemCursor(record: PlaidRecord, itemId: String, cursor: String): PlaidRecord =
        record.copy(items = record.items.map { if (it.itemId == itemId) it.copy(cursor = cursor) else it })

    // ---------- hosts (pure) ----------

    /** The API host for an environment, or "" for anything
     *  outside [ENVS] — an unvalidated env NEVER reaches a
     *  URL. Pure. */
    fun plaidHost(env: String): String = when (env) {
        "sandbox" -> "https://sandbox.plaid.com"
        "production" -> "https://production.plaid.com"
        else -> ""
    }

    /** A full endpoint URL, or "" when the env is invalid. Pure. */
    fun plaidUrl(env: String, path: String): String {
        val host = plaidHost(env)
        return if (host.isEmpty()) "" else host + path
    }

    /** The credential headers every Plaid call carries (the
     *  documented PLAID-CLIENT-ID / PLAID-SECRET header
     *  shape). Pure. */
    fun plaidHeaders(record: PlaidRecord): Map<String, String> = mapOf(
        "PLAID-CLIENT-ID" to record.clientId,
        "PLAID-SECRET" to record.secret
    )

    // ---------- pure verification layer (Android-free) ----------

    /** The outcome of one verification response. [identity]
     *  is set only when [ok] is true. [reason] is the plain
     *  not-connected reason when [ok] is false. Neither ever
     *  carries a credential value. */
    data class VerifyResult(val ok: Boolean, val identity: String, val reason: String)

    /** The verify call's body, exactly the documented
     *  /institutions/search shape: a name query plus
     *  country_codes (products omitted = unfiltered). Pure. */
    fun buildVerifyBody(): JSONObject = JSONObject()
        .put("query", "bank")
        .put("country_codes", JSONArray().put("US"))

    /** Plaid's error fields from a body, as (error_code,
     *  error_message) — ("","") when the body names none.
     *  Pure; shared with the tool's error surface. */
    fun plaidError(body: String): Pair<String, String> = try {
        val root = JSONObject(body)
        root.optString("error_code", "") to root.optString("error_message", "")
    } catch (e: Exception) {
        "" to ""
    }

    /**
     * vc137 (fallback audit #12): the dead-Item-token
     * classifier, pure — true when a Plaid failure names
     * the Item's sign-in as the problem: the
     * ITEM_LOGIN_REQUIRED or INVALID_ACCESS_TOKEN error
     * codes, or an HTTP 401 / 403 on an Item call. The
     * Zoom door's shape is the model: a dead sign-in clears
     * the verified flag (see [clearVerifiedForRelogin]),
     * so the door falls back to KEY_SAVED and the surface
     * tells him to reconnect, instead of claiming
     * Connected while every Item read fails.
     */
    fun itemLoginRequired(code: Int, body: String): Boolean {
        if (code == 401 || code == 403) return true
        val (ec, _) = plaidError(body)
        return ec == "ITEM_LOGIN_REQUIRED" || ec == "INVALID_ACCESS_TOKEN"
    }

    /** Clear the verified flag + identity (the record and
     *  its credentials stay saved): the door state falls
     *  back to KEY_SAVED until a fresh verify answers. */
    fun clearVerifiedForRelogin() {
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_IDENTITY, "")
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A store failure never fakes the tool result.
        }
    }

    /** A Plaid failure as one plain line naming the
     *  error_code and error_message the body carried. Pure. */
    fun plaidErrorText(code: Int, body: String): String {
        val (ec, em) = plaidError(body)
        return when {
            ec.isNotEmpty() && em.isNotEmpty() -> "Plaid answered HTTP $code — $ec: $em"
            ec.isNotEmpty() -> "Plaid answered HTTP $code — $ec"
            em.isNotEmpty() -> "Plaid answered HTTP $code — $em"
            else -> "Plaid answered HTTP $code"
        }
    }

    /**
     * The verification truth table, pure: connected ONLY on
     * a 2xx whose body carries an institutions array. An
     * error body is not-connected with the error_code named
     * — INVALID_API_KEYS reads as "Plaid rejected those
     * credentials"; a 5xx reads as Plaid's service having a
     * problem; a 2xx with no institutions array (or a body
     * that cannot be read) is not a connection.
     */
    fun parsePlaidVerify(code: Int, body: String, env: String): VerifyResult {
        if (code in 200..299) {
            val root = try {
                JSONObject(body)
            } catch (e: Exception) {
                return VerifyResult(false, "", "Plaid answered, but the response could not be read — not connected.")
            }
            if (root.optJSONArray("institutions") == null) {
                return VerifyResult(false, "", "Plaid answered, but the response named no institutions — not connected.")
            }
            return VerifyResult(true, "Plaid developer account ($env)", "")
        }
        val (ec, em) = plaidError(body)
        if (ec == "INVALID_API_KEYS") {
            return VerifyResult(false, "", "Plaid rejected those credentials (INVALID_API_KEYS) — check the client ID and secret in your Plaid dashboard and try again.")
        }
        if (code >= 500) {
            val named = if (ec.isNotEmpty()) " ($ec)" else ""
            return VerifyResult(false, "", "Plaid answered HTTP $code$named — its service had a problem; try again later.")
        }
        if (ec.isNotEmpty()) {
            val detail = if (em.isNotEmpty()) "$ec: $em" else ec
            return VerifyResult(false, "", "Plaid answered HTTP $code — $detail.")
        }
        return VerifyResult(false, "", "Plaid answered HTTP $code — not connected.")
    }

    // ---------- live state ----------

    /** The saved record, decoded — null when nothing usable
     *  is saved (no value, or a value the codec refuses). */
    fun savedRecord(): PlaidRecord? = try {
        decodeRecord(NovaVault.plainKey(SLOT))
    } catch (e: Exception) {
        null
    }

    /** A credential is saved exactly when the record
     *  decodes (the ruling above — never mere presence). */
    fun credentialSaved(): Boolean = savedRecord() != null

    /** The verified flag [verify] alone sets. */
    fun verifiedFlag(): Boolean = try {
        NovaStore.isLoaded() && NovaStore.settings().optBoolean(KEY_VERIFIED, false)
    } catch (e: Exception) {
        false
    }

    /** Connected means: the record decodes AND a live
     *  verification has answered (the platform seam over the
     *  same two facts). */
    fun isConnected(): Boolean = credentialSaved() && verifiedFlag()

    /** The ONE door-state derivation (the C0 platform seam):
     *  credentialSaved = the record decodes; CONNECTED only
     *  from [verify]. */
    fun doorState(): String = NovaConnectorDoor.doorState(credentialSaved(), isConnected())

    /** The verified identity, as [verify] recorded it. */
    fun verifiedIdentity(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_IDENTITY, "") else ""
    } catch (e: Exception) {
        ""
    }

    /** The status line's pure shape — the fixture pins that
     *  no shape of it can carry a credential: it is built
     *  only from the state, the verified identity (env
     *  only) and the Item count. */
    fun statusLine(state: String, identity: String, itemCount: Int): String = when (state) {
        "CONNECTED" -> {
            val base = if (identity.isNotEmpty()) "Connected — $identity (verified with Plaid)"
            else "Connected — verified with Plaid"
            when (itemCount) {
                0 -> "$base. No bank is linked yet — link one with the plaid tool's link_start operation."
                1 -> "$base. 1 bank linked."
                else -> "$base. $itemCount banks linked."
            }
        }
        "KEY_SAVED" -> "Plaid credentials saved — not verified yet"
        else -> "Not connected"
    }

    /** The tile/page status line, computed live. */
    fun statusText(): String {
        val rec = savedRecord()
        return statusLine(doorState(), verifiedIdentity(), rec?.items?.size ?: 0)
    }

    /** Persist a record through the vault (fail-closed: a
     *  record that cannot be encrypted is not saved). The
     *  tool's Item/cursor writes ride this one seam, so the
     *  slot name lives in exactly this file. */
    fun saveRecord(record: PlaidRecord): Boolean = try {
        NovaVault.storeKey(SLOT, encodeRecord(record))
    } catch (e: Exception) {
        false
    }

    /** The stable per-install client_user_id for link
     *  tokens: generated once (random UUID — no personal
     *  data), then read back forever. */
    fun plaidClientUserId(): String {
        try {
            if (NovaStore.isLoaded()) {
                val s = NovaStore.settings()
                val existing = s.optString(KEY_CLIENT_USER_ID, "")
                if (existing.isNotEmpty()) return existing
                val fresh = UUID.randomUUID().toString()
                s.put(KEY_CLIENT_USER_ID, fresh)
                NovaStore.saveNow()
                return fresh
            }
        } catch (e: Exception) {
        }
        return UUID.randomUUID().toString()
    }

    /** The pending link_token from the latest link_start
     *  ("" when none is outstanding). */
    fun pendingLinkToken(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_PENDING_LINK_TOKEN, "") else ""
    } catch (e: Exception) {
        ""
    }

    fun setPendingLinkToken(token: String) {
        try {
            val s = NovaStore.settings()
            s.put(KEY_PENDING_LINK_TOKEN, token)
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    // ---------- verification call (platform transport) ----------

    /**
     * Verify the saved credentials against Plaid and record
     * the outcome: on success the verified flag + the
     * identity land in settings; on ANY failure the flag is
     * cleared (never a stale Connected). Worker-thread;
     * [done] runs on that thread with the result.
     */
    fun verify(done: (VerifyResult) -> Unit) {
        Thread {
            val record = savedRecord()
            val result = if (record == null) {
                VerifyResult(false, "", "No Plaid credentials are saved on this phone.")
            } else {
                try {
                    val (code, body) = ConnectorHttp.postJson(
                        plaidUrl(record.env, "/institutions/search"),
                        buildVerifyBody().toString(),
                        null,
                        plaidHeaders(record)
                    )
                    parsePlaidVerify(code, body, record.env)
                } catch (e: Exception) {
                    VerifyResult(false, "", "Plaid could not be reached: ${e.message ?: e.javaClass.simpleName}")
                }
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
                // caller shows — it reports what Plaid said.
            }
            NovaJournal.logAction(
                if (result.ok) "Plaid connected (verified — Plaid answered the institutions search)" else "Plaid verification failed: ${result.reason}",
                if (result.ok) "done" else "failed"
            )
            done(result)
        }.start()
    }

    /**
     * The ONE connect driver — the setup card calls this:
     * trim → validate the env (only sandbox / production
     * ever proceed) → void any earlier verification → store
     * the packed record in the vault (fail-closed) → verify
     * live. A credential Plaid rejects leaves the state
     * not-connected with its plain reason.
     */
    fun connectWithCreds(clientId: String, secret: String, env: String, done: (VerifyResult) -> Unit = {}) {
        val cid = clientId.trim()
        val sec = secret.trim()
        val e = env.trim().lowercase()
        if (cid.isEmpty() || sec.isEmpty()) {
            done(VerifyResult(false, "", "No credentials were entered — paste your Plaid client ID and secret first."))
            return
        }
        if (e !in ENVS) {
            done(VerifyResult(false, "", "The environment must be sandbox or production — \"$env\" is neither, and nothing was saved."))
            return
        }
        // New credentials void any earlier verification until
        // they verify on their own.
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_IDENTITY, "")
            NovaStore.saveNow()
        } catch (ex: Exception) {
        }
        if (!saveRecord(PlaidRecord(cid, sec, e, emptyList()))) {
            done(VerifyResult(false, "", "Those credentials could not be encrypted — they were not saved, and nothing was connected."))
            return
        }
        verify(done)
    }

    /**
     * Remove the record and every verified trace of it. The
     * linked Items die with the record — that IS the local
     * disconnect. (Removing an Item AT Plaid is the plaid
     * tool's item_remove operation, done while connected;
     * this door's disconnect only clears this phone.)
     */
    fun disconnect() {
        NovaVault.removeKey(SLOT)
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_IDENTITY, "")
            s.put(KEY_PENDING_LINK_TOKEN, "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        NovaJournal.logAction("Plaid disconnected — the saved developer credentials and linked Items were removed from this phone", "done")
    }

    /** The card's live detail line: the linked banks, named
     *  from the record the verify + link legs built. */
    fun detailText(): String {
        val rec = savedRecord() ?: return ""
        if (rec.items.isEmpty()) return "Environment: ${rec.env}. No bank linked yet."
        val names = rec.items.joinToString(", ") { it.institution.ifEmpty { it.itemId } }
        return "Environment: ${rec.env}. Linked: $names."
    }

    // ---------- the setup card spec (C0 generic card) ----------

    /** The generic-card spec for this door: the card
     *  collects the three fields and hands them to
     *  [connectWithCreds] — the only save path. */
    val CARD_SPEC = CardSpec(
        connectorId = SLOT,
        title = "Plaid — Finance",
        subtitle = "Your own Plaid developer account — bank accounts, balances and transactions, read live; moves no money",
        steps = listOf(
            "This connects YOUR OWN Plaid developer account — sign up at plaid.com as a developer first if you have none.",
            "Nova never ships Plaid credentials: the client ID and secret you paste are yours, and they live only in this phone's vault.",
            "Nova verifies them live with Plaid before calling this connected — saved is not connected.",
            "Plaid here reads accounts and moves NO money."
        ),
        fields = listOf(
            FieldSpec("clientId", "Plaid client ID", password = false),
            FieldSpec("secret", "Plaid secret", password = true),
            FieldSpec("env", "Environment: sandbox or production", password = false)
        ),
        connectLabel = "Connect",
        doorState = { doorState() },
        statusText = { statusText() },
        detailText = { detailText() },
        onConnect = { _, fields ->
            connectWithCreds(
                fields["clientId"] ?: "",
                fields["secret"] ?: "",
                fields["env"] ?: ""
            ) { r ->
                if (r.ok) NovaConnectorCard.markConnected(verifiedIdentity())
                else NovaConnectorCard.markFailed(r.reason)
            }
        }
    )

    // ---------- the page (the former mail page's shape) ----------

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "This is YOUR OWN Plaid developer account. Nova never ships Plaid credentials — the client ID and secret are yours, from your own Plaid dashboard, and they live only in this phone's vault. Plaid here reads accounts and moves NO money: accounts, balances, transactions, identity, liabilities, investments and statements — read, refresh, disconnect, nothing else. Setup happens in chat, on the Plaid card; this page is the standing switch, and Connected is shown only after Plaid itself answers a live check."
        )
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(), 13.5f, act.theme.text)
        inner.addView(status)

        if (isConnected()) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.mutedText(act, inner, "Re-verify against Plaid right now — if the credentials have stopped working, this page will say not-connected and why.")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with Plaid…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, "Disconnect removes the saved credentials and every linked Item from this phone. To remove one bank AT Plaid as well, use the plaid tool's item_remove operation while connected.")
            NovaScreens.dangerButton(act, inner, "Disconnect Plaid (remove the saved credentials)") {
                disconnect()
                NovaChat.surfaceNote("Plaid disconnected — the saved credentials and linked Items were removed from this phone.")
                refresh()
            }
            return
        }

        NovaScreens.section(act, inner, "Connect")
        NovaScreens.mutedText(act, inner, "Tap Connect and she drives the setup in chat, on a card — you paste your own Plaid client ID and secret there, and she verifies them live with Plaid. The state above is the one state the card, this page and the Connectors door all read.")
        NovaScreens.actionButton(act, inner, "Connect") {
            NovaConnectorCard.postCard(SLOT)
            act.show("chat")
        }
        if (credentialSaved()) {
            NovaScreens.section(act, inner, "Saved credentials")
            NovaScreens.mutedText(act, inner, "Credentials are saved but Plaid has not verified them yet — verify them here, or replace them on the card in chat (tap Connect above).")
            NovaScreens.secondaryButton(act, inner, "Verify the saved credentials") {
                status.text = "Checking with Plaid…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.dangerButton(act, inner, "Remove the saved credentials") {
                disconnect()
                refresh()
            }
        }
    }
}
