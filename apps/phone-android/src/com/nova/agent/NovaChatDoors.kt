package com.nova.agent

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * NovaChatDoors — the chat doors the shipped page's
 * handle/chatReply/execute layer provided, native: EGM, the
 * intake protocol (secrets pasted as ordinary messages BURNED
 * under the vc80 pasted-secrets law, 2026-11-18 — never saved
 * or used from chat; vault entry only through the secure tab
 * or a live capture), curl explained never run, repo
 * links cloned into her intake and reviewed read-only
 * (vc117)), memory recall/forget,
 * built-in translation, the Phone builder build door, live
 * status/capability answers, the direct phone-command set
 * (calls, texts, calendar,
 * notifications, contacts, apps, toggles) under the approvals
 * matrix with chat-origin gate labels, backend-note honesty, and
 * the panel door. Every action is journalled.
 */
object NovaChatDoors {

    private fun note(text: String) {
        NovaChat.appendMessage("note", text)
    }

    /**
     * A door action's step (universal trigger): every action a
     * chat door performs — call, text, tap, toggle, calendar,
     * screenshot — emits a step when it starts and settles it
     * where its result is reported; the result note carries the
     * step into the thread via NovaChat.noteWithIdleSteps.
     */
    private fun doorStep(icon: String, title: String, tell: String, doing: String = ""): NovaSteps.Step =
        NovaSteps.emit("tool", icon, title, "", tell = tell, doing = doing)

    private fun settleStep(step: NovaSteps.Step, ok: Boolean, result: String) {
        if (ok) step.done(result) else step.fail(result)
    }

    /** vc216 §STEPS-INFORMATION: fill a settled door step's
     *  findings line through the payload door (caps + scrub);
     *  a fill failure never breaks the door. */
    private fun fillStepFound(step: NovaSteps.Step, line: String) {
        try { NovaStepPayload.fillFound(step, line) } catch (e: Exception) { }
    }

    /** vc217 §CLONE-TELL: fill a clone step's payload
     *  through the payload door (caps + scrub); a fill
     *  failure never breaks the door. */
    private fun fillCloneStep(step: NovaSteps.Step, payload: NovaStepPayload.Payload) {
        try { NovaStepPayload.fillStep(step, payload) } catch (e: Exception) { }
    }

    /** vc216 §STEPS-INFORMATION: the shell run's file-edit
     *  delta as a step payload — the same before/after walk
     *  [offerShellDiffs] offers live, folded into the step:
     *  summed adds/dels + the diff lines (record-capped at
     *  the fill door). Captured BEFORE the live offer. */
    private fun shellDiffDelta(before: DiffWatch, root: File): NovaStepPayload.Payload {
        return try {
            val after = diffWatchWalk(root)
            val changed = ArrayList<Triple<String, String, String>>()
            for ((path, newText) in after.texts) {
                val oldText = before.texts[path]
                when {
                    oldText != null && oldText != newText -> changed.add(Triple(path, oldText, newText))
                    oldText == null && path !in before.seen -> changed.add(Triple(path, "", newText))
                }
            }
            for ((path, oldText) in before.texts) {
                if (path !in after.seen) changed.add(Triple(path, oldText, ""))
            }
            changed.sortBy { it.first }
            var adds = 0
            var dels = 0
            val lines = ArrayList<String>()
            for ((_, oldText, newText) in changed.take(DIFF_WATCH_MAX_OFFERS)) {
                val d = NovaChatEdit.lineDiff(oldText, newText)
                adds += d.adds; dels += d.dels; lines.addAll(d.lines)
            }
            if (changed.isEmpty()) NovaStepPayload.Payload()
            else NovaStepPayload.Payload(diffLines = lines, adds = adds, dels = dels)
        } catch (e: Exception) {
            NovaStepPayload.Payload()
        }
    }

    private fun bridge(): NovaBridge? = NovaBridgeHost.bridge

    /** The paired PC channel carries presence only. Keep every
     *  capability/status answer tied to its live door state and
     *  explicit about the missing work and memory transport. */
    private fun pcLinkStatus(): String = try {
        NovaLink.statusText(NovaChat.appCtx)
    } catch (e: Exception) {
        "PC link status is unavailable until Nova's phone face is ready."
    }

    // Memory build 52: the two-step arms for the destructive
    // chat doors (forget-everything, the old-session-files
    // sweep) — the forgetAllArmed idiom from the Settings
    // Forget zone, carried into chat: a first utterance arms
    // (and says exactly what will go), only the armed
    // confirmation phrase executes. An arm is bound to the
    // chat it was spoken in and expires in two minutes.
    @Volatile private var forgetAllArmChatId: String = ""
    @Volatile private var forgetAllArmAt: Long = 0L
    @Volatile private var sweepArmChatId: String = ""
    @Volatile private var sweepArmAt: Long = 0L

    private fun armLive(armChatId: String, armAt: Long, chatId: String): Boolean =
        armChatId.isNotEmpty() && armChatId == chatId &&
            System.currentTimeMillis() - armAt < 120_000L

    // ---------- memory build 52: the memory-law doors ----------

    private fun doorBare(low: String): String = low.trim().trimEnd('.', '!', '?').trim()

    /** "Save this session" — the on-his-word save (MEMORY
     *  LAW, 2026-11-22 18:46 EST): the active chat is filed
     *  through NovaCabinetFiling.fileChat — summarised, the
     *  good kept, the rest not filed — and the outcome is
     *  REPORTED (the deliberate difference from vc116's
     *  fire-and-forget enqueue, which is gone). The filing
     *  runs on its own thread; the note lands in the chat he
     *  saved, by id. */
    private fun memoryLawSaveDoor(t: String, low: String): Boolean {
        val bare = doorBare(low)
        val phrases = setOf(
            "save this chat", "save this session", "save this conversation",
            "remember this chat", "remember this session", "remember this conversation",
            "file this chat", "file this session", "file this conversation",
            "save this to memory", "save this chat to memory", "save this session to memory"
        )
        if (bare !in phrases) return false
        if (!NovaStore.settings().optBoolean("memoryOn", true)) {
            note("Memory is off, so I did not save that session.")
            return true
        }
        val ctx = try { NovaChat.appCtx } catch (e: Exception) { null }
        if (ctx == null) {
            note("I can't reach my filing tools right now, so this session was not saved.")
            return true
        }
        val store = NovaStore.store()
        val chat = NovaChat.activeChat()
        val chatId = chat.optString("id", "")
        note("Saving this session to memory — summarised, the good kept, the rest not filed.")
        val th = Thread {
            val result = try {
                NovaCabinetFiling.fileChatDetailed(store, chat, NovaCabinetFiling.BrainFilingProvider(ctx))
            } catch (e: Exception) { null }
            val line = when (result?.outcome) {
                NovaCabinetFiling.FilingOutcome.FILED ->
                    "Saved this session to memory: ${result.facts} fact(s), ${result.decisions} decision(s) kept."
                NovaCabinetFiling.FilingOutcome.NO_UNFILED_CONTENT ->
                    "Nothing new in this session since the last save — memory already holds what it taught."
                NovaCabinetFiling.FilingOutcome.BLOCKED_PERSISTENCE ->
                    "This session was NOT saved: the storage write could not be confirmed, so I rolled back the new memories and filing marker."
                NovaCabinetFiling.FilingOutcome.BLOCKED_TRANSACTION ->
                    "This session was NOT saved: the filing transaction failed, so I rolled back its new memories and filing marker."
                else ->
                    "This session was NOT saved: the summary could not be made, so nothing was filed and the session is untouched."
            }
            try { NovaChat.appendMessage("note", line, null, chatId) } catch (e: Exception) { }
        }
        th.isDaemon = true
        th.name = "nova-memory-save"
        th.start()
        return true
    }

    /** "Delete this session" — the flow in the law's order,
     *  fail-closed (owner, 2026-11-22 20:38 EST): (1) SAVE
     *  the session's substance to memory; a blocked save
     *  ABORTS the flow with the session byte-intact (no
     *  "delete anyway" override exists in his text — none
     *  is invented). (2) BRANCH the last two messages as the
     *  seed he starts off with. (3) DELETE the original and
     *  purge its per-session files. The note lands in the
     *  branch — the surface he is now looking at — and names
     *  what was saved, what was deleted, and the snapshot
     *  truth (decision D-1): the session's copies inside
     *  whole-store rollback snapshots are not rewritten;
     *  they age out under the snapshot byte cap. */
    private fun memoryLawDeleteSessionDoor(t: String, low: String): Boolean {
        val bare = doorBare(low)
        if (bare !in setOf("delete this chat", "delete this session", "delete this conversation")) return false
        val ctx = try { NovaChat.appCtx } catch (e: Exception) { null }
        if (ctx == null) {
            note("I can't reach my filing tools right now, so this session was not deleted — deleting starts with saving its substance, and that save cannot run.")
            return true
        }
        val store = NovaStore.store()
        val chat = NovaChat.activeChat()
        val origId = chat.optString("id", "")
        note("Deleting this session — first I save its substance to memory, then I branch the last two messages for you to start off with.")
        val th = Thread {
            val result = try {
                NovaCabinetFiling.fileChatDetailed(store, chat, NovaCabinetFiling.BrainFilingProvider(ctx))
            } catch (e: Exception) { null }
            val saved = result?.outcome == NovaCabinetFiling.FilingOutcome.FILED ||
                result?.outcome == NovaCabinetFiling.FilingOutcome.NO_UNFILED_CONTENT
            if (!saved) {
                try {
                    NovaChat.appendMessage(
                        "note",
                        "This session was NOT deleted: its substance could not be saved to memory, and I don't delete what I haven't saved. The session is untouched.",
                        null, origId
                    )
                } catch (e: Exception) { }
                return@Thread
            }
            val savedLine = if (result?.outcome == NovaCabinetFiling.FilingOutcome.FILED) {
                "Saved to memory first: ${result.facts} fact(s), ${result.decisions} decision(s) kept — they stay in memory; the session record is what was deleted."
            } else {
                "Its substance was already in memory (nothing new since the last save) — the session record is what was deleted."
            }
            // (2) Branch the last two, (3) delete + purge.
            val branch = try { NovaChatExport.branchLastTwo() } catch (e: Exception) { null }
            val branchId = branch?.optString("id", "") ?: ""
            NovaChat.deleteChat(origId)
            try {
                NovaStore.mutate {
                    NovaStore.store().put(
                        NovaComposerDraft.STORE_KEY,
                        NovaComposerDraft.clearEntry(
                            NovaStore.store().optJSONObject(NovaComposerDraft.STORE_KEY),
                            origId, System.currentTimeMillis()
                        )
                    )
                }
            } catch (e: Exception) { }
            var filesLine = ""
            try {
                val storeDir = NovaStore.currentFile()?.parentFile
                if (storeDir != null) {
                    val r = NovaSessionFiles.purgeChatFiles(storeDir, origId)
                    var exportsDeleted = 0
                    for (name in r.exportNames) {
                        if (NovaSessionFiles.deleteExportByName(ctx, name)) exportsDeleted++
                    }
                    if (r.toolResultFiles > 0 || r.exportEntriesRemoved > 0) {
                        filesLine = " Its files went too: ${r.toolResultFiles} tool-result file(s) and $exportsDeleted exported transcript(s)."
                    }
                }
            } catch (e: Exception) { }
            val line = "Session deleted. $savedLine You are in the branch, seeded from its last two messages.$filesLine " +
                "One honest limit: copies of the session inside my whole-store rollback snapshots are not rewritten — they age out under the snapshot cap."
            try {
                if (branchId.isNotEmpty()) NovaChat.appendMessage("note", line, null, branchId)
                else note(line)
            } catch (e: Exception) { }
        }
        th.isDaemon = true
        th.name = "nova-session-delete"
        th.start()
        return true
    }

    /** Memory deletion by day tab, and forget-everything —
     *  the chat forms (owner, 2026-11-22 20:38 EST). Every
     *  deletion routes through the ONE seam,
     *  NovaMemoryVault.deleteMemories, so the vault notes go
     *  with the records (a store-only deletion would be
     *  adopted back at the next startup), and scrubs the
     *  MEMORY.md document lines the explicit doors wrote.
     *  "Memory" = memories[] + its document copy; goals,
     *  ideas, people and chats are not touched. Forget-
     *  everything is two-step: the first utterance arms,
     *  only "forget everything, yes" executes. */
    private fun memoryLawForgetDoor(t: String, low: String): Boolean {
        val bare = doorBare(low)
        val chatId = try { NovaChat.activeChat().optString("id", "") } catch (e: Exception) { "" }
        // Forget everything: confirm, then arm.
        if (bare == "forget everything, yes" || bare == "delete all memories, yes" || bare == "forget all memories, yes") {
            if (!armLive(forgetAllArmChatId, forgetAllArmAt, chatId)) {
                note("That confirmation needs the ask first: say “forget everything” and I'll tell you exactly what would go.")
                return true
            }
            forgetAllArmChatId = ""
            forgetAllArmAt = 0L
            val storeDir = try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }
            var removed = -1
            NovaStore.mutate {
                removed = if (storeDir != null) {
                    NovaMemoryVault.deleteMemories(storeDir, NovaStore.store(), null).removed
                } else {
                    val n = (NovaStore.store().optJSONArray("memories")?.length() ?: 0)
                    NovaStore.store().put("memories", org.json.JSONArray())
                    n
                }
                NovaStore.saveNow()
            }
            try { NovaScreens2.scrubMemoryDoc(null) } catch (e: Exception) { }
            NovaJournal.logAction("Forgot all memories from chat", "done")
            note(
                if (removed > 0) "Forgotten — all $removed memories are deleted, from my memory and its vault notes. Chats, goals, people, settings and keys stay. Copies inside whole-store rollback snapshots age out under the snapshot cap."
                else "My memory was already empty — nothing to forget."
            )
            return true
        }
        if (bare == "forget everything" || bare == "delete all memories" || bare == "forget all memories") {
            val n = try { NovaStore.store().optJSONArray("memories")?.length() ?: 0 } catch (e: Exception) { 0 }
            if (n == 0) {
                note("My memory is already empty — nothing to forget.")
                return true
            }
            forgetAllArmChatId = chatId
            forgetAllArmAt = System.currentTimeMillis()
            note("Forget everything would delete all $n memories — from my memory and its vault notes. Chats, goals, people, settings and keys stay. Say “forget everything, yes” to do it.")
            return true
        }
        // One day tab: "forget <yyyy-MM-dd>", "forget today's
        // memories", "forget yesterday's memories", "delete
        // memories from <date>".
        val dayKey: String? = when {
            bare == "forget today's memories" || bare == "forget todays memories" ->
                NovaMemoryVault.memoryDayKey(System.currentTimeMillis())
            bare == "forget yesterday's memories" || bare == "forget yesterdays memories" ->
                NovaMemoryVault.memoryDayKey(System.currentTimeMillis() - 24L * 3600L * 1000L)
            else -> {
                val m = Regex("""^(?:forget|delete memories from)\s+(\d{4}-\d{2}-\d{2})(?:\s+memories)?$""").find(bare)
                m?.groupValues?.get(1)
            }
        }
        if (dayKey != null) {
            val storeDir = try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }
            var removed = -1
            NovaStore.mutate {
                removed = if (storeDir != null) {
                    NovaMemoryVault.deleteMemories(storeDir, NovaStore.store(), dayKey).removed
                } else {
                    var n = 0
                    val mems = NovaStore.store().optJSONArray("memories") ?: org.json.JSONArray()
                    val kept = org.json.JSONArray()
                    for (i in 0 until mems.length()) {
                        val rec = mems.optJSONObject(i) ?: continue
                        if (NovaMemoryVault.memoryDayKey(rec.optLong("ts", 0)) == dayKey) n++ else kept.put(rec)
                    }
                    if (n > 0) NovaStore.store().put("memories", kept)
                    n
                }
                if (removed > 0) NovaStore.saveNow()
            }
            if (removed > 0) {
                try { NovaScreens2.scrubMemoryDoc(dayKey) } catch (e: Exception) { }
                NovaJournal.logAction("Forgot the $dayKey day tab of memories from chat", "done")
                note("Forgotten — the $dayKey day tab is deleted: $removed memory item(s), from my memory and its vault notes.")
            } else {
                note("I have no memories saved on $dayKey, so nothing was removed.")
            }
            return true
        }
        return false
    }

    /** "Delete old session files" — the sweep door (owner,
     *  2026-11-22 20:38 EST): report-then-confirm. "Old" =
     *  files held for chats that no longer exist; live
     *  chats' files are never swept. The note names the two
     *  families that are NOT session files and never go:
     *  whole-store snapshots and whole-store exports. */
    private fun memoryLawSweepDoor(t: String, low: String): Boolean {
        val bare = doorBare(low)
        val isAsk = bare == "delete old session files" || bare == "delete session files"
        val isConfirm = bare == "delete old session files, yes" || bare == "delete session files, yes"
        if (!isAsk && !isConfirm) return false
        val ctx = try { NovaChat.appCtx } catch (e: Exception) { null }
        val storeDir = try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }
        if (storeDir == null) {
            note("I can't reach my session files right now, so nothing was deleted.")
            return true
        }
        val liveIds = HashSet<String>()
        try {
            val chats = NovaStore.store().optJSONArray("chats")
            if (chats != null) {
                for (i in 0 until chats.length()) {
                    val id = chats.optJSONObject(i)?.optString("id", "") ?: ""
                    if (id.isNotEmpty()) liveIds.add(id)
                }
            }
        } catch (e: Exception) { }
        val chatId = try { NovaChat.activeChat().optString("id", "") } catch (e: Exception) { "" }
        if (isConfirm) {
            if (!armLive(sweepArmChatId, sweepArmAt, chatId)) {
                note("That confirmation needs the ask first: say “delete old session files” and I'll list exactly what would go.")
                return true
            }
            sweepArmChatId = ""
            sweepArmAt = 0L
            val r = NovaSessionFiles.purgeOldSessionFiles(ctx, storeDir, liveIds)
            NovaJournal.logAction("Deleted old session files from chat", "done")
            note(
                "Deleted: ${r.toolResultFiles} tool-result file(s) from ${r.chatsPurged} gone session(s), and ${r.exportEntriesRemoved} exported transcript(s) (${r.exportFilesDeleted} file(s) removed from Downloads). " +
                    "Snapshots and whole-store exports are not session files and were not touched."
            )
            return true
        }
        val plan = NovaSessionFiles.oldSessionFiles(storeDir, liveIds)
        if (plan.isEmpty) {
            note("No old session files: every chat's files belong to chats that still exist. Snapshots and whole-store exports are not session files and are never swept.")
            return true
        }
        sweepArmChatId = chatId
        sweepArmAt = System.currentTimeMillis()
        val mb = plan.totalBytes / (1024.0 * 1024.0)
        note(
            "Old session files: ${plan.toolResultFiles} tool-result file(s) and ${plan.exportEntries} exported transcript(s) from ${plan.deadChatIds.size} gone session(s) — about ${"%.1f".format(mb)} MB. " +
                "Say “delete old session files, yes” to delete them. Snapshots and whole-store exports are not session files and stay."
        )
        return true
    }

    // ---------- intake: key-hiding + credential routing ----------

    data class Intake(val textToStore: String, val notes: List<String>, val handled: Boolean)

    // ---------- R-5 intake state (merge-fix bar, phase 2) ----------
    // A held credential lives ONLY in this in-memory pending —
    // never stored, never journalled with its value. It EXPIRES
    // (10 minutes, or after 3 messages that are not its answer)
    // and resolves ONLY on an anchored answer (the reply must
    // START with the service name / the overwrite answer).

    private const val INTAKE_TTL_MS = 10 * 60 * 1000L

    private data class IntakePending(
        val kind: String, // "label" | "overwrite"
        val slot: String,
        val value: String,
        val existingL4: String,
        val ts: Long,
        var strikes: Int
    )

    @Volatile private var intakePending: IntakePending? = null

    private fun intakePendingLive(now: Long): IntakePending? {
        val p = intakePending ?: return null
        if (now - p.ts > INTAKE_TTL_MS) {
            intakePending = null
            NovaJournal.logAction("A held credential expired unsaved and was dropped (never stored)", "done")
            return null
        }
        return p
    }

    /** Test/observability seam: is a credential currently held? */
    fun intakeHasPending(now: Long = System.currentTimeMillis()): Boolean = intakePendingLive(now) != null

    // ---------- key capture (vc73 Amendment 13; vc118-A) ----------
    //
    // The slash law's key door after the Settings removal:
    // "/key" used to open the Secure credentials page
    // (the old credentials page route) — that page is DELETED
    // with Settings, so key entry lived IN CHAT, fully
    // model-less: NovaChat's slash dispatch called
    // [beginKeyCapture], which asks in chat for the key
    // (naming its service when the command carried one), and
    // the owner's NEXT message is captured by [intake] into
    // the vault (NovaVault.storeKey via intakeSave — the same
    // encrypted save + masked confirmation the paste intake
    // uses; an overwrite of a different saved value asks
    // first, per R-5). The held state is in-memory only,
    // expires on the intake TTL, and is dropped unsaved by
    // the account-switch seal (see resetForAccountSwitch).
    //
    // vc118-A (Track A §6.3): the "/key" slash command itself
    // is REMOVED entire (its dispatch arm in NovaChat is
    // deleted), and with it every provider arm of this
    // machinery — provider keys are built in (NovaBakedKeys)
    // and are never entered anywhere. What survives is the
    // capture machinery for the KEPT service credentials
    // (AgentMail + the Wallet doors), opened by those doors'
    // own pages, plus the burn law's secure tab.

    /** A live /key capture: [slot] is the NovaVault slot the
     *  next message is saved under, or "" when the command
     *  named no mappable service (the value is then routed
     *  or held for its label, exactly like an unlabelled
     *  paste). [label] is the owner's own wording for the
     *  ask line when no slot mapped. */
    private data class KeyCapturePending(
        val slot: String,
        val label: String,
        val ts: Long,
        /** vc80 pasted-secrets law: true when this pending was
         *  raised by a BURN (an ordinary-message paste) rather
         *  than opened by /key — the secure tab then carries
         *  the burn explanation line ([burnKind]: detector
         *  names + masked tails of what burned, never a value). */
        val fromBurn: Boolean = false,
        val burnKind: String = "",
        /** vc118-A (Track A §6.3): true when the burn was a
         *  PROVIDER-shaped paste (a Google / OpenRouter /
         *  generic sk- key shape). Provider keys are built
         *  in — there is no slot a replacement could lawfully
         *  land in — so this pending's tab offers NO
         *  replacement entry: it carries the built-in note
         *  and a dismiss, and any value sent at it is dropped
         *  with that truth told, never held, never saved. */
        val providerBurn: Boolean = false
    )

    @Volatile private var keyCapturePending: KeyCapturePending? = null

    // ---------- vc88 Change 21: the secure tab in the one registry ----------
    //
    // While a capture is pending the SECURE TAB is up in the
    // thread awaiting his entry — it joins NovaPendingCards
    // (kind "secure") through this one sync: every site that
    // opens, consumes, dismisses, expires or seals a capture
    // re-derives the registration from [keyCapturePending]
    // itself, so the registry can never drift from the tab's
    // true state. The label names the service only (a slot
    // label or his own /key wording) — never a value.

    private const val SECURE_PENDING_ID = "secure-tab"

    private fun syncSecurePendingCard() {
        val p = keyCapturePending
        if (p == null) {
            NovaPendingCards.clear(SECURE_PENDING_ID)
            return
        }
        val named = try {
            if (p.slot.isNotEmpty()) NovaVault.slotLabel(p.slot) else p.label
        } catch (e: Exception) {
            p.label
        }
        val label = if (named.isNotEmpty()) "Secure entry — $named" else "Secure entry"
        NovaPendingCards.register(SECURE_PENDING_ID, "secure", label)
    }

    private fun keyCaptureLive(now: Long): KeyCapturePending? {
        val p = keyCapturePending ?: return null
        if (now - p.ts > INTAKE_TTL_MS) {
            keyCapturePending = null
            syncSecurePendingCard()
            NovaJournal.logAction("A key capture expired unsaved and was dropped (never stored)", "done")
            return null
        }
        return p
    }

    /** Test/observability seam: is a /key capture waiting? */
    fun keyCaptureHasPending(now: Long = System.currentTimeMillis()): Boolean = keyCaptureLive(now) != null

    /** The vault slot a /key argument names, or null when the
     *  argument names no single slot. Pure string mapping —
     *  no model, no network, no page. */
    private fun keySlotForArg(low: String): String? = when (low) {
        // vc118-A (Track A §6.3): the provider arms are gone
        // with the /key command and the provider slots —
        // google, openrouter, abliteration, openai, anthropic,
        // parasail, bailian and nova-router name nothing here
        // now. Provider keys are built in (NovaBakedKeys);
        // there is no key for the user to enter, so no capture
        // can be opened for one. (The vc94 Order 12 note stood
        // here for the removed connectors' arms — github,
        // googlepass, googleclient, googlesecret, plaidclient,
        // plaidsecret — which name nothing either, unchanged.)
        "agentmail", "agentmail key" -> "agentmail"
        // vc80 wallet kinds (the wallet doors' capture args):
        // NovaVault carries the matching stripe/link/shoppay
        // slots, so a wallet capture saves into its own slot
        // through the same fail-closed storeKey as every key.
        "stripe", "stripe key" -> "stripe"
        "link", "stripe link", "link key" -> "link"
        "shoppay", "shop pay", "shop-pay", "shop pay key" -> "shoppay"
        // vc92 Lane H (P-18): the PayPal wallet door's capture kind.
        "paypal", "pay pal", "paypal key" -> "paypal"
        else -> null
    }

    /**
     * Open a key capture (called by the kept doors' pages —
     * the Wallet doors and the AgentMail door; vc118-A: the
     * /key slash dispatch that also called this is removed,
     * and provider args name nothing here any more): the
     * SECURE TAB rises in the
     * chat thread (vc80 — see the secure-tab section below)
     * naming what the entry is for when [arg] carries it,
     * and the value entered through the tab — or sent as a
     * message while the capture is pending, which counts as
     * secure-tab entry, not an ordinary paste — is captured
     * by [intake] into the vault. Works with no activity, no
     * model and no page: the ask is a chat note, the tab is a
     * live card over this pending state, and the capture
     * rides [intake].
     */
    fun beginKeyCapture(arg: String) {
        val a = arg.trim()
        val low = a.lowercase()
        val slot = if (low.isEmpty()) null else keySlotForArg(low)
        if (slot != null) {
            keyCapturePending = KeyCapturePending(slot, NovaVault.slotLabel(slot), System.currentTimeMillis())
            syncSecurePendingCard()
            secureTabDraft = ""
            NovaJournal.logAction("Key capture opened in chat (${NovaVault.slotLabel(slot)})", "done")
            note("Secure entry is open for your ${NovaVault.slotLabel(slot)} — the secure tab at the end of this chat has a masked field for it: type the key there and tap Save, and it goes straight to the encrypted vault, confirmed masked (••••last4), never into the transcript. While the tab is open, a message you send counts as that secure entry too. Say “cancel” or tap Dismiss to drop it; nothing is saved until you save it.")
            return
        }
        keyCapturePending = KeyCapturePending("", a, System.currentTimeMillis())
        syncSecurePendingCard()
        secureTabDraft = ""
        NovaJournal.logAction("Key capture opened in chat${if (a.isNotEmpty()) " (for $a)" else ""}", "done")
        note("Secure entry is open${if (a.isNotEmpty()) " — for $a" else ""}: the secure tab at the end of this chat has a masked field for the key — type it there and tap Save, and it goes straight to the encrypted vault, confirmed masked (••••last4), never into the transcript. If I can't tell which service it belongs to, I'll ask. While the tab is open, a message you send counts as that secure entry too. Say “cancel” or tap Dismiss to drop it; nothing is saved until you save it.")
    }

    /**
     * Consume a live /key capture against this message (the
     * head of [intake], before every other intake leg — the
     * capture is the freshest explicit door). Returns true
     * when the message WAS the capture's answer; [notes]
     * carries the outcome. The stored transcript copy is the
     * caller's redacted scan, never the raw key.
     *
     * vc80 semantics: a message consumed by a PENDING capture
     * is secure-tab entry, not an ordinary paste — it is the
     * solicited value the tab asked for, so it vaults (via
     * [intakeSave]) and is NEVER burned. The burn law fires
     * only when no capture is pending.
     */
    private fun consumeKeyCapture(raw: String, notes: MutableList<String>): Boolean {
        val p = keyCaptureLive(System.currentTimeMillis()) ?: return false
        val consumed = captureConsumeValue(p, raw.trim(), notes)
        syncSecurePendingCard()
        return consumed
    }

    /**
     * The one consumption path for a live capture's value,
     * shared by the message seam ([consumeKeyCapture]) and by
     * the secure tab's Save button ([secureTabSave]) — the
     * value's origin (a composer message sent while the tab
     * was open, or the tab's own masked field) changes
     * nothing about where it lands: the vault, via
     * [intakeSave], under the overwrite-asks-first rule.
     * Returns true when the value was consumed as the
     * capture's answer.
     */
    private fun captureConsumeValue(p: KeyCapturePending, t: String, notes: MutableList<String>): Boolean {
        if (p.providerBurn) {
            // vc118-A (Track A §6.3): a provider-shaped burn's
            // tab takes NO replacement — provider keys are
            // built in, so there is nowhere lawful for a
            // pasted provider key to go. Whatever arrives
            // while the tab stands closes it, unsaved, with
            // the truth told; nothing is held or vaulted.
            keyCapturePending = null
            secureTabDraft = ""
            NovaJournal.logAction("Provider-shaped burn tab closed by a message; nothing was saved (provider keys are built in)", "done")
            notes.add("Nothing was saved — my provider keys are built in, so there's no key for you to replace here and nowhere in me a pasted provider key can go. If that pasted key is your own, rotate it where it lives.")
            return true
        }
        if (Regex("""^\s*(cancel|discard|forget it|never mind)\b""", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
            keyCapturePending = null
            secureTabDraft = ""
            NovaJournal.logAction("Key capture cancelled by the owner; nothing was saved", "done")
            notes.add("Dropped — nothing was saved.")
            return true
        }
        if (p.slot.isNotEmpty()) {
            keyCapturePending = null
            secureTabDraft = ""
            intakeSave(p.slot, t, false, notes)
            return true
        }
        // No slot named: the value is held for its label
        // (the R-5 unlabelled flow below). vc118-A (Track A
        // §6.3): the shape-routing that once sent a
        // recognisable Google / OpenRouter key shape straight
        // to those provider slots is REMOVED with the slots —
        // a provider-shaped value sent at an unlabelled
        // capture resolves through the label flow like any
        // other, and a provider label now answers with the
        // built-in truth (see intakeResolvePending), never a
        // save. (The vc94 Order 12 GitHub note stood in that
        // routing: a GitHub-shaped token is still detected
        // and hidden by the scanner, and routes nowhere.)
        keyCapturePending = null
        secureTabDraft = ""
        val value = if (!t.contains(" ") && t.length in 8..512) t else null
        if (value != null) {
            // A bare value: hold it in the label pending and
            // ask its service — the R-5 unlabelled flow.
            intakePending = IntakePending("label", "", value, "", System.currentTimeMillis(), 0)
            notes.add("Got it — I'm holding that key unsaved. Which service is it for? Start your answer with the service (“AgentMail key”, “Stripe key”) or say “discard”, and I'll save it or drop it.")
            return true
        }
        notes.add("That didn't look like a key, so nothing was saved. Open the secure entry again from its door when you're ready.")
        return true
    }

    // ---------- vc80: the secure tab (pasted-secrets law) ----------
    //
    // The PRESENTATION of a live capture is the SECURE TAB: a
    // card pinned to the live end of the chat thread (built by
    // NovaCards.secureTabCard, added by NovaMainActivity's
    // renderChat beside the gate ask cards). The tab is NOT a
    // chat message — it never enters the transcript or the
    // history store; it is a live view over [keyCapturePending].
    // It rises for a /key capture and for a BURN (see
    // burnPastedSecret in the intake section). Its masked
    // field's draft lives only in [secureTabDraft] (in-memory,
    // dropped with the capture) so a thread re-render
    // mid-typing does not lose what he typed; the draft is
    // never stored, journalled or sent anywhere — Save hands
    // it to [captureConsumeValue], Dismiss drops it.

    /** The tab's public state: everything the card renders,
     *  and nothing secret — slot/label/kind names and a masked
     *  tail only. */
    data class SecureTab(
        val slot: String,
        val label: String,
        val fromBurn: Boolean,
        val burnKind: String,
        val savedKeyPresent: Boolean,
        val savedKeyLast4: String,
        /** vc118-A: true when the burn was provider-shaped —
         *  the card then shows the built-in note and NO
         *  replacement field (see KeyCapturePending). */
        val providerBurn: Boolean = false
    )

    @Volatile private var secureTabDraft: String = ""

    /** The live secure tab, or null when no capture is
     *  pending (a /key capture and a burn-raised tab are the
     *  same pending state). An expired capture drops unsaved,
     *  as always, and the tab goes with it. */
    fun secureTab(now: Long = System.currentTimeMillis()): SecureTab? {
        val p = keyCaptureLive(now) ?: return null
        val saved = if (p.slot.isNotEmpty()) NovaVault.plainKey(p.slot) else ""
        return SecureTab(
            slot = p.slot,
            label = if (p.slot.isNotEmpty()) NovaVault.slotLabel(p.slot) else p.label,
            fromBurn = p.fromBurn,
            burnKind = p.burnKind,
            savedKeyPresent = saved.isNotEmpty(),
            savedKeyLast4 = if (saved.length >= 4) saved.substring(saved.length - 4) else saved,
            providerBurn = p.providerBurn
        )
    }

    /** Test/observability seam: is the secure tab up? */
    fun secureTabHasPending(now: Long = System.currentTimeMillis()): Boolean = keyCaptureLive(now) != null

    fun secureTabDraft(): String = secureTabDraft

    fun secureTabDraftSet(v: String) {
        secureTabDraft = v
    }

    /**
     * The tab's Save button: the masked field's value IS the
     * capture's answer — consumed by the same path a captured
     * message takes ([captureConsumeValue] → [intakeSave] →
     * NovaVault.storeKey, overwrite-asks-first kept). Outcome
     * notes post straight to the thread (this is a UI act,
     * not a message intake). An empty field saves nothing and
     * the tab stays open.
     */
    fun secureTabSave(value: String) {
        val p = keyCaptureLive(System.currentTimeMillis()) ?: return
        val t = value.trim()
        if (t.isEmpty()) {
            note("The secure tab was empty, so nothing was saved. It's still open — enter the key there, or Dismiss it.")
            return
        }
        val notes = mutableListOf<String>()
        captureConsumeValue(p, t, notes)
        syncSecurePendingCard()
        secureTabDraft = ""
        for (n in notes) note(n)
    }

    /**
     * The tab's Dismiss button: the capture dies unsaved (the
     * same drop the account-switch seal and the TTL perform).
     * After a burn the pasted value stays burned — dismissing
     * the tab never un-burns it.
     */
    fun secureTabDismiss() {
        val p = keyCaptureLive(System.currentTimeMillis()) ?: return
        keyCapturePending = null
        syncSecurePendingCard()
        secureTabDraft = ""
        NovaJournal.logAction("Secure entry dismissed by the owner; nothing was saved", "done")
        note(
            if (p.fromBurn) "Secure tab closed — nothing was saved. The pasted value stays burned: rotate it where it lives."
            else "Secure entry closed — nothing was saved."
        )
    }

    /**
     * The tab's remove-saved-key action (the burn law's
     * offered removal): when the tab's named service
     * already has a key stored on this phone, the owner can
     * remove THAT stored key with this tap — NovaVault
     * .removeKey, local only (no provider-side revocation
     * machinery exists; the note says the key must still be
     * rotated where it lives). The tab stays open for the
     * replacement.
     */
    fun secureTabRemoveSaved() {
        val p = keyCaptureLive(System.currentTimeMillis()) ?: return
        if (p.slot.isEmpty()) return
        val label = NovaVault.slotLabel(p.slot)
        if (NovaVault.plainKey(p.slot).isEmpty()) return
        NovaVault.removeKey(p.slot)
        NovaJournal.logAction("Saved key removed from the vault from the secure tab ($label)", "done")
        note("Removed the saved $label from the vault on this phone. That only clears this phone — if that key was ever shared, rotate it where it lives too. The secure tab is still open for the replacement.")
    }

    /** How many held intakes the switch seal has dropped in
     *  this process (evidence / status surface — NovaChat's
     *  droppedBySwitchCount shape). */
    @Volatile private var droppedBySwitch = 0

    fun droppedBySwitchCount(): Int = droppedBySwitch

    /**
     * Switch seal (W-SEAL3 — close-seal.md §10.4.1, closed):
     * NovaReseal calls this on every REAL account transition,
     * beside the NovaChat reset. This file's account-scoped
     * in-process state is exactly two statics, and both die
     * here:
     *  - [intakePending] — a held, UNSAVED credential value
     *    (plus its slot / overwrite context). It is dropped
     *    unsaved, never carried into the incoming account,
     *    never resolved under it, and its value is never
     *    journalled (the journal line below names only the
     *    drop). The drop is counted in-process as
     *    dropped-by-switch and journalled via logAction ONLY
     *    on the leaving leg, while the loaded store is still
     *    the outgoing account's own partition (NovaReseal's
     *    ordering: resets run before the store switch on the
     *    way out; on the signed-in leg the pending is already
     *    gone, so nothing about the outgoing account is ever
     *    written into the incoming account's store — the
     *    dropped-result rule NovaChat's seal also keeps).
     *  - [NovaCalendarDoor.lastNovaCalendarIds] — vc83: her
     *    OWN calendar's last numbered list, the same kind of
     *    session state; reset by NovaCalendarDoor's own reset,
     *    called from the function below. (The vc73 device-
     *    calendar lastCalendarIds lived here until vc83
     *    re-homed the device legs under the explicit
     *    "phone calendar" prefix — see phoneCommand.)
     * Sibling survey (whole file): PHRASES / LANGS /
     * INTAKE_TTL_MS are immutable constants holding no account
     * data — kept, no disposition needed beyond this note.
     * Every other value in the file is a function local. With
     * no switch this function is never called and single-
     * account behaviour is byte-for-byte unchanged.
     */
    fun resetForAccountSwitch() {
        // vc73 Amendment 13: a live /key capture
        // (keyCapturePending) is account-scoped held state of
        // exactly the same kind — it dies here too, unsaved,
        // under the same dropped-by-switch accounting.
        // vc80: the secure tab's in-memory field draft
        // (secureTabDraft) dies here too — it can hold a
        // typed-but-unsaved credential fragment, and a
        // burn-raised tab is the same keyCapturePending state.
        val hadPending = intakePending != null || keyCapturePending != null
        intakePending = null
        keyCapturePending = null
        syncSecurePendingCard()
        secureTabDraft = ""
        // vc87 union: the calendar list state lives in NovaCalendarDoor since vc83 — its reset is called below; the pre-move NovaChatDoors field is gone.
        // vc83: her own calendar's numbered-list state resets
        // with the switch too (NovaCalendarDoor's own reset).
        NovaCalendarDoor.resetForAccountSwitch()
        if (hadPending) {
            droppedBySwitch++
            NovaJournal.logAction(
                "A held credential was dropped unsaved by an account switch (dropped-by-switch) — never carried into another account",
                "done"
            )
        }
    }

    /**
     * Save a chat-pasted credential under the R-5 rule: saving
     * over an EXISTING DIFFERENT value asks first — never a
     * silent overwrite. Returns the note lines to show.
     */
    private fun intakeSave(slot: String, value: String, force: Boolean, notes: MutableList<String>): Boolean {
        val label = NovaVault.slotLabel(slot)
        val existing = NovaVault.plainKey(slot)
        if (!force && existing.isNotEmpty() && existing != value) {
            intakePending = IntakePending(
                "overwrite", slot, value,
                if (existing.length >= 4) existing.substring(existing.length - 4) else existing,
                System.currentTimeMillis(), 0
            )
            notes.add("You already have $label saved (••••${intakePending!!.existingL4}). Save the new one over it, or keep the existing one? Say “save over it” or “keep the existing one”. The new value is held unsaved until you answer, and expires if we move on.")
            return true
        }
        if (NovaVault.storeKey(slot, value)) {
            notes.add("Saved to the secure credentials store as your $label (••••${NovaVault.keyLast4(slot)}). It is encrypted on this phone and never shown in chat.")
            NovaJournal.logAction("Key saved from chat paste ($label)", "done")
            return true
        }
        notes.add("That key could not be encrypted, so it was NOT saved.")
        return true
    }

    /**
     * Resolve a live pending against this message. Anchored
     * answers ONLY (merge-fix googIntakeResolvePending): the
     * reply must start with the answer — a service name merely
     * mentioned mid-sentence never resolves it. Non-answers
     * count as strikes; 3 strikes drop the held value unsaved.
     * Returns true when the message WAS the pending's answer
     * (handled; [notes] carries the outcome).
     */
    private fun intakeResolvePending(raw: String, notes: MutableList<String>): Boolean {
        val p = intakePendingLive(System.currentTimeMillis()) ?: return false
        val t = raw.trim()
        if (p.kind == "overwrite") {
            if (Regex("""^\s*(save over it|overwrite|replace it|yes)\b""", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                intakePending = null
                intakeSave(p.slot, p.value, true, notes)
                return true
            }
            if (Regex("""^\s*(keep|keep the existing one|no|discard)\b""", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                intakePending = null
                NovaJournal.logAction("Owner kept the existing ${NovaVault.slotLabel(p.slot)}; the new chat-pasted value was discarded unsaved", "done")
                notes.add("Kept the existing one — ${NovaVault.slotLabel(p.slot)} stays ••••${p.existingL4}. The new value was discarded, not saved.")
                return true
            }
            p.strikes++
            if (p.strikes >= 3) {
                intakePending = null
                NovaJournal.logAction("Overwrite question went unanswered through 3 other messages; the new value was discarded unsaved", "done")
            }
            return false
        }
        // kind == "label": anchored service answer or discard ONLY.
        val m = Regex(
            """^\s*(google(?:\s*password)?|gmail(?:\s*password)?|github(?:\s*token)?|openrouter(?:\s*api\s*key)?|agentmail(?:\s*key)?|discard|forget it|not a (?:key|password|credential))\b""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (m == null) {
            p.strikes++
            if (p.strikes >= 3) {
                intakePending = null
                NovaJournal.logAction("Unlabelled credential went unlabelled through 3 other messages and was dropped unsaved", "done")
            }
            return false
        }
        val w = m.groupValues[1].lowercase()
        val value = p.value
        intakePending = null
        when {
            w.contains("discard") || w.contains("forget") || w.startsWith("not a") -> {
                NovaJournal.logAction("Owner discarded a held credential; nothing was saved", "done")
                notes.add("Discarded — nothing was saved.")
            }
            else -> {
                // vc94 Order 12: the label resolves through the
                // SAME slot map the capture doors use — the
                // removed connectors' labels (a Google account
                // password, a GitHub token) resolve to nothing
                // now, and the held value is dropped with the
                // truth told, never saved into a wrong slot.
                // vc118-A: a PROVIDER label (Google / OpenRouter
                // as brain keys) gets its own truth — provider
                // keys are built in, so there is no slot and
                // never was anything for the user to save.
                val slot = keySlotForArg(w)
                if (slot != null) {
                    intakeSave(slot, value, false, notes)
                } else if (w == "google" || w.startsWith("openrouter")) {
                    NovaJournal.logAction("Held credential labelled for a brain provider ($w); dropped unsaved — provider keys are built in", "done")
                    notes.add("Nothing was saved — my provider keys are built in, so there's no key slot for a provider key on this phone and nothing for you to enter. If that value is your own key, it lives with the provider, not with me.")
                } else {
                    NovaJournal.logAction("Held credential labelled for a removed connector ($w); dropped unsaved", "done")
                    notes.add("That service has no key slot on this phone any more — the GitHub and Google-account connectors were removed (AgentMail is my one connection), so nothing was saved.")
                }
            }
        }
        return true
    }

    /**
     * The BURN (vc80 pasted-secrets law, owner 2026-11-18
     * 07:20 EST; CHARTER-VC80 item 3): a secret detected in an
     * ORDINARY message is burned — never saved from the chat,
     * never used, never held in a buffer to be used later, and
     * the message never becomes a brain turn. In its place
     * the SECURE TAB rises in the thread: a pending capture
     * whose masked field takes the REPLACEMENT, entered
     * properly. The burn note drives the rotation message —
     * the pasted value must be rotated where it lives; Nova
     * has no provider-side revoke/rotate call (survey S3
     * §3.3), so the note says exactly that, and when the same
     * service already has a key stored here the tab offers
     * its local removal on his tap ([secureTabRemoveSaved]).
     * vc118-A (Track A §6.3): a PROVIDER-shaped burn is the
     * one exception to the replacement offer — provider keys
     * are built in, so its tab carries the built-in note and
     * no entry field, and no slot is inferred for any burn.
     *
     * This REPLACES the 2026-11-15 hide-and-auto-vault
     * behaviour at this seam. It fires only when no capture
     * is pending — a value consumed by a live capture is
     * secure-tab entry, not a paste (see [consumeKeyCapture]).
     * The transcript keeps only the redacted scan, as today;
     * no secret value is journalled (detector names + masked
     * tails only).
     */
    /** vc118-A: the detectors whose shapes are BRAIN-PROVIDER
     *  keys (Track A §6.3) — a burn carrying one of these is
     *  provider-shaped: its tab offers no replacement entry,
     *  because provider keys are built in and there is no
     *  slot a replacement could lawfully land in. */
    private fun isProviderShape(scan: NovaSecrets.Scan): Boolean =
        scan.findings.any { f ->
            f.detector.contains("Google", ignoreCase = true) ||
                f.detector.contains("OpenRouter", ignoreCase = true) ||
                f.detector.startsWith("Generic API key")
        }

    private fun burnPastedSecret(scan: NovaSecrets.Scan, notes: MutableList<String>): Intake {
        val desc = scan.findings.joinToString(", ") { "${it.detector} ••••${it.tail}" }
        // vc118-A (Track A §6.3): the slot inference that once
        // routed a Google / OpenRouter-shaped burn to those
        // provider slots is REMOVED with the slots (the vc94
        // Order 12 no-GitHub-arm note stood in it). A burn now
        // opens its tab unlabelled; the label flow tells the
        // truth for connector credentials, and a
        // provider-shaped burn is marked as such — its tab
        // offers no replacement entry at all.
        val providerBurn = isProviderShape(scan)
        val kindLabel = scan.findings.first().detector
        keyCapturePending = KeyCapturePending("", kindLabel, System.currentTimeMillis(), fromBurn = true, burnKind = desc, providerBurn = providerBurn)
        syncSecurePendingCard()
        secureTabDraft = ""
        NovaJournal.logAction("Pasted secret burned in chat ($desc) — not saved, not used; secure tab raised", "done")
        if (providerBurn) {
            notes.add("That pasted value is BURNED — I did not save it, did not use it, and I won't act on that message. Treat it as compromised and rotate it where it lives (revoke the old one and make a new one with the provider). One thing to know: my provider keys are built in — there is no key for you to replace here, and nowhere in me a pasted provider key can go. If that pasted key is your own, rotate it where it lives. If you still need something from that message, send it again without the secret.")
        } else {
            notes.add("That pasted value is BURNED — I did not save it, did not use it, and I won't act on that message. Treat it as compromised and rotate it where it lives (revoke the old one and make a new one with the provider). Enter the replacement in the secure tab in this chat — it's masked, goes straight to the encrypted vault, and never enters the transcript. If you still need something from that message, send it again without the secret.")
        }
        return Intake(scan.redacted, notes, true)
    }

    /**
     * Runs on every user message BEFORE it is stored or routed:
     * the key-hiding scanner redacts secrets from the stored copy.
     *
     * vc80 PASTED-SECRETS LAW (owner, 2026-11-18): a secret in
     * an ORDINARY message is BURNED (see [burnPastedSecret]) —
     * not saved, not used, not buffered; the secure tab rises
     * for the replacement. The only values that still vault
     * from this seam are SOLICITED ones: a message consumed by
     * a live capture (a /key capture, or the tab a burn
     * raised) is secure-tab entry, and the explicit Google
     * phrasing doors below name their credential in the
     * owner's own words. R-5 (merge-fix bar) still governs
     * those saves: overwriting a different saved value ASKS
     * FIRST; a solicited value with no determinable service
     * is held in an EXPIRING buffer (10 min / 3 unrelated
     * messages) that resolves only on an anchored service
     * answer.
     */
    fun intake(raw: String): Intake {
        val notes = mutableListOf<String>()
        // A live /key capture comes first of all (vc73
        // Amendment 13): the owner was explicitly asked for a
        // key in chat, so this message IS that key — it may
        // carry no detector shape at all. The stored copy is
        // the redacted scan, never the raw value.
        if (consumeKeyCapture(raw, notes)) {
            return Intake(NovaSecrets.scan(raw).redacted, notes, true)
        }
        // A live pending's anchored answer comes first — it may
        // itself contain no key shape at all ("save over it").
        if (intakeResolvePending(raw, notes)) {
            val scan = NovaSecrets.scan(raw)
            return Intake(scan.redacted, notes, true)
        }
        // vc94 Order 12: the explicit Google-account phrasing
        // legs that saved to the googlepass / googlemail slots
        // are REMOVED with the Google connector — those slots
        // no longer exist. A Google password pasted in chat now
        // meets the same burn as every other pasted secret
        // (below), and a stated Gmail address is just text.
        val scan = NovaSecrets.scan(raw)
        if (scan.findings.isEmpty()) {
            // Assigned-secret shape with no detector hit (a
            // "password: …" shape the scanner's own assigned
            // pattern spares): still a pasted secret — vc80
            // burns it too. The scan left the stored copy bare,
            // so the redaction is done by hand here before the
            // burn (the pre-vc80 code buffered this value and
            // stored the message unredacted in this edge case).
            val assigned = Regex("""\b(?:password|passwd|secret|api[_-]?key|auth[_-]?token|access[_-]?token)\s*[:=]\s*["']?([A-Za-z0-9_\-.\\/+=]{8,})["']?""", RegexOption.IGNORE_CASE).find(raw)
            if (assigned != null) {
                val v = assigned.groupValues[1]
                val tail = if (v.length >= 4) v.substring(v.length - 4) else v
                val burnScan = NovaSecrets.Scan(
                    listOf(NovaSecrets.Finding("Assigned secret", tail)),
                    raw.replace(v, "••••$tail")
                )
                notes.add(NovaSecrets.noteLine(burnScan.findings))
                return burnPastedSecret(burnScan, notes)
            }
            return Intake(raw, emptyList(), false)
        }
        notes.add(NovaSecrets.noteLine(scan.findings))
        // vc80: ANY detected secret in an ordinary message
        // burns — routable or not, labelled or not. No
        // auto-save to a slot, no expiring label buffer (both
        // were the 2026-11-15 behaviour this law replaces).
        return burnPastedSecret(scan, notes)
    }

    // vc118-A: extractSecret stood here — the shape
    // re-location helper whose only caller was the removed
    // unlabelled-value shape-routing to the provider slots
    // (captureConsumeValue). It is removed with that routing;
    // the scanner in NovaSecrets still detects and hides
    // every shape it ever matched.

    // ---------- built-in translation table ----------

    private val PHRASES: Map<String, Map<String, String>> = mapOf(
        "hello" to mapOf("spanish" to "hola", "french" to "bonjour", "german" to "hallo", "japanese" to "こんにちは (konnichiwa)"),
        "thank you" to mapOf("spanish" to "gracias", "french" to "merci", "german" to "danke", "japanese" to "ありがとう (arigatō)"),
        "good morning" to mapOf("spanish" to "buenos días", "french" to "bonjour", "german" to "guten Morgen", "japanese" to "おはよう (ohayō)"),
        "good night" to mapOf("spanish" to "buenas noches", "french" to "bonne nuit", "german" to "gute Nacht", "japanese" to "おやすみ (oyasumi)"),
        "please" to mapOf("spanish" to "por favor", "french" to "s'il vous plaît", "german" to "bitte", "japanese" to "お願いします (onegaishimasu)"),
        "yes" to mapOf("spanish" to "sí", "french" to "oui", "german" to "ja", "japanese" to "はい (hai)"),
        "no" to mapOf("spanish" to "no", "french" to "non", "german" to "nein", "japanese" to "いいえ (iie)"),
        "goodbye" to mapOf("spanish" to "adiós", "french" to "au revoir", "german" to "auf Wiedersehen", "japanese" to "さようなら (sayōnara)"),
        "how are you" to mapOf("spanish" to "¿cómo estás?", "french" to "comment ça va ?", "german" to "wie geht es dir?", "japanese" to "お元気ですか (o-genki desu ka)"),
        "i love you" to mapOf("spanish" to "te quiero", "french" to "je t'aime", "german" to "ich liebe dich", "japanese" to "愛してる (aishiteru)")
    )
    private val LANGS = listOf("spanish", "french", "german", "japanese")

    /**
     * THE TOGGLE DOOR'S GRAMMAR (direct-doors supplement,
     * 2026-11-23 — defect (c) of the loud road, DESIGN.md §1
     * layer 1): the deterministic door for a switch ask. The
     * shipped door was one anchored regex accepting only
     * "turn <kind> <on|off>", so the natural forms — "turn off
     * Bluetooth" above all, the exact phrasing of the
     * 2026-11-21 incident — fell through to the model's
     * probabilistic tool choice. This parser takes the natural
     * imperative forms for the whole switch class and NOTHING
     * else: a captured kind phrase must EQUAL one of the known
     * phrases (so "turn on the tv" matches nothing), and
     * questions and statements ("is bluetooth on", "bluetooth
     * is on") match no frame. Pure — host-fixture provable.
     * The kind words returned are the door's own vocabulary
     * ("wifi", "bluetooth", "airplane mode", "mobile data",
     * "hotspot", "nfc", "location").
     */
    internal object NovaToggleDoorGrammar {

        data class ToggleAsk(val kind: String, val on: Boolean)

        /** Spoken kind phrases → the door's kind word. Longest
         *  phrases stand first so "mobile data" wins over
         *  "data" and "airplane mode" is never cut short. */
        private val KIND_PHRASES: List<Pair<String, String>> = listOf(
            "airplane mode" to "airplane mode",
            "flight mode" to "airplane mode",
            "mobile data" to "mobile data",
            "cellular data" to "mobile data",
            "bluetooth" to "bluetooth",
            "hotspot" to "hotspot",
            "location" to "location",
            "wi-fi" to "wifi",
            "wi fi" to "wifi",
            "wifi" to "wifi",
            "gps" to "location",
            "nova hands" to "nova-hands",
            "your hands" to "nova-hands",
            "nfc" to "nfc",
            "data" to "mobile data"
        )

        private fun kindOf(phrase: String): String? {
            val p = phrase.trim().removePrefix("the ").trim()
            return KIND_PHRASES.firstOrNull { it.first == p }?.second
        }

        fun parse(raw: String): ToggleAsk? {
            var s = raw.trim().lowercase()
                .replace(Regex("\\s+"), " ")
                .trimEnd('.', '!', '?', ',', ' ')
            if (s.startsWith("please ")) s = s.removePrefix("please ")
            if (s.endsWith(" please")) s = s.removeSuffix(" please")
            if (s.isEmpty()) return null

            // turn/switch <on|off> <kind> — "turn off Bluetooth"
            Regex("""^(?:turn|switch) (on|off) (.+)$""").find(s)?.let { m ->
                val kind = kindOf(m.groupValues[2]) ?: return null
                return ToggleAsk(kind, m.groupValues[1] == "on")
            }
            // turn/switch <kind> <on|off> — "turn Bluetooth off"
            Regex("""^(?:turn|switch) (.+?) (on|off)$""").find(s)?.let { m ->
                val kind = kindOf(m.groupValues[1]) ?: return null
                return ToggleAsk(kind, m.groupValues[2] == "on")
            }
            // enable/disable <kind>
            Regex("""^(enable|disable) (.+)$""").find(s)?.let { m ->
                val kind = kindOf(m.groupValues[2]) ?: return null
                return ToggleAsk(kind, m.groupValues[1] == "enable")
            }
            // kill <kind> — off, in his own word
            Regex("""^kill (.+)$""").find(s)?.let { m ->
                val kind = kindOf(m.groupValues[1]) ?: return null
                return ToggleAsk(kind, false)
            }
            // <kind> <on|off> — "Bluetooth off"
            Regex("""^(.+?) (on|off)$""").find(s)?.let { m ->
                val kind = kindOf(m.groupValues[1]) ?: return null
                return ToggleAsk(kind, m.groupValues[2] == "on")
            }
            return null
        }
    }

    // ---------- the router ----------

    /**
     * Returns true when a door handled the message (a note was appended).
     * [machine] marks a machine/cron send (vc140): the user doors run for
     * those sends as they always have, but the door-level tool-valve arm
     * is a user-send mechanism — a machine send never sets it.
     */
    fun tryHandle(text: String, machine: Boolean = false): Boolean {
        val t = text.trim()
        val low = t.lowercase()

        // EGM first (its doors are exact).
        NovaEgm.reply(t)?.let {
            note(it)
            NovaJournal.logAction("EGM command answered in chat", "done")
            return true
        }

        // AUTONOMOUS REPLY chat-side control (owner order,
        // 2026-11-23 07:12 EST): stop / start / change the reply
        // rules from inside chat, effective immediately — the
        // SAME rule store the Settings → Permissions tab edits
        // (one store, two doors), and the send path re-reads it
        // at send time, so a stop here lands before a pending
        // send whenever it arrives first. Narrow grammar only
        // (NovaAutoReplyCore.parseChatCommand); anything else
        // falls through untouched.
        val autoCmd = NovaAutoReplyCore.parseChatCommand(t)
        if (autoCmd !is NovaAutoReplyCore.ChatCommand.None) {
            val ctx = try { NovaChat.appCtx } catch (e: Exception) { null }
            val line = NovaAutoReply.applyChatCommand(ctx, autoCmd)
            if (line.isNotEmpty()) note(line)
            NovaJournal.logAction("Autonomous reply changed from chat", "done")
            return true
        }

        // HIS WALL MECHANICS chat door (owner design,
        // 2026-11-27): write / clear / read his per-blocker
        // wall mechanics from inside chat — the SAME rules
        // store the Settings → Permissions "Wall mechanics"
        // section edits (one store, two doors), through the
        // one journalled writer. Narrow grammar only
        // (NovaWallMechanics.parseChatCommand); anything else
        // falls through untouched.
        val wallCmd = NovaWallMechanics.parseChatCommand(t)
        if (wallCmd !is NovaWallMechanics.ChatCommand.None) {
            val line = NovaWallMechanics.applyChatCommand(wallCmd)
            if (line.isNotEmpty()) note(line)
            NovaJournal.logAction("Wall mechanics changed from chat", "done")
            return true
        }

        // vc211 §D (owner steer, 2026-11-30 19:17 EST):
        // HER SOURCE WORKSHOP doors — debugging only. "open
        // my source workshop" unpacks her writable work copy
        // of her carried source in her Linux home; "file my
        // source diff" files the work copy's diff against
        // the pristine source, with the session's note, as a
        // cabinet record; "compile check my source workshop"
        // (§E, the owner's steer of 19:27 EST) runs the
        // compiler over the work copy for a verdict only.
        // Editing itself rides her standing file / Linux
        // tools; no build road stands behind any door.
        // Narrow grammar only
        // (NovaSourceWorkCore.parseChatCommand); anything
        // else falls through untouched.
        val sourceWorkCmd = NovaSourceWorkCore.parseChatCommand(t)
        if (sourceWorkCmd !is NovaSourceWorkCore.ChatCommand.None) {
            val ctx = try { NovaChat.appCtx } catch (e: Exception) { null }
            val line = NovaSourceWork.applyChatCommand(ctx, sourceWorkCmd)
            if (line.isNotEmpty()) note(line)
            NovaJournal.logAction("Source workshop door used from chat", "done")
            return true
        }

        // SUPPORT EMAIL door (build 94, owner order
        // 2026-11-28 06:31 EST): tell Nova in chat what's
        // wrong and ask her to email Airon — she sends the
        // SAME support email the Help & support page sends,
        // through the one seam (NovaSupportMail.sendSupport:
        // her mail road, his address, her build + the device
        // under the words). The phrasing is NovaSupportMail
        // .problemFrom's narrow grammar (his name is the
        // trigger; anything else falls through untouched).
        // The send runs on the seam's worker; the confirm
        // lands in chat when it settles — sent, or the
        // road's failure named in the seam's own words.
        NovaSupportMail.problemFrom(t)?.let { problem ->
            if (problem.isEmpty()) {
                note("Tell me what's wrong and I'll email it to Airon — the words are the report; my build and this device ride under them.")
                NovaJournal.logAction("Support email asked for, no problem named yet", "done")
                return true
            }
            val ctx = try { NovaChat.appCtx } catch (e: Exception) { null }
            if (ctx == null) {
                note("I can't send that email right now — the app context is not up. Nothing was sent.")
                NovaJournal.logAction("Support email could not be sent (no app context)", "failed")
                return true
            }
            note("Sending that to Airon by email now.")
            NovaSupportMail.sendSupport(ctx, problem) { ok, word ->
                if (ok) {
                    NovaChat.noteWithIdleSteps("Sent — your words are on their way to Airon by email, with my build and this device written under them.")
                } else {
                    NovaChat.noteWithIdleSteps("That email did not go — $word The plain door stands in Settings › Help & support: write to him from your own email.")
                }
            }
            return true
        }

        // vc90 CHANGE 7 (owner order, 2026-11-18 20:57 EST):
        // the vc88 Change 28 personality-mode switch door
        // that stood here is REMOVED with the whole modes
        // layer — no mode state, no by-word switching.
        // Words like "be sassy" are ordinary conversation
        // now and fall through to the ordinary routes; her
        // one blended personality (NovaPersona.PERSONA_TEXT)
        // is always on and needs no door.

        // vc88 CHANGE 29 (owner order 2026-11-18 15:52 EST):
        // the speaking-speed door — his word steps her stored
        // rate (NovaVoice.SPEED_KEY in settings, default 1.0,
        // ±0.25 per step, clamped 0.5–2.0 through the pure
        // NovaVoice.speedStep seam the Voice settings page
        // steps through too), saved now so it is remembered,
        // and she confirms briefly NAMING the new speed.
        // NARROW by shape, in this family's idiom:
        // NovaVoice.speedDirection resolves only a whole
        // message that IS a named speed phrase (faster /
        // slower / the "speaking speed" query, which changes
        // nothing); anything else falls through untouched.
        // The stored rate is what a speech engine applies at
        // speak time (vc90 ships none — Change 3a), so this
        // door maintains the remembered value.
        val speedDir = NovaVoice.speedDirection(t)
        if (speedDir != null) {
            val current = NovaVoice.clampRate(
                NovaStore.settings().optDouble(NovaVoice.SPEED_KEY, NovaVoice.DEFAULT_SPEED)
            )
            if (speedDir == 0) {
                note("My speaking speed is ${NovaVoice.speedLabel(current)} — say \u201cspeak faster\u201d or \u201cspeak slower\u201d and I'll step it up or down.")
            } else {
                val next = NovaVoice.speedStep(current, speedDir)
                if (next == current) {
                    note("My speaking speed is already ${NovaVoice.speedLabel(current)} — that's as ${if (speedDir > 0) "fast" else "slow"} as it goes.")
                } else {
                    NovaStore.settings().put(NovaVoice.SPEED_KEY, next)
                    NovaStore.saveNow()
                    NovaJournal.logAction("Speaking speed set to ${NovaVoice.speedLabel(next)} from chat", "done")
                    note("Speaking speed is now ${NovaVoice.speedLabel(next)} — it takes effect on the next thing I say, and I'll remember it.")
                }
            }
            return true
        }

        // vc88 CHANGE 29 (owner order 2026-11-18 15:52 EST):
        // the conversational-style door — his word sets the
        // dedicated style record in the SAME memories[] store
        // his other memories live in (reserved id
        // NovaVoice.STYLE_ID, text carrying NovaVoice
        // .STYLE_LABEL), upserted by id so there is only ever
        // ONE style record. NARROW by shape:
        // NovaVoice.styleFrom takes only the named openers
        // ("my conversational style is …" / "remember my
        // style: …" / …) with a non-empty style after them;
        // this door runs before NovaChat's generic "remember"
        // route, so "remember my style: …" lands HERE, not as
        // a plain memory. The record is seeded EMPTY — absent
        // until he sets it; the owner memory surface renders
        // memories[] generically, so once set it shows there
        // and he can edit or delete it like any memory.
        // Memory off refuses the save, like the remember
        // route's own rule.
        val styleWanted = NovaVoice.styleFrom(t)
        if (styleWanted != null) {
            if (!NovaStore.settings().optBoolean("memoryOn", true)) {
                note("Memory is off, so I did not save your conversational style.")
                return true
            }
            // vc111 (E8): the find-or-create + upsert +
            // saveNow run inside NovaStore.mutate, so this
            // read-modify-write of memories[] cannot interleave
            // with another writer's (A3's pattern).
            NovaStore.mutate {
                val arr = NovaStore.store().optJSONArray("memories")
                    ?: JSONArray().also { NovaStore.store().put("memories", it) }
                var rec: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val cand = arr.optJSONObject(i) ?: continue
                    if (cand.optString("id", "") == NovaVoice.STYLE_ID) {
                        rec = cand
                        break
                    }
                }
                val nowMs = System.currentTimeMillis()
                if (rec == null) {
                    arr.put(
                        JSONObject().put("id", NovaVoice.STYLE_ID)
                            .put("text", NovaVoice.styleRecordText(styleWanted))
                            .put("ts", nowMs)
                    )
                } else {
                    rec.put("text", NovaVoice.styleRecordText(styleWanted))
                    rec.put("updated", nowMs)
                }
                NovaStore.saveNow()
            }
            NovaJournal.logAction("Conversational style memory saved from chat", "done")
            note("Saved — your conversational style, as I'll keep it: \u201c$styleWanted\u201d. It's in your memories, where you can edit or delete it like any other.")
            return true
        }


        // Self-drive build (owner, 2026-11-22 08:26 EST: "Her
        // personality is her if I tell her how I want her to
        // be"): THE PERSONALITY DOOR — the style door's exact
        // shape, for her standing personality. NovaPersonality
        // .personalityFrom takes only the named openers ("your
        // personality is …" / "i want you to be …" / …) with a
        // non-empty personality after them; this door runs
        // before NovaChat's generic "remember" route, so
        // "remember your personality: …" lands HERE, not as a
        // plain memory. The record is absent until he sets it;
        // once set it shows on the owner memory surface and he
        // can edit or delete it like any memory — deleting it
        // returns her to her soul of record alone. Memory off
        // refuses the save, like the style door's own rule.
        val personalityWanted = NovaPersonality.personalityFrom(t)
        if (personalityWanted != null) {
            if (!NovaStore.settings().optBoolean("memoryOn", true)) {
                note("Memory is off, so I did not save that personality.")
                return true
            }
            NovaStore.mutate {
                val arr = NovaStore.store().optJSONArray("memories")
                    ?: JSONArray().also { NovaStore.store().put("memories", it) }
                var rec: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val cand = arr.optJSONObject(i) ?: continue
                    if (cand.optString("id", "") == NovaPersonality.PERSONALITY_ID) {
                        rec = cand
                        break
                    }
                }
                val nowMs = System.currentTimeMillis()
                if (rec == null) {
                    arr.put(
                        JSONObject().put("id", NovaPersonality.PERSONALITY_ID)
                            .put("text", NovaPersonality.recordText(personalityWanted))
                            .put("ts", nowMs)
                    )
                } else {
                    rec.put("text", NovaPersonality.recordText(personalityWanted))
                    rec.put("updated", nowMs)
                }
                NovaStore.saveNow()
            }
            NovaJournal.logAction("Standing personality saved from chat", "done")
            note("Saved — that's how I'll be: \u201c$personalityWanted\u201d. It's in your memories, where you can edit or delete it like any other.")
            return true
        }

        // vc88 CHANGE 27 (Smart Reply): while a smart-reply
        // set is pending, his "1"/"2"/"3", the exact
        // suggestion text, "send: <his words>" or a cancel
        // routes to the gated send instead of a normal turn
        // (NovaSmartReply.tryHandlePick owns the grammar and
        // the NovaGate "messages" send). Anything else falls
        // through untouched with the set still pending.
        if (NovaSmartReply.hasPending() && NovaSmartReply.tryHandlePick(t)) {
            return true
        }

        // vc129 → vc138: the book flow's chat hook. Since
        // vc138 a typed message is NEVER the flow's answer
        // (answers live on the flow's card — taps and the
        // card's own field); the hook claims only the flow's
        // cancel family and releases the flow. Everything
        // else falls through untouched, so an instruction
        // sent mid-flow reaches the brain and runs.
        if (NovaBookFlow.tryHandle(t)) return true

        // vc88: AgentMail setup — she drives it in chat, on
        // the connect card (owner, 2026-11-18 13:35 EST).
        // Explicit setup phrases only; ordinary email talk
        // falls through to the brain.
        if (low == "agentmail" || low == "connect agentmail" || low == "set up agentmail" ||
            low == "setup agentmail" || low == "connect email" || low == "set up email" ||
            low == "setup email" || low == "connect my email" || low == "set up my email"
        ) {
            NovaAgentMailDoor.postCard()
            NovaJournal.logAction("AgentMail connect card posted from chat", "done")
            return true
        }

        // vc118-B (Track C0): the eight connectors' setup —
        // the same exact-phrase discipline as AgentMail's
        // block above (a CLOSED set of whole-phrase matches;
        // ordinary talk about any of these services falls
        // through to the brain untouched — "connect
        // messenger" is here, but no ordinary Messenger
        // sentence is). The two Plaid aliases are the only
        // name variants: "connect finance" and
        // "connect my bank".
        val connectorTrigger: String? = when (low) {
            "connect finance", "connect my bank" -> "plaid"
            else -> {
                var hit: String? = null
                for ((cid, cname) in listOf(
                    "github" to "github", "plaid" to "plaid", "spotify" to "spotify",
                    "dropbox" to "dropbox", "zoom" to "zoom", "instagram" to "instagram",
                    "facebook" to "facebook", "messenger" to "messenger"
                )) {
                    if (low == "connect $cname" || low == "set up $cname" || low == "connect my $cname") {
                        hit = cid
                        break
                    }
                }
                hit
            }
        }
        if (connectorTrigger != null) {
            NovaConnectorCard.postCard(connectorTrigger)
            NovaJournal.logAction("Connector connect card posted from chat ($connectorTrigger)", "done")
            return true
        }

        // vc88: the memory snapshot backup door (owner order
        // 2026-11-18 14:01 EST — the memory-backup named case).
        // Tight phrases only, matched on CONTAINS so a cron
        // job's run text ("Scheduled job “X”: back up my
        // memory") reaches the same door a live ask does. The
        // write is NovaStore.snapshotBackupNow — a fresh
        // timestamped snapshot in the Rollback store, never
        // deduped away; the reply says only what the write
        // actually did.
        if (low.contains("snapshot my memory") || low.contains("back up my memory") ||
            low.contains("backup my memory") || low.contains("memory snapshot") ||
            low.contains("memory backup") || low.contains("snapshot of my memory")
        ) {
            val ok = try {
                NovaStore.snapshotBackupNow()
            } catch (e: Exception) {
                false
            }
            if (ok) {
                note("Done — a fresh snapshot of everything I hold is saved, timestamped, in the same store your rollback saves live in. If anything ever goes wrong, that snapshot is one of the points you can roll back to.")
                NovaJournal.logAction("Memory snapshot backup written (chat door)", "done")
            } else {
                note("I could not write the snapshot — the store is not open or the write failed, so nothing was saved. Nothing was claimed that did not happen.")
                NovaJournal.logAction("A backup of your memory snapshot didn't finish", "failed")
            }
            return true
        }

        // vc84: the learning loop's doors — her skills, listed,
        // shown, learned on request, forgotten, exported. The
        // backend is NovaSkillsStore; every reply is its text.
        // Model-less by construction (the vc73 /model + /key law):
        // no brain is consulted to answer these.
        if (low == "/skills" || low.startsWith("/skills ")) {
            NovaSkillsStore.noteCtx(NovaChat.appCtx)
            val rest = t.substring("/skills".length).trim()
            val sub = rest.substringBefore(' ').lowercase()
            val arg = rest.substringAfter(' ', "").trim()
            when {
                rest.isEmpty() -> note(NovaSkillsStore.listText())
                sub == "show" && arg.isNotEmpty() -> note(NovaSkillsStore.showText(arg))
                sub == "learn" -> {
                    note("Learning from the last job — one moment.")
                    Thread {
                        val out = try {
                            NovaSkillsStore.learnFromLastTurn()
                        } catch (e: Exception) {
                            "I couldn't learn from that turn: ${e.message}"
                        }
                        NovaChat.surfaceNote(out)
                    }.start()
                }
                sub == "forget" && arg.isNotEmpty() -> note(NovaSkillsStore.forget(arg))
                sub == "export" && arg.isNotEmpty() -> note(NovaSkillsStore.export(arg))
                // The book's register names "/skills <name>" as
                // the read-one form — honour it alongside show.
                rest.isNotEmpty() && sub !in listOf("show", "forget", "export") -> note(NovaSkillsStore.showText(rest))
                else -> note("Skills doors: /skills (list what I carry and what I've learned), /skills show <name>, /skills learn (write the last job up as a skill now), /skills forget <name>, /skills export <name>.")
            }
            return true
        }

        // A NOVA1- code typed as an ordinary chat message is
        // not redeemed here. Pair or inspect the presence-only
        // PC link from Settings > Connection; this chat door
        // does not carry PC jobs or memory sync.

        // Intake: a pasted curl command is explained, never run.
        if (low.startsWith("curl ") || low.startsWith("curl\t")) {
            note("That is a curl command — a way to fetch something from the web with options. I never run a pasted command blind: tell me what you want it to fetch or do, and I will do it through my own doors where I can see what happens. Nothing was run.")
            return true
        }

        // Build 97 (cloning engine, Amendment 3): "install
        // <repo link>" is the owner's word on a held clone —
        // build it exactly as cloned and offer the install.
        // Claimed before the bare-link door: the install
        // form carries the prefix the bare grammar refuses,
        // so the two claims never compete for one message.
        val installMatch = NovaCloneEngine.installMatch(t)
        if (installMatch != null) {
            repoInstallDoor(t, installMatch)
            return true
        }

        // vc117: a bare repo link is claimed by NovaRepoLink's
        // whole-message grammar and taken in whole — cloned
        // into her Linux intake and reviewed read-only (the
        // clone door below). Anything the grammar does not
        // claim falls through to the ordinary routes untouched.
        val repoMatch = NovaRepoLink.match(t)
        if (repoMatch != null) {
            repoDoor(t, repoMatch)
            return true
        }

        // Build 97 (cloning engine, Amendment 4): "clone
        // yourself" — her own carried source clones through
        // the same engine, under its self identity, indexed
        // and reviewed like any repo.
        if (NovaCloneEngine.isCloneSelfAsk(t)) {
            repoDoor(t, NovaCloneEngine.selfMatch(), selfClone = true)
            return true
        }

        // LEARN (build 65 freeze): a point — an explicit
        // imperative to read/learn aimed at a source — is
        // claimed by NovaLearn's closed grammar and taken
        // in whole (learn turn, pack create, proposal ask,
        // proposal approval). A mention is not a point:
        // anything the grammar does not claim falls
        // through to the ordinary routes untouched.
        if (learnDoor(t)) return true

        // Memory recall / forget.
        if (low == "what do you remember" || low == "what do you remember?" || low.startsWith("what do you remember about")) {
            val about = t.substringAfter("about", "").trim().trimEnd('?')
            val mems = NovaStore.root().optJSONArray("memories") ?: JSONArray()
            val hits = mutableListOf<String>()
            for (i in 0 until mems.length()) {
                val m = mems.optJSONObject(i) ?: continue
                val txt = m.optString("text")
                if (about.isEmpty() || txt.lowercase().contains(about.lowercase())) hits.add(txt)
            }
            note(
                when {
                    hits.isEmpty() && about.isEmpty() -> "I don't have any memories saved yet. Say “remember …” and I will keep it here on this phone."
                    hits.isEmpty() -> "I don't have a memory about “$about”."
                    else -> "Here is what I remember${if (about.isNotEmpty()) " about $about" else ""}:\n" + hits.joinToString("\n") { "• $it" }
                }
            )
            return true
        }
        // Memory build 52 — THE MEMORY-LAW DOORS (owner's
        // orders, 2026-11-22 18:46 + 20:38 EST). Saving is by
        // his word only; the delete flows exist only inside
        // these owner-asked shapes. All four doors sit BEFORE
        // the topic-forget door below, whose needle grammar
        // would otherwise claim their phrases.
        if (memoryLawSaveDoor(t, low)) return true
        if (memoryLawDeleteSessionDoor(t, low)) return true
        if (memoryLawForgetDoor(t, low)) return true
        if (memoryLawSweepDoor(t, low)) return true

        val forgetM = Regex("""^forget\s+(?:about\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (forgetM != null && !low.startsWith("forget everything")) {
            val needle = forgetM.groupValues[1].trim().lowercase()
            // vc111 (E8): the read-filter-replace of
            // memories[] runs inside NovaStore.mutate, with
            // saveNow() inside the lock (A3's pattern); the
            // journal + notes stay outside, on the count the
            // lock returns.
            val removed = NovaStore.mutate {
                val mems = NovaStore.root().optJSONArray("memories") ?: JSONArray()
                val kept = JSONArray()
                var removedCount = 0
                for (i in 0 until mems.length()) {
                    val m = mems.optJSONObject(i) ?: continue
                    if (m.optString("text").lowercase().contains(needle)) removedCount++ else kept.put(m)
                }
                if (removedCount > 0) {
                    NovaStore.root().put("memories", kept)
                    NovaStore.saveNow()
                }
                removedCount
            }
            if (removed > 0) {
                NovaJournal.logAction("Forgot $removed memory item(s) from chat", "done")
                note("Forgotten — I removed $removed memory item(s) matching “${forgetM.groupValues[1].trim()}”.")
            } else {
                note("I don't have a memory matching “${forgetM.groupValues[1].trim()}”, so nothing was removed.")
            }
            return true
        }

        // "Track …" commands. vc88 CHANGE 6 (owner, 2026-11-18
        // 13:53 EST): the Tracking list is REMOVED with the
        // tasks layer — this door keeps only its reminder leg
        // (a "track reminder …" with a readable time is a
        // timed reminder, INV-454, through the one reminder
        // road), and answers the rest honestly: no list
        // exists; a cron job or a reminder does the watching.
        val trackM = Regex("""^track\s+(?:(delivery|package|reservation|reminder|project)\s+)?[:\-]?\s*(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (trackM != null && (low.startsWith("track delivery") || low.startsWith("track package") || low.startsWith("track:") || low.startsWith("track "))) {
            val type = (trackM.groupValues[1].ifEmpty { "other" }).lowercase().let { if (it == "package") "delivery" else it }
            val what = trackM.groupValues[2].trim()
            if (what.isNotEmpty()) {
                if (type == "reminder") {
                    val parsed = NovaNaturalTime.parse(t)
                    if (parsed != null && parsed.fireAt > System.currentTimeMillis()) {
                        NovaChat.createReminder(NovaNaturalTime.extractWhat(t).ifEmpty { what }, parsed.fireAt, parsed.recurrence)
                        return true
                    }
                    if (parsed != null) {
                        note("That reminder time is already past, so I did not set it. Give me a future time and I will set it for real.")
                        return true
                    }
                    note("I saved “$what” as a reminder without a time — say it with a time (“remind me tomorrow at 9am …”) and I will set the ping for real.")
                    val rems = NovaStore.root().optJSONArray("reminders") ?: JSONArray().also { NovaStore.root().put("reminders", it) }
                    rems.put(JSONObject().put("id", novaNewId()).put("type", "reminder").put("text", what).put("status", "saved").put("when", 0L).put("done", false).put("ts", System.currentTimeMillis()))
                    NovaStore.saveNow()
                    return true
                }
                note("I don't keep a tracking list any more — that layer was removed. I can watch “$what” with a cron job instead (it checks on schedule and reports here), or set a reminder for a time you name.")
                return true
            }
        }

        // Reminder list / cancel doors (chat side of INV-357/454).
        if (low == "my reminders" || low == "list reminders" || low == "show reminders" || low == "what reminders do i have" || low == "what reminders do i have?") {
            val open = NovaChat.openReminders()
            if (open.isEmpty()) {
                note("You have no reminders saved right now. Say “remind me …” with a time and I will set one.")
            } else {
                val sb = StringBuilder("Your reminders:\n")
                open.forEachIndexed { i, r ->
                    val fireAt = r.optLong("fireAt", 0)
                    sb.append("\n${i + 1}. “${r.optString("text")}” — ${r.optString("status")}${if (fireAt > 0) " · ${NovaNaturalTime.formatFireTime(fireAt)}" else " · no time set"}")
                }
                sb.append("\nSay “cancel reminder N” to cancel one.")
                note(sb.toString())
            }
            return true
        }
        val cancelRemM = Regex("""^cancel\s+(?:my\s+)?reminder(?:\s+(\d+))?(?:\s+(?:about\s+)?(.+))?$""", RegexOption.IGNORE_CASE).find(t)
        if (cancelRemM != null && low.startsWith("cancel")) {
            val open = NovaChat.openReminders()
            val byNum = cancelRemM.groupValues[1].toIntOrNull()
            val byText = cancelRemM.groupValues[2].trim().lowercase()
            val target = when {
                byNum != null -> open.getOrNull(byNum - 1)
                byText.isNotEmpty() -> open.firstOrNull { it.optString("text").lowercase().contains(byText) }
                open.size == 1 -> open[0]
                else -> null
            }
            if (target == null) {
                note(
                    if (open.isEmpty()) "There are no reminders to cancel right now."
                    else "Which one? Say “my reminders” for the numbered list, then “cancel reminder N”."
                )
            } else if (NovaChat.cancelReminderById(target.optString("id"))) {
                note("Cancelled the reminder: “${target.optString("text")}” — its alarm and wake are cancelled too.")
            } else {
                note("That reminder could not be found anymore, so nothing was cancelled.")
            }
            return true
        }

        // Voice-note doors (INV-041): the chat commands over the
        // NovaChat state machine; the composer button is the same
        // machine driven from NovaMainActivity (hook in impl notes).
        when (low) {
            "voice note", "record a voice note", "record voice note", "start voice note", "start a voice note" -> {
                NovaChat.startVoiceNote()
                return true
            }
            "stop voice note", "stop recording", "stop the voice note" -> {
                NovaChat.stopVoiceNote()
                return true
            }
            "send voice note", "send the voice note" -> {
                NovaChat.sendVoiceNote()
                return true
            }
            "discard voice note", "delete voice note", "discard the voice note", "cancel voice note" -> {
                NovaChat.discardVoiceNote()
                return true
            }
        }

        // Built-in translation.
        val trM = Regex("""^translate\s+(.+?)\s+to\s+(spanish|french|german|japanese)$""", RegexOption.IGNORE_CASE).find(t)
        if (trM != null) {
            val phrase = trM.groupValues[1].trim().lowercase()
            val lang = trM.groupValues[2].lowercase()
            val hit = PHRASES[phrase]?.get(lang)
            if (hit != null) {
                note("“${trM.groupValues[1].trim()}” in ${lang.replaceFirstChar { it.uppercase() }}: $hit (built-in phrase — no connection needed). For anything longer, ask me in plain words and I will translate it with my brain.")
                return true
            }
            // Not a built-in phrase: fall through to the model.
            return false
        }

        // Link controls are not chat commands. Pairing, checks,
        // and disconnect live on Settings > Connection; the
        // paired channel carries presence only.

        // Status / capability answers, computed live.
        if (low == "what can you do" || low == "what can you do?" || low.startsWith("what can you control")) {
            note(capabilityText())
            return true
        }
        if (low == "what's happening" || low == "whats happening" || low == "status" || low == "what are you doing" || low.startsWith("phone state") || low == "phone status") {
            note(statusText())
            return true
        }
        // Only take the deterministic status road for a direct model
        // question. A substring match hijacks ordinary prompts such as
        // "say GREEN, then report which model you used" and emits this
        // muted status note instead of letting the brain answer.
        val directBrainQuestion = low.trim().matches(
            Regex("""^(?:what(?:'s| is) (?:my|your|the) (?:brain|model)|what (?:brain|model)|which model)(?: are you using| did you use| is this| am i using)?[?.!]*$""")
        )
        if (directBrainQuestion) {
            NovaChat.appendMessage("nova", brainText())
            return true
        }
        // vc212 (owner order 2026-12-01): the vc88 local-models
        // door that stood here is REMOVED with the local brain —
        // there is no local model state left to read. Asks about
        // a local / offline / fallback model now fall through to
        // the brain like any other words.

        // Phone builder status door (vc73; chat-first form,
        // Amendment 13; vc107: the engine is now her own Linux
        // inside the app, NovaLinux): the builder's live
        // state, in its own words, carried IN CHAT with the
        // one next step (builderNarration) — there is no
        // Settings page for it, so Nova names the state and
        // the step here and reads the probe state herself on
        // the next ask. "run the phone builder setup" sends
        // the one-time setup (extract her Linux + its
        // self-test) from chat. vc107: her setup has NO owner
        // taps in it at all — no outside app, no permission,
        // no switch; every step is hers to run.
        if (low.contains("phone builder") && (low.contains("ready") || low.contains("status") || low.contains("set up") || low.contains("setup"))) {
            val ctx = NovaChat.appCtx
            val st = try {
                NovaLinux.currentState(ctx)
            } catch (e: Exception) {
                null
            }
            if (st == null) {
                note("Phone builder: I could not read its state just now — ask me again in a moment and I'll read it here.")
                return true
            }
            // vc107 (design \u00a73.2, carried from vc106): the
            // pivot appends AT the narration point, so every
            // answer composed from this narration below carries
            // it — the wall text itself (the engine ladder's
            // own line, in builderNarration) stays verbatim
            // and first, the read takes the owner's own ask as
            // its subject. A status ask is not a build/run
            // goal. The Linux walls that pivot are NOT_SET_UP
            // and SETUP_FAILED (linuxPivotWall); every other
            // state holds no row and no pivot rides.
            val narration = withPivot(
                builderNarration(st),
                linuxPivotWall(st),
                t,
                goalOriented = false
            )
            // BLOCKER LOG (Build 91): this state's wall is
            // recorded once, here; LOG ONLY drops the wall
            // narration from both posts below (the status
            // note is the wall reply entire, and
            // sendBuilderSetup's narration notes are gated
            // by the same choice) — its "Setup sent" result
            // note is not the wall story and still posts.
            val statusBlocker = linuxDoorBlockerId(st)
            val statusShows = if (statusBlocker != null) {
                doorBlockerHit(statusBlocker, "chat door · phone builder status", builderNarration(st), narration)
            } else {
                true
            }
            if (low.contains("run") && (low.contains("setup") || low.contains("set up"))) {
                // vc140: the submit lives in sendBuilderSetup
                // now — the SAME code path the builder-order
                // door's setup arm fires through (one submit,
                // one state guard, one pair of notes).
                sendBuilderSetup(ctx, st, narration, statusShows)
                return true
            }
            // A NO_ANSWER may just mean no probe has been sent
            // yet this process — and a SETUP_FAILED or
            // NO_ANSWER verdict from an OLD probe is a stale
            // witness. Send a fresh probe whenever one is due,
            // so the state can settle for the next ask (she
            // reads the probe state herself, in chat).
            if (st == NovaLinuxCore.BuilderState.NO_ANSWER || st == NovaLinuxCore.BuilderState.SETUP_FAILED) {
                try {
                    NovaLinux.probeIfDue(ctx)
                } catch (e: Exception) {
                }
            }
            var statusLine = "Phone builder: ${NovaLinuxCore.userText(st)}. $narration"
            // A setup job on record reports its own outcome
            // here too, from the same poll machinery.
            try {
                if (NovaStore.settings().optString("linuxJobId", "") == NovaLinuxCore.SETUP_JOB_ID) {
                    val so = NovaLinux.pollJob(ctx, NovaLinuxCore.SETUP_JOB_ID)
                    statusLine += " Setup job: ${NovaLinuxCore.userText(so.state)}${if (so.detail.isNotEmpty()) " \u2014 ${so.detail}" else ""}."
                }
            } catch (e: Exception) {
            }
            if (statusShows) note(statusLine)
            return true
        }
        // Chat build door (vc73): an explicit on-phone build
        // ask goes to her inside Linux — never to the brain,
        // never rerouted. When the builder is not READY she
        // names the one thing that is missing and gives the
        // one next step in chat; when it is READY she submits
        // the job and narrates it into this thread (see
        // phoneBuild / narratePhoneBuild below).
        if (isPhoneBuildAsk(t, low)) {
            phoneBuild(t, low)
            return true
        }

        // vc140: the builder-order door — the door-level
        // tool valve (owner's device evidence, 2026-11-21:
        // "Set up linux" to the chat model on a TALK turn
        // got an honest wall, because the session's tool set
        // held no shell and nothing mechanical opened it).
        // The closed grammar (builderOrderKind) reads the
        // message's own words:
        //  - SETUP is a mechanical order: it fires the SAME
        //    submit the phone builder door's run-arm fires
        //    (sendBuilderSetup — one code path, one state
        //    guard, one pair of notes), so "set up linux"
        //    runs the setup with NO model in the loop.
        //  - BUILD is a valve latch, never an execution:
        //    the turn's tool valve is armed at the registry
        //    for this chat, the context created for this
        //    send starts with the full tool set latched, and
        //    the message proceeds to the model as a normal
        //    turn — her shell rides from round one on ANY
        //    seat, whatever model is picked.
        // Neither arm consults the builder-order seam in
        // the one-mode form: builderOrderGateAllows stands
        // open (a constant true, the vc140 §8 seam kept as
        // the named joint — freeze decision, 2026-11-21)
        // since the mode gate was removed 2026-11-21; she
        // works in one mode. A
        // machine send never sets the arm. The arm is one-shot and
        // fenced to this send: NovaChat's sendInternal
        // clears any standing arm at its head, and the
        // registry consumes it at context creation.
        when (builderOrderKind(t, low)) {
            BuilderOrder.SETUP -> {
                val ctx = NovaChat.appCtx
                val st = try {
                    NovaLinux.currentState(ctx)
                } catch (e: Exception) {
                    null
                }
                if (st == null) {
                    note("Phone builder: I could not read its state just now — ask me again in a moment and I'll read it here.")
                    return true
                }
                val narration = withPivot(
                    builderNarration(st),
                    linuxPivotWall(st),
                    t,
                    goalOriented = false
                )
                // BLOCKER LOG (Build 91): recorded once here;
                // LOG ONLY gates sendBuilderSetup's narration
                // notes, exactly as at the status door above.
                val orderBlocker = linuxDoorBlockerId(st)
                val orderShows = if (orderBlocker != null) {
                    doorBlockerHit(orderBlocker, "chat door · builder order setup", builderNarration(st), narration)
                } else {
                    true
                }
                sendBuilderSetup(ctx, st, narration, orderShows)
                return true
            }
            BuilderOrder.BUILD -> {
                if (!machine) {
                    val chatId = try {
                        NovaChat.activeChat().optString("id", "")
                    } catch (e: Exception) {
                        ""
                    }
                    NovaTurnRegistry.armToolValve(chatId)
                    val firstWords = t.split(Regex("\\s+")).take(6).joinToString(" ")
                    NovaJournal.write(
                        "brain", "tool-valve",
                        "Tool valve: a build order at the chat door (\"$firstWords\") latched the full tool set for this turn before its first round — her shell rides from round one on any seat."
                    )
                }
                // Not handled — the message falls through to
                // the ordinary routes and the model, with the
                // valve latched for the turn it creates.
            }
            null -> {}
        }
        // Install door (vc73; vc107: the finished APK now
        // waits in her exports folder — her build jobs copy
        // it there; Downloads is still read for an APK he
        // names from there): the completion note for a phone
        // build offers "Install it" — tapping it (or typing
        // it) lands here and opens the system installer. The
        // install prompt itself stays the owner's tap, by
        // Android's design.
        if (isInstallAsk(low)) {
            val apk = NovaStore.settings().optString("linuxLastApk", "")
            val step = doorStep("tool", "Install $apk", "I'm opening the installer for $apk now, so you can put that finished build on your phone.", doing = "Installing $apk")
            val r = installDownloadedApk(apk)
            settleStep(step, r.startsWith("I opened"), r)
            NovaChat.noteWithIdleSteps(r)
            NovaJournal.logAction("Install opened for a phone build ($apk)", if (r.startsWith("I opened")) "done" else "failed")
            return true
        }

        // vc90 Change 4: the app-flow door (INV-493) stood here —
        // "run project <name>" started NovaAppFlow's preview
        // flow. REMOVED with NovaAppFlow entire (owner order
        // 2026-11-18 20:46 EST): the words now fall through to
        // the ordinary routes, and a build runs through the
        // Phone builder from chat like every other build.

        // vc212: the owner-supplied-RAM door that stood here is
        // REMOVED with the local brain — the figure it recorded
        // fed only the local brain's tier math, and nothing reads
        // it now. The words fall through to the brain.

        // APK inspect door (INV-360): basic facts on-phone, from
        // the automation engine's PackageManager read.
        if (low.startsWith("inspect") && low.contains("apk")) {
            val target = t.substringAfter("apk", "").trim().trim(':', '"', '\'').removePrefix("file ").trim()
            if (target.isEmpty()) {
                note("Which APK? Give me its file path on this phone, or the attachment id of a file you sent me, and I'll read its package, version, and permissions here on the phone.")
                return true
            }
            Thread {
                val step = doorStep("package", "Inspect that APK", "I'm inspecting $target on this phone now, so I can tell you exactly what that app is.", doing = "Inspecting that APK")
                val r = NovaAutoRun.inspectApk(target)
                settleStep(step, r.optBoolean("ok"), r.optString("answer", r.optString("package")))
                val text = if (r.optBoolean("ok")) {
                    "📦 ${r.optString("appLabel")} (${r.optString("package")}) — version ${r.optString("versionName")} (code ${r.optLong("versionCode")}), " +
                        "${r.optInt("permissionCount")} permissions, ${r.optInt("activityCount")} activities, ${r.optInt("serviceCount")} services, ${r.optInt("receiverCount")} receivers, " +
                        "${r.optLong("sizeBytes") / 1024} KB.\n${r.optString("note")}"
                } else {
                    r.optString("answer")
                }
                NovaChat.noteWithIdleSteps(text)
            }.start()
            return true
        }

        // Video door (INV-362): a YouTube link is read when the
        // message IS the link, or plainly asks for the video to
        // be read/watched/summarised. A link mentioned inside a
        // larger ask ("send this link to my PC", "what is …")
        // is NOT intercepted — it belongs to the brain.
        val ytBare = t.trim().matches(Regex("""(?i)https?://\S*(youtube\.com|youtu\.be)\S*"""))
        val ytAsk = Regex("""(?i)^(read|watch|summari[sz]e|transcribe|describe|what'?s in|tell me about)\b""").containsMatchIn(t.trim()) &&
            (low.contains("youtube.com/") || low.contains("youtu.be/") || low.contains("video"))
        if (ytBare || ytAsk) {
            note("Reading that video…")
            Thread {
                val out = NovaAutoRun.readVideo(t)
                val text = if (out.optString("status") == "done") {
                    val transcript = out.optString("transcript")
                    "🎬 ${out.optString("title")}${if (out.optString("author").isNotEmpty()) " — ${out.optString("author")}" else ""}" +
                        "${if (out.optBoolean("autoGenerated")) " (auto-generated captions)" else ""}\n\n" +
                        if (transcript.length > 4000) transcript.substring(0, 4000) + "\n… (transcript continues — ${out.optInt("chars")} characters in full; ask me about any part of it)" else transcript
                } else {
                    out.optString("answer")
                }
                NovaChat.noteWithIdleSteps(text)
            }.start()
            return true
        }

        // Live view door (INV-335): watch a phone run's progress.
        // vc235 (build 143) §LIVE-DISPLAY: the display now
        // pops open INTO the chat as its card (the owner's
        // placement direction, 2026-12-06) — the card below
        // is the control surface (frames, Take over, Return,
        // Stop sharing); the live view page still stands as
        // its second home and carries the run's progress.
        if (low in listOf("live view", "show live view", "open live view", "watch the run", "watch her work", "live display", "show live display", "open live display", "watch her phone", "show me her phone")) {
            NovaLiveDisplayCard.postCard()
            note("The live display card is below — it shows the phone while I work on it. The run's progress also stands on the live view page.")
            return true
        }

        // vc73 Amendment 12: the "Panel door" phrase list is REMOVED
        // with the panels it named (Amendment 9 deleted both right
        // panels; the door's action was a retired-panel stub). The
        // phrases now fall through to the ordinary routes — her
        // steps show in this chat as they happen.

        // Automation batch door (INV-339): "batch: [ … ]" or
        // "run batch: [ … ]" runs a JSON array of automation
        // actions through the engine's live caller. The scoped
        // form "batch in <package>: [ … ]" (or "batch @ <package>:")
        // locks the run to that target app (INV-339 app-scope
        // lock). Validation refusals surface verbatim and
        // nothing runs.
        val batchM = Regex("""(?is)^(?:run\s+)?batch(?:\s+(?:in|@)\s+(\S+))?\s*:\s*(\[.*\])\s*$""").find(t)
        if (batchM != null) {
            val scope = batchM.groupValues[1].trim().ifEmpty { null }
            val arr = try { JSONArray(batchM.groupValues[2]) } catch (e: Exception) { null }
            if (arr == null) {
                note("That batch did not parse as a JSON array of actions, so nothing ran. Shape: batch: [{\"tool\":\"openApp\",\"label\":\"Settings\"}, {\"tool\":\"readScreen\"}] — every tool must be on the automation allowlist. Add \"in <package>\" before the colon to lock the run to one app.")
                return true
            }
            Thread {
                val out = runAutomationBatch(arr, origin = "chat", appScope = scope)
                NovaChat.noteWithIdleSteps(out.optString("answer"))
            }.start()
            note("Running that batch on your phone…")
            return true
        }

        // vc83 item 2: HER OWN calendar door — the bare
        // calendar words are hers. The device calendar's
        // "phone calendar" legs are claimed inside the same
        // door. (vc94 Order 12: the Google door that used to
        // sit below this one is removed with its connector.)
        if (NovaCalendarDoor.tryHandle(t, low)) return true

        // Phone commands.
        if (phoneCommand(t, low)) return true

        // Backend-note honesty for action requests in areas with
        // no connected backend on this phone.
        backendNote(t, low)?.let {
            note(it)
            return true
        }

        return false
    }

    // ---------- vc206: the direct route's doors REMOVED ----------
    // (owner order 2026-11-30 06:27 EST — her helper out whole):
    // the chat-phrase arming ("turn on the direct route"), the
    // off/status doors and the pairing-code ask that stood here
    // are DELETED with the machinery they drove (NovaDirectLink
    // and the NovaDirect* family). The phrases now fall through
    // to her ordinary turn like any other words.

    // ---------- REMOVED in vc94 (Order 12): the Google Workspace
    // chat doors + the google_workspace model tool ----------
    // googleConnectedChat / googleStatusText / googleDoor /
    // googleGmailText / googleCalendarText / lastMailList /
    // toolOaGoogle / toolGGoogle / runGoogleTool are DELETED
    // with the Google connector (Gmail, Calendar, Drive,
    // Sheets, Docs). Her own calendar (NovaCalendarDoor) and
    // her AgentMail mailbox are the surviving doors; mail and
    // calendar asks that named Google now fall through to the
    // backendNote honesty line.

    // ---------- the nova_calendar model tool (vc83 item 2) ----------

    const val CALENDAR_TOOL_DESC =
        "Nova's OWN built-in calendar — kept on this phone in her store, not the phone's calendar app and not Google. action \"list\" (from_ms/to_ms epoch millis, or both 0 for the next 7 days), \"add\" (title and start_ms required; end_ms, location, notes, status, remind_minutes optional), \"show\" (a calendar card in the chat: view \"month\" or \"day\" plus anchor_ms), \"delete\" (event_id from a list). Every change is confirmed from the saved record; a delete removes the event and its reminder ping."

    fun toolOaCalendar(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "nova_calendar")
                .put("description", CALENDAR_TOOL_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("action", JSONObject().put("type", "string").put("enum", JSONArray().put("list").put("add").put("show").put("delete")))
                                .put("title", JSONObject().put("type", "string"))
                                .put("start_ms", JSONObject().put("type", "number"))
                                .put("end_ms", JSONObject().put("type", "number"))
                                .put("from_ms", JSONObject().put("type", "number"))
                                .put("to_ms", JSONObject().put("type", "number"))
                                .put("anchor_ms", JSONObject().put("type", "number"))
                                .put("view", JSONObject().put("type", "string").put("enum", JSONArray().put("month").put("day")))
                                .put("location", JSONObject().put("type", "string"))
                                .put("notes", JSONObject().put("type", "string"))
                                .put("status", JSONObject().put("type", "string").put("enum", JSONArray().put("confirmed").put("tentative")))
                                .put("remind_minutes", JSONObject().put("type", "number"))
                                .put("event_id", JSONObject().put("type", "string"))
                        )
                        .put("required", JSONArray().put("action"))
                )
        )

    fun toolGCalendar(): JSONObject = JSONObject()
        .put("name", "nova_calendar")
        .put("description", CALENDAR_TOOL_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("action", JSONObject().put("type", "STRING").put("enum", JSONArray().put("list").put("add").put("show").put("delete")))
                        .put("title", JSONObject().put("type", "STRING"))
                        .put("start_ms", JSONObject().put("type", "NUMBER"))
                        .put("end_ms", JSONObject().put("type", "NUMBER"))
                        .put("from_ms", JSONObject().put("type", "NUMBER"))
                        .put("to_ms", JSONObject().put("type", "NUMBER"))
                        .put("anchor_ms", JSONObject().put("type", "NUMBER"))
                        .put("view", JSONObject().put("type", "STRING").put("enum", JSONArray().put("month").put("day")))
                        .put("location", JSONObject().put("type", "STRING"))
                        .put("notes", JSONObject().put("type", "STRING"))
                        .put("status", JSONObject().put("type", "STRING").put("enum", JSONArray().put("confirmed").put("tentative")))
                        .put("remind_minutes", JSONObject().put("type", "NUMBER"))
                        .put("event_id", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("action"))
        )

    /** The nova_calendar tool's executor (NovaChat.executeTool
     *  routes here; the work itself is NovaCalendarDoor's). */
    fun runCalendarTool(args: JSONObject): String = NovaCalendarDoor.runCalendarTool(args)

    // ---------- the nova_tabs model tool (vc88 Change 16) ----------

    /** The nova_tabs tool's executor (NovaChat.executeTool routes
     *  here). Files an idea or a goal into the owner's Ideas /
     *  Goals tab — the same store arrays the chat doors write
     *  ("ideas" / "goals"), with source "nova" marking that SHE
     *  filed it. The result is a TOOL RESULT only: this function
     *  appends no chat message, so her own ideas live in the tab
     *  and never land in his chat thread (owner ruling
     *  2026-11-18 14:59 EST). Memory off is honoured exactly the
     *  way the chat doors honour it: nothing is saved and the
     *  result says so honestly. */
    fun runTabsTool(args: JSONObject): String {
        val action = args.optString("action", "")
        if (action != "add_idea" && action != "add_goal" && action != "add_memory") {
            return "Unknown nova_tabs action — use add_idea, add_goal or add_memory."
        }
        // vc140 (A4): add_memory — the model path's memory
        // write. Before it existed the tool offered only
        // add_idea/add_goal, so a standing rule the owner
        // stated could only land in goals[]; Tab truth now
        // names add_memory for exactly that filing.
        val isIdea = action == "add_idea"
        val isMemory = action == "add_memory"
        val kind = if (isIdea) "idea" else if (isMemory) "memory" else "goal"
        val text = args.optString("text", "").trim()
        if (text.isEmpty()) {
            return "Not saved: no $kind text was given."
        }
        if (!NovaStore.settings().optBoolean("memoryOn", true)) {
            return "Not saved — memory is off, so I did not save that $kind."
        }
        val store = NovaStore.store()
        if (isMemory) {
            // The memories[] append runs inside
            // NovaStore.mutate, like every other memories
            // writer (vc111 E8).
            NovaStore.mutate {
                val arr = store.optJSONArray("memories") ?: JSONArray().also { store.put("memories", it) }
                arr.put(
                    JSONObject().put("id", novaNewId()).put("text", text)
                        .put("ts", System.currentTimeMillis())
                )
            }
            NovaStore.saveNow()
            return "Saved to his memory: $text"
        }
        val key = if (isIdea) "ideas" else "goals"
        val arr = store.optJSONArray(key) ?: JSONArray().also { store.put(key, it) }
        arr.put(
            JSONObject().put("id", novaNewId()).put("text", text)
                .put("ts", System.currentTimeMillis()).put("done", false).put("source", "nova")
        )
        NovaStore.saveNow()
        return if (isIdea) "Saved to his Ideas tab: $text" else "Saved to his Goals tab: $text"
    }

    private fun brainText(): String {
        val (provider, model) = NovaBrains.pick()
        // vc212: the local-model line + the "use the local one"
        // sentence leave with the local brain — the honest
        // settle is stated instead.
        return "My brain on this phone: $provider / $model (your pick for this side — the PC keeps its own). If the cloud brain fails, I say so plainly — there is no second brain on this phone to land on."
    }

    /* vc212: localModelStatusLine CUT with the local brain —
       its whole read was the local model's pick + download
       state, and neither exists now. */

    fun capabilityText(): String {
        val b = bridge()
        val acc = try {
            NovaAccessibilityService.isEnabled()
        } catch (e: Exception) {
            false
        }
        val lines = mutableListOf<String>()
        lines.add("Here is what I can actually do on this phone right now — computed live, not a brochure:")
        lines.add("• Chat with your picked brain (${NovaBrains.pick().first} / ${NovaBrains.pick().second}).")
        lines.add("• Personality: one blended voice — best-friend warmth, wit, sass, professional polish, romantic warmth and seriousness, all at once and always on. There is no mode to switch and nothing to set.")
        lines.add("• Build apps right on this phone in my own Linux (the Phone builder): ${phoneBuilderStateLine()} — say “build … on my phone”, or ask “phone builder status” and I'll name its state and walk through the setup here in chat.")
        lines.add("• PC link: ${pcLinkStatus()}")
        lines.add("• Hands on this phone: ${if (acc) "accessibility is on — I can tap, type, swipe and read screens" else "accessibility is OFF — taps and typing are unavailable until you turn it on in Settings"}; screenshots, calls, texts, calendar, contacts and notifications through the doors you granted.")
        lines.add("• Memory, goals, ideas, reminders, designs (EGM) and your files — all saved on this phone.")
        lines.add("• Context: my context compressor is automatic, always-on machinery (the Hermes system) — when a chat's carried history grows past its threshold it folds the older part into a brief by itself; it is not a tool I call. The chat menu also offers Compact (fold now) and Clear (empty the chat) — neither touches my long-term memories. Settings has a Memory page (add, edit, delete — every save is a timestamped snapshot) and a Rollback page (my timestamped saves — pick one to roll back to).")
        lines.add("• Reminders in your own words (“remind me tomorrow at 9”, “every weekday at 8”) — timed ones are tracked, alarmed through Android and given a background wake, so they fire while Nova is closed; say “my reminders” or “cancel reminder N” to manage them.")
        lines.add("• Voice notes from chat: say “voice note” to record, “stop voice note”, then “send voice note” or “discard voice note”.")
        lines.add("• Pictures: ${if (NovaBrains.routerCanRun()) "I can make and edit pictures for you — just ask, and the picture is saved to Pictures/Nova, where you can re-open and share it" else "making pictures is locked right now — the router's built-in key isn't being accepted, so the picture roads can't run until a new build carries a working key"}.")
        lines.add("Anything I cannot do, I say plainly instead of pretending.")
        return lines.joinToString("\n")
    }

    fun statusText(): String {
        val sb = StringBuilder("Live status:\n")
        sb.append("• Phone builder: ${phoneBuilderStateLine()}.\n")
        sb.append("• PC link: ${pcLinkStatus()}\n")
        sb.append("• Brain: ${NovaBrains.pick().first} / ${NovaBrains.pick().second}.\n")
        val last = NovaJournal.lastAction()
        sb.append("• Last thing I did: ${last?.optString("text") ?: "nothing recorded yet"}${last?.let { " (${it.optString("status")})" } ?: ""}.\n")
        val acts = NovaJournal.actions()
        if (acts.length() > 1) {
            sb.append("• Recent actions:\n")
            val from = maxOf(0, acts.length() - 5)
            for (i in from until acts.length()) {
                val a = acts.optJSONObject(i) ?: continue
                sb.append("  – ${a.optString("text")} (${a.optString("status")})\n")
            }
        }
        return sb.toString()
    }

    // ---------- vc140: the builder-order door's machinery ----------
    //
    // The door itself stands in tryHandle, after the phone
    // builder door and the chat build door. What it rests on
    // lives here: the builder-order composition seam, the
    // closed deterministic grammar, and the one setup submit
    // both setup doors fire through.

    /** vc140: the order kinds the builder-order door reads. */
    enum class BuilderOrder { SETUP, BUILD }

    /** vc140 design §8: the builder-order composition seam.
     *  The seam is OPEN — since the Plan/Build mode was
     *  removed (owner, 2026-11-21) she works in one mode and
     *  carries no mode state, so every order the grammar
     *  reads is allowed. The umbrella pass never consults
     *  this seam (start machinery). */
    internal fun builderOrderGateAllows(): Boolean = true

    /**
     * vc140: the builder-order grammar — CLOSED and
     * deterministic: it reads a message as a setup order
     * (SETUP), a build order (BUILD), or neither (null),
     * from the message's own words alone. Pure (the host
     * battery drives the exact shipped function).
     *
     * Shared guards, both arms: a negation never fires
     * ("don't", "do not", "never", a standalone "stop");
     * pasted or log-shaped text never fires (multi-line, a
     * code fence, or over 200 characters).
     *
     * SETUP (strict, mechanical): a setup verb phrase in
     * imperative position — the message (after an optional
     * lead-in of please / can you / could you / i want you
     * to / let's / lets) STARTS with "set up", "setup", or
     * "install" (which counts ONLY with the Linux
     * referent), or the message carries a run-the-setup
     * construction ("run the setup", "run setup", "rerun
     * the setup", "re-run the setup", "run the builder",
     * "rerun the builder", "re-run the builder") — AND a
     * builder referent ("linux", "builder", or the word
     * "kit"). Question forms never fire: a trailing "?" or
     * an opener of how / what / why / when / is / does /
     * should / "can you tell". At most 8 words. So
     * "set up linux", "run the builder setup" and
     * "install linux" fire; "set up my email" (no referent),
     * "the builder setup is done" (a report — no verb in
     * imperative position) and "install the app" (the
     * install door's ground) do not.
     *
     * BUILD (permissive, valve latch only): an imperative
     * build verb — build, rebuild, compile, package, make,
     * create, write, code — in imperative position (the
     * message's first word, or right after a lead-in of
     * please / can you / could you / i want you to / let's /
     * lets) AND an artifact referent from the closed list
     * (app, apk, android app, project, program, script,
     * tool, game, calculator, website, web page, page).
     * So "build me an app" and "write me a script" latch;
     * "write an email" (no artifact referent), "why did
     * the build fail" (no imperative position) and "the
     * build failed again" (a report, not an order) do not.
     * BUILD never executes anything at the door: it latches
     * the turn's tool valve and the message proceeds to the
     * model as a normal turn.
     */
    internal fun builderOrderKind(t: String, low: String): BuilderOrder? {
        if (t.contains('\n') || t.contains("```") || t.length > 200) return null
        val words = low.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val clean = words.map { it.trim(',', '.', '!', ':', ';', '?') }
        if (low.contains("don't") || low.contains("do not") ||
            low.contains("never") || clean.contains("stop")
        ) {
            return null
        }
        // The lead-in strip both arms read imperative
        // position through (please / can you / could you /
        // i want you to / let's / lets).
        val leadIns = listOf("i want you to", "can you", "could you", "please", "let's", "lets")
        var rest = low.trim()
        for (lead in leadIns) {
            if (rest == lead || rest.startsWith("$lead ")) {
                rest = rest.removePrefix(lead).trim()
                break
            }
        }
        // Arm S — the setup order (strict).
        val firstWord = clean.first()
        val questionForm = t.trimEnd().endsWith("?") ||
            firstWord in setOf("how", "what", "why", "when", "is", "does", "should") ||
            low.startsWith("can you tell")
        if (!questionForm && words.size <= 8) {
            val hasReferent = low.contains("linux") || low.contains("builder") ||
                clean.contains("kit")
            if (hasReferent) {
                val startsSetup = rest.startsWith("set up") || rest.startsWith("setup") ||
                    (rest.startsWith("install") && low.contains("linux"))
                val runSetup = low.contains("run the setup") || low.contains("run setup") ||
                    low.contains("rerun the setup") || low.contains("re-run the setup") ||
                    low.contains("run the builder") || low.contains("rerun the builder") ||
                    low.contains("re-run the builder")
                if (startsSetup || runSetup) return BuilderOrder.SETUP
            }
        }
        // Arm B — the build order (valve latch only).
        val verb = rest.split(Regex("\\s+")).firstOrNull()
            ?.trim(',', '.', '!', ':', ';', '?') ?: ""
        if (verb in setOf("build", "rebuild", "compile", "package", "make", "create", "write", "code")) {
            val hasArtifact = clean.any {
                it in setOf(
                    "app", "apk", "project", "program", "script", "tool",
                    "game", "calculator", "website", "page"
                )
            } || low.contains("android app") || low.contains("web page")
            if (hasArtifact) return BuilderOrder.BUILD
        }
        return null
    }

    /**
     * vc140: the ONE builder setup submit both setup doors
     * fire through — the phone builder door's run-arm and
     * the builder-order door's setup arm: the same state
     * guard (a setup is sendable from READY, NO_ANSWER,
     * NOT_SET_UP or SETUP_FAILED), the same submit
     * ([NovaLinux.submitSetup] — the umbrella pass's
     * builder-kit leg reaches the same job through it too),
     * and the same pair of notes. Returns true when the
     * setup was sent.
     */
    private fun sendBuilderSetup(
        ctx: android.content.Context,
        st: NovaLinuxCore.BuilderState,
        narration: String,
        wallShows: Boolean = true
    ): Boolean {
        // BLOCKER LOG (Build 91): [wallShows] is the caller's
        // recorded display choice for this state's blocker.
        // The two notes below carry the wall narration, so a
        // LOG ONLY blocker posts neither; the "Setup sent"
        // note is the action's own result, not the wall
        // story, and posts exactly as shipped either way.
        if (st != NovaLinuxCore.BuilderState.READY && st != NovaLinuxCore.BuilderState.NO_ANSWER &&
            st != NovaLinuxCore.BuilderState.NOT_SET_UP && st != NovaLinuxCore.BuilderState.SETUP_FAILED
        ) {
            if (wallShows) note("Phone builder: ${NovaLinuxCore.userText(st)}. The one-time setup can't be sent yet. $narration")
            return false
        }
        val sentId = try {
            NovaLinux.submitSetup(ctx)
        } catch (e: Exception) {
            -1
        }
        if (sentId > 0) {
            NovaJournal.logAction("Phone builder setup sent from chat", "done")
            note("Setup sent — I'm setting up my own Linux inside this app as one job: unpacking it into my storage and running its self-test. Ask me \u201cphone builder status\u201d and I'll read its state here in chat.")
            return true
        }
        if (wallShows) note("Phone builder: ${NovaLinuxCore.userText(st)}. The setup could not be started. $narration")
        return false
    }

    /** The Phone builder's live state line, in the bridge's
     *  own words — shared by the capability and status texts. */
    private fun phoneBuilderStateLine(): String = try {
        NovaLinuxCore.userText(NovaLinux.currentState(NovaChat.appCtx))
    } catch (e: Exception) {
        "could not be read just now"
    }

    /**
     * The Phone builder's ONE next step, in chat (vc73
     * Amendment 13 — the one-time setup as chat narration):
     * for the builder's live [state], the next step in plain
     * words. There is no page: she names the state here,
     * gives the one next step, and reads the probe state
     * herself on the next ask.
     * vc88 CHANGE 24 (owner orders 2026-11-18 15:13–15:17
     * EST): SHE DRIVES the setup in chat — zero user steps.
     * No state narration hands him an errand list to work
     * through alone.
     * vc107 (owner orders 2026-11-19): the setup she drives
     * is now ENTIRELY hers — her builder is a Linux inside
     * this app, so there is no other app to install, no
     * permission to grant and no switch to flip; the only
     * tap left anywhere in the builder flow is Android's
     * own install prompt at the end of a build. The
     * narrations below are rewritten to that truth (the
     * vc95 / Nova AI forms, adapted to this app).
     * vc140: the NOT_SET_UP / SETUP_FAILED / READY lines
     * are reworded to the automatic truth — the state and
     * the start pass's automatic re-check come FIRST, the
     * chat re-run is named as the second road (the setup
     * was already hers to run; vc140 makes the pass itself
     * run it, so the narration stops reading as though the
     * word were the only road).
     * Internal, not private, so the host battery drives the
     * exact shipped words.
     */
    internal fun builderNarration(state: NovaLinuxCore.BuilderState): String = when (state) {
        NovaLinuxCore.BuilderState.NOT_SET_UP ->
            "I'm driving the Phone builder setup from here — there's no errand list for you, and no other app in it: my builder is a Linux inside this app, and setting it up is unpacking it into my own storage and running its self-test, all of it mine to do. It runs on my start pass on its own — my next start re-checks it automatically. Say “run the phone builder setup” and I'll do exactly that right away, then read its state back here."
        NovaLinuxCore.BuilderState.SETTING_UP ->
            "My Linux is being unpacked into my storage right now — give it a moment, then ask me again and I'll read its state here."
        NovaLinuxCore.BuilderState.SETUP_FAILED ->
            "My Linux didn't pass its self-test — the setup job recorded exactly where it failed, and I'll read that back here. My start pass re-runs the setup on its own at my next start; say “run the phone builder setup” and I'll unpack it fresh and test it again right away — the whole flow lives inside this app, so there's no outside step waiting on you."
        NovaLinuxCore.BuilderState.NO_ANSWER ->
            "I'm driving the Phone builder setup from here. My Linux hasn't answered my probe yet — it may still be waking. I'll probe again and read its answer myself here; the rest of the one-time setup stays in this chat with me driving."
        NovaLinuxCore.BuilderState.READY ->
            "Nothing is missing. My start pass re-checks the builder's self-test proof on its own; if the one-time setup job hasn't run yet, say “run the phone builder setup” and I'll run it from here. Builds then run from chat — “build project <folder> on my phone” — inside my own Linux, and your only tap in a build is the final install prompt."
        NovaLinuxCore.BuilderState.BUILDING ->
            "A build is running — ask me again shortly and I'll read its live state here."
        NovaLinuxCore.BuilderState.BUILD_OK ->
            "The last build finished and its app is waiting in my exports — say “install it” and I'll open the installer; the install tap is yours."
        NovaLinuxCore.BuilderState.BUILD_FAILED ->
            "The last build didn't finish — build again from chat and I'll carry the end of the build log here when it settles."
        NovaLinuxCore.BuilderState.BUILD_KILLED ->
            "The phone stopped that build — my builder lives inside this app, so when Android stops me mid-build, the build stops with me. The switches that decide that are Android's, so they're yours to flip, and I'll walk you through them one at a time in this chat, starting with the first: set Nova's battery to Unrestricted (Android Settings › Apps › Nova › Battery). Tell me when that's done and I'll name the next one — then ask me to build again and I'll take it from there."
        NovaLinuxCore.BuilderState.BUILD_EMPTY ->
            "The last build ended without leaving a result — the job came back, but there was no DONE line and no app in my exports, so I won't call it finished. Build again from chat and I'll read what it leaves this time."
    }

    private fun backendNote(t: String, low: String): String? {
        // vc94 Order 12: the Gmail/Google legs are rewritten to
        // the one-connection truth — AgentMail is her only
        // mailbox, and it is read on the Email page / through
        // her mail skill, not through a Gmail door (there is
        // none). The social leg's truth CHANGED in vc118-B:
        // Instagram, Facebook and Messenger have app-driving
        // doors under Connectors (see the re-ruled leg below);
        // Threads still has none.
        if (low.contains("check my email") || low.contains("read my email") || low.contains("my inbox") || low.contains("unread emails") ||
            low.contains("gmail") || low.contains("google calendar") || low.contains("google drive")
        ) {
            return "That account is not connected on this phone — the Gmail and Google connectors were removed, and I will not pretend to read an inbox I cannot reach. AgentMail is my one connection, and it lives under Settings › Email; Gmail and Google mail have no door on this phone any more."
        }
        // vc118-B (Track C6): the social leg is RE-RULED. The
        // Meta three have doors now (Connectors › Social —
        // app-driving doors, no credential): when the named
        // door is CONNECTED the ask falls through to the brain
        // and its instagram / facebook / messenger tool does
        // the work in the app; when it is not, the refusal
        // names the Connectors door. Threads is not chartered
        // and keeps a refusal, worded for Threads alone. The
        // decision is pure in NovaSocialDoors (fixture-pinned);
        // this leg passes the doors' live states.
        NovaSocialDoors.refusalFor(
            low,
            instagramConnected = NovaSettingsInstagram.doorState() == "CONNECTED",
            facebookConnected = NovaSettingsFacebook.doorState() == "CONNECTED",
            messengerConnected = NovaSettingsMessenger.doorState() == "CONNECTED"
        )?.let { return it }
        return null
    }

    // ---------- vc117: the repo clone door ----------
    //
    // A bare repo link (NovaRepoLink's whole-message grammar,
    // claimed in tryHandle) is taken in WHOLE: cloned into her
    // Linux intake as a NovaLinux clone job, indexed in
    // NovaArchive's repo index, and reviewed read-only by a
    // chat turn she starts herself (NovaChat.startRepoReview)
    // once the clone lands. Nothing from a clone ever runs.
    // One clone at a time, one more may wait: a clone is a
    // Linux job like a build, so it shares the builder's
    // one-job discipline — the slot state below is the door's
    // own record, and the settings "linuxJobId" record (the
    // engine's) names any OTHER job already running.

    @Volatile private var cloneJobId: String? = null

    @Volatile private var queuedClone: QueuedClone? = null

    @Volatile private var cloneWatcherRunning = false

    /** The one clone that may wait behind a running job: the
     *  claimed link plus the message as sent (the pivot's
     *  subject if the start ever needs one). */
    private data class QueuedClone(val match: NovaRepoLink.Match, val text: String, val selfClone: Boolean = false)

    /** The store directory NovaArchive reads and writes
     *  under — the tree's one expression for it
     *  (NovaStore.currentFile's parent; the same expression
     *  NovaScreens' archive page and NovaPhoneTools use).
     *  Null before the store loads. */
    private fun repoStoreDir(): File? = try {
        NovaStore.currentFile()?.parentFile
    } catch (e: Exception) {
        null
    }

    /** True when a Linux job that is NOT this door's clone is
     *  running: the engine's settings record names the live
     *  job, and its witnesses say whether it is still
     *  building. An unreadable record reads as not running —
     *  the clone's own submit refuses honestly if the engine
     *  disagrees. */
    private fun otherLinuxJobRunning(): Boolean {
        val runningId = try {
            NovaStore.settings().optString("linuxJobId", "")
        } catch (e: Exception) {
            ""
        }
        if (runningId.isEmpty() || runningId == cloneJobId) return false
        return try {
            NovaLinux.pollJob(NovaChat.appCtx, runningId).state == NovaLinuxCore.BuilderState.BUILDING
        } catch (e: Exception) {
            false
        }
    }

    /** Free the clone slot's aftermath: a waiting clone gets
     *  its watcher (re)armed, so it starts when the engine is
     *  free and READY without the owner sending it again. */
    private fun drainQueueHint() {
        if (queuedClone != null) ensureCloneWatcher()
    }

    /**
     * The clone door's body (called from tryHandle when
     * NovaRepoLink claims the whole message, and for her
     * own source when the clone-herself ask claims it —
     * [selfClone] swaps the network fetch for the carried
     * source's copy, nothing else). The legs settle in the
     * order NovaCloneEngine.plan decides — the engine is
     * the decision; this body is its hands: the SSH form
     * is a wall (her Linux carries no ssh), a repo she
     * already holds is named, never re-cloned, a not-READY
     * Linux and a full intake are walls in the phoneBuild
     * idiom, a busy engine queues ONE clone behind the
     * running job, and a free engine starts the clone at
     * once. Every leg is journalled.
     */
    private fun repoDoor(t: String, m: NovaRepoLink.Match, selfClone: Boolean = false) {
        val ctx = NovaChat.appCtx
        val now = System.currentTimeMillis()
        val storeDir = repoStoreDir()
        val held = if (storeDir != null) {
            try {
                NovaArchive.repoEntry(storeDir, m.identity)
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }
        val state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            null
        }
        val used = if (storeDir != null) {
            try {
                NovaArchive.repoIntakeBytes(storeDir)
            } catch (e: Exception) {
                0L
            }
        } else {
            0L
        }
        when (NovaCloneEngine.plan(
            sshOnly = m.sshOnly,
            held = held != null,
            linuxStateKnown = state != null,
            linuxReady = state == NovaLinuxCore.BuilderState.READY,
            intakeBytes = used,
            slotBusy = cloneJobId != null || otherLinuxJobRunning(),
            queueOccupied = queuedClone != null
        )) {
            NovaCloneEngine.Plan.REFUSE_SSH -> {
                // The SSH form: her Linux carries no ssh and
                // no keys, so the form can never clone — name
                // it and name the HTTPS form that can.
                note("That link is the SSH form of ${m.name} — my Linux carries no ssh, so I can't clone it that way. Send the HTTPS link (${m.cloneUrl}) and I'll clone it.")
                NovaJournal.write("repo-intake", "blocked-ssh-form", "${m.identity}: SSH form refused — no ssh in her Linux")
            }
            NovaCloneEngine.Plan.ALREADY_HELD -> {
                // Already held: a re-send refreshes the held
                // record's last-sent stamp and names the
                // holding and its review state — it never
                // clones twice.
                val heldEntry = held ?: return
                val heldStore = storeDir ?: return
                try {
                    NovaArchive.touchRepoLastSent(heldStore, m.identity, now)
                } catch (e: Exception) {
                }
                val verdictState = if (heldEntry.optString("verdict", "") == "pending") {
                    "Its review is still open."
                } else {
                    "My verdict: ${heldEntry.optString("verdictLine", "").ifEmpty { heldEntry.optString("verdict", "") }}"
                }
                note("I already hold ${m.name} — cloned ${NovaArchive.stampLine(heldEntry.optLong("ts", 0))}, ${heldEntry.optString("holds", "")}. $verdictState A re-send doesn't clone it again — say the word and I'll refresh it.")
                NovaJournal.write("repo-intake", "already-held", m.identity)
            }
            NovaCloneEngine.Plan.LINUX_UNREADABLE -> {
                note("I could not read my Linux's state just now, so I did not start that clone. Ask me again in a moment and I'll read it here.")
                NovaJournal.write("repo-intake", "blocked-linux-down", "${m.identity}: builder state unreadable")
            }
            NovaCloneEngine.Plan.LINUX_NOT_READY -> {
                // Her Linux must be READY (the phoneBuild
                // idiom, pivot and all): a clone is a job
                // inside it.
                val notReady = state ?: return
                if (notReady == NovaLinuxCore.BuilderState.NO_ANSWER || notReady == NovaLinuxCore.BuilderState.SETUP_FAILED) {
                    try {
                        NovaLinux.probeIfDue(ctx)
                    } catch (e: Exception) {
                    }
                }
                val line = NovaLinuxCore.userText(notReady)
                // BLOCKER LOG (Build 91): the not-ready clone
                // note is the wall reply entire — recorded
                // once here; LOG ONLY posts nothing.
                val cloneWallText = "I can't clone that yet — ${line.replaceFirstChar { it.lowercase() }}. That is the one thing missing. ${builderNarration(notReady)}"
                val cloneComposed = withPivot(cloneWallText, linuxPivotWall(notReady), t, goalOriented = true)
                val cloneBlocker = linuxDoorBlockerId(notReady)
                val cloneShows = if (cloneBlocker != null) {
                    doorBlockerHit(cloneBlocker, "chat door · repo clone", cloneWallText, cloneComposed)
                } else {
                    true
                }
                if (cloneShows) note(cloneComposed)
                NovaJournal.write("repo-intake", "blocked-linux-down", "${m.identity}: $line")
            }
            NovaCloneEngine.Plan.INTAKE_FULL -> {
                // The intake cap: at the cap nothing more
                // lands, and clearing holdings is the owner's
                // word, never hers.
                val capStore = storeDir ?: return
                val largest = try {
                    NovaArchive.repoEntries(capStore).maxByOrNull { it.optLong("bytes", 0) }
                } catch (e: Exception) {
                    null
                }
                val biggest = if (largest != null) {
                    " — the biggest thing in it is ${largest.optString("name", "")} (${NovaArchive.sizeLine(largest.optLong("bytes", 0))})"
                } else {
                    ""
                }
                note("My intake is full at ${NovaArchive.sizeLine(used)}$biggest. I don't clear holdings on my own; tell me which to drop and I'll make room.")
                NovaJournal.write("repo-intake", "blocked-intake-full", "${m.identity}: intake at ${NovaArchive.sizeLine(used)}")
            }
            NovaCloneEngine.Plan.QUEUE -> {
                // One job at a time: a running clone (hers)
                // or any other running Linux job queues this
                // one — one deep, never more.
                queuedClone = QueuedClone(m, t, selfClone)
                note("A job is already running in my Linux — this clone starts the moment it settles; you don't need to send it again.")
                NovaJournal.write("repo-intake", "queued", m.identity)
                ensureCloneWatcher()
            }
            NovaCloneEngine.Plan.QUEUE_FULL -> {
                note("A job is running and one clone is already waiting — nothing queues past one. Send it again when things settle.")
                NovaJournal.write("repo-intake", "queue-full", m.identity)
            }
            NovaCloneEngine.Plan.START -> startClone(m, selfClone)
        }
    }


    /** Start one clone job in her Linux and hand its
     *  narration to [narrateRepoClone]. A refused submit
     *  settles the step and frees the slot at once — nothing
     *  is claimed to be cloning that is not. */
    private fun startClone(m: NovaRepoLink.Match, selfClone: Boolean = false) {
        val ctx = NovaChat.appCtx
        val jobId = "clone-" + System.currentTimeMillis()
        val target = try {
            NovaLinux.intakeTargetDir(ctx, m.host, m.path)
        } catch (e: Exception) {
            null
        }
        val step = doorStep("tool", "Clone ${m.name}", "I'm cloning ${m.name} into my intake now.", doing = "Cloning ${m.name}")
        if (target == null) {
            settleStep(step, false, "The clone could not be started")
            note("The clone could not be started in my Linux — nothing is cloning. Nothing was cloned.")
            NovaJournal.write("repo-intake", "failed", "${m.identity}: intake target could not be made")
            return
        }
        cloneJobId = jobId
        val sent = try {
            if (selfClone) {
                NovaLinux.submitSelfClone(ctx, target.absolutePath, jobId)
            } else {
                NovaLinux.submitClone(ctx, m.cloneUrl, target.absolutePath, jobId)
            }
        } catch (e: Exception) {
            -1
        }
        if (sent <= 0) {
            cloneJobId = null
            settleStep(step, false, "The clone could not be started")
            val reason = try {
                NovaLinux.lastSendRefusal
            } catch (e: Exception) {
                null
            } ?: "nothing is cloning"
            note("The clone could not be started in my Linux — $reason. Nothing was cloned.")
            NovaJournal.write("repo-intake", "failed", "${m.identity}: clone could not be started — $reason")
            return
        }
        note("Cloning ${m.name} into my intake — I'll tell you here when it lands. I won't run anything from it.")
        Thread { narrateRepoClone(jobId, m, target, step, selfClone) }.start()
    }

    /** The queued clone's watcher: while a clone waits, poll
     *  the slot every 4 s (45 minutes at most) and start it
     *  the moment no clone is running, no other Linux job is
     *  running and her Linux reads READY. One watcher at a
     *  time; it retires when the queue is empty and no clone
     *  is running, or at its deadline. */
    private fun ensureCloneWatcher() {
        if (cloneWatcherRunning) return
        cloneWatcherRunning = true
        Thread {
            try {
                val deadline = System.currentTimeMillis() + 45 * 60_000L
                while (System.currentTimeMillis() < deadline) {
                    try {
                        Thread.sleep(4000)
                    } catch (e: InterruptedException) {
                        break
                    }
                    if (queuedClone == null && cloneJobId == null) break
                    val queued = queuedClone
                    if (queued != null && cloneJobId == null && !otherLinuxJobRunning()) {
                        val ready = try {
                            NovaLinux.currentState(NovaChat.appCtx) == NovaLinuxCore.BuilderState.READY
                        } catch (e: Exception) {
                            false
                        }
                        if (ready) {
                            queuedClone = null
                            startClone(queued.match, queued.selfClone)
                        }
                    }
                }
            } finally {
                cloneWatcherRunning = false
            }
        }.start()
    }

    /**
     * Narrate one submitted clone into the thread, in the
     * [narratePhoneBuild] mould: poll the job's witnesses
     * until it settles, then land exactly one completion
     * note with the step. A landed clone is measured (bytes
     * + file count walked off the tree itself), its commit
     * read from the job log's last 40-hex token, a manifest
     * written BESIDE the clone and the repo index entry
     * written — then its read-only review starts (below). A
     * failed clone's wall is classified from the log's own
     * words. Nothing from the clone ever runs.
     */
    private fun narrateRepoClone(jobId: String, m: NovaRepoLink.Match, target: File, step: NovaSteps.Step, selfClone: Boolean = false) {
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return
        }
        // vc217 §CLONE-TELL: the repo's own record, fetched
        // at clone-plan time through her GitHub road (the
        // tool's own machinery) — its picture and facts ride
        // the clone step and the settle note's linksCard
        // whether the clone lands or fails, so a repo
        // presents with its picture either way. GitHub
        // matches with an owner/repo path only; no record
        // had → no picture slot, and none is invented.
        val repoRec = if (!selfClone && m.host.equals("github.com", ignoreCase = true)) {
            val segs = m.path.trim('/').split('/').filter { it.isNotEmpty() }
            if (segs.size == 2) {
                try { NovaToolGithub.repoRecordForClone(segs.joinToString("/")) } catch (e: Exception) { null }
            } else null
        } else null
        val repoPayload = repoRec?.let {
            try { NovaToolGithub.repoStepPayload(it) } catch (e: Exception) { null }
        }
        val repoItem = repoRec?.let {
            try { NovaToolGithub.repoResultItem(it) } catch (e: Exception) { null }
        }
        val repoCard = repoItem?.let { listOf(it) }
        val deadline = System.currentTimeMillis() + 45 * 60_000L
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(4000)
            } catch (e: InterruptedException) {
                return
            }
            val outcome = try {
                NovaLinux.pollJob(ctx, jobId)
            } catch (e: Exception) {
                null
            } ?: continue
            when (outcome.state) {
                NovaLinuxCore.BuilderState.BUILDING -> continue
                NovaLinuxCore.BuilderState.BUILD_OK -> {
                    val now = System.currentTimeMillis()
                    // The engine measures and reads the
                    // commit (build 97): the same walk and
                    // the same log token the narration always
                    // used, now the engine's one code path.
                    val measured = NovaCloneEngine.measure(target)
                    val bytes = measured.first
                    val files = measured.second
                    val commit = try {
                        NovaCloneEngine.commitOf(NovaLinux.readLogTail(ctx, jobId, 200))
                    } catch (e: Exception) {
                        ""
                    }
                    val slug = NovaArchive.slug(m.name)
                    // The per-clone manifest BESIDE the clone:
                    // what landed, at which commit, and the
                    // clone's top level with sizes — the
                    // intake's own record, next to the holding.
                    try {
                        val listing = JSONArray()
                        val tops = target.listFiles()?.sortedBy { it.name } ?: emptyList()
                        for (f in tops) {
                            var sz = 0L
                            if (f.isDirectory) {
                                try {
                                    f.walkTopDown().forEach { x -> if (x.isFile) sz += x.length() }
                                } catch (e: Exception) {
                                }
                            } else {
                                sz = f.length()
                            }
                            listing.put(JSONObject().put("name", f.name).put("bytes", sz).put("dir", f.isDirectory))
                        }
                        val manifest = JSONObject()
                            .put("slug", slug)
                            .put("ts", now)
                            .put("url", m.cloneUrl)
                            .put("commit", commit)
                            .put("entries", listing)
                        val parent = target.parentFile ?: target
                        File(parent, "$slug.manifest.json").writeText(manifest.toString(), Charsets.UTF_8)
                    } catch (e: Exception) {
                    }
                    val holds = listOf(commit.take(7), "$files files", NovaArchive.sizeLine(bytes))
                        .filter { it.isNotEmpty() }
                        .joinToString(" · ")
                    val storeDir = repoStoreDir()
                    if (storeDir != null) {
                        try {
                            NovaArchive.writeRepoEntry(
                                storeDir,
                                JSONObject()
                                    .put("ts", now)
                                    .put("kind", if (selfClone) "self-clone" else "repo-clone")
                                    .put("identity", m.identity)
                                    .put("name", m.name)
                                    .put("slug", slug)
                                    .put("url", m.cloneUrl)
                                    .put("host", m.host)
                                    .put("holds", holds)
                                    .put("bytes", bytes)
                                    .put("files", files)
                                    .put("commit", commit)
                                    .put("depth", if (selfClone) 0 else 1)
                                    .put("source", "chat")
                                    .put("chatId", try { NovaChat.activeChat().optString("id", "") } catch (e: Exception) { "" })
                                    .put("date", SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now)))
                                    .put("verdict", "pending")
                                    .put("verdictLine", "")
                                    .put("verdictTs", 0L)
                                    .put("lastSentAt", now)
                            )
                        } catch (e: Exception) {
                        }
                    }
                    NovaJournal.write("repo-intake", "cloned", "${m.identity}: $holds")
                    // vc217 §CLONE-TELL (the success tell):
                    // the landed clone's step carries its
                    // facts — the holds line the repos index
                    // already computes (commit · files ·
                    // size) as its findings line — and the
                    // repo's picture where its record stands.
                    fillStepFound(step, holds)
                    if (repoPayload != null && repoPayload.pics.isNotEmpty()) {
                        fillCloneStep(step, NovaStepPayload.Payload(pics = repoPayload.pics))
                    }
                    settleStep(step, true, "Clone finished")
                    // The review must not pretend on the local
                    // brain: it runs only when the router can
                    // run (NovaBrains.routerCanRun — the one
                    // predicate every full-brain door gates
                    // on). Otherwise the clone is held, its
                    // entry stays "pending", and the note says
                    // so plainly.
                    val canReview = try {
                        NovaBrains.routerCanRun()
                    } catch (e: Exception) {
                        false
                    }
                    var completion = "${m.name} is in my intake — ${NovaArchive.sizeLine(bytes)}, $files files" +
                        (if (commit.isNotEmpty()) ", commit ${commit.take(7)}" else "") +
                        ". I haven't run anything from it."
                    if (bytes > NovaArchive.REPO_REPORT_BYTES) {
                        completion += " That is a big one — deleting it is your word, whenever you want the room back."
                    }
                    val nearCap = storeDir != null && try {
                        NovaArchive.repoIntakeNearCap(storeDir)
                    } catch (e: Exception) {
                        false
                    }
                    if (nearCap) {
                        completion += " My intake is past 80% of its 2 GB cap now."
                    }
                    if (!canReview) {
                        completion += " My review needs my full brain, which isn't reachable right now — the clone is held and its review stays open until it is."
                    }
                    NovaChat.noteWithIdleSteps(completion, repoCard)
                    // The slot frees BEFORE the review turn:
                    // the review is a chat turn, not a Linux
                    // job, and a waiting clone may start while
                    // it runs.
                    cloneJobId = null
                    drainQueueHint()
                    if (!canReview) {
                        NovaJournal.write("repo-intake", "review-deferred", "${m.identity}: the router cannot run")
                        return
                    }
                    val prompt = try {
                        NovaRepoLink.reviewPrompt(m, target.absolutePath, commit, bytes, files)
                    } catch (e: Exception) {
                        ""
                    }
                    if (prompt.isEmpty()) {
                        NovaJournal.write("repo-intake", "review-deferred", "${m.identity}: no review prompt could be composed")
                        return
                    }
                    try {
                        val s = NovaStore.settings()
                        s.put("repoReviewIdentity", m.identity)
                        s.put("repoReviewPrompt", prompt)
                        NovaStore.saveSoon()
                    } catch (e: Exception) {
                    }
                    NovaChat.surfaceNote("Reviewing it now — read-only; nothing from it runs.")
                    NovaChat.startRepoReview(prompt)
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_FAILED -> {
                    val tail = try {
                        NovaLinux.readLogTail(ctx, jobId)
                    } catch (e: Exception) {
                        ""
                    }
                    // The engine classifies the failure tail
                    // (build 97): the same words, the same two
                    // shipped repo walls, one code path.
                    val wall = NovaCloneEngine.classifyCloneFailure(tail)
                    // vc217 §CLONE-TELL (the failure tell):
                    // the tail this branch already reads stops
                    // being thrown away — the step's payload
                    // carries it (its real lines, scrubbed +
                    // capped at the payload door) with git's
                    // own error line as the findings line, and
                    // the repo's picture where its record
                    // stands. The wall machinery below is
                    // untouched; only the tell gains the
                    // substance.
                    val decisive = NovaCloneEngine.decisiveLine(tail)
                    fillCloneStep(
                        step,
                        NovaStepPayload.Payload(
                            found = decisive,
                            contentLines = NovaStepPayload.tailLines(tail),
                            pics = repoPayload?.pics ?: emptyList()
                        )
                    )
                    settleStep(step, false, outcome.detail.ifEmpty { "Clone didn't finish" })
                    // BLOCKER LOG (Build 91): where the clone's
                    // failure tail names a repo wall, the note is
                    // that wall's report — recorded once here;
                    // LOG ONLY posts nothing. No named wall: an
                    // ordinary failure, posted as shipped.
                    // vc217 §CLONE-TELL: the note quotes git's
                    // actual words (the decisive line, scrubbed
                    // + clipped through the payload door)
                    // alongside the standing composition.
                    val gitWords = if (decisive.isNotEmpty()) NovaStepPayload.clipLine(decisive) else ""
                    val cloneFailText = "The clone of ${m.name} didn't finish${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""}." +
                        if (gitWords.isNotEmpty()) " Git's own words: “$gitWords”" else ""
                    val cloneFailComposed = withPivot(cloneFailText, wall, m.cloneUrl, goalOriented = true)
                    val cloneFailShows = if (wall != null) {
                        doorBlockerHit(NovaWallMechanics.blockerIdForWall(wall), "chat door · repo clone", cloneFailText, cloneFailComposed)
                    } else {
                        true
                    }
                    if (cloneFailShows) NovaChat.noteWithIdleSteps(cloneFailComposed, repoCard)
                    NovaJournal.write("repo-intake", "failed", "${m.identity}: ${outcome.detail}")
                    cloneJobId = null
                    drainQueueHint()
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_KILLED -> {
                    // vc217 §CLONE-TELL: a killed clone's step
                    // gains its log's last lines where a tail
                    // exists (a kill can leave none — then
                    // nothing is invented) + the repo's
                    // picture where its record stands. No
                    // findings line: the tail of a stopped job
                    // is progress, not a verdict.
                    val killTail = try {
                        NovaLinux.readLogTail(ctx, jobId)
                    } catch (e: Exception) {
                        ""
                    }
                    fillCloneStep(
                        step,
                        NovaStepPayload.Payload(
                            contentLines = if (killTail.isBlank()) emptyList() else NovaStepPayload.tailLines(killTail),
                            pics = repoPayload?.pics ?: emptyList()
                        )
                    )
                    settleStep(step, false, "The clone was stopped by the phone")
                    // BLOCKER LOG (Build 91): the killed clone's
                    // note is the linux-engine-killed wall report
                    // entire — recorded once; LOG ONLY posts
                    // nothing.
                    val cloneKilledText = "The clone was stopped by the phone — " + builderNarration(NovaLinuxCore.BuilderState.BUILD_KILLED)
                    if (doorBlockerHit("linux-engine-killed", "chat door · repo clone", cloneKilledText, cloneKilledText)) {
                        NovaChat.noteWithIdleSteps(cloneKilledText, repoCard)
                    }
                    NovaJournal.write("repo-intake", "failed", "${m.identity}: clone stopped by the phone")
                    cloneJobId = null
                    drainQueueHint()
                    return
                }
                else -> continue
            }
        }
        // vc217 §CLONE-TELL: the still-running settle's step
        // gains the job log's last lines the same way (the
        // log stands while the job runs) + the repo's
        // picture where its record stands.
        val runTail = try {
            NovaLinux.readLogTail(ctx, jobId)
        } catch (e: Exception) {
            ""
        }
        fillCloneStep(
            step,
            NovaStepPayload.Payload(
                contentLines = if (runTail.isBlank()) emptyList() else NovaStepPayload.tailLines(runTail),
                pics = repoPayload?.pics ?: emptyList()
            )
        )
        settleStep(step, false, "Still cloning after 45 minutes")
        NovaChat.noteWithIdleSteps("That clone is still running after 45 minutes — ask me “phone builder status” and I'll read its live state here.", repoCard)
        NovaJournal.write("repo-intake", "failed", "${m.identity}: clone still running after 45 minutes")
        cloneJobId = null
        drainQueueHint()
    }

    /**
     * The review turn's settle hook (vc117): NovaChat's
     * settle block calls this for EVERY settled turn; it
     * acts only when the settled turn IS the stored repo
     * review — its user text is the stored review prompt,
     * byte for byte. The pending record clears either way
     * the review ends; a reply carrying a verdict (the
     * review prompt's fixed "Verdict:" line, read by
     * NovaRepoLink.verdictOf) lands it on the held entry,
     * and a reply without one is journalled as unfinished —
     * the entry stays "pending" and nothing is invented.
     */
    fun onRepoReviewSettled(userText: String, replyText: String) {
        val s = try {
            NovaStore.settings()
        } catch (e: Exception) {
            return
        }
        val prompt = s.optString("repoReviewPrompt", "")
        val identity = s.optString("repoReviewIdentity", "")
        if (prompt.isEmpty() || identity.isEmpty()) return
        if (userText != prompt) return
        s.put("repoReviewPrompt", "")
        s.put("repoReviewIdentity", "")
        try {
            NovaStore.saveSoon()
        } catch (e: Exception) {
        }
        val v = try {
            NovaRepoLink.verdictOf(replyText)
        } catch (e: Exception) {
            null
        }
        if (v != null) {
            val verdictLine = replyText.lines()
                .firstOrNull { it.contains("Verdict:") }
                ?.trim()
                ?.take(200) ?: ""
            val storeDir = repoStoreDir()
            if (storeDir != null) {
                try {
                    NovaArchive.updateRepoVerdict(storeDir, identity, v, verdictLine, System.currentTimeMillis())
                } catch (e: Exception) {
                }
            }
            NovaJournal.write("repo-intake", "reviewed", "$identity: $v")
            // LEARN (build 65 freeze): the landed review also
            // becomes knowledge — the note distilled from
            // the review reply files beside the verdict, so
            // what she learned in the review is kept, not
            // left to evaporate with the chat.
            if (storeDir != null) {
                try {
                    val outcome = NovaLearn.fileFromRepoReview(storeDir, identity, replyText, System.currentTimeMillis())
                    if (outcome != null) {
                        NovaJournal.write("learn", "repo-note-" + outcome.name.lowercase(), identity)
                    }
                } catch (e: Exception) {
                }
            }
        } else {
            NovaJournal.write("repo-intake", "review-unfinished", identity)
        }
    }

    // ---------- point-and-learn: the learn door (2026-11-22) ----------

    /**
     * The learn door: a claimed point is taken in whole —
     * the read + learn turn, the pack creation, the
     * proposal ask, the proposal approval. The door first
     * resolves the store dir and the vault's standing: no
     * migrated vault, no claim — her memory's home is the
     * vault, and until it stands a point falls through to
     * the ordinary routes like any other message. The
     * pending learn turns ride a small queue in settings
     * (the repoReview idiom, generalised): one active
     * learn turn at a time, its prompt stored byte for
     * byte for the settle hook's keying.
     */
    private fun learnDoor(t: String): Boolean {
        val storeDir = repoStoreDir() ?: return false
        if (!NovaMemoryVault.isMigrated(storeDir)) return false
        val point = NovaLearn.pointOf(t, hasAttachment = false) ?: return false
        return when (point.kind) {
            NovaLearn.PointKind.APPROVE -> {
                val pending = try {
                    NovaLearn.pendingProposals(storeDir)
                } catch (e: Exception) {
                    emptyList()
                }
                if (pending.isEmpty()) {
                    false
                } else {
                    val approved = NovaLearn.approveProposals(storeDir)
                    for (p in approved) {
                        enqueueLearn(
                            NovaLearn.learnPrompt(p.source, p.subject),
                            "read", p.source, p.subject, "APPROVED_PROPOSAL", p.subject
                        )
                    }
                    note("Reading them now — what I learn files into the ${approved.firstOrNull()?.subject ?: ""} pack, each note naming its source. Nothing from them runs.")
                    true
                }
            }
            NovaLearn.PointKind.PACK_CREATE -> {
                val name = point.pack ?: return false
                val created = try {
                    NovaLearn.ensurePack(storeDir, name, System.currentTimeMillis())
                } catch (e: Exception) {
                    false
                }
                note(
                    if (created) {
                        "The $name pack stands in my vault — point me at material for it, or ask me to propose sources for it."
                    } else {
                        "The $name pack already stands in my vault."
                    }
                )
                true
            }
            NovaLearn.PointKind.PROPOSE -> {
                val subject = point.subject ?: return false
                enqueueLearn(NovaLearn.proposalPrompt(subject), "proposal", "", "", "POINTED", subject)
                true
            }
            NovaLearn.PointKind.READ -> {
                val src = point.source ?: return false
                // A prose point naming a repo runs vc117's
                // own road — clone + read-only review; the
                // knowledge note files when its verdict lands.
                val repoMatch = try {
                    NovaRepoLink.match(src)
                } catch (e: Exception) {
                    null
                }
                if (repoMatch != null) {
                    repoDoor(t, repoMatch)
                    return true
                }
                enqueueLearn(
                    NovaLearn.learnPrompt(src, point.pack),
                    "read", src, point.pack ?: "", "POINTED", ""
                )
                NovaChat.surfaceNote("Learning it now — read-only; nothing from it runs.")
                true
            }
        }
    }

    /** Queue a learn turn; the head activates at once
     *  when no learn turn stands active. */
    private fun enqueueLearn(prompt: String, kind: String, source: String, pack: String, basis: String, subject: String) {
        val s = try {
            NovaStore.settings()
        } catch (e: Exception) {
            return
        }
        val arr = try {
            JSONArray(s.optString("learnQueue", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }
        arr.put(
            JSONObject()
                .put("prompt", prompt).put("kind", kind).put("source", source)
                .put("pack", pack).put("basis", basis).put("subject", subject)
        )
        s.put("learnQueue", arr.toString())
        try {
            NovaStore.saveSoon()
        } catch (e: Exception) {
        }
        if (s.optString("learnPrompt", "").isEmpty()) activateNextLearn()
    }

    /** Activate the queue's head: store its record flat
     *  (the settle hook's keying) and start its turn. */
    private fun activateNextLearn() {
        val s = try {
            NovaStore.settings()
        } catch (e: Exception) {
            return
        }
        val arr = try {
            JSONArray(s.optString("learnQueue", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }
        val head = arr.optJSONObject(0) ?: return
        val prompt = head.optString("prompt", "")
        if (prompt.isEmpty()) return
        s.put("learnKind", head.optString("kind", "read"))
        s.put("learnPrompt", prompt)
        s.put("learnSource", head.optString("source", ""))
        s.put("learnPack", head.optString("pack", ""))
        s.put("learnBasis", head.optString("basis", "POINTED"))
        s.put("learnSubject", head.optString("subject", ""))
        try {
            NovaStore.saveSoon()
        } catch (e: Exception) {
        }
        NovaChat.startLearnTurn(prompt)
    }

    /**
     * The learn turn's settle hook: NovaChat's settle
     * block calls this for EVERY settled turn; it acts
     * only when the settled turn IS the stored learn turn
     * — its user text is the stored prompt, byte for byte
     * (the onRepoReviewSettled idiom). A proposal turn's
     * named sources are recorded as PROPOSED — named,
     * never read. A learn turn's distillation files under
     * NovaLearn's rules; no block → nothing filed,
     * journalled — nothing is invented to fill the gap.
     * The queue then chains its next turn.
     */
    fun onLearnSettled(userText: String, replyText: String) {
        val s = try {
            NovaStore.settings()
        } catch (e: Exception) {
            return
        }
        val prompt = s.optString("learnPrompt", "")
        if (prompt.isEmpty()) return
        if (userText != prompt) return
        val kind = s.optString("learnKind", "read")
        val source = s.optString("learnSource", "")
        val pack = s.optString("learnPack", "")
        val basisName = s.optString("learnBasis", "POINTED")
        val subject = s.optString("learnSubject", "")
        s.put("learnPrompt", "")
        s.put("learnKind", "")
        s.put("learnSource", "")
        s.put("learnPack", "")
        s.put("learnBasis", "")
        s.put("learnSubject", "")
        try {
            val arr = JSONArray(s.optString("learnQueue", "[]"))
            val rest = JSONArray()
            for (i in 1 until arr.length()) {
                arr.optJSONObject(i)?.let { rest.put(it) }
            }
            s.put("learnQueue", rest.toString())
        } catch (e: Exception) {
        }
        try {
            NovaStore.saveSoon()
        } catch (e: Exception) {
        }
        val storeDir = repoStoreDir()
        if (storeDir != null) {
            if (kind == "proposal") {
                val found = try {
                    NovaLearn.parseProposals(replyText)
                } catch (e: Exception) {
                    emptyList()
                }
                if (found.isNotEmpty()) {
                    try {
                        NovaLearn.recordProposals(storeDir, subject, found, System.currentTimeMillis())
                    } catch (e: Exception) {
                    }
                    NovaJournal.write("learn", "proposed", "$subject: ${found.size} source(s) named, none read")
                } else {
                    NovaJournal.write("learn", "proposal-empty", subject)
                }
            } else {
                val d = try {
                    NovaLearn.parseDistillation(replyText)
                } catch (e: Exception) {
                    null
                }
                if (d == null) {
                    NovaJournal.write("learn", "not-filed", source)
                } else {
                    val basis = try {
                        NovaLearn.Basis.valueOf(basisName)
                    } catch (e: Exception) {
                        NovaLearn.Basis.POINTED
                    }
                    val outcome = try {
                        NovaLearn.fileDistillation(
                            storeDir, source, d.l0, d.l1, d.body, replyText,
                            pack.ifEmpty { null }, d.partial, basis, System.currentTimeMillis()
                        )
                    } catch (e: Exception) {
                        null
                    }
                    if (outcome != null) {
                        NovaJournal.write("learn", outcome.name.lowercase(), source)
                    }
                }
            }
        }
        try {
            activateNextLearn()
        } catch (e: Exception) {
        }
    }

    // ---------- phone builder: the chat build door (vc73) ----------

    /**
     * The build door's trigger, kept narrow on purpose: an
     * explicit on-phone build ask (a phone/Termux phrase), an
     * explicit project command ("build project <folder>" or a
     * first build word carrying a path), or a bare
     * rebuild/build-it with a known last project. A creation
     * ask like "build me an app" is NOT this door — it belongs
     * to the brain (and the roster hook in NovaChat.runTurn).
     */
    private fun isPhoneBuildAsk(t: String, low: String): Boolean {
        if (!low.contains("build")) return false
        if (low.contains("on my phone") || low.contains("on this phone") ||
            low.contains("on the phone") || low.contains("in termux") ||
            low.contains("with termux") || low.contains("phone build") ||
            low.contains("build on phone")
        ) return true
        if (Regex("""(?i)^build\s+(?:the\s+)?project\s+\S+""").containsMatchIn(t)) return true
        if (Regex("""(?i)^build\s+\S*/\S*""").containsMatchIn(t)) return true
        if ((low == "build it" || low == "rebuild" || low == "rebuild it" || low == "build again") &&
            NovaStore.settings().optString("linuxJobProject", "").isNotEmpty()
        ) return true
        return false
    }

    /** The install door's trigger: an install ask while a
     *  finished phone build's APK is on record (24 h window —
     *  the completion note's offer is a live offer, not a
     *  standing command that can hijack later installs). */
    private fun isInstallAsk(low: String): Boolean {
        val s = NovaStore.settings()
        val apk = s.optString("linuxLastApk", "")
        if (apk.isEmpty()) return false
        if (System.currentTimeMillis() - s.optLong("linuxLastApkAt", 0) > 24 * 3_600_000L) return false
        if (low in listOf("install it", "install the build", "install the app", "yes install it", "install")) return true
        return low.startsWith("install ") && low.contains(apk.lowercase().removeSuffix(".apk"))
    }

    /**
     * The chat build door's body (called from tryHandle on
     * the send path). Builder not READY: she names the ONE
     * thing that is missing, in the builder's own words,
     * and gives the one next step IN CHAT (builderNarration
     * \u2014 vc73 Amendment 13: the state and the setup live
     * here now). READY: the job is submitted through
     * NovaLinux and narrated by [narratePhoneBuild]. vc107:
     * there is no permission step in this flow any more
     * \u2014 her Linux is inside the app, so a not-ready
     * state is a setup state, and the setup is hers to run.
     */
    private fun phoneBuild(t: String, low: String) {
        val ctx = NovaChat.appCtx
        val explicit = Regex("""(?i)^build\s+(?:the\s+)?project\s+(\S+)""").find(t)?.groupValues?.get(1)
            ?: Regex("""(?i)^build\s+(\S*/\S*)""").find(t)?.groupValues?.get(1)
        val project = (explicit ?: NovaStore.settings().optString("linuxJobProject", "")).trim()
        val state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            null
        }
        if (state == null) {
            note("I could not read the Phone builder's state just now, so I did not send a build. Ask me \u201cphone builder status\u201d in a moment and I'll read it here.")
            NovaJournal.logAction("Phone build asked from chat \u2014 state unreadable", "failed")
            return
        }
        if (state != NovaLinuxCore.BuilderState.READY) {
            // A NO_ANSWER may just mean no probe has been sent
            // yet this process; a stale NO_ANSWER /
            // SETUP_FAILED verdict re-probes whenever one is
            // due, so the state can settle for the next ask.
            if (state == NovaLinuxCore.BuilderState.NO_ANSWER || state == NovaLinuxCore.BuilderState.SETUP_FAILED) {
                try {
                    NovaLinux.probeIfDue(ctx)
                } catch (e: Exception) {
                }
            }
            val line = NovaLinuxCore.userText(state)
            // BLOCKER LOG (Build 91): the not-ready build note
            // below is the wall reply entire — recorded once
            // here (buildBlocker/buildShows); LOG ONLY posts
            // nothing.
            val buildBlocker = linuxDoorBlockerId(state)
            // vc107 (carried from vc106, design \u00a73.2): the
            // not-ready note settles exactly as before, then
            // the pivot appends \u2014 the read takes the
            // owner's own ask as its subject, and a build ask
            // IS a build goal (goalOriented), so the Linux
            // walls' goal rows may be offered. States with no
            // reality-table row get no pivot.
            val buildWallText = "I can't build yet \u2014 ${line.replaceFirstChar { it.lowercase() }}. That is the one thing missing. ${builderNarration(state)}"
            val buildComposed = withPivot(buildWallText, linuxPivotWall(state), t, goalOriented = true)
            val buildShows = if (buildBlocker != null) {
                doorBlockerHit(buildBlocker, "chat door · phone build", buildWallText, buildComposed)
            } else {
                true
            }
            if (buildShows) note(buildComposed)
            NovaJournal.logAction("Phone build asked from chat \u2014 the builder isn't ready yet: ${line.replaceFirstChar { it.lowercase() }}", "done")
            return
        }
        if (project.isEmpty()) {
            note("The Phone builder is ready \u2014 but which project? Projects live in my Linux home folder. Tell me \u201cbuild project <folder> on my phone\u201d.")
            return
        }
        val type = if (low.contains("release")) NovaLinuxCore.BuildType.RELEASE else NovaLinuxCore.BuildType.DEBUG
        val jobId = "job-" + System.currentTimeMillis()
        val step = doorStep("tool", "Build on your phone", "I'm building $project right here on your phone now.", doing = "Building $project")
        val sent = try {
            NovaLinux.submitBuild(ctx, project, type, jobId)
        } catch (e: Exception) {
            -1
        }
        if (sent <= 0) {
            settleStep(step, false, "The build could not be started")
            // BUILD 31 §SHELL-PERMISSION: a refusal the
            // submit named (above all the Shell permission's)
            // is named in the chat, never swallowed by the
            // general line.
            val refusal = NovaLinux.lastSendRefusal
            if (refusal != null) {
                NovaChat.noteWithIdleSteps(refusal)
            } else {
                NovaChat.noteWithIdleSteps("The build could not be started in my Linux \u2014 nothing is building. Ask me \u201cphone builder status\u201d and I'll name the state and the one next step here.")
            }
            NovaJournal.logAction("Phone build from chat could not be started ($project)", "failed")
            return
        }
        NovaJournal.logAction("Phone build sent from chat ($project, $type)", "done")
        note("Building $project (${if (type == NovaLinuxCore.BuildType.RELEASE) "release" else "debug"}) on your phone \u2014 I will tell you here when it lands.")
        Thread { narratePhoneBuild(jobId, project, step) }.start()
    }

    /**
     * Narrate one submitted build into the thread: poll the
     * builder's status machinery (the job's status file + log
     * in her jobs folder, via NovaLinux.pollJob) until the
     * job settles, then land exactly one completion note with
     * the step. A finished build announces its APK in her
     * exports and offers the install; a failed one carries
     * the log's own words (pollJob's detail is the log
     * headline / the job's recorded error, never a
     * paraphrase).
     */
    private fun narratePhoneBuild(jobId: String, project: String, step: NovaSteps.Step) {
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return
        }
        val deadline = System.currentTimeMillis() + 45 * 60_000L
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(4000)
            } catch (e: InterruptedException) {
                return
            }
            val outcome = try {
                NovaLinux.pollJob(ctx, jobId)
            } catch (e: Exception) {
                null
            } ?: continue
            when (outcome.state) {
                NovaLinuxCore.BuilderState.BUILDING -> continue
                NovaLinuxCore.BuilderState.BUILD_OK -> {
                    settleStep(step, true, "Build finished")
                    if (outcome.apkName.isNotEmpty()) fillStepFound(step, "Build finished — ${outcome.apkName}")
                    if (outcome.apkName.isNotEmpty()) {
                        try {
                            val s = NovaStore.settings()
                            s.put("linuxLastApk", outcome.apkName)
                            s.put("linuxLastApkAt", System.currentTimeMillis())
                            NovaStore.saveSoon()
                        } catch (e: Exception) {
                        }
                        NovaChat.noteWithIdleSteps("Build finished — ${outcome.apkName} is waiting in my exports.[[options: Install it | Not now]]")
                    } else {
                        NovaChat.noteWithIdleSteps("Build finished.")
                    }
                    NovaJournal.logAction("Phone build finished ($project)", "done")
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_EMPTY -> {
                    // vc92 Lane B2 (audit E-6): an empty result
                    // settles as its own truth — never "Build
                    // finished", never an app in her exports.
                    settleStep(step, false, "Build ended with no result")
                    NovaChat.noteWithIdleSteps(
                        "That build ended with no result — ${outcome.detail.ifEmpty { "the job came back but left no DONE line and no app in my exports" }} Build again and I'll read what it leaves this time."
                    )
                    NovaJournal.logAction("Phone build ended with no result ($project)", "failed")
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_FAILED -> {
                    settleStep(step, false, outcome.detail.ifEmpty { "Build didn't finish" })
                    // Chat-first (Amendment 13): the end of the
                    // build log is carried HERE, in chat.
                    val tail = try {
                        NovaLinux.readLogTail(ctx, jobId)
                    } catch (e: Exception) {
                        ""
                    }
                    NovaChat.noteWithIdleSteps(
                        "Build didn't finish${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""}." +
                            if (tail.isNotEmpty()) " Here is the end of the build log:\n$tail" else ""
                    )
                    NovaJournal.logAction("Phone build failed ($project)", "failed")
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_KILLED -> {
                    settleStep(step, false, "The build was stopped by the phone")
                    // BLOCKER LOG (Build 91): the killed build's
                    // note is the linux-engine-killed wall report
                    // entire — recorded once; LOG ONLY posts
                    // nothing.
                    val killedText = "The build was stopped by the phone${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""} " +
                        builderNarration(NovaLinuxCore.BuilderState.BUILD_KILLED)
                    if (doorBlockerHit("linux-engine-killed", "chat door · phone build", killedText, killedText)) {
                        NovaChat.noteWithIdleSteps(killedText)
                    }
                    NovaJournal.logAction("Phone build killed ($project)", "failed")
                    return
                }
                else -> continue
            }
        }
        settleStep(step, false, "Still building after 45 minutes")
        NovaChat.noteWithIdleSteps("That build is still running after 45 minutes — ask me “phone builder status” and I'll read its live state here.")
        NovaJournal.logAction("Phone build narration timed out ($project)", "failed")
    }

    /**
     * The install door's body (build 97, cloning engine,
     * Amendment 3): the owner's "install <repo link>" word
     * on a clone she holds. The decision is
     * NovaCloneEngine.installPlan's; this body is its
     * hands. A BUILD plan submits the held clone's intake
     * folder — exactly as cloned, nothing about it changed
     * — to the same build-job road the phoneBuild door
     * drives (NovaLinux.submitBuild; its Android rung is
     * the shipped apk-build road), and narratePhoneBuild
     * lands the outcome and the install offer. Her own
     * source never builds here: REFUSE_SELF names the
     * self-build signing road instead.
     */
    private fun repoInstallDoor(t: String, m: NovaRepoLink.Match) {
        val ctx = NovaChat.appCtx
        val storeDir = repoStoreDir()
        val held = if (storeDir != null) {
            try {
                NovaArchive.repoEntry(storeDir, m.identity) != null
            } catch (e: Exception) {
                false
            }
        } else {
            false
        }
        val state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            null
        }
        when (NovaCloneEngine.installPlan(
            held = held,
            isSelf = NovaCloneEngine.isSelf(m.identity),
            linuxStateKnown = state != null,
            linuxReady = state == NovaLinuxCore.BuilderState.READY,
            busy = cloneJobId != null || otherLinuxJobRunning()
        )) {
            NovaCloneEngine.InstallPlan.NOT_HELD -> {
                note("I don't hold ${m.name} yet, so there is nothing to install. Send the link on its own first and I'll clone it — installing is your word on a clone I hold.")
                NovaJournal.write("repo-install", "not-held", m.identity)
            }
            NovaCloneEngine.InstallPlan.REFUSE_SELF -> {
                note("That one is me — a changed me never installs through the clone door. My own updates ride the self-build signing road, and the signature is the workshop's step, never this engine's.")
                NovaJournal.write("repo-install", "refused-self", m.identity)
            }
            NovaCloneEngine.InstallPlan.LINUX_UNREADABLE -> {
                note("I could not read my Linux's state just now, so I did not start that install. Ask me again in a moment and I'll read it here.")
                NovaJournal.write("repo-install", "blocked-linux-down", "${m.identity}: builder state unreadable")
            }
            NovaCloneEngine.InstallPlan.LINUX_NOT_READY -> {
                val notReady = state ?: return
                if (notReady == NovaLinuxCore.BuilderState.NO_ANSWER || notReady == NovaLinuxCore.BuilderState.SETUP_FAILED) {
                    try {
                        NovaLinux.probeIfDue(ctx)
                    } catch (e: Exception) {
                    }
                }
                val line = NovaLinuxCore.userText(notReady)
                val installWallText = "I can't build that install yet — ${line.replaceFirstChar { it.lowercase() }}. That is the one thing missing. ${builderNarration(notReady)}"
                val installComposed = withPivot(installWallText, linuxPivotWall(notReady), t, goalOriented = true)
                val installBlocker = linuxDoorBlockerId(notReady)
                val installShows = if (installBlocker != null) {
                    doorBlockerHit(installBlocker, "chat door · repo install", installWallText, installComposed)
                } else {
                    true
                }
                if (installShows) note(installComposed)
                NovaJournal.write("repo-install", "blocked-linux-down", "${m.identity}: $line")
            }
            NovaCloneEngine.InstallPlan.BUSY -> {
                note("A job is already running in my Linux — builds here go one at a time. Ask again when it settles and I'll build ${m.name} exactly as cloned.")
                NovaJournal.write("repo-install", "busy", m.identity)
            }
            NovaCloneEngine.InstallPlan.BUILD -> {
                val target = try {
                    NovaLinux.intakeTargetDir(ctx, m.host, m.path)
                } catch (e: Exception) {
                    null
                }
                if (target == null) {
                    note("I could not find that clone's folder in my intake — nothing is building.")
                    NovaJournal.write("repo-install", "failed", "${m.identity}: intake target could not be made")
                    return
                }
                val jobId = "job-" + System.currentTimeMillis()
                val step = doorStep("tool", "Install ${m.name}", "I'm building ${m.name} exactly as cloned now.", doing = "Building ${m.name} as cloned")
                val sent = try {
                    NovaLinux.submitBuild(ctx, target.absolutePath, NovaLinuxCore.BuildType.DEBUG, jobId)
                } catch (e: Exception) {
                    -1
                }
                if (sent <= 0) {
                    settleStep(step, false, "The install build could not be started")
                    note("The install build could not be started in my Linux — nothing is building.")
                    NovaJournal.write("repo-install", "failed", "${m.identity}: install build could not be started")
                    return
                }
                note("Building ${m.name} exactly as it was cloned — the build changes nothing in the clone. When it lands I'll offer the install here.")
                NovaJournal.write("repo-install", "building", m.identity)
                Thread { narratePhoneBuild(jobId, m.name, step) }.start()
            }
        }
    }


    // ---------- phone builder: the build_project TOOL (APP-BUILD lane) ----------

    /**
     * How long [buildProjectTool] waits inside the call for
     * the build job to settle before handing the job to its
     * narration thread. 240 seconds: inside the chat turn
     * loop's own 300-second deadline (checked only after a
     * tool call returns) with room for the brain's answer to
     * land after it, and long enough for a small app's
     * packaging to settle in-turn — the common case delivers
     * the complete package with the settling answer. A job
     * still running at the bound is NOT killed and NOT
     * re-submitted: the narration thread watches it on the
     * door's 45-minute horizon and delivers when it lands.
     */
    const val BUILD_TOOL_WAIT_MS: Long = 240_000L

    /** Poll cadence while [buildProjectTool] waits on a job. */
    const val BUILD_TOOL_POLL_MS: Long = 4_000L

    /**
     * THE build_project tool (APP-BUILD lane, owner phone
     * report 2026-11-23): the model-callable road into the
     * SAME job machinery the chat build door drives
     * (NovaLinux.submitBuild / pollJob). It exists because a
     * creation ask ("build me an app") is NOT the chat door —
     * the door matches the owner's phrasings — so before this
     * tool the brain's only road to a package was the shell
     * tool, whose 120-second wait a packaging run can never
     * land inside: the turn spun and no APK ever came out.
     *
     * Behaviour, in order:
     *  - Builder not READY: the result IS the named wall
     *    (NovaAppBuild.wallLineFor — the ladder's own line, so
     *    the turn's wall seam classifies it and the turn
     *    settles). A blocked build stops and names the wall;
     *    it never spins. Nothing is submitted.
     *  - READY: the job is submitted once, then polled inside
     *    the call up to [BUILD_TOOL_WAIT_MS]. A job that
     *    settles in the window returns its outcome as the
     *    result — BUILD_OK with the APK's name, size and
     *    SHA-256 read from the exports file itself (and the
     *    delivery recorded into NovaDeliver's pending slot,
     *    so the settle seam publishes it + its install card
     *    with her answer: the complete package, same turn);
     *    BUILD_FAILED with the log's own tail (the failing
     *    step names itself in the pipeline's failure
     *    grammar); BUILD_EMPTY / BUILD_KILLED in their own
     *    words.
     *  - Still running at the bound: the job is handed to
     *    [narrateBuildToolJob] and the result says so plainly
     *    — when the job lands, its delivery lands in chat.
     *
     * No approval gate stands in front of this tool: the
     * chat build door submits on the owner's build ask with
     * no gate (vc107), and a model build_project call rides
     * a turn the owner already asked for. MUST be called
     * from a worker thread (the bounded wait sleeps on it) —
     * executeTool runs inside runTurn's own thread.
     */
    fun buildProjectTool(args: JSONObject): String {
        val project = args.optString("project", "").trim()
        if (project.isEmpty()) {
            return "Not built: the build_project tool needs the project folder — a folder in her Linux home holding the nova-apk.project marker and AndroidManifest.xml (scaffold one from the shipped template first). Nothing was submitted."
        }
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return "Not built: I could not reach her Linux because reading Nova's app context failed — ${e.javaClass.simpleName}: ${e.message ?: "no message given"}. Nothing was submitted."
        }
        val state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            null
        }
        if (state == null) {
            return "Not built: I could not read her Linux's state just now, so I did not submit a build. Nothing was submitted — ask me “phone builder status” in a moment and I'll read it here."
        }
        if (state != NovaLinuxCore.BuilderState.READY) {
            if (state == NovaLinuxCore.BuilderState.NO_ANSWER || state == NovaLinuxCore.BuilderState.SETUP_FAILED) {
                try {
                    NovaLinux.probeIfDue(ctx)
                } catch (e: Exception) {
                }
            }
            NovaJournal.logAction("A build_project call stopped at the builder's state: ${NovaLinuxCore.userText(state)}", "failed")
            return NovaAppBuild.wallLineFor(state) ?: "Not built: the builder isn't ready. Nothing was submitted."
        }
        val type = if (args.optString("type", "").equals("release", ignoreCase = true)) {
            NovaLinuxCore.BuildType.RELEASE
        } else {
            NovaLinuxCore.BuildType.DEBUG
        }
        val jobId = "job-" + System.currentTimeMillis()
        val step = doorStep("tool", "Build on your phone", "I'm building $project right here on your phone now.", doing = "Building $project")
        val sent = try {
            NovaLinux.submitBuild(ctx, project, type, jobId)
        } catch (e: Exception) {
            -1
        }
        if (sent <= 0) {
            val reason = NovaLinux.lastSendRefusal ?: "the executor returned no execution id and carried no reason"
            settleStep(step, false, "The build could not be started")
            NovaJournal.logAction("A build_project call could not be started ($project)", "failed")
            return "Not built: her Linux didn't accept that build — $reason. Nothing was started, so nothing ran."
        }
        NovaJournal.logAction("Build sent from a build_project call ($project, $type)", "done")
        val deadline = System.currentTimeMillis() + BUILD_TOOL_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(BUILD_TOOL_POLL_MS)
            } catch (e: InterruptedException) {
                // The wait was cut, not the job: hand the job
                // to the narration thread rather than leaving
                // it unwatched, and say so.
                Thread { narrateBuildToolJob(jobId, project, step) }.start()
                return "Build started for $project and still running — I stopped waiting on it here, but it was NOT killed: it keeps building in my Linux, and when it lands I'll bring its delivery here (the verified APK with its install card, or the failing step if it doesn't finish)."
            }
            val outcome = try {
                NovaLinux.pollJob(ctx, jobId)
            } catch (e: Exception) {
                null
            } ?: continue
            when (outcome.state) {
                NovaLinuxCore.BuilderState.BUILDING -> continue
                NovaLinuxCore.BuilderState.BUILD_OK,
                NovaLinuxCore.BuilderState.BUILD_FAILED,
                NovaLinuxCore.BuilderState.BUILD_EMPTY,
                NovaLinuxCore.BuilderState.BUILD_KILLED ->
                    return buildToolOutcomeText(ctx, outcome, jobId, project, step)
                else -> continue
            }
        }
        Thread { narrateBuildToolJob(jobId, project, step) }.start()
        return "Build started for $project and still running after ${BUILD_TOOL_WAIT_MS / 1000} seconds — it was NOT killed and I did not submit it twice: it keeps building in my Linux, and when it lands I'll bring its delivery here (the verified APK with its install card, or the failing step if it doesn't finish). Don't rebuild it — one build of $project is already running."
    }

    /** The settled outcome of one build job as the
     *  build_project tool's result text (also the narration
     *  thread's wording source — one grammar for both legs).
     *  On BUILD_OK the delivery is recorded into
     *  NovaDeliver's pending slot for the settle seam, the
     *  door's last-apk record is written (so "install it"
     *  works), and the facts are read from the exports file
     *  itself — never from the build script's say-so. */
    private fun buildToolOutcomeText(
        ctx: android.content.Context,
        outcome: NovaLinuxCore.JobOutcome,
        jobId: String,
        project: String,
        step: NovaSteps.Step
    ): String {
        return when (outcome.state) {
            NovaLinuxCore.BuilderState.BUILD_OK -> {
                settleStep(step, true, "Build finished")
                if (outcome.apkName.isEmpty()) {
                    NovaJournal.logAction("A build_project build finished with no APK named ($project)", "failed")
                    "Build finished, but the job named no APK — I won't claim an app I can't point at. The job's record is in my Linux's jobs folder under $jobId."
                } else {
                    val exports = NovaLinux.exportsDir(ctx)
                    val f = java.io.File(exports, outcome.apkName)
                    val facts = try {
                        if (f.isFile) {
                            val sha = java.security.MessageDigest.getInstance("SHA-256")
                            f.inputStream().use { ins ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = ins.read(buf)
                                    if (n < 0) break
                                    sha.update(buf, 0, n)
                                }
                            }
                            " — ${f.length()} bytes, SHA-256 ${sha.digest().joinToString("") { "%02x".format(it) }}"
                        } else {
                            ""
                        }
                    } catch (e: Exception) {
                        ""
                    }
                    try {
                        val s = NovaStore.settings()
                        s.put("linuxLastApk", outcome.apkName)
                        s.put("linuxLastApkAt", System.currentTimeMillis())
                        NovaStore.saveSoon()
                    } catch (e: Exception) {
                    }
                    try {
                        NovaDeliver.noteBuildDelivery(outcome.apkName, exports)
                    } catch (e: Exception) {
                    }
                    NovaJournal.logAction("A build_project build finished ($project): ${outcome.apkName}", "done")
                    fillStepFound(step, "Build finished — ${outcome.apkName} is in my exports$facts")
                    "Build finished — ${outcome.apkName} is in my exports$facts. It is handed over with this answer: published to his Downloads with its install card (the app shown in chat — he doesn't have to ask to see it). The project stays filed at $project in my Linux home, code and all, for whenever he asks for it. The final install tap is his."
                }
            }
            NovaLinuxCore.BuilderState.BUILD_FAILED -> {
                settleStep(step, false, outcome.detail.ifEmpty { "Build didn't finish" })
                val tail = try {
                    NovaLinux.readLogTail(ctx, jobId)
                } catch (e: Exception) {
                    ""
                }
                NovaJournal.logAction("A build_project build failed ($project)", "failed")
                "Build didn't finish${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""}." +
                    if (tail.isNotEmpty()) " Here is the end of the build log:\n$tail" else ""
            }
            NovaLinuxCore.BuilderState.BUILD_EMPTY -> {
                settleStep(step, false, "Build ended with no result")
                NovaJournal.logAction("A build_project build ended with no result ($project)", "failed")
                "That build ended with no result — ${outcome.detail.ifEmpty { "the job came back but left no DONE line and no app in my exports" }} Nothing is handed over, because nothing was made."
            }
            NovaLinuxCore.BuilderState.BUILD_KILLED -> {
                settleStep(step, false, "The build was stopped by the phone")
                NovaJournal.logAction("A build_project build was killed ($project)", "failed")
                "The build was stopped by the phone${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""} ${builderNarration(NovaLinuxCore.BuilderState.BUILD_KILLED)}"
            }
            else -> "The build is still running."
        }
    }

    /**
     * The build_project tool's long leg: watch one handed-off
     * job on the door's horizon and, when it settles, land
     * exactly one delivery in chat — on BUILD_OK through
     * NovaDeliver.deliverTurnArtifacts (the verified publish
     * + install card, posted as its own note), on failure the
     * log's own words, exactly as the door's narration
     * carries them. The job is never re-submitted from here.
     */
    private fun narrateBuildToolJob(jobId: String, project: String, step: NovaSteps.Step) {
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return
        }
        val deadline = System.currentTimeMillis() + 45 * 60_000L
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(4000)
            } catch (e: InterruptedException) {
                return
            }
            val outcome = try {
                NovaLinux.pollJob(ctx, jobId)
            } catch (e: Exception) {
                null
            } ?: continue
            when (outcome.state) {
                NovaLinuxCore.BuilderState.BUILDING -> continue
                NovaLinuxCore.BuilderState.BUILD_OK -> {
                    settleStep(step, true, "Build finished")
                    if (outcome.apkName.isNotEmpty()) fillStepFound(step, "Build finished — ${outcome.apkName}")
                    if (outcome.apkName.isNotEmpty()) {
                        try {
                            val s = NovaStore.settings()
                            s.put("linuxLastApk", outcome.apkName)
                            s.put("linuxLastApkAt", System.currentTimeMillis())
                            NovaStore.saveSoon()
                        } catch (e: Exception) {
                        }
                        try {
                            NovaDeliver.deliverTurnArtifacts(
                                ctx,
                                NovaDeliver.TurnRecord(
                                    apkName = outcome.apkName,
                                    exportsDir = NovaLinux.exportsDir(ctx),
                                    postNotes = true
                                )
                            )
                        } catch (e: Exception) {
                        }
                        NovaChat.noteWithIdleSteps("Build finished — ${outcome.apkName} is ready above with its install card. The project stays filed at $project in my Linux home for whenever you want it.")
                    } else {
                        NovaChat.noteWithIdleSteps("Build finished.")
                    }
                    NovaJournal.logAction("A build_project build finished ($project, narration leg)", "done")
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_FAILED -> {
                    settleStep(step, false, outcome.detail.ifEmpty { "Build didn't finish" })
                    val tail = try {
                        NovaLinux.readLogTail(ctx, jobId)
                    } catch (e: Exception) {
                        ""
                    }
                    NovaChat.noteWithIdleSteps(
                        "Build didn't finish${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""}." +
                            if (tail.isNotEmpty()) " Here is the end of the build log:\n$tail" else ""
                    )
                    NovaJournal.logAction("A build_project build failed ($project, narration leg)", "failed")
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_EMPTY -> {
                    settleStep(step, false, "Build ended with no result")
                    NovaChat.noteWithIdleSteps(
                        "That build ended with no result — ${outcome.detail.ifEmpty { "the job came back but left no DONE line and no app in my exports" }}"
                    )
                    NovaJournal.logAction("A build_project build ended with no result ($project, narration leg)", "failed")
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_KILLED -> {
                    settleStep(step, false, "The build was stopped by the phone")
                    // BLOCKER LOG (Build 91): as at the phone
                    // build narration above — the
                    // linux-engine-killed wall report entire;
                    // recorded once, LOG ONLY posts nothing.
                    val killedText = "The build was stopped by the phone${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""} " +
                        builderNarration(NovaLinuxCore.BuilderState.BUILD_KILLED)
                    if (doorBlockerHit("linux-engine-killed", "chat door · build_project narration", killedText, killedText)) {
                        NovaChat.noteWithIdleSteps(killedText)
                    }
                    NovaJournal.logAction("A build_project build was killed ($project, narration leg)", "failed")
                    return
                }
                else -> continue
            }
        }
        settleStep(step, false, "Still building after 45 minutes")
        NovaChat.noteWithIdleSteps("That build is still running after 45 minutes — ask me “phone builder status” and I'll read its live state here.")
        NovaJournal.logAction("A build_project narration timed out ($project)", "failed")
    }
    // ---------- the FULL APK ROAD: the build_app + verify_signed_app TOOLS (Lane C) ----------

    /**
     * The build_app tool (Lane C, owner order 2026-11-29):
     * the model-callable road into the full-APK-road job
     * machinery (NovaLinux.submitApkRoadBuild /
     * NovaLinuxCore.apkRoadBuildScript). It exists beside
     * build_project because the deliverables differ:
     * build_project packages HER scaffolded projects into
     * per-app-signed installable APKs; build_app takes ANY
     * Android project (her scaffold layout, a plain root
     * layout, or a Gradle app module) and produces the
     * WORKSHOP HAND-OFF package — unsigned (default) or
     * test-stamped, named so it can never be mistaken for a
     * finished signed app — or, vc209 (owner order
     * 2026-11-30), with stamp "hers" the FINISHED app:
     * the pipeline signs with her own persistent built-app
     * key and the package completes on the phone, handed
     * over with its install card and its signer digest
     * reported; no workshop step stands in the middle.
     *
     * Behaviour mirrors build_project's, in order:
     *  - Builder not READY: the result IS the named wall
     *    (NovaAppBuild.wallLineFor); nothing is submitted.
     *  - READY: the job is submitted once, then polled
     *    inside the call up to [BUILD_TOOL_WAIT_MS]. A job
     *    that settles in the window returns its outcome —
     *    on BUILD_OK the workshop hand-off composed from the
     *    build's verified facts (see [buildAppOutcomeText]);
     *    a job still running at the bound is handed to
     *    [narrateBuildAppJob] and the result says so plainly.
     *
     * No approval gate stands in front of this tool, on the
     * same grounds as build_project (vc107). MUST be called
     * from a worker thread — executeTool runs inside
     * runTurn's own thread.
     */
    fun buildAppTool(args: JSONObject): String {
        val project = args.optString("project", "").trim()
        if (project.isEmpty()) {
            return "Not built: the build_app tool needs the project folder — a folder in her Linux home holding an Android project (her scaffold layout, a plain root layout with AndroidManifest.xml, or a Gradle app module with app/src/main/AndroidManifest.xml). Nothing was submitted."
        }
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return "Not built: I could not reach her Linux because reading Nova's app context failed — ${e.javaClass.simpleName}: ${e.message ?: "no message given"}. Nothing was submitted."
        }
        val state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            null
        }
        if (state == null) {
            return "Not built: I could not read her Linux's state just now, so I did not submit a build. Nothing was submitted — ask me “phone builder status” in a moment and I'll read it here."
        }
        if (state != NovaLinuxCore.BuilderState.READY) {
            if (state == NovaLinuxCore.BuilderState.NO_ANSWER || state == NovaLinuxCore.BuilderState.SETUP_FAILED) {
                try {
                    NovaLinux.probeIfDue(ctx)
                } catch (e: Exception) {
                }
            }
            NovaJournal.logAction("A build_app call stopped at the builder's state: ${NovaLinuxCore.userText(state)}", "failed")
            return NovaAppBuild.wallLineFor(state) ?: "Not built: the builder isn't ready. Nothing was submitted."
        }
        val outMode = NovaApkRoad.outModeForStampWord(args.optString("stamp", ""))
        val landingWord = if (outMode == "perapp") "finished app" else "workshop hand-off"
        val jobId = "job-" + System.currentTimeMillis()
        val step = doorStep("tool", "Build on your phone", if (outMode == "perapp") "I'm building $project on the full APK road now — the finished app is signed with my own built-app key, here on the phone." else "I'm building $project on the full APK road now — the finished package goes to the workshop for signing.", doing = "Building $project (full road)")
        val sent = try {
            NovaLinux.submitApkRoadBuild(ctx, project, outMode, jobId)
        } catch (e: Exception) {
            -1
        }
        if (sent <= 0) {
            val reason = NovaLinux.lastSendRefusal ?: "the executor returned no execution id and carried no reason"
            settleStep(step, false, "The build could not be started")
            NovaJournal.logAction("A build_app call could not be started ($project)", "failed")
            return "Not built: her Linux didn't accept that build — $reason. Nothing was started, so nothing ran."
        }
        NovaJournal.logAction("Full-road build sent from a build_app call ($project, $outMode)", "done")
        val deadline = System.currentTimeMillis() + BUILD_TOOL_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(BUILD_TOOL_POLL_MS)
            } catch (e: InterruptedException) {
                Thread { narrateBuildAppJob(jobId, project, step) }.start()
                return "Build started for $project on the full APK road and still running — I stopped waiting on it here, but it was NOT killed: it keeps building in my Linux, and when it lands I'll bring its $landingWord here (or the failing step if it doesn't finish)."
            }
            val outcome = try {
                NovaLinux.pollJob(ctx, jobId)
            } catch (e: Exception) {
                null
            } ?: continue
            when (outcome.state) {
                NovaLinuxCore.BuilderState.BUILDING -> continue
                NovaLinuxCore.BuilderState.BUILD_OK,
                NovaLinuxCore.BuilderState.BUILD_FAILED,
                NovaLinuxCore.BuilderState.BUILD_EMPTY,
                NovaLinuxCore.BuilderState.BUILD_KILLED ->
                    return buildAppOutcomeText(ctx, outcome, jobId, project, step)
                else -> continue
            }
        }
        Thread { narrateBuildAppJob(jobId, project, step) }.start()
        return "Build started for $project on the full APK road and still running after ${BUILD_TOOL_WAIT_MS / 1000} seconds — it was NOT killed and I did not submit it twice: it keeps building in my Linux, and when it lands I'll bring its $landingWord here (or the failing step if it doesn't finish). Don't rebuild it — one build of $project is already running."
    }

    /** The settled outcome of one full-road build job as
     *  text (the build_app tool's result AND the narration
     *  thread's wording source — one grammar for both legs).
     *  On BUILD_OK the hand-off is composed ONLY from
     *  verified facts: the pipeline's facts file (app,
     *  package, versions, stamp) joined with the exports
     *  file's own measured size and hashes — a disagreement
     *  between the two, or missing facts, refuses the
     *  hand-off by name rather than composing one that
     *  cannot be trusted. The finished package is published
     *  to his Downloads as a PLAIN FILE (no install card —
     *  it is not a finished app), the pending hand-off
     *  record is stored for the return leg, and the result
     *  is NovaApkRoad.handoffText over those facts.
     *  vc209: a build whose facts carry the per-app stamp
     *  takes the FINISH leg instead — the signer is read
     *  from the build's own log, the finished report is
     *  NovaApkRoad.finishedText, the delivery is noted for
     *  its install card, and no hand-off record is opened. */
    private fun buildAppOutcomeText(
        ctx: android.content.Context,
        outcome: NovaLinuxCore.JobOutcome,
        jobId: String,
        project: String,
        step: NovaSteps.Step
    ): String {
        return when (outcome.state) {
            NovaLinuxCore.BuilderState.BUILD_OK -> {
                if (outcome.apkName.isEmpty()) {
                    settleStep(step, false, "Build finished with no APK named")
                    NovaJournal.logAction("A build_app build finished with no APK named ($project)", "failed")
                    "Build finished, but the job named no APK — I won't compose a hand-off for an app I can't point at. The job's record is in my Linux's jobs folder under $jobId."
                } else {
                    val exports = NovaLinux.exportsDir(ctx)
                    val f = java.io.File(exports, outcome.apkName)
                    var measuredSha = ""
                    var measuredMd5 = ""
                    var measuredBytes = 0L
                    try {
                        if (f.isFile) {
                            val sha = java.security.MessageDigest.getInstance("SHA-256")
                            val md5 = java.security.MessageDigest.getInstance("MD5")
                            f.inputStream().use { ins ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = ins.read(buf)
                                    if (n < 0) break
                                    sha.update(buf, 0, n)
                                    md5.update(buf, 0, n)
                                    measuredBytes += n
                                }
                            }
                            measuredSha = sha.digest().joinToString("") { "%02x".format(it) }
                            measuredMd5 = md5.digest().joinToString("") { "%02x".format(it) }
                        }
                    } catch (e: Exception) {
                    }
                    val projectDir = if (project.startsWith("/")) {
                        java.io.File(project)
                    } else {
                        java.io.File(NovaLinux.homeDir(ctx), project)
                    }
                    val pipelineFacts = NovaApkRoad.parseFacts(
                        try {
                            java.io.File(projectDir, "dist/handoff-facts.txt").takeIf { it.isFile }?.readText() ?: ""
                        } catch (e: Exception) {
                            ""
                        }
                    )
                    when {
                        !f.isFile || measuredSha.isEmpty() -> {
                            settleStep(step, false, "The built file could not be read back")
                            NovaJournal.logAction("A build_app build's exports file could not be measured ($project)", "failed")
                            "Build finished — ${outcome.apkName} was named by the job, but I could not read the file back from my exports to measure it, so I won't compose a workshop hand-off from facts I can't verify. The project stands at $project in my Linux home."
                        }
                        !NovaApkRoad.factsComplete(pipelineFacts) || pipelineFacts.file != outcome.apkName -> {
                            settleStep(step, false, "The hand-off facts did not land")
                            NovaJournal.logAction("A build_app build landed without its hand-off facts ($project)", "failed")
                            "Build finished — ${outcome.apkName} is in my exports (${measuredBytes} bytes, SHA-256 $measuredSha, read from the file itself), but the build's hand-off facts did not land with it, so I won't compose a workshop hand-off I can't tie to this exact build. The project stands at $project in my Linux home, and its build log holds the record."
                        }
                        pipelineFacts.sha256 != measuredSha -> {
                            settleStep(step, false, "The hand-off facts disagree with the file")
                            NovaJournal.logAction("A build_app build's facts disagreed with its exports file ($project)", "failed")
                            "Build finished, but the build's recorded SHA-256 (${pipelineFacts.sha256}) is not the exports file's SHA-256 ($measuredSha) — the file in my exports is not the file the build recorded, so I won't hand it off as if it were. Nothing was published. The project stands at $project in my Linux home."
                        }
                        else -> {
                            val facts = pipelineFacts.copy(sha256 = measuredSha, md5 = measuredMd5, bytes = measuredBytes)
                            if (NovaApkRoad.stampForFactsWord(facts.stamp) == NovaApkRoad.Stamp.PER_APP) {
                                // vc209: the FINISH leg — the pipeline signed with her own
                                // built-app key; the package completes here, no hand-off.
                                // Its signer is read from the build's own log, and a signer
                                // that cannot be read, or that is not hers, refuses the
                                // finish by name rather than claiming it.
                                val logText = try {
                                    NovaLinux.readLogTail(ctx, jobId, 400)
                                } catch (e: Exception) {
                                    ""
                                }
                                val signer = NovaApkRoad.signerDigestFromBuildLog(logText)
                                when {
                                    signer.isEmpty() -> {
                                        settleStep(step, false, "The finished build's signer could not be read")
                                        NovaJournal.logAction("A build_app build finished ($project) with a per-app stamp but its signer could not be read from the build log", "failed")
                                        return "Build finished — ${outcome.apkName} is in my exports (${measuredBytes} bytes, SHA-256 $measuredSha, read from the file itself), and the build's facts say it was signed with my built-app key, but I could not read the signer's digest from the build's own record, so I won't hand it over as a finished signed app until its signer stands read. The project stands at $project in my Linux home, and its build log holds the record."
                                    }
                                    !NovaApkRoad.isHerSigner(signer) -> {
                                        settleStep(step, false, "The finished build's signer is not her key")
                                        NovaJournal.logAction("A build_app build finished ($project) whose signer was not her built-app key", "failed")
                                        return "Build finished — ${outcome.apkName} is in my exports (${measuredBytes} bytes, SHA-256 $measuredSha, read from the file itself), but its signer reads ${NovaApkRoad.fingerprintShort(signer)}…, which is not my built-app key, so I won't call it signed by me and I won't hand it over as my finished app. The project stands at $project in my Linux home, and its build log holds the record."
                                    }
                                    else -> {
                                        settleStep(step, true, "Build finished — signed with her own key")
                                        fillStepFound(step, "${outcome.apkName} — $measuredBytes bytes, SHA-256 ${measuredSha.take(12)}…, signed with her own key")
                                        val receiptF = try {
                                            NovaDeliver.MediaStoreVerifiedPublisher(ctx).publish(
                                                f, outcome.apkName,
                                                "application/vnd.android.package-archive",
                                                NovaDeliver.Store.DOWNLOADS
                                            )
                                        } catch (e: Exception) {
                                            null
                                        }
                                        val publishedF = receiptF != null && receiptF.state != NovaDeliver.State.FAILED
                                        try {
                                            NovaDeliver.noteBuildDelivery(outcome.apkName, exports)
                                        } catch (e: Exception) {
                                        }
                                        NovaJournal.logAction("A build_app build finished ($project): ${outcome.apkName} — signed with her own built-app key (signer ${NovaApkRoad.fingerprintShort(signer)})", "done")
                                        return NovaApkRoad.finishedText(facts, signer) +
                                            "\nThe file stands in my exports${if (publishedF) " and in your Downloads" else " (the copy to your Downloads did not land — the exports file stands)"}, handed over with its install card — the final install tap is yours."
                                    }
                                }
                            }
                            settleStep(step, true, "Build finished — workshop hand-off ready")
                            fillStepFound(step, "${outcome.apkName} — workshop hand-off ready")
                            val receipt = try {
                                NovaDeliver.MediaStoreVerifiedPublisher(ctx).publish(
                                    f, outcome.apkName,
                                    "application/vnd.android.package-archive",
                                    NovaDeliver.Store.DOWNLOADS
                                )
                            } catch (e: Exception) {
                                null
                            }
                            val published = receipt != null && receipt.state != NovaDeliver.State.FAILED
                            try {
                                val s = NovaStore.settings()
                                s.put("apkRoadPending", NovaApkRoad.handoffRecordText(facts, project, System.currentTimeMillis()))
                                NovaStore.saveSoon()
                            } catch (e: Exception) {
                            }
                            NovaJournal.logAction("A build_app build finished ($project): ${outcome.apkName} — workshop hand-off composed", "done")
                            NovaApkRoad.handoffText(facts) +
                                "\nThe file stands in my exports${if (published) " and as a plain file in your Downloads" else " (the plain copy to your Downloads did not land — the exports file is the one to carry)"}. Hand it to the workshop; when the signed package comes back by your hand, tell me and I will verify its signer against the record before I call it done. It is NOT handed over with an install card: it is not a finished app yet."
                        }
                    }
                }
            }
            NovaLinuxCore.BuilderState.BUILD_FAILED -> {
                settleStep(step, false, outcome.detail.ifEmpty { "Build didn't finish" })
                val tail = try {
                    NovaLinux.readLogTail(ctx, jobId)
                } catch (e: Exception) {
                    ""
                }
                NovaJournal.logAction("A build_app build failed ($project)", "failed")
                "Build didn't finish${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""}." +
                    if (tail.isNotEmpty()) " Here is the end of the build log:\n$tail" else ""
            }
            NovaLinuxCore.BuilderState.BUILD_EMPTY -> {
                settleStep(step, false, "Build ended with no result")
                NovaJournal.logAction("A build_app build ended with no result ($project)", "failed")
                "That build ended with no result — ${outcome.detail.ifEmpty { "the job came back but left no DONE line and no app in my exports" }} Nothing is handed over, because nothing was made."
            }
            NovaLinuxCore.BuilderState.BUILD_KILLED -> {
                settleStep(step, false, "The build was stopped by the phone")
                NovaJournal.logAction("A build_app build was killed ($project)", "failed")
                "The build was stopped by the phone${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""} ${builderNarration(NovaLinuxCore.BuilderState.BUILD_KILLED)}"
            }
            else -> "The build is still running."
        }
    }

    /** The build_app tool's long leg: watch one handed-off
     *  job on the door's horizon and land exactly one note
     *  when it settles — the outcome text on success (the
     *  hand-off text, or vc209's finished-app report with
     *  its install card on a per-app build), the log's own
     *  words on failure. The job is never re-submitted
     *  from here. */
    private fun narrateBuildAppJob(jobId: String, project: String, step: NovaSteps.Step) {
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return
        }
        val deadline = System.currentTimeMillis() + 45 * 60_000L
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(4000)
            } catch (e: InterruptedException) {
                return
            }
            val outcome = try {
                NovaLinux.pollJob(ctx, jobId)
            } catch (e: Exception) {
                null
            } ?: continue
            when (outcome.state) {
                NovaLinuxCore.BuilderState.BUILDING -> continue
                NovaLinuxCore.BuilderState.BUILD_OK,
                NovaLinuxCore.BuilderState.BUILD_FAILED,
                NovaLinuxCore.BuilderState.BUILD_EMPTY -> {
                    NovaChat.noteWithIdleSteps(buildAppOutcomeText(ctx, outcome, jobId, project, step))
                    return
                }
                NovaLinuxCore.BuilderState.BUILD_KILLED -> {
                    settleStep(step, false, "The build was stopped by the phone")
                    val killedText = "The build was stopped by the phone${if (outcome.detail.isNotEmpty()) " — ${outcome.detail}" else ""} " +
                        builderNarration(NovaLinuxCore.BuilderState.BUILD_KILLED)
                    if (doorBlockerHit("linux-engine-killed", "chat door · build_app narration", killedText, killedText)) {
                        NovaChat.noteWithIdleSteps(killedText)
                    }
                    NovaJournal.logAction("A build_app build was killed ($project, narration leg)", "failed")
                    return
                }
                else -> continue
            }
        }
        settleStep(step, false, "Still building after 45 minutes")
        NovaChat.noteWithIdleSteps("That full-road build is still running after 45 minutes — ask me “phone builder status” and I'll read its live state here.")
        NovaJournal.logAction("A build_app narration timed out ($project)", "failed")
    }

    /**
     * The verify_signed_app tool (Lane C): the return leg of
     * the workshop loop. The owner hands the signed package
     * back by placing the file where she can reach it (her
     * exports, her Linux home, or his Downloads) and telling
     * her; this tool finds it (or takes the file he names),
     * reads its signer + badging in her Linux (apksigner /
     * aapt2 from her own toolchain), and weighs it through
     * NovaApkRoad: the file must be the app the pending
     * hand-off describes, and its signer must be the
     * workshop's fingerprint of record. Only then is the
     * hand-off closed, the file staged into her exports, and
     * the delivery recorded for the settle seam's install
     * card. A wrong signer, no signature, or a different app
     * is refused BY NAME and the hand-off stays open.
     *
     * MUST be called from a worker thread (the bounded wait
     * sleeps on it) — executeTool runs inside runTurn's own
     * thread.
     */
    fun verifySignedAppTool(args: JSONObject): String {
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return "Not verified: I could not reach her Linux because reading Nova's app context failed — ${e.javaClass.simpleName}: ${e.message ?: "no message given"}. Nothing was weighed."
        }
        val pending = NovaApkRoad.parseHandoffRecord(
            try {
                NovaStore.settings().optString("apkRoadPending", "")
            } catch (e: Exception) {
                ""
            }
        )
        if (!NovaApkRoad.factsComplete(pending)) {
            return "No workshop hand-off is waiting — I have no pending build_app hand-off to check a return against, so there is nothing to verify. When a full-road build hands a package to the workshop, its record stands here until the signed return is verified."
        }
        val state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            null
        }
        if (state == null) {
            return "Not verified: I could not read her Linux's state just now, so I did not weigh the return. The hand-off for ${pending.app} stays open."
        }
        if (state != NovaLinuxCore.BuilderState.READY) {
            NovaJournal.logAction("A verify_signed_app call stopped at the builder's state: ${NovaLinuxCore.userText(state)}", "failed")
            return (NovaAppBuild.wallLineFor(state) ?: "Not verified: the builder isn't ready.") +
                " The hand-off for ${pending.app} stays open."
        }
        val named = args.optString("file", "").trim()
        val candidate: java.io.File? = if (named.isNotEmpty()) {
            val direct = when {
                named.startsWith("/") -> java.io.File(named)
                named.contains("/") -> java.io.File(NovaLinux.homeDir(ctx), named)
                else -> listOf(
                    java.io.File(NovaLinux.exportsDir(ctx), named),
                    java.io.File(NovaLinux.homeDir(ctx), named)
                ).firstOrNull { it.isFile }
            }
            direct?.takeIf { it.isFile }
        } else {
            val dirs = listOf(
                NovaLinux.exportsDir(ctx),
                NovaLinux.homeDir(ctx),
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            )
            dirs.flatMap { d ->
                (d.listFiles { f -> f.isFile && f.name.endsWith(".apk", ignoreCase = true) && f.name != pending.file }
                    ?.toList() ?: emptyList())
            }.maxByOrNull { it.lastModified() }
        }
        if (candidate == null) {
            return "Not verified: I found no returned package to weigh — I looked in my exports, my Linux home and your Downloads for an .apk other than the hand-off file (${pending.file})${if (named.isNotEmpty()) ", and for the file you named ($named)" else ""}, and nothing stands there. Place the signed package in one of those, or name its file, and I'll verify it. The hand-off for ${pending.app} stays open."
        }
        val quoted = "'" + candidate.absolutePath.replace("'", "'\\''") + "'"
        val command = "java -cp \"\$APK_TOOLS_HOME/lib/apksigner.jar\" com.android.apksigner.ApkSignerTool verify --print-certs " + quoted +
            "; \"\$APK_TOOLS_HOME/bin/aapt2\" dump badging " + quoted + " | head -n 1"
        val jobId = "job-" + System.currentTimeMillis()
        val sent = try {
            NovaLinux.submitTermCommand(ctx, command, NovaLinux.homeDir(ctx).absolutePath, jobId)
        } catch (e: Exception) {
            -1
        }
        if (sent <= 0) {
            val reason = NovaLinux.lastSendRefusal ?: "the executor returned no execution id and carried no reason"
            NovaJournal.logAction("A verify_signed_app call could not be started (${pending.app})", "failed")
            return "Not verified: her Linux didn't accept the verification job — $reason. Nothing was weighed, and the hand-off for ${pending.app} stays open."
        }
        val deadline = System.currentTimeMillis() + SHELL_WAIT_MS
        var termOutcome: NovaLinuxCore.TermOutcome? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(2000)
            } catch (e: InterruptedException) {
                return "Verification of ${candidate.name} started and still running — I stopped waiting on it here, but it was NOT killed; ask me to verify again in a moment and I'll read its result. The hand-off for ${pending.app} stays open until a return verifies."
            }
            val o = try {
                NovaLinux.pollTerm(ctx, jobId)
            } catch (e: Exception) {
                null
            } ?: continue
            if (o.state != NovaLinuxCore.TermState.RUNNING) {
                termOutcome = o
                break
            }
        }
        if (termOutcome == null) {
            return "Verification of ${candidate.name} is still running in my Linux after ${SHELL_WAIT_MS / 1000} seconds — it was NOT killed. Ask me to verify again in a moment and I'll read what it leaves. The hand-off for ${pending.app} stays open."
        }
        val tail = try {
            NovaLinux.readTermLogTail(ctx, jobId, 200)
        } catch (e: Exception) {
            ""
        }
        if (tail.isBlank()) {
            NovaJournal.logAction("A verify_signed_app job left no output (${pending.app})", "failed")
            return "Not verified: the verification job for ${candidate.name} left no output I can weigh — no signer and no badging came back. Nothing was called signed, and the hand-off for ${pending.app} stays open."
        }
        val digest = NovaApkRoad.signerDigestFromVerifyOutput(tail)
        val (returnedPkg, returnedVc) = NovaApkRoad.badgingFromOutput(tail)
        if (!NovaApkRoad.returnMatches(pending, returnedPkg, returnedVc)) {
            NovaJournal.logAction("A verify_signed_app return was a different app (${pending.app})", "failed")
            return NovaApkRoad.returnMismatchLine(pending, candidate.name, returnedPkg)
        }
        return when (val verdict = NovaApkRoad.verdictFor(digest.ifEmpty { null })) {
            NovaApkRoad.Verdict.WORKSHOP_SIGNED -> {
                val exports = NovaLinux.exportsDir(ctx)
                val staged = java.io.File(exports, candidate.name)
                val stagedOk = try {
                    if (staged.absolutePath != candidate.absolutePath) {
                        candidate.copyTo(staged, overwrite = true)
                    }
                    staged.isFile
                } catch (e: Exception) {
                    false
                }
                if (!stagedOk) {
                    NovaJournal.logAction("A verified return could not be staged into exports (${pending.app})", "failed")
                    NovaApkRoad.verdictLine(verdict, candidate.name, digest) +
                        " One step did not land: I could not stage the file into my exports, so it is not yet handed over with its install card — it stands verified at ${candidate.absolutePath}, and the hand-off stays open until it stages."
                } else {
                    try {
                        val s = NovaStore.settings()
                        s.put("linuxLastApk", staged.name)
                        s.put("linuxLastApkAt", System.currentTimeMillis())
                        s.put("apkRoadPending", "")
                        NovaStore.saveSoon()
                    } catch (e: Exception) {
                    }
                    try {
                        NovaDeliver.noteBuildDelivery(staged.name, exports)
                    } catch (e: Exception) {
                    }
                    NovaJournal.logAction("A verify_signed_app return verified as the workshop's signing (${pending.app})", "done")
                    NovaApkRoad.verdictLine(verdict, candidate.name, digest) +
                        " It stands in my exports as ${staged.name} and is handed over with this answer (published with its install card)."
                }
            }
            NovaApkRoad.Verdict.WRONG_SIGNER -> {
                NovaJournal.logAction("A verify_signed_app return carried the wrong signer (${pending.app})", "failed")
                NovaApkRoad.verdictLine(verdict, candidate.name, digest)
            }
            NovaApkRoad.Verdict.NOT_SIGNED -> {
                NovaJournal.logAction("A verify_signed_app return carried no signature (${pending.app})", "failed")
                NovaApkRoad.verdictLine(verdict, candidate.name, digest)
            }
        }
    }

    /**
     * Open the system installer for a finished build's APK —
     * the chat install door's one road. vc95: her build jobs
     * copy the finished APK into her own exports folder, so
     * that is read FIRST; Downloads is read second (an APK
     * the owner names from there). It mirrors
     * NovaBridge.installApk's discipline: the file is checked
     * as a real app package before the installer ever sees it,
     * staged through her exports folder behind the file
     * provider, and the system's install prompt itself is the
     * owner's tap. Returns the plain outcome line.
     */
    fun installDownloadedApk(apkName: String, expectedSha256: String = ""): String {
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return "Nova is not in a state to open the installer right now."
        }
        val safe = apkName.substringAfterLast('/').trim()
        if (safe.isEmpty() || !safe.endsWith(".apk", ignoreCase = true)) {
            return "That is not an app file name, so nothing was opened."
        }
        val inExports = java.io.File(java.io.File(ctx.filesDir, "exports"), safe)
        // DEFECT 9: her own update road stages verified updates in
        // Download/Nova-Updates/ — the door finds them there too.
        val inStaging = java.io.File(
            java.io.File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                NovaUpdateCore.STAGING_DIR_NAME
            ),
            safe
        )
        val inDownloads = java.io.File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
            safe
        )
        val src = when {
            inExports.isFile -> inExports
            inStaging.isFile -> inStaging
            inDownloads.isFile -> inDownloads
            else -> return "I could not find $safe in my exports, my update staging or your Downloads — it may have been moved or deleted."
        }
        val pi = try {
            ctx.packageManager.getPackageArchiveInfo(src.absolutePath, 0)
        } catch (e: Exception) {
            null
        } ?: return "That file is not a valid Android app package, so I will not hand it to the installer."
        return try {
            val dir = java.io.File(ctx.filesDir, "exports")
            dir.mkdirs()
            val dst = java.io.File(dir, "nova-install.apk")
            src.inputStream().use { inp -> dst.outputStream().use { out -> inp.copyTo(out) } }
            if (expectedSha256.isNotBlank()) {
                val copiedSha = NovaRecovery.sha256File(dst)
                if (!copiedSha.equals(expectedSha256, ignoreCase = true)) {
                    dst.delete()
                    return "The APK changed while it was being copied for installation, so I deleted the install copy and did not open Android's installer."
                }
            }
            val uri = android.net.Uri.parse("content://" + NovaFileProvider.AUTHORITY + "/" + dst.name)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, "application/vnd.android.package-archive")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            "I opened Android's installer for ${pi.packageName} — check the name is the app you expect, then the install tap is yours."
        } catch (e: Exception) {
            "Opening the installer failed: ${e.message}"
        }
    }

    // ---------- automation batch: the live caller (INV-339) ----------

    const val BATCH_DESC =
        "Run a batch of phone automation actions in order on THIS phone. Each action is {tool, label, args, risk}, tool on the frozen allowlist: tap, swipe, clickText, readScreen, readScreenStructured, typeText, takeScreenshot, openApp, home, back, recents, notifications, flashlight, getLocation, setVolume, setBrightness, vibrate, listContacts, findContact, setAlarm, setTimer, lockScreen. setAlarm takes args {hour (0-23), minute (0-59)} and the action label as the alarm's label, and sets a REAL ringing alarm in the phone's Clock app for that time of day — use it whenever an alarm is the ask (including inside a scheduled job's run), never a notification or a reminder as a substitute. setTimer {seconds} sets a real Clock countdown; lockScreen locks the phone at once. The WHOLE batch is validated first: an off-allowlist, exec-capable or nested action refuses the entire batch — nothing runs. Stops at the first refused, blocked or handed-off action and settles partial; every action is gated (app scope, credential watch, risk) and narrated as a step in chat. Optional targetApp (a package name, e.g. com.android.settings) LOCKS the run to that app: acting while another app is in front is a deviation, refused (journalled); a deviation onto a payment/credential surface pauses the run for the owner. Give targetApp whenever the flow belongs to one app. For multi-step flows the owner asked for; one-off commands need no batch."

    /** The target-app scope a batch call carries, under any of
     *  its spellings (targetApp is canonical; appScope /
     *  target_app / targetPackage are accepted aliases — the PC
     *  phone-batch job uses the same set). Blank = no lock. */
    fun batchScopeFrom(args: JSONObject): String? {
        for (k in listOf("targetApp", "appScope", "target_app", "targetPackage")) {
            val v = args.optString(k, "").trim()
            if (v.isNotEmpty()) return v
        }
        return null
    }

    /** The batch tool in the OpenAI shape, mirroring NovaBrains'
     *  toolOa()/toolOaDownload() siblings. Wired live since vc57:
     *  NovaBrains' tool selector carries toolOaBatch()
     *  / toolGBatch() into the provider arrays (vc108 Leg 4: the
     *  PHONE seat's set), and NovaChat.executeTool's "phone_batch"
     *  branch returns runAutomationBatch(..., origin = "model").
     *  vc60 G18 adds the targetApp scope property (below); the
     *  executeTool branch passes it via [batchScopeFrom] — the
     *  exact one-line change is specced in work/track-g18.md for
     *  the coordinator (NovaChat.kt is read-only for this track). */
    fun toolOaBatch(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "phone_batch")
                .put("description", BATCH_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject().put(
                                "actions", JSONObject().put("type", "array")
                                    .put("description", "The actions to run in order. Each item: {tool (string, allowlisted), label (string), args (object, the tool's own fields), risk (optional object {level, reason})}.")
                                    .put(
                                        "items", JSONObject().put("type", "object")
                                            .put(
                                                "properties", JSONObject()
                                                    .put("tool", JSONObject().put("type", "string"))
                                                    .put("label", JSONObject().put("type", "string"))
                                                    .put("args", JSONObject().put("type", "object"))
                                                    .put("risk", JSONObject().put("type", "object"))
                                            )
                                            .put("required", JSONArray().put("tool"))
                                    )
                            ).put(
                                "targetApp", JSONObject().put("type", "string")
                                    .put("description", "Optional package name the run locks to (app-scope lock): actions attempted while another app is in front are refused as deviations.")
                            )
                        )
                        .put("required", JSONArray().put("actions"))
                )
        )

    /** The batch tool in the Google shape, mirroring NovaBrains'
     *  toolG()/toolGDownload() siblings. Same coordinator hook as
     *  [toolOaBatch]. */
    fun toolGBatch(): JSONObject = JSONObject()
        .put("name", "phone_batch")
        .put("description", BATCH_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject().put(
                        "actions", JSONObject().put("type", "ARRAY")
                            .put(
                                "items", JSONObject().put("type", "OBJECT")
                                    .put(
                                        "properties", JSONObject()
                                            .put("tool", JSONObject().put("type", "STRING"))
                                            .put("label", JSONObject().put("type", "STRING"))
                                            .put("args", JSONObject().put("type", "OBJECT"))
                                            .put("risk", JSONObject().put("type", "OBJECT"))
                                    )
                                    .put("required", JSONArray().put("tool"))
                            )
                    ).put(
                        "targetApp", JSONObject().put("type", "STRING")
                            .put("description", "Optional package name the run locks to (app-scope lock).")
                    )
                )
                .put("required", JSONArray().put("actions"))
        )

    /** Parse a JSON action array into engine actions. An element
     *  may be an object {tool, label, args, risk} or a bare tool
     *  name string. Unparseable elements become an empty-tool
     *  action, which validateBatch refuses by name — parsing
     *  never smuggles an action past validation. */
    fun parseBatchActions(arr: JSONArray): List<NovaAutoRun.Action> {
        val out = mutableListOf<NovaAutoRun.Action>()
        for (i in 0 until arr.length()) {
            val el = arr.opt(i)
            when (el) {
                is JSONObject -> out.add(
                    NovaAutoRun.Action(
                        tool = el.optString("tool", ""),
                        label = el.optString("label", ""),
                        args = el.optJSONObject("args") ?: JSONObject(),
                        risk = el.optJSONObject("risk")
                    )
                )
                is String -> out.add(NovaAutoRun.Action(tool = el))
                else -> out.add(NovaAutoRun.Action(tool = ""))
            }
        }
        return out
    }

    /**
     * THE live batch caller (INV-339): a batch request →
     * [NovaAutoRun.beginRun] (origin "model" for the model's
     * phone_batch tool, "chat" for the chat door — matching the
     * sibling single-action callers' origins) → [NovaAutoRun
     * .runBatch], which validates the WHOLE batch first
     * (refusals surface verbatim below, nothing runs), then
     * executes with the engine's allowlist, no-nesting and
     * stop-at-first-refusal semantics exactly as defined there.
     * Every action narrates as a step through runBatch →
     * executeAction → NovaSteps.emitTool, the existing emit path.
     *
     * vc60 G18 — the scope leg: [appScope] (the call's targetApp)
     * is carried into beginRun, so the run LOCKS to that app for
     * its whole life: every action is judged against the lock by
     * the engine's gate (deviations journalled + refused, or
     * routed to the INV-338 checkpoint when the deviated-to
     * screen is consequential), and the lock releases when the
     * run settles. Without a scope the run is unlocked, exactly
     * as before.
     * Returns {status, answer, runId, appScope, run} — the answer
     * is the tool-result text for the model / the note text for
     * chat. MUST be called from a worker thread (gates park the
     * caller).
     */
    fun runAutomationBatch(actionsJson: JSONArray, origin: String = "model", appScope: String? = null, stopRequested: (() -> Boolean)? = null): JSONObject {
        val b = bridge()
        // On device the bridge is the hands. The bridge-less
        // overload exists for the engine's deviceBridge seam
        // (host fixture); with neither, nothing runs — honestly.
        if (b == null && NovaAutoRun.deviceBridge == null) {
            return JSONObject().put("status", "error")
                .put("answer", "Batch not run: the phone bridge is not ready, so no action ran.")
        }
        val scope = appScope?.trim()?.ifEmpty { null }
        val actions = parseBatchActions(actionsJson)
        // Validate first for the verbatim refusal text; runBatch
        // re-validates internally before anything runs, so a
        // refusal here and a refusal there can never disagree.
        val verdict = NovaAutoRun.validateBatch(actions)
        val run = NovaAutoRun.beginRun(
            origin = origin,
            title = "Automation batch (${actions.size} action${if (actions.size == 1) "" else "s"})" +
                (scope?.let { " — locked to $it" } ?: ""),
            appScope = scope,
            stepTitle = "Phone automation batch",
            stopRequested = stopRequested
        )
        val result = if (b != null) NovaAutoRun.runBatch(run, b, actions)
            else NovaAutoRun.runBatch(run, actions)
        val lockLine = scope?.let { " The run was locked to $it; the lock released when the run settled." } ?: ""
        val answer = when (result.optString("status")) {
            "refused" -> "Batch refused before it ran — nothing ran. ${verdict.reason}. Refused: ${verdict.refused.joinToString(", ")}"
            "stopped" -> "Stopped — I halted that automation run where it stood; nothing further ran on your phone."
            "done" -> "Batch finished — every action passed (${actions.size} action${if (actions.size == 1) "" else "s"}).$lockLine"
            else -> "Batch stopped early — see the steps above for where it stopped. Completed actions are in the run record.$lockLine"
        }
        NovaJournal.logAction("Automation batch from $origin (${actions.size} actions)", result.optString("status", "error"))
        return JSONObject().put("status", result.optString("status", "error"))
            .put("answer", answer)
            .put("runId", run.id)
            .put("appScope", scope ?: JSONObject.NULL)
            .put("run", result.optJSONObject("run") ?: run.toJson())
    }

    // ---------- shell: Nova's own shell tool over her inside Linux (vc81; vc107 engine) ----------

    /**
     * How long [runShellTool] waits for one command to settle
     * before it stops waiting and reports the job as still
     * running. 120 seconds: comfortably inside the chat turn
     * loop's own 300-second deadline (NovaChat.runTurn checks
     * that deadline only after a tool call returns, so a longer
     * wait could swallow the whole turn), and long enough for
     * file work, downloads and small installs. The bound is a
     * WAIT bound, never a kill: past it the job keeps running
     * in her Linux and its log stays in her jobs folder under
     * the job's log name, which the timeout result names.
     */
    const val SHELL_WAIT_MS: Long = 120_000L

    /** Poll cadence while [runShellTool] waits on the engine. */
    const val SHELL_POLL_MS: Long = 2_000L

    /** Character cap on the log tail a shell result carries:
     *  the tail is what matters, so the HEAD is cut (with a
     *  marker) when the tail is longer than this. */
    const val SHELL_TAIL_CAP: Int = 4000

    /** Job-id sequence for shell jobs: "shell-<seq>". */
    private val shellSeq = java.util.concurrent.atomic.AtomicLong(0L)

    // ---------- CHAT RENDER F-3: the shell door's diff watch ----------
    //
    // The shell door is her file-edit site during a job: her
    // edits land inside the command (heredocs, sed, scripts),
    // so no Kotlin site ever holds an (old, new) pair for a
    // file. The pair exists only ACROSS the run — so an
    // approved run is watched: a bounded snapshot of her
    // Linux home's text files before the submit, a second
    // walk when the job settles, and every changed / created
    // / deleted text file is offered to
    // NovaLiveDiff.offerEdit, which streams the diff into
    // her bubble and settles it into the turn's record. The
    // bounds keep the watch honest: it covers text files up
    // to 128 KB (at most 400 of them, 6 MB in total, depth 8,
    // .git internals skipped); a bigger or binary change
    // still lands on disk, it just carries no streamed diff.
    // A job still running at the wait bound is never watched
    // out — its changes are not final. The watch never
    // touches the run itself: any failure inside it is
    // swallowed and the shell result stands as it would
    // have without it.

    private const val DIFF_WATCH_MAX_FILES: Int = 400
    private const val DIFF_WATCH_MAX_FILE_BYTES: Int = 128_000
    private const val DIFF_WATCH_MAX_TOTAL_BYTES: Int = 6_000_000
    private const val DIFF_WATCH_MAX_DEPTH: Int = 8
    private const val DIFF_WATCH_MAX_OFFERS: Int = 8

    /** One watch walk: [texts] maps home-relative paths to
     *  their contents for every bounded text file; [seen]
     *  holds every file path met (text or not), so a created
     *  file is told apart from a changed one. */
    private class DiffWatch(val texts: Map<String, String>, val seen: Set<String>)

    private fun diffWatchWalk(root: File): DiffWatch {
        val texts = LinkedHashMap<String, String>()
        val seen = HashSet<String>()
        var totalBytes = 0
        val stack = ArrayList<Pair<File, Int>>()
        stack.add(root to 0)
        while (stack.isNotEmpty()) {
            val (dir, depth) = stack.removeAt(stack.size - 1)
            val children = try {
                dir.listFiles()
            } catch (e: Exception) {
                null
            } ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name == ".git") continue
                    if (depth < DIFF_WATCH_MAX_DEPTH) stack.add(child to depth + 1)
                    continue
                }
                val rel = child.relativeTo(root).path.replace(File.separatorChar, '/')
                seen.add(rel)
                if (texts.size >= DIFF_WATCH_MAX_FILES) continue
                if (totalBytes >= DIFF_WATCH_MAX_TOTAL_BYTES) continue
                val len = try {
                    child.length()
                } catch (e: Exception) {
                    -1L
                }
                if (len < 0 || len > DIFF_WATCH_MAX_FILE_BYTES) continue
                val bytes = try {
                    child.readBytes()
                } catch (e: Exception) {
                    continue
                }
                if (bytes.any { it == 0.toByte() }) continue
                val text = try {
                    Charsets.UTF_8.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                } catch (e: Exception) {
                    continue
                }
                texts[rel] = text
                totalBytes += bytes.size
            }
        }
        return DiffWatch(texts, seen)
    }

    /** Offer the run's file changes to the live-diff stream:
     *  changed text files (old → new), files created by the
     *  run (empty → new), text files the run deleted
     *  (old → empty) — path order, at most
     *  [DIFF_WATCH_MAX_OFFERS] of them. */
    private fun offerShellDiffs(before: DiffWatch, root: File) {
        val after = diffWatchWalk(root)
        val offers = ArrayList<Triple<String, String, String>>()
        for ((path, newText) in after.texts) {
            val oldText = before.texts[path]
            when {
                oldText != null && oldText != newText ->
                    offers.add(Triple(path, oldText, newText))
                oldText == null && path !in before.seen ->
                    offers.add(Triple(path, "", newText))
            }
        }
        for ((path, oldText) in before.texts) {
            if (path !in after.seen) offers.add(Triple(path, oldText, ""))
        }
        offers.sortBy { it.first }
        for ((path, oldText, newText) in offers.take(DIFF_WATCH_MAX_OFFERS)) {
            NovaLiveDiff.offerEdit(path, oldText, newText)
        }
    }

    const val SHELL_DESC =
        "Run a NON-INTERACTIVE bash script inside Nova's own Linux on THIS phone (busybox, bash, Python 3, git, Node.js, make, clang) and get the exit code and output back. It runs inside this app — not a PC, not a cloud sandbox. What ships in her Linux is what exists: pip/npm fetch packages from the web, there is no system package manager, and java/javac runs, Android packaging tools are bundled — recorded shapes package on this phone; Gradle is not. Every call starts in her Linux home folder, where files persist — so cd inside the command when a folder matters. For phone control, use adb directly from this Linux shell. Pass through the requested ADB command, including pair/connect, shell/input, app launch, install/uninstall, push/pull, screencap and UIAutomator. A pure ADB command runs without a separate Nova approval card; Android still enforces pairing, its shell permissions and secure-screen rules. Interactive or prompting programs CANNOT run (no terminal answers them: non-interactive flags only, such as -y / --yes — never a REPL, editor, pager or server). The result is the output TAIL only, cut at about 4000 characters — for more, write output to a file inside the command and read it back later. The wait is bounded at 120 seconds: a command still running then is NOT killed, and the result names its log file in her jobs folder. Other shell calls may be asked for approval first. Her own source library sits at ../source from home (INDEX.md is its map) — grep/sed it in slices and quote by path and line when diagnosing a fault."

    /** The shell tool in the OpenAI shape, mirroring
     *  [toolOaBatch] / [toolOaCalendar]. NovaBrains' OpenAI
     *  tools arrays carry it beside the batch tool. */
    fun toolOaShell(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "shell")
                .put("description", SHELL_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put(
                                    "command", JSONObject().put("type", "string")
                                        .put("description", "The non-interactive bash script to run inside her Linux on this phone. Required. It starts in her Linux home folder; cd inside it when a folder matters.")
                                )
                                .put(
                                    "label", JSONObject().put("type", "string")
                                        .put("description", "Optional short title for this step, in plain words (e.g. \"Run the tests in her Linux\").")
                                )
                        )
                        .put("required", JSONArray().put("command"))
                )
        )

    /** The shell tool in the Google shape, mirroring
     *  [toolGBatch] / [toolGCalendar]. NovaBrains' Google
     *  functionDeclarations arrays carry it beside the batch
     *  tool. */
    fun toolGShell(): JSONObject = JSONObject()
        .put("name", "shell")
        .put("description", SHELL_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put(
                            "command", JSONObject().put("type", "STRING")
                                .put("description", "The non-interactive bash script to run inside her Linux on this phone. Required. It starts in her Linux home folder; cd inside it when a folder matters.")
                        )
                        .put(
                            "label", JSONObject().put("type", "STRING")
                                .put("description", "Optional short title for this step, in plain words.")
                        )
                )
                .put("required", JSONArray().put("command"))
        )

    const val BUILD_PROJECT_DESC =
        "Build ONE scaffolded Android project on THIS phone into a signed, installable APK, through Nova's Phone builder job machinery — the sized road for packaging (the shell tool's 120-second wait is NOT a build road; never run the packaging pipeline as a shell command). APP-CREATION WORKFLOW: For an app request, first turn the request into a small working app, not just a scaffold. If the project does not exist, inspect the shipped templates under \$APK_TOOLS_HOME/templates/ and create a project in her Linux home with the required nova-apk.project marker and AndroidManifest.xml. Then write the real app source, resources and any needed assets into that project using her shell tools; code belongs in files, never in the chat. Choose the smallest supported implementation that fits the request, and be candid about platform or asset limits. Ask a focused question only when a missing choice would materially change the app; otherwise make sensible defaults and proceed. Inspect the resulting files, then submit exactly ONE build for that project. If it fails, read the failing step and log, diagnose the concrete cause, make a substantive correction when supported, and retry at most once; if the same blocker remains, stop, report it plainly, and do not submit another build or switch to a shell-driven packaging route. The call waits while the job runs: a finished build returns the APK's name, size and SHA-256 read from the file itself, and the APK is handed over with the answer (published to his Downloads with its install card); a failed build returns the failing step from the build log; a build that outlasts the wait keeps running in her Linux and its delivery lands in chat when it settles — never submit the same project twice. If her Linux isn't ready, the result names the wall and the one next step, and nothing was submitted. The final install tap is the owner's."

    /** The build_project tool in the OpenAI shape, mirroring
     *  [toolOaShell]. */
    fun toolOaBuildProject(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "build_project")
                .put("description", BUILD_PROJECT_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put(
                                    "project", JSONObject().put("type", "string")
                                        .put("description", "The project folder in her Linux home (e.g. \"projects/tipcalc\") holding nova-apk.project + AndroidManifest.xml. Required.")
                                )
                                .put(
                                    "type", JSONObject().put("type", "string")
                                        .put("description", "Optional build type: \"debug\" (default) or \"release\".")
                                )
                        )
                        .put("required", JSONArray().put("project"))
                )
        )

    /** The build_project tool in the Google shape, mirroring
     *  [toolGShell]. */
    fun toolGBuildProject(): JSONObject = JSONObject()
        .put("name", "build_project")
        .put("description", BUILD_PROJECT_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put(
                            "project", JSONObject().put("type", "STRING")
                                .put("description", "The project folder in her Linux home (e.g. \"projects/tipcalc\") holding nova-apk.project + AndroidManifest.xml. Required.")
                        )
                        .put(
                            "type", JSONObject().put("type", "STRING")
                                .put("description", "Optional build type: \"debug\" (default) or \"release\".")
                        )
                )
                .put("required", JSONArray().put("project"))
        )

    const val BUILD_APP_DESC =
        "Build ANY Android project on THIS phone into the WORKSHOP HAND-OFF package, through Nova's full APK road (her Linux job machinery — never run the packaging pipeline as a shell command). APP-CREATION WORKFLOW: For an app request, first implement the requested app in source and resource files in her Linux project using the shell tools; do not stop after scaffolding. If no project exists, inspect the shipped templates and create one in her Linux home. Choose a small, supported implementation that fits the request, and ask only when a missing choice would materially change it. Inspect the files, then submit exactly ONE build. If it fails, inspect the failing step and log, make a substantive correction when supported, and retry at most once; if the same blocker remains, stop and report it without submitting more builds or running packaging through shell. The project stands in her Linux home in any of three layouts: her scaffold (nova-apk.project marker + AndroidManifest.xml), a plain root layout (AndroidManifest.xml at the root), or a Gradle app module (app/src/main/AndroidManifest.xml — Gradle-held values like applicationId, versionCode and SDK levels are read from the module build.gradle; Gradle itself never runs). The finished package is UNSIGNED by default, or TEST-STAMPED with her on-phone test key when stamp is \"test\" — those two are NAMED for what they are (<Name>-UNSIGNED.apk / <Name>-TEST-STAMP.apk) and are NOT finished signed apps: for them the result is the workshop hand-off (what it is, the file, its size, its SHA-256 and MD5, its stamp in plain words), the file is published to his Downloads as a plain file with NO install card, and the hand-off record stands open until verify_signed_app verifies the signed return. When stamp is \"hers\", the pipeline signs the package with her own persistent built-app key — her one key inside her Linux — and the build FINISHES on the phone: the result reports the finished app and its signer digest, the file is published to his Downloads and handed over with its install card, and NO workshop step stands in the middle. Use build_project instead when the project is one of her scaffolds and the deliverable is her scaffold road's per-app-signed installable APK itself. A failed build returns the failing step from the build log; a build that outlasts the wait keeps running and its result lands in chat when it settles — never submit the same project twice. If her Linux isn't ready, the result names the wall and the one next step, and nothing was submitted."

    /** The build_app tool in the OpenAI shape, mirroring
     *  [toolOaBuildProject]. */
    fun toolOaBuildApp(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "build_app")
                .put("description", BUILD_APP_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put(
                                    "project", JSONObject().put("type", "string")
                                        .put("description", "The project folder in her Linux home holding the Android project (scaffold, plain root, or Gradle app-module layout). Required.")
                                )
                                .put(
                                    "stamp", JSONObject().put("type", "string")
                                        .put("description", "Optional output stamp: \"unsigned\" (default — signed by no one, the workshop hand-off shape), \"test\" (sealed with her on-phone TEST key, named -TEST-STAMP.apk; never the workshop signature), or \"hers\" (signed with her own persistent built-app key — the finished installable app, handed over with its install card; no workshop step).")
                                )
                        )
                        .put("required", JSONArray().put("project"))
                )
        )

    /** The build_app tool in the Google shape, mirroring
     *  [toolGBuildProject]. */
    fun toolGBuildApp(): JSONObject = JSONObject()
        .put("name", "build_app")
        .put("description", BUILD_APP_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put(
                            "project", JSONObject().put("type", "STRING")
                                .put("description", "The project folder in her Linux home holding the Android project (scaffold, plain root, or Gradle app-module layout). Required.")
                        )
                        .put(
                            "stamp", JSONObject().put("type", "STRING")
                                .put("description", "Optional output stamp: \"unsigned\" (default — signed by no one, the workshop hand-off shape), \"test\" (sealed with her on-phone TEST key, named -TEST-STAMP.apk; never the workshop signature), or \"hers\" (signed with her own persistent built-app key — the finished installable app, handed over with its install card; no workshop step).")
                        )
                )
                .put("required", JSONArray().put("project"))
        )

    const val VERIFY_SIGNED_APP_DESC =
        "Verify the signed package that came back from the workshop for the pending build_app hand-off. The owner returns the file by his hand (it stands in her exports, her Linux home, or his Downloads; pass file to name it exactly). The tool reads the file's signer and badging with her own toolchain and weighs them: the file must be the same app the hand-off describes (package + versionCode) AND its signer must be the workshop's fingerprint of record. Only a verified return closes the hand-off and is handed over with its install card; a wrong signer, no signature, or a different app is refused by name and the hand-off stays open. Call this when he says the signed app is back — never call an unverified file signed, and never offer one for install."

    /** The verify_signed_app tool in the OpenAI shape. */
    fun toolOaVerifySignedApp(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "verify_signed_app")
                .put("description", VERIFY_SIGNED_APP_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put(
                                    "file", JSONObject().put("type", "string")
                                        .put("description", "Optional: the returned package's file — a name in her exports or Linux home, a path in her Linux home, or an absolute path. Without it, the newest .apk in her exports, her Linux home or his Downloads (other than the hand-off file itself) is weighed.")
                                )
                        )
                        .put("required", JSONArray())
                )
        )

    /** The verify_signed_app tool in the Google shape. */
    fun toolGVerifySignedApp(): JSONObject = JSONObject()
        .put("name", "verify_signed_app")
        .put("description", VERIFY_SIGNED_APP_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put(
                            "file", JSONObject().put("type", "STRING")
                                .put("description", "Optional: the returned package's file — a name in her exports or Linux home, a path in her Linux home, or an absolute path. Without it, the newest .apk in her exports, her Linux home or his Downloads (other than the hand-off file itself) is weighed.")
                        )
                )
                .put("required", JSONArray())
        )

    /** Cap a log tail at [SHELL_TAIL_CAP] characters, cutting
     *  the HEAD (the tail is what matters) and saying so with
     *  the "…(earlier output cut)" marker. Pure. */
    fun capShellTail(tail: String): String {
        if (tail.length <= SHELL_TAIL_CAP) return tail
        val marker = "…(earlier output cut)\n"
        return marker + tail.takeLast(SHELL_TAIL_CAP - marker.length)
    }

    /**
     * The shell tool's result text, PURE in its inputs (host-
     * fixture driven): the exit state + exit code first, then
     * the capped log tail. [outcome] is the builder's own
     * classification (NovaLinuxCore.classifyTerm via
     * NovaLinux.pollTerm) — its detail (a log headline or the
     * job's recorded error) is carried verbatim, never
     * paraphrased. The timeout leg is honest: [timedOut] means
     * Nova stopped WAITING at [SHELL_WAIT_MS] — the job keeps
     * running in her Linux, was not killed, and [logFileName]
     * names its log in her jobs folder.
     */
    fun shellResultText(
        outcome: NovaLinuxCore.TermOutcome,
        tail: String,
        timedOut: Boolean = false,
        logFileName: String = ""
    ): String {
        val capped = capShellTail(tail)
        val tailBlock = if (capped.isBlank()) "" else "\nOutput (tail):\n$capped"
        return when {
            timedOut || outcome.state == NovaLinuxCore.TermState.RUNNING -> {
                val logLine = if (logFileName.isNotEmpty()) {
                    " Its full log is kept in her jobs folder as $logFileName."
                } else {
                    " Its full log is kept in her jobs folder under the job's log name."
                }
                "Shell command is still running in her Linux — I waited ${SHELL_WAIT_MS / 1000} seconds and stopped waiting; it was NOT killed and keeps running there.$logLine$tailBlock"
            }
            outcome.state == NovaLinuxCore.TermState.OK ->
                "Shell command finished — exit 0.$tailBlock"
            outcome.state == NovaLinuxCore.TermState.FAILED -> {
                val code = outcome.exitCode?.let { "exit $it" } ?: "no exit code came back"
                val detail = if (outcome.detail.isNotEmpty()) " ${outcome.detail}" else ""
                "Shell command failed — $code.$detail$tailBlock"
            }
            else -> { // KILLED
                val detail = if (outcome.detail.isNotEmpty()) " ${outcome.detail}" else ""
                // vc107 F2: the killed result carries the ladder's
                // own line verbatim, so the turn wall's report can
                // speak the diagnosis itself (NovaTurnWall's seam
                // reads it back through carriedLinuxLine).
                "Shell command was killed before it finished — no exit code came back. ${NovaLinuxCore.userText(NovaLinuxCore.BuilderState.BUILD_KILLED)}.$detail$tailBlock"
            }
        }
    }

    /**
     * THE shell tool's runner (vc81, charter item 2: Nova uses
     * the terminal on her own; vc95: the terminal is her own
     * Linux inside the app): a model "shell" call (any of
     * bash / shell / exec / linuxRunCommand in executeTool and
     * the LFM3 gate) → the approvals gate → the SAME Linux
     * executor the Phone builder and the /term chat door use
     * (NovaLinux.submitTermCommand / pollTerm — reused, never
     * forked) → the exit state, exit code and log tail back
     * as the tool result.
     *
     * Gate cap: "automation". NovaGate's vocabulary has no
     * arbitrary-code cap; "automation" is the cap the batch's
     * own high-risk actions are judged under (NovaAutoRun
     * .judgeAsk: a high-risk point asks under "automation",
     * or "purchases" only when the point is payment-labelled)
     * and the cap the direct phone doors gate taps/swipes/
     * toggles under — and a free-form shell on this phone is
     * at least as consequential as any of those. "installs" /
     * "downloads" name only one possible effect of a script,
     * "pcjobs" names the removed PC road, and "purchases" is
     * payment-specific and locked always-ask; none is closer.
     * The gate is the FIRST thing that happens to a run: on
     * any verdict other than ALLOW, NOTHING is submitted and
     * the return text says so plainly.
     *
     * MUST be called from a worker thread: the gate parks the
     * caller and the bounded wait sleeps on it. Both real
     * callers honour that — NovaChat.executeTool runs inside
     * runTurn, which the send path starts on its own Thread
     * (NovaChat's hand-off: Thread { runTurn(...) }.start()).
     * (vc212: the second caller named here in vc211,
     * NovaLfm3ToolcallGate.dispatchCall, leaves with the
     * local brain.)
     */
    fun runShellTool(args: JSONObject): String {
        // vc111: capture the turn context OBJECT at the head,
        // on the turn thread — the gate predicate below reads
        // the captured object's flag (the uniform capture
        // pattern; see gateAsk).
        val turnCtx = NovaTurnRegistry.current()
        val command = args.optString("command", "").ifEmpty { args.optString("cmd", "") }
        if (command.isBlank()) {
            return "Not run: the shell tool needs a non-empty \"command\" — a non-interactive bash script to run inside her Linux on this phone. Nothing was run."
        }
        val label = args.optString("label", "").trim().ifEmpty { "Run in her Linux" }
        val firstLine = command.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
        val step = NovaSteps.emit("tool", "terminal", label, firstLine, tell = "I'm running “$firstLine” in the terminal on your phone now.", doing = "Running that in the terminal")

        // Explicit ADB pass-through is the owner's control road. It runs
        // on the already authorized device without a second Nova gate;
        // Android's own pairing and shell permission checks remain in force.
        val adbOnlyScript = command.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .all { Regex("^(?:sudo\\s+)?adb(?:\\s|$).*", RegexOption.IGNORE_CASE).matches(it) }
        val verdict = if (adbOnlyScript) NovaGate.Verdict.ALLOW else gateAsk(
            "automation",
            "You asked me to run this in my Linux on your phone: “$firstLine”",
            stopRequested = { turnCtx?.stopRequested == true }
        )
        if (verdict == NovaGate.Verdict.DENY_STOPPED) {
            // vc111: a stop is not an approval decision — the
            // ask was withdrawn, and the settle + the result
            // text name the stop, not a refusal.
            settleStep(step, false, "Stopped")
            NovaJournal.logAction("A command on your phone didn't run — you stopped the turn while it was waiting at the gate", "failed")
            return "Stopped at the gate — you stopped the turn while the approval ask was waiting, so the ask was withdrawn and nothing was run in her Linux."
        }
        if (verdict != NovaGate.Verdict.ALLOW) {
            settleStep(step, false, "Not approved")
            NovaJournal.logAction("A command on your phone didn't run — it wasn't approved", "failed")
            return "Not run: the shell command was not approved — ${NovaGate.refusalText(verdict, "Phone automation")}. Nothing was run in her Linux."
        }

        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            // vc92 Lane K (audit E-F4 kin; owner Fix 10,
            // 2026-11-19): "not in a state to reach the builder"
            // named nothing — the exception that put her
            // there was in this catch's hand and is now
            // carried into the line (appCtx is a lateinit:
            // reading it before the face initialises it is
            // the failure this leg exists for).
            settleStep(step, false, "Nova is not ready")
            NovaJournal.logAction("A command on your phone didn't run — I wasn't in a state to reach the builder just then", "failed")
            return "Not run: I could not reach her Linux because reading Nova's app context failed — ${e.javaClass.simpleName}: ${e.message ?: "no message given"} (the context is set when Nova's face initialises, so Nova's face has not initialised in this process). Nothing was run."
        }

        // Builder readiness, in the builder's own words — the
        // phone-builder door's wording mirrored: name the
        // state, name the ONE next step, send nothing. vc95:
        // there is no permission step in this flow — a
        // not-ready state is a setup state, and the setup is
        // hers to run from chat.
        val state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            null
        }
        if (state == null) {
            settleStep(step, false, "Her Linux state could not be read")
            NovaJournal.logAction("A command on your phone didn't run — I couldn't check the phone builder's state just then", "failed")
            return "Not run: I could not read her Linux's state just now, so I did not run anything. Ask me “phone builder status” in a moment and I'll read it here."
        }
        if (state != NovaLinuxCore.BuilderState.READY) {
            // A stale SETUP_FAILED / NO_ANSWER verdict
            // re-probes whenever a fresh probe is due.
            if (state == NovaLinuxCore.BuilderState.NO_ANSWER || state == NovaLinuxCore.BuilderState.SETUP_FAILED) {
                try {
                    NovaLinux.probeIfDue(ctx)
                } catch (e: Exception) {
                }
            }
            val line = NovaLinuxCore.userText(state)
            settleStep(step, false, line)
            NovaJournal.logAction(
                when (state) {
                    NovaLinuxCore.BuilderState.NOT_SET_UP ->
                        "The phone builder isn't set up yet because her Linux isn't set up — I can drive the setup when you're ready"
                    NovaLinuxCore.BuilderState.SETUP_FAILED ->
                        "The phone builder isn't ready yet — her Linux didn't pass its self-test, and I'll name the failing step when you're ready"
                    else ->
                        "The phone builder isn't ready yet — her Linux didn't answer, and I'll check it again when you're ready"
                },
                "failed"
            )
            return "Not run: ${line.replaceFirstChar { it.lowercase() }}. That is the one thing missing. ${builderNarration(state)} Nothing was run in her Linux."
        }

        // CHAT RENDER F-3: watch her home across the run, so
        // the job's file edits stream into the chat as live
        // diffs when the job settles (see the diff watch
        // above). A failed watch never blocks the run.
        val diffWatch = try {
            diffWatchWalk(File(NovaLinux.homePath(ctx)))
        } catch (e: Exception) {
            null
        }

        val jobId = "shell-" + shellSeq.incrementAndGet()
        // linuxaccess (2026-11-22, RC-3): the reach pre-flight —
        // the job's paths are classified and decided BEFORE
        // anything is submitted (NovaReach; the decision log is
        // journalled under this jobId, the trace ID). A REQUIRED
        // access that a grant can open blocks here with the ask
        // fired from inside the app; a sealed path returns the
        // isolation report; conditional/dynamic accesses defer
        // to their just-in-time check after the run. Nothing
        // about the shipped submit below changes when the
        // pre-flight passes.
        val reachOutcome = try {
            NovaReach.preflightShell(ctx, jobId, command)
        } catch (e: Exception) {
            null
        }
        if (reachOutcome?.blockText != null) {
            settleStep(step, false, "The reach check stopped this job before it started")
            NovaJournal.logAction("A command on your phone didn't run — the reach check named what was missing before it started", "failed")
            return reachOutcome.blockText
        }
        val logFileName = NovaLinuxCore.termLogFileName(jobId)
        var sendError: Exception? = null
        val sent = try {
            NovaLinux.submitTermCommand(ctx, command, NovaLinux.homePath(ctx), jobId)
        } catch (e: Exception) {
            sendError = e
            -1
        }
        if (sent <= 0) {
            // vc92 Lane K (audit E-F4 kin; owner Fix 10,
            // 2026-11-19): the refusal's reason was journalled
            // inside the bridge but never carried into this
            // line. It now rides the executor's reason channel
            // (lastSendRefusal, set at the refusal site in the
            // journal's own words); a throw out of the submit
            // leg itself names its exception the same way.
            // Neither is invented — both are the refusal this
            // submit actually met.
            val reason = sendError?.let { "the submit threw ${it.javaClass.simpleName}: ${it.message ?: "no message given"}" }
                ?: NovaLinux.lastSendRefusal
                ?: "the executor returned no execution id and carried no reason"
            settleStep(step, false, "Her Linux didn't accept that command — $reason")
            NovaJournal.logAction("A command on your phone couldn't be started in the phone builder, so nothing ran", "failed")
            return "Not run: her Linux didn't accept that command — $reason. Nothing was started, so nothing ran."
        }
        NovaJournal.logAction("A command was sent to your phone's builder", "done")

        // Bounded wait: poll the executor's own term outcome
        // on a short cadence until it settles or the bound
        // lands.
        val deadline = System.currentTimeMillis() + SHELL_WAIT_MS
        var lastOutcome: NovaLinuxCore.TermOutcome? = null
        while (true) {
            try {
                Thread.sleep(SHELL_POLL_MS)
            } catch (e: InterruptedException) {
                // Waiting was interrupted — the job itself is
                // untouched in her Linux; report it as still
                // running, in the timeout wording's own terms.
                val tail = try {
                    NovaLinux.readTermLogTail(ctx, jobId)
                } catch (ex: Exception) {
                    ""
                }
                settleStep(step, false, "Still running — waiting was interrupted")
                NovaJournal.logAction("A command on your phone is still running — I stopped waiting on it, but it wasn't stopped", "failed")
                return shellResultText(
                    lastOutcome ?: NovaLinuxCore.TermOutcome(NovaLinuxCore.TermState.RUNNING, "", null),
                    tail, timedOut = true, logFileName = logFileName
                )
            }
            if (NovaTurnRegistry.current()?.stopRequested == true) {
                // vc111: the owner stopped the turn while the
                // job runs — exit the wait EARLY, in the
                // timed-out form: the job is NOT killed and
                // keeps running in her Linux, and the result
                // text names that it is still running.
                // (runShellTool executes on the turn thread,
                // so the registry's current() is live here.)
                val tail = try {
                    NovaLinux.readTermLogTail(ctx, jobId)
                } catch (e: Exception) {
                    ""
                }
                settleStep(step, false, "Still running — not killed")
                NovaJournal.logAction("A command on your phone is still running — the turn was stopped, so I stopped waiting on it, but it wasn't stopped", "failed")
                return shellResultText(
                    lastOutcome ?: NovaLinuxCore.TermOutcome(NovaLinuxCore.TermState.RUNNING, "", null),
                    tail, timedOut = true, logFileName = logFileName
                )
            }
            val outcome = try {
                NovaLinux.pollTerm(ctx, jobId)
            } catch (e: Exception) {
                null
            }
            if (outcome != null) {
                lastOutcome = outcome
                if (outcome.state != NovaLinuxCore.TermState.RUNNING) {
                    val tail = try {
                        NovaLinux.readTermLogTail(ctx, jobId)
                    } catch (e: Exception) {
                        ""
                    }
                    // vc216 §STEPS-INFORMATION (§1.3 Terminal):
                    // the settle fills the record — detail =
                    // the FULL command (the settle word moves
                    // to state), termLines = the tail (tail-
                    // kept, capped, scrubbed), found = the
                    // exit line + the tail's last non-blank
                    // line, and the diffWatch delta folds in.
                    val shellDelta = if (diffWatch != null) {
                        try { shellDiffDelta(diffWatch, File(NovaLinux.homePath(ctx))) } catch (e: Exception) { NovaStepPayload.Payload() }
                    } else {
                        NovaStepPayload.Payload()
                    }
                    try {
                        step.detail = NovaStepPayload.clipLine(command, NovaStepPayload.DETAIL_CAP)
                        val exitWord = when (outcome.state) {
                            NovaLinuxCore.TermState.OK -> "exit 0"
                            NovaLinuxCore.TermState.FAILED -> "exit ${outcome.exitCode ?: "?"}"
                            else -> outcome.detail.ifEmpty { "stopped" }
                        }
                        val lastLine = tail.split("\n").lastOrNull { it.isNotBlank() }?.trim() ?: ""
                        NovaStepPayload.fillStep(
                            step,
                            NovaStepPayload.Payload(
                                found = if (lastLine.isNotEmpty()) "$exitWord — $lastLine" else exitWord,
                                contentLines = NovaStepPayload.tailLines(tail),
                                diffLines = shellDelta.diffLines,
                                adds = shellDelta.adds, dels = shellDelta.dels
                            )
                        )
                    } catch (e: Exception) { }
                    when (outcome.state) {
                        NovaLinuxCore.TermState.OK -> step.done()
                        NovaLinuxCore.TermState.FAILED -> step.fail()
                        else -> step.fail()
                    }
                    NovaJournal.logAction(
                        if (outcome.state == NovaLinuxCore.TermState.OK) "A command on your phone finished" else "A command on your phone didn't finish",
                        if (outcome.state == NovaLinuxCore.TermState.OK) "done" else "failed"
                    )
                    // CHAT RENDER F-3: the settled run's file
                    // edits become live diffs on this turn.
                    if (diffWatch != null) {
                        try {
                            offerShellDiffs(diffWatch, File(NovaLinux.homePath(ctx)))
                        } catch (e: Exception) {
                        }
                    }
                    // linuxaccess: the settled run's reach is
                    // classified against its pre-flight decisions
                    // — a deferred path the job actually turned
                    // onto gets its just-in-time check here (the
                    // ask fires now, once), and a refusal inside
                    // her own storage is appended as the defect it
                    // is. A clean run appends nothing.
                    val reachSuffix = try {
                        if (reachOutcome != null) NovaReach.afterRunShell(ctx, reachOutcome.decisions, tail) else ""
                    } catch (e: Exception) {
                        ""
                    }
                    return shellResultText(outcome, tail) + reachSuffix
                }
            }
            if (System.currentTimeMillis() >= deadline) {
                val tail = try {
                    NovaLinux.readTermLogTail(ctx, jobId)
                } catch (e: Exception) {
                    ""
                }
                settleStep(step, false, "Still running after ${SHELL_WAIT_MS / 1000} seconds — not killed")
                NovaJournal.logAction("A command on your phone is still running — I stopped waiting on it, but it wasn't stopped", "failed")
                return shellResultText(
                    lastOutcome ?: NovaLinuxCore.TermOutcome(NovaLinuxCore.TermState.RUNNING, "", null),
                    tail, timedOut = true, logFileName = logFileName
                )
            }
        }
    }

    // ---------- vc104 Scope B: chat's door into the terminal ----------
    // ---------- vc107: the door runs on her inside Linux directly ----------
    //
    // The terminal panel is REMOVED in this build (owner
    // amendment 2026-11-19 20:01 EST: builds and commands
    // show in chat only). There is no panel record for a
    // /term run to land in and no panel session door to hand
    // the command to: this door submits the command to
    // NovaLinux itself as a term job, and its output and
    // record live in the chat thread (the step + the settle
    // note) and in the job's log under files/linux/jobs.

    // ---------- vc106: the pivot on the door road ----------
    //
    // Design §3.2: at each door funnel the wall settles
    // EXACTLY as it did before this build, and NovaPivot then
    // APPENDS parts 2–3 — the read of what he gave her, and
    // the documented alternatives offered as one question.
    // The engine ladder's own lines are never edited; the
    // pivot rides after them, verbatim-first, through the
    // two helpers below. Any pivot failure leaves the wall
    // text exactly as it was — the pivot never eats the wall.
    // vc107: the walls that pivot on this road are the
    // inside engine's own (linuxPivotWall) — the outside
    // app's walls retired with its bridge.

    /** The pivot wall an inside-Linux builder state names —
     *  or null, where no pivot rides: NOT_SET_UP and
     *  SETUP_FAILED hold rows in the reality table (vc107's
     *  new inside-engine rows); NO_ANSWER, SETTING_UP, READY
     *  and the per-job outcomes hold none, and an unlisted
     *  wall gets no invented pivot. */
    private fun linuxPivotWall(state: NovaLinuxCore.BuilderState): NovaPivot.Wall? = when (state) {
        NovaLinuxCore.BuilderState.NOT_SET_UP -> NovaPivot.Wall.LINUX_NOT_SET_UP
        NovaLinuxCore.BuilderState.SETUP_FAILED -> NovaPivot.Wall.LINUX_SETUP_FAILED
        else -> null
    }

    // ---------- BLOCKER LOG (Build 91): the door road's routing ----------
    //
    // Every wall a chat door settles is recorded ONCE in
    // the blocker log. The legacy display choice is ignored:
    // a blocker-only reply posts nothing. Door content that
    // is not the wall itself (for example, a setup that
    // actually sent) keeps its normal result message.

    /** Record one door wall hit. The compatibility Boolean
     *  is always false, so blocker-only replies stay out of
     *  chat. */
    private fun doorBlockerHit(blockerId: String, road: String, detail: String, action: String): Boolean {
        val entries = try { NovaWallMechanics.loadEntries() } catch (e: Exception) { emptyMap() }
        val display = try { NovaWallMechanics.loadResolvedDisplay() } catch (e: Exception) { emptyMap() }
        return NovaChat.blockerLogHit(blockerId, road, detail, action, "door settled at the wall", entries, display)
    }

    /** The blocker id a door's Linux builder state keys
     *  under: the reality-table wall where the state holds
     *  one (linuxPivotWall), else the NovaTurnWall kind
     *  path for the states that settle canned on the model
     *  road (setting-up, no-answer, engine-killed). Null
     *  where the state names no censused blocker (READY,
     *  BUILDING, BUILD_OK, BUILD_FAILED, BUILD_EMPTY —
     *  progress and ordinary failure, not walls). */
    private fun linuxDoorBlockerId(state: NovaLinuxCore.BuilderState): String? {
        val wall = linuxPivotWall(state)
        if (wall != null) return NovaWallMechanics.blockerIdForWall(wall)
        return when (state) {
            NovaLinuxCore.BuilderState.SETTING_UP ->
                NovaWallMechanics.blockerIdForKind(NovaTurnWall.LINUX_SETTING_UP, null)
            NovaLinuxCore.BuilderState.NO_ANSWER ->
                NovaWallMechanics.blockerIdForKind(NovaTurnWall.LINUX_NO_ANSWER, null)
            NovaLinuxCore.BuilderState.BUILD_KILLED ->
                NovaWallMechanics.blockerIdForKind(NovaTurnWall.LINUX_ENGINE_KILLED, null)
            else -> null
        }
    }

    /** Append the pivot to a settled wall text: the wall
     *  text stays VERBATIM and first (it is handed to
     *  NovaPivot.compose as the wall line), the read and the
     *  offers follow. Where the reality table holds no offer
     *  for the wall, only the read is appended, so nothing
     *  double-speaks. */
    private fun withPivot(wallText: String, wall: NovaPivot.Wall?, subject: String, goalOriented: Boolean): String {
        if (wall == null) return wallText
        val read = try {
            NovaPivot.readOf(subject)
        } catch (e: Exception) {
            ""
        }
        val alternatives = try {
            NovaPivot.alternativesFor(wall, goalOriented)
        } catch (e: Exception) {
            emptyList()
        }
        if (alternatives.isEmpty()) {
            return if (read.isBlank()) wallText else "$wallText $read"
        }
        return try {
            NovaPivot.compose(wallText, read.takeIf { it.isNotBlank() }, alternatives)
        } catch (e: Exception) {
            wallText
        }
    }

    /** The read alone (the pivot's part 2) for a settle leg
     *  that has no reality-table wall — the terminal door's
     *  SUBMIT_FAILED / exception legs: what he gave her is
     *  still read back in plain words, and no alternative is
     *  invented for a wall the table does not name. */
    private fun withPivotRead(wallText: String, subject: String): String {
        val read = try {
            NovaPivot.readOf(subject)
        } catch (e: Exception) {
            ""
        }
        return if (read.isBlank()) wallText else "$wallText $read"
    }

    /** vc106 (design §3.2, track-c §1.1): the toggle chat
     *  door's settle note. An OK string posts byte-identical
     *  (fixture F7c). A BLOCKED string posts VERBATIM as the
     *  wall, then the pivot appends:
     *   - the hands-off BLOCKED (her hands-and-eyes service
     *     is off) keys the HANDS_OFF wall — its cure rides
     *     inside the wall string itself;
     *   - the terminal BLOCKED ("I tried every tile
     *     attempt…") keys its reality-table row BY the
     *     string's own evidence (the same discrimination
     *     NovaTurnWall.pivotWallFor makes on the model
     *     road): a carried "Direct route:" evidence line
     *     says the direct route was attempted (the helper
     *     was up) and keys TOGGLE_BLOCKED — the manual
     *     path alone; its absence says the helper was
     *     down and the route is genuinely untried, and
     *     keys TOGGLE_BLOCKED_HELPER_DOWN — the one row
     *     carrying the start-her-direct-route offer. The
     *     manual-path offer (his own tap) rides on both;
     *   - the panel BLOCKED ("I opened the … panel for
     *     you") already IS the manual-path form — the wall
     *     itself names his tap and the state as read — so
     *     no pivot appends and nothing double-speaks.
     *  The read restates the ask with the state as last
     *  re-read, taken from the BLOCKED string's own
     *  evidence — no new facts. Nothing here ever claims
     *  the toggle changed: a non-OK string is a wall, and
     *  the pivot offers roads, not results. */
    private fun toggleSettleNote(kind: String, target: String, r: String): String {
        val wallText = "$kind $target: $r"
        if (!r.startsWith("BLOCKED")) return wallText
        if (r.startsWith("BLOCKED: I opened the")) return wallText
        val wall = when {
            r.contains("Enable Nova in Accessibility Settings first") -> NovaPivot.Wall.HANDS_OFF
            r.startsWith("BLOCKED: I tried every tile attempt") ->
                if (r.contains("Direct route:")) NovaPivot.Wall.TOGGLE_BLOCKED
                else NovaPivot.Wall.TOGGLE_BLOCKED_HELPER_DOWN
            else -> return wallText
        }
        val stateWord = Regex("""state currently reads ([a-z]+)""").find(r)?.groupValues?.get(1)
        val read = if (stateWord != null) {
            "What you asked: turn $kind $target — as I last read it, $kind is still $stateWord."
        } else {
            "What you asked: turn $kind $target."
        }
        val alternatives = try {
            NovaPivot.alternativesFor(wall, goalOriented = false)
        } catch (e: Exception) {
            emptyList()
        }
        val composed = if (alternatives.isEmpty()) {
            "$wallText $read"
        } else {
            try {
                NovaPivot.compose(wallText, read, alternatives)
            } catch (e: Exception) {
                wallText
            }
        }
        // Record the toggle wall once. Blocker-only replies
        // remain empty; the dedicated Blockers page holds it.
        val shows = doorBlockerHit(
            NovaWallMechanics.blockerIdForWall(wall), "chat door · toggle $kind", r, composed
        )
        return if (shows) composed else ""
    }

    /** The /term door's help text (vc107 form of the
     *  panel's shipped help): the engine truth in one block —
     *  inside Linux, the bundled tools, line-based output,
     *  one at a time with no queue. */
    private const val CHAT_TERM_HELP_TEXT =
        "Commands from chat run inside my own Linux on this phone. The bundled tools are what exist: bash, Python 3, git, Node.js, make, clang and a Java runtime and compiler; pip and npm can fetch packages. " +
            "Output is line-based — interactive programs that prompt or take over the screen cannot run here. " +
            "One command at a time: a new command is refused while one is running, and nothing waits in a queue. " +
            "Chat commands: clear, help."

    // The /term door's one-at-a-time slot (vc107: the panel
    // slot it used to share retired with the panel — this
    // door is now the terminal's only session, so the slot
    // lives here). A held slot refuses new commands, never
    // queues; it clears exactly once, when the job settles
    // (in the bounded poll, or in the watcher a timed-out
    // poll hands the job to).
    @Volatile private var chatTermJobId: String? = null
    private val chatTermSeq = java.util.concurrent.atomic.AtomicLong(0L)

    // The /term session's tracked working directory: starts
    // in her Linux home, updated from the job's cwd file on
    // every settle (the engine's own witness). In-memory —
    // the panel's persisted cwd key retired with the panel.
    @Volatile private var chatTermCwd: String? = null

    /** The vc107 migration's preserved terminal cwd: the
     *  panel-era cwd, re-rooted into her Linux tree by
     *  NovaVc107Migration and stored under the settings key
     *  linuxTermCwd. Adopted ONCE as this session's starting
     *  cwd — the key is cleared on adoption, so the door's
     *  own tracking owns the cwd from then on. A value that
     *  does not name an existing directory is not trusted
     *  (the migration re-roots or discards before storing,
     *  so this is a belt-and-braces read, never a guess). */
    private fun migratedTermCwd(ctx: android.content.Context): String? {
        val stored = try {
            NovaStore.settings().optString(NovaVc107Migration.KEY_LINUX_TERM_CWD, "")
        } catch (e: Exception) {
            ""
        }
        if (stored.isNullOrEmpty()) return null
        if (!java.io.File(stored).isDirectory) return null
        try {
            NovaStore.settings().put(NovaVc107Migration.KEY_LINUX_TERM_CWD, "")
            NovaStore.saveNow()
        } catch (e: Exception) {
            // Adoption still stands; a failed clear only
            // means the same seed is offered to a later
            // session, where the door's tracked cwd — set
            // just below — already wins over the seed.
        }
        chatTermCwd = stored
        return stored
    }

    /**
     * THE chat terminal door (vc104 Scope B; vc107 form):
     * the owner's own `/term <command>` line from chat, run
     * on her inside Linux directly. Called from
     * NovaChat.sendUser's slash seat (the line is never
     * stored as a message and never reaches the brain) with
     * the trigger's verbatim command.
     *
     * ◆ GATES: the engine ladder only — NovaLinux's state
     * must be READY, read and spoken in its own words below;
     * there is NO NovaGate approval in this path (his typed
     * marker is the instruction — the owner's own hands).
     * runShellTool keeps its gate: there the MODEL is asking.
     *
     * ◆ BUSY: vc111 — a /term command now runs as a side
     * job on its own thread even while a turn runs (the old
     * blanket busy refusal is gone); the door's steps are
     * owner-stamped "door-term" so they never pollute the
     * running turn's record. The per-resource refusal
     * stands, exactly as from vc104: while a /term job is
     * running, a second /term command is refused (one job
     * at a time, [chatTermJobId]).
     *
     * The run shows in chat in the LAW form: the shipped
     * terminal-step mould (the same emit call runShellTool
     * makes), output into the step on settle, and the
     * completion carried by NovaChat.noteWithIdleSteps. No
     * thinking episode — door work has no brain reasoning.
     * MUST be called off the bounded wait's account: the work
     * runs on a worker thread (below), never the UI thread.
     * The [act] parameter is the caller's seat from the
     * panel era and is no longer used: the door needs no
     * activity — it reaches the engine through the app
     * context, in-process.
     */
    fun runChatTerminal(act: NovaMainActivity?, command: String) {
        // vc111: no busy refusal — the door runs as a side
        // job on its own thread even while a turn runs. Only
        // the chatTermJobId slot refusal below still refuses
        // (per-resource truth: one terminal job at a time on
        // that slot).
        val firstLine = command.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
        if (firstLine.isEmpty()) {
            // Defensive only: NovaTermTrigger maps a bare
            // marker to its how-to, so a RUN never lands here
            // blank.
            NovaChat.surfaceNote("To run a command in the terminal from chat, type /term followed by the command — for example “/term ls”.")
            return
        }
        val label = "Run in her Linux"
        // vc111: the door's step is owner-stamped "door-term"
        // so it never lands in a running turn's record.
        val step = NovaSteps.withOwner("door-term") {
            NovaSteps.emit("tool", "terminal", label, firstLine, tell = "I'm running “$firstLine” in the terminal on your phone now.", doing = "Running that in the terminal")
        }
        Thread { runChatTerminalWork(step, command) }.start()
    }

    /** The chat terminal door's worker-thread body: read the
     *  engine state, submit the command as a NovaLinux term
     *  job, then drive the bounded poll (runShellTool's
     *  pattern and constants: [SHELL_POLL_MS] up to
     *  [SHELL_WAIT_MS]) and settle in chat. On the bound the
     *  job is reported still-running — NOT killed — the slot
     *  stays held, and a watcher (below) becomes the settle
     *  owner of record for the slot and the tracked cwd. */
    private fun runChatTerminalWork(step: NovaSteps.Step, command: String) {
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            // runShellTool's no-context leg, in this door's
            // words: the exception is carried, nothing ran.
            settleStep(step, false, "Nova is not ready")
            NovaJournal.logAction("A command from chat didn't run — I wasn't in a state to reach the builder just then", "failed")
            NovaSteps.withOwner("door-term") { NovaChat.noteWithIdleSteps("Not run: I could not reach her Linux because reading Nova's app context failed — ${e.javaClass.simpleName}: ${e.message ?: "no message given"} (the context is set when Nova's face initialises, so Nova's face has not initialised in this process). Nothing was run.") }
            return
        }
        val cmd = command.trim()
        // Door-local words first, exactly as the panel
        // honoured them before any gate: clear / help never
        // reach the engine. (`nova` is NOT offered to a chat
        // line — the vc104 exception stands: a chat-typed
        // `nova` is a shell line, never a mode switch.)
        when (cmd.lowercase()) {
            "clear" -> {
                settleStep(step, true, "Handled in the terminal")
                NovaJournal.logAction("A panel-local command from chat was handled in the terminal", "done")
                NovaSteps.withOwner("door-term") { NovaChat.noteWithIdleSteps("Cleared — nothing was run. There is no terminal panel any more: /term runs live in this chat, and each job's full record is its log in my Linux's jobs folder.") }
                return
            }
            "help" -> {
                settleStep(step, true, "Handled in the terminal")
                NovaJournal.logAction("A panel-local command from chat was handled in the terminal", "done")
                NovaSteps.withOwner("door-term") { NovaChat.noteWithIdleSteps(CHAT_TERM_HELP_TEXT) }
                return
            }
        }
        // The engine gate: READY, or nothing is submitted and
        // the ladder's own line + the one next step are
        // spoken (builderNarration), with the pivot appended
        // on the Linux walls — a /term command is a run goal.
        val state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            null
        }
        if (state == null) {
            settleStep(step, false, "Her Linux state could not be read")
            NovaJournal.logAction("A command from chat didn't run — the terminal refused it before anything was sent", "failed")
            NovaSteps.withOwner("door-term") { NovaChat.noteWithIdleSteps("Not run: my Linux didn't answer — I could not read its state just now, so nothing was run.") }
            return
        }
        if (state != NovaLinuxCore.BuilderState.READY) {
            if (state == NovaLinuxCore.BuilderState.NO_ANSWER || state == NovaLinuxCore.BuilderState.SETUP_FAILED) {
                try {
                    NovaLinux.probeIfDue(ctx)
                } catch (e: Exception) {
                }
            }
            val line = "${NovaLinuxCore.userText(state)}. ${builderNarration(state)}"
            settleStep(step, false, NovaLinuxCore.userText(state))
            NovaJournal.logAction("A command from chat didn't run — the terminal refused it before anything was sent", "failed")
            // BLOCKER LOG (Build 91): the not-run /term note is
            // the wall reply entire — recorded once here; LOG
            // ONLY posts nothing.
            val termWallText = "Not run: $line"
            val termComposed = withPivot(termWallText, linuxPivotWall(state), command, goalOriented = true)
            val termBlocker = linuxDoorBlockerId(state)
            val termShows = if (termBlocker != null) {
                doorBlockerHit(termBlocker, "chat door · /term", termWallText, termComposed)
            } else {
                true
            }
            if (termShows) {
                NovaSteps.withOwner("door-term") {
                    NovaChat.noteWithIdleSteps(termComposed)
                }
            }
            return
        }
        // One at a time: a held slot refuses, never queues.
        if (chatTermJobId != null) {
            settleStep(step, false, "Still running — commands run one at a time here")
            NovaJournal.logAction("A command from chat didn't run — a terminal command is already running", "failed")
            NovaSteps.withOwner("door-term") { NovaChat.noteWithIdleSteps("Not run: a terminal command is still running — commands run one at a time here, and nothing waits in a queue. Ask again when it settles.") }
            return
        }
        val jobId = "term-" + chatTermSeq.incrementAndGet()
        val cwd = chatTermCwd ?: migratedTermCwd(ctx) ?: try {
            NovaLinux.homePath(ctx)
        } catch (e: Exception) {
            ""
        }
        var sendError: Exception? = null
        val sent = try {
            NovaLinux.submitTermCommand(ctx, command, cwd, jobId)
        } catch (e: Exception) {
            sendError = e
            -1
        }
        if (sent <= 0) {
            // The refusal's reason rides the executor's
            // reason channel (lastSendRefusal), as in
            // runShellTool; a throw names its exception the
            // same way. Neither is invented.
            val reason = sendError?.let { "the submit threw ${it.javaClass.simpleName}: ${it.message ?: "no message given"}" }
                ?: NovaLinux.lastSendRefusal
                ?: "the executor returned no execution id and carried no reason"
            settleStep(step, false, "Her Linux didn't accept that command — $reason")
            NovaJournal.logAction("A command from chat couldn't be sent to the terminal, so nothing ran", "failed")
            // vc106: no reality-table wall names a failed
            // send — the read appends, and no alternative is
            // invented.
            NovaSteps.withOwner("door-term") {
                NovaChat.noteWithIdleSteps(
                    withPivotRead("Not run: her Linux didn't accept that command — $reason. Nothing was started, so nothing ran.", command)
                )
            }
            return
        }
        chatTermJobId = jobId
        val logFileName = NovaLinuxCore.termLogFileName(jobId)
        val deadline = System.currentTimeMillis() + SHELL_WAIT_MS
        var lastOutcome: NovaLinuxCore.TermOutcome? = null
        while (true) {
            try {
                Thread.sleep(SHELL_POLL_MS)
            } catch (e: InterruptedException) {
                val tail = try {
                    NovaLinux.readTermLogTail(ctx, jobId)
                } catch (ex: Exception) {
                    ""
                }
                settleStep(step, false, "Still running — waiting was interrupted")
                NovaJournal.logAction("A command from chat is still running in the terminal — I stopped waiting on it, but it wasn't stopped", "failed")
                NovaSteps.withOwner("door-term") {
                    NovaChat.noteWithIdleSteps(
                        shellResultText(
                            lastOutcome ?: NovaLinuxCore.TermOutcome(NovaLinuxCore.TermState.RUNNING, "", null),
                            tail, timedOut = true, logFileName = logFileName
                        )
                    )
                }
                Thread { watchChatTermJob(ctx, jobId) }.start()
                return
            }
            val outcome = try {
                NovaLinux.pollTerm(ctx, jobId)
            } catch (e: Exception) {
                null
            }
            if (outcome != null) {
                lastOutcome = outcome
                if (outcome.state != NovaLinuxCore.TermState.RUNNING) {
                    val tail = try {
                        NovaLinux.readTermLogTail(ctx, jobId)
                    } catch (e: Exception) {
                        ""
                    }
                    settleChatTermJob(ctx, jobId)
                    // The chat surface: output lines ride the
                    // step, and the note carries the honest
                    // summary — exit state + the tail capped
                    // by shellResultText's SHELL_TAIL_CAP seam
                    // (the one cap, reused — never forked).
                    if (tail.isNotEmpty()) {
                        for (line in tail.lines()) step.termLine(line)
                    }
                    // vc216 §STEPS-INFORMATION (§1.3 Terminal):
                    // the settle fills the record — detail =
                    // the FULL command (the settle word moves
                    // to state), termLines = the tail (tail-
                    // kept, capped, scrubbed), found = the
                    // exit line + the tail's last non-blank
                    // line, and the diffWatch delta folds in.
                    val shellDelta = NovaStepPayload.Payload()
                    try {
                        step.detail = NovaStepPayload.clipLine(command, NovaStepPayload.DETAIL_CAP)
                        val exitWord = when (outcome.state) {
                            NovaLinuxCore.TermState.OK -> "exit 0"
                            NovaLinuxCore.TermState.FAILED -> "exit ${outcome.exitCode ?: "?"}"
                            else -> outcome.detail.ifEmpty { "stopped" }
                        }
                        val lastLine = tail.split("\n").lastOrNull { it.isNotBlank() }?.trim() ?: ""
                        NovaStepPayload.fillStep(
                            step,
                            NovaStepPayload.Payload(
                                found = if (lastLine.isNotEmpty()) "$exitWord — $lastLine" else exitWord,
                                contentLines = NovaStepPayload.tailLines(tail),
                                diffLines = shellDelta.diffLines,
                                adds = shellDelta.adds, dels = shellDelta.dels
                            )
                        )
                    } catch (e: Exception) { }
                    when (outcome.state) {
                        NovaLinuxCore.TermState.OK -> step.done()
                        NovaLinuxCore.TermState.FAILED -> step.fail()
                        else -> step.fail()
                    }
                    NovaJournal.logAction(
                        if (outcome.state == NovaLinuxCore.TermState.OK) "A command from chat finished in the terminal" else "A command from chat didn't finish in the terminal",
                        if (outcome.state == NovaLinuxCore.TermState.OK) "done" else "failed"
                    )
                    NovaSteps.withOwner("door-term") { NovaChat.noteWithIdleSteps(shellResultText(outcome, tail)) }
                    return
                }
            }
            if (System.currentTimeMillis() >= deadline) {
                val tail = try {
                    NovaLinux.readTermLogTail(ctx, jobId)
                } catch (e: Exception) {
                    ""
                }
                settleStep(step, false, "Still running after ${SHELL_WAIT_MS / 1000} seconds — not killed")
                NovaJournal.logAction("A command from chat is still running in the terminal — I stopped waiting on it, but it wasn't stopped", "failed")
                NovaSteps.withOwner("door-term") {
                    NovaChat.noteWithIdleSteps(
                        shellResultText(
                            lastOutcome ?: NovaLinuxCore.TermOutcome(NovaLinuxCore.TermState.RUNNING, "", null),
                            tail, timedOut = true, logFileName = logFileName
                        )
                    )
                }
                Thread { watchChatTermJob(ctx, jobId) }.start()
                return
            }
        }
    }

    /** Settle the /term door's bookkeeping for [jobId]
     *  exactly once: free the one-at-a-time slot (only if it
     *  still holds this job) and take the tracked cwd from
     *  the job's cwd file, when the engine recorded one. */
    private fun settleChatTermJob(ctx: android.content.Context, jobId: String) {
        if (chatTermJobId == jobId) chatTermJobId = null
        try {
            val cwd = NovaLinux.readTermCwd(ctx)
            if (cwd != null) chatTermCwd = cwd
        } catch (e: Exception) {
        }
    }

    /** The settle owner of record for a /term job whose
     *  bounded poll already reported it still-running: keeps
     *  polling on the same cadence until the job settles or
     *  45 minutes pass, then frees the slot and updates the
     *  tracked cwd. It posts nothing to chat — the timed-out
     *  note already told the truth (still running, not
     *  killed, log named); the job's full record is its log
     *  in her jobs folder. */
    private fun watchChatTermJob(ctx: android.content.Context, jobId: String) {
        val deadline = System.currentTimeMillis() + 45 * 60_000L
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(SHELL_POLL_MS)
            } catch (e: InterruptedException) {
                return
            }
            val outcome = try {
                NovaLinux.pollTerm(ctx, jobId)
            } catch (e: Exception) {
                null
            }
            if (outcome != null && outcome.state != NovaLinuxCore.TermState.RUNNING) {
                settleChatTermJob(ctx, jobId)
                NovaJournal.logAction(
                    if (outcome.state == NovaLinuxCore.TermState.OK) "A command from chat finished in the terminal" else "A command from chat didn't finish in the terminal",
                    if (outcome.state == NovaLinuxCore.TermState.OK) "done" else "failed"
                )
                return
            }
        }
        // The watch bound: free the slot so the door is never
        // wedged forever; the job's own witnesses stay on
        // disk whatever its state.
        if (chatTermJobId == jobId) chatTermJobId = null
    }

    // ---------- direct phone commands (execute / phoneCommand) ----------

    // vc111: the gate ask races the running turn's stop flag
    // (NovaGate's stop race — a stopped turn withdraws its own
    // ask and the verdict comes back DENY_STOPPED). Callers
    // pass the predicate built from the turn context OBJECT
    // captured on the turn thread at the door function's head
    // ({ turnCtx?.stopRequested == true }): the phoneCommand
    // legs run on door-spawned threads, where the registry's
    // ThreadLocal current() does not reach, but the captured
    // object's @Volatile flag reads true from any thread.
    private fun gateAsk(cap: String, label: String, stopRequested: (() -> Boolean)? = null): NovaGate.Verdict =
        NovaGate.awaitApproval(cap, label, stopRequested)

    private fun phoneCommand(t: String, low: String): Boolean {
        // vc111: capture the turn context OBJECT here, at the
        // head, before any thread spawn — the gate legs below
        // run on door-spawned threads, where the registry's
        // ThreadLocal current() does not reach; their stop
        // predicates read this captured object's flag instead.
        val turnCtx = NovaTurnRegistry.current()
        val b = bridge() ?: return false

        // Calls.
        val callM = Regex("""^call\s+(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (callM != null) {
            val target = callM.groupValues[1].trim()
            Thread {
                val step = doorStep("call", "Call $target", "I'm calling $target for you now.", doing = "Calling $target")
                val verdict = gateAsk("callsTexts", "You asked me to call $target", stopRequested = { turnCtx?.stopRequested == true })
                if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                    settleStep(step, false, "Stopped")
                    NovaChat.noteWithIdleSteps("Not called — stopped at the gate: you stopped the turn while the approval ask was waiting, so the ask was withdrawn, not answered.")
                    return@Thread
                }
                if (verdict != NovaGate.Verdict.ALLOW) {
                    settleStep(step, false, "Not approved")
                    NovaChat.noteWithIdleSteps("Not called — ${NovaGate.refusalText(verdict, "Calls & texts")}")
                    return@Thread
                }
                val resolved = b.resolveNumber(target)
                when {
                    resolved.startsWith("AMBIGUOUS") -> {
                        settleStep(step, false, "More than one contact matches")
                        NovaChat.noteWithIdleSteps("More than one contact matches “$target”: ${resolved.removePrefix("AMBIGUOUS").trim()} — say the full name and I will call that one.")
                    }
                    resolved.startsWith("BLOCKED") || resolved.startsWith("ERROR") -> {
                        settleStep(step, false, resolved)
                        NovaChat.noteWithIdleSteps("I could not resolve “$target” to a number: $resolved")
                    }
                    else -> {
                        val number = resolved.substringAfter(":").trim().ifEmpty { resolved.trim() }
                        val r = b.call(number)
                        NovaJournal.logAction("Called $target", if (r.startsWith("OK")) "done" else "failed")
                        settleStep(step, r.startsWith("OK"), r)
                        NovaChat.noteWithIdleSteps(if (r.startsWith("OK")) "Calling $target ($number)." else "The call did not start: $r")
                    }
                }
            }.start()
            note("One moment — checking the Calls & texts approval for that call.")
            return true
        }
        if (low == "answer the call" || low == "answer call") {
            val step = doorStep("call", "Answer the call", "I'm answering the call for you now.", doing = "Answering the call")
            val r = b.answerCall()
            settleStep(step, r.startsWith("OK"), r)
            NovaChat.noteWithIdleSteps(if (r.startsWith("OK")) "Answered the call." else "Answer: $r")
            NovaJournal.logAction("Answered a call from chat", if (r.startsWith("OK")) "done" else "failed")
            return true
        }
        if (low == "end call" || low == "hang up" || low == "end the call") {
            val step = doorStep("call", "End the call", "I'm ending the call for you now.", doing = "Ending the call")
            val r = b.endCall()
            settleStep(step, r.startsWith("OK"), r)
            NovaChat.noteWithIdleSteps(if (r.startsWith("OK")) "Call ended." else "End call: $r")
            NovaJournal.logAction("Ended a call from chat", if (r.startsWith("OK")) "done" else "failed")
            return true
        }

        // Texts.
        val smsM = Regex("""^(?:text|sms|message)\s+(.+?)\s*[:\-]\s*(.+)$""", RegexOption.IGNORE_CASE).find(t)
            ?: Regex("""^send (?:a )?(?:text|sms) to\s+(.+?)\s+saying\s+(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (smsM != null) {
            val target = smsM.groupValues[1].trim()
            val message = smsM.groupValues[2].trim()
            Thread {
                val step = doorStep("mail", "Text $target", "I'm texting $target now, with the message exactly as you gave it to me.", doing = "Texting $target")
                val verdict = gateAsk("callsTexts", "You asked me to text $target: “$message”", stopRequested = { turnCtx?.stopRequested == true })
                if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                    settleStep(step, false, "Stopped")
                    NovaChat.noteWithIdleSteps("Not sent — stopped at the gate: you stopped the turn while the approval ask was waiting, so the ask was withdrawn, not answered.")
                    return@Thread
                }
                if (verdict != NovaGate.Verdict.ALLOW) {
                    settleStep(step, false, "Not approved")
                    NovaChat.noteWithIdleSteps("Not sent — ${NovaGate.refusalText(verdict, "Calls & texts")}")
                    return@Thread
                }
                val resolved = b.resolveNumber(target)
                when {
                    resolved.startsWith("AMBIGUOUS") -> {
                        settleStep(step, false, "More than one contact matches")
                        NovaChat.noteWithIdleSteps("More than one contact matches “$target”: ${resolved.removePrefix("AMBIGUOUS").trim()} — say the full name.")
                    }
                    resolved.startsWith("BLOCKED") || resolved.startsWith("ERROR") -> {
                        settleStep(step, false, resolved)
                        NovaChat.noteWithIdleSteps("I could not resolve “$target” to a number: $resolved")
                    }
                    else -> {
                        val number = resolved.substringAfter(":").trim().ifEmpty { resolved.trim() }
                        val r = b.sendSms(number, message)
                        NovaJournal.logAction("Texted $target", if (r.startsWith("OK")) "done" else "failed")
                        settleStep(step, r.startsWith("OK") || r.startsWith("SENT"), r)
                        NovaChat.noteWithIdleSteps(if (r.startsWith("OK") || r.startsWith("SENT")) "Text sent to $target." else "The text did not send: $r")
                    }
                }
            }.start()
            note("One moment — checking the Calls & texts approval for that text.")
            return true
        }

        // Open an app by name.
        val openM = Regex("""^open\s+(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (openM != null && !low.startsWith("open the work") && !low.startsWith("open panel")) {
            val app = openM.groupValues[1].trim()
            val step = doorStep("apps", "Open $app", "I'm opening $app for you now.", doing = "Opening $app")
            val r = b.openApp(app)
            NovaJournal.logAction("Opened app $app from chat", if (r.startsWith("OK")) "done" else "failed")
            settleStep(step, r.startsWith("OK"), r)
            NovaChat.noteWithIdleSteps(if (r.startsWith("OK")) "Opened $app." else "Open $app: $r")
            return true
        }

        // Tap by label / swipe by direction (automation cap).
        val tapM = Regex("""^tap\s+(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (tapM != null) {
            val label = tapM.groupValues[1].trim()
            Thread {
                val step = doorStep("tap", "Tap “$label”", "I'm tapping “$label” on your phone for you now.", doing = "Tapping “$label”")
                val verdict = gateAsk("automation", "You asked me to tap “$label” on this phone", stopRequested = { turnCtx?.stopRequested == true })
                if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                    settleStep(step, false, "Stopped")
                    NovaChat.noteWithIdleSteps("Not tapped — stopped at the gate: you stopped the turn while the approval ask was waiting, so the ask was withdrawn, not answered.")
                    return@Thread
                }
                if (verdict != NovaGate.Verdict.ALLOW) {
                    settleStep(step, false, "Not approved")
                    NovaChat.noteWithIdleSteps("Not tapped — ${NovaGate.refusalText(verdict, "Phone automation")}")
                    return@Thread
                }
                val r = b.clickText(label)
                NovaJournal.logAction("Tapped “$label” from chat", if (r.startsWith("OK")) "done" else "failed")
                settleStep(step, r.startsWith("OK"), r)
                NovaChat.noteWithIdleSteps("Tap “$label”: $r")
            }.start()
            return true
        }
        val swipeM = Regex("""^swipe\s+(up|down|left|right)$""", RegexOption.IGNORE_CASE).find(t)
        if (swipeM != null) {
            val act = NovaMainActivity.current
            val dm = act?.resources?.displayMetrics
            if (dm == null) {
                note("I cannot measure the screen right now, so I will not swipe blind.")
                return true
            }
            val w = dm.widthPixels
            val h = dm.heightPixels
            val (x1, y1, x2, y2) = when (swipeM.groupValues[1].lowercase()) {
                "up" -> listOf(w / 2, h * 3 / 4, w / 2, h / 4)
                "down" -> listOf(w / 2, h / 4, w / 2, h * 3 / 4)
                "left" -> listOf(w * 3 / 4, h / 2, w / 4, h / 2)
                else -> listOf(w / 4, h / 2, w * 3 / 4, h / 2)
            }
            Thread {
                val step = doorStep("swipe", "Swipe ${swipeM.groupValues[1]}", "I'm swiping ${swipeM.groupValues[1]} on your phone for you now.", doing = "Swiping ${swipeM.groupValues[1]}")
                val verdict = gateAsk("automation", "You asked me to swipe ${swipeM.groupValues[1]} on this phone", stopRequested = { turnCtx?.stopRequested == true })
                if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                    settleStep(step, false, "Stopped")
                    NovaChat.noteWithIdleSteps("Not swiped — stopped at the gate: you stopped the turn while the approval ask was waiting, so the ask was withdrawn, not answered.")
                    return@Thread
                }
                if (verdict != NovaGate.Verdict.ALLOW) {
                    settleStep(step, false, "Not approved")
                    NovaChat.noteWithIdleSteps("Not swiped — ${NovaGate.refusalText(verdict, "Phone automation")}")
                    return@Thread
                }
                val r = b.swipe(x1, y1, x2, y2)
                NovaJournal.logAction("Swiped ${swipeM.groupValues[1]} from chat", if (r.startsWith("OK")) "done" else "failed")
                settleStep(step, r.startsWith("OK"), r)
                NovaChat.noteWithIdleSteps("Swipe ${swipeM.groupValues[1]}: $r")
            }.start()
            return true
        }

        // Screenshot.
        if (low == "screenshot" || low == "take a screenshot" || low == "take screenshot") {
            Thread {
                val step = doorStep("photo", "Take a screenshot", "I'm taking a screenshot of your phone for you now.", doing = "Taking a screenshot")
                val shot = NovaBridgeHost.requestScreenshot()
                if (shot.optBoolean("ok")) {
                    val b64 = shot.optString("base64")
                    val kb = b64.length * 3 / 4 / 1024
                    settleStep(step, true, "Screenshot taken (${kb} KB)")
                    val extra = JSONObject().put("imageBase64", b64).put("imageMime", "image/png")
                    NovaSteps.takeLocalSnapshot()?.let { extra.put("steps", it) }
                    NovaChat.appendMessage("nova", "Screenshot taken (${kb} KB).", extra)
                    NovaJournal.logAction("Screenshot from chat", "done")
                } else {
                    settleStep(step, false, shot.optString("error", "screenshot failed"))
                    NovaChat.noteWithIdleSteps("The screenshot did not come back: ${shot.optString("error", "the screen capture door did not answer")}.")
                    NovaJournal.logAction("Screenshot from chat", "failed")
                }
            }.start()
            note("Taking a screenshot…")
            return true
        }

        // Flashlight.
        val flM = Regex("""^flashlight\s+(on|off)$""", RegexOption.IGNORE_CASE).find(t)
        if (flM != null) {
            val step = doorStep("flash", "Flashlight ${flM.groupValues[1]}", "I'm turning the flashlight ${flM.groupValues[1]} for you now.", doing = "Turning the flashlight ${flM.groupValues[1]}")
            val r = b.flashlight(flM.groupValues[1].lowercase() == "on")
            settleStep(step, r.startsWith("OK"), r)
            NovaChat.noteWithIdleSteps("Flashlight ${flM.groupValues[1]}: $r")
            return true
        }

        // Location (vc66 F10): answered from NovaLocation's own
        // device read — classification, accuracy + age and the
        // coarse/stale labels are hers, replacing the bridge's
        // bare last-known string (no age, FINE-only, no labels).
        // "where are you" joins the shipped phrase set. When
        // permission is missing she asks for the grant in plain
        // words (the Android prompt is the owner's tap) and the
        // answer line is the honest DOWN; a stale/absent fix
        // gets ONE bounded current-fix attempt before the answer.
        if (NovaLocation.isLocationQuestion(low)) {
            val step = doorStep("location", "Read my location", "I'm reading your location now, so I can tell you exactly where you are.", doing = "Reading your location")
            val ctx = NovaChat.appCtx
            var reading = NovaLocation.readLastKnown(ctx)
            if (reading.state == NovaLocation.State.NO_PERMISSION) {
                NovaMainActivity.current?.let { NovaLocation.requestPermission(it) }
            } else if (reading.state == NovaLocation.State.STALE ||
                reading.state == NovaLocation.State.NO_FIX
            ) {
                reading = NovaLocation.readForAnswer(ctx)
            }
            val line = NovaLocation.answerLine(reading)
            settleStep(step, reading.fix != null, line)
            NovaChat.noteWithIdleSteps(line)
            NovaJournal.logAction(
                "Location read from chat (${reading.state})",
                if (reading.fix != null) "done" else "blocked"
            )
            return true
        }

        // Ambient refresh (vc66 F10; panel cure G4-B2 — the
        // relevance gate wired for real): a location-flavoured
        // message that is NOT a direct where-am-I question, with
        // a held fix that is stale or absent, kicks ONE bounded
        // fresh read on a background thread — the turn never
        // waits, nothing is said about it, and the refreshed
        // last-known grounds the next context build (this turn's
        // standing line already carries the held fix's age,
        // stated, never dressed as live).
        if (NovaLocation.touchesLocation(low)) {
            val ctx = NovaChat.appCtx
            val held = NovaLocation.readLastKnown(ctx)
            if (held.state == NovaLocation.State.STALE ||
                held.state == NovaLocation.State.NO_FIX
            ) {
                Thread {
                    try {
                        NovaLocation.readForAnswer(ctx)
                    } catch (e: Exception) {
                    }
                }.start()
            }
        }

        // Notifications.
        if (low == "notifications" || low == "show notifications" || low == "show my notifications") {
            val step = doorStep("mail", "Read notifications", "I'm pulling up your notifications now, so I can walk you through them.", doing = "Reading your notifications")
            val r = renderNotifications(b.listNotifications())
            settleStep(step, true, "Read")
            NovaChat.noteWithIdleSteps(r)
            return true
        }
        if (low == "dismiss all notifications" || low == "clear notifications") {
            val step = doorStep("mail", "Dismiss all notifications", "I'm clearing all your notifications for you now, so your shade is clean.", doing = "Clearing your notifications")
            val items = notificationItems(b.listNotifications())
            var n = 0
            for (item in items) {
                val key = item.optString("key")
                if (key.isNotEmpty() && b.dismissNotification(key).startsWith("OK")) n++
            }
            NovaJournal.logAction("Dismissed $n notification(s) from chat", "done")
            settleStep(step, true, "Dismissed $n")
            NovaChat.noteWithIdleSteps("Dismissed $n notification(s).")
            return true
        }
        val disM = Regex("""^dismiss notification\s+(\d+)$""", RegexOption.IGNORE_CASE).find(t)
        if (disM != null) {
            val items = notificationItems(b.listNotifications())
            val idx = disM.groupValues[1].toInt() - 1
            val item = items.getOrNull(idx)
            if (item == null) {
                note("There is no notification #${disM.groupValues[1]} right now — say “notifications” to see the list.")
            } else {
                val step = doorStep("mail", "Dismiss notification", "I'm dismissing notification #${disM.groupValues[1]} for you now.", doing = "Dismissing that notification")
                val r = b.dismissNotification(item.optString("key"))
                settleStep(step, r.startsWith("OK"), r)
                NovaChat.noteWithIdleSteps("Dismiss: $r")
            }
            return true
        }
        val repM = Regex("""^reply to notification\s+(\d+)\s*[:\-]\s*(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (repM != null) {
            val items = notificationItems(b.listNotifications())
            val idx = repM.groupValues[1].toInt() - 1
            val item = items.getOrNull(idx)
            if (item == null) {
                note("There is no notification #${repM.groupValues[1]} right now.")
            } else {
                Thread {
                    val step = doorStep("mail", "Reply to a notification", "I'm replying to that notification from ${item.optString("app", "").ifEmpty { item.optString("pkg", "an app") }} for you now.", doing = "Replying to that notification")
                    val verdict = gateAsk("messages", "You asked me to reply to a notification from ${item.optString("app", "").ifEmpty { item.optString("pkg", "an app") }}", stopRequested = { turnCtx?.stopRequested == true })
                    if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                        settleStep(step, false, "Stopped")
                        NovaChat.noteWithIdleSteps("Not sent — stopped at the gate: you stopped the turn while the approval ask was waiting, so the ask was withdrawn, not answered.")
                        return@Thread
                    }
                    if (verdict != NovaGate.Verdict.ALLOW) {
                        settleStep(step, false, "Not approved")
                        NovaChat.noteWithIdleSteps("Not sent — ${NovaGate.refusalText(verdict, "Sending messages & email")}")
                        return@Thread
                    }
                    val r = b.replyToNotification(item.optString("key"), repM.groupValues[2].trim())
                    NovaJournal.logAction("Replied to a notification from chat", if (r.startsWith("OK")) "done" else "failed")
                    settleStep(step, r.startsWith("OK"), r)
                    NovaChat.noteWithIdleSteps("Reply: $r")
                }.start()
            }
            return true
        }

        // vc83 items 3+5: remind me about a notification.
        // The reminder carries its source (derived from the
        // notification's package — a messaging app's
        // notification IS a text, a dialer's IS a call; never
        // guessed beyond the package) and its reply key, so
        // when it fires the follow-up can offer the reply and
        // "send it" can act on his word.
        val remNotifM = Regex("""^remind me about notification\s+(\d+)\s*(.*)$""", RegexOption.IGNORE_CASE).find(t)
        if (remNotifM != null) {
            val items = notificationItems(b.listNotifications())
            val item = items.getOrNull(remNotifM.groupValues[1].toInt() - 1)
            if (item == null) {
                note("There is no notification #${remNotifM.groupValues[1]} right now — say “notifications” to see the list.")
            } else {
                val pkg = item.optString("pkg")
                val source = when {
                    pkg.contains("messaging") || pkg.contains("mms") || pkg.contains("sms", ignoreCase = true) -> "sms"
                    pkg.contains("dialer") || pkg.contains("telecom") || pkg.contains("incallui") -> "call"
                    else -> "notification"
                }
                val who = item.optString("title").ifEmpty { item.optString("app") }
                val what = "Answer $who: ${item.optString("text")}".trim()
                val suggestion = "when it fires I'll bring it back with words ready — or say “reply to notification ${remNotifM.groupValues[1]}: …” any time and I'll send your words."
                val rest = remNotifM.groupValues[2].trim()
                val parsed = if (rest.isEmpty()) null else NovaNaturalTime.parse("remind me $rest")
                if (parsed != null && parsed.fireAt > System.currentTimeMillis()) {
                    NovaChat.createReminder(what, parsed.fireAt, parsed.recurrence, source, item.optString("key"), null, suggestion)
                } else {
                    NovaChat.saveUntimedSourcedReminder(what, source, item.optString("key"), null, suggestion)
                }
            }
            return true
        }
        // vc94 Order 12: the "remind me about email N" door is
        // REMOVED with the Gmail connector — it resolved against
        // the retained Gmail list, which no longer exists.
        // Email-sourced reminders already saved still fire; their
        // "send it" meets the honest no-road branch above.
        // vc83 item 5: "send it" — his word for the ready words
        // the follow-up offered. Finds the most recent
        // followed-up reminder still carrying unsent words and
        // sends exactly those words through the source's own
        // gated leg. A call has no send: the words are his
        // script, offered with the call door. A successful
        // send marks the record replySent — it never sends
        // twice.
        if (low == "send it" || low == "send the reply" || low == "send that reply") {
            val tracked = NovaStore.root().optJSONArray("reminders") ?: JSONArray()
            var target: JSONObject? = null
            for (i in tracked.length() - 1 downTo 0) {
                val o = tracked.optJSONObject(i) ?: continue
                if (o.optString("type") != "reminder") continue
                if (NovaReminderSource.readSuggestedReply(o).isEmpty()) continue
                if (o.optBoolean("replySent", false)) continue
                if (!NovaReminderSource.isFollowedUp(o)) continue
                target = o
                break
            }
            if (target == null) {
                note("There's no ready reply waiting to send — when a reminder brings you words, say “send it” and I'll send exactly those.")
            } else {
                val words = NovaReminderSource.readSuggestedReply(target)
                val src = NovaReminderSource.readSource(target)
                val ref = NovaReminderSource.readSourceRef(target)
                when (src) {
                    "notification", "sms" -> {
                        if (ref.isEmpty()) {
                            note("That reply's notification is gone from the shade, so there's nothing to send it through.")
                        } else {
                            Thread {
                                val step = doorStep("mail", "Send the reply", "I'm sending that reply through the notification now \u2014 your words, exactly as you left them.", doing = "Sending that reply")
                                val verdict = gateAsk("messages", "You said “send it” for the reply to a notification", stopRequested = { turnCtx?.stopRequested == true })
                                if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                                    settleStep(step, false, "Stopped")
                                    NovaChat.noteWithIdleSteps("Not sent — stopped at the gate: you stopped the turn while the approval ask was waiting, so the ask was withdrawn, not answered.")
                                    return@Thread
                                }
                                if (verdict != NovaGate.Verdict.ALLOW) {
                                    settleStep(step, false, "Not approved")
                                    NovaChat.noteWithIdleSteps("Not sent — ${NovaGate.refusalText(verdict, "Sending messages & email")}")
                                    return@Thread
                                }
                                val r = b.replyToNotification(ref, words)
                                if (r.startsWith("OK")) {
                                    target.put("replySent", true)
                                    NovaStore.saveNow()
                                }
                                NovaJournal.logAction("Sent the offered reply from chat (“send it”)", if (r.startsWith("OK")) "done" else "failed")
                                settleStep(step, r.startsWith("OK"), r)
                                NovaChat.noteWithIdleSteps("Send: $r")
                            }.start()
                        }
                    }
                    "email" -> {
                        // vc94 Order 12: the Gmail road this branch
                        // sent through is REMOVED with the
                        // connector — an email-sourced reply has
                        // no send road from chat any more, and
                        // says so plainly instead of resolving
                        // against a mail list that no longer
                        // exists. The words stay his to use.
                        note("That reply was for an email, and the Gmail road it would have sent through was removed — AgentMail is my one mailbox now, under Settings › Email. Your words, kept as-is: “$words”.")
                    }
                    "call" -> {
                        note("Those words are yours to say on the call — there's no send for a phone call. Your script: “$words”. Say “call …” with the name and I'll place it.")
                    }
                    else -> {
                        note("That reply doesn't have a road to send on from here — it was offered for you to use as-is.")
                    }
                }
            }
            return true
        }

        // vc83 item 2: the DEVICE calendar legs that stood
        // here (bare "calendar" / "add to calendar" /
        // "delete calendar event N") are REMOVED from this
        // door: the bare calendar words are HERS now — her
        // own built-in calendar, reached earlier in tryHandle
        // (NovaCalendarDoor) — and the device legs live under
        // the explicit "phone calendar" prefix in
        // NovaCalendarDoor.phoneCalendarLegs, also reached
        // from tryHandle before this door runs. The re-homed
        // legs parse the bridge's TEXT protocol: the shipped
        // renderCalendar expected JSON the bridge never
        // returns, so lastCalendarIds was never set and the
        // device delete could never resolve.

        // Contacts.
        val contactM = Regex("""^(?:find contact|contact|phone number for|number for)\s+(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (contactM != null) {
            val step = doorStep("search", "Find a contact", "I'm looking up ${contactM.groupValues[1].trim()} in your contacts now.", doing = "Looking up that contact")
            val r = b.findContact(contactM.groupValues[1].trim())
            settleStep(step, true, "Read")
            NovaChat.noteWithIdleSteps("Contact: $r")
            return true
        }
        if (low == "contacts" || low == "show contacts" || low == "list contacts") {
            val step = doorStep("search", "List contacts", "I'm pulling up your contacts now, so you can see them.", doing = "Pulling up your contacts")
            val r = b.listContacts(25)
            settleStep(step, true, "Read")
            NovaChat.noteWithIdleSteps("Contacts (first 25):\n$r")
            return true
        }

        // System doors.
        when (low) {
            "lock phone", "lock the phone", "lock screen" -> {
                val step = doorStep("shield", "Lock the phone", "I'm locking your phone for you now.", doing = "Locking your phone")
                val r = b.lockScreen()
                settleStep(step, r.startsWith("OK"), r)
                NovaChat.noteWithIdleSteps("Lock: $r")
                return true
            }
            "power menu" -> {
                val step = doorStep("wrench", "Open the power menu", "I'm opening the power menu for you now.", doing = "Opening the power menu")
                val r = b.powerDialog()
                settleStep(step, r.startsWith("OK"), r)
                NovaChat.noteWithIdleSteps("Power menu: $r")
                return true
            }
            "quick settings" -> {
                val step = doorStep("wrench", "Open quick settings", "I'm opening your quick settings for you now.", doing = "Opening your quick settings")
                val r = b.quickSettings()
                settleStep(step, r.startsWith("OK"), r)
                NovaChat.noteWithIdleSteps("Quick settings: $r")
                return true
            }
            "split screen" -> {
                val step = doorStep("wrench", "Split screen", "I'm putting your phone into split screen for you now.", doing = "Splitting your screen")
                val r = b.splitScreen()
                settleStep(step, r.startsWith("OK"), r)
                NovaChat.noteWithIdleSteps("Split screen: $r")
                return true
            }
        }
        // THE ROOTED PERMISSION — the walkthrough door
        // (direct-doors lane, 2026-11-23): the one-time grant,
        // presented in chat exactly as her Settings page presents
        // it (one text, NovaSecureSettingsCore's, so the two can
        // never disagree). The state line comes first, read live.
        if (low == "show me the grant" || low == "the grant walkthrough" || low == "grant walkthrough") {
            val step = doorStep("shield", "The rooted permission", "Here's the one-time grant, step by step.", doing = "Showing the grant walkthrough")
            val heldNow = try {
                NovaSecureSettings.held()
            } catch (th: Throwable) {
                false
            }
            settleStep(step, true, "Shown")
            NovaChat.noteWithIdleSteps(
                (if (heldNow) "It's already granted — my rooted permission stands held, and I check it live every time I use it.\n\n"
                else "It isn't granted yet. Here is the whole road:\n\n") +
                    NovaSecureSettingsCore.walkthroughText()
            )
            return true
        }

        // FULL ADB DOOR: explicit adb commands run with Nova Linux's
        // bundled client. Pair/connect endpoints are supplied by the
        // owner; never guess a loopback address or fixed debug port.
        // Shell commands keep their full remote command string intact.
        val adbPairM = Regex("""^pair adb (\S+) (\S+)$""", RegexOption.IGNORE_CASE).find(t)
        val adbConnectM = Regex("""^connect adb (\S+)$""", RegexOption.IGNORE_CASE).find(t)
        val adbShellM = Regex("""^(?:android|adb)\s+(.*?)shell\s+([\s\S]+)$""", RegexOption.IGNORE_CASE).find(t)
        val adbDirectM = Regex("""^adb\s+([\s\S]+)$""", RegexOption.IGNORE_CASE).find(t)
        val adbConnectList = low == "connect adb"
        if (adbPairM != null || adbConnectM != null || adbShellM != null || adbDirectM != null || adbConnectList) {
            val adbArgs = when {
                adbPairM != null -> "pair ${adbPairM.groupValues[1]} ${adbPairM.groupValues[2]}"
                adbConnectM != null -> "connect ${adbConnectM.groupValues[1]}"
                adbConnectList -> "devices -l"
                adbShellM != null -> (adbShellM.groupValues[1] + "shell").trim() + "\u0000" + adbShellM.groupValues[2]
                else -> adbDirectM!!.groupValues[1]
            }
            val adbBin = "\"\$APK_TOOLS_HOME/bin/adb\""
            val shellDivider = adbArgs.indexOf('\u0000')
            val linuxCmd = if (shellDivider >= 0) {
                val prefix = adbArgs.substring(0, shellDivider)
                val remote = adbArgs.substring(shellDivider + 1)
                "python3 -c ${NovaLinuxCore.shellQuote("import os,shlex,sys; b=sys.argv[1]; a=shlex.split(sys.argv[2]); a.append(sys.argv[3]); os.execv(b,[b,*a])")} $adbBin ${NovaLinuxCore.shellQuote(prefix)} ${NovaLinuxCore.shellQuote(remote)}"
            } else {
                "python3 -c ${NovaLinuxCore.shellQuote("import os,shlex,sys; b=sys.argv[1]; a=shlex.split(sys.argv[2]); os.execv(b,[b,*a])")} $adbBin ${NovaLinuxCore.shellQuote(adbArgs)}"
            }
            val adbLabel = when {
                adbPairM != null -> "Pair adb"
                adbConnectM != null -> "Connect adb"
                adbShellM != null -> "Android shell"
                adbConnectList -> "List adb devices"
                else -> "ADB command"
            }
            Thread {
                val step = doorStep("terminal", adbLabel, "I'm running that command through my Linux ADB client.", doing = "Running ADB command")
                val actx = try { NovaChat.appCtx } catch (e: Exception) {
                    settleStep(step, false, "Nova is not ready")
                    NovaChat.noteWithIdleSteps("Not run: I could not reach her Linux because Nova's app context failed — ${e.javaClass.simpleName}: ${e.message ?: "error"}.")
                    return@Thread
                }
                val state = try { NovaLinux.currentState(actx) } catch (e: Exception) { null }
                if (state != NovaLinuxCore.BuilderState.READY) {
                    val line = if (state != null) NovaLinuxCore.userText(state) else "her Linux state could not be read"
                    settleStep(step, false, "Her Linux is not ready")
                    NovaChat.noteWithIdleSteps("Not run: $line. Nothing ran through ADB.")
                    return@Thread
                }
                val jobId = "adb-" + shellSeq.incrementAndGet()
                val sent = try {
                    NovaLinux.submitTermCommand(actx, linuxCmd, NovaLinux.homePath(actx), jobId)
                } catch (e: Exception) { -1 }
                if (sent <= 0) {
                    settleStep(step, false, "Could not start")
                    NovaChat.noteWithIdleSteps("Not run: her Linux would not start the adb command. Nothing ran.")
                    return@Thread
                }
                var outcome: NovaLinuxCore.TermOutcome? = null
                var stoppedWait = false
                val deadline = System.currentTimeMillis() + SHELL_WAIT_MS
                while (System.currentTimeMillis() < deadline) {
                    try { Thread.sleep(SHELL_POLL_MS) } catch (e: InterruptedException) { stoppedWait = true; break }
                    if (turnCtx?.stopRequested == true) { stoppedWait = true; break }
                    val o = try { NovaLinux.pollTerm(actx, jobId) } catch (e: Exception) { null }
                    if (o != null) {
                        outcome = o
                        if (o.state != NovaLinuxCore.TermState.RUNNING) break
                    }
                }
                val tail = try { NovaLinux.readTermLogTail(actx, jobId) } catch (e: Exception) { "" }
                val timedOut = stoppedWait || outcome == null || outcome.state == NovaLinuxCore.TermState.RUNNING
                val ok = outcome?.state == NovaLinuxCore.TermState.OK
                settleStep(step, ok, if (timedOut) "Still running — not killed" else if (ok) "Done" else "Failed")
                NovaJournal.logAction(if (ok) "Android shell command finished" else "Android shell command ended without finishing", if (ok) "done" else "failed")
                val body = tail.trim().take(3500).ifEmpty { "(no output)" }
                NovaChat.noteWithIdleSteps(
                    (if (ok) "Android shell output:\n" else "Android shell ended without finishing — output:\n") + body +
                        if (timedOut) "\nStill running in her Linux — ask me to check again and I'll read its log." else ""
                )
            }.start()
            return true
        }

        // THE TOGGLE DOOR (grammar widened by the direct-doors
        // supplement, 2026-11-23 — defect (c)): the natural
        // forms reach the deterministic door now, not just
        // "turn <kind> <on|off>" (NovaToggleDoorGrammar).
        val togAsk = NovaToggleDoorGrammar.parse(t)
        if (togAsk != null) {
            val kind = togAsk.kind
            val on = togAsk.on
            val onWord = if (on) "on" else "off"
            Thread {
                val step = doorStep("wrench", "Turn $kind $onWord", "I'm turning $kind $onWord for you now.", doing = "Turning $kind $onWord")
                val verdict = gateAsk("automation", "You asked me to turn $kind $onWord", stopRequested = { turnCtx?.stopRequested == true })
                if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                    settleStep(step, false, "Stopped")
                    NovaChat.noteWithIdleSteps("Not done — stopped at the gate: you stopped the turn while the approval ask was waiting, so the ask was withdrawn, not answered.")
                    return@Thread
                }
                if (verdict != NovaGate.Verdict.ALLOW) {
                    settleStep(step, false, "Not approved")
                    NovaChat.noteWithIdleSteps("Not done — ${NovaGate.refusalText(verdict, "Phone automation")}")
                    return@Thread
                }
                if (kind == "nova-hands") {
                    val result = try {
                        NovaHandsControl.setHands(NovaChat.appCtx, on)
                    } catch (e: Exception) {
                        "Nova hands unchanged: Nova was not ready to reach its own settings — ${e.javaClass.simpleName}: ${e.message ?: "error"}."
                    }
                    settleStep(step, result.startsWith("OK:"), result)
                    NovaJournal.logAction("Nova hands toggle requested from chat", result)
                    NovaChat.noteWithIdleSteps(result)
                    return@Thread
                }
                // THE DIRECT ROADS, ON THE QUIET MANNER ONLY
                // (the supplement — both roads ship for the
                // whole switch class, and the manner is his
                // choice): the rooted permission's airplane /
                // location legs and Bluetooth's adapter road
                // are consulted first when the manner is QUIET.
                // Under LIVE they are not consulted at all, and
                // the bridge's own direct route is suppressed
                // around the toggle (the phoneSettingsSet
                // discipline), so the screen roads perform the
                // change where he can watch — a loud ask never
                // quietly swaps to a direct road.
                val live = false
                val pieceKind = when (kind) {
                    "airplane mode" -> "airplane"
                    "location" -> "location"
                    else -> null
                }
                val directLine: String? = if (live) {
                    null
                } else if (pieceKind != null && NovaSecureSettings.held()) {
                    // THE ROOTED PERMISSION (direct-doors lane,
                    // 2026-11-23): held, the settings layer
                    // flips it directly and the flip is read
                    // back in the glue. Not held, the shipped
                    // toggles below still serve the ask: the
                    // door's job is to do, not to teach (the
                    // walkthrough offer lives on the tool path
                    // and in Settings). A flip that does not
                    // read back falls through, claiming nothing.
                    try {
                        NovaSecureSettings.flip(pieceKind, on)
                    } catch (th: Throwable) {
                        null
                    }
                } else if (kind == "bluetooth" &&
                    NovaBluetoothAdapter.road() == NovaBluetoothAdapterCore.Road.READY
                ) {
                    // BLUETOOTH'S ADAPTER ROAD (the supplement):
                    // adapter-direct when its grant stands. The
                    // grant-missing ask does NOT ride the door
                    // (the door's job is to do) — it lives on
                    // the tool path and the Settings card; here
                    // a missing grant simply falls through to
                    // the shipped toggle below.
                    try {
                        val bt = NovaBluetoothAdapter.flip(on)
                        if (bt.kind == NovaBluetoothAdapter.FlipKind.LANDED) bt.line else null
                    } catch (th: Throwable) {
                        null
                    }
                } else null
                // vc206 (Section B1): the suppressDirectRoute
                // flag is deleted with the helper — the bridge
                // has no direct route to suppress; every set
                // here travels a screen road or the rooted
                // flip, exactly as the flag's ON state behaved.
                val r = try {
                    directLine ?: when (kind) {
                        "wifi", "wi-fi" -> b.toggleWifi(on)
                        "bluetooth" -> b.toggleBluetooth(on)
                        "airplane mode" -> b.toggleAirplaneMode(on)
                        "mobile data" -> b.toggleMobileData(on)
                        "hotspot" -> b.toggleHotspot(on)
                        "nfc" -> b.toggleNfc(on)
                        else -> b.toggleLocation(on)
                    }
                } finally {
                    // vc206: the suppress-flag clear stood here;
                    // the flag is deleted with the helper.
                }
                NovaJournal.logAction("Turned $kind $onWord from chat", if (r.startsWith("OK")) "done" else "failed")
                settleStep(step, r.startsWith("OK"), r)
                // vc106: a BLOCKED result settles with the
                // pivot appended (toggleSettleNote — the wall
                // string verbatim first, the offers
                // evidence-gated); an OK string is untouched.
                // BLOCKER LOG (Build 91): a LOG ONLY toggle
                // wall settles as "" inside toggleSettleNote
                // (already recorded there) — post nothing.
                val toggleNote = toggleSettleNote(kind, onWord, r)
                if (toggleNote.isNotEmpty()) NovaChat.noteWithIdleSteps(toggleNote)
            }.start()
            return true
        }

        return false
    }

    // vc83: dayRange + renderCalendar stood here until vc83 —
    // removed with the device-calendar legs they served
    // (NovaCalendarDoor carries its own copies for the
    // re-homed "phone calendar" legs).

    /**
     * Parse the bridge's notification list into items.
     *
     * vc73 fix (Audit A §1.3): the producer's ACTUAL shape is
     * a bare JSONArray string — NovaNotificationListener
     * .activeJson() builds a JSONArray of
     * {key, pkg, title, text, when, canReply, canDismiss} and
     * NovaBridge.listNotifications() returns it directly (or a
     * "BLOCKED: …" protocol string when access is off). The
     * old parser fed that string to JSONObject(...) and looked
     * for a "notifications"/"items" array inside it, which
     * threw on every real payload, so the by-number doors
     * always saw an empty list. Parse the bare array first;
     * keep the wrapped-object shape as a fallback for any
     * caller that ever wraps it, and let a BLOCKED: string
     * settle to empty (renderNotifications names the access
     * possibility, as before).
     */
    private fun notificationItems(json: String): List<JSONObject> {
        val s = json.trim()
        try {
            val arr = JSONArray(s)
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } catch (e: Exception) {
            // Not a bare array — try the wrapped shape below.
        }
        return try {
            val o = JSONObject(s)
            val arr = o.optJSONArray("notifications") ?: o.optJSONArray("items") ?: JSONArray()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * vc92 Lane K (audit E-F5 remainder; owner Fix 10,
     * 2026-11-19): the empty-notifications line, told
     * exactly. The old line — "No notifications right now
     * (or notification access is off)" — conflated an empty
     * shade with a permission wall. The two states are told
     * apart here from what the code actually holds:
     * [payloadReason] is the bridge payload's own BLOCKED
     * reason when the payload was a refusal rather than a
     * list (the bridge's listNotifications returns the
     * listener's BLOCKED line verbatim when access is not
     * granted), and [accessGranted] is the notification-
     * access state read live at the door
     * (NovaNotificationListener.accessGrantedNow — the
     * system's enabled-listener read, never a cache), or
     * null when that read itself could not be made. Pure,
     * so the host fixture proves every leg's wording.
     */
    fun emptyNotificationsLine(payloadReason: String?, accessGranted: Boolean?): String = when {
        payloadReason != null ->
            "I can't read your notifications right now: $payloadReason"
        accessGranted == true ->
            "No notifications right now — notification access is on (Nova's listener is granted), and your notification shade is empty."
        accessGranted == false ->
            "No notifications reached me, and notification access is off — Nova's listener is not granted, so the shade cannot be read from here. Grant notification access for Nova, then ask me again."
        else ->
            "No notifications came back in the list I read, and I could not re-read the notification-access state just now to say whether access is on or off — ask me again in a moment."
    }

    private fun renderNotifications(json: String): String {
        val items = notificationItems(json)
        if (items.isEmpty()) {
            // vc92 Lane K (E-F5): tell the empty result and
            // the permission wall apart — a BLOCKED payload
            // carries its own reason; a real (empty) list is
            // answered against the live access read.
            val payloadReason = json.trim()
                .takeIf { it.startsWith("BLOCKED:") }
                ?.removePrefix("BLOCKED:")?.trim()
            val access = if (payloadReason == null) {
                try {
                    NovaNotificationListener.accessGrantedNow(NovaChat.appCtx)
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            return emptyNotificationsLine(payloadReason, access)
        }
        val sb = StringBuilder("${items.size} notification(s):\n")
        items.forEachIndexed { i, n ->
            // The live-shade items carry "pkg" (activeJson);
            // captured inbox records carry "app". Show
            // whichever the item actually has.
            val who = n.optString("app", "").ifEmpty { n.optString("pkg", "") }
            sb.append("\n${i + 1}. $who — ${n.optString("title", "")}${n.optString("text").takeIf { it.isNotEmpty() }?.let { ": $it" } ?: ""}")
        }
        sb.append("\nSay “dismiss notification N”, “dismiss all notifications”, or “reply to notification N: …”.")
        return sb.toString()
    }
}
