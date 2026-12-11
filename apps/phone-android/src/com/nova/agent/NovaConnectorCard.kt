package com.nova.agent

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * NovaConnectorCard — vc118-B Track C0: the ONE generic
 * chat setup card for the eight connectors (track-d §2.1
 * card ruling). AgentMail's card (NovaAgentMailCard) is
 * untouched — its sign-up path is real specificity the
 * other doors do not have. This card is driven by a
 * per-connector [CardSpec] assembled from the eight doors'
 * own spec vals: title, subtitle, step copy, the masked
 * fields a pasted-credential door needs (OAuth doors need
 * none), and the door's own connect action. The card holds
 * NO truth of its own: settled cards and every phase read
 * the door's live doorState()/statusText() through the
 * spec, never a frozen claim — the NovaAgentMailDoor
 * discipline, generalised.
 *
 * Session in memory only; field drafts live only in this
 * session and are cleared on every outcome. The card joins
 * NovaPendingCards (PENDING_ID "connector-setup", kind
 * "setup", label "<Name> setup") exactly during its
 * waiting phase ("connect" — waiting on his tap or his
 * pasted values); "connecting" is her own work and is
 * never registered, and the registration clears on
 * connected / failed, re-derived after every phase change
 * so no path can drift.
 */

/** One input on a connector's setup card. [password]
 *  fields render masked; their drafts are held in session
 *  memory only and cleared on every outcome. */
data class FieldSpec(
    val key: String,
    val label: String,
    val password: Boolean = true,
    val hint: String = ""
)

/**
 * One connector's card shape, owned by its door file
 * (NovaSettings<Name>.CARD_SPEC). [doorState] /
 * [statusText] delegate to the door's one seam;
 * [detailText] is the door's live detail line for the
 * connecting phase ("" when the door has none); [onConnect]
 * is the door's own entry — OAuth launch, key-capture
 * connect driver, or app-road step — receiving the field
 * values keyed by [FieldSpec.key]. The door drives the
 * outcome back through NovaConnectorCard.markConnected /
 * markFailed.
 */
data class CardSpec(
    val connectorId: String,
    val title: String,
    val subtitle: String,
    val steps: List<String>,
    val fields: List<FieldSpec> = emptyList(),
    val connectLabel: String = "Connect",
    val doorState: () -> String,
    val statusText: () -> String,
    val detailText: () -> String = { "" },
    val onConnect: (NovaMainActivity, Map<String, String>) -> Unit
)

object NovaConnectorCard {

    /** The spec table, assembled from the eight doors' own
     *  spec vals — one entry per connector the generic card
     *  serves (AgentMail is NOT here; it keeps its own
     *  card). Assembled on first read so a door's spec val
     *  is only touched when the card machinery runs. */
    val SPECS: Map<String, CardSpec> by lazy {
        linkedMapOf(
            "github" to NovaSettingsGithub.CARD_SPEC,
            "plaid" to NovaSettingsPlaid.CARD_SPEC,
            "spotify" to NovaSettingsSpotify.CARD_SPEC,
            "dropbox" to NovaSettingsDropbox.CARD_SPEC,
            "zoom" to NovaSettingsZoom.CARD_SPEC,
            "instagram" to NovaSettingsInstagram.CARD_SPEC,
            "facebook" to NovaSettingsFacebook.CARD_SPEC,
            "messenger" to NovaSettingsMessenger.CARD_SPEC,
            // vc206 (Section C): the new doors' cards.
            // vc210 AMENDMENT (2026-11-30, owner's order):
            // the three Google doors' cards are out with
            // their doors.
            "youtube" to NovaSettingsYouTube.CARD_SPEC,
            "x" to NovaSettingsX.CARD_SPEC,
            "tiktok" to NovaSettingsTikTok.CARD_SPEC,
            "whatsapp" to NovaSettingsWhatsApp.CARD_SPEC,
            "linkedin" to NovaSettingsLinkedIn.CARD_SPEC,
            "slack" to NovaSettingsSlack.CARD_SPEC,
            "notion" to NovaSettingsNotion.CARD_SPEC
        )
    }

    fun specFor(connectorId: String): CardSpec? = try {
        SPECS[connectorId]
    } catch (e: Exception) {
        null
    }

    // ---------- session (in-memory; the persisted truth is each door's) ----------

