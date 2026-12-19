package com.nova.agent

import org.json.JSONObject

/**
 * NovaWallMechanics — HIS WALL MECHANICS (owner design settled
 * 2026-11-27 07:37 EST; count corrected 07:40 EST: "It's not 5
 * — it's whatever many blockers she has, I can change it to
 * what I want").
 *
 * When Nova hits a wall, she today works it the built-in
 * generic way (the vc106 pivot road: name the wall in one line,
 * read/search what he gave her, offer the alternatives her
 * documents back). For EACH blocker, the owner can write his
 * own mechanics in his own words; a written entry REPLACES that
 * blocker's generic approach — steering, followed in her own
 * words, NOT a verbatim script she recites. Replacement is
 * per-blocker, never all-or-nothing: an entry he has not
 * written keeps that blocker's generic approach, untouched.
 *
 * THE STORE: ONE ENTRY PER BLOCKER, keyed by the blocker's
 * stable id in [BLOCKERS] — the census of every blocker that
 * takes a generic approach (the NovaPivot reality table's
 * walls, plus the NovaTurnWall kinds that settle canned and
 * never pivot). The store is seeded from the census: every
 * censused blocker stands as an entry, its text empty by
 * default. A future blocker that appears in code without an
 * entry keeps its generic approach; it gets an entry by being
 * added to [BLOCKERS] when the next census is taken.
 *
 * This store is HIS RULES, and it lives on the RULES SIDE of
 * the house, in the same store family as the other rules
 * stores: a settings object in NovaStore under [STORE_KEY],
 * exactly where NovaGate's approvals matrix (settings
 * "approvals", read through NovaStore.settings()) and
 * NovaAutoReply's rules (settings "autoReplyRules") live, and
 * beside NovaLawsRegistry's laws in the same store file. A
 * system reset must leave this store standing untouched — it
 * is a rules-family store, never chat state, never a cache.
 *
 * THE WALL'S FACTS NEVER CHANGE: the wall itself is still
 * named honestly in one line — his mechanics govern how she
 * works and answers it, not whether she reports it. The
 * generic built-ins stay in the code as the fallback for every
 * unwritten entry.
 *
 * EDITS ARE JOURNALLED: every entry write goes through
 * [saveEntry], which writes through NovaStore and records the
 * edit in NovaJournal in the standing form (kind
 * "wall-mechanics", the blocker id as stage, the act named —
 * his text itself is not copied into the journal line).
 *
 * THE DISPLAY CHOICE (legacy): earlier builds stored per-
 * blocker and master display preferences in this record.
 * They remain readable for compatibility, but this build
 * routes blocker events to the log only, regardless of those
 * saved values. The record remains reset-safe as a rules key.
 *
 * Legacy display and master fields stay stored for backward
 * compatibility. Neither field can enable chat narration.
 */
object NovaWallMechanics {

    /** The settings key — the rules-side home (see header). */
    const val STORE_KEY: String = "wallMechanics"

    /** Display choice: the wall lands in the blocker log only
     *  (the default for every blocker). */
    const val DISPLAY_LOG: String = "log"

    /** Legacy display value retained for reading old settings. */
    const val DISPLAY_CHAT: String = "chat"

    /** Master position: EVERY blocker's walls land in the
     *  blocker log only, whatever its own toggle says. */
    const val MASTER_ALL_LOG: String = "all-log"

    /** Master position (THE DEFAULT): each blocker's own
     *  display choice rules — shipped behaviour, unchanged. */
    const val MASTER_PER_BLOCKER: String = "per-blocker"

    /** Master position: EVERY blocker's walls narrate in
     *  chat, whatever its own toggle says. */
    const val MASTER_ALL_CHAT: String = "all-chat"

    /** The master's three positions, in the order the
     *  Permissions card offers them. */
    val MASTER_MODES: List<String> = listOf(MASTER_ALL_LOG, MASTER_PER_BLOCKER, MASTER_ALL_CHAT)

    /** One censused blocker: its stable id, its plain-words
     *  name for the Settings list, and where its generic lives. */
    data class Blocker(val id: String, val name: String, val genericHome: String)

