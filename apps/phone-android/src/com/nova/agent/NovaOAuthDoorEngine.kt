package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * NovaOAuthDoorEngine — vc206 (Section C): the shared glue
 * for the OAuth connector doors, in the connect-door pattern
 * the shipped doors (NovaSettingsGithub / NovaSettingsSpotify)
 * established. Each vc206 OAuth door (YouTube, X, LinkedIn —
 * the Gmail / Google Calendar / Google Drive doors were
 * removed whole by the vc210 amendment, owner's order
 * 2026-11-30) is a named object
 * carrying its own constants, its own OAuth spec and its own
 * pure verify parser; everything that is SHAPE — the
 * tri-state derivation through NovaConnectorDoor, the
 * verified-flag discipline (Connected ONLY when the service
 * itself answers a live check and names the account; the
 * flag cleared on ANY failure), the refresh discipline, the
 * connect driver, the disconnect, the page form — lives
 * here once, so the six doors cannot drift from each other
 * or from the shipped pattern.
 *
 * The truth rule is the platform's, unchanged: a stored
 * credential is KEY_SAVED, never CONNECTED, until the
 * service answers. A door whose build carries no client
 * identifier (or, for LinkedIn, whose owner app registration
 * has not been pasted) reads NOT_CONFIGURED and launches
 * nothing — never a fake Connect.
 */
object NovaOAuthDoorEngine {

    /** The outcome of one verification response. [identity]
     *  is set only when [ok], and always comes FROM the
     *  response body. */
    data class VerifyResult(val ok: Boolean, val identity: String, val reason: String)

    /** One door's shape. [oauthSpec] is a lambda because a
     *  spec's client id is read live (the baked-clients seam,
     *  or LinkedIn's pasted app record) on every access. */
    data class DoorSpec(
        val slot: String,
        val name: String,
        val oauthSpec: () -> NovaOAuth.Spec,
        val hasClient: () -> Boolean,
        val verifyUrl: String,
        val parseVerify: (Int, String) -> VerifyResult,
        val notConfiguredText: String,
        val disconnectNote: String,
        val intro: String,
        val cardSubtitle: String,
        val cardSteps: List<String>,
        /** Extra form fields for a refresh (LinkedIn's
         *  client_secret, from the owner's vault record). */
        val refreshExtra: () -> Map<String, String> = { emptyMap() },
        /** Extra headers the verify call carries. */
        val verifyHeaders: Map<String, String> = emptyMap()
    )

    /** A provider's own plain failure message from a body,
     *  or "" — the shape every one of these services uses in
     *  some dialect (error.message / error_description /
     *  error / message). Pure. */
    fun providerMessage(body: String): String = try {
        val root = JSONObject(body)
        val err = root.optJSONObject("error")
        when {
            err != null && err.optString("message", "").isNotEmpty() -> err.optString("message", "")
            root.optString("error_description", "").isNotEmpty() -> root.optString("error_description", "")
            root.optString("error", "").isNotEmpty() && root.opt("error") is String -> root.optString("error", "")
            root.optString("message", "").isNotEmpty() -> root.optString("message", "")
            else -> ""
        }
    } catch (e: Exception) {
        ""
    }

    fun keyVerified(slot: String): String = slot + "Verified"
    fun keyIdentity(slot: String): String = slot + "Identity"

    // ---------- live state (the platform's derivation) ----------

    fun credentialSaved(spec: DoorSpec): Boolean = try {
        NovaConnectorDoor.decodeRecord(NovaVault.plainKey(spec.slot)) != null
    } catch (e: Exception) {
        false
    }

    fun verifiedFlag(spec: DoorSpec): Boolean = try {
        NovaStore.isLoaded() && NovaStore.settings().optBoolean(keyVerified(spec.slot), false)
    } catch (e: Exception) {
        false
    }

    fun doorState(spec: DoorSpec): String =
        NovaConnectorDoor.doorState(credentialSaved(spec), verifiedFlag(spec))

    fun isConnected(spec: DoorSpec): Boolean = doorState(spec) == "CONNECTED"

