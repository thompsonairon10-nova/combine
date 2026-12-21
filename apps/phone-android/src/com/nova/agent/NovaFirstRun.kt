package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaFirstRun — vc80 (charter items 3 + 15, FIRST-RUN LAW): on
 * first run Nova tracks the whole setup HERSELF — zero steps
 * for the owner beyond the holder-only consents a service
 * itself demands, taken on the doors' own Settings pages.
 * (The chat-driven presentation the vc80 form opened with is
 * removed by the Appearance build — see the note at
 * [maybeRun]; the machine below is what survives.)
 *
 * The driver is a resumable state machine over two settings
 * keys (seeded by the coordinator in NovaStore.settingsDefaults):
 *  - [KEY_DONE]  ("firstRunDone", Boolean, default false) —
 *    the one-shot marker: true only when EVERY door is in a
 *    terminal state (done or skipped). Never set early.
 *  - [KEY_STATE] ("firstRunState", String, default "") — the
 *    machine's JSON: {startedAt, chatId, doors:{<door>:<state>}}
 *    with per-door states pending / presented / done / skipped.
 *    A skipped door is recorded SKIPPED, never done — the
 *    record never fakes a completion.
 *
 * Doors, in order: notifications → appearance. (The mail
 *  door was REMOVED entire — owner order; a legacy stored
 *  state may still carry its entry: [currentDoor]/[isComplete]
 *  iterate [DOORS] only, so the stale entry is ignored,
 *  never blocks completion, and is never wiped.)
 * (vc118-A, owner order 2026-11-20: the provider door is
 * REMOVED — her brain is built into the build on a baked key,
 * so there is no key errand to walk anyone through; the door
 * is satisfied by construction. A legacy stored state may
 * still carry a "provider" entry: [currentDoor]/[isComplete]
 * iterate [DOORS] only, so the stale entry is ignored by the
 * machine, never blocks completion, and is never wiped.)
 * State is read from the store at every entry, so
 * process death mid-setup loses nothing: the next signed-in
 * start re-enters [maybeRun] and reconciles each door
 * against LIVE truth (a made notifications choice, a
 * stored theme pick).
 *
 * The pure core ([stateOf], [isComplete], [currentDoor],
 * [record], [begin]) touches only the settings JSONObject it
 * is handed — no Android, no store singleton — so a fixture
 * can drive the whole machine on the host. The live layer
 * ([maybeRun], [recordOutcome], [skipCurrent]) binds it to
 * NovaStore / the vault.
 *
 * APPEARANCE BUILD (owner order 2026-11-24 13:56 EST): the
 * setup NO LONGER SURFACES IN THE CHAT. The dedicated setup
 * thread ("Setting up Nova"), the welcome, the name beats,
 * the per-door walk-through posts and connect prompts
 * that presentation posted into the chat are REMOVED
 * entire — his words: "The steps it shows u what to do in
 * the beginning remove it... No agent mail that comes up in
 * the chat — you just start talking." What survives is the
 * machine itself: door states, reconciliation from live
 * truth, and explicit outcomes recorded by the doors' own
 * Settings pages ([recordOutcome]) — setup completes
 * silently as he chooses notifications and picks a theme
 * in Settings, and nothing ever pops up in a chat at the
 * start again. The mail connector has since been removed
 * entire, door and all.
 *
 * Entry hook (coordinator landing, NovaMainActivity —
 * specced verbatim in the track report): inside the
 * NovaMigration.runForAccountIfNeeded callback in
 * proceedSignedIn, after NovaStore.initForAccount +
 * NovaReseal.onAccountChanged and before buildFace():
 *     NovaFirstRun.maybeRun(this)
 * vc118-A adds the name seeding seam to that same callback,
 * immediately after NovaStore.initForAccount (the account
 * store is loaded and the registry readable at exactly that
 * point), and threads its result into the entry:
 *     val nameSeeded = NovaFirstRun.seedUserName(
 *         NovaStore.settings(),
 *         NovaAccounts.sessionAccount()?.optString("name", "") ?: "")
 *     if (nameSeeded) NovaStore.saveNow()
 *     …
 *     NovaFirstRun.maybeRun(this, nameSeeded)
 */
object NovaFirstRun {

    // ---------- store keys (coordinator seeds the defaults) ----------

    const val KEY_DONE = "firstRunDone"
    const val KEY_STATE = "firstRunState"