    /**
     * THE CENSUS — every blocker that today takes a generic
     * approach. The first nineteen are NovaPivot's reality-table
     * walls (the vc106 pivot road: NovaPivot.compose on the door
     * road, NovaTurnWall.pivotDirective on the model road). The
     * last four are NovaTurnWall kinds whose generic is the
     * canned reportFor line (they never pivot: setting-up and
     * no-answer clear with time, approval-refused is his own
     * refusal, and blocked-generic is a BLOCKED result naming
     * no reality-table row).
     *
     * BUILD 95 (owner order 2026-11-28): twenty PROGRAM-SYSTEM
     * blockers join the census after blocked-generic, in the
     * same canned family — each is one program system's named
     * wall (check-ins, the speaker road, the Whisper ear,
     * export, auto-reply, the mail road, scheduled jobs,
     * reminders, browser jobs, self-drive, rollback auto-save,
     * connectors, video jobs, big download, update, picture
     * generation, delivery, notification posting, a damaged
     * Linux, the hands bridge). Their generic is their kind's
     * canned reportFor line; they never pivot; their hits are
     * recorded by the systems themselves at their failure
     * funnels through NovaBlockerLog.programHit. The standing
     * twenty-three are untouched, in their standing order —
     * the program systems stand after them in the tab, as
     * his screenshot correction named them: program systems,
     * in the same row form as the ones already there.
     */
    val BLOCKERS: List<Blocker> = listOf(
        Blocker("linux-not-set-up", "Linux not set up", "NovaPivot row LINUX_NOT_SET_UP; NovaTurnWall kind linux-not-set-up"),
        Blocker("linux-setup-failed", "Linux setup failed", "NovaPivot row LINUX_SETUP_FAILED; NovaTurnWall kind linux-setup-failed"),
        Blocker("linux-engine-killed", "Linux engine killed mid-job", "NovaPivot row LINUX_ENGINE_KILLED; NovaTurnWall kind linux-engine-killed"),
        Blocker("toggle-blocked-helper-down", "Toggle blocked — direct route not tried", "NovaPivot row TOGGLE_BLOCKED_HELPER_DOWN (door road + BLOCKED results)"),
        Blocker("toggle-blocked", "Toggle blocked — direct route tried", "NovaPivot row TOGGLE_BLOCKED (door road + BLOCKED results)"),
        Blocker("hands-off", "Hands off (accessibility)", "NovaPivot row HANDS_OFF; NovaTurnWall kinds accessibility-off / hands-unbound"),
        Blocker("permission-denied", "Permission denied", "NovaPivot row PERMISSION_DENIED; NovaTurnWall kinds permission-denied / permission-not-granted"),
        Blocker("connection-scan-fail", "Connection scan failed", "NovaPivot row CONNECTION_SCAN_FAIL"),
        Blocker("connection-not-implemented", "Connection not implemented", "NovaPivot row CONNECTION_NOT_IMPLEMENTED (no alternative; nearest true thing)"),
        Blocker("connection-no-road", "Connection — no road", "NovaPivot row CONNECTION_NO_ROAD (no alternative; nearest true thing)"),
        Blocker("dictation-absent", "Dictation absent on this phone", "NovaPivot row DICTATION_ABSENT (no alternative; nearest true thing)"),
        Blocker("screenshot-unsupported", "Screenshot unsupported (below Android 11)", "NovaPivot row SCREENSHOT_UNSUPPORTED (no alternative; nearest true thing)"),
        Blocker("flashlight-absent", "No flashlight on this phone", "NovaPivot row FLASHLIGHT_ABSENT (no alternative; nearest true thing)"),
        Blocker("helper-down", "Direct route (helper) down at a permission wall", "NovaPivot row HELPER_DOWN"),
        Blocker("grant-refused-by-platform", "Grant refused by the platform", "NovaPivot row GRANT_REFUSED_BY_PLATFORM"),
        Blocker("granted-but-unreadable", "Granted but still unreadable", "NovaPivot row GRANTED_BUT_UNREADABLE"),
        Blocker("image-no-route", "Picture road — router cannot run", "NovaPivot row IMAGE_NO_ROUTE; NovaTurnWall kind image-no-route"),
        Blocker("repo-unreachable", "Repo clone unreachable", "NovaPivot row REPO_UNREACHABLE (no alternative; nearest true thing)"),
        Blocker("repo-network", "Repo clone stopped by the network", "NovaPivot row REPO_NETWORK"),
        Blocker("linux-setting-up", "Linux setting up", "NovaTurnWall kind linux-setting-up — canned reportFor line, never pivots"),
        Blocker("linux-no-answer", "Linux not answering", "NovaTurnWall kind linux-no-answer — canned reportFor line, never pivots"),
        Blocker("approval-refused", "Approval refused / set to Never", "NovaTurnWall kind approval-refused — canned reportFor line, never pivoted around"),
        Blocker("blocked-generic", "Blocked — no named road", "NovaTurnWall kind blocked with no reality-table row — canned reportFor line"),
        // BUILD 95: the program systems (see the census header).
        Blocker("check-in-not-landed", "Check-in never landed", "NovaTurnWall kind check-in-not-landed — canned reportFor line, never pivots; program road: NovaPresence fire path"),
        Blocker("speaker-road-down", "Speaker road down", "NovaTurnWall kind speaker-road-down — canned reportFor line, never pivots; program road: NovaElevenLabs speak road"),
        Blocker("whisper-not-ready", "Whisper ear not ready", "NovaTurnWall kind whisper-not-ready — canned reportFor line, never pivots; program road: NovaMainActivity dictation / NovaVoiceStack hear leg"),
        Blocker("export-failed", "Export failed", "NovaTurnWall kind export-failed — canned reportFor line, never pivots; program road: NovaExportAll"),
        Blocker("auto-reply-failed", "Auto-reply didn't send", "NovaTurnWall kind auto-reply-failed — canned reportFor line, never pivots; program road: NovaAutoReply runDecision"),
        Blocker("mail-not-sent", "Mail didn't send", "NovaTurnWall kind mail-not-sent — canned reportFor line, never pivots; program road: the former mail send seam (sign-in code + support mail)"),
        Blocker("job-not-run", "Scheduled job didn't run", "NovaTurnWall kind job-not-run — canned reportFor line, never pivots; program road: NovaCron arm / missed / start-refused"),
        Blocker("reminder-not-shown", "Reminder didn't show", "NovaTurnWall kind reminder-not-shown — canned reportFor line, never pivots; program road: NovaReminderReceiver notify"),
        Blocker("browser-job-blocked", "Browser job blocked", "NovaTurnWall kind browser-job-blocked — canned reportFor line, never pivots; program road: NovaBrowserJob settle"),
        Blocker("self-drive-blocked", "Self-drive blocked", "NovaTurnWall kind self-drive-blocked — canned reportFor line, never pivots; program road: NovaSelfDrive drive loop"),
        Blocker("rollback-save-failed", "Rollback save didn't happen", "NovaTurnWall kind rollback-save-failed — canned reportFor line, never pivots; program road: NovaRollbackAutoSave / NovaCabinetDoors auto-save"),
        Blocker("connector-down", "Connector not connected", "NovaTurnWall kind connector-down — canned reportFor line, never pivots; program road: NovaConnectorTools not-connected refusal"),
        Blocker("video-job-stuck", "Video job stuck waiting", "NovaTurnWall kind video-job-stuck — canned reportFor line, never pivots; program road: NovaVideoJobs blocked state"),
        Blocker("download-failed", "Big download failed", "NovaTurnWall kind download-failed — canned reportFor line, never pivots; program road: NovaBigDownload"),
        Blocker("update-failed", "Update didn't land", "NovaTurnWall kind update-failed — canned reportFor line, never pivots; program road: NovaUpdate"),
        Blocker("image-gen-failed", "Picture generation failed", "NovaTurnWall kind image-gen-failed — canned reportFor line, never pivots; program road: NovaImage generate"),
        Blocker("delivery-failed", "Delivery didn't go out", "NovaTurnWall kind delivery-failed — canned reportFor line, never pivots; program road: NovaDeliver publish"),
        Blocker("notification-not-posted", "Notification didn't post", "NovaTurnWall kind notification-not-posted — canned reportFor line, never pivots; program road: NovaNotify post"),
        Blocker("linux-damaged", "Linux damaged", "NovaTurnWall kind linux-damaged — canned reportFor line, never pivots; program road: NovaLinux submit refusal (damaged / bash missing)"),
        Blocker("hands-bridge-down", "Hands bridge not ready", "NovaTurnWall kind hands-bridge-down — canned reportFor line, never pivots; program road: NovaPhoneTools noBridge")
    )

