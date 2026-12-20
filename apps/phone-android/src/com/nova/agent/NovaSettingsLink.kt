package com.nova.agent

import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * NovaSettingsLink — vc102 / v15.5.15: the Settings ›
 * Connection page. The standing switch for her connection to
 * the owner's computer, cloned from the connect doors' page
 * shape: a held status line every surface agrees on (through
 * NovaLink's one status seam), a check he can trigger, and
 * the pairing door.
 *
 * Pairing is by QR code (owner order 2026-11-19 16:00 EST):
 * the computer shows the pairing code, she scans it with
 * NovaLinkScan, and pairing completes from the scan alone —
 * he types nothing. The paste-a-code field and the
 * read-a-code-from-a-photo button on this page are the
 * RESCUE for a scan that cannot happen (camera refused,
 * glare on the screen) — the same NOVA1- code, carried
 * another way; they are not the pairing flow.
 *
 * Honest status is the standard here: this connection rides
 * his Tailscale app (she has no VPN of her own), and the pair
 * is proven only when his phone actually reaches his PC —
 * NovaLink.statusText says no more than the last check found.
 *
 * Dispatch contract: NovaSettingsLink.linkPage(act, inner,
 * refresh) — same shape as the sibling settings pages.
 *
 * BUILD 29 LEG 5 (2026-12-02): the page is stripped to
 * TWO DOORS — OpenCode link, Tailscale link — in that
 * order, and nothing else (build 30 removed the third
 * door on his order): this file now carries only the
 * Tailscale door (NovaLink's own) and the dispatch; the
 * OpenCode door renders from its own file. The header
 * doc above stands as the record of the page's earlier
 * form.
 */
object NovaSettingsLink {

    /** The last rescue-code attempt's failure reason, shown
     *  verbatim on the re-render after a failed pair (the
     *  NovaSettingsKeys in-memory status idiom: page state
     *  held on the object so it survives refresh()). */
    private var rescueMessage: String = ""

    /** What he pasted into the rescue field, kept across the
     *  refresh a failed pair triggers so he never retypes it. */
    private var rescueDraft: String = ""

    fun linkPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        // BUILD 29 LEG 5 (owner order 2026-12-02 15:19 EST)
        // stripped this page to nothing but its doors;
        // BUILD 30 (his order 2026-12-02 18:56 EST) took the
        // first door out whole: this page now holds NOTHING
        // BUT TWO DOORS — OpenCode, Tailscale. The
        // Status essay, the Rescue section, the "How this
        // connection works" essay and every explainer
        // paragraph are GONE. Each door keeps only what it
        // needs to work: its heading, ONE status line in
        // plain words, its pairing intake, its switches and
        // buttons. No door borrows another's state.
        NovaSettingsOpenCode.section(act, inner, refresh)
        tailscaleDoor(act, inner, refresh)
        if (NovaLink.paired()) {
            NovaScreens.secondaryButton(act, inner, "View / control computer") {
                openPcDisplay(act)
            }
        }
        // BUILD 150 §MCP-DOOR (owner order 2026-12-07 16:33
        // EST): the MCP server connection stands on this page
        // as a door after the OpenCode and Tailscale doors —
        // NovaSettingsMore's door, rendering the same MCP
        // servers section the Connectors page carries (one
        // list, one store; nothing of the two doors above or
        // the paired-only button moves).
        NovaSettingsMore.mcpDoorSection(act, inner, refresh)
    }

    private fun openPcDisplay(act: NovaMainActivity) {
        val host = NovaStore.settings().optString("linkHost", "").trim()
        val secret = try { NovaVault.plainKey(NovaLink.VAULT_SLOT) } catch (_: Exception) { "" }
        val tailnetHost = host.endsWith(".ts.net", ignoreCase = true) &&
            Regex("[A-Za-z0-9.-]+").matches(host)
        val tailnetIp = Regex("^100\\.(?:6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\\.(?:[0-9]{1,3}\\.)[0-9]{1,3}$").matches(host)
        if (secret.isEmpty() || !(tailnetHost || tailnetIp)) {
            android.app.AlertDialog.Builder(act)
                .setMessage("The paired computer does not have a usable Tailscale address.")
                .setPositiveButton("OK", null).show()
            return
        }
        val hash = NovaLink.secretHashHex(secret)
        val url = "http://$host:17659/?k=$hash"
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            android.app.AlertDialog.Builder(act)
                .setMessage("Could not open the computer display in your browser.")
                .setPositiveButton("OK", null).show()
        }
    }

    // ---------- the Tailscale door (her own link) ----------

    private fun tailscaleDoor(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.section(act, inner, "Tailscale link")
        val status = NovaUi.text(act, NovaLink.statusText(act), 13.5f, act.theme.text)
        inner.addView(status)
        NovaScreens.actionButton(act, inner, "Check now") {
            status.text = "Checking the connection…"
            NovaLink.checkNow(act) { _, _ ->
                act.runOnUiThread { refresh() }
            }
        }
        if (NovaLink.paired()) {
            pairedButtons(act, inner, refresh, status)
        } else {
            unpairedIntake(act, inner, refresh)
        }
    }

    // ---------- paired ----------

    private fun pairedButtons(
        act: NovaMainActivity,
        inner: LinearLayout,
        refresh: () -> Unit,
        status: android.widget.TextView
    ) {
        NovaScreens.secondaryButton(act, inner, "Check connection") {
            status.text = "Checking the connection…"
            NovaLink.checkNow(act) { _, _ ->
                act.runOnUiThread { refresh() }
            }
        }
        if (NovaLink.isConnected()) {
            NovaScreens.secondaryButton(act, inner, "Disconnect") {
                NovaLink.disconnect()
                refresh()
            }
        } else {
            NovaScreens.actionButton(act, inner, "Connect") {
                status.text = "Connecting…"
                NovaLink.checkNow(act) { _, _ ->
                    act.runOnUiThread { refresh() }
                }
            }
        }
        NovaScreens.dangerButton(act, inner, "Unpair") {
            unpair()
            refresh()
        }
    }

    /** Forget the pairing entire: the link state fields are
     *  cleared, the pairing secret leaves the vault, and the
     *  store is saved before the page re-renders unpaired. */
    private fun unpair() {
        try {
            NovaLink.disconnect()
        } catch (e: Exception) {
            // Forgetting the pairing stands even if dropping
            // the held connection trips.
        }
        try {
            val s = NovaStore.settings()
            s.put("linkPaired", false)
            s.put("linkHost", "")
            s.put("linkPort", 0)
            s.put("linkVerified", false)
        } catch (e: Exception) {
            // The vault removal below still runs; a store that
            // cannot be written cannot be faked as unpaired.
        }
        NovaVault.removeKey("pc-link")
        try {
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        rescueMessage = ""
        rescueDraft = ""
    }

    // ---------- not paired: the intake (scan / paste / photo) ----------

    private fun unpairedIntake(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.actionButton(act, inner, "Scan the pairing code") {
            NovaLinkScan.start(act)
        }
        if (rescueMessage.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, rescueMessage)
        }
        val input = NovaScreens.styledInput(act)
        input.hint = "Paste the NOVA1- code here"
        input.setText(rescueDraft)
        val inputLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        inputLp.bottomMargin = NovaUi.dp(act, NovaTheme.Spacing.SM)
        inner.addView(input, inputLp)
        NovaScreens.actionButton(act, inner, "Pair with this code") {
            if (!input.isEnabled) return@actionButton
            val raw = input.text.toString()
            rescueDraft = ""
            input.text?.clear()
            input.isEnabled = false
            input.hint = "Checking pairing…"
            NovaLink.pairAsync(act, raw) { saved, message ->
                input.isEnabled = true
                rescueMessage = if (saved) "" else message
                android.widget.Toast.makeText(act, message, android.widget.Toast.LENGTH_LONG).show()
                if (inner.isAttachedToWindow) refresh()
            }
        }
        NovaScreens.secondaryButton(act, inner, "Read the code from a photo") {
            NovaLinkScan.startPhotoPick(act)
        }
    }

    /** BUILD 29 LEG 6: a NOVA1- code handed to Nova (the
     *  share sheet) lands in this door ready to pair — in
     *  the field, with the page open; his tap on Pair
     *  completes it. */
    fun acceptIncomingCode(raw: String) {
        rescueDraft = raw
        rescueMessage = "A pairing code arrived — it stands in the field below, ready. Tap Pair with this code."
    }
}
