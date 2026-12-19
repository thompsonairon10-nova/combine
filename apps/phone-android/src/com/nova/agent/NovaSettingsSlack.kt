package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * NovaSettingsSlack — vc206 (Section C): the Slack door, in
 * the connect-door pattern (a pasted credential, verified live,
 * Connected only when the service itself names the account).
 *
 * Slack's developer road for a personal connection is an
 * app the owner creates in his own Slack workspace
 * (api.slack.com/apps), installs there, and whose OAuth
 * token he pastes here — a User token (xoxp-…) acts as him;
 * a Bot token (xoxb-…) acts as the app. The token is stored
 * as the platform's token record in her vault and verified
 * against Slack's own auth.test before Connected is ever
 * claimed. What the token can do is what its install scopes
 * allow — the page says so, and a scope refusal from Slack
 * is reported as Slack's answer, never dressed as success.
 */
object NovaSettingsSlack {

    const val SLOT = "slack"
    const val KEY_VERIFIED = "slackVerified"
    const val KEY_IDENTITY = "slackIdentity"
    const val AUTH_TEST_URL = "https://slack.com/api/auth.test"

    const val DISCONNECT_NOTE =
        "Removed from this phone; to revoke at Slack itself, uninstall or reconfigure the app in your Slack workspace's app settings."

    data class VerifyResult(val ok: Boolean, val identity: String, val reason: String)

    // ---------- the pure verify parser (fixture-driven) ----------

    /** Slack's auth.test truth: ok:true AND a named user /
     *  team. Slack answers HTTP 200 with ok:false for a dead
     *  token — the body's ok is the truth, not the status. */
    fun parseVerifyResponse(code: Int, body: String): VerifyResult {
        if (code !in 200..299) {
            return VerifyResult(false, "", "Slack answered HTTP $code — the token was not accepted.")
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return VerifyResult(false, "", "Slack answered, but the response could not be read — not connected.")
        }
        if (!root.optBoolean("ok", false)) {
            val err = root.optString("error", "").trim()
            return VerifyResult(false, "", if (err.isNotEmpty()) "Slack refused the token: $err — not connected." else "Slack refused the token — not connected.")
        }
        val user = root.optString("user", "").trim()
        val team = root.optString("team", "").trim()
        if (user.isEmpty() && team.isEmpty()) {
            return VerifyResult(false, "", "Slack answered, but the response named no account — not connected.")
        }
        val named = when {
            user.isNotEmpty() && team.isNotEmpty() -> "$user @ $team"
            user.isNotEmpty() -> user
            else -> team
        }
        return VerifyResult(true, named, "")
    }

    // ---------- live state (the platform's derivation) ----------

    fun credentialSaved(): Boolean = try {
        NovaConnectorDoor.decodeRecord(NovaVault.plainKey(SLOT)) != null
    } catch (e: Exception) {
        false
    }

    fun verifiedFlag(): Boolean = try {
        NovaStore.isLoaded() && NovaStore.settings().optBoolean(KEY_VERIFIED, false)
    } catch (e: Exception) {
        false
    }

    fun doorState(credentialSaved: Boolean, verified: Boolean): String =
        NovaConnectorDoor.doorState(credentialSaved, verified)

    fun doorState(): String = doorState(credentialSaved(), verifiedFlag())

    fun isConnected(): Boolean = doorState() == "CONNECTED"

    fun verifiedIdentity(): String = try {
        if (NovaStore.isLoaded()) NovaStore.settings().optString(KEY_IDENTITY, "") else ""
    } catch (e: Exception) {
        ""
    }

    fun statusText(): String = when {
        isConnected() -> {
            val id = verifiedIdentity()
            if (id.isNotEmpty()) "Connected — $id (verified with Slack)" else "Connected — verified with Slack"
        }
        credentialSaved() -> "Token saved — not verified yet"
        else -> "Not connected"
    }

    // ---------- verify + connect ----------