    val BLOCKER_IDS: List<String> = BLOCKERS.map { it.id }

    fun blocker(id: String): Blocker? = BLOCKERS.firstOrNull { it.id == id }

    /** The blocker id a NovaPivot reality-table wall keys under. */
    fun blockerIdForWall(wall: NovaPivot.Wall): String = when (wall) {
        NovaPivot.Wall.LINUX_NOT_SET_UP -> "linux-not-set-up"
        NovaPivot.Wall.LINUX_SETUP_FAILED -> "linux-setup-failed"
        NovaPivot.Wall.LINUX_ENGINE_KILLED -> "linux-engine-killed"
        NovaPivot.Wall.TOGGLE_BLOCKED_HELPER_DOWN -> "toggle-blocked-helper-down"
        NovaPivot.Wall.TOGGLE_BLOCKED -> "toggle-blocked"
        NovaPivot.Wall.HANDS_OFF -> "hands-off"
        NovaPivot.Wall.PERMISSION_DENIED -> "permission-denied"
        NovaPivot.Wall.CONNECTION_SCAN_FAIL -> "connection-scan-fail"
        NovaPivot.Wall.CONNECTION_NOT_IMPLEMENTED -> "connection-not-implemented"
        NovaPivot.Wall.CONNECTION_NO_ROAD -> "connection-no-road"
        NovaPivot.Wall.DICTATION_ABSENT -> "dictation-absent"
        NovaPivot.Wall.SCREENSHOT_UNSUPPORTED -> "screenshot-unsupported"
        NovaPivot.Wall.FLASHLIGHT_ABSENT -> "flashlight-absent"
        NovaPivot.Wall.HELPER_DOWN -> "helper-down"
        NovaPivot.Wall.GRANT_REFUSED_BY_PLATFORM -> "grant-refused-by-platform"
        NovaPivot.Wall.GRANTED_BUT_UNREADABLE -> "granted-but-unreadable"
        NovaPivot.Wall.IMAGE_NO_ROUTE -> "image-no-route"
        NovaPivot.Wall.REPO_UNREACHABLE -> "repo-unreachable"
        NovaPivot.Wall.REPO_NETWORK -> "repo-network"
    }

