package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaSystemReset — the system reset button (owner's design,
 * 2026-11-27): "a system reset button... it never deleted no
 * documents at all — it resets everything else... to help put
 * it when I first installed... but all documents and rules
 * stay untouched."
 *
 * THE FENCE, BY CONSTRUCTION: this file is the ONLY reset
 * door, and it names ONLY the reset-list stores below. It
 * holds no reference to — and imports nothing from — the
 * never-touch side: not the laws registry, not the vault or
 * Cabinet writers, not the journal's store keys, not the
 * carried documents, not the credentials store, not the
 * auto-reply / agent-permission rule stores. A reset here is
 * a REMOVAL + RE-SEED of the named reset keys against
 * NovaStore's own first-install defaults; every other key in
 * the store is simply never named, so it cannot be reached —
 * there is no skip flag to get wrong. The settings object is
 * rebuilt from NovaStore.settingsDefaults() with ONLY the
 * named rules/manner sub-keys carried across verbatim
 * (approvals matrix, auto-reply rules, the two manner
 * switches, the owner's wall mechanics), because those
 * sub-keys are rules, not picks.
 *
 * First-install state = the values a fresh install seeds:
 * NovaStore.settingsDefaults() for settings, empty arrays /
 * the ensureTopLevelDefaults shapes for the reset root keys.
 * The reset is journalled AFTER it lands, through the
 * standing journal door — the journal stands on the
 * never-touch side, so the entry recording the reset
 * survives the reset it records. The chat confirmation rides
 * the standing surface-note door, in the shipped form.
 */
object NovaSystemResetCore {

    /** Root keys reset to first-install (removed, then the
     *  array/object ones re-seeded empty by the caller of
     *  NovaStore's defaults). Session + job state, caches and
     *  helper/direct-route state, drafts, cron run-state. */
    val RESET_ROOT_KEYS: List<String> = listOf(
        "chats", "transcript", "sideChats", "monitorSessions",
        "workshopQueue", "composerDrafts",
        "cronJobs", "cronHooks", "cronMissed", "cronPending", "cronStaleBlocked",
        "jobCards", "browserJobs",
        "presence", "presencePending",
        // AUTOMATION ENGINE (restored 2026-11-29): the
        // engine's registry is job-family state — a reset
        // clears it exactly as it clears jobs and hooks.
        "automations",
        "htmlPageStates", "htmlPageStateOrder",
        "feedsCache", "feedsVotes", "feedsSourceVotes",
        "sandbox", "linuxUi", "selfsrcUi", "greeted",
        "activeChat", "mainTitle",
        "inHandFiles", "studyGaps"
    )

    /** Reset root keys that are arrays at first install
     *  (re-seeded as empty arrays; the rest are objects or
     *  scalars whose absence IS their first-install state,
     *  re-seeded by NovaStore's own defaults where it seeds
     *  them). */
    val RESET_ARRAY_KEYS: Set<String> = setOf(
        "transcript", "sideChats", "monitorSessions", "workshopQueue"
    )

    /** Settings sub-keys that are RULES / manner switches,
     *  not picks: carried across the settings rebuild
     *  verbatim. Everything else in settings returns to
     *  NovaStore.settingsDefaults(). */
    val PRESERVED_SETTINGS_KEYS: List<String> = listOf(
        "approvals", "autoReplyRules", "selfDriveLive", "showWorkLive",
        // MERGE (screen-reset lane, 2026-11-27): the owner's
        // wall mechanics (NovaWallMechanics, Part 4 of this
        // lane) are his rules in a settings sub-key of the
        // same family — carried verbatim like the rest.
        // BLOCKER MASTER (2026-11-29): the verbatim carry
        // covers the whole record — entries, the per-blocker
        // display map AND the master piece (NovaWallMechanics'
        // "master": all-log / per-blocker / all-chat) ride
        // across a reset exactly as the display map does;
        // the master's preservation is named here explicitly.
        "wallMechanics",
        // BUILD 94 (cabinet lane, 2026-11-28): the rollback
        // auto-save rule (NovaCabinetDoors.SETTINGS_KEY —
        // his standing interval + the last-save stamp) is a
        // rule of his about her records, this family's own
        // shape: carried verbatim, so a reset never silently
        // unwrites the auto-save schedule he set.
        "rollbackAutoSave"
    )

    /** File families under the store dir the reset clears:
     *  session tool-result files only (per-session working
     *  files, NovaSessionFiles' own inventory). No other
     *  directory is named here, so no other file family can
     *  be reached through this door. */
    val RESET_FILE_DIRS: List<String> = listOf("archive/tool-results")

    const val CONFIRMATION_LINE: String =
        "System reset done — my settings, picks, jobs and sessions stand as they did when you first installed me. Your documents and your rules stand untouched, exactly as they were."

    const val JOURNAL_TEXT: String =
        "System reset ran from Settings \u203a Data controls: settings, picks, job and session state, caches and helper state returned to first-install values. Documents and rules were not touched — the reset door cannot reach them."

    /**
     * Reset [root] in place against [settingsDefaults] (the
     * store's own first-install seed). Returns the names of
     * the root keys that were present and reset. Keys not on
     * the reset list are never read or written.
     */
    fun resetRoot(root: JSONObject, settingsDefaults: JSONObject): List<String> {
        val reset = ArrayList<String>()
        // Settings: rebuild from the first-install seed,
        // carrying only the named rules/manner sub-keys.
        val oldSettings = root.optJSONObject("settings")
        val fresh = JSONObject(settingsDefaults.toString())
        if (oldSettings != null) {
            for (k in PRESERVED_SETTINGS_KEYS) {
                if (oldSettings.has(k) && !oldSettings.isNull(k)) {
                    fresh.put(k, oldSettings.get(k))
                }
            }
        }
        root.put("settings", fresh)
        reset.add("settings")
        for (k in RESET_ROOT_KEYS) {
            if (root.has(k)) reset.add(k)
            root.remove(k)
        }
        for (k in RESET_ARRAY_KEYS) root.put(k, JSONArray())
        root.put("activeChat", "main")
        root.put("mainTitle", "")
        root.put("sandbox", JSONObject().put("projects", JSONArray()).put("sites", JSONArray()).put("nextId", 1))
        root.put("linuxUi", JSONObject())
        root.put("selfsrcUi", JSONObject())
        root.put("greeted", JSONObject())
        return reset
    }

    /** Clear ONLY the named reset file families under
     *  [storeDir]. Returns how many files were removed. */
    fun resetFiles(storeDir: File): Int {
        var removed = 0
        for (rel in RESET_FILE_DIRS) {
            val dir = File(storeDir, rel)
            if (!dir.isDirectory) continue
            dir.walkBottomUp().forEach { f -> if (f.isFile) removed++ }
            dir.deleteRecursively()
        }
        return removed
    }
}

object NovaSystemReset {

    /** Run the reset on the loaded store: re-seed, clear the
     *  named session files, save, journal (after the save, on
     *  the never-touch side), and confirm in chat. */
    fun runReset(): Boolean {
        return try {
            val root = NovaStore.store()
            NovaSystemResetCore.resetRoot(root, NovaStore.settingsDefaults())
            NovaStore.currentFile()?.parentFile?.let { NovaSystemResetCore.resetFiles(it) }
            NovaStore.saveNow()
            NovaJournal.write("system", "reset", NovaSystemResetCore.JOURNAL_TEXT)
            NovaJournal.logAction("System reset", "done")
            NovaChat.surfaceNote(NovaSystemResetCore.CONFIRMATION_LINE)
            true
        } catch (e: Exception) {
            false
        }
    }
}