    fun verifiedIdentity(spec: DoorSpec): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(keyIdentity(spec.slot), "") else ""
    } catch (e: Exception) {
        ""
    }

    fun connectPlan(spec: DoorSpec): String =
        if (spec.hasClient()) "LAUNCH" else "NOT_CONFIGURED"

    fun statusText(spec: DoorSpec): String = when {
        isConnected(spec) -> {
            val id = verifiedIdentity(spec)
            if (id.isNotEmpty()) "Connected — $id (verified with ${spec.name})"
            else "Connected — verified with ${spec.name}"
        }
        credentialSaved(spec) -> "Sign-in saved — not verified yet"
        connectPlan(spec) == "NOT_CONFIGURED" -> "Not connected — ${spec.notConfiguredText}"
        else -> "Not connected"
    }

    // ---------- refresh ----------

    private fun formEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** The refresh request body, pure: grant_type +
     *  refresh_token + client_id (+ the door's extra fields,
     *  e.g. a client_secret the service's road requires). */
    fun buildRefreshBody(refreshToken: String, clientId: String, extra: Map<String, String>): String {
        val sb = StringBuilder()
        sb.append("grant_type=refresh_token")
        sb.append("&refresh_token=").append(formEncode(refreshToken))
        sb.append("&client_id=").append(formEncode(clientId))
        for ((k, v) in extra) sb.append("&").append(formEncode(k)).append("=").append(formEncode(v))
        return sb.toString()
    }

    fun refreshRecord(spec: DoorSpec, old: TokenRecord): TokenRecord? {
        val rt = old.rt
        if (rt.isNullOrBlank()) return null
        val clientId = try {
            spec.oauthSpec().clientId
        } catch (e: Exception) {
            ""
        }
        if (clientId.isBlank()) return null
        val (code, body) = try {
            ConnectorHttp.request(
                "POST", spec.oauthSpec().tokenUrl,
                buildRefreshBody(rt, clientId, spec.refreshExtra()),
                null,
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

    /** The live record for a tool call: refreshed first when
     *  expiring, through the platform. Null when no usable
     *  credential stands. */
    fun liveRecord(spec: DoorSpec): TokenRecord? = try {
        NovaConnectorDoor.liveRecord(spec.slot) { old -> refreshRecord(spec, old) }
    } catch (e: Exception) {
        null
    }

    // ---------- verification ----------

    fun verify(spec: DoorSpec, done: (VerifyResult) -> Unit) {
        Thread {
            val result = try {
                val rec = liveRecord(spec)
                if (rec == null) {
                    VerifyResult(false, "", "No ${spec.name} sign-in is saved on this phone.")
                } else {
                    val (code, body) = ConnectorHttp.get(spec.verifyUrl, rec.at, spec.verifyHeaders)
                    spec.parseVerify(code, body)
                }
            } catch (e: Exception) {
                VerifyResult(false, "", "${spec.name} could not be reached: ${e.message}")
            }
            try {
                val s = NovaStore.settings()
                if (result.ok) {
                    s.put(keyVerified(spec.slot), true)
                    s.put(keyIdentity(spec.slot), result.identity)
                } else {
                    s.put(keyVerified(spec.slot), false)
                    s.put(keyIdentity(spec.slot), "")
                }
                NovaStore.saveNow()
            } catch (e: Exception) {
            }
            NovaJournal.logAction(
                if (result.ok) "${spec.name} connected (verified — the service named the account)" else "${spec.name} verification failed: ${result.reason}",
                if (result.ok) "done" else "failed"
            )
            done(result)
        }.start()
    }

    fun verifyBlocking(spec: DoorSpec): VerifyResult {
        val latch = CountDownLatch(1)
        val box = arrayOfNulls<VerifyResult>(1)
        verify(spec) { r ->
            box[0] = r
            latch.countDown()
        }
        val answered = try {
            latch.await(45, TimeUnit.SECONDS)
        } catch (e: Exception) {
            false
        }
        return if (answered && box[0] != null) box[0]!!
        else VerifyResult(false, "", "${spec.name} could not be reached in time.")
    }

    // ---------- the connect driver ----------

    fun connect(spec: DoorSpec, act: NovaMainActivity, done: (Boolean, String) -> Unit) {
        if (connectPlan(spec) == "NOT_CONFIGURED") {
            NovaJournal.logAction("${spec.name} connect attempted with no client configured — nothing launched", "failed")
            done(false, spec.notConfiguredText)
            return
        }
        NovaOAuth.launch(act, spec.oauthSpec()) { ok, reason ->
            if (!ok) {
                done(false, reason)
            } else {
                verify(spec) { r ->
                    if (r.ok) done(true, "Connected — ${r.identity} (verified with ${spec.name})")
                    else done(false, r.reason)
                }
            }
        }
    }

    fun disconnect(spec: DoorSpec) {
        NovaVault.removeKey(spec.slot)
        try {
            val s = NovaStore.settings()
            s.put(keyVerified(spec.slot), false)
            s.put(keyIdentity(spec.slot), "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        NovaJournal.logAction("${spec.name} disconnected — the saved sign-in was removed from this phone (${spec.disconnectNote})", "done")
    }

    // ---------- the card spec ----------

    fun cardSpec(spec: DoorSpec): CardSpec = CardSpec(
        connectorId = spec.slot,
        title = spec.name,
        subtitle = spec.cardSubtitle,
        steps = spec.cardSteps,
        doorState = { doorState(spec) },
        statusText = { statusText(spec) },
        onConnect = { act, _ ->
            connect(spec, act) { ok, reason ->
                if (ok) NovaConnectorCard.markConnected(verifiedIdentity(spec))
                else NovaConnectorCard.markFailed(reason)
            }
        }
    )

    // ---------- the page (the shipped doors' form) ----------

    fun page(spec: DoorSpec, act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(act, inner, spec.intro)
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(spec), 13.5f, act.theme.text)
        inner.addView(status)

        if (isConnected(spec)) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.mutedText(act, inner, "Re-verify against ${spec.name} right now — if the sign-in has stopped working, this page will say not-connected and why.")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with ${spec.name}…"
                verify(spec) { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText(spec) else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, spec.disconnectNote)
            NovaScreens.dangerButton(act, inner, "Disconnect ${spec.name} (remove the saved sign-in)") {
                disconnect(spec)
                NovaChat.surfaceNote("${spec.name} disconnected — ${spec.disconnectNote}")
                refresh()
            }
            return
        }

        if (connectPlan(spec) == "NOT_CONFIGURED") {
            NovaScreens.section(act, inner, "Connect")
            NovaScreens.mutedText(act, inner, spec.notConfiguredText)
            return
        }

        NovaScreens.section(act, inner, "Connect")
        NovaScreens.mutedText(act, inner, "Tap Connect and ${spec.name}'s own sign-in opens in your browser — approve there, and Nova verifies the account live when you come back. Setup can also be driven in chat, on the connect card; the state above is the one state the card, this page and the Connectors door all read.")
        NovaScreens.actionButton(act, inner, "Connect") {
            status.text = "Opening ${spec.name} sign-in in your browser…"
            connect(spec, act) { ok, line ->
                act.runOnUiThread {
                    status.text = if (ok) statusText(spec) else "Not connected — $line"
                    if (ok) refresh()
                }
            }
        }
    }
}