    /** The blocker id a NovaTurnWall kind keys under, given the
     *  reality-table wall it mapped to (null when it mapped to
     *  none — the canned-report kinds key on their own id). */
    fun blockerIdForKind(kind: String, wall: NovaPivot.Wall?): String {
        if (wall != null) return blockerIdForWall(wall)
        return when (kind) {
            NovaTurnWall.LINUX_SETTING_UP -> "linux-setting-up"
            NovaTurnWall.LINUX_NO_ANSWER -> "linux-no-answer"
            NovaTurnWall.APPROVAL_REFUSED -> "approval-refused"
            NovaTurnWall.ACCESSIBILITY_OFF, NovaTurnWall.HANDS_UNBOUND -> "hands-off"
            NovaTurnWall.PERMISSION_DENIED, NovaTurnWall.PERMISSION_NOT_GRANTED -> "permission-denied"
            NovaTurnWall.LINUX_NOT_SET_UP -> "linux-not-set-up"
            NovaTurnWall.LINUX_SETUP_FAILED -> "linux-setup-failed"
            NovaTurnWall.LINUX_ENGINE_KILLED -> "linux-engine-killed"
            NovaTurnWall.IMAGE_NO_ROUTE -> "image-no-route"
            // BUILD 95: the program-system kinds key to their
            // own census ids (their hits resolve directly at
            // their funnels; these legs keep the census lookup
            // whole for any road that classifies to them).
            NovaTurnWall.CHECK_IN_NOT_LANDED -> "check-in-not-landed"
            NovaTurnWall.SPEAKER_ROAD_DOWN -> "speaker-road-down"
            NovaTurnWall.WHISPER_NOT_READY -> "whisper-not-ready"
            NovaTurnWall.EXPORT_FAILED -> "export-failed"
            NovaTurnWall.AUTO_REPLY_FAILED -> "auto-reply-failed"
            NovaTurnWall.MAIL_NOT_SENT -> "mail-not-sent"
            NovaTurnWall.JOB_NOT_RUN -> "job-not-run"
            NovaTurnWall.REMINDER_NOT_SHOWN -> "reminder-not-shown"
            NovaTurnWall.BROWSER_JOB_BLOCKED -> "browser-job-blocked"
            NovaTurnWall.SELF_DRIVE_BLOCKED -> "self-drive-blocked"
            NovaTurnWall.ROLLBACK_SAVE_FAILED -> "rollback-save-failed"
            NovaTurnWall.CONNECTOR_DOWN -> "connector-down"
            NovaTurnWall.VIDEO_JOB_STUCK -> "video-job-stuck"
            NovaTurnWall.DOWNLOAD_FAILED -> "download-failed"
            NovaTurnWall.UPDATE_FAILED -> "update-failed"
            NovaTurnWall.IMAGE_GEN_FAILED -> "image-gen-failed"
            NovaTurnWall.DELIVERY_FAILED -> "delivery-failed"
            NovaTurnWall.NOTIFICATION_NOT_POSTED -> "notification-not-posted"
            NovaTurnWall.LINUX_DAMAGED -> "linux-damaged"
            NovaTurnWall.HANDS_BRIDGE_DOWN -> "hands-bridge-down"
            else -> "blocked-generic"
        }
    }

    // ---------- pure record access (host-fixture provable) ----------

    /** All entries from a stored record: every censused blocker
     *  stands as a key, blank where he has not written. Unknown
     *  ids in the record are dropped — the census is the list. */
    fun entriesFromJson(obj: JSONObject?): Map<String, String> {
        val stored = obj?.optJSONObject("entries")
        val out = LinkedHashMap<String, String>()
        for (id in BLOCKER_IDS) out[id] = stored?.optString(id, "") ?: ""
        return out
    }