    @Volatile var activeCardId: String = ""
    @Volatile var activeConnector: String = ""
    /** idle | connect | connecting | connected | failed */
    @Volatile var phase: String = "idle"
    @Volatile var failReason: String = ""
    // The Cabinet build (confirmation fix): the per-card
    // attempt counter — each Connect tap starts a new
    // attempt, and NovaConfirm's once-guard keys on it, so
    // a retry after a failure speaks again while one
    // attempt can never speak twice.
    @Volatile var connectAttempts: Int = 0

    /** Field drafts, by field key — session memory only,
     *  cleared on every outcome and every Connect tap
     *  (after the values are handed to the door). */
    val drafts: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()

    // ---------- pending-card registry (NovaAgentMailDoor idiom) ----------

    const val PENDING_ID = "connector-setup"

    private fun syncPendingCard() {
        val spec = activeConnector.takeIf { it.isNotEmpty() }?.let { specFor(it) }
        if (phase == "connect" && spec != null) {
            NovaPendingCards.register(PENDING_ID, "setup", "${spec.title} setup")
        } else {
            NovaPendingCards.clear(PENDING_ID)
        }
    }

    private fun refresh() {
        NovaChat.onTranscriptChanged?.invoke()
    }

    // ---------- the drive ----------

    /**
     * Fire the setup card for [connectorId] into the active
     * chat (a note carrying only the connectorCard rider —
     * {"connectorCard": {"cardId", "connectorId"}}; the
     * message carries no state). The opening phase derives
     * from the door's standing truth: CONNECTED → the
     * connected card; anything else → the connect phase.
     */
    fun postCard(connectorId: String) {
        val spec = specFor(connectorId) ?: return
        val id = novaNewId()
        activeCardId = id
        activeConnector = connectorId
        failReason = ""
        connectAttempts = 0
        drafts.clear()
        phase = if (spec.doorState() == "CONNECTED") "connected" else "connect"
        syncPendingCard()
        val lead = if (phase == "connected") {
            "${spec.title} is connected — the card below shows the standing state."
        } else {
            "Let's connect ${spec.title} — I'll drive it on this card:"
        }
        NovaChat.appendMessage(
            "note", lead,
            JSONObject().put(
                "connectorCard",
                JSONObject().put("cardId", id).put("connectorId", connectorId)
            )
        )
    }

    /** The door reports its connect leg is under way. */
    fun markConnecting() {
        phase = "connecting"
        syncPendingCard()
        refresh()
    }

    /** The door reports success (its own verify has passed
     *  — the card never claims Connected on its own). */
    fun markConnected(account: String = "") {
        drafts.clear()
        failReason = ""
        phase = "connected"
        syncPendingCard()
        // THE CONFIRMATION (the Cabinet build, Monitor
        // Episode 11): the verdict is SPOKEN in the chat,
        // once per attempt — the service and the account
        // verified live. Before this build the verdict
        // lived only in this card's re-render; the moment
        // the card stopped being the active one it fell to
        // the settled branch's muted status line and the
        // verdict survived nowhere — the fade he reported.
        // The chat is where he reads; the card still shows
        // its own state as before.
        val spec = specFor(activeConnector)
        if (spec != null) {
            NovaConfirm.postConnect(
                "connect:$activeCardId:$connectAttempts:ok",
                spec.title, account, ok = true, reason = ""
            )
        }
        refresh()
    }

    /** The door reports failure with its plain reason. */
    fun markFailed(reason: String) {
        drafts.clear()
        failReason = reason
        phase = "failed"
        syncPendingCard()
        // The failure speaks once too (Episode 11): what
        // failed + the next step, in the chat — the reason
        // the doors pass already carries its next step, or
        // NovaConfirm appends the standing one.
        val spec = specFor(activeConnector)
        if (spec != null) {
            NovaConfirm.postConnect(
                "connect:$activeCardId:$connectAttempts:fail",
                spec.title, "", ok = false, reason = reason
            )
        }
        refresh()
    }

    // ---------- the renderer ----------

