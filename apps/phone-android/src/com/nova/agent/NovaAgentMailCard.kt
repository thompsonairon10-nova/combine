package com.nova.agent

import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * vc88 (owner, 2026-11-18 13:35 EST + amendments 13:37 /
 * 13:38 / 13:43 EST): the AgentMail CONNECT CARD — setup
 * lives in her chat, with cards ("if they need to set it up
 * nova drives and set it up in her chat with the cards").
 * When AgentMail needs setting up — first run, the
 * not-connected state, or he asks in chat — she fires this
 * card and drives the connect from it: the card's steps show
 * the drive as it happens. The Settings › Email page is the
 * standing switch (live state + Connect/Disconnect) and the
 * Connectors door shows the same state — ONE connection
 * state (NovaSettingsEmail.doorState / statusText), three
 * surfaces; this card is where setup happens.
 *
 * The drive, honestly:
 *  - Step one is the account check. At a FIRST setup (no key
 *    saved, setup never completed) she asks the one question
 *    only he can answer — is there an account? "it have to
 *    signup" (owner, 2026-11-18 13:37 EST): if none, the card
 *    takes the SIGN-UP path; if one exists, the SIGN-IN path.
 *    The card shows which path she took as one of its steps.
 *    Sign-up is a first-setup event (owner, 2026-11-18
 *    13:38 EST): from then on the card is connect/sign-in
 *    only — the path question never returns.
 *  - Sign-in: the key goes in the card's MASKED field and
 *    straight into her secure store through
 *    NovaSettingsEmail.connectWithKey (encrypted in the
 *    vault, confirmed masked — ••••last4 — only, never
 *    echoed in chat, logs or fixtures), then she verifies
 *    live against AgentMail. Connected is claimed only when
 *    AgentMail itself answers and names the inbox; the card
 *    then names that verified inbox.
 *  - Sign-up: account creation happens on AgentMail's own
 *    page — the card opens it and names the step that is his
 *    alone if their page demands one (a code, a CAPTCHA —
 *    the standing capability walls). The moment the account
 *    exists, the same key step takes over: the key the new
 *    account issues lands in her vault through the masked
 *    field, and verification decides Connected exactly as
 *    on the sign-in path. No fake Connected anywhere: a
 *    failed verify shows the plain reason on the card.
 *
 * The card is a live view over NovaAgentMailDoor's session
 * (the NovaCards.secureTabCard pattern): the rider on the
 * note carries only the cardId; an old card whose session is
 * gone renders the standing state from NovaSettingsEmail —
 * the truth, never a frozen claim.
 */
object NovaAgentMailDoor {

    // ---------- session (in-memory; the persisted truth is NovaSettingsEmail's) ----------

    @Volatile var activeCardId: String = ""
    /** idle | path | key | signup | connecting | connected | failed */
    @Volatile var phase: String = "idle"
    /** "" until the account check resolves, then SIGNIN | SIGNUP */
    @Volatile var path: String = ""
    @Volatile var failReason: String = ""
    // The Cabinet build (confirmation fix): per-attempt
    // counter for NovaConfirm's once-guard, as on the
    // generic connector card.
    @Volatile var connectAttempts: Int = 0
    /** The masked field's in-memory draft (the secure-tab
     *  pattern: never persisted, cleared on success). */
    @Volatile var draft: String = ""

    // ---------- pure seams (Android-free, fixture-driven) ----------

    /** First setup = no key saved AND setup never completed.
     *  Pure: the live callers pass the two facts. */
    fun isFirstSetup(keySaved: Boolean, setupDone: Boolean): Boolean = !keySaved && !setupDone

    /**
     * Which path the card takes (owner, 2026-11-18 13:37 +
     * 13:38 EST): SIGN-UP only at a first setup with no
     * account; every other case — an account exists, or any
     * later setup — is SIGN-IN. "on the first time": sign-up
     * is a first-setup event, never a standing option.
     */
    fun pathFor(firstSetup: Boolean, hasAccount: Boolean): String =
        if (firstSetup && !hasAccount) "SIGNUP" else "SIGNIN"

    /**
     * The card's visible steps for (path, phase) — each row
     * is (label, state) with state done | live | fail | todo.
     * The account-check row NAMES the path taken, as the
     * owner ordered ("the card shows which path she took as
     * one of its steps"). [address] is the verified inbox
     * the service named (only the connected row uses it);
     * [keySaved] settles the key row's state on a failure
     * (saved-then-rejected vs never-saved).
     */
    fun stepRows(path: String, phase: String, address: String, keySaved: Boolean): List<Pair<String, String>> {
        val rows = mutableListOf<Pair<String, String>>()
        val accountLabel = when (path) {
            "SIGNUP" -> "Account check — no account yet: sign-up path (first setup)"
            "SIGNIN" -> "Account check — account exists: sign-in path"
            else -> "Account check — sign-in, or sign-up first?"
        }
        rows.add(accountLabel to if (path.isEmpty()) "live" else "done")
        if (path == "SIGNUP") {
            rows.add(
                "Create the account on AgentMail's page" to when (phase) {
                    "signup" -> "live"
                    "key", "connecting", "connected", "failed" -> "done"
                    else -> "todo"
                }
            )
        }
        if (path.isNotEmpty()) {
            rows.add(
                "Key saved to her secure store" to when (phase) {
                    "key" -> "live"
                    "connecting", "connected" -> "done"
                    "failed" -> if (keySaved) "done" else "fail"
                    else -> "todo"
                }
            )
            rows.add(
                "Verify with AgentMail" to when (phase) {
                    "connecting" -> "live"
                    "connected" -> "done"
                    "failed" -> "fail"
                    else -> "todo"
                }
            )
        }
        if (phase == "connected") {
            rows.add("Connected — $address" to "done")
        }
        return rows
    }

    // ---------- live state ----------

    private fun setupDone(): Boolean = try {
        NovaStore.isLoaded() && NovaStore.settings().optBoolean(NovaSettingsEmail.KEY_SETUP_DONE, false)
    } catch (e: Exception) {
        false
    }

    private fun markSetupDone() {
        try {
            val s = NovaStore.settings()
            s.put(NovaSettingsEmail.KEY_SETUP_DONE, true)
            NovaStore.saveNow()
        } catch (e: Exception) {
            // The latch is bookkeeping; the connection truth
            // lives in the vault + the verified flag.
        }
    }

    private fun refresh() {
        NovaChat.onTranscriptChanged?.invoke()
    }

    // ---------- vc88 Change 21: the one pending-card registry ----------
    //
    // The setup card joins NovaPendingCards (kind "setup",
    // label "AgentMail setup") exactly while it AWAITS HIM:
    // the path question ("path"), the sign-up step ("signup")
    // and the key step ("key") all wait on his tap or his
    // pasted key. "connecting" is transient (her own work —
    // never registered), and the card leaves the registry on
    // "connected" and on "failed" (the attempt has resolved;
    // the card stays in the thread for his next move, and a
    // fresh attempt re-registers when it returns to a waiting
    // phase). [syncPendingCard] re-derives the registration
    // from the phase after every phase change, so no path can
    // drift.

    /** The registry id for this door's one live card. */
    private const val PENDING_ID = "agentmail-setup"

    private fun syncPendingCard() {
        if (phase == "path" || phase == "key" || phase == "signup") {
            NovaPendingCards.register(PENDING_ID, "setup", "AgentMail setup")
        } else {
            NovaPendingCards.clear(PENDING_ID)
        }
    }

    /**
     * Fire the card into the active chat (a note carrying the
     * agentMailCard rider — messageView renders the card
     * under the note's words, the job-card pattern). The
     * opening phase derives from the standing truth: already
     * connected → the connected card; a saved key → the
     * sign-in key step; a first setup → the path question;
     * any later setup → the sign-in key step.
     */
    fun postCard() {
        val id = novaNewId()
        activeCardId = id
        failReason = ""
        draft = ""
        when {
            NovaSettingsEmail.isConnected() -> {
                path = "SIGNIN"
                phase = "connected"
            }
            NovaSettingsEmail.keySaved() -> {
                path = "SIGNIN"
                phase = "key"
            }
            isFirstSetup(false, setupDone()) -> {
                path = ""
                phase = "path"
            }
            else -> {
                path = "SIGNIN"
                phase = "key"
            }
        }
        syncPendingCard()
        val lead = when (phase) {
            "connected" -> "AgentMail is connected — the card below shows the standing state."
            "path" -> "Let's set up AgentMail — first, the account check:"
            else -> "Let's connect AgentMail — I'll drive it on this card:"
        }
        NovaChat.appendMessage("note", lead, JSONObject().put("agentMailCard", JSONObject().put("cardId", id)))
    }

    /** The path question's answer (first setup only). */
    fun choosePath(hasAccount: Boolean) {
        path = pathFor(isFirstSetup(NovaSettingsEmail.keySaved(), setupDone()), hasAccount)
        // He says an account exists: from now on this service
        // is sign-in only (the first-setup event has passed).
        if (hasAccount) markSetupDone()
        phase = if (path == "SIGNUP") "signup" else "key"
        syncPendingCard()
        refresh()
    }

    /** The card's Connect: the masked field's value goes
     *  through the one connect driver (vault → live verify).
     *  The draft is cleared whatever the outcome — a rejected
     *  key is re-entered, never kept. */
    fun connect(rawKey: String) {
        phase = "connecting"
        failReason = ""
        val attempt = ++connectAttempts
        syncPendingCard()
        refresh()
        NovaSettingsEmail.connectWithKey(rawKey) { r ->
            draft = ""
            if (r.ok) {
                phase = "connected"
                failReason = ""
            } else {
                phase = "failed"
                failReason = r.reason
            }
            // THE CONFIRMATION (the Cabinet build, Monitor
            // Episode 11): this card had the same fade as
            // the generic one — the verdict lived only in
            // the phase flip + refresh. It speaks once in
            // the chat now, naming the verified address.
            NovaConfirm.postConnect(
                "connect:agentmail:$attempt", "AgentMail",
                if (r.ok) NovaSettingsEmail.verifiedAddress() else "",
                r.ok, r.reason
            )
            syncPendingCard()
            refresh()
        }
    }

    /** Verify the already-saved key (the returning case). */
    fun verifySaved() {
        phase = "connecting"
        failReason = ""
        val attempt = ++connectAttempts
        syncPendingCard()
        refresh()
        NovaSettingsEmail.verify { r ->
            if (r.ok) {
                phase = "connected"
                failReason = ""
                try {
                    NovaFirstRun.recordOutcome(NovaFirstRun.DOOR_AGENTMAIL, NovaFirstRun.DONE)
                } catch (e: Exception) {
                }
            } else {
                phase = "failed"
                failReason = r.reason
            }
            // The confirmation (Episode 11): the saved-key
            // verify speaks its verdict once, like Connect.
            NovaConfirm.postConnect(
                "connect:agentmail:$attempt", "AgentMail",
                if (r.ok) NovaSettingsEmail.verifiedAddress() else "",
                r.ok, r.reason
            )
            syncPendingCard()
            refresh()
        }
    }

    /** Disconnect from the card: the same door the Settings
     *  switch uses — one state, every surface follows. */
    fun disconnect() {
        NovaSettingsEmail.disconnect()
        path = "SIGNIN"
        phase = "key"
        failReason = ""
        draft = ""
        syncPendingCard()
        refresh()
    }

    /** Open AgentMail's own page for the sign-up step (their
     *  form, their walls — the card names them). */
    fun openSignup(act: NovaMainActivity) {
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://agentmail.to")))
        } catch (e: Exception) {
            NovaChat.surfaceNote("I couldn't open agentmail.to from here — open it in your browser, create the account, then paste its API key into the card.")
        }
    }
}