    /** The stored record for [entries]. */
    fun entriesToJson(entries: Map<String, String>): JSONObject {
        val inner = JSONObject()
        for (id in BLOCKER_IDS) inner.put(id, entries[id] ?: "")
        return JSONObject().put("entries", inner)
    }

    /** His text for one blocker, or "" when unwritten/unknown. */
    fun textFor(entries: Map<String, String>, blockerId: String): String =
        entries[blockerId]?.trim() ?: ""

    /** Whether he has written an entry for [blockerId]. */
    fun isWritten(entries: Map<String, String>, blockerId: String): Boolean =
        textFor(entries, blockerId).isNotEmpty()

    fun writtenCount(entries: Map<String, String>): Int =
        BLOCKER_IDS.count { isWritten(entries, it) }

    /** [entries] with one blocker's text written in — pure. */
    fun withEntry(entries: Map<String, String>, blockerId: String, text: String): Map<String, String> {
        if (blocker(blockerId) == null) return entries
        val out = LinkedHashMap(entries)
        out[blockerId] = text
        return out
    }

    // ---------- the display choice (pure record access) ----------

    /** Every censused blocker's display mode from a stored
     *  record: [DISPLAY_CHAT] only where the record's "display"
     *  piece names that blocker "chat"; [DISPLAY_LOG] for
     *  everything else — absence is the default, and any value
     *  other than "chat" reads as "log". Unknown ids in the
     *  record are dropped — the census is the list. */
    fun displayFromJson(obj: JSONObject?): Map<String, String> {
        val stored = obj?.optJSONObject("display")
        val out = LinkedHashMap<String, String>()
        for (id in BLOCKER_IDS) {
            out[id] = if (stored?.optString(id, "") == DISPLAY_CHAT) DISPLAY_CHAT else DISPLAY_LOG
        }
        return out
    }

    /** The "display" piece of the stored record for [display]:
     *  an object holding ONLY the ids whose mode is "chat" —
     *  non-default values only, so an all-default choice set
     *  writes as an empty object (stable record shape). */
    fun displayToJson(display: Map<String, String>): JSONObject {
        val inner = JSONObject()
        for (id in BLOCKER_IDS) {
            if (display[id] == DISPLAY_CHAT) inner.put(id, DISPLAY_CHAT)
        }
        return inner
    }

    /** One blocker's display mode: [DISPLAY_CHAT] or
     *  [DISPLAY_LOG] (the default — also for unknown ids and
     *  any value other than "chat"). */
    fun modeFor(display: Map<String, String>, blockerId: String): String =
        if (display[blockerId] == DISPLAY_CHAT) DISPLAY_CHAT else DISPLAY_LOG

    /** Legacy compatibility seam. Blockers are now log-only. */
    fun showsInChat(display: Map<String, String>, blockerId: String): Boolean =
        false

    // ---------- the master (pure record access) ----------

    /** The record's master position: one of [MASTER_MODES];
     *  an absent piece (every record written before the
     *  master existed), an unreadable record, or any other
     *  value reads as [MASTER_PER_BLOCKER] — the default
     *  never resolves toward chat on its own. */
    fun masterFromJson(obj: JSONObject?): String {
        val m = obj?.optString("master", "") ?: ""
        return if (m in MASTER_MODES) m else MASTER_PER_BLOCKER
    }

    /** Legacy resolution seam. Keep the raw preference record
     *  intact, but resolve every blocker to log-only. */
    fun resolveDisplay(master: String, display: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (id in BLOCKER_IDS) out[id] = DISPLAY_LOG
        return out
    }

    /** Legacy compatibility seam. Every blocker resolves to log-only. */
    fun resolvedModeFor(master: String, display: Map<String, String>, blockerId: String): String =
        DISPLAY_LOG

    /** Legacy compatibility seam. Blockers are now log-only. */
    fun resolvedShowsInChat(master: String, display: Map<String, String>, blockerId: String): Boolean =
        false

    /** A stored record's RESOLVED display map: its master
     *  applied to its per-blocker piece, in one read. This
     *  is the map the narration roads load. */
    fun resolvedDisplayFromJson(obj: JSONObject?): Map<String, String> =
        resolveDisplay(masterFromJson(obj), displayFromJson(obj))

    /** [display] with one blocker's mode set — pure. An
     *  unknown id returns the input unchanged; any mode other
     *  than "chat" settles as the default "log". */
    fun withDisplay(display: Map<String, String>, blockerId: String, mode: String): Map<String, String> {
        if (blocker(blockerId) == null) return display
        val out = LinkedHashMap<String, String>()
        for (id in BLOCKER_IDS) out[id] = modeFor(display, id)
        out[blockerId] = if (mode == DISPLAY_CHAT) DISPLAY_CHAT else DISPLAY_LOG
        return out
    }

