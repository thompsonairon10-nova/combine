package com.nova.agent

import android.text.InputType
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * NovaSettingsEmail — vc80 (charter 11g): the Settings › Email
 * page. The connect door for AgentMail — tap → connect →
 * connected, the easy-connect standard. Since vc118 this door
 * also carries the transport and the identity seam for her
 * mail tools, which live in NovaMail: the generalised Bearer
 * caller ([httpBearer]), the key accessor ([mailKey]) and the
 * verified-address truth below are what email_list /
 * email_read / email_search / email_send / email_reply /
 * email_draft ride. This page itself remains the standing
 * switch for the door — still not a compose surface:
 * composing, reading and sending happen in chat, through
 * those tools.
 *
 * The door, honestly:
 *  - vc88 (owner, 2026-11-18 13:35 + 13:43 EST): setup lives
 *    in her CHAT, on the AgentMail connect card
 *    (NovaAgentMailCard) — she drives it there. This page is
 *    the standing SWITCH: the live state (through the one
 *    [doorState] seam the card and the Connectors door also
 *    read) and the Connect/Disconnect buttons — Connect
 *    fires the chat card, Disconnect acts here. The
 *    AgentMail API key is entered on the CARD's masked field
 *    and written ONLY through NovaVault.storeKey (vault
 *    slot [SLOT]) via the shared [connectWithKey] driver.
 *    The key is never printed, never logged, never put in
 *    settings in plaintext — settings carries only the
 *    verified flag and the verified inbox address the
 *    service itself returned.
 *  - Saving a key does NOT connect anything. The page then
 *    VERIFIES: GET https://api.agentmail.to/v0/inboxes with
 *    the key as a Bearer token (the tree's HttpURLConnection
 *    idiom, as in NovaBrains.httpPost / NovaConnectors).
 *    Connected is claimed only when the service answers 2xx
 *    AND names at least one inbox; the address shown is the
 *    one the RESPONSE names, never a typed-in or assumed one.
 *  - A failed verification shows not-connected + the plain
 *    reason (HTTP status / network error / no inbox named),
 *    and the verified flag is cleared — a key that stops
 *    verifying never keeps a stale Connected face.
 *
 * The pure parser [parseVerifyResponse] is Android-free so a
 * fixture can drive the verification truth table on the host.
 *
 * T1 dispatch contract: NovaSettingsEmail.emailPage(act, inner,
 * refresh) — same shape as the sibling settings pages.
 */
object NovaSettingsEmail {

    /** Vault slot for the AgentMail API key. The coordinator
     *  adds "agentmail" -> "agentMailKey" to NovaVault.KEY_SLOTS
     *  (and the "agentMailKey" settings default) when landing;
     *  every accessor here is fail-closed until it exists. */
    const val SLOT = "agentmail"

    /** Settings key: true only after a live verification named
     *  an inbox. Never set by saving a key alone. */
    const val KEY_VERIFIED = "agentmailVerified"

    /** Settings key: the inbox address the verification
     *  response itself named (display + status only). */
    const val KEY_ADDRESS = "agentmailAddr"

    /** Settings key (vc88): the first AgentMail setup has
     *  completed — a verification has succeeded at least once.
     *  Sign-up is a first-setup event (owner, 2026-11-18
     *  13:38 EST): once this latch is set, the connect card
     *  is connect/sign-in only. Set in [verify] on success. */
    const val KEY_SETUP_DONE = "agentmailSetupDone"

    /** Settings key (vc118): how many OTHER inboxes the
     *  verification response named beyond the verified one.
     *  Display data from the response, same custody class as
     *  [KEY_ADDRESS]; set in [verify] beside it. */
    const val KEY_INBOX_COUNT = "agentmailInboxCount"

    /** Settings key (vc118): the other inbox addresses the
     *  verification response named, as a JSON array string —
     *  named as unseen by [statusText] and the page, never
     *  read or sent from in this build. */
    const val KEY_OTHER_ADDRESSES = "agentmailOtherAddrs"

    /**
     * vc88: the ONE door-state derivation — the Settings ›
     * Email page (an active switch: live state + the
     * Connect/Disconnect buttons), the Connectors door and
     * the chat setup card all read state through this seam
     * (and [statusText]), so the three surfaces can never
     * disagree. Pure: callers pass the two facts; the live
     * wrapper reads them from the vault + settings.
     * Fail-closed: a verified flag without a saved key is
     * NOT a connection.
     */
    fun doorState(keySaved: Boolean, verified: Boolean): String = when {
        keySaved && verified -> "CONNECTED"
        keySaved -> "KEY_SAVED"
        else -> "NOT_CONNECTED"
    }