    // ---------- doors & states ----------

        const val DOOR_NOTIFICATIONS = "notifications"
    const val DOOR_APPEARANCE = "appearance"

    /** The walk order — reconciliation and completion read
     *  doors in exactly this sequence.
     *  vc118-A + mail removal: two doors. There is deliberately NO name
     *  door: the user's name is seeded from the account
     *  registry by [seedUserName], never by a door — a
     *  courtesy is not a checkable fact, and the machine's
     *  doors are terminal only on checkable facts. (The chat
     *  greeting that once confirmed the seeded name is
     *  removed with the rest of the chat surfacing —
     *  Appearance build, owner order 2026-11-24 13:56 EST.) */
    val DOORS: List<String> = listOf(DOOR_NOTIFICATIONS, DOOR_APPEARANCE)

    const val PENDING = "pending"
    const val PRESENTED = "presented"
    const val DONE = "done"
    const val SKIPPED = "skipped"

    private val TERMINAL = setOf(DONE, SKIPPED)
    private val OUTCOMES = setOf(DONE, SKIPPED)

    // ---------- name capture (vc118-A, Track C §§7.2–7.4) ----------

    /**
     * The seeding seam: copy the account registry's name into
     * the per-account settings' "userName" when — and only
     * when — userName is still empty and the registry name is
     * non-blank. Returns true when it seeded. NEVER overwrites
     * a set userName: a Her-page edit or a preferred form the
     * person gave her wins over the registry forever after.
     * Pure (settings JSONObject + the registry name string),
     * so a fixture drives it on the host; the caller persists
     * (NovaStore.saveNow) when it returns true. Runs on every
     * signed-in start until userName is non-empty, so an
     * account created before vc118 seeds on its first vc118
     * start — nobody is stranded nameless by having registered
     * earlier.
     */
    fun seedUserName(settings: JSONObject, registryName: String): Boolean {
        if (settings.optString("userName", "").isNotEmpty()) return false
        val n = registryName.trim()
        if (n.isEmpty()) return false
        settings.put("userName", n)
        return true
    }

    // ---------- pure core (settings-JSONObject only, fixture-driven) ----------

    /** The machine state for [settings]: the parsed KEY_STATE
     *  JSON, or a fresh state (every door pending) when the key
     *  is absent/blank/unparseable. Does NOT write back — the
     *  caller persists via [record]/[begin] or [persist]. */
    fun stateOf(settings: JSONObject): JSONObject {
        val raw = settings.optString(KEY_STATE, "")
        if (raw.isNotEmpty()) {
            try {
                val s = JSONObject(raw)
                if (s.has("doors")) return s
            } catch (e: Exception) {
                // fall through to a fresh state
            }
        }
        val doors = JSONObject()
        for (d in DOORS) doors.put(d, PENDING)
        return JSONObject()
            .put("startedAt", 0L)
            .put("chatId", "")
            .put("doors", doors)
    }

    /** Write [state] back into [settings] under KEY_STATE. */
    fun persist(settings: JSONObject, state: JSONObject) {
        settings.put(KEY_STATE, state.toString())
    }

    /** One door's state in [settings] (PENDING for an unknown
     *  door id — an unknown door is never reported done). */
    fun doorState(settings: JSONObject, door: String): String {
        if (door !in DOORS) return PENDING
        return stateOf(settings).optJSONObject("doors")?.optString(door, PENDING) ?: PENDING
    }

    /** True only when the one-shot marker is set AND every door
     *  is terminal — the marker alone never completes setup
     *  (a state that lost its doors reads as not complete). */
    fun isComplete(settings: JSONObject): Boolean {
        if (!settings.optBoolean(KEY_DONE, false)) return false
        return DOORS.all { doorState(settings, it) in TERMINAL }
    }

    /** The first non-terminal door in walk order, or null when
     *  every door is done/skipped. */
    fun currentDoor(settings: JSONObject): String? =
        DOORS.firstOrNull { doorState(settings, it) !in TERMINAL }