    fun verify(done: (VerifyResult) -> Unit) {
        Thread {
            val result = try {
                val rec = NovaConnectorDoor.decodeRecord(
                    try {
                        NovaVault.plainKey(SLOT)
                    } catch (e: Exception) {
                        ""
                    }
                )
                if (rec == null) {
                    VerifyResult(false, "", "No Slack token is saved on this phone.")
                } else {
                    val (code, body) = ConnectorHttp.postForm(AUTH_TEST_URL, emptyMap(), mapOf("Authorization" to "Bearer ${rec.at}"))
                    parseVerifyResponse(code, body)
                }
            } catch (e: Exception) {
                VerifyResult(false, "", "Slack could not be reached: ${e.message}")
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
            }
            NovaJournal.logAction(
                if (result.ok) "Slack connected (verified — the service named the account)" else "Slack verification failed: ${result.reason}",
                if (result.ok) "done" else "failed"
            )
            done(result)
        }.start()
    }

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
        else VerifyResult(false, "", "Slack could not be reached in time.")
    }

    /** The one connect driver: store the pasted token as the
     *  platform record, then verify — saving connects
     *  nothing until Slack answers. */
    fun connectWithToken(token: String, done: (VerifyResult) -> Unit) {
        val clean = token.trim()
        if (clean.isEmpty()) {
            done(VerifyResult(false, "", "No token was pasted — nothing was saved."))
            return
        }
        val stored = try {
            NovaVault.storeKey(SLOT, NovaConnectorDoor.encodeRecord(TokenRecord(at = clean)))
        } catch (e: Exception) {
            false
        }
        if (!stored) {
            done(VerifyResult(false, "", "The token could not be encrypted on this phone — it was NOT saved."))
            return
        }
        verify(done)
    }

    fun disconnect() {
        NovaVault.removeKey(SLOT)
        try {
            val s = NovaStore.settings()
            s.put(KEY_VERIFIED, false)
            s.put(KEY_IDENTITY, "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        NovaJournal.logAction("Slack disconnected — the saved token was removed from this phone ($DISCONNECT_NOTE)", "done")
    }

    /** The live token for a tool call (no refresh road —
     *  Slack app tokens do not expire on a clock). */
    fun liveToken(): String? = try {
        NovaConnectorDoor.decodeRecord(NovaVault.plainKey(SLOT))?.at
    } catch (e: Exception) {
        null
    }

    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = SLOT,
        title = "Slack",
        subtitle = "His Slack workspace — channels, messages and search",
        steps = listOf(
            "Create a Slack app in your workspace and install it",
            "Paste its OAuth token",
            "Nova verifies it live with Slack"
        ),
        fields = listOf(
            FieldSpec("token", "Slack OAuth token (xoxp-… or xoxb-…)", password = true,
                hint = "From api.slack.com/apps → your app → OAuth & Permissions, after installing it to your workspace. A user token (xoxp) acts as you; a bot token (xoxb) acts as the app. Its scopes decide what Nova can read and post.")
        ),
        doorState = { doorState() },
        statusText = { statusText() },
        onConnect = { _, fields ->
            connectWithToken(fields["token"] ?: "") { r ->
                if (r.ok) NovaConnectorCard.markConnected(r.identity)
                else NovaConnectorCard.markFailed(r.reason)
            }
        }
    )

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.mutedText(
            act, inner,
            "One door: Slack — HIS workspace, through Slack's own API and an app he owns there. Create the app at api.slack.com/apps, install it to his workspace, and paste its OAuth token here: Nova verifies it live with Slack before Connected is ever shown, and works his channels through her slack tool — reading, posting and searching as far as the token's scopes allow. The token is kept only in Nova's vault on this phone."
        )
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(), 13.5f, act.theme.text)
        inner.addView(status)
        if (isConnected()) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with Slack…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, DISCONNECT_NOTE)
            NovaScreens.dangerButton(act, inner, "Disconnect Slack (remove the saved token)") {
                disconnect()
                NovaChat.surfaceNote("Slack disconnected — $DISCONNECT_NOTE")
                refresh()
            }
            return
        }
        NovaScreens.section(act, inner, "Connect")
        val input = NovaScreens.styledInput(act)
        input.hint = "Paste the Slack OAuth token (xoxp-… or xoxb-…)"
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        inner.addView(input)
        NovaScreens.actionButton(act, inner, "Save and verify") {
            status.text = "Verifying with Slack…"
            connectWithToken(input.text.toString()) { r ->
                act.runOnUiThread {
                    status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                    if (r.ok) refresh()
                }
            }
        }
    }
}
