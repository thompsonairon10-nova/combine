package com.nova.agent

import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject
import java.io.File

/**
 * NovaSettingsMore — vc92 Lane H (P-17, owner "fix everything"
 * 2026-11-19): the Settings categories the owner's 2026-11-16
 * spec names that the shipped 11-category index lacked —
 * Connectors, Devices, Data controls, Report an issue,
 * Help & support, Legal info, Your account, Log out,
 * Add to home screen, App lock. Every page here is REAL:
 * it routes to an existing surface, reads live state, or
 * fires a real platform door. Nothing renders a promise the
 * build does not keep. Pages follow the NovaSettings page
 * pattern (act, inner, refresh) like every sibling page.
 */
object NovaAppLock {
    /** The on-disk flag for one account (filesDir/applock-<id>).
     *  A file, not a store key: the cold-start gate must read it
     *  BEFORE any account store loads (the account gate runs
     *  first in onCreate), and the store is per-account sealed —
     *  the flag names only that app lock is on for this account,
     *  never any credential. */
    fun flagFile(filesDir: File, accountId: String): File =
        File(filesDir, "applock-" + accountId.filter { it.isLetterOrDigit() || it == '-' || it == '_' })

    fun enabled(filesDir: File, accountId: String): Boolean =
        accountId.isNotEmpty() && flagFile(filesDir, accountId).exists()

    fun setEnabled(filesDir: File, accountId: String, on: Boolean) {
        try {
            val f = flagFile(filesDir, accountId)
            if (on) {
                f.parentFile?.mkdirs()
                f.writeText("1")
            } else if (f.exists()) {
                f.delete()
            }
        } catch (e: Exception) {
            // A failed write leaves the flag as it was; the page
            // re-reads the flag, so it never displays a state
            // that is not on disk.
        }
    }

    /** The gate rule, pure: app lock gates only when it is
     *  enabled AND the app is (re)entering — cold start, or a
     *  resume after it was backgrounded. A plain resume of a
     *  never-backgrounded face does not gate. */
    fun shouldGate(enabled: Boolean, entering: Boolean): Boolean = enabled && entering
}

object NovaSettingsMore {

    private var logoutArmed = false
    private var dataStatus = ""
    private var homeStatus = ""
    private var lockStatus = ""
    // A3-7: the last Data-controls export's file name — the
    // Share door renders only once a real export exists.
    private var lastDataExportName: String = ""
    // A3-28: turning app lock OFF first arms an in-page PIN
    // prompt (the login gate's attemptPin machinery); the flag
    // survives the refresh() re-render like the other page state.
    private var lockOffArmed = false
    // System reset (owner's design, 2026-11-27): the two-tap
    // armed confirm, mirroring the Rollback page's pattern —
    // the arm survives the refresh() re-render like the other
    // page state above.
    private var resetArmed = false
    // SISTER SET Lane B (2026-11-29): the MCP server editor's
    // page state — the status line and the add-form drafts,
    // surviving the refresh() re-render like the state above.
    private var mcpStatus = ""
    private var mcpNameDraft = ""
    private var mcpUrlDraft = ""
    private var mcpTokenDraft = ""

    // ---------- Connectors (routes to the existing page) ----------