    /**
     * Record an explicit [outcome] (DONE or SKIPPED) for
     * [door]; returns the new current door, or null when the
     * machine just completed (in which case KEY_DONE is set on
     * [settings] in the same call). Refuses — returns the
     * unchanged current door — for an unknown door, a
     * non-terminal outcome, or a door already terminal (a done
     * door is never rewritten, a skipped door never upgraded
     * silently; reconciliation is the only other writer and it
     * only ever writes DONE from live truth).
     */
    fun record(settings: JSONObject, door: String, outcome: String): String? {
        if (door !in DOORS || outcome !in OUTCOMES) return currentDoor(settings)
        val state = stateOf(settings)
        val doors = state.optJSONObject("doors") ?: JSONObject().also { state.put("doors", it) }
        if ((doors.optString(door, PENDING)) in TERMINAL) return currentDoor(settings)
        doors.put(door, outcome)
        persist(settings, state)
        val next = currentDoor(settings)
        if (next == null) settings.put(KEY_DONE, true)
        return next
    }

    /**
     * Enter (or re-enter) the machine: stamp startedAt on the
     * very first entry, mark the current door PRESENTED (once —
     * a presented door stays presented across re-entries, which
     * is what makes presentation one-shot per door), persist,
     * and return the current door (null when complete).
     */
    fun begin(settings: JSONObject, now: Long = System.currentTimeMillis()): String? {
        if (isComplete(settings)) return null
        val state = stateOf(settings)
        if (state.optLong("startedAt", 0L) <= 0L) state.put("startedAt", now)
        val cur = currentDoor(settings) ?: run {
            // Every door terminal but the marker missing (a
            // state written by record() before this entry, or a
            // hand-restored store): completing here is honest —
            // the doors themselves are the record.
            settings.put(KEY_DONE, true)
            persist(settings, state)
            return null
        }
        val doors = state.optJSONObject("doors") ?: JSONObject().also { state.put("doors", it) }
        if (doors.optString(cur, PENDING) == PENDING) doors.put(cur, PRESENTED)
        persist(settings, state)
        return cur
    }

    // ---------- live layer (NovaStore / vault) ----------

    private fun journal(stage: String, text: String) {
        try {
            NovaJournal.write("firstrun", stage, text)
        } catch (e: Exception) {
            // The journal must never take the driver down.
        }
    }

    /**
     * Reconcile non-terminal doors against LIVE truth and record
     * the ones reality has already completed. The only writer
     * besides explicit [record] calls, and it writes DONE only
     * from a checkable fact:
     *  - notifications: the POST_NOTIFICATIONS permission is
     *    granted, or notifications are switched off in settings
     *    (either is a made choice);
     *  - appearance: a "theme" pick is stored in settings.
     */
    private fun reconcile(act: NovaMainActivity, settings: JSONObject) {
        for (door in DOORS) {
            if (doorState(settings, door) in TERMINAL) continue
            val done = try {
                when (door) {
                    DOOR_NOTIFICATIONS ->
                        !settings.optBoolean("notifications", true) ||
                            android.os.Build.VERSION.SDK_INT < 33 ||
                            (act.applicationInfo.targetSdkVersion <= 32 &&
                                (act.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).areNotificationsEnabled()) ||
                            act.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                    DOOR_APPEARANCE -> settings.optString("theme", "").isNotEmpty()
                    else -> false
                }
            } catch (e: Exception) {
                false
            }
            if (done) {
                record(settings, door, DONE)
                journal("door-done", "First-run door completed by live check: $door.")
            }
        }
    }

    /**
     * The driver's entry — called on every signed-in start from
     * the proceedSignedIn hook (coordinator landing) until setup
     * completes. No-op when the store is not loaded or setup is
     * already complete. Otherwise it RECONCILES ONLY: each door
     * is checked against live truth and recorded done when
     * reality already holds it, and when reconciliation finishes
     * the last door the machine closes with its journal line.
     *
     * Appearance build (owner order 2026-11-24 13:56 EST):
     * this entry used to open a dedicated setup chat in the
     * active position, post a welcome, name beats and a
     * walk-through per door, and post connect prompts
     * into that chat. All of that surfacing is REMOVED —
     * nothing is created, posted or switched here any more;
     * he just starts talking in a regular chat, and setup
     * completes silently as the doors' own Settings pages and
     * live states satisfy it.
     */
    fun maybeRun(act: NovaMainActivity) = maybeRun(act, nameSeededNow = false)