    /** The live door state, from the vault + settings. */
    fun doorState(): String = doorState(keySaved(), isConnected())

    /** AgentMail API: list inboxes (the verification call). */
    const val INBOXES_URL = "https://api.agentmail.to/v0/inboxes"

    // ---------- pure verification layer (Android-free, fixture-driven) ----------

    /** The outcome of one verification response. [address] is
     *  set only when [ok] is true, and always comes FROM the
     *  response body. [reason] is the plain not-connected
     *  reason when [ok] is false. */
    data class VerifyResult(val ok: Boolean, val address: String, val reason: String)

    /** Every inbox a list-inboxes body names, in the order
     *  the response names them: [first] is the verified
     *  address of record; [others] are the account's other
     *  inboxes — recorded so they can be named as unseen,
     *  never silently absent (vc118, Track B §5). */
    data class InboxList(val addresses: List<String>) {
        val first: String get() = addresses.firstOrNull() ?: ""
        val others: List<String> get() = if (addresses.size > 1) addresses.drop(1) else emptyList()
        val otherCount: Int get() = others.size
    }

    /** Parse a list-inboxes body into every named inbox:
     *  an "inboxes" array (or a "data" array, or a bare
     *  top-level array) of objects carrying "address" /
     *  "email" / "name", or a single-inbox object shape.
     *  Duplicates collapse, order is kept. Android-free. */
    fun parseInboxList(body: String): InboxList {
        val out = mutableListOf<String>()
        fun collect(o: JSONObject) {
            for (k in listOf("address", "email", "name")) {
                val v = o.optString(k, "")
                if (v.contains("@")) {
                    if (v !in out) out.add(v)
                    return
                }
            }
        }
        val trimmed = body.trimStart()
        if (trimmed.startsWith("[")) {
            val arr = try { JSONArray(body) } catch (e: Exception) { null }
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { collect(it) }
                }
            }
            return InboxList(out)
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return InboxList(out)
        }
        val arr: JSONArray? = when {
            root.has("inboxes") -> root.optJSONArray("inboxes")
            root.has("data") -> root.optJSONArray("data")
            else -> null
        }
        if (arr != null) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { collect(it) }
            }
            return InboxList(out)
        }
        // A single-inbox object shape.
        collect(root)
        return InboxList(out)
    }

    /** First inbox address named anywhere in a list-inboxes
     *  body — the verify path's extraction over
     *  [parseInboxList]. "" when the body names none. */
    fun firstInboxAddress(body: String): String = parseInboxList(body).first

    /**
     * The verification truth table, pure: connected ONLY on a
     * 2xx whose body names an inbox address. Everything else
     * is not-connected with a plain reason — an HTTP error
     * status, an unparseable body, or a 2xx that names no
     * inbox (a key the service accepts for nothing is not a
     * connection).
     */
    fun parseVerifyResponse(code: Int, body: String): VerifyResult {
        if (code !in 200..299) {
            return VerifyResult(false, "", "AgentMail answered HTTP $code — the key was not accepted.")
        }
        val address = firstInboxAddress(body)
        if (address.isEmpty()) {
            return VerifyResult(false, "", "AgentMail answered, but the response named no inbox — not connected.")
        }
        return VerifyResult(true, address, "")
    }

    // ---------- live state ----------

    /** A key is saved in the vault slot (presence only — the
     *  stored enc1: token; the value is never read for state). */
    fun keySaved(): Boolean = try {
        NovaVault.storedKey(SLOT).isNotEmpty()
    } catch (e: Exception) {
        false
    }

    /** Connected means: key saved AND a live verification has
     *  named an inbox (the flag only [verify] sets). */
    fun isConnected(): Boolean = try {
        keySaved() && NovaStore.isLoaded() && NovaStore.settings().optBoolean(KEY_VERIFIED, false)
    } catch (e: Exception) {
        false
    }

    /** The verified inbox address, as the service named it. */
    fun verifiedAddress(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_ADDRESS, "") else ""
    } catch (e: Exception) {
        ""
    }

    /** vc118: the AgentMail key for the mail tools, read
     *  through the door — the vault slot name appears in
     *  exactly this one file, so NovaMail never names it. */
    fun mailKey(): String = try {
        NovaVault.plainKey(SLOT)
    } catch (e: Exception) {
        ""
    }

    /** vc118: the account's other inbox addresses, as the
     *  last successful verification recorded them. */
    fun otherAddresses(): List<String> = try {
        if (!NovaStore.isLoaded()) {
            emptyList()
        } else {
            val raw = NovaStore.settings().optString(KEY_OTHER_ADDRESSES, "")
            if (raw.isEmpty()) {
                emptyList()
            } else {
                val arr = JSONArray(raw)
                val out = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "")
                    if (v.isNotEmpty()) out.add(v)
                }
                out
            }
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** vc118: how many other inboxes the account holds, as
     *  recorded at verification (the recorded count wins;
     *  the recorded addresses are its fallback). */
    fun otherInboxCount(): Int = try {
        if (NovaStore.isLoaded()) {
            val n = NovaStore.settings().optInt(KEY_INBOX_COUNT, -1)
            if (n >= 0) n else otherAddresses().size
        } else {
            0
        }
    } catch (e: Exception) {
        0
    }

    /** vc118: the multi-inbox honesty line (Track B §5's
     *  wording), or "" when the account holds no other
     *  inbox — the others are named as unseen, never
     *  silently absent, never falsely covered. */
    fun otherInboxesNote(): String {
        val others = otherAddresses()
        val n = otherInboxCount()
        if (n <= 0 || others.isEmpty()) return ""
        return "This account also holds $n other inbox(es) — ${others.joinToString(", ")} — which Nova does not read or send from in this build."
    }

    /** The tile/page status line, computed live — the same
     *  wording the Connectors tile lambda uses. */
    fun statusText(): String = when {
        isConnected() -> {
            val a = verifiedAddress()
            val base = if (a.isNotEmpty()) "Connected — $a (verified with AgentMail)"
            else "Connected — verified with AgentMail"
            val note = otherInboxesNote()
            if (note.isEmpty()) base else "$base. $note"
        }
        keySaved() -> "Key saved (••••${NovaVault.keyLast4(SLOT)}) — not verified yet"
        else -> "Not connected"
    }

    // ---------- verification call (tree HTTP idiom) ----------

    /** One blocking HTTPS call with a Bearer key — the
     *  HttpURLConnection shape NovaBrains / NovaConnectors use,
     *  generalised in vc118 from the verify-only GET into the
     *  transport every AgentMail call rides (verify here, the
     *  mail tools in NovaMail). Call from a worker thread only.
     *  The key travels ONLY in the Authorization header, to
     *  AgentMail's own host. Redirect behaviour is the
     *  connection default, exactly as the verify-only caller
     *  left it. [jsonBody], when given, is written as the
     *  request body with a JSON content type. */
    fun httpBearer(method: String, url: String, key: String, jsonBody: String? = null): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Authorization", "Bearer $key")
        conn.setRequestProperty("Accept", "application/json")
        if (jsonBody != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        return code to text
    }

    /**
     * Verify the saved key against AgentMail and record the
     * outcome: on success the verified flag + the response's
     * own inbox address land in settings; on ANY failure the
     * flag is cleared (never a stale Connected). [done] runs
     * on the worker thread with the result — UI callers
     * marshal to the UI thread themselves.
     */
    fun verify(done: (VerifyResult) -> Unit) {
        Thread {
            val key = try { NovaVault.plainKey(SLOT) } catch (e: Exception) { "" }
            var inboxes: InboxList? = null
            val result = if (key.isEmpty()) {
                VerifyResult(false, "", "No AgentMail key is saved on this phone.")
            } else {
                try {
                    val (code, body) = httpBearer("GET", INBOXES_URL, key)
                    val r = parseVerifyResponse(code, body)
                    if (r.ok) inboxes = parseInboxList(body)
                    r
                } catch (e: Exception) {
                    VerifyResult(false, "", "AgentMail could not be reached: ${e.message}")
                }
            }
            try {
                val s = NovaStore.settings()
                if (result.ok) {
                    s.put(KEY_VERIFIED, true)
                    s.put(KEY_ADDRESS, result.address)
                    s.put(KEY_SETUP_DONE, true)
                    // vc118: the account's other inboxes are
                    // recorded beside the address, so they are
                    // named as unseen (never silently absent).
                    val others = inboxes?.others ?: emptyList()
                    s.put(KEY_INBOX_COUNT, inboxes?.otherCount ?: 0)
                    s.put(KEY_OTHER_ADDRESSES, JSONArray(others).toString())
                } else {
                    s.put(KEY_VERIFIED, false)
                    s.put(KEY_INBOX_COUNT, 0)
                    s.put(KEY_OTHER_ADDRESSES, "[]")
                }
                NovaStore.saveNow()
            } catch (e: Exception) {
                // A store failure must not fake the result the
                // caller shows — it reports what AgentMail said.
            }
            NovaJournal.logAction(
                if (result.ok) "AgentMail connected (verified — the service named the inbox)" else "AgentMail verification failed: ${result.reason}",
                if (result.ok) "done" else "failed"
            )
            done(result)
        }.start()
    }

    /** Remove the key and every verified trace of it. */
    fun disconnect() {
        NovaVault.removeKey(SLOT)
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_ADDRESS, "")
            s.put(KEY_INBOX_COUNT, 0)
            s.put(KEY_OTHER_ADDRESSES, "[]")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        NovaJournal.logAction("AgentMail disconnected — the saved key was removed", "done")
    }

    /**
     * vc88: the ONE connect driver — the chat setup card
     * calls this, and the sequence is the page's old button
     * body, un-nested: void any earlier verification, save
     * the key to the vault (encrypted; the value is never
     * echoed, logged or stored in plaintext), then verify
     * live against AgentMail. [done] runs on the worker
     * thread (verify's contract) with the truth: a key that
     * cannot be encrypted is not saved and nothing is
     * connected; a key AgentMail rejects leaves the state
     * not-connected with its plain reason. On success the
     * first-run email door records itself done.
     */
    fun connectWithKey(rawKey: String, done: (VerifyResult) -> Unit) {
        val v = rawKey.trim()
        if (v.isEmpty()) {
            done(VerifyResult(false, "", "No key was entered — paste the AgentMail API key first."))
            return
        }
        // A new key voids any earlier verification until it
        // verifies on its own.
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_ADDRESS, "")
            s.put(KEY_INBOX_COUNT, 0)
            s.put(KEY_OTHER_ADDRESSES, "[]")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        if (!NovaVault.storeKey(SLOT, v)) {
            done(VerifyResult(false, "", "That key could not be encrypted — it was not saved, and nothing was connected."))
            return
        }
        verify { r ->
            if (r.ok) {
                try {
                    NovaFirstRun.recordOutcome(NovaFirstRun.DOOR_AGENTMAIL, NovaFirstRun.DONE)
                } catch (e: Exception) {
                    // The connection is real either way; the
                    // first-run record is bookkeeping.
                }
            }
            done(r)
        }
    }

    // ---------- the page (T1 dispatch: emailPage(act, inner, refresh)) ----------

    fun emailPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "One door: AgentMail. Connect it and Nova works that mailbox in chat through her mail tools — email_list, email_read, email_search, email_send, email_reply and email_draft (sends ask first, under Sending messages & email). This page is the standing switch for that door, not a compose surface — the reading and writing happen in chat. Setup itself happens in her chat, on the connect card; the key is encrypted in the vault, and Connected is shown only after AgentMail itself answers and names the inbox."
        )
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(), 13.5f, act.theme.text)
        inner.addView(status)

        if (isConnected()) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.mutedText(act, inner, "Re-verify against AgentMail right now — if the key has stopped working, this page will say not-connected and why.")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with AgentMail…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.dangerButton(act, inner, "Disconnect AgentMail (remove the saved key)") {
                disconnect()
                NovaChat.surfaceNote("AgentMail disconnected — the saved key was removed from the vault.")
                refresh()
            }
            return
        }

        // vc88 (owner, 2026-11-18 13:35 + 13:43 EST): this
        // page is the standing SWITCH — live state above, and
        // the Connect/Disconnect buttons here are active, not
        // a passive mirror. Setup itself lives in her chat:
        // Connect fires the AgentMail setup card there and
        // takes him to it, and she drives the flow on the card
        // (sign-in, or sign-up first at a first setup). The
        // in-page key field that stood here is REMOVED — the
        // key is entered on the card's masked field, through
        // the same connectWithKey driver.
        NovaScreens.section(act, inner, "Connect")
        NovaScreens.mutedText(act, inner, "Tap Connect and she drives the setup in chat, on a card — sign-in, or sign-up first when this is the first setup and there's no account yet. The state above is the one state the card, this page and the Connectors door all read.")
        NovaScreens.actionButton(act, inner, "Connect") {
            NovaAgentMailDoor.postCard()
            act.show("chat")
        }
        if (keySaved()) {
            NovaScreens.section(act, inner, "Saved key")
            NovaScreens.mutedText(act, inner, "A key is saved (••••${NovaVault.keyLast4(SLOT)}) but AgentMail has not verified it yet — verify it here, or replace it on the card in chat (tap Connect above; the replacement is entered on the card's masked field).")
            NovaScreens.secondaryButton(act, inner, "Verify the saved key") {
                status.text = "Checking with AgentMail…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        if (r.ok) NovaFirstRun.recordOutcome(NovaFirstRun.DOOR_AGENTMAIL, NovaFirstRun.DONE)
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.dangerButton(act, inner, "Remove the saved key") {
                disconnect()
                refresh()
            }
        }
    }
}