    // ---------- the steering (the one composition seam) ----------

    /**
     * His steering for ONE blocker, or null when that blocker
     * has no written entry (its generic then stands, untouched).
     * The text enters the blocked turn's instructions as his
     * mechanics for that blocker — to be followed in her own
     * words, never recited as a script, and never pasted into
     * her visible answer.
     */
    fun steeringFor(blockerId: String, entries: Map<String, String>): String? {
        val text = textFor(entries, blockerId)
        if (text.isEmpty()) return null
        val name = blocker(blockerId)?.name ?: blockerId
        return "His wall mechanics for this blocker ($name), in his words — follow them in my own words, " +
            "never recite them as a script: “$text” These mechanics REPLACE the generic pivot duty for this " +
            "blocker. The wall itself is still named honestly in one line — his mechanics govern how I work " +
            "and answer the wall, not whether I report it."
    }

    // ---------- the generic sayings (the pad's original text) ----------

    /** The NovaPivot wall a blocker id keys from, or null for
     *  the canned-report kinds. */
    fun wallForBlocker(blockerId: String): NovaPivot.Wall? =
        NovaPivot.Wall.values().firstOrNull { blockerIdForWall(it) == blockerId }

    /** The NovaTurnWall kind a canned-report blocker keys from. */
    fun kindForBlocker(blockerId: String): String? = when (blockerId) {
        "linux-setting-up" -> NovaTurnWall.LINUX_SETTING_UP
        "linux-no-answer" -> NovaTurnWall.LINUX_NO_ANSWER
        "approval-refused" -> NovaTurnWall.APPROVAL_REFUSED
        "blocked-generic" -> NovaTurnWall.BLOCKED
        // BUILD 95: the program-system blockers key from their
        // own kinds, so genericFor reads each one's canned
        // reportFor line as its original saying.
        "check-in-not-landed" -> NovaTurnWall.CHECK_IN_NOT_LANDED
        "speaker-road-down" -> NovaTurnWall.SPEAKER_ROAD_DOWN
        "whisper-not-ready" -> NovaTurnWall.WHISPER_NOT_READY
        "export-failed" -> NovaTurnWall.EXPORT_FAILED
        "auto-reply-failed" -> NovaTurnWall.AUTO_REPLY_FAILED
        "mail-not-sent" -> NovaTurnWall.MAIL_NOT_SENT
        "job-not-run" -> NovaTurnWall.JOB_NOT_RUN
        "reminder-not-shown" -> NovaTurnWall.REMINDER_NOT_SHOWN
        "browser-job-blocked" -> NovaTurnWall.BROWSER_JOB_BLOCKED
        "self-drive-blocked" -> NovaTurnWall.SELF_DRIVE_BLOCKED
        "rollback-save-failed" -> NovaTurnWall.ROLLBACK_SAVE_FAILED
        "connector-down" -> NovaTurnWall.CONNECTOR_DOWN
        "video-job-stuck" -> NovaTurnWall.VIDEO_JOB_STUCK
        "download-failed" -> NovaTurnWall.DOWNLOAD_FAILED
        "update-failed" -> NovaTurnWall.UPDATE_FAILED
        "image-gen-failed" -> NovaTurnWall.IMAGE_GEN_FAILED
        "delivery-failed" -> NovaTurnWall.DELIVERY_FAILED
        "notification-not-posted" -> NovaTurnWall.NOTIFICATION_NOT_POSTED
        "linux-damaged" -> NovaTurnWall.LINUX_DAMAGED
        "hands-bridge-down" -> NovaTurnWall.HANDS_BRIDGE_DOWN
        else -> null
    }

    /**
     * THE ORIGINAL SAYING for a blocker — its built-in generic
     * wording, as the pad's RESET restores it: for a pivot-road
     * blocker, the generic pivot form (the wall named, what he
     * gave her read, and the reality table's own alternatives —
     * or, for a NONE row, the plain no-road form with its
     * nearest true thing); for a canned kind, its reportFor
     * line verbatim. This is the wording that stands whenever
     * no entry is written, and the wording DELETE falls back to.
     */
    fun genericFor(blockerId: String): String {
        val wall = wallForBlocker(blockerId)
        if (wall != null) {
            val alts = NovaPivot.alternativesFor(wall)
            return if (alts.isNotEmpty()) {
                NovaPivot.compose("The wall, named in one line.", null, alts)
            } else {
                NovaPivot.compose(
                    "The wall, named in one line.", null, alts,
                    NovaPivot.nearestTrueThingFor(wall)
                )
            }
        }
        val kind = kindForBlocker(blockerId)
        if (kind != null) return NovaTurnWall.reportFor(kind)
        return ""
    }