    /**
     * The entry with the name-capture fact threaded in
     * (vc118-A, Track C §7.3): [nameSeededNow] is true only
     * when the proceedSignedIn seeding seam ([seedUserName])
     * has JUST seeded userName on this start. The seeding
     * itself stands (it is a settings write, not a chat
     * surfacing); the greeting/ask beats that once rode it
     * into the setup chat are removed with the rest of the
     * chat surfacing (Appearance build, 2026-11-24), so the
     * fact is accepted and unused here. The plain [maybeRun]
     * overload above keeps every other caller working
     * unchanged.
     */
    fun maybeRun(act: NovaMainActivity, nameSeededNow: Boolean) {
        val loaded = try { NovaStore.isLoaded() } catch (e: Exception) { false }
        if (!loaded) return
        val settings = try { NovaStore.settings() } catch (e: Exception) { return }
        if (isComplete(settings)) return

        reconcile(act, settings)
        if (currentDoor(settings) == null) {
            // Reconciliation finished the last door between
            // starts: close the machine honestly — silently,
            // in the journal only.
            settings.put(KEY_DONE, true)
            NovaStore.saveNow()
            journal("complete", "First-run setup completed (all doors done or skipped).")
            return
        }
    }

    /**
     * The explicit-outcome door for settings pages: record
     * [outcome] (DONE/SKIPPED) for [door] against
     * the loaded store, persist, journal, and — when that was
     * the last door — close the machine. Returns the new
     * current door, or null when setup is complete (or the
     * store is not loaded).
     */
    fun recordOutcome(door: String, outcome: String): String? {
        val loaded = try { NovaStore.isLoaded() } catch (e: Exception) { false }
        if (!loaded) return null
        val settings = NovaStore.settings()
        val next = record(settings, door, outcome)
        NovaStore.saveNow()
        journal("door-$outcome", "First-run door recorded $outcome: $door.")
        if (next == null) journal("complete", "First-run setup completed (all doors done or skipped).")
        return next
    }

    /** Skip the current door (recorded SKIPPED, never done). */
    fun skipCurrent(): String? {
        val loaded = try { NovaStore.isLoaded() } catch (e: Exception) { false }
        if (!loaded) return null
        val cur = currentDoor(NovaStore.settings()) ?: return null
        return recordOutcome(cur, SKIPPED)
    }
}

/**
 * NovaVc107Migration — vc107 (owner amendment 2026-11-19
 * 20:01 EST): the terminal panel is REMOVED entire and
 * builds/commands show in chat only. Nothing is stranded:
 * on the FIRST vc107 launch, exactly once, this migration
 *
 *  (a) preserves the panel's stored record — the transcript
 *      the terminal panel persisted in the store root under
 *      [PANEL_KEY] (its last 200 lines of a ~500-line
 *      session) plus its tracked cwd under [PANEL_CWD_KEY] —
 *      as a plain-text record file in her archive home
 *      (NovaArchive.archiveHome: <storeDir>/archive/), in a
 *      new terminal/ seat beside journal/ and snapshots/,
 *      and journals the preservation through NovaJournal
 *      ("migration" / "terminal record") naming the file —
 *      the record stays readable afterwards; only THEN are
 *      the panel's store keys cleared;
 *  (b) re-roots the panel's persisted cwd: a cwd pointing
 *      into the removed bridge app's data directory is
 *      mapped onto the inside-Linux home (files/linux/home),
 *      and the result is stored under the settings key
 *      [KEY_LINUX_TERM_CWD] for the inside engine's first
 *      session — a stored cwd never strands a session on a
 *      dead path;
 *  (c) cleans the dead termux* state: the settings keys
 *      the Termux bridge and its permission door wrote
 *      ([DEAD_TERMUX_KEYS]) are removed, and a stored
 *      pending ask of the retired "termux-permission" kind
 *      is cleared from the settings record directly.
 *
 * Discipline (the NovaEbCleanup precedent): one-shot,
 * marked done under the linux* settings key [KEY_DONE]
 * (seeded false in NovaStore's defaults); the marker is
 * set LAST, after the archive write and the store save —
 * if the archive cannot be written, NOTHING is cleared
 * and the marker stays unset, so a later launch retries
 * the whole pass. Idempotent: a set marker makes every
 * later call a no-op, and the pass itself only ever
 * removes keys that are present. The migration does NOT
 * depend on the inside Linux being set up — the archive
 * is app-side, and the re-rooted cwd is a plain string
 * computed from filesDir, read whenever the engine first
 * runs. Hook point: NovaMainActivity's proceedSignedIn,
 * beside NovaEbCleanup.journalIfPending — the account
 * store is loaded there and the face is not yet built.
 *
 * The pure core ([renderRecord], [rerootCwd], [plan])
 * touches only the JSONObjects and strings it is handed,
 * so a fixture can drive the whole pass on the host; the
 * live layer ([runIfNeeded]) binds it to NovaStore /
 * NovaArchive / NovaJournal.
 */
