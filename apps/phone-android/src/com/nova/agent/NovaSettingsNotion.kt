package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * NovaSettingsNotion — vc206 (Section C): the Notion door,
 * in the connect-door pattern (a pasted credential, verified
 * live, Connected only when the service itself names the
 * account).
 *
 * Notion's developer road for a personal connection is an
 * integration he creates at notion.so/my-integrations: its
 * token (ntn-… / secret_…) is pasted here, stored as the
 * platform's token record in her vault, and verified
 * against Notion's own users/me before Connected is ever
 * claimed. The integration reaches exactly the pages and
 * databases he shares with it in Notion — that sharing is
 * Notion's own gate, worked by his hand there; the page
 * says so plainly.
 */
object NovaSettingsNotion {

    const val SLOT = "notion"
    const val KEY_VERIFIED = "notionVerified"
    const val KEY_IDENTITY = "notionIdentity"
    const val ME_URL = "https://api.notion.com/v1/users/me"
    const val API_BASE = "https://api.notion.com/v1"
    const val NOTION_VERSION = "2022-06-28"

    const val DISCONNECT_NOTE =
        "Removed from this phone; to revoke at Notion itself, delete or re-key the integration at notion.so/my-integrations."

    data class VerifyResult(val ok: Boolean, val identity: String, val reason: String)

    fun apiHeaders(): Map<String, String> = mapOf("Notion-Version" to NOTION_VERSION)

    // ---------- the pure verify parser (fixture-driven) ----------

    /** Notion's users/me truth: a 2xx naming the integration
     *  (the bot user the token belongs to). */
    fun parseVerifyResponse(code: Int, body: String): VerifyResult {
        if (code !in 200..299) {
            val msg = NovaOAuthDoorEngine.providerMessage(body)
            val base = "Notion answered HTTP $code — the token was not accepted."
            return VerifyResult(false, "", if (msg.isEmpty()) base else "$base Notion said: $msg")
        }
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return VerifyResult(false, "", "Notion answered, but the response could not be read — not connected.")
        }
        val name = root.optString("name", "").trim()
        if (name.isEmpty()) {
            return VerifyResult(false, "", "Notion answered, but the response named no integration — not connected.")
        }
        return VerifyResult(true, name, "")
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
            if (id.isNotEmpty()) "Connected — integration $id (verified with Notion)" else "Connected — verified with Notion"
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
                    VerifyResult(false, "", "No Notion token is saved on this phone.")
                } else {
                    val (code, body) = ConnectorHttp.get(ME_URL, rec.at, apiHeaders())
                    parseVerifyResponse(code, body)
                }
            } catch (e: Exception) {
                VerifyResult(false, "", "Notion could not be reached: ${e.message}")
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
                if (result.ok) "Notion connected (verified — the service named the integration)" else "Notion verification failed: ${result.reason}",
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
        else VerifyResult(false, "", "Notion could not be reached in time.")
    }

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
        NovaJournal.logAction("Notion disconnected — the saved token was removed from this phone ($DISCONNECT_NOTE)", "done")
    }

    fun liveToken(): String? = try {
        NovaConnectorDoor.decodeRecord(NovaVault.plainKey(SLOT))?.at
    } catch (e: Exception) {
        null
    }

    val CARD_SPEC: CardSpec = CardSpec(
        connectorId = SLOT,
        title = "Notion",
        subtitle = "His Notion — pages and databases he shares with the integration",
        steps = listOf(
            "Create an integration at notion.so/my-integrations",
            "Paste its token, and share pages with it in Notion",
            "Nova verifies it live with Notion"
        ),
        fields = listOf(
            FieldSpec("token", "Notion integration token", password = true,
                hint = "From notion.so/my-integrations → your integration → Secrets. The integration reaches only the pages and databases you share with it in Notion itself.")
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
            "One door: Notion — HIS workspace, through Notion's own API and an integration he owns. Create it at notion.so/my-integrations, paste its token here, and share the pages and databases he wants Nova to work with the integration inside Notion — that sharing is Notion's gate and only he can open it. Nova verifies the token live before Connected is ever shown, and works the shared pages through her notion tool: searching, reading, creating and appending."
        )
        NovaScreens.section(act, inner, "Status")
        val status = NovaUi.text(act, statusText(), 13.5f, act.theme.text)
        inner.addView(status)
        if (isConnected()) {
            NovaScreens.section(act, inner, "Check again")
            NovaScreens.secondaryButton(act, inner, "Verify again") {
                status.text = "Checking with Notion…"
                verify { r ->
                    act.runOnUiThread {
                        status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                        refresh()
                    }
                }
            }
            NovaScreens.section(act, inner, "Disconnect")
            NovaScreens.mutedText(act, inner, DISCONNECT_NOTE)
            NovaScreens.dangerButton(act, inner, "Disconnect Notion (remove the saved token)") {
                disconnect()
                NovaChat.surfaceNote("Notion disconnected — $DISCONNECT_NOTE")
                refresh()
            }
            return
        }
        NovaScreens.section(act, inner, "Connect")
        val input = NovaScreens.styledInput(act)
        input.hint = "Paste the Notion integration token"
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        inner.addView(input)
        NovaScreens.actionButton(act, inner, "Save and verify") {
            status.text = "Verifying with Notion…"
            connectWithToken(input.text.toString()) { r ->
                act.runOnUiThread {
                    status.text = if (r.ok) statusText() else "Not connected — ${r.reason}"
                    if (r.ok) refresh()
                }
            }
        }
    }
}