    fun cardView(act: NovaMainActivity, rider: JSONObject): View {
        val t = act.theme
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.background = NovaUi.flatCard(act, 16)
        wrap.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        wrap.layoutParams = lp

        val connectorId = rider.optString("connectorId")
        val spec = specFor(connectorId)
        if (spec == null) {
            wrap.addView(NovaUi.text(act, "Connector", 14f, NovaTheme.chatInk(), bold = true))
            val v = NovaUi.text(act, "That connector is not here.", 12.5f, t.muted)
            v.setPadding(0, NovaUi.dp(act, 6), 0, 0)
            wrap.addView(v)
            return wrap
        }

        wrap.addView(NovaUi.text(act, spec.title, 14f, NovaTheme.chatInk(), bold = true))
        val sub = NovaUi.text(act, spec.subtitle, 11.5f, t.muted)
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        slp.topMargin = NovaUi.dp(act, 2)
        wrap.addView(sub, slp)

        val active = rider.optString("cardId") == activeCardId &&
            connectorId == activeConnector && phase != "idle"
        if (!active) {
            // A settled card (an old one, or after a restart):
            // the door's LIVE state — the truth, never a
            // frozen claim.
            val line = when (spec.doorState()) {
                "CONNECTED" -> spec.statusText()
                else -> "${spec.statusText()} — say “connect ${spec.title}” and I'll drive the setup here on a fresh card."
            }
            val v = NovaUi.text(act, line, 12.5f, t.muted)
            v.setPadding(0, NovaUi.dp(act, 6), 0, 0)
            wrap.addView(v)
            return wrap
        }

        // The drive's steps, visible as they happen.
        spec.steps.forEachIndexed { i, label ->
            val state = when (phase) {
                "connected" -> "done"
                "connecting" -> if (i < spec.steps.size - 1) "done" else "live"
                "failed" -> if (i < spec.steps.size - 1) "done" else "fail"
                else -> if (i == 0) "live" else "todo"
            }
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

        when (phase) {
            "connect", "failed" -> {
                if (phase == "failed") {
                    val f = NovaUi.text(act, "Not connected — $failReason", 12.5f, t.danger)
                    f.setPadding(0, NovaUi.dp(act, 6), 0, 0)
                    wrap.addView(f)
                } else {
                    val s = NovaUi.text(act, spec.statusText(), 12.5f, t.muted)
                    s.setPadding(0, NovaUi.dp(act, 6), 0, 0)
                    wrap.addView(s)
                }
                val inputs = mutableMapOf<String, EditText>()
                for (f in spec.fields) {
                    val field = NovaScreens.styledInput(act)
                    field.hint = if (f.hint.isNotEmpty()) f.hint else f.label
                    if (f.password) {
                        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    }
                    field.setSingleLine(true)
                    field.setText(drafts[f.key] ?: "")
                    field.setSelection(field.text.length)
                    field.addTextChangedListener(object : TextWatcher {
                        override fun afterTextChanged(s: Editable?) {
                            drafts[f.key] = s?.toString() ?: ""
                        }

                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    })
                    val flp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    flp.topMargin = NovaUi.dp(act, 8)
                    wrap.addView(field, flp)
                    inputs[f.key] = field
                }
                NovaScreens.actionButton(act, wrap, spec.connectLabel) {
                    val values = mutableMapOf<String, String>()
                    for (f in spec.fields) {
                        values[f.key] = inputs[f.key]?.text?.toString() ?: (drafts[f.key] ?: "")
                    }
                    for (f in spec.fields) inputs[f.key]?.setText("")
                    drafts.clear()
                    phase = "connecting"
                    connectAttempts++
                    syncPendingCard()
                    refresh()
                    spec.onConnect(act, values)
                }
            }
            "connecting" -> {
                val detail = spec.detailText()
                val line = if (detail.isNotEmpty()) detail else "Working — the steps above show where I am."
                val v = NovaUi.text(act, line, 12.5f, t.muted)
                v.setPadding(0, NovaUi.dp(act, 6), 0, 0)
                wrap.addView(v)
            }
            "connected" -> {
                val v = NovaUi.text(act, spec.statusText(), 12.5f, t.muted)
                v.setPadding(0, NovaUi.dp(act, 6), 0, 0)
                wrap.addView(v)
                // Disconnect is the Tile's disconnect lambda —
                // one function, every surface (card, page,
                // Revoke section all call the same door
                // disconnect through it).
                val tile = NovaConnectors.tile(spec.connectorId)
                if (tile?.disconnect != null) {
                    NovaScreens.dangerButton(act, wrap, "Disconnect") {
                        tile.disconnect.invoke(act)
                        drafts.clear()
                        failReason = ""
                        phase = "connect"
                        syncPendingCard()
                        refresh()
                    }
                }
            }
        }
        return wrap
    }
}