object NovaVc107Migration {

    // ---------- keys ----------

    /** The done marker (settings, linux* key of record). */
    const val KEY_DONE = "linuxPanelMigrationDone"

    /** Where the re-rooted terminal cwd lands (settings). */
    const val KEY_LINUX_TERM_CWD = "linuxTermCwd"

    /** The panel's persisted transcript key (store root):
     *  {"lines":[{"t","k","p"}]} — the panel's own
     *  STORE_KEY_TERMINAL, named here because the panel
     *  file itself is deleted in this build. */
    const val PANEL_KEY = "terminalPanel.v1"

    /** The panel's persisted tracked-cwd key (store root). */
    const val PANEL_CWD_KEY = "terminalPanel.cwd.v1"

    /** The retired pending-ask kind, kept here as data —
     *  the tenant's code removal is the pending lane's). */
    const val PENDING_KIND_TERMUX = "termux-permission"

    /** Settings keys the Termux bridge / permission door
     *  wrote, dead once the bridge is removed: the ask
     *  counter (seeded until vc107), the job index the
     *  bridge's submits maintained, and the last-built
     *  APK record the chat install door read. */
    val DEAD_TERMUX_KEYS: List<String> = listOf(
        "termuxPermAskCount",
        "termuxJobId", "termuxJobProject", "termuxJobType", "termuxJobStartedAt",
        "termuxLastApk", "termuxLastApkAt"
    )

    // vc137 (Amendment 3 — the Termux purge): the two
    // dead-package data seats that stood here (TERMUX_HOME /
    // TERMUX_ROOT, the vc107 migration's match data for
    // re-rooting stored panel-era paths) are REMOVED —
    // dead data seven versions after the one-shot pass
    // they served. The removal census of record
    // (Vc107RemovalFixture pin 3, re-derived at vc137)
    // confines the literal in production code to
    // NovaLinuxCore.BAKED_PREFIX alone: the payload's
    // build prefix, a functional identifier her extractor
    // rewrites FROM, never a door to an outside app.
    // [rerootCwd] keeps its guarantee without them: a
    // stored cwd that is not already inside the inside-
    // Linux home lands on that home, so no stored cwd can
    // strand a session on a dead path. (The one narrowing:
    // a panel-era cwd's tail below the old home is no
    // longer preserved — the pass is one-shot and has run
    // on every install that ever held the panel; a store
    // reaching vc137 with the marker unset starts its
    // first inside session at the home itself.)

    /** The archive seat: a terminal/ dir under the archive
     *  home, record files named terminal-record-<ts>.txt. */
    const val RECORD_DIR_NAME = "terminal"
    const val RECORD_NAME_PREFIX = "terminal-record-"

    // ---------- pure core ----------

    /**
     * Re-root a persisted terminal [saved] cwd onto the
     * inside-Linux [linuxHome] (the absolute files/linux/home
     * path). A cwd already inside [linuxHome] is kept
     * verbatim; any other path — a panel-era path under the
     * removed bridge app's data, any unknown path, a blank
     * cwd — lands on [linuxHome] itself, the one seat that
     * always exists once the engine is set up, so no stored
     * cwd can strand a session. (vc137: the old home's
     * match data is purged — see the note at the archive
     * seat constants; the guarantee is unchanged, the
     * tail-preserving special case is gone with it.)
     */
    fun rerootCwd(saved: String, linuxHome: String): String {
        val s = saved.trim()
        if (s.isEmpty()) return linuxHome
        if (s == linuxHome || s.startsWith("$linuxHome/")) return s
        return linuxHome
    }