    /** What the pad shows for a blocker: his written mechanics
     *  when he has written them, the original saying until then. */
    fun padTextFor(blockerId: String, entries: Map<String, String>): String {
        val written = textFor(entries, blockerId)
        return if (written.isNotEmpty()) written else genericFor(blockerId)
    }

    /** Whether the pad is showing his version (vs the original). */
    fun padIsHis(blockerId: String, entries: Map<String, String>): Boolean =
        isWritten(entries, blockerId)

    // ---------- the store (rules side: NovaStore settings) ----------

    /** Every censused blocker's entry as it stands. Empty by default. */
    fun loadEntries(): Map<String, String> = try {
        entriesFromJson(NovaStore.settings().optJSONObject(STORE_KEY))
    } catch (e: Exception) {
        entriesFromJson(null)
    }

    /** Every censused blocker's display mode as it stands.
     *  Log-only by default — an unreadable record reads as
     *  all-default, never as show-in-chat. */
    fun loadDisplay(): Map<String, String> = try {
        displayFromJson(NovaStore.settings().optJSONObject(STORE_KEY))
    } catch (e: Exception) {
        displayFromJson(null)
    }

    /** The master position as it stands. Per-blocker by
     *  default — an unreadable record reads as the default,
     *  never as all-chat. */
    fun loadMaster(): String = try {
        masterFromJson(NovaStore.settings().optJSONObject(STORE_KEY))
    } catch (e: Exception) {
        MASTER_PER_BLOCKER
    }

    /** Returns an all-log map for compatibility. Saved legacy
     *  display and master values remain untouched. */
    fun loadResolvedDisplay(): Map<String, String> = try {
        resolveDisplay(MASTER_ALL_LOG, displayFromJson(NovaStore.settings().optJSONObject(STORE_KEY)))
    } catch (e: Exception) {
        resolveDisplay(MASTER_ALL_LOG, displayFromJson(null))
    }

    /** Legacy compatibility seam. Blockers are now log-only. */
    fun showsInChatNow(blockerId: String): Boolean =
        resolvedShowsInChat(loadMaster(), loadDisplay(), blockerId)

    /** The ONE record writer: the full [STORE_KEY] record —
     *  {"entries": ..., "display": ..., "master": ...} —
     *  composed whole and written in a single put, so an
     *  entry write can never drop his display choices and a
     *  display write can never drop his entries. The display
     *  piece is always present (an empty object when every
     *  choice is the default), so the record's shape is
     *  stable. The two-arg form carries the standing master
     *  through untouched — only [saveMaster] ever moves it. */
    private fun writeRecord(entries: Map<String, String>, display: Map<String, String>) {
        writeRecord(entries, display, loadMaster())
    }

    private fun writeRecord(entries: Map<String, String>, display: Map<String, String>, master: String) {
        val record = JSONObject()
            .put("entries", entriesToJson(entries).optJSONObject("entries") ?: JSONObject())
            .put("display", displayToJson(display))
            .put("master", if (master in MASTER_MODES) master else MASTER_PER_BLOCKER)
        NovaStore.settings().put(STORE_KEY, record)
        NovaStore.saveNow()
    }

    /**
     * THE WRITER both editing doors use: write one blocker's
     * entry through the store and journal the edit in the
     * standing form. The journal line names the act and the
     * blocker; his text is not copied into it (the gate's
     * journal labels obey the same rule). His display choices
     * ride along untouched — [writeRecord] writes the whole
     * record, entries and display together.
     */
    fun saveEntry(blockerId: String, text: String) {
        val b = blocker(blockerId) ?: return
        try {
            val next = withEntry(loadEntries(), blockerId, text)
            writeRecord(next, loadDisplay())
            NovaJournal.write(
                "wall-mechanics", blockerId,
                if (text.isBlank()) {
                    "His wall mechanics for ${b.name} cleared — that blocker falls back to its built-in generic way."
                } else {
                    "His wall mechanics for ${b.name} written — that blocker now steers how she works its wall."
                }
            )
        } catch (e: Exception) {
            // A failed save shows on the next live read; never faked.
        }
    }