/**
 * The card renderer (the job-card family chrome: a flatCard
 * surface, NovaUi.text rows, direct door calls on tap). The
 * ACTIVE card renders NovaAgentMailDoor's session — steps,
 * the masked key field, the buttons for its phase; any other
 * card (an old one, or after a restart) renders the standing
 * state from NovaSettingsEmail, which is the truth either
 * way.
 */
object NovaAgentMailCard {

    fun cardView(act: NovaMainActivity, rider: JSONObject): View {
        val t = act.theme
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.background = NovaUi.flatCard(act, 16)
        wrap.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        wrap.layoutParams = lp

        wrap.addView(NovaUi.text(act, "AgentMail", 14f, NovaTheme.chatInk(), bold = true))
        val sub = NovaUi.text(act, "Email — her own mailbox, connected through AgentMail", 11.5f, t.muted)
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        slp.topMargin = NovaUi.dp(act, 2)
        wrap.addView(sub, slp)

        val active = rider.optString("cardId") == NovaAgentMailDoor.activeCardId &&
            NovaAgentMailDoor.phase != "idle"
        if (!active) {
            // A settled card: the standing state, read live —
            // Connected names the verified inbox; anything else
            // says not connected and where setup happens.
            val line = if (NovaSettingsEmail.isConnected()) {
                "Connected — ${NovaSettingsEmail.verifiedAddress()} (verified with AgentMail)"
            } else {
                "Not connected — say “connect AgentMail” and I'll drive the setup here on a fresh card."
            }
            val v = NovaUi.text(act, line, 12.5f, t.muted)
            v.setPadding(0, NovaUi.dp(act, 6), 0, 0)
            wrap.addView(v)
            return wrap
        }

        // The drive's steps, visible as they happen.
        val address = NovaSettingsEmail.verifiedAddress()
        for ((label, state) in NovaAgentMailDoor.stepRows(
            NovaAgentMailDoor.path, NovaAgentMailDoor.phase, address, NovaSettingsEmail.keySaved()
        )) {
            val mark = when (state) {
                "done" -> "✓"
                "live" -> "…"
                "fail" -> "✕"
                else -> "·"
            }
            val row = NovaUi.text(
                act, "$mark $label", 12.5f,
                if (state == "fail") t.danger else if (state == "done") t.muted else t.text
            )
            row.setPadding(0, NovaUi.dp(act, 3), 0, 0)
            wrap.addView(row)
        }

        when (NovaAgentMailDoor.phase) {
            "path" -> {
                wrap.addView(
                    NovaUi.text(
                        act,
                        "First setup: I checked — no AgentMail key is saved on this phone and we've never connected. If you already have an AgentMail account, we sign in. If not, sign-up comes first — it only ever happens at first setup.",
                        12.5f, t.muted
                    )
                )
                NovaScreens.actionButton(act, wrap, "I have an account — sign in") {
                    NovaAgentMailDoor.choosePath(true)
                }
                NovaScreens.secondaryButton(act, wrap, "I need an account — sign up") {
                    NovaAgentMailDoor.choosePath(false)
                }
            }
            "signup" -> {
                wrap.addView(
                    NovaUi.text(
                        act,
                        "Create the account on AgentMail's own page — their form, their rules. If their page asks for a check only you can do (a code sent to you, a CAPTCHA), that one step is yours; everything on my side is ready. When the account exists, paste the API key it gives you below — it goes straight into my secure store.",
                        12.5f, t.muted
                    )
                )
                NovaScreens.secondaryButton(act, wrap, "Open AgentMail") {
                    NovaAgentMailDoor.openSignup(act)
                }
                keyField(act, wrap)
            }
            "key" -> {
                if (NovaSettingsEmail.keySaved()) {
                    wrap.addView(
                        NovaUi.text(
                            act,
                            "A key is saved (••••${NovaVault.keyLast4(NovaSettingsEmail.SLOT)}) but not verified yet — verify it, or paste a key below to replace it.",
                            12.5f, t.muted
                        )
                    )
                    NovaScreens.actionButton(act, wrap, "Verify the saved key") {
                        NovaAgentMailDoor.verifySaved()
                    }
                }
                keyField(act, wrap)
            }
            "connecting" -> {
                wrap.addView(NovaUi.text(act, "Working — the steps above show where I am.", 12.5f, t.muted))
            }
            "failed" -> {
                wrap.addView(
                    NovaUi.text(act, "Not connected — ${NovaAgentMailDoor.failReason}", 12.5f, t.danger)
                )
                if (NovaSettingsEmail.keySaved()) {
                    NovaScreens.secondaryButton(act, wrap, "Verify the saved key") {
                        NovaAgentMailDoor.verifySaved()
                    }
                }
                keyField(act, wrap)
            }
            "connected" -> {
                wrap.addView(
                    NovaUi.text(
                        act,
                        "Connected — ${NovaSettingsEmail.verifiedAddress()} (verified with AgentMail). The Settings › Email switch and the Connectors door show this same state.",
                        12.5f, t.muted
                    )
                )
                NovaScreens.dangerButton(act, wrap, "Disconnect") {
                    NovaAgentMailDoor.disconnect()
                }
            }
        }
        return wrap
    }

    /** The masked key field + Connect — the field is a
     *  password field; its draft lives only in the door's
     *  memory while the card is open, and Connect hands the
     *  value to the connect driver and nowhere else. The
     *  confirm after saving is masked (••••last4) — the
     *  status line above the field is where it shows, from
     *  NovaSettingsEmail.statusText's own wording. */
    private fun keyField(act: NovaMainActivity, wrap: LinearLayout) {
        val field = NovaScreens.styledInput(act)
        field.hint = "Paste the AgentMail API key"
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        field.setSingleLine(true)
        field.setText(NovaAgentMailDoor.draft)
        field.setSelection(field.text.length)
        field.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                NovaAgentMailDoor.draft = s?.toString() ?: ""
            }

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
        val flp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        flp.topMargin = NovaUi.dp(act, 8)
        wrap.addView(field, flp)
        NovaScreens.actionButton(act, wrap, "Connect") {
            val v = field.text.toString()
            field.setText("")
            NovaAgentMailDoor.connect(v)
        }
    }
}