    /**
     * Render the panel's persisted transcript (the [PANEL_KEY]
     * object's "lines" array of {t,k,p} entries) as the
     * archive record's text: a header naming what this is,
     * when it was preserved and the cwd of record, then the
     * lines as the panel displayed them — a command line
     * carries its recorded prompt, every other line stands
     * plain. Pure: no store, no clock (the caller passes
     * [stamp]).
     */
    fun renderRecord(lines: JSONArray?, savedCwd: String, rerootedCwd: String, stamp: String): String {
        val sb = StringBuilder()
        sb.append("Nova — terminal panel record\n")
        sb.append("Preserved by the vc107 migration on $stamp, when the terminal panel was removed (v15.5.20): builds and commands show in chat only now, and this stored record was moved into her archive before its store keys were cleared, so it stays readable.\n")
        sb.append("Working directory of record: ${savedCwd.ifEmpty { "—" }}")
        if (rerootedCwd.isNotEmpty() && rerootedCwd != savedCwd) {
            sb.append(" — re-rooted into the inside Linux as: $rerootedCwd")
        }
        sb.append("\n")
        val n = lines?.length() ?: 0
        sb.append("Lines: $n\n")
        sb.append("---\n")
        if (lines != null) {
            for (i in 0 until lines.length()) {
                val o = lines.optJSONObject(i) ?: continue
                val text = o.optString("t", "")
                if (o.optString("k", "OUT") == "CMD") {
                    val prompt = o.optString("p", "")
                    if (prompt.isNotEmpty()) sb.append(prompt).append(" ")
                }
                sb.append(text)
                if (i < lines.length() - 1) sb.append("\n")
            }
        }
        return sb.toString()
    }

    /** What one pass over [root]/[settings] would do. */
    data class Plan(
        /** The archive record's text, or null when the
         *  store holds no panel transcript to preserve. */
        val recordText: String?,
        /** Stored transcript lines the record carries. */
        val lineCount: Int,
        /** The panel cwd as stored ("" when none). */
        val savedCwd: String,
        /** The cwd re-rooted onto the Linux home. */
        val rerootedCwd: String,
        /** Dead termux* keys actually present (settings or
         *  root) — exactly the keys the pass removes. */
        val deadKeys: List<String>,
        /** True when the stored pending ask is the retired
         *  Termux kind and must be cleared. */
        val pendingIsTermux: Boolean
    ) {
        /** True when the pass has anything to do at all. */
        val hasWork: Boolean
            get() = recordText != null || savedCwd.isNotEmpty() ||
                deadKeys.isNotEmpty() || pendingIsTermux
    }

    /**
     * Compute the pass over the loaded store's [root] and
     * [settings] WITHOUT changing anything: the archive
     * text (when a transcript is stored), the cwd re-root
     * (against [linuxHome]), the dead-key census and the
     * pending-ask check. [stamp] is the archive header's
     * date line (NovaArchive.stampLine's form).
     */
    fun plan(root: JSONObject, settings: JSONObject, linuxHome: String, stamp: String): Plan {
        val savedCwd = root.optString(PANEL_CWD_KEY, "")
        val rerooted = if (savedCwd.isEmpty()) "" else rerootCwd(savedCwd, linuxHome)
        val lines = root.optJSONObject(PANEL_KEY)?.optJSONArray("lines")
        val recordText = if (lines != null && lines.length() > 0) {
            renderRecord(lines, savedCwd, rerooted, stamp)
        } else {
            null
        }
        val dead = DEAD_TERMUX_KEYS.filter { k ->
            settings.has(k) || root.has(k)
        }
        val pendingIsTermux =
            settings.optString("pendingAskKind", "") == PENDING_KIND_TERMUX
        return Plan(
            recordText = recordText,
            lineCount = lines?.length() ?: 0,
            savedCwd = savedCwd,
            rerootedCwd = rerooted,
            deadKeys = dead,
            pendingIsTermux = pendingIsTermux
        )
    }

    // ---------- live layer ----------