    /**
     * LEGACY DISPLAY WRITER: set one blocker's old display
     * preference through
     * the store and journal the choice in the standing form
     * (kind "wall-mechanics", the blocker id as stage, the act
     * named in plain words). His entries ride along untouched
     * — [writeRecord] writes the whole record.
     */
    fun saveDisplayMode(blockerId: String, mode: String) {
        val b = blocker(blockerId) ?: return
        try {
            val next = withDisplay(loadDisplay(), blockerId, mode)
            writeRecord(loadEntries(), next)
            NovaJournal.write(
                "wall-mechanics", blockerId,
                if (modeFor(next, blockerId) == DISPLAY_CHAT) {
                    "Legacy display preference for ${b.name} saved; blocker events remain log-only."
                } else {
                    "His display choice for ${b.name}: log only — that blocker's walls land in the blocker log and stay out of chat."
                }
            )
        } catch (e: Exception) {
            // A failed save shows on the next live read; never faked.
        }
    }

    /**
     * THE MASTER WRITER the Settings › Permissions card
     * uses: set the master position through the store and
     * journal the change in the standing form (kind
     * "wall-mechanics", stage "master", the act named in
     * plain words). His entries and his per-blocker display
     * choices ride along untouched — [writeRecord] writes
     * the whole record, and the master never rewrites the
     * per-blocker map it overrides. An unknown mode settles
     * as the default, per-blocker.
     */
    fun saveMaster(mode: String) {
        val settled = if (mode in MASTER_MODES) mode else MASTER_PER_BLOCKER
        try {
            writeRecord(loadEntries(), loadDisplay(), settled)
            NovaJournal.write(
                "wall-mechanics", "master",
                when (settled) {
                    MASTER_ALL_LOG ->
                        "His blocker master: all log only — every blocker's walls land in the blocker log and stay out of chat, whatever the per-blocker toggles say."
                    MASTER_ALL_CHAT ->
                        "His blocker master: all in chat — every blocker's walls narrate in chat and land in the blocker log, whatever the per-blocker toggles say."
                    else ->
                        "His blocker master: per-blocker — each blocker's own Show in chat toggle rules its walls again."
                }
            )
        } catch (e: Exception) {
            // A failed save shows on the next live read; never faked.
        }
    }

    // ---------- the chat door (the auto-reply doors' idiom) ----------

    sealed class ChatCommand {
        data class SetEntry(val blockerId: String, val text: String) : ChatCommand()
        data class ClearEntry(val blockerId: String) : ChatCommand()
        object Status : ChatCommand()
        object None : ChatCommand()
    }

    /**
     * The chat grammar, narrow by shape like the auto-reply
     * doors': "wall mechanics <blocker-id>: <his words>" writes
     * that blocker's entry, "wall mechanics <blocker-id>: clear"
     * clears it, "wall mechanics" alone reads the standing
     * state. Anything else is None and falls through untouched.
     */
    fun parseChatCommand(raw: String): ChatCommand {
        val t = raw.trim()
        val low = t.lowercase()
        if (low == "wall mechanics" || low == "wall mechanics?") return ChatCommand.Status
        val m = Regex("""^wall mechanics\s+([a-z0-9][a-z0-9-]*)\s*:\s*(.*)$""", RegexOption.IGNORE_CASE)
            .find(t) ?: return ChatCommand.None
        val id = m.groupValues[1].lowercase()
        if (blocker(id) == null) return ChatCommand.None
        val body = m.groupValues[2].trim()
        if (body.isEmpty()) return ChatCommand.None
        return if (body.equals("clear", ignoreCase = true)) {
            ChatCommand.ClearEntry(id)
        } else {
            ChatCommand.SetEntry(id, body)
        }
    }

    /** Apply a chat command through the one writer; the reply
     *  names the act and never recites his entry text back. */
    fun applyChatCommand(cmd: ChatCommand): String = when (cmd) {
        is ChatCommand.SetEntry -> {
            saveEntry(cmd.blockerId, cmd.text)
            "Done — your wall mechanics for ${blocker(cmd.blockerId)?.name ?: cmd.blockerId} are written. From the next time I hit that wall, your mechanics steer how I work it, in my own words."
        }
        is ChatCommand.ClearEntry -> {
            saveEntry(cmd.blockerId, "")
            "Done — your wall mechanics for ${blocker(cmd.blockerId)?.name ?: cmd.blockerId} are cleared. That blocker goes back to my built-in generic way until you write it again."
        }
        ChatCommand.Status -> statusLine(loadEntries())
        ChatCommand.None -> ""
    }

    /** The standing state in one plain line. */
    fun statusLine(entries: Map<String, String>): String {
        val n = writtenCount(entries)
        return if (n == 0) {
            "Your wall mechanics: nothing written yet — every blocker still runs my built-in generic way. Write one in Settings, or here: “wall mechanics <blocker>: ” followed by your words."
        } else {
            "Your wall mechanics: $n of ${BLOCKERS.size} blockers written — those blockers steer how I work their walls; the rest still run my built-in generic way."
        }
    }
}