    fun connectorsPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(act, inner, "Her connectors live on their own page — the full catalogue, each service's live status, and the doors that exist in this build.")
        NovaScreens.secondaryButton(act, inner, "Open Connectors") {
            act.show("connectors")
        }
        // BUILD 94 (owner, 2026-11-28): AgentMail's section
        // lives on the Connectors page now — the same page
        // body that stood under the Email tab
        // (NovaSettingsEmail.emailPage), same content, same
        // behaviour, new home. The Email tab loses it.
        NovaScreens.section(act, inner, "AgentMail")
        NovaSettingsEmail.emailPage(act, inner, refresh)
        // SISTER SET Lane B (owner word 2026-11-29): his
        // editor for her MCP server list — the list NovaMcp
        // reads on every MCP call.
        NovaScreens.section(act, inner, "MCP servers")
        mcpServersSection(act, inner, refresh, showDroidShortcut = false)
    }

    /** A plain text field for the MCP editor, in the Agents
     *  page's field form (NovaSettingsAgents.pinField's
     *  styling, without the PIN shaping). */
    private fun mcpField(act: NovaMainActivity, hint: String, value: String, password: Boolean): EditText {
        val e = EditText(act)
        e.hint = hint
        e.setText(value)
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        e.setTextColor(act.theme.text)
        e.setHintTextColor(act.theme.muted)
        e.isSingleLine = true
        e.inputType = if (password) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT
        }
        e.background = NovaUi.flatInput(act, 16)
        val pad = NovaUi.dp(act, 12)
        e.setPadding(pad, pad, pad, pad)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = NovaUi.dp(act, 8)
        e.layoutParams = lp
        return e
    }

    /** The MCP servers section of the Connectors page: her
     *  standing list (NovaMcp's store array), one card per
     *  server with its remove door, and the add form. The
     *  token is never echoed — a card says only whether one
     *  is set. Every edit writes through NovaMcp.saveServers
     *  and re-renders from the store, so the page never shows
     *  a list that is not the stored list. */
    private fun mcpServersSection(
        act: NovaMainActivity,
        inner: LinearLayout,
        refresh: () -> Unit,
        showDroidShortcut: Boolean = true
    ) {
        NovaScreens.bodyText(
            act, inner,
            "Servers that speak MCP — the open tool protocol. She reads this list on every MCP call, so an edit here lands on her next call. A server needs an http(s) address; a token is optional and is only ever sent to that server as its sign-in."
        )
        NovaScreens.section(act, inner, "Droid phone control")
        NovaScreens.bodyText(
            act, inner,
            if (showDroidShortcut) {
                "Connect the Droid app on this same phone as an MCP server. In Droid, turn on Agents (MCP) and copy its MCP key. Then prepare the address below, paste that key as the token, and add the server. Droid's own Accessibility permission must also be enabled before its screen tools can act."
            } else {
                "To prepare a Droid MCP server, use the Prepare Droid connection button on the Connections page."
            }
        )
        if (showDroidShortcut) {
            NovaScreens.secondaryButton(act, inner, "Prepare Droid connection") {
                mcpNameDraft = NovaMcp.DROID_SERVER_NAME
                mcpUrlDraft = NovaMcp.DROID_MCP_URL
                mcpTokenDraft = ""
                mcpStatus = "Droid address filled in. Paste the MCP key from Droid, then add the server."
                refresh()
            }
        }
        val servers = NovaMcp.loadServers()
        if (servers.isEmpty()) {
            NovaScreens.mutedText(act, inner, "No MCP servers yet — add one below.")
        }
        for (s in servers) {
            val card = NovaScreens.v14Card(act, inner)
            NovaScreens.bodyText(act, card, s.name, 15f)
            NovaScreens.mutedText(act, card, s.url)
            NovaScreens.mutedText(act, card, if (s.token.isNotEmpty()) "Token: set" else "Token: none")
            NovaScreens.secondaryButton(act, card, "Remove ${s.name}") {
                NovaMcp.saveServers(NovaMcp.removeServer(NovaMcp.loadServers(), s.name))
                mcpStatus = "Removed ${s.name}."
                refresh()
            }
        }
        if (mcpStatus.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, mcpStatus)
        }
        val nameField = mcpField(act, "Server name", mcpNameDraft, false)
        inner.addView(nameField)
        val urlField = mcpField(act, "Server address (https://…)", mcpUrlDraft, false)
        inner.addView(urlField)
        val tokenField = mcpField(act, "Token (optional)", mcpTokenDraft, true)
        inner.addView(tokenField)
        NovaScreens.secondaryButton(act, inner, "Add server") {
            val name = nameField.text.toString().trim()
            val url = urlField.text.toString().trim()
            val token = tokenField.text.toString().trim()
            mcpNameDraft = name
            mcpUrlDraft = url
            mcpTokenDraft = token
            when {
                name.isEmpty() -> {
                    mcpStatus = "Not added — the server needs a name."
                    refresh()
                }
                !url.startsWith("http://") && !url.startsWith("https://") -> {
                    mcpStatus = "Not added — the address must start with http:// or https://."
                    refresh()
                }
                else -> {
                    NovaMcp.saveServers(
                        NovaMcp.upsertServer(NovaMcp.loadServers(), NovaMcp.Server(name, url, token))
                    )
                    mcpStatus = "Added $name. She can use it from her next MCP call on."
                    mcpNameDraft = ""
                    mcpUrlDraft = ""
                    mcpTokenDraft = ""
                    refresh()
                }
            }
        }
    }

    // ---------- Build 150 §MCP-DOOR: the Connection page's MCP door ----------

    /** The MCP door's one plain status line, pure: how many
     *  servers stand on her list. */
    fun mcpDoorStatusLine(count: Int): String = when {
        count <= 0 -> "No servers on her list."
        count == 1 -> "1 server on her list."
        else -> "$count servers on her list."
    }

    /** BUILD 150 §MCP-DOOR (owner order 2026-12-07 16:33 EST:
     *  the MCP server connection put on the Connection tab):
     *  the MCP server connection as a door on Settings ›
     *  Connection, standing after the OpenCode and Tailscale
     *  doors. The door is a heading, ONE plain status line
     *  (how many servers are on her list), and THE SAME
     *  mcpServersSection the Connectors page carries above —
     *  one list, one store (NovaMcp's standing "mcpServers"
     *  array), edits writing through NovaMcp.saveServers
     *  from both pages. No second editor, no second list. */
    fun mcpDoorSection(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.section(act, inner, "MCP servers")
        NovaScreens.bodyText(act, inner, mcpDoorStatusLine(NovaMcp.loadServers().size))
        mcpServersSection(act, inner, refresh, showDroidShortcut = true)
    }


    // ---------- Devices (live device read) ----------

    /** One device fact line, pure: a value that could not be
     *  read is named UNREAD, never guessed. */
    fun factLine(label: String, value: String): String =
        "$label: ${if (value.isEmpty()) "UNREAD" else value}"

    fun bytesLine(label: String, bytes: Long): String =
        "$label: ${if (bytes <= 0) "UNREAD" else "${bytes / 1_000_000} MB"}"

    fun devicesPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(act, inner, "This phone, read live — the device read her machinery plans against. A value this phone will not expose is named UNREAD, never guessed.")
        // vc212: the profile source is NovaDeviceProfile
        // direct now — it was read through NovaFallback.profile,
        // which only wrapped this same read (plus the local
        // brain's owner-supplied-RAM override, removed with
        // the local brain).
        val prof = try {
            JSONObject(NovaDeviceProfile.profileJson(act))
        } catch (e: Exception) {
            JSONObject()
        }
        // vc130 (the approved standalone form): the facts
        // ride in two cards — Device, and Memory and storage.
        val devCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, devCard, "Device", 15f)
        NovaScreens.bodyText(act, devCard, factLine("Maker", prof.optString("manufacturer", "")))
        NovaScreens.bodyText(act, devCard, factLine("Model", prof.optString("model", "")))
        NovaScreens.bodyText(act, devCard, factLine("Chipset", prof.optString("socModel", "")))
        val sdk = prof.optInt("sdkInt", 0)
        NovaScreens.bodyText(act, devCard, "Android: ${if (sdk <= 0) "UNREAD" else "SDK $sdk"}")
        val memCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, memCard, "Memory and storage", 15f)
        NovaScreens.bodyText(act, memCard, bytesLine("RAM total", prof.optLong("totalRamBytes", 0)))
        NovaScreens.bodyText(act, memCard, bytesLine("RAM free", prof.optLong("freeRamBytes", 0)))
        NovaScreens.bodyText(act, memCard, bytesLine("Storage total", prof.optLong("totalStorageBytes", 0)))
        NovaScreens.bodyText(act, memCard, bytesLine("Storage free", prof.optLong("freeStorageBytes", 0)))
        // vc212: the OWNER-SUPPLIED RAM note that stood here
        // leaves with the override it described (the local
        // brain's fit math it fed is removed whole).
        // BUILD 94 (owner, 2026-11-28): the Devices tab shows
        // BOTH sides when a computer is connected — this phone
        // (the cards above) and his computer (this card). The
        // computer facts are only the ones the link road
        // actually reads (NovaLink: the paired address, the
        // door state); anything the road does not report —
        // its system, version, storage — is named UNREAD by
        // computerLines, never faked.
        val pcCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, pcCard, "Your computer", 15f)
        for (line in computerLines(
            NovaLink.paired(), NovaLink.isConnected(),
            NovaLink.endpointHost(), NovaLink.endpointPort()
        )) {
            NovaScreens.bodyText(act, pcCard, line)
        }
    }

    /** The Devices page's computer lines, pure: the paired
     *  address + the connection state the link road reads,
     *  and UNREAD (through [factLine]) for everything the
     *  road does not report. No pairing reads as one honest
     *  NONE line. */
    fun computerLines(paired: Boolean, connected: Boolean, host: String, port: Int): List<String> {
        if (!paired) return listOf("Paired computer: NONE — pair from the Connection page")
        return listOf(
            factLine("Address", if (host.isEmpty()) "" else "$host:$port"),
            factLine("Connection", if (connected) "CONNECTED" else "PAIRED — NOT CONNECTED"),
            factLine("Computer system", ""),
            factLine("Computer version", ""),
            factLine("Computer storage", "")
        )
    }

    // ---------- Data controls (export through exportStateJson) ----------

    /** The export body of record: NovaStore.exportStateJson(),
     *  stamped with the source account so an import into a
     *  different account refuses by name (NovaImport). */
    fun exportBody(): String =
        NovaImport.stampExport(NovaStore.exportStateJson(), NovaAccounts.sessionId())

    fun dataControlsPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(act, inner, "Your data lives on this phone, in your account's sealed partition. Export makes the recovery file — the whole store as JSON — that Import memory / Import chats (Settings › Memory) and a recovery restore read. The export carries your keys and credentials as they are stored (encrypted values stay encrypted); keep the file somewhere private.")
        // Build 94 (owner order 2026-11-28): EXPORT
        // EVERYTHING — one zip holding her whole world (this
        // account's data, everything she carries, her keys
        // in), MANIFEST.md first. It builds on a background
        // thread through NovaExportAll; the page shows its
        // progress and the finished file leaves by the same
        // Share door as the recovery export below.
        val everythingCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, everythingCard, "Export everything", 15f)
        NovaScreens.mutedText(act, everythingCard, "One zip with everything she holds: this account's data whole (chats, memory, the Cabinet, settings, logs, rollbacks), the full source code and documents she carries, and the provider keys she runs on — keys in, by your order. A MANIFEST.md stands first in the zip, listing every file with its size and checksum and this build's own stamp. Keep it private: it is your whole Nova, keys and all.")
        if (NovaExportAll.statusLine.isNotEmpty()) NovaScreens.bodyText(act, everythingCard, NovaExportAll.statusLine)
        if (NovaExportAll.running) {
            NovaScreens.mutedText(act, everythingCard, "Working — the zip is being built; this page updates as it goes.")
        } else {
            NovaScreens.secondaryButton(act, everythingCard, "Export everything") {
                NovaExportAll.runExport(act) { refresh() }
                refresh()
            }
        }
        if (!NovaExportAll.running && NovaExportAll.lastExportName.isNotEmpty()) {
            val zipName = NovaExportAll.lastExportName
            NovaScreens.secondaryButton(act, everythingCard, "Share the everything-export") {
                try {
                    val uri = Uri.parse("content://com.nova.agent.files/" + zipName)
                    val send = Intent(Intent.ACTION_SEND)
                    send.type = "application/zip"
                    send.putExtra(Intent.EXTRA_STREAM, uri)
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    act.startActivity(Intent.createChooser(send, "Share the everything-export"))
                } catch (e: Exception) {
                    NovaChat.surfaceNote("Share failed: ${e.message}")
                }
            }
        }
        // vc212 §RESTORE (owner order 2026-12-01): UPLOAD /
        // RESTORE EVERYTHING — the return door, in its own
        // card directly beside Export everything above, so
        // both directions live in one visible place on this
        // page. (The export above is an action — a card with
        // a button — not a folder; that is its shipped form,
        // named here because he looked for a folder.) The
        // confirm is this page's own two-tap armed form, the
        // Reset card's idiom below.
        val restoreCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, restoreCard, "Upload / restore everything", 15f)
        NovaScreens.mutedText(act, restoreCard, "Choose an Everything export to review it before anything changes. The review shows its size, export details, the first files and data stores it contains, what would be emptied, and what stays with this installed build. After you confirm, Nova saves and verifies a full safety archive of all current data stores, including account partitions. The archive stays outside the replaced folders and can be restored with Undo last restore. Provider keys and app assets remain from this installed build. A successful restore replaces data, then restarts Nova.")
        if (NovaRestoreAll.statusLine.isNotEmpty()) NovaScreens.bodyText(act, restoreCard, NovaRestoreAll.statusLine)
        if (NovaRestoreAll.running) {
            NovaScreens.mutedText(act, restoreCard, "Working — the restore is running; this page updates as it goes.")
        } else if (NovaRestoreAll.pickedReady) {
            NovaScreens.bodyText(act, restoreCard, NovaRestoreAll.pickedReadyLine())
            NovaScreens.secondaryButton(act, restoreCard, "Replace Nova’s data with this backup") {
                NovaRestoreAll.runRestore(act) { refresh() }
                refresh()
            }
            NovaScreens.secondaryButton(act, restoreCard, "Cancel") {
                NovaRestoreAll.cancelPick()
                refresh()
            }
        } else {
            if (NovaRestoreAll.hasVerifiedSafetyArchive(act)) {
                NovaScreens.mutedText(act, restoreCard, NovaRestoreAll.latestSafetyLine(act))
                NovaScreens.secondaryButton(act, restoreCard, "Undo last restore") {
                    NovaRestoreAll.armUndoLastRestore(act)
                    refresh()
                }
            }
            NovaScreens.secondaryButton(act, restoreCard, "Choose an Everything export…") {
                act.startRestorePick()
            }
        }
        // vc213 §UPLOAD (owner's sentence, 2026-12-01:
        // "upload what you pick, and she files each piece
        // to its home"; his routing 09:54 — her source to
        // her workshop intake, data to her data; his
        // widening 09:55 — the door takes whatever he
        // picks and installs it, app packages included):
        // the upload door, in its own card directly beside
        // the restore card above. Manual only — his
        // data-load rule: data enters Nova by his upload,
        // by hand, never automatically.
        val uploadCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, uploadCard, "Upload to Nova", 15f)
        NovaScreens.mutedText(act, uploadCard, "Pick files — as many as you like — and she files each piece to the home it already has: data into her data stores, her source into her source workshop's intake, notes into her vault as your entries, an app package installed through Android's installer (the system dialog asks you to confirm). An Everything export is handed to the restore card above — nothing replaces until you confirm there. A piece with no home in her layout is held in her in-hand holding, and the line below says so. Only a broken file is refused — a file that cannot be read, or a zip carrying a path that escapes her tree — and a refusal never stops the other picks.")
        if (NovaUpload.statusText.isNotEmpty()) {
            for (line in NovaUpload.statusText.split("\n")) {
                if (line.isNotEmpty()) NovaScreens.bodyText(act, uploadCard, line)
            }
        }
        if (NovaUpload.running) {
            NovaScreens.mutedText(act, uploadCard, "Working — your picks are being filed; this page updates as it goes.")
        } else {
            NovaScreens.secondaryButton(act, uploadCard, "Choose files…") {
                act.startUploadPick()
            }
        }
        // vc130 (the approved standalone form): the export
        // lives in its own card, the controls map in another.
        val exportCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, exportCard, "Export", 15f)
        if (dataStatus.isNotEmpty()) NovaScreens.bodyText(act, exportCard, dataStatus)
        NovaScreens.secondaryButton(act, exportCard, "Export my data (recovery file)") {
            try {
                val dir = File(act.filesDir, "exports")
                dir.mkdirs()
                val f = File(dir, "nova-export-${System.currentTimeMillis()}.json")
                f.writeText(exportBody(), Charsets.UTF_8)
                NovaJournal.logAction("Data export written to exports/${f.name} (${f.length()} bytes)", "done")
                dataStatus = "Export written: exports/${f.name} (${f.length()} bytes). It sits in Nova's private exports folder, the folder her file provider serves from."
                lastDataExportName = f.name
            } catch (e: Exception) {
                dataStatus = "Export failed: ${e.message} — nothing was written."
            }
            refresh()
        }
        if (lastDataExportName.isNotEmpty()) {
            // A3-7: the Share door (the NovaScreens2.sitePage
            // idiom) — the private exports folder cannot be
            // browsed by the system document picker, so sharing
            // is how the file reaches a place Import can read
            // it back from. The private-folder write is unchanged.
            NovaScreens.secondaryButton(act, exportCard, "Share the export file") {
                try {
                    val uri = Uri.parse("content://com.nova.agent.files/" + lastDataExportName)
                    val send = Intent(Intent.ACTION_SEND)
                    send.type = "application/json"
                    send.putExtra(Intent.EXTRA_STREAM, uri)
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    act.startActivity(Intent.createChooser(send, "Share the export file"))
                } catch (e: Exception) {
                    NovaChat.surfaceNote("Share failed: ${e.message}")
                }
            }
        }
        // System reset (owner's design, 2026-11-27): one
        // button, two-tap armed like the Rollback page's
        // confirms. The door (NovaSystemReset) names only
        // reset-list stores — documents and rules are fenced
        // off by construction, not by a flag.
        val resetCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, resetCard, "System reset", 15f)
        NovaScreens.mutedText(act, resetCard, "Put everything back to how it stood when you first installed Nova — settings, picks, jobs, sessions, caches and helper state. Your documents and your rules are never touched: the reset cannot reach them.")
        if (!resetArmed) {
            NovaScreens.secondaryButton(act, resetCard, "Reset the system") {
                resetArmed = true
                refresh()
            }
        } else {
            NovaScreens.bodyText(act, resetCard, "Reset the system? Settings, picks, jobs and sessions go back to first-install. Documents and rules stay untouched.")
            NovaScreens.secondaryButton(act, resetCard, "Yes, reset") {
                val ok = NovaSystemReset.runReset()
                resetArmed = false
                if (!ok) NovaChat.surfaceNote("The system reset could not run, so nothing was reset.")
                refresh()
            }
            NovaScreens.secondaryButton(act, resetCard, "Cancel") {
                resetArmed = false
                refresh()
            }
        }
        val controlsCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, controlsCard, "Account data controls", 15f)
        NovaScreens.mutedText(act, controlsCard, "Memories: Settings › Memory (add, edit, delete, forget all, import). Saves and rollback: Settings › Rollback. Saved logins: Settings › Secure credentials — each removes its own entry there. Provider keys are built in — pick the provider and model in Settings › Providers API.")
    }

    // ---------- Report an issue (compose door) ----------

    /** The prefilled report body, pure: build + device facts
     *  only — no chat content, no keys, nothing personal. */
    fun reportBody(versionName: String, prof: JSONObject): String =
        "What happened:\n\n\n—\nBuild: Nova $versionName\nDevice: ${prof.optString("manufacturer", "UNREAD")} ${prof.optString("model", "UNREAD")} · Android SDK ${if (prof.optInt("sdkInt", 0) <= 0) "UNREAD" else prof.optInt("sdkInt", 0).toString()}"

    fun reportPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(act, inner, "Opens your mail app with a report started for you — the build and device facts are filled in, and you write what happened. Nothing is sent until you send it in the mail app. (Nova's own mailbox door is AgentMail, under Settings › Email; this report goes through your mail app so it comes from you.)")
        NovaScreens.actionButton(act, inner, "Compose the report") {
            val prof = try { JSONObject(NovaDeviceProfile.profileJson(act)) } catch (e: Exception) { JSONObject() }
            val version = try {
                act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: ""
            } catch (e: Exception) {
                ""
            }
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:")
                putExtra(Intent.EXTRA_SUBJECT, "Nova issue report — $version")
                putExtra(Intent.EXTRA_TEXT, reportBody(version, prof))
            }
            try {
                act.startActivity(intent)
            } catch (e: Exception) {
                NovaChat.surfaceNote("Could not open a mail app for the report: ${e.message}")
            }
        }
    }

    // ---------- Help & support / Legal info (bundled docs) ----------

    private fun docPage(act: NovaMainActivity, inner: LinearLayout, asset: String, missing: String) {
        val text = try {
            act.assets.open("docs/$asset").bufferedReader(Charsets.UTF_8).readText()
        } catch (e: Exception) {
            missing
        }
        // A3-31: rendered through the shared doc renderer
        // (paragraphs + heading hierarchy, markdown markers
        // stripped) instead of one raw bodyText dump.
        // vc130 (the approved standalone form): the document
        // renders inside a card — its content is the shipped
        // document, verbatim.
        val card = NovaScreens.v14Card(act, inner)
        NovaScreens.docText(act, card, text)
    }

    /**
     * Help & support (build 94, owner orders 2026-11-28
     * 06:28–06:31 EST): the Muse-shaped road — describe
     * what's wrong in the box and Send carries it to Airon
     * BY EMAIL (NovaSupportMail: her mail road, his
     * address, her build + the device under the words).
     * The outcome is named on this page in words: sent, or
     * the road's failure in the seam's own text — and the
     * plain door below ("Write from your own email", a
     * mailto: to the same address) is pointed to whenever
     * her road cannot serve. The bundled how-Nova-works
     * document stands under the doors, as it shipped.
     */
    fun helpPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(act, inner, "Tell Airon what's wrong — it reaches him by email, with her build and this device written under your words.")
        val box = NovaScreens.styledInput(act)
        box.hint = "Describe what's wrong…"
        box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        box.minLines = 4
        box.gravity = android.view.Gravity.TOP or android.view.Gravity.START
        inner.addView(box)
        val status = NovaUi.text(act, "", 13f, act.theme.muted)
        status.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        var sending = false
        NovaScreens.actionButton(act, inner, "Send to Airon by email") {
            val words = box.text.toString().trim()
            if (sending) return@actionButton
            if (words.isEmpty()) {
                status.text = "Write what's wrong first — the words are the report."
                return@actionButton
            }
            sending = true
            status.text = "Sending…"
            NovaSupportMail.sendSupport(act, words) { ok, word ->
                act.runOnUiThread {
                    sending = false
                    status.text = if (ok) {
                        box.setText("")
                        "Sent — your words are on their way to Airon by email."
                    } else {
                        "That email did not go — $word You can still reach him through the door below: write from your own email."
                    }
                }
            }
        }
        inner.addView(status)
        NovaScreens.section(act, inner, "Or write from your own email")
        NovaScreens.mutedText(act, inner, "Opens your mail app, addressed to Airon — the words are yours alone; nothing is filled in or sent until you send it.")
        NovaScreens.actionButton(act, inner, "Write from your own email") {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:" + NovaSupportMail.SUPPORT_ADDRESS)
                putExtra(Intent.EXTRA_SUBJECT, "Nova support")
            }
            try {
                act.startActivity(intent)
            } catch (e: Exception) {
                NovaChat.surfaceNote("Could not open a mail app: ${e.message}")
            }
        }
        NovaScreens.section(act, inner, "How Nova works")
        docPage(act, inner, "product/help-and-support.md", "The help document is not in this build.")
    }

    // BUILD 31 §TABS-OUT (owner's 👍 on the preview,
    // 2026-12-02 20:49 EST): legalPage stood here — the Legal
    // info page is REMOVED with its Settings category. The
    // legal document asset (security/legal.md) is untouched;
    // nothing routed through the page.

    // ---------- Your account ----------

    fun accountPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val acct = NovaAccounts.sessionAccount()
        if (acct == null) {
            NovaScreens.bodyText(act, inner, "No account is signed in.")
            return
        }
        NovaScreens.section(act, inner, "Signed in as")
        // BUILD 94 (owner, 2026-11-28): his profile picture
        // stands on the Your account tab — the account's own
        // icon view (NovaUserIcon.iconView): the photo the
        // account carries where one is set, and the existing
        // initial tile in its colour where none is. No image
        // source is invented here.
        inner.addView(NovaUserIcon.iconView(act, acct, 64))
        NovaScreens.bodyText(act, inner, factLine("Name", acct.optString("name", "")))
        NovaScreens.bodyText(act, inner, factLine("Email", acct.optString("email", "")))
        // Owner rider (2026-11-21): the "Open her page"
        // button that stood here is REMOVED with her page —
        // the profile edit it led to (name, email, avatar,
        // PIN, biometric) had its only door on that page and
        // has no other door in this build (recorded in the
        // loop lane's fence). The account facts above stand
        // as shown.
        NovaScreens.mutedText(act, inner, "Your profile — name, email, avatar, PIN and biometric — is the account you signed in with, shown above. Accounts are sealed: each account's chats, memory, goals, keys and settings stay its own.")
    }

    // ---------- Log out (the real sign-out, with confirm) ----------

    fun logoutPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(act, inner, "Signs this account out on this phone. Your data stays on the phone, sealed under your account; signing back in asks for your PIN (and biometric, if you turned it on).")
        if (!logoutArmed) {
            NovaScreens.dangerButton(act, inner, "Log out") {
                logoutArmed = true
                refresh()
            }
        } else {
            NovaScreens.bodyText(act, inner, "Log out now? This account starts fresh — chats on this phone and session history on the PC are cleared. Standing memory and skills stay.")
            NovaScreens.dangerButton(act, inner, "Yes, log out") {
                logoutArmed = false
                // The account system's real sign-out door —
                // the one her page and the panel use.
                act.returnToAccountGate(true)
            }
            NovaScreens.secondaryButton(act, inner, "Cancel") {
                logoutArmed = false
                refresh()
            }
        }
    }

    // ---------- Add to home screen (ShortcutManager pin) ----------

    /** Whether her launcher shortcut is already pinned, pure
     *  over the platform's pinned-shortcut ids. */
    fun shortcutPinned(pinnedIds: List<String>): Boolean = pinnedIds.contains("nova-main")

    fun homeScreenPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        if (Build.VERSION.SDK_INT < 26) {
            NovaScreens.bodyText(act, inner, "Pinning a home-screen shortcut needs Android 8.0 or newer — this phone cannot do it.")
            return
        }
        val sm = act.getSystemService(ShortcutManager::class.java)
        val pinned = try {
            sm?.pinnedShortcuts?.map { it.id } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        if (shortcutPinned(pinned)) {
            NovaScreens.bodyText(act, inner, "Nova's shortcut is already on your home screen.")
            return
        }
        NovaScreens.bodyText(act, inner, "Puts Nova's launcher shortcut on your home screen. Android's own dialog asks you to confirm — Nova can request the pin, only the launcher can place it.")
        if (homeStatus.isNotEmpty()) NovaScreens.bodyText(act, inner, homeStatus)
        NovaScreens.actionButton(act, inner, "Add to home screen") {
            homeStatus = try {
                when {
                    sm == null -> "No ShortcutManager on this device — the shortcut cannot be requested."
                    !sm.isRequestPinShortcutSupported -> "This launcher does not support pinned shortcuts."
                    else -> {
                        val launch = Intent(Intent.ACTION_MAIN).apply {
                            setClassName(act.packageName, "com.nova.agent.NovaMainActivity")
                            addCategory(Intent.CATEGORY_LAUNCHER)
                        }
                        val info = android.content.pm.ShortcutInfo.Builder(act, "nova-main")
                            .setShortLabel("Nova")
                            .setLongLabel("Open Nova")
                            .setIntent(launch)
                            .apply {
                                val iconRes = act.applicationInfo.icon
                                if (iconRes != 0) setIcon(Icon.createWithResource(act, iconRes))
                            }
                            .build()
                        if (sm.requestPinShortcut(info, null)) "Pin requested — Android's dialog confirms the placement."
                        else "The launcher refused the pin request."
                    }
                }
            } catch (e: Exception) {
                "Could not request the shortcut: ${e.message}"
            }
            refresh()
        }
    }

    // ---------- App lock (PIN/biometric gate at app open) ----------

    fun appLockPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val id = NovaAccounts.sessionId()
        val on = NovaAppLock.enabled(act.filesDir, id)
        NovaScreens.bodyText(act, inner, "When app lock is on, opening Nova — cold, or coming back after she was in the background — lands on the account gate first: your account PIN (and biometric, if your account has it on) must be entered before any chat, memory or settings show. It reuses your account's own gate; there is no second PIN.")
        // vc130 (the approved standalone form): the standing
        // is a card with its ON/OFF pill; the controls ride
        // inside it.
        val card = NovaScreens.v14Card(act, inner)
        val head = LinearLayout(act)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = android.view.Gravity.CENTER_VERTICAL
        val lt = NovaUi.text(act, "Standing", 15f, act.theme.text)
        head.addView(lt, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(NovaScreens.pillView(act, if (on) "ON" else "OFF", if (on) NovaScreens.PillTone.ON else NovaScreens.PillTone.OFF))
        card.addView(head)
        NovaScreens.bodyText(act, card, if (on) "App lock is ON for this account." else "App lock is OFF for this account.")
        if (lockStatus.isNotEmpty()) NovaScreens.bodyText(act, card, lockStatus)
        if (on) {
            if (!lockOffArmed) {
                NovaScreens.dangerButton(act, card, "Turn app lock off") {
                    // A3-28: disarming the lock is itself gated —
                    // the tap only arms the PIN prompt below; the
                    // lock comes off only after the account's own
                    // PIN verifies (next branch).
                    lockOffArmed = true
                    lockStatus = ""
                    refresh()
                }
            } else {
                // The account's PIN prompt, in page: the entry is
                // verified through the login gate's own machinery
                // (NovaAccounts.attemptPin — the same call the
                // gate's Unlock button makes, backoff included),
                // and setEnabled(false) runs only on its success.
                // A wrong PIN changes nothing but the gate's own
                // fail counters, exactly as at the gate.
                NovaScreens.bodyText(act, card, "Enter your account PIN to turn app lock off.")
                val pinIn = NovaScreens.styledInput(act)
                pinIn.hint = "PIN"
                pinIn.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                pinIn.setTextColor(act.theme.text)
                pinIn.setHintTextColor(act.theme.muted)
                card.addView(pinIn)
                NovaScreens.dangerButton(act, card, "Confirm — turn app lock off") {
                    val r = NovaAccounts.attemptPin(id, pinIn.text.toString().trim())
                    if (r.ok) {
                        lockOffArmed = false
                        NovaAppLock.setEnabled(act.filesDir, id, false)
                        lockStatus = if (!NovaAppLock.enabled(act.filesDir, id)) "App lock is off." else "That did not save — app lock is still on."
                    } else {
                        lockStatus = r.reason
                    }
                    refresh()
                }
                NovaScreens.secondaryButton(act, card, "Cancel") {
                    lockOffArmed = false
                    lockStatus = ""
                    refresh()
                }
            }
        } else {
            NovaScreens.actionButton(act, card, "Turn app lock on") {
                NovaAppLock.setEnabled(act.filesDir, id, true)
                lockStatus = if (NovaAppLock.enabled(act.filesDir, id)) "App lock is on — the next cold start or return from background will ask for your PIN first." else "That did not save — app lock is still off."
                refresh()
            }
        }
    }
}