    /**
     * The one-shot pass, called on every signed-in start
     * from NovaMainActivity's proceedSignedIn until it has
     * run once. No-op when the store is not loaded or the
     * [KEY_DONE] marker is already set. Never throws.
     *
     * Order of operations is the honesty of the pass: the
     * archive record is written FIRST; only a landed write
     * lets the clearing proceed; the marker is set LAST,
     * after the store save. A failure anywhere before the
     * marker leaves every key in place for the next
     * launch's retry.
     */
    fun runIfNeeded(act: NovaMainActivity) {
        try {
            if (!NovaStore.isLoaded()) return
            val settings = NovaStore.settings()
            if (settings.optBoolean(KEY_DONE, false)) return
            val root = NovaStore.root()
            val now = System.currentTimeMillis()
            val linuxHome = File(act.filesDir, "linux/home").absolutePath
            val p = plan(root, settings, linuxHome, NovaArchive.stampLine(now))

            var recordFile: File? = null
            if (p.recordText != null) {
                val storeDir = NovaStore.currentFile()?.parentFile ?: return
                val dir = File(NovaArchive.archiveHome(storeDir), RECORD_DIR_NAME)
                if (!dir.exists()) dir.mkdirs()
                val f = File(dir, RECORD_NAME_PREFIX + now + ".txt")
                f.writeText(p.recordText, Charsets.UTF_8)
                recordFile = f
            }

            // (a) the panel's keys clear only now that the
            // record is in the archive (or was never there).
            if (root.has(PANEL_KEY)) root.remove(PANEL_KEY)
            if (root.has(PANEL_CWD_KEY)) root.remove(PANEL_CWD_KEY)
            // (b) the re-rooted cwd lands under its linux* key.
            if (p.rerootedCwd.isNotEmpty()) settings.put(KEY_LINUX_TERM_CWD, p.rerootedCwd)
            // (c) the dead termux* state goes, wherever it sat.
            for (k in p.deadKeys) {
                if (settings.has(k)) settings.remove(k)
                if (root.has(k)) root.remove(k)
            }
            if (p.pendingIsTermux) {
                for (k in listOf("pendingAskKind", "pendingAskTitle", "pendingAskBody", "pendingAskMs")) {
                    settings.remove(k)
                    root.remove(k)
                }
            }
            // The marker LAST — set only over a saved store.
            settings.put(KEY_DONE, true)
            NovaStore.saveNow()

            if (p.hasWork) {
                val parts = mutableListOf<String>()
                if (recordFile != null) {
                    parts.add("the terminal panel's stored record (${p.lineCount} lines) was preserved to ${recordFile.absolutePath}")
                }
                if (p.rerootedCwd.isNotEmpty()) {
                    parts.add("its working directory was re-rooted from ${p.savedCwd} to ${p.rerootedCwd}")
                }
                if (p.deadKeys.isNotEmpty()) {
                    parts.add("dead Termux state keys were cleared (${p.deadKeys.joinToString(", ")})")
                }
                if (p.pendingIsTermux) {
                    parts.add("the stored Termux-permission pending ask was cleared")
                }
                NovaJournal.write(
                    "migration", "terminal record",
                    "vc107: the terminal panel was removed — " + parts.joinToString("; ") + "."
                )
            }
        } catch (e: Exception) {
            // Never take a start down; the unset marker makes
            // the next launch retry the pass whole.
        }
    }
}

/**
 * NovaVc130Migration — vc130 (the router law build): the
 * saved-pick migration for the three removed providers.
 *
 * A phone whose stored settings.provider names
 * "abliteration", "openai" or "anthropic" would otherwise
 * strand its pick on a provider this build no longer
 * carries (every door would answer "unknown provider").
 * On the first vc130 start, exactly once (the done marker
 * is a settings key), such a pick is re-pointed to the
 * Nova router THROUGH NovaBrains.setPick — the one pick
 * write path, so the store write, the save and the pick
 * notification are the shipped ones — and the move is
 * journalled. The removed providers' stored MODEL fields
 * are left exactly as they are, unread (a removal never
 * wipes the owner's data). Any other stored pick stands
 * untouched.
 */
object NovaVc130Migration {

    const val KEY_DONE = "vc130ProviderMigrationDone"

    /** Pure: the provider a stored pick re-points to, or null when the pick stands. */
    fun repointedProvider(stored: String): String? =
        if (stored == "abliteration" || stored == "openai" || stored == "anthropic") "nova-router" else null

    fun runIfNeeded() {
        try {
            if (!NovaStore.isLoaded()) return
            val s = NovaStore.settings()
            if (s.optBoolean(KEY_DONE, false)) return
            val stored = s.optString("provider", "")
            val target = repointedProvider(stored)
            if (target != null) {
                NovaBrains.setPick(target, target)
                NovaJournal.write(
                    "settings", "migration",
                    "vc130: the saved provider pick named a provider this build no longer carries ($stored), so the pick was moved to the Nova router — those providers' models stay reachable through the router's seats and the OpenRouter door."
                )
            }
            // setPick saved already; the marker rides its
            // own save so a re-point and the marker can
            // never disagree about which came first.
            s.put(KEY_DONE, true)
            NovaStore.saveNow()
        } catch (e: Exception) {
            // Never take a start down; the unset marker makes
            // the next launch retry the pass whole.
        }
    }
}
