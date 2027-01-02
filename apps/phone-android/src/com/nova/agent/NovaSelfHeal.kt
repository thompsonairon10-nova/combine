package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaSelfHeal — her automatic background repair (owner order
 * 2026-11-16 05:28 EST, fence F-AF §2). She watches her own
 * health — crashes, corrupt state, broken stores, failed
 * components — and repairs what is repairable BY HERSELF, in
 * the background, with no owner involvement: there is no
 * surface for this anywhere in the app — nothing to tap,
 * nothing to toggle, no control of any kind; the owner is
 * never asked to fix her.
 *
 * What a check pass does, all inside the ACTIVE account's
 * partition (another account's files are never named):
 *  1. STORE: a damaged store file (NovaStore quarantines an
 *     unparseable file aside at load, verbatim) is resolved
 *     from the timestamped saves — roll back to the newest
 *     save that still parses when the loaded store is bare;
 *     when live data is intact in memory, rewrite the file
 *     from it instead. A damaged file is NEVER deleted and
 *     live owner data is NEVER overwritten by a save.
 *  2. CRASH: a crash record left by the uncaught-exception
 *     recorder is archived and journalled, and the full pass
 *     runs behind it.
 *  3. DERIVED STORES: an unreadable downloaded catalog cache
 *     is removed (the built-in catalog is its source of
 *     truth); a stale half-written save temp older than a
 *     minute is removed (the real save is never touched).
 *     (The derived-digest reset that once stood here was
 *     removed with the machinery it served — audit E-S1
 *     named the drift; this list now matches the code.)
 *  4. VAULT: the key migration to the encrypted format is
 *     re-run when the vault is up — it is idempotent and
 *     fail-closed, so re-running it is a repair, never a risk.
 *  5. MODEL FILES (device pass): a downloaded model file whose
 *     size contradicts its pin — or whose size matches but
 *     whose SHA-256 does not (audit E-S4; the pins of record
 *     carry hashes, and the status surface exposes them) —
 *     is moved aside under a corrupt-name so the model can
 *     download again cleanly. The hash leg runs only over
 *     FAILED-state entries, the pass's existing scope.
 *  6. REGISTRY: the account registry has no second source of
 *     truth, so it is only READ for shape. A wrong shape is
 *     unrepairable-by-her and is reported, never rebuilt by
 *     guessing and never wiped.
 *  7. BUNDLED ASSETS (vc92, audit E-4 / E-S1): the shipped
 *     assets her prompt, catalogue, roster and shelf are
 *     built from (phone-core, contract, model catalogs,
 *     roster index, skills index) are verified to load
 *     non-empty in their shipped shape. A failed load is
 *     journalled and written to the watchdog log — never
 *     silently cached as empty — and never "repaired": bundled files
 *     are read-only, so a failure is named as a defect for
 *     a fixed build.
 *
 *  PASS FAILURES (vc92, audit P-12): a check that itself
 *  fails is journalled through notePassFailure (stage
 *  "pass-failure") — the healer's own failures are never
 *  swallowed silently.
 *
 * Every action is journalled (NovaJournal, kind "selfheal").
 * What she cannot repair is reported plainly — BUILD 69: in
 * the watchdog log (NovaWatchdogLog), not in chat — with what
 * she tried; a report that cannot land yet stays queued in
 * [pendingReports] for the coordinator's drain seam (listed in
 * work/close-selfheal.md). Healing NEVER touches sealed
 * per-account data destructively: damaged bytes are kept
 * aside, restores come from her own saves, and the partition
 * boundary is absolute.
 *
 * Honest limits, named: a real crash-LOOP (the process dying
 * before a pass can run) cannot be proven or fully handled
 * from inside the process — that is a device gate. The checks
 * here run at start (behind the coordinator's one-line seam in
 * the signed-in entry) and then periodically while she runs.
 *
 * vc92 Fix 11 extension: the RENDERED-surface watch lives in
 * its own pure module (NovaSelfWatch — view measures, bounds
 * and step states, seeded by host fixtures without a device).
 * This engine's part is unchanged in kind: start() installs
 * the watch pass's reporter, so its healed and defect lines
 * journal and land in chat through the machinery above —
 * the watch adds no surface and no second report path.
 *
 * vc92 Fix 11 expansion (owner order 2026-11-19 00:44 EST):
 * the full self-recovery system, whose pure core lives in
 * NovaRecovery (checksums, state models, verdicts — host
 * fixtures drive it without a device) and whose device glue
 * lives here, in this same machinery:
 *  8. MANIFEST: a SHA-256 manifest over the partition's
 *     writable files, refreshed at verified-good moments
 *     (a pass where the store parsed and verified) and
 *     verified at start and in every pass. A divergence is
 *     journalled with the file named; a store file that no
 *     longer parses, or a bare root behind one, is restored
 *     from a verified backup (item 9); a divergence on a
 *     file no backup covers is reported, never passed over.
 *  9. VERIFIED BACKUPS ONLY: recovery restores solely from
 *     timestamped snapshots whose recorded checksum still
 *     matches their bytes. A snapshot that fails is
 *     quarantined aside (bytes kept) and the next verified
 *     one is used; none verified means unrepairable, named.
 * 10. CRASH LOOP: a clean-exit marker (set by the
 *     coordinator's graceful-shutdown hook, cleared at
 *     start) plus the crash record detect an unclean
 *     shutdown; NovaRecovery.CRASH_LOOP_THRESHOLD unclean
 *     exits inside NovaRecovery.CRASH_WINDOW_MS trigger
 *     safe recovery — last-known-good state restored from
 *     a verified snapshot and the exact event reported in
 *     chat (count, window, what was restored).
 * 11. INTEGRITY: the installed signing certificate is read
 *     from the platform and compared with the lineage
 *     certificate of record (NovaRecovery). A mismatch is
 *     reported exactly and never silently acted past.
 * 12. ESSENTIAL SETTINGS: when the live store has lost its
 *     settings partition, the settings are restored from a
 *     verified snapshot's settings alone — the rest of the
 *     live store is untouched, and restores never wipe
 *     sealed per-account data (scoped to this partition).
 * 13. UPDATE ROLLBACK: the coordinator's version hook
 *     (preUpdateGuard, first start on a new versionCode,
 *     before any data change the new version applies)
 *     snapshots the store file and registers its checksum.
 *     If the updated build then fails its health checks
 *     (crash loop, item 10; integrity failure, item 11),
 *     the DATA rolls back to that pre-update snapshot and
 *     the rollback is reported. The binary itself cannot
 *     be reinstalled or downgraded by the app — the
 *     platform reserves installs to the owner's tap and
 *     refuses downgrades — so the report names the prior
 *     build's file as the way back for the binary.
 * 14. SEMANTIC CHECK (vc92 Lane J, audit E-S1 second leg):
 *     a store that parses is also scanned for the E-1
 *     species — critical text fields holding the literal
 *     word null. Settings fields are repaired from a
 *     verified backup whose own settings are clean; wider
 *     fields are named exactly, never guessed at. The
 *     management loop diagnoses the same fault.
 *     The pending-report queue (E-S1 first leg) now writes
 *     through to a per-partition file in the heal folder
 *     and rehydrates on start, so an unlanded report
 *     survives the process that raised it.
 *
 * vc94 (Defect 3) addendum:
 * 15. MANIFEST TRACKING AT WRITE TIME: the manifest is no
 *     longer refreshed only at pass end — the store's
 *     onAfterSave seam records every landed verified write
 *     in the manifest as it happens (installed at start and
 *     at the update guard), so a mismatch means a change no
 *     verified write path made. A store file that diverges
 *     but parses and passes integrity on disk is
 *     RE-BASELINED in both passes, never restored over.
 * 16. CRASH EVIDENCE: the crash-loop threshold counts the
 *     crash recorder's actual exception records only
 *     (NovaRecovery's crash history); marker-unclean exits
 *     (installer kills, OS kills, relaunches) journal but
 *     never count. markBackgroundedClean (the coordinator's
 *     onPause door) marks a backgrounded run clean without
 *     erasing recorded crashes. Rollback reports name the
 *     recorded-crash count and window as their evidence.
 *
 * vc114 addendum:
 * 17. SYSTEM LEGS (design §8.3, ruling R9): the pass also
 *     plans the system-side repairs her own identity cannot
 *     perform — a missing declared grant, an app-op at
 *     ignore/deny, a missing place on the battery whitelist
 *     — from the helper's HOUSE_STATE read and per-op reads
 *     (NovaPermState.healPlan), and executes each planned
 *     leg through the helper's enumerated transactions,
 *     each followed by its re-read and each reported through
 *     act() and the report queue, never unrecorded (BUILD 69:
 *     the queue drains to the watchdog log, not chat).
 *     Fail-closed: helper down means the whole leg is
 *     skipped with one journal line — a missing helper is
 *     not damage and never raises act/bad noise.
 */
object NovaSelfHeal {

    /** How often the background pass re-runs while she runs. */
    const val CHECK_PERIOD_MS: Long = 300_000L

    private const val HEAL_DIR = "selfheal"
    private const val STATE_FILE = "state.json"
    private const val CRASH_FILE = "last-crash.json"
    private const val PENDING_FILE = "pending-reports.json"

    /** vc209 (Section 2): the study leg's state file — the
     *  fingerprint index of the last-studied library, the
     *  learned studies + roster, and the derived notes'
     *  fingerprints, in the same per-partition heal folder
     *  as the pending queue. */
    private const val STUDY_STATE_FILE = "source-study.json"

    /** The cabinet pack her source + framework notes file
     *  under (her knowledge packs' road, through NovaLearn). */
    private const val STUDY_PACK = "Her Source and Framework"

    /** Files studied per heal pass at most — the study is
     *  incremental and quiet; a fresh library completes
     *  over the first passes rather than in one long read. */
    private const val STUDY_MAX_PER_PASS = 30
    private const val STALE_TMP_MS: Long = 60_000L
    private const val MAX_PROCESSED_KEPT = 50

    /** Downloaded caches whose source of truth is the bundled
     *  catalog + the next live refresh (NovaBrains cacheFile). */
    private val CATALOG_CACHES = listOf("nova_model_catalog_v1.json", "nova_model_catalog_abl_v1.json")

    /** Store arrays whose emptiness marks a bare (fresh-start)
     *  root — the shape NovaStore lands in when its file could
     *  not be read and nothing was recovered yet. */
    private val BARE_KEYS = listOf("transcript", "memories", "goals", "ideas", "journal")

    @Volatile private var started = false
    @Volatile private var crashRecorderInstalled = false
    @Volatile private var appCtx: Context? = null

    /** The crash-loop verdict the marker step reached at
     *  start (Fix 11 expansion, item 10): consumed by the
     *  first pass that can act on it, exactly once. */
    @Volatile private var startVerdict: NovaRecovery.StartVerdict? = null
    @Volatile private var crashLoopHandled = false

    /** Set by the device integrity pass when the signing
     *  certificate does not match the lineage of record —
     *  one of the two health failures an update rollback
     *  (item 13) answers to. */
    @Volatile private var integrityFailed = false
    @Volatile private var integrityReported = false

    /** The versionCode the version hook last recorded. */
    @Volatile private var currentVersionCode: Int = -1

    /** Serialises manifest writes (vc94, Defect 3): the
     *  pass-end refresh and the store's write-time hook can
     *  land from different threads; the manifest file must
     *  never be torn between them. */
    private val manifestLock = Object()

    /** The clean-exit marker step runs ONCE per process
     *  (vc94): start() is re-entered on every activity
     *  recreate inside one process (theme changes, gate
     *  returns), and re-running the step read this same
     *  process's own "running" marker back as another
     *  unclean exit — phantom crashes, counted against a
     *  process that never exited. */
    @Volatile private var markerStepped = false

    /** The self-watch reporter install also runs ONCE per
     *  process (vc96 Defect C): installing a reporter resets
     *  the DefectLedger, and start() re-enters on every
     *  in-process activity recreate — the unguarded install
     *  wiped the ledger on every recreate, so every standing
     *  defect was re-posted as newly appeared (the Defect 2
     *  dedupe defeated by its own wiring). Same treatment
     *  vc94 gave the marker step above. */
    @Volatile private var watchReporterInstalled = false

    /** A housekeeping report not yet written to the watchdog
     *  log, stamped with the account scope whose heal pass
     *  raised it (panel seat-3 m1: a report belongs to the
     *  account that raised it and is never surfaced under
     *  another). */
    private data class PendingReport(val scope: String, val text: String)

    /** Housekeeping reports not yet written to the log. The
     *  queue writes through to [PENDING_FILE] in the active
     *  partition's heal folder on every change and is
     *  re-read on start and on read (audit E-S1: the queue
     *  was in-memory only, so a report raised before the
     *  process died was lost with it). The file is
     *  per-partition by construction — one account's queue
     *  is only ever read while that account's store is the
     *  loaded one. */
    private val pending = mutableListOf<PendingReport>()

    /** The loaded store's heal folder, or null before any
     *  store loads (the queue is then in-memory only, as it
     *  always was pre-load). */
    private fun storeHealDir(): File? =
        NovaStore.currentFile()?.parentFile?.let { File(it, HEAL_DIR) }

    /** Merge any persisted queue entries into memory
     *  (deduplicated by scope + text). */
    private fun loadPersistedPending() {
        val dir = storeHealDir() ?: return
        val f = File(dir, PENDING_FILE)
        if (!f.isFile) return
        try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            synchronized(pending) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val entry = PendingReport(o.optString("scope"), o.optString("text"))
                    if (entry.text.isNotEmpty() &&
                        pending.none { it.scope == entry.scope && it.text == entry.text }
                    ) {
                        pending.add(entry)
                    }
                }
            }
        } catch (e: Exception) {
        }
    }

    /** Write the queue through to its persisted file.
     *  Queue-add sites merge the persisted entries first,
     *  so an early add can never clobber entries a previous
     *  process left behind; the delivery path writes its
     *  post-removal set as-is ([mergeFirst] = false). */
    private fun persistPending(mergeFirst: Boolean = true) {
        if (mergeFirst) loadPersistedPending()
        val dir = storeHealDir() ?: return
        val snapshot = synchronized(pending) { pending.toList() }
        try {
            dir.mkdirs()
            val arr = JSONArray()
            for (p in snapshot) {
                arr.put(JSONObject().put("scope", p.scope).put("text", p.text))
            }
            File(dir, PENDING_FILE).writeText(arr.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    // ---------------- entry points ----------------

    /** Device entry (the coordinator seam calls this once from
     *  the signed-in entry, after the account store loads):
     *  records crashes from now on, runs one pass immediately,
     *  then re-runs periodically on a daemon thread. Idempotent. */
    fun start(ctx: Context) {
        appCtx = ctx.applicationContext
        // vc212: the Episode 35 arming of the local brain's
        // headroom-gate probe (NovaLocalBrain.armContext) leaves
        // with the local brain — there is no local generate
        // left to probe for.
        start(ctx.filesDir)
    }

    /** Files-dir entry (the host fixture drives this shape). */
    fun start(filesDir: File) {
        // vc92 Fix 11: the self-observation pass reports
        // through this engine's journal + scoped queue + note
        // door — install its reporter as the pass starts.
        // vc96 Defect C: ONCE per process (see
        // [watchReporterInstalled]) — a recreate inside this
        // process is not a new telling session.
        if (!watchReporterInstalled) {
            watchReporterInstalled = true
            try {
                NovaSelfWatch.installReporter(watchReporter)
            } catch (e: Exception) {
            }
        }
        // vc94 (Defect 3): the store's write-time seams are
        // installed as the engine starts (the update guard,
        // which runs earlier in the start sequence, installs
        // them too) — from here on every verified store write
        // records itself in the manifest as it lands.
        installStoreHooks()
        // vc212: the Episode 35 breadcrumb arming
        // (NovaLocalBrain.setBreadcrumbDir) leaves with the
        // local brain — its writer is gone. The marker's
        // consumer in the clean-exit pass below STANDS: a phone
        // upgrading from the previous build can still carry a
        // marker that build's local brain left, and it is
        // consumed and reported once, honestly.
        installCrashRecorder(filesDir)
        // Fix 11 expansion, item 10: the clean-exit marker
        // step runs as the process starts — what the previous
        // run left (a marker still "running", and/or a crash
        // record) decides whether its shutdown was unclean,
        // and the marker is rewritten for THIS run. Consumed
        // by the first check pass below.
        // vc94: ONCE per process (see [markerStepped]) — a
        // recreate inside this process is not another exit.
        try {
            if (!markerStepped) {
                markerStepped = true
                val hd = healDir(filesDir)
                val crashTs = parseJson(readTextSafe(File(hd, CRASH_FILE)))?.optLong("ts", 0L) ?: 0L
                startVerdict = NovaRecovery.onStart(hd, System.currentTimeMillis(), crashTs)
                val v = startVerdict
                if (v != null && v.unclean) {
                    journal(
                        "unclean-exit",
                        "My previous run did not shut down cleanly (recorded crashes inside " +
                            "the ${NovaRecovery.CRASH_WINDOW_MS / 60_000L}-minute window: " +
                            "${v.crashesInWindow}; safe recovery triggers at " +
                            "${NovaRecovery.CRASH_LOOP_THRESHOLD} recorded crashes — an " +
                            "unclean exit alone is not a crash and never counts toward it)."
                    )
                }
                // Episode 35: the native-generate breadcrumb. A
                // marker still standing at an unclean start names
                // the generate the previous run died inside —
                // filed as its own record, so a native death is
                // never again hidden behind "recorded crashes: 0".
                val nativeLine = NovaRecovery.consumeNativeGenerateMarker(hd, v?.unclean == true)
                if (nativeLine != null) {
                    journal("native-generate-death", nativeLine)
                }
            }
        } catch (e: Exception) {
            notePassFailure("marker-start", e)
        }
        // E-S1: rehydrate the persisted report queue a
        // previous process may have left unlanded.
        loadPersistedPending()
        synchronized(this) {
            if (started) return
            started = true
        }
        val t = Thread(Runnable {
            // Device checks run BEFORE each heal pass, not
            // after it (vc92 Lane J, 2026-11-19): the pass's
            // update-health verdict reads the integrity flag,
            // so the flag must be fresh before the pass that
            // consumes it — under the old order a pending
            // update could be settled as accepted on the very
            // first pass, before any integrity check had run.
            runDeviceChecks()
            try {
                runChecks(filesDir)
            } catch (e: Exception) {
                notePassFailure("start-pass", e)
            }
            // LEVEL 5 (her proactive work service): the sentinel
            // walks its wards after every heal pass on this
            // same thread — restarts what fell, writes every
            // repair to the watchdog log, never surfaces.
            // Guarded at the seam: its failure is a pass
            // note, never a dead thread.
            try {
                NovaSentinel.tick(appCtx, "selfheal-start")
            } catch (e: Exception) {
                notePassFailure("sentinel-start", e)
            }
            while (!Thread.currentThread().isInterrupted) {
                try {
                    Thread.sleep(CHECK_PERIOD_MS)
                } catch (e: InterruptedException) {
                    break
                }
                runDeviceChecks()
                try {
                    runChecks(filesDir)
                } catch (e: Exception) {
                    notePassFailure("periodic-pass", e)
                }
                try {
                    NovaSentinel.tick(appCtx, "selfheal-periodic")
                } catch (e: Exception) {
                    notePassFailure("sentinel-periodic", e)
                }
            }
        })
        t.isDaemon = true
        t.name = "nova-selfheal"
        t.start()
    }

    /** The device-only checks (model files, bundled
     *  assets, signing integrity), each guarded so its own
     *  failure is journalled and never takes the pass down
     *  (audit P-12). */
    private fun runDeviceChecks() {
        // vc212: the model-file check that stood here leaves
        // with the local brain — its whole input was the local
        // models' download status (NovaFallback.models), and
        // there are no local model files left to check.
        try {
            appCtx?.let { checkBundledAssets(it) }
        } catch (e: Exception) {
            notePassFailure("asset-verify", e)
        }
        // vc125 (design §1.4 / §4.4): the source library
        // witnesses itself beside the bundled assets — a
        // missing or stale library is a diagnosed, reported
        // failure, never a silent gap.
        // vc137 (fallback audit #1 + the source-library
        // inspection's smallest fix): the leg runs BEFORE
        // its witness in this pass — the leg is marker-gated
        // (a current library costs one marker read), so on
        // the first pass after an upgrade the library is
        // installed before the witness reads the state, and
        // the witness reports only what is genuinely broken
        // (a checksum refusal, an escaping entry), never a
        // library the pass itself was about to install. The
        // umbrella pass at the signed-in start
        // ([runUmbrellaInstallPass]) is the same legs' other
        // caller; the two roads share the legs and their
        // locks, never a second extraction path.
        try {
            appCtx?.let { ctx ->
                if (NovaLinux.ensureSourceInstalled(ctx)) {
                    val archive = File.createTempFile("source-check-", ".zip", ctx.cacheDir)
                    try {
                        ctx.assets.open(NovaLinuxCore.SOURCE_ASSET).use { src ->
                            archive.outputStream().use { src.copyTo(it) }
                        }
                        NovaSourceRepair.audit(NovaLinux.sourceDir(ctx),archive,NovaLinuxCore.SOURCE_SHA256)
                    } finally { archive.delete() }
                }
            }
        } catch (e: Exception) {
            notePassFailure("source-install", e)
        }
        try {
            appCtx?.let { checkSourceLibrary(it) }
        } catch (e: Exception) {
            notePassFailure("source-verify", e)
        }
        // vc209 (Section 2): the study leg — she learns the
        // library the witness just verified, on this same
        // quiet cadence (never in the chat turn path). It
        // files cabinet knowledge and refreshes the learned
        // map her defect reports diagnose from; it writes
        // nothing of herself and repairs nothing — knowing
        // only, exactly as ordered.
        try {
            appCtx?.let { checkSourceStudy(it) }
        } catch (e: Exception) {
            notePassFailure("source-study", e)
        }
        try {
            appCtx?.let { checkAppIntegrity(it) }
        } catch (e: Exception) {
            notePassFailure("integrity-check", e)
        }
        // vc207 (the Linux repair): her packaging tools and
        // JDK must keep their executable bits between
        // extractions too — a stripped tool is restored in
        // place on this pass, journalled.
        try {
            appCtx?.let { checkLinuxExecBits(it) }
        } catch (e: Exception) {
            notePassFailure("linux-exec-bits-check", e)
        }
    }

    // ---------------- crash recording ----------------

    /** Install the uncaught-exception recorder: it writes one
     *  small record for the next start's pass, then CHAINS to
     *  the previous handler — it never swallows a crash. */
    fun installCrashRecorder(filesDir: File) {
        if (crashRecorderInstalled) return
        crashRecorderInstalled = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                noteCrash(filesDir, thread.name, error)
            } catch (e: Exception) {
            }
            if (prev != null) prev.uncaughtException(thread, error)
        }
    }

    /** The recorder's write (also driven directly by the host
     *  fixture — a real crash cannot be staged on the host). */
    fun noteCrash(filesDir: File, threadName: String, error: Throwable) {
        val dir = healDir(filesDir)
        dir.mkdirs()
        val rec = JSONObject()
            .put("ts", System.currentTimeMillis())
            .put("thread", threadName)
            .put("error", error.javaClass.name + ": " + (error.message ?: ""))
        File(dir, CRASH_FILE).writeText(rec.toString(), Charsets.UTF_8)
    }

    // ---------------- the check pass ----------------

    /**
     * One full pass over the active account's partition.
     * Returns {ts, actions:[{stage,text}], unrepairable:[text]}.
     * Never throws: a failing check is itself journalled where
     * possible and the rest of the pass still runs.
     */
    @Synchronized
    fun runChecks(filesDir: File): JSONObject {
        val actions = JSONArray()
        val unrepairable = JSONArray()
        fun act(stage: String, text: String) {
            actions.put(JSONObject().put("stage", stage).put("text", text))
            journal(stage, text)
        }
        fun bad(stage: String, text: String) {
            // vc209 (Section 2): an unrepairable report gains
            // the diagnosis her learned source knowledge can
            // give it — owner, connections, cause, fix — before
            // it is queued or journalled, so both roads carry it.
            val enriched = withDiagnosis(stage, text)
            unrepairable.put(enriched)
            synchronized(pending) {
                if (pending.none { it.text == enriched }) {
                    pending.add(PendingReport(NovaStore.accountScope, enriched))
                }
            }
            persistPending()
            journal(stage, enriched)
            try { maybeStartApprovedAutoRepair(stage, enriched) } catch (e: Exception) { notePassFailure("auto-repair-plan", e) }
        }
        // Store first: a rollback replaces the in-memory root,
        // and later journal lines must land in the RESTORED
        // store, not the bare one it replaced.
        try {
            checkStore(filesDir, ::act, ::bad)
        } catch (e: Exception) {
            journal("store-check", "My store check itself failed: ${e.message} — the pass continued with the other checks.")
        }
        // Fix 11 expansion: crash-loop safe recovery first
        // (it may restore the store the later checks read),
        // then the manifest + verified-backup + settings
        // checks, then the pending update's health verdict.
        try {
            checkCrashLoopRecovery(filesDir, ::act)
        } catch (e: Exception) {
            notePassFailure("crashloop-check", e)
        }
        try {
            checkManifestAndSettings(filesDir, ::act, ::bad)
        } catch (e: Exception) {
            notePassFailure("manifest-check", e)
        }
        try {
            checkSemanticNulls(filesDir, ::act, ::bad)
        } catch (e: Exception) {
            notePassFailure("semantic-check", e)
        }
        try {
            checkUpdateHealth(filesDir, ::act, ::bad)
        } catch (e: Exception) {
            notePassFailure("update-health-check", e)
        }
        try {
            checkCrashRecord(filesDir, ::act)
        } catch (e: Exception) {
            notePassFailure("crash-check", e)
        }
        try {
            checkDerived(filesDir, ::act)
        } catch (e: Exception) {
            notePassFailure("derived-check", e)
        }
        try {
            checkVault(::act)
        } catch (e: Exception) {
            notePassFailure("vault-check", e)
        }
        try {
            checkRegistry(::bad)
        } catch (e: Exception) {
            notePassFailure("registry-check", e)
        }
        // vc114 (R9): the system-level legs — the repairs her
        // own identity cannot perform, through the helper when
        // it is up; fail-closed and journal-only when it is not.
        try {
            // vc206 (B1): checkSystemLegs stood here — removed with the helper whole (see the note at its grave below).
        } catch (e: Exception) {
            notePassFailure("system-legs-check", e)
        }
        // Verified-good moment: the store parsed and the
        // pass ran — refresh the manifest and the snapshot
        // checksum registry from the bytes now on disk, so
        // the next pass verifies against THIS good state
        // (the manifest's "built on verified-good writes").
        try {
            if (NovaStore.isLoaded() && NovaStore.currentFile()?.exists() == true &&
                parseJson(readTextSafe(NovaStore.currentFile()!!)) != null
            ) {
                refreshRecoveryManifest(filesDir)
            }
        } catch (e: Exception) {
            notePassFailure("manifest-refresh", e)
        }
        deliverReports()
        return JSONObject()
            .put("ts", System.currentTimeMillis())
            .put("actions", actions)
            .put("unrepairable", unrepairable)
    }

        /* vc212: modelFileFault + checkModelFiles CUT with the local
       brain — they verified downloaded LOCAL model files against
       their pins, and no local models exist to download or
       verify. The heal pass's other device checks stand whole. */

    /** vc207 (the Linux repair): the stored-exec tool files
     *  under her Linux prefix — the packaging tools in
     *  opt/android (apk-build.sh, the bin tools, the kotlin
     *  launchers), the JDK's bin tools, and the JDK's lib helpers
     *  (jexec, jspawnhelper). Extraction now restores their
     *  bits (NovaLinux's chmod repair covers these trees),
     *  but a tree extracted by an older build — or stripped
     *  any other way — keeps the bitless files until the next
     *  full extraction; this leg restores the bits IN PLACE
     *  on the heal pass instead. Pure over the prefix dir,
     *  so host fixtures drive it without a device; the
     *  device pass below journals every restore. */
    fun linuxExecBitFaults(prefix: File): List<File> {
        val faults = ArrayList<File>()
        fun check(f: File) {
            if (f.isFile && !f.canExecute()) faults.add(f)
        }
        fun checkBin(dir: File) {
            val kids = dir.listFiles() ?: return
            for (k in kids) {
                // The .bat twins in the kotlin bin are Windows
                // launchers — stored 0644 in the payload, never
                // executable here, not tool files.
                if (k.isFile && !k.name.endsWith(".bat")) check(k)
            }
        }
        val optAndroid = File(prefix, "opt/android")
        check(File(optAndroid, "apk-build.sh"))
        checkBin(File(optAndroid, "bin"))
        checkBin(File(optAndroid, "kotlin/bin"))
        val jvmDir = File(prefix, "lib/jvm")
        val jdks = jvmDir.listFiles() ?: emptyArray()
        for (jdk in jdks) {
            if (!jdk.isDirectory) continue
            checkBin(File(jdk, "bin"))
            check(File(jdk, "lib/jexec"))
            check(File(jdk, "lib/jspawnhelper"))
        }
        return faults
    }

    /** Restore the exec bits on [faults] in place; returns
     *  the files that took their bits back. Mirrors
     *  NovaLinux.chmodTree's treatment (readable+executable,
     *  owner-only=false). */
    fun restoreExecBits(faults: List<File>): List<File> {
        val restored = ArrayList<File>()
        for (f in faults) {
            try {
                f.setReadable(true, false)
                f.setExecutable(true, false)
                if (f.canExecute()) restored.add(f)
            } catch (e: Exception) {
                // A file that will not take its bits fails
                // honestly when something tries to run it.
            }
        }
        return restored
    }

    /** The device leg: check her Linux prefix's tool files
     *  and restore any stripped exec bits, witnessed in the
     *  heal journal like every other leg's repair. */
    fun checkLinuxExecBits(ctx: Context) {
        try {
            val prefix = NovaLinux.prefixDir(ctx)
            if (!prefix.isDirectory) return
            val faults = linuxExecBitFaults(prefix)
            if (faults.isEmpty()) return
            val restored = restoreExecBits(faults)
            for (f in restored) {
                journal(
                    "linux-exec-bits",
                    "A Linux tool file (${f.relativeTo(prefix).path}) had lost its executable bit, " +
                        "so I restored it in place — the tool can run again; nothing else was touched."
                )
            }
            val stillBroken = faults - restored.toSet()
            for (f in stillBroken) {
                journal(
                    "linux-exec-bits",
                    "A Linux tool file (${f.relativeTo(prefix).path}) has lost its executable bit " +
                        "and would not take it back — it will fail honestly when something tries to run it."
                )
            }
        } catch (e: Exception) {
            notePassFailure("linux-exec-bits-check", e)
        }
    }

    /**
     * Audit P-12: the healer journals its OWN pass failures.
     * Every check above runs inside a guard so one failure
     * never takes the pass down — the guard's other half is
     * this record: stage "pass-failure", kind "selfheal",
     * naming the check and the error. (The store check keeps
     * its original dedicated line; it predates this helper.)
     */
    fun notePassFailure(stage: String, e: Exception) {
        journal(
            "pass-failure",
            "My $stage itself failed: ${e.javaClass.simpleName}: ${e.message ?: "no message"} — " +
                "the rest of the pass continued; nothing was hidden."
        )
    }

    /** Test-visible: evaluate auto-repair decision for given signals/mode (no side effects). */
    fun planAutoRepairForTest(signals: List<NovaRepairPlanner.Signal>, mode: String): NovaRepairPlanner.Plan =
        NovaRepairPlanner.select(signals, NovaRepairPlanner.modeFromApproval(mode))

    // ---------------- bundled assets (audit E-4 / E-S1) ----------------

    /** One bundled asset's expected shape: [kind] is "text"
     *  (at least [min] chars of non-blank text), "object" (a
     *  JSON object with at least [min] keys) or "array" (a
     *  JSON array with at least [min] entries). [role] is the
     *  plain-words consequence when it fails. */
    private data class AssetSpec(val name: String, val kind: String, val min: Int, val role: String)

    // vc195 strip (owner's order, 2026-11-29): the model
    // catalogue, the roster index and the skills index no
    // longer ship as bundled assets — the census names only
    // what ships.
    // BUILD 105 RESTORE (owner's order, 2026-11-29 21:34
    // EST; RP-105R): the three are PUT BACK IN — the assets
    // ship again from this build, so the census names them
    // again, in their vc194 form below. (The documents
    // library, the knowledge bundle and the law book stay
    // out; nothing of theirs is named here.)
    private val ASSET_SPECS = listOf(
        AssetSpec("phone-core.txt", "text", 500, "that text steers every turn I take"),
        AssetSpec("nova-contract.txt", "text", 500, "that text carries my tool contract on every turn"),
        AssetSpec("model-catalogs.json", "object", 1, "the model catalogue reads from it"),
        AssetSpec("roster/index.json", "array", 1, "my specialist roster is indexed from it"),
        AssetSpec("nova-skills-index.json", "object", 1, "the skill shelf is indexed from it") // vc92 Lane G: index renamed hers
    )

    /**
     * The pure core of the asset check: given a loader (asset
     * name → its text, or null when the read itself failed),
     * return one exact failure line per bundled asset that
     * does not load non-empty in its shipped shape. Host
     * fixtures drive this with a fake loader; the device pass
     * below drives it with the real asset reader. An asset
     * that loads in shape produces NO line.
     */
    fun bundledAssetFailures(load: (String) -> String?): List<String> {
        val out = mutableListOf<String>()
        for (spec in ASSET_SPECS) {
            val text = try {
                load(spec.name)
            } catch (e: Exception) {
                null
            }
            val problem: String? = when {
                text == null -> "could not be read at all"
                text.isBlank() -> "read back empty (0 usable chars)"
                spec.kind == "text" && text.length < spec.min ->
                    "read back at ${text.length} chars, below the ${spec.min}-char floor its shipped shape carries"
                spec.kind == "object" -> {
                    val parsed = parseJson(text)
                    when {
                        parsed == null -> "did not parse as a JSON object"
                        parsed.length() < spec.min -> "parsed as a JSON object with ${parsed.length()} keys, below its shipped shape"
                        else -> null
                    }
                }
                spec.kind == "array" -> {
                    val parsed = try {
                        JSONArray(text)
                    } catch (e: Exception) {
                        null
                    }
                    when {
                        parsed == null -> "did not parse as a JSON array"
                        parsed.length() < spec.min -> "parsed as a JSON array with ${parsed.length()} entries, below its shipped shape"
                        else -> null
                    }
                }
                else -> null
            }
            if (problem != null) {
                out.add(
                    "My bundled asset '${spec.name}' failed its load check: it $problem. " +
                        "That is not cosmetic — ${spec.role}. Bundled files are read-only inside the app, " +
                        "so I cannot repair this myself; it needs a fixed build. Until then I am running " +
                        "without that asset, and I am naming it instead of running silently on empty."
                )
            }
        }
        return out
    }

    /**
     * One asset-verification pass over a loader: every failure
     * is journalled (stage "asset-verify") and queued for the
     * watchdog log through the same scoped pending queue
     * as every other unrepairable report here. Returns
     * {ts, failures:[text]}. Bundled assets are never
     * "repaired" and never wiped — they are named.
     */
    fun checkBundledAssets(load: (String) -> String?): JSONObject {
        val failures = bundledAssetFailures(load)
        for (text in failures) {
            // vc209 (Section 2): the report gains the
            // diagnosis her learned source knowledge can
            // give it, on the queue and journal roads alike.
            val enriched = withDiagnosis("asset-verify", text)
            synchronized(pending) {
                if (pending.none { it.text == enriched }) {
                    pending.add(PendingReport(NovaStore.accountScope, enriched))
                }
            }
            journal("asset-verify", enriched)
        }
        if (failures.isNotEmpty()) persistPending()
        if (failures.isNotEmpty()) deliverReports()
        val arr = JSONArray()
        for (f in failures) arr.put(f)
        return JSONObject().put("ts", System.currentTimeMillis()).put("failures", arr)
    }

    /** The device pass: verify the bundled assets through the
     *  real asset reader. Runs on the periodic thread beside
     *  the model-file check. */
    fun checkBundledAssets(ctx: Context) {
        checkBundledAssets { name ->
            try {
                ctx.assets.open(name).bufferedReader(Charsets.UTF_8).readText()
            } catch (e: Exception) {
                null
            }
        }
    }

    // ---------------- vc125: the source library witness (design §1.4 / §4.4) ----------------

    /**
     * The pure marker leg of the source witness: "" when
     * [markerText] names THIS build (its [versionCode] and
     * pinned [sha]) in the marker grammar
     * (NovaLinuxCore.sourceMarkerText — exactly
     * [versionCode, sha, ""] after trimming), else one
     * plain-words problem naming exactly which way the
     * marker is wrong — no marker at all, an unreadable
     * marker, a stale versionCode (the wording carries BOTH
     * version numbers, the marker's and this build's), or
     * another checksum. Host fixtures drive this without a
     * device; the device pass below reads the real marker.
     */
    fun sourceMarkerProblem(markerText: String?, versionCode: Int, sha: String): String {
        if (markerText.isNullOrBlank()) {
            return "no source marker — her source library has not been extracted on this phone, or its extraction never finished"
        }
        val parts = markerText.trim().split(":")
        val markerVc = parts.getOrNull(0)?.toIntOrNull()
        if (parts.size != 3 || markerVc == null || parts[2].isNotEmpty()) {
            return "no readable source marker — the marker on disk is not in its own form, so the library cannot be trusted as current"
        }
        if (markerVc != versionCode) {
            return "her source library is stale — its marker names versionCode $markerVc, but this build is $versionCode, so she would be reading source that is not hers as shipped"
        }
        if (parts[1] != sha) {
            return "her source library's checksum does not match this build's pinned checksum — the library on disk is not the bundle this build shipped"
        }
        return ""
    }

    /**
     * The device pass of the source witness (design §1.4 /
     * §4.4): the bundled source asset opens, the extraction
     * marker names this build, and the extracted library
     * matches its INDEX.md file for file (the pure index
     * leg is NovaLinuxCore.sourceIndexProblems). Every problem is
     * journalled (stage "source-verify") and queued for the
     * chat report door through the same scoped pending queue
     * as [checkBundledAssets] (synchronized(pending),
     * NovaStore.accountScope, persistPending(),
     * deliverReports()). The library is never "repaired"
     * here and never wiped — a failure is named as a defect
     * for a fixed build, with its consequence stated:
     * without the library, diagnosis falls back to
     * description-level.
     */
    fun checkSourceLibrary(ctx: Context) {
        val problems = mutableListOf<String>()
        // The bundled asset itself: it must open.
        try {
            ctx.assets.open(NovaLinuxCore.SOURCE_ASSET).use { }
        } catch (e: Exception) {
            problems.add("the bundled source asset '${NovaLinuxCore.SOURCE_ASSET}' could not be opened at all")
        }
        // The marker: it must name this build.
        val markerText = try {
            val marker = File(NovaLinux.rootDir(ctx), NovaLinuxCore.SOURCE_MARKER_NAME)
            if (marker.isFile) marker.readText(Charsets.UTF_8).trim() else null
        } catch (e: Exception) {
            null
        }
        val markerProblem = sourceMarkerProblem(
            markerText, NovaSourcePin.VERSION_CODE, NovaLinuxCore.SOURCE_SHA256
        )
        if (markerProblem.isNotEmpty()) problems.add(markerProblem)
        // The extracted tree against its index: walk the
        // library computing rel → sha256; INDEX.md itself is
        // passed presence-only (it is the map, not a hashed
        // entry in it) and read as the index text.
        val srcDir = NovaLinux.sourceDir(ctx)
        val actual = mutableMapOf<String, String>()
        var indexText: String? = null
        var indexFound = false
        try {
            if (srcDir.isDirectory) {
                val files = srcDir.walkTopDown().filter { it.isFile }.toList()
                for (f in files) {
                    val rel = f.relativeTo(srcDir).path.replace(File.separatorChar, '/')
                    if (rel == "INDEX.md") {
                        actual[rel] = "-"
                        indexFound = true
                        indexText = try {
                            f.readText(Charsets.UTF_8)
                        } catch (e: Exception) {
                            null
                        }
                    } else {
                        val sha = NovaRecovery.sha256File(f)
                        if (sha != null) {
                            actual[rel] = sha
                        } else {
                            problems.add("her source library's file $rel could not be read for its checksum")
                            // Presence is witnessed and the
                            // hash failure is the problem above,
                            // so the index leg does not report
                            // the same file a second way.
                            actual[rel] = "-"
                        }
                    }
                }
            }
        } catch (e: Exception) {
            problems.add("her source library's extracted tree could not be walked at all: ${e.javaClass.simpleName}: ${e.message ?: "no message"}")
        }
        // vc137 (fallback audit E-29 / the source-library
        // inspection): the two empty cases are DIFFERENT
        // facts and are no longer conflated — when no
        // INDEX.md stands on disk at all, the wording says
        // exactly that (the library has not been extracted);
        // the row-grammar problems ("carries no file rows")
        // are computed only for an index that EXISTS. The
        // pre-fix shape fed an empty string for both, so a
        // never-extracted library was reported in the
        // grammar of a corrupt one.
        if (!indexFound) {
            problems.add("no source index on disk — her source library has not been extracted on this phone")
        } else {
            problems.addAll(NovaLinuxCore.sourceIndexProblems(indexText ?: "", actual))
        }
        for (problem in problems) {
            val text =
                "My source library failed its check: $problem. " +
                    "That is not cosmetic — I am running without my source library, so diagnosis falls back to " +
                    "description-level instead of reading the failing system's real code. Bundled files are " +
                    "read-only inside the app, so I cannot repair this myself; it needs a fixed build."
            // vc209 (Section 2): the report gains the
            // diagnosis her learned source knowledge can
            // give it (her source library's own break is the
            // one break whose owner she knows first-hand).
            val enriched = withDiagnosis("source-verify", text)
            synchronized(pending) {
                if (pending.none { it.text == enriched }) {
                    pending.add(PendingReport(NovaStore.accountScope, enriched))
                }
            }
            journal("source-verify", enriched)
        }
        if (problems.isNotEmpty()) persistPending()
        if (problems.isNotEmpty()) deliverReports()
    }

    // ---------------- vc209: she learns her source, her framework, her components (Section 2) ----------------

    /** The learned map the diagnosis legs read: her
     *  studied files + her component roster, as persisted
     *  by the study leg in [STUDY_STATE_FILE]. */
    private data class LearnedMap(
        val studies: List<NovaSelfKnowledge.FileStudy>,
        val roster: List<NovaSelfKnowledge.Component>
    )

    @Volatile private var learnedMapCache: LearnedMap? = null
    @Volatile private var learnedMapStamp: String = ""

    private fun studyStateFile(): File? = storeHealDir()?.let { File(it, STUDY_STATE_FILE) }

    private fun loadStudyState(): JSONObject? {
        val f = studyStateFile() ?: return null
        return try {
            if (f.isFile) JSONObject(f.readText(Charsets.UTF_8)) else null
        } catch (e: Exception) {
            null
        }
    }

    private fun parseStudies(arr: JSONArray?): List<NovaSelfKnowledge.FileStudy> {
        if (arr == null) return emptyList()
        val out = ArrayList<NovaSelfKnowledge.FileStudy>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            fun strings(key: String): List<String> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.optString(it, "") }.filter { it.isNotEmpty() }
            }
            out.add(
                NovaSelfKnowledge.FileStudy(
                    rel = o.optString("rel", ""),
                    name = o.optString("name", ""),
                    road = o.optString("road", ""),
                    declarations = strings("declarations"),
                    stages = strings("stages")
                )
            )
        }
        return out
    }

    private fun parseRoster(arr: JSONArray?): List<NovaSelfKnowledge.Component> {
        if (arr == null) return emptyList()
        val out = ArrayList<NovaSelfKnowledge.Component>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val a = o.optJSONArray("connects")
            out.add(
                NovaSelfKnowledge.Component(
                    name = o.optString("name", ""),
                    kind = o.optString("kind", ""),
                    does = o.optString("does", ""),
                    connects = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it, "") }.filter { it.isNotEmpty() }
                )
            )
        }
        return out
    }

    private fun studiesToJson(studies: List<NovaSelfKnowledge.FileStudy>): JSONArray {
        val arr = JSONArray()
        for (s in studies) {
            arr.put(
                JSONObject()
                    .put("rel", s.rel).put("name", s.name).put("road", s.road)
                    .put("declarations", JSONArray(s.declarations))
                    .put("stages", JSONArray(s.stages))
            )
        }
        return arr
    }

    private fun rosterToJson(roster: List<NovaSelfKnowledge.Component>): JSONArray {
        val arr = JSONArray()
        for (c in roster) {
            arr.put(
                JSONObject()
                    .put("name", c.name).put("kind", c.kind).put("does", c.does)
                    .put("connects", JSONArray(c.connects))
            )
        }
        return arr
    }

    /** The persisted learned map, cached on the state
     *  file's stamp (path + modified + length) so a report
     *  leg never re-reads it per report. An absent or
     *  unreadable state is an empty map — reports then
     *  stand exactly as their wards wrote them. */
    private fun loadLearnedMap(): LearnedMap {
        val f = studyStateFile() ?: return LearnedMap(emptyList(), emptyList())
        val stamp = try {
            if (f.isFile) "${f.absolutePath}:${f.lastModified()}:${f.length()}" else ""
        } catch (e: Exception) {
            ""
        }
        if (stamp.isEmpty()) return LearnedMap(emptyList(), emptyList())
        val cached = learnedMapCache
        if (cached != null && learnedMapStamp == stamp) return cached
        val state = loadStudyState() ?: return LearnedMap(emptyList(), emptyList())
        val map = LearnedMap(parseStudies(state.optJSONArray("studies")), parseRoster(state.optJSONArray("roster")))
        learnedMapCache = map
        learnedMapStamp = stamp
        return map
    }

    /** A defect report, plus the diagnosis her learned
     *  source knowledge can give it — appended only when
     *  the map locates the break; an unlocated break keeps
     *  its report byte for byte. Knowledge only: this
     *  names the owner, the cause and the fix; it changes
     *  nothing and repairs nothing. */
    private fun withDiagnosis(stage: String, text: String): String {
        val map = try {
            loadLearnedMap()
        } catch (e: Exception) {
            null
        } ?: return text
        if (map.studies.isEmpty() && map.roster.isEmpty()) return text
        val appendix = NovaSelfKnowledge.diagnosisAppendix(stage, text, map.studies, map.roster)
        return if (appendix.isEmpty()) text else "$text $appendix"
    }

    /**
     * The study leg (vc209, Section 2): on the heal pass's
     * quiet cadence, learn the carried source library the
     * witness verifies. The walk fingerprints every source
     * file (the witness's own shape); only files whose
     * fingerprint moved are READ and studied — at most
     * [STUDY_MAX_PER_PASS] a pass, so a fresh library
     * completes over the first passes. Each studied file
     * files a cabinet knowledge note in her words through
     * NovaLearn's door (pack [STUDY_PACK], basis SELF_STUDY;
     * the door's own fingerprint discipline and his-edit
     * rule stand untouched), and the framework + roster
     * notes re-file only when the derived map itself
     * changes. The learned state (index, studies, roster)
     * persists in the heal folder for the diagnosis legs.
     *
     * The leg writes NOTHING of Nova herself: the library
     * is read-only to it, the notes are cabinet knowledge,
     * and the state file is heal bookkeeping. A store that
     * is not loaded, or a vault not yet migrated, simply
     * defers the filing — unfiled files stay unstudied in
     * the index and retry on a later pass.
     */
    fun checkSourceStudy(ctx: Context) {
        val srcDir = NovaLinux.sourceDir(ctx)
        if (!srcDir.isDirectory) return
        if (!NovaStore.isLoaded()) return
        val storeDir = NovaStore.currentFile()?.parentFile ?: return
        val healDir = storeHealDir() ?: return
        val filesByRel = sortedMapOf<String, File>()
        try {
            srcDir.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(srcDir).path.replace(File.separatorChar, '/')
                if (rel.endsWith(".kt") || rel.endsWith(".java") || rel == "AndroidManifest.xml") {
                    filesByRel[rel] = f
                }
            }
        } catch (e: Exception) {
            return
        }
        if (filesByRel.isEmpty()) return
        val current = HashMap<String, String>()
        for ((rel, f) in filesByRel) {
            val sha = NovaRecovery.sha256File(f)
            if (sha != null) current[rel] = sha
        }
        val state = loadStudyState()
        val priorIndex = HashMap<String, String>()
        state?.optJSONObject("index")?.let { obj ->
            for (k in obj.keys()) priorIndex[k] = obj.optString(k, "")
        }
        val priorStudies = parseStudies(state?.optJSONArray("studies"))
        val priorRoster = parseRoster(state?.optJSONArray("roster"))
        val changedAll = NovaSelfKnowledge.changedRels(priorIndex, current)
        if (changedAll.isEmpty() && priorStudies.isNotEmpty()) return
        val changed = changedAll.take(STUDY_MAX_PER_PASS)
        val texts = HashMap<String, String>()
        for (rel in changed) {
            val f = filesByRel[rel] ?: continue
            try {
                texts[rel] = f.readText(Charsets.UTF_8)
            } catch (e: Exception) {
            }
        }
        val names = filesByRel.keys.map { it.substringAfterLast('/') }
        val newStudies = texts.entries.map { (rel, text) -> NovaSelfKnowledge.studyFile(rel, text) }
        val merged = LinkedHashMap<String, NovaSelfKnowledge.FileStudy>()
        for (s in priorStudies) merged[s.rel] = s
        for (s in newStudies) merged[s.rel] = s
        val studies = merged.values.filter { current.containsKey(it.rel) }.sortedBy { it.rel }
        val priorConnects = priorRoster.filter { it.kind == "source file" }.associate { it.name to it.connects }
        val connectionsByFile = HashMap<String, List<String>>()
        for (s in studies) {
            val t = texts[s.rel]
            connectionsByFile[s.name] =
                if (t != null) NovaSelfKnowledge.connectionsFor(t, names, s.name)
                else priorConnects[s.name] ?: emptyList()
        }
        fun carriedText(simple: String): String {
            val rel = filesByRel.keys.firstOrNull { it.substringAfterLast('/') == simple } ?: return ""
            return try {
                filesByRel[rel]?.readText(Charsets.UTF_8) ?: ""
            } catch (e: Exception) {
                ""
            }
        }
        val roster = NovaSelfKnowledge.roster(
            carriedText("NovaBrains.kt"), carriedText("NovaConnectors.kt"),
            carriedText("NovaSettings.kt"), carriedText("AndroidManifest.xml"),
            studies, connectionsByFile
        )
        val now = System.currentTimeMillis()
        var filedCount = 0
        val advanced = HashMap<String, String>()
        for (s in newStudies) {
            val text = texts[s.rel] ?: continue
            val note = NovaSelfKnowledge.noteFor(s, connectionsByFile[s.name] ?: emptyList()).copy(sourceText = text)
            val outcome = try {
                NovaLearn.fileDistillation(
                    storeDir, note.source, note.l0, note.l1, note.body, note.sourceText,
                    STUDY_PACK, false, NovaLearn.Basis.SELF_STUDY, now
                )
            } catch (e: Exception) {
                null
            }
            when (outcome) {
                NovaLearn.FileOutcome.FILED, NovaLearn.FileOutcome.UPDATED,
                NovaLearn.FileOutcome.UNCHANGED, NovaLearn.FileOutcome.OWNER_EDIT_KEPT -> {
                    current[s.rel]?.let { advanced[s.rel] = it }
                    filedCount++
                }
                else -> {
                    // The filing did not land (no vault yet):
                    // the file stays unstudied in the index
                    // and retries on a later pass.
                }
            }
        }
        val framework = NovaSelfKnowledge.frameworkText(studies)
        val rosterBody = NovaSelfKnowledge.rosterText(roster)
        var frameworkFp = state?.optString("frameworkFp", "") ?: ""
        var rosterFp = state?.optString("rosterFp", "") ?: ""
        if (NovaSelfKnowledge.fingerprint(framework) != frameworkFp) {
            val o = try {
                NovaLearn.fileDistillation(
                    storeDir, "her framework — the map of how her parts fit",
                    "Her framework", "How her parts fit and pass work to each other, learned from her own carried source.",
                    framework, framework, STUDY_PACK, false, NovaLearn.Basis.SELF_STUDY, now
                )
            } catch (e: Exception) {
                null
            }
            if (o != null && o != NovaLearn.FileOutcome.NO_VAULT && o != NovaLearn.FileOutcome.REFUSED_UNAPPROVED) {
                frameworkFp = NovaSelfKnowledge.fingerprint(framework)
            }
        }
        if (NovaSelfKnowledge.fingerprint(rosterBody) != rosterFp) {
            val o = try {
                NovaLearn.fileDistillation(
                    storeDir, "her components — the full roster",
                    "Her components", "Every part she is made of, by name, learned from her own carried source.",
                    rosterBody, rosterBody, STUDY_PACK, false, NovaLearn.Basis.SELF_STUDY, now
                )
            } catch (e: Exception) {
                null
            }
            if (o != null && o != NovaLearn.FileOutcome.NO_VAULT && o != NovaLearn.FileOutcome.REFUSED_UNAPPROVED) {
                rosterFp = NovaSelfKnowledge.fingerprint(rosterBody)
            }
        }
        val newIndex = HashMap<String, String>()
        for ((rel, fp) in current) {
            when {
                advanced.containsKey(rel) -> newIndex[rel] = fp
                changedAll.contains(rel) -> priorIndex[rel]?.let { newIndex[rel] = it }
                else -> newIndex[rel] = fp
            }
        }
        val out = JSONObject()
        val idx = JSONObject()
        for ((rel, fp) in newIndex) idx.put(rel, fp)
        out.put("index", idx)
        out.put("frameworkFp", frameworkFp)
        out.put("rosterFp", rosterFp)
        out.put("studies", studiesToJson(studies))
        out.put("roster", rosterToJson(roster))
        try {
            healDir.mkdirs()
            File(healDir, STUDY_STATE_FILE).writeText(out.toString())
            learnedMapCache = null
        } catch (e: Exception) {
        }
        if (filedCount > 0) {
            journal(
                "source-study",
                "I studied $filedCount file(s) of my own source this pass and refreshed my map of my framework and components — filed in my cabinet under '$STUDY_PACK'. The knowledge is for diagnosis: when a ward finds a break no standing repair covers, my report now names the owner, the likely cause and the fix."
            )
        }
    }

    // ---------------- reports ----------------

    /** Housekeeping reports still waiting to be written to
     *  the watchdog log. */
    fun pendingReports(): List<String> {
        loadPersistedPending()
        return synchronized(pending) { pending.map { it.text } }
    }

    /** Account transition (NovaReseal): queued reports belong
     *  to the outgoing account's session — the queue clears so
     *  nothing raised under one account can land under another
     *  (panel seat-3 m1). The persisted file is NOT cleared
     *  here: it lives in the outgoing account's own
     *  partition, is only ever read while that account's
     *  store is loaded, and its entries stay scope-stamped —
     *  so the outgoing account's unlanded reports are still
     *  owed to it on its next sign-in, and nothing can cross
     *  into the incoming account's session. */
    fun resetForAccountSwitch() {
        synchronized(pending) { pending.clear() }
    }

    // ---------------- vc92 Fix 11: the watch pass's report door ----------------

    /** The self-observation pass's reporter: healed lines and
     *  defect lines alike journal under kind "selfheal" and —
     *  BUILD 69, the silencing order (owner, 2026-11-24
     *  01:42–01:44 EST) — are written to the WATCHDOG LOG in
     *  her records instead of being posted into his chat. The
     *  repairs still happen; the log is their receipt book.
     *  (Pre-69 this door landed the lines in chat through the
     *  scoped queue; the queue below remains as the not-yet-
     *  landed buffer for a store that is not loaded yet.) */
    private val watchReporter = object : NovaSelfWatch.Reporter {
        override fun healed(text: String) = queueWatchReport("selfwatch-healed", text)
        override fun defect(text: String) = queueWatchReport("selfwatch-defect", text)
    }

    private fun queueWatchReport(stage: String, text: String) {
        // vc209 (Section 2): a defect (never a heal) gains
        // the diagnosis her learned source knowledge can
        // give it, on both the journal and the log roads.
        val enriched = if (stage == "selfwatch-defect") withDiagnosis(stage, text) else text
        journal(stage, enriched)
        val kind = if (stage == "selfwatch-healed") {
            NovaWatchdogLog.KIND_HEALED
        } else {
            NovaWatchdogLog.KIND_DEFECT
        }
        // The log is the delivery now. Only when the store is
        // not loaded yet (no log to write to) does the line
        // take the pending buffer, whose drain writes it to
        // the log at the first loaded seam — never to chat.
        if (!NovaWatchdogLog.recordLine(kind, enriched)) {
            queueReportOnly(enriched)
        }
    }

    /** Queue a housekeeping report WITHOUT journalling it
     *  again (the caller already journalled through act).
     *  BUILD 69: the queue drains to the watchdog log, not to
     *  chat — see [deliverReports]. */
    private fun queueReportOnly(text: String) {
        synchronized(pending) {
            if (pending.none { it.text == text }) {
                pending.add(PendingReport(NovaStore.accountScope, text))
            }
        }
        persistPending()
        deliverReports()
    }

    /** Drain queued housekeeping reports into the WATCHDOG
     *  LOG (BUILD 69, the silencing order). Pre-69 this door
     *  surfaced each report in chat through the note door;
     *  the drain, its call sites, and its account-scope rule
     *  are unchanged — only the destination moved, from his
     *  chat to her records. A report that cannot land (store
     *  not loaded) stays queued — the coordinator seam drains
     *  again once the face is up (work/close-selfheal.md). */
    fun deliverReports() {
        if (!NovaStore.isLoaded()) return
        loadPersistedPending()
        val session = NovaAccounts.sessionId()
        for (entry in synchronized(pending) { pending.toList() }) {
            // Seat-3 m1: a report raised under another account
            // (a heal pass that straddled a switch) is dropped,
            // never written into this session's records.
            if (entry.scope != session) {
                synchronized(pending) { pending.remove(entry) }
                continue
            }
            try {
                if (NovaWatchdogLog.recordLine(NovaWatchdogLog.KIND_HOUSEKEEPING, entry.text)) {
                    synchronized(pending) { pending.remove(entry) }
                }
                // A failed log write stays queued for the
                // next drain — the record is never dropped.
            } catch (e: Exception) {
                // Stays queued for the drain seam.
            }
        }
        // The removals above (landed + scope-dropped) are
        // written through as-is, so a delivered report is
        // never resurrected by the persisted copy.
        persistPending(mergeFirst = false)
    }

    // ---------------- automatic repair (standing approval A) ----------------

    @Volatile private var autoRepairInFlight = false

    private fun maybeStartApprovedAutoRepair(stage: String, detail: String) {
        if (!NovaStore.isLoaded()) return
        // Only run automatic repair when standing approval allows (model A).
        val mode = try { NovaGate.autoRepairMode() } catch (_: Exception) { "ask" }
        val signals = detectRepairSignals(stage, detail)
        val plan = NovaRepairPlanner.select(signals, NovaRepairPlanner.modeFromApproval(mode))
        if (plan.action == NovaRepairPlanner.Action.NONE) return
        // Integrity/signing risks are never handed off for automatic source repair.
        if (signals.any { it.integrityRisk }) {
            journal("auto-repair", "Auto-repair refused (integrity/signing risk): ${plan.reason} [$stage]")
            return
        }
        // For source/build/test class issues (no safe local fix), hand off diagnostic
        // evidence to the Powers workshop automatically under standing approval.
        val needsPowers = signals.any {
            it.id.startsWith("source-") || it.id == "build-failed" || it.id == "tests-failed"
        }
        if (needsPowers) {
            try { sendDiagnosticToPowers(stage, detail, signals) } catch (e: Exception) { notePassFailure("auto-repair-handoff", e) }
            return
        }
        if (plan.action == NovaRepairPlanner.Action.REPORT_ONLY) {
            journal("auto-repair", "Auto-repair not started: ${plan.reason} [$stage]")
            return
        }
        if (plan.requiresApproval) {
            // Standing approval does not cover this; do not prompt. Report only.
            journal("auto-repair", "Auto-repair blocked (needs standing approval): ${plan.reason} [$stage]")
            return
        }
        if (autoRepairInFlight) return
        autoRepairInFlight = true
        try {
            executeApprovedAutoRepair(plan, stage, detail)
        } finally {
            autoRepairInFlight = false
        }
    }

    /** Phone-side diagnostic evidence for Powers (sent via NovaLink when auto-repair is approved). */
    fun diagnosticEvidence(stage: String, detail: String): JSONObject {
        val signals = detectRepairSignals(stage, detail)
        val arr = org.json.JSONArray()
        for (sg in signals) arr.put(org.json.JSONObject().put("id", sg.id).put("detail", sg.detail).put("repairable", sg.repairable).put("integrityRisk", sg.integrityRisk))
        return org.json.JSONObject()
            .put("source", "nova-phone")
            .put("stage", stage)
            .put("detail", detail)
            .put("signals", arr)
            .put("ts", System.currentTimeMillis())
            .put("accountScope", NovaStore.accountScope)
    }

    private fun detectRepairSignals(stage: String, detail: String): List<NovaRepairPlanner.Signal> {
        val s = stage.lowercase()
        val d = detail.lowercase()
        val signals = mutableListOf<NovaRepairPlanner.Signal>()
        // Integrity/signing risks: never auto-repair.
        if (s.contains("integrity") || d.contains("integrity mismatch") || d.contains("signature") || d.contains("lineage") || d.contains("tamper")) {
            signals.add(NovaRepairPlanner.Signal("integrity-risk", detail = detail, integrityRisk = true))
        }
        when {
            s.contains("store-unrepairable") || d.contains("could not repair it myself") || d.contains("store file was damaged") ->
                signals.add(NovaRepairPlanner.Signal("store-corrupt", detail = detail, repairable = true))
            s.contains("settings-lost") || s.contains("settings") && d.contains("settings key") ->
                signals.add(NovaRepairPlanner.Signal("settings-lost", detail = detail, repairable = true))
            s.contains("manifest") && d.contains("drift") && !d.contains("mismatch") ->
                signals.add(NovaRepairPlanner.Signal("manifest-drift-healthy", detail = detail, repairable = true))
            s.contains("source") && (d.contains("missing") || d.contains("not found")) ->
                signals.add(NovaRepairPlanner.Signal("source-missing", detail = detail, repairable = true))
            s.contains("source") && d.contains("stale") ->
                signals.add(NovaRepairPlanner.Signal("source-stale", detail = detail, repairable = true))
            s.contains("build") && (d.contains("failed") || d.contains("compile") || d.contains("error")) ->
                signals.add(NovaRepairPlanner.Signal("build-failed", detail = detail, repairable = true))
            s.contains("test") && (d.contains("failed") || d.contains("failure")) ->
                signals.add(NovaRepairPlanner.Signal("tests-failed", detail = detail, repairable = true))
        }
        // Also look at live store/manifest state for automatic detection.
        try {
            val f = NovaStore.currentFile()
            if (f != null && f.exists()) {
                val raw = runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
                if (raw != null && raw.isNotBlank()) {
                    try { org.json.JSONObject(raw) } catch (_: Exception) {
                        if (signals.none { it.id == "store-corrupt" }) signals.add(NovaRepairPlanner.Signal("store-corrupt", detail = "store JSON unreadable", repairable = true))
                    }
                } else if (raw == null) {
                    if (signals.none { it.id == "store-corrupt" }) signals.add(NovaRepairPlanner.Signal("store-corrupt", detail = "store unreadable", repairable = true))
                }
            }
        } catch (_: Exception) {}
        return signals
    }

    private fun sendDiagnosticToPowers(stage: String, detail: String, signals: List<NovaRepairPlanner.Signal>) {
        try {
            val mode = try { NovaGate.autoRepairMode() } catch (_: Exception) { "ask" }
            if (mode != "free") {
                journal("auto-repair", "Diagnostic not sent to Powers (standing approval not free). [$stage]")
                return
            }
            val evidence = diagnosticEvidence(stage, detail)
            // Mark as standing-approved auto-repair request; Powers must still verify/workshop gates.
            val payload = org.json.JSONObject()
                .put("type", "phone_autorepair")
                .put("approved", true)
                .put("standingApproval", "autoRepair=free")
                .put("diagnostic", evidence)
            val ok = try { NovaLink.sendAuthedEnvelope(payload) } catch (e: Exception) { false }
            journal("auto-repair", if (ok) "Diagnostic evidence sent to Powers for isolated repair. [$stage]" else "Diagnostic evidence queued for reconnect and will be sent on authenticated link recovery. [$stage]")
        } catch (e: Exception) {
            notePassFailure("auto-repair-handoff", e)
        }
    }

    /**
     * Executes an already-approved (standing) smallest safe repair.
     * Snapshot first. Verify after. Roll back automatically on any failure.
     * Never fabricates source markers and never bypasses integrity checks.
     */
    private fun executeApprovedAutoRepair(plan: NovaRepairPlanner.Plan, stage: String, detail: String) {
        val target = NovaStore.currentFile() ?: run {
            journal("auto-repair", "Auto-repair aborted: no store file.")
            return
        }
        val dir = target.parentFile ?: run {
            journal("auto-repair", "Auto-repair aborted: no store dir.")
            return
        }
        val heal = File(dir, HEAL_DIR)
        val snaps = File(dir, "snapshots")
        snaps.mkdirs(); heal.mkdirs()

        // Snapshot first (verified checksum registered). Never fabricate.
        val snapFile = File(snaps, "auto-repair-${System.currentTimeMillis()}.json")
        try {
            if (target.exists()) {
                val bytes = target.readBytes()
                // Only snapshot parseable state; refuse to snapshot corrupt bytes as "good".
                org.json.JSONObject(String(bytes, Charsets.UTF_8))
                snapFile.writeBytes(bytes)
                NovaRecovery.registerSnapshotChecksums(heal, snaps)
                if (!NovaRecovery.snapshotVerifies(heal, snapFile)) {
                    throw IllegalStateException("Snapshot checksum verification failed")
                }
            } else {
                throw IllegalStateException("Store file missing; no verified snapshot possible")
            }
        } catch (e: Exception) {
            journal("auto-repair", "Auto-repair aborted (snapshot failed): ${e.message}")
            try { if (snapFile.exists()) snapFile.delete() } catch (_: Exception) {}
            return
        }
        journal("auto-repair", "Auto-repair starting (standing approval): ${plan.action} for [$stage] snapshot=${snapFile.name}")

        fun rollback(reason: String) {
            try {
                if (!NovaRecovery.snapshotVerifies(heal, snapFile)) throw IllegalStateException("Rollback snapshot failed verification")
                val parsed = parseJson(readTextSafe(snapFile)) ?: throw IllegalStateException("Rollback snapshot unreadable")
                NovaStore.installMigratedState(parsed)
                NovaStore.saveNow()
                    run {
                        val partition = dir
                        val h = File(partition, HEAL_DIR)
                        NovaRecovery.writeManifest(h, NovaRecovery.buildManifest(partition, coveredRelPaths(partition)))
                        NovaRecovery.registerSnapshotChecksums(h, File(partition, "snapshots"))
                    }
                journal("auto-repair", "Auto-repair rolled back after failure (${plan.action}): $reason")
            } catch (e: Exception) {
                journal("auto-repair", "Auto-repair FAILED and rollback failed (${plan.action}): $reason / ${e.message}")
            }
        }

        var error: String? = null
        try {
            when (plan.action) {
                NovaRepairPlanner.Action.RESTORE_STORE_FROM_VERIFIED_BACKUP,
                NovaRepairPlanner.Action.RESTORE_SETTINGS_FROM_VERIFIED_BACKUP -> {
                    // Smallest verified repair: restore from newest verified good snapshot (not the one we just took).
                    val good = newestGoodSnapshot(dir) ?: throw IllegalStateException("No verified good snapshot to restore")
                    if (good.first.name == snapFile.name) throw IllegalStateException("Only pre-repair snapshot exists; refusing unsafe restore")
                    NovaStore.installMigratedState(good.second)
                    NovaStore.saveNow()
                    // verify
                    val cur = NovaStore.currentFile() ?: throw IllegalStateException("Restored store missing")
                    org.json.JSONObject(cur.readText(Charsets.UTF_8))
                    run {
                        val partition = dir
                        val h = File(partition, HEAL_DIR)
                        NovaRecovery.writeManifest(h, NovaRecovery.buildManifest(partition, coveredRelPaths(partition)))
                        NovaRecovery.registerSnapshotChecksums(h, File(partition, "snapshots"))
                    }
                }
                NovaRepairPlanner.Action.REBASELINE_MANIFEST -> {
                    // Only rebaseline when current store parses and snapshot verified; never fabricate.
                    val cur = NovaStore.currentFile() ?: throw IllegalStateException("No store file")
                    org.json.JSONObject(cur.readText(Charsets.UTF_8))
                    run {
                        val partition = dir
                        val h = File(partition, HEAL_DIR)
                        NovaRecovery.writeManifest(h, NovaRecovery.buildManifest(partition, coveredRelPaths(partition)))
                        NovaRecovery.registerSnapshotChecksums(h, File(partition, "snapshots"))
                    }
                    val mf = File(heal, NovaRecovery.MANIFEST_FILE)
                    if (!mf.exists()) throw IllegalStateException("Manifest rebaseline failed")
                }
                NovaRepairPlanner.Action.REEXTRACT_SOURCE -> {
                    // Not auto-selected (needs verified signed bundle context). Never fabricate.
                    throw IllegalStateException("Source auto-repair not available without verified signed bundle context")
                }
                NovaRepairPlanner.Action.REPORT_ONLY, NovaRepairPlanner.Action.NONE -> {
                    throw IllegalStateException("No-op plan")
                }
            }
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }

        if (error != null) {
            rollback(error ?: "unknown")
            return
        }

        // Post-repair verification
        try {
            val cur = NovaStore.currentFile() ?: throw IllegalStateException("Store missing after repair")
            org.json.JSONObject(cur.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            rollback("Post-repair verification failed: ${e.message}")
            return
        }
        journal("auto-repair", "Auto-repair completed (${plan.action}) for [$stage]")
    }

    // ---------------- store ----------------

    private fun checkStore(
        filesDir: File,
        act: (String, String) -> Unit,
        bad: (String, String) -> Unit
    ) {
        if (!NovaStore.isLoaded()) return
        val f = NovaStore.currentFile() ?: return
        val dir = f.parentFile ?: return
        val processed = processedKeys(dir).toMutableSet()
        var dirty = false
        fun resolve(key: String, label: String) {
            val snap = newestGoodSnapshot(dir)
            when {
                storeRootBare() && snap != null -> {
                    NovaStore.installMigratedState(snap.second)
                    // vc206 (Section F): her restore shows in the chat as the grey strip.
                    NovaCheckpointRestore.note("her store, rolled back to her last good save ${snap.first.name.removeSuffix(".json")}")
                    act(
                        "store-rollback",
                        "My saved data file was damaged ($label), so I rolled back to my last good " +
                            "save (${snap.first.name.removeSuffix(".json")}) and kept the damaged file " +
                            "aside — nothing was deleted, and no other account's data was touched."
                    )
                }
                storeRootBare() -> bad(
                    "store-unrepairable",
                    "I found damage in my saved data and I could not repair it myself: the store file " +
                        "was damaged ($label) and I have no good earlier save to roll back to. The damaged " +
                        "file is kept aside under its corrupt-backup name — nothing was deleted — and what " +
                        "you see in the app now started fresh. I tried: reading the file, then every " +
                        "timestamped save in this account, newest first."
                )
                else -> {
                    // Live data is intact in memory: the repair is
                    // to rewrite the file from it — never to
                    // overwrite the owner's live data with a save.
                    NovaStore.saveNow()
                    act(
                        "store-rewrite",
                        "The store file on disk was damaged ($label), but the data I am holding is " +
                            "intact, so I rewrote the file from it — nothing was rolled back and " +
                            "nothing was lost."
                    )
                }
            }
            processed.add(key)
            dirty = true
        }
        // Quarantine backups NovaStore left at load: one incident each.
        val backups = dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(NovaStore.STORE_FILE + ".corrupt-") }
            ?.sortedBy { it.name } ?: emptyList()
        for (b in backups) {
            if (b.name !in processed) resolve(b.name, "kept aside as ${b.name}")
        }
        // Damage after load (or a vanished file) with no backup:
        // make the backup myself, then resolve the same way.
        val nowParses = if (f.exists()) parseJson(readTextSafe(f)) != null else false
        if (!f.exists()) {
            if (!storeRootBare()) {
                // The file vanished after load, but live data is
                // intact: rewrite it from memory. (A bare root
                // with no file is a fresh account, not damage.)
                NovaStore.saveNow()
                act(
                    "store-rewrite",
                    "The store file on disk was missing, but the data I am holding is intact, " +
                        "so I rewrote the file from it — nothing was rolled back and nothing was lost."
                )
            } else {
                val key = "storefile-missing"
                if (key !in processed && newestGoodSnapshot(dir) != null) resolve(key, "the store file was missing")
            }
        } else if (!nowParses && backups.isEmpty()) {
            val aside = File(dir, NovaStore.STORE_FILE + ".corrupt-" + System.currentTimeMillis() + ".json")
            try {
                f.copyTo(aside, overwrite = false)
                resolve(aside.name, "kept aside as ${aside.name}")
            } catch (e: Exception) {
                // Without a backup copy there is nothing safe to
                // resolve against; the next pass retries.
            }
        }
        if (dirty) saveProcessedKeys(dir, processed)
    }

    /** True when the loaded root holds nothing of the owner's —
     *  the fresh-start shape after an unreadable store file. */
    fun storeRootBare(): Boolean {
        if (!NovaStore.isLoaded()) return false
        val root = NovaStore.store()
        for (k in BARE_KEYS) {
            val a = root.optJSONArray(k)
            if (a != null && a.length() > 0) return false
        }
        return true
    }

    /** The newest snapshot in [dir] that is fit to restore
     *  from, or null: its recorded checksum verifies — the
     *  same verified-snapshot predicate the rollback and
     *  settings repairs use (NovaRecovery.snapshotVerifies)
     *  — AND its bytes parse. vc137 (fallback audit #8):
     *  this pick used to take the first snapshot that merely
     *  PARSED, so the store rollback could restore a
     *  checksum-failing backup over good state; a parse-only
     *  snapshot is unverified, never "good". Unverified
     *  snapshots are skipped, never quarantined from this
     *  read path — quarantine stays with the dedicated legs
     *  (the pre-update rollback, the manifest check). */
    fun newestGoodSnapshot(dir: File): Pair<File, JSONObject>? {
        val heal = File(dir, HEAL_DIR)
        val snaps = File(dir, "snapshots")
        val files = snaps.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") && !it.name.contains(NovaRecovery.TAMPERED_MARK) }
            ?.sortedByDescending { it.name } ?: return null
        for (sf in files) {
            if (!NovaRecovery.snapshotVerifies(heal, sf)) continue
            val parsed = parseJson(readTextSafe(sf))
            if (parsed != null) return sf to parsed
        }
        return null
    }

    // ---------------- crash record ----------------

    private fun checkCrashRecord(filesDir: File, act: (String, String) -> Unit) {
        val dir = healDir(filesDir)
        val cf = File(dir, CRASH_FILE)
        if (!cf.exists()) return
        val rec = parseJson(readTextSafe(cf))
        val what = rec?.optString("error", "")?.ifEmpty { "an unknown error" } ?: "an unreadable crash record"
        val ts = rec?.optLong("ts", System.currentTimeMillis()) ?: System.currentTimeMillis()
        try {
            cf.renameTo(File(dir, "crash-$ts.json"))
        } catch (e: Exception) {
        }
        act(
            "crash",
            "My previous run crashed ($what). I kept the crash record, ran my full checks, " +
                "and repaired what I could — details are in my journal."
        )
    }

    // ---------------- derived stores + caches ----------------

    private fun checkDerived(filesDir: File, act: (String, String) -> Unit) {
        if (NovaStore.isLoaded()) {
            // (The derived Feed digest used to be checked here;
            // the Feed's machinery was removed under the owner's
            // removal order — fence F-AN — so its section is an
            // inert store-format slot with no reader or writer,
            // and there is nothing left to rebuild.)
            // A leftover half-written save temp from a crashed
            // write (the real save is a different file, untouched).
            val f = NovaStore.currentFile()
            if (f != null) {
                val tmp = File(f.parentFile, NovaStore.STORE_FILE + ".tmp")
                if (tmp.exists() && System.currentTimeMillis() - tmp.lastModified() > STALE_TMP_MS && tmp.delete()) {
                    act(
                        "stale-tmp",
                        "Removed a leftover half-written save file from an interrupted write; " +
                            "the real save was not touched."
                    )
                }
            }
        }
        // Downloaded catalog caches: unreadable → removed; the
        // bundled catalog is the source of truth and the live
        // list refetches on its own schedule.
        for (name in CATALOG_CACHES) {
            val cf = File(filesDir, name)
            if (cf.exists() && parseJson(readTextSafe(cf)) == null && cf.delete()) {
                act(
                    "catalog-cache",
                    "A downloaded model-catalog cache ($name) was unreadable, so I removed it — " +
                        "the built-in catalog stands as its source of truth until the next refresh."
                )
            }
        }
    }

    // ---------------- vault + registry ----------------

    private fun checkVault(act: (String, String) -> Unit) {
        if (NovaBridgeHost.bridge == null) return // vault not up: migration retries on first access, as designed
        val rep = NovaVault.migrateKeys111()
        if (!rep.optBoolean("ran", false)) return
        val migrated = rep.optJSONArray("migrated")?.length() ?: 0
        val cleared = rep.optJSONArray("cleared")?.length() ?: 0
        if (migrated > 0 || cleared > 0) {
            act(
                "vault-migration",
                "Brought saved keys up to the encrypted format: $migrated migrated, $cleared could " +
                    "not migrate and were cleared rather than left readable in plain text."
            )
        }
    }

    private fun checkRegistry(bad: (String, String) -> Unit) {
        val reg = NovaAccounts.reg()
        if (reg.optJSONArray("accounts") == null) {
            bad(
                "registry",
                "I found damage I cannot repair myself: my account list on this phone did not read " +
                    "back in its expected shape. I did not rebuild it by guessing and I did not delete " +
                    "anything — your accounts are still on this phone, but sign-in should not be " +
                    "trusted until this is looked at."
            )
        }
    }

    // ---------------- vc114: system-level legs (R9) ----------------

    /** Map one OP_STATE word from the helper to NovaPermState's
     *  op-mode ints (R9): allow/ignore/deny/default name the
     *  modes NovaPermState mirrors from AppOpsManager;
     *  foreground is AppOpsManager's MODE_FOREGROUND (4),
     *  which the heal plan never acts on. Anything else —
     *  an "unknown:…" word, or a null word from a helper that
     *  went down mid-pass — maps to UNKNOWN and is never
     *  planned on. */
    private fun opModeForWord(word: String?): Int = when (word?.trim()) {
        "allow" -> NovaPermState.OP_ALLOWED
        "ignore" -> NovaPermState.OP_IGNORED
        "deny" -> NovaPermState.OP_DENIED
        "default" -> NovaPermState.OP_DEFAULT
        "foreground" -> 4 // AppOpsManager.MODE_FOREGROUND
        else -> NovaPermState.OP_UNKNOWN
    }

    // vc206 (B1): the vc114 system-level legs stood here —
    // checkSystemLegs + executeSystemLeg, the repairs her own
    // identity cannot perform (grants, app-ops, the battery
    // whitelist), executed through her privileged helper.
    // The helper is REMOVED whole by the owner's word, so the
    // legs are removed with it: there is no road left that
    // could run them, and a leg that can only ever skip is
    // not a leg. NovaPermState's pure plan/read machinery
    // stands (it serves the permissions surfaces); what is
    // gone is the helper-driven execution.

    /** Refresh the manifest + the snapshot checksum registry
     *  from the partition's current bytes. Called at
     *  verified-good moments only (a pass where the store
     *  parsed), so what the manifest records is a state that
     *  was actually good when recorded. */
    // vc206 note: coveredRelPaths stood in the region the
    // Section B cut removed with the helper-driven system
    // legs; it serves THIS standing road (the recovery
    // manifest), not the helper, and is restored verbatim.
    private fun coveredRelPaths(partition: File): List<String> =
        partition.listFiles()
            ?.filter {
                it.isFile && !it.name.endsWith(".tmp") &&
                    !it.name.contains(".corrupt-") && !it.name.contains(NovaRecovery.TAMPERED_MARK)
            }
            ?.map { it.name }
            ?.sorted() ?: emptyList()

    fun refreshRecoveryManifest(filesDir: File) {
        synchronized(manifestLock) {
            val partition = partitionDir(filesDir)
            val heal = healDir(filesDir)
            NovaRecovery.writeManifest(heal, NovaRecovery.buildManifest(partition, coveredRelPaths(partition)))
            NovaRecovery.registerSnapshotChecksums(heal, File(partition, "snapshots"))
        }
    }

    /**
     * vc94 (Defect 3) — write-time manifest tracking. Until
     * this fix the manifest was refreshed ONLY at the end of
     * a periodic check pass, while the store file is written
     * constantly (chats, settings, setup progress, the
     * journal itself — every saveNow/saveSoon in the tree).
     * Every one of those verified writes therefore diverged
     * from the recorded checksum, and the next pass read her
     * own normal writes as out-of-band damage
     * (MANIFEST_MISMATCH on nova_state_v1.json, the owner's
     * device report). The store now reports each landed
     * write through its onAfterSave seam; this engine —
     * which owns the manifest — records the write's checksum
     * in that partition's manifest as it lands, so from here
     * on a mismatch means a change no verified write path
     * made. Installed here and at the update guard (which
     * runs before start in the signed-in sequence, ahead of
     * the upgrade path's first writes).
     */
    fun installStoreHooks() {
        NovaStore.onAfterSave = { f, body -> noteVerifiedStoreWrite(f, body) }
    }

    /** Record one landed store write in its own partition's
     *  manifest: only that file's entry changes; a partition
     *  with no manifest yet is left alone (the first pass
     *  baselines it, as before). Best-effort by design — a
     *  failure here never fails the save that already landed;
     *  the pass-end refresh remains the backstop. */
    private fun noteVerifiedStoreWrite(f: File, body: String) {
        try {
            val partition = f.parentFile ?: return
            val heal = File(partition, HEAL_DIR)
            synchronized(manifestLock) {
                val manifest = NovaRecovery.readManifest(heal) ?: return
                val files = manifest.optJSONObject("files") ?: return
                val bytes = body.toByteArray(Charsets.UTF_8)
                files.put(
                    f.name,
                    JSONObject().put("sha256", NovaRecovery.sha256Hex(bytes)).put("bytes", bytes.size)
                )
                NovaRecovery.writeManifest(heal, manifest)
            }
        } catch (e: Exception) {
        }
    }

    /** vc94 (Defect 3b): the on-disk store body's own health
     *  — it parses as a store AND its settings partition
     *  passes integrity (present and in shape, the item-12
     *  notion). Judged on the DISK bytes, never on the
     *  in-memory root: the question is whether the file a
     *  restore would overwrite is itself good, newer state. */
    private fun storeDiskHealthy(storeFile: File?): Boolean {
        if (storeFile == null || !storeFile.exists()) return false
        val parsed = parseJson(readTextSafe(storeFile)) ?: return false
        return !NovaRecovery.settingsLost(parsed)
    }

    private fun storeParses(storeFile: File?): Boolean =
        storeFile?.exists() == true && parseJson(readTextSafe(storeFile)) != null

    /** vc96 Defect C (C-1): the ONE restore predicate, shared
     *  by both heal passes. Through v15.5.7 the background
     *  pass restored a parseable store file only when the
     *  in-memory root was bare (else it journalled drift),
     *  but the MANAGEMENT pass restored unconditionally on
     *  `!parses || !storeDiskHealthy` — so a valid, loadable,
     *  data-carrying file that failed only the settings leg
     *  of the health test was restored over, rolling back
     *  every non-settings byte, and reported as a
     *  restore-from-verified-backup repair (the owner's
     *  09:14 report). One disk state now gets one verdict in
     *  both passes: a restore is warranted only when the
     *  file does not parse, or when it parses but fails disk
     *  health AND the live root is bare (nothing live would
     *  be rolled back). The parseable, settings-lost,
     *  non-bare case is a settings-only repair, never a
     *  whole-store restore. */
    fun storeRestoreWarranted(storeFile: File?): Boolean =
        !storeParses(storeFile) || (storeRootBare() && !storeDiskHealthy(storeFile))

    /** One sample of a file whose bytes may be moving. */
    data class FileSample(val length: Long, val modified: Long, val parses: Boolean)

    /** vc96 Defect C (C-3) pure seam: an unparseable state is
     *  SETTLED — damage, not a write in flight — only when
     *  two samples taken apart agree on (length, modified)
     *  and both fail to parse. The three sister-process
     *  receivers write the store file non-atomically (a
     *  direct FileOutputStream; they cannot take the
     *  onAfterSave hook from their own processes), so a heal
     *  pass reading mid-write sees torn bytes on a file whose
     *  settled state is healthy; through v15.5.7 no check in
     *  either pass could tell that from corruption, and the
     *  restore branches fired on it. NovaStore's own writes
     *  are tmp+rename atomic and need no such guard. */
    fun unparseableSettled(first: FileSample, second: FileSample): Boolean =
        !first.parses && !second.parses &&
            first.length == second.length && first.modified == second.modified

    private fun sampleFile(storeFile: File?): FileSample? {
        if (storeFile == null || !storeFile.exists()) return null
        return FileSample(storeFile.length(), storeFile.lastModified(), storeParses(storeFile))
    }

    /** The bounded wait between the two settle samples. It
     *  runs only when a restore on unparseable bytes is on
     *  the table — a genuinely damaged store, or one being
     *  written at that moment — never on a healthy pass. */
    private val STORE_SETTLE_WAIT_MS = 200L

    /** The live settle check both passes' restore branches
     *  use before firing on unparseable bytes: sample, wait,
     *  re-sample. False (defer to the next pass) whenever the
     *  bytes are still moving or the file parses by the
     *  second sample. */
    fun storeUnparseableSettled(storeFile: File?): Boolean {
        val a = sampleFile(storeFile) ?: return false
        if (a.parses) return false
        try {
            Thread.sleep(STORE_SETTLE_WAIT_MS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val b = sampleFile(storeFile) ?: return false
        return unparseableSettled(a, b)
    }

    /**
     * Recovery from a verified backup ONLY (item 9): the
     * newest timestamped snapshot whose recorded checksum
     * still verifies is installed as the store. Snapshots
     * that fail verification are quarantined aside by the
     * pure pick (bytes kept, named in the journal) and never
     * restored from. Returns the restored snapshot's stamp,
     * or null when no verified backup exists.
     */
    fun recoverStoreFromVerifiedBackup(filesDir: File): String? {
        val partition = partitionDir(filesDir)
        val heal = healDir(filesDir)
        val pick = NovaRecovery.newestVerifiedSnapshot(heal, File(partition, "snapshots"))
        val snap = pick.file
        var stamp: String? = null
        if (snap != null) {
            val parsed = parseJson(readTextSafe(snap))
            if (parsed != null) {
                if (NovaStore.isLoaded()) {
                    NovaStore.installMigratedState(parsed)
                    stamp = snap.name.removeSuffix(".json")
                } else {
                    try {
                        File(partition, NovaStore.STORE_FILE).writeText(snap.readText(Charsets.UTF_8), Charsets.UTF_8)
                        stamp = snap.name.removeSuffix(".json")
                    } catch (e: Exception) {
                        stamp = null
                    }
                }
            }
        }
        // The quarantine record is journalled only AFTER any
        // restore has landed: the journal lives in the store
        // root, and installing a backup replaces that root —
        // a line written before the install is wiped by the
        // very restore it describes (the runChecks ordering
        // rule; vc92 Lane J root fix, 2026-11-19, for the
        // D2 defect the merge verification caught).
        for (q in pick.quarantined) {
            journal(
                "backup-quarantine",
                "A saved backup (${q.name}) failed its checksum verification, so I kept it " +
                    "aside under that name and did not restore from it."
            )
        }
        // vc206 (Section F): a landed recovery shows in the chat as the grey strip.
        if (stamp != null) {
            NovaCheckpointRestore.note("her store, recovered from the verified save $stamp")
        }
        return stamp
    }

    /** Essential-settings restore (item 12): when the live
     *  store's settings partition is gone, take ONLY the
     *  settings object from the newest verified snapshot and
     *  put it back — the rest of the live store is untouched.
     *  True when settings were restored. */
    fun restoreEssentialSettingsFromVerified(filesDir: File): Boolean {
        if (!NovaStore.isLoaded()) return false
        val partition = partitionDir(filesDir)
        val heal = healDir(filesDir)
        val pick = NovaRecovery.newestVerifiedSnapshot(heal, File(partition, "snapshots"))
        var restored = false
        val snap = pick.file
        val parsed = if (snap != null) parseJson(readTextSafe(snap)) else null
        val settings = if (parsed != null) NovaRecovery.settingsObject(parsed) else null
        if (settings != null) {
            NovaStore.store().put("settings", settings)
            NovaStore.saveNow()
            restored = true
            // vc206 (Section F): her restore shows in the chat as the grey strip.
            if (snap != null) {
                NovaCheckpointRestore.note("her settings, restored from the verified save ${snap.name.removeSuffix(".json")}")
            }
        }
        // Quarantine record after the repair lands — the
        // same journal-ordering rule as the store restore.
        for (q in pick.quarantined) {
            journal(
                "backup-quarantine",
                "A saved backup (${q.name}) failed its checksum verification, so I kept it " +
                    "aside under that name and did not restore from it."
            )
        }
        return restored
    }

    /** The settings repair for the semantic leg (audit
     *  E-S1): install ONLY the settings object of the
     *  newest checksum-verified snapshot whose own settings
     *  carry no literal-"null" fields — a verified snapshot
     *  can still be semantically dirty, so the walk goes
     *  newest-first until a clean one is found (a dirty one
     *  is skipped, never quarantined: its checksum honestly
     *  verifies). True when settings were installed. */
    fun repairNullSettingsFromVerified(filesDir: File): Boolean {
        if (!NovaStore.isLoaded()) return false
        val partition = partitionDir(filesDir)
        val heal = healDir(filesDir)
        val snaps = File(partition, "snapshots").listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") && !it.name.contains(NovaRecovery.TAMPERED_MARK) }
            ?.sortedByDescending { it.name } ?: return false
        for (sf in snaps) {
            if (!NovaRecovery.snapshotVerifies(heal, sf)) continue
            val parsed = parseJson(readTextSafe(sf)) ?: continue
            val settings = NovaRecovery.settingsObject(parsed) ?: continue
            if (NovaRecovery.nullStringFields(parsed).any { it.startsWith("settings.") }) continue
            NovaStore.store().put("settings", settings)
            NovaStore.saveNow()
            // vc206 (Section F): her restore shows in the chat as the grey strip.
            NovaCheckpointRestore.note("her settings, restored from the verified save ${sf.name.removeSuffix(".json")}")
            return true
        }
        return false
    }

    /** Manifest verification + settings-loss check (items 8
     *  and 12), run inside the pass. */
    private fun checkManifestAndSettings(
        filesDir: File,
        act: (String, String) -> Unit,
        bad: (String, String) -> Unit
    ) {
        if (!NovaStore.isLoaded()) return
        val partition = partitionDir(filesDir)
        val heal = healDir(filesDir)
        val storeFile = NovaStore.currentFile()
        val manifest = NovaRecovery.readManifest(heal)
        if (manifest == null) {
            // No manifest yet: baseline it from a store that
            // parses — a first run is not a fault.
            if (storeFile != null && storeFile.exists() && parseJson(readTextSafe(storeFile)) != null) {
                refreshRecoveryManifest(filesDir)
                act(
                    "manifest-baseline",
                    "I recorded a checksum manifest over my saved data files, so from here on " +
                        "any change I did not make through a verified-good write is detected and named."
                )
            }
        } else {
            val faults = NovaRecovery.verifyManifest(partition, manifest)
            for (fault in faults) {
                // vc94 (Defect 3b): a store file that parses and
                // passes integrity on disk is healthy, newer
                // state — however its checksum came to diverge
                // (a write the manifest had not recorded, a
                // sister-process receiver write, pre-fix bytes).
                // It is RE-BASELINED, never restored over: a
                // verified-backup restore must never silently
                // roll back good live state. No fault is
                // journalled for it — it is not damage.
                if (fault.relPath == NovaStore.STORE_FILE && storeDiskHealthy(storeFile)) {
                    refreshRecoveryManifest(filesDir)
                    act(
                        "manifest-rebaseline",
                        "My saved data file's bytes diverged from the checksum my manifest " +
                            "recorded, but the file on disk parses and its settings pass " +
                            "integrity, so it stands as my current verified state: I " +
                            "re-recorded the manifest over it and restored nothing — no " +
                            "data was rolled back."
                    )
                    continue
                }
                journal("manifest-fault", fault.line())
                when {
                    fault.relPath == NovaStore.STORE_FILE -> {
                        // vc96 Defect C: the shared restore
                        // predicate (C-1) decides, and on the
                        // unparseable leg the settle check (C-3)
                        // runs first — torn bytes from a
                        // receiver write in flight defer to the
                        // next pass instead of firing a restore
                        // over a file whose settled state is
                        // healthy. Settled outcomes are exactly
                        // the shipped ones: unparseable, or
                        // parseable-but-failed-health with a bare
                        // live root -> restore; parseable with
                        // live data intact -> drift.
                        val warranted = storeRestoreWarranted(storeFile)
                        when {
                            warranted && !storeParses(storeFile) && !storeUnparseableSettled(storeFile) ->
                                journal(
                                    "manifest-restore-deferred",
                                    "The store file's bytes were still moving when I checked — " +
                                        "a write was in flight — so I left it alone and will " +
                                        "re-check next pass rather than restore over it."
                                )
                            warranted -> {
                                val restored = recoverStoreFromVerifiedBackup(filesDir)
                                if (restored != null) {
                                    act(
                                        "manifest-restore",
                                        fault.line() + " I restored my saved data from my verified " +
                                            "backup $restored — its checksum verified before I used it, " +
                                            "and the damaged bytes are kept aside, not deleted."
                                    )
                                } else {
                                    bad(
                                        "manifest-unrepairable",
                                        fault.line() + " I looked for a backup whose checksum verifies " +
                                            "and found none, so I changed nothing rather than restore " +
                                            "from an unproven copy."
                                    )
                                }
                            }
                            else -> {
                                // The file parses and live data is
                                // intact: the divergence is a write
                                // the manifest had not recorded yet.
                                // Journalled above as a detected
                                // fault; the pass-end refresh
                                // re-records the verified-good state.
                                journal(
                                    "manifest-drift",
                                    "The store file diverged from its manifest checksum but parses " +
                                        "with live data intact, so it stands as a verified-good write " +
                                        "and the manifest re-records it this pass."
                                )
                            }
                        }
                    }
                    else -> bad(
                        "manifest-unrepairable",
                        fault.line() + " No timestamped backup covers this file, so I cannot " +
                            "restore it — I am naming it rather than passing over it."
                    )
                }
            }
        }
        if (NovaRecovery.settingsLost(NovaStore.store())) {
            if (restoreEssentialSettingsFromVerified(filesDir)) {
                act(
                    "settings-restore",
                    "My essential settings were missing from my saved data, so I restored just " +
                        "the settings from my newest verified backup — everything else in my " +
                        "saved data was left exactly as it was."
                )
            } else {
                bad(
                    "settings-unrepairable",
                    "My essential settings are missing from my saved data and I have no verified " +
                        "backup to restore them from, so they stand at their defaults until they " +
                        "are set again — I am naming the loss instead of hiding it."
                )
            }
        }
    }

    /** Semantic leg (audit E-S1): a store that parses can
     *  still carry the E-1 species — critical text fields
     *  holding the literal word null instead of a value.
     *  Fields inside the settings object answer to the
     *  verified-backup settings repair; anything wider is
     *  reported with the fields named, never guessed at. */
    private fun checkSemanticNulls(
        filesDir: File,
        act: (String, String) -> Unit,
        bad: (String, String) -> Unit
    ) {
        if (!NovaStore.isLoaded()) return
        val fields = NovaRecovery.nullStringFields(NovaStore.store())
        if (fields.isEmpty()) return
        val named = fields.joinToString(", ")
        if (fields.all { it.startsWith("settings.") } && repairNullSettingsFromVerified(filesDir)) {
            act(
                "semantic-restore",
                "My saved data parsed, but these settings fields held the literal word " +
                    "null instead of their values: $named. I restored my settings from my " +
                    "newest verified backup whose own settings carry no such fields — its " +
                    "checksum verified before I used it — and left everything else in my " +
                    "saved data exactly as it was."
            )
        } else {
            bad(
                "semantic-null",
                "My saved data parses, but these critical text fields hold the literal word " +
                    "null instead of their values: $named. That is a producer defect in the " +
                    "shipped build, not damage I can repair by inventing values, so I am " +
                    "naming the fields exactly rather than passing over them."
            )
        }
    }

    /** Crash-loop safe recovery (item 10): the start verdict
     *  said the threshold was met — restore last-known-good
     *  state from a verified backup and report exactly what
     *  happened (count, window, what was restored) in chat. */
    private fun checkCrashLoopRecovery(filesDir: File, act: (String, String) -> Unit) {
        val v = startVerdict ?: return
        if (!v.safeRecovery || crashLoopHandled) return
        crashLoopHandled = true
        val restored = recoverStoreFromVerifiedBackup(filesDir)
        val line = NovaRecovery.crashLoopReportLine(v, restored)
        act("crashloop-recovery", line)
        queueReportOnly(line)
    }

    /** The pending update's health verdict (item 13): a
     *  crash loop or an integrity failure rolls the DATA
     *  back to the pre-update snapshot; a healthy pass
     *  accepts the update and closes the pending state. */
    private fun checkUpdateHealth(
        filesDir: File,
        act: (String, String) -> Unit,
        bad: (String, String) -> Unit
    ) {
        val heal = healDir(filesDir)
        val snapName = NovaRecovery.pendingUpdateSnapshot(heal)
        if (snapName.isEmpty()) return
        val crashLoop = startVerdict?.safeRecovery == true
        if (NovaRecovery.decideUpdateRollback(snapName, crashLoop, integrityFailed)) {
            val reason = updateRollbackReason(
                crashLoop, integrityFailed, startVerdict?.crashesInWindow ?: 0
            )
            val line = rollbackToPreUpdateSnapshot(filesDir, reason)
            if (line != null) {
                act("update-rollback", line)
                queueReportOnly(line)
            } else {
                bad(
                    "update-unrepairable",
                    "The update's health checks failed ($reason), and the pre-update snapshot " +
                        "($snapName) did not pass checksum verification, so I did not roll back " +
                        "from an unproven copy — the snapshot is kept aside and the failure is " +
                        "named here rather than acted past."
                )
                NovaRecovery.settleUpdate(heal, recordedVersionCode(heal), System.currentTimeMillis())
            }
        } else {
            val version = recordedVersionCode(heal)
            NovaRecovery.settleUpdate(heal, version, System.currentTimeMillis())
            act(
                "update-accepted",
                "The update to version $version passed my health checks — no crash loop, no " +
                    "integrity failure — so its pre-update snapshot stands as an ordinary " +
                    "backup and nothing was rolled back."
            )
        }
    }

    /** The update-rollback report's reason, composed from
     *  the evidence (vc94, Defect 3c): the crash leg names
     *  HOW MANY recorded crashes and in WHAT window — exact
     *  telling, never the bare label "a crash loop" standing
     *  in for a count that (pre-vc94) was not a crash count
     *  at all. Internal so the host fixture drives the exact
     *  composition the pass uses. */
    internal fun updateRollbackReason(
        crashLoop: Boolean,
        integrityFailed: Boolean,
        crashesInWindow: Int
    ): String = when {
        crashLoop && integrityFailed ->
            "$crashesInWindow recorded crashes inside the " +
                "${NovaRecovery.CRASH_WINDOW_MS / 60_000L}-minute window (a crash loop) " +
                "and a signing-integrity failure"
        crashLoop ->
            "$crashesInWindow recorded crashes inside the " +
                "${NovaRecovery.CRASH_WINDOW_MS / 60_000L}-minute window (a crash loop)"
        else -> "a signing-integrity failure"
    }

    private fun recordedVersionCode(heal: File): Int {
        if (currentVersionCode > 0) return currentVersionCode
        val f = File(heal, NovaRecovery.UPDATE_STATE_FILE)
        if (!f.isFile) return -1
        return try {
            JSONObject(readTextSafe(f) ?: "").optInt("versionCode", -1)
        } catch (e: Exception) {
            -1
        }
    }

    /**
     * Data rollback to the pre-update snapshot (item 13).
     * The named snapshot is used ONLY when its checksum
     * verifies; otherwise it is quarantined and null comes
     * back — no substitute snapshot is silently used for an
     * update rollback. On success the exact report line is
     * returned (it also names the binary limit: installs
     * and downgrades are the platform's, not the app's).
     */
    fun rollbackToPreUpdateSnapshot(filesDir: File, reason: String): String? {
        val partition = partitionDir(filesDir)
        val heal = healDir(filesDir)
        val name = NovaRecovery.pendingUpdateSnapshot(heal)
        if (name.isEmpty()) return null
        val snap = File(File(partition, "snapshots"), name)
        if (!snap.isFile) return null
        if (!NovaRecovery.snapshotVerifies(heal, snap)) {
            val aside = File(snap.parentFile, name + NovaRecovery.TAMPERED_MARK + System.currentTimeMillis())
            try {
                snap.renameTo(aside)
            } catch (e: Exception) {
            }
            journal(
                "backup-quarantine",
                "The pre-update snapshot ($name) failed its checksum verification, so I kept " +
                    "it aside and did not roll back from it."
            )
            return null
        }
        val parsed = parseJson(readTextSafe(snap)) ?: return null
        if (NovaStore.isLoaded()) {
            NovaStore.installMigratedState(parsed)
        } else {
            try {
                File(partition, NovaStore.STORE_FILE).writeText(snap.readText(Charsets.UTF_8), Charsets.UTF_8)
            } catch (e: Exception) {
                return null
            }
        }
        val from = NovaRecovery.pendingUpdateFromVersion(heal)
        NovaRecovery.settleUpdate(heal, recordedVersionCode(heal), System.currentTimeMillis())
        // vc206 (Section F): her restore shows in the chat as the grey strip.
        NovaCheckpointRestore.note("her store, rolled back to the pre-update save ${name.removeSuffix(".json")}")
        return NovaRecovery.updateRollbackReportLine(from, name.removeSuffix(".json"), reason)
    }

    /** Graceful-shutdown hook (item 10): the coordinator
     *  calls this as the app closes cleanly, so the next
     *  start reads a clean marker instead of counting a
     *  crash. Exact call shape in the lane report. */
    fun markCleanExit(filesDir: File) {
        try {
            NovaRecovery.onCleanExit(healDir(filesDir), System.currentTimeMillis())
        } catch (e: Exception) {
        }
    }

    /** Backgrounding hook (vc94, Defect 3b): the coordinator
     *  calls this from the activity's onPause — the run
     *  reached backgrounding without crashing, so the marker
     *  goes "clean" and a later OS kill of the backgrounded
     *  process is not even an unclean exit, let alone a
     *  crash. The recorded-crash history is NOT cleared
     *  (NovaRecovery.onBackgroundedClean): crashes age out
     *  by the window only. Exception-safe, like
     *  [markCleanExit]. Exact call shape for the
     *  coordinator's call site:
     *  NovaSelfHeal.markBackgroundedClean(filesDir) */
    fun markBackgroundedClean(filesDir: File) {
        try {
            NovaRecovery.onBackgroundedClean(healDir(filesDir), System.currentTimeMillis())
        } catch (e: Exception) {
        }
    }

    /**
     * vc137 (fallback audit §U — the umbrella pass; audit
     * #1/#2/#3/#4/#14 ride it): the caller the install legs
     * were missing. The payload, source and indexes legs
     * each had exactly one caller family — a job or a setup
     * submit — so a phone that only ever chats never fired
     * them, while the witnesses (which DO run unconditionally)
     * reported the missing state forever. The coordinator
     * calls this on a background thread at every signed-in
     * start, immediately after [preUpdateGuard]: every leg
     * is marker-gated, so a current phone pays one marker
     * read per leg, and an upgraded phone installs what the
     * new build carries BEFORE the witnesses read the state.
     *
     * Leg order (vc140 re-order, owner order 2026-11-21
     * 09:33 EST): (1) her source library FIRST — the leg
     * is independent of the payload (its own lock, its own
     * marker) and its bundle is seconds small, so her
     * source is in place and readable on the ordinary
     * chat path even while the payload is still unpacking;
     * (2) the payload (her Linux itself); (3) the builder
     * kit — vc140's ensureBuilderSetup leg: the self-test
     * proof for the payload now on disk, submitted through
     * the setup job's own road once the payload stands;
     * (4) the coding & debugging database leg — vc136's
     * ensureKbInstalled joins the pass HERE, between the
     * builder-kit and indexes legs, at vc136's freeze: it
     * is a sibling leg of the same shape (marker-gated,
     * stream-verified, never throws) and this pass is its
     * caller of record — (5) her failure indexes,
     * (6) blueprint alarm re-registration (audit #14: an
     * upgrade, like a reboot, can leave armed blueprints
     * with no AlarmManager registration; the boot path was
     * the only re-registerer).
     *
     * A payload-leg failure writes the same on-disk
     * witnesses the setup job writes (audit #10's other
     * half): the setup log + a DONE exit=1 status in her
     * jobs folder, so the failure is durable across
     * restarts and the doors read SETUP_FAILED from the
     * record instead of a fresh NOT_SET_UP. The legs never
     * throw; this pass never throws either.
     */
    fun runUmbrellaInstallPass(ctx: Context) {
        // 1. Her source library FIRST (vc140 re-order,
        // owner order 2026-11-21 09:33 EST): the leg is
        // independent of the payload and its bundle is
        // seconds small, so her source is placed and
        // readable before the minutes-long payload
        // extraction begins (audit #1: the upgrade trigger
        // the leg never had).
        try {
            NovaLinux.ensureSourceInstalled(ctx)
        } catch (t: Throwable) {
            // The leg journals its own failure.
        }
        // 2. The payload.
        val payloadOk = try {
            NovaLinux.ensureInstalled(ctx)
        } catch (t: Throwable) {
            false
        }
        if (!payloadOk) {
            val err = NovaLinux.lastSetupError ?: "extraction failed"
            try {
                val jobs = NovaLinux.jobsDir(ctx)
                jobs.mkdirs()
                File(jobs, NovaLinuxCore.SETUP_LOG_FILE)
                    .writeText("Her Linux setup failed: $err\n", Charsets.UTF_8)
                File(jobs, NovaLinuxCore.SETUP_STATUS_FILE)
                    .writeText("DONE exit=1 apk=\n", Charsets.UTF_8)
            } catch (e: Exception) {
                // The journal below still carries the failure.
            }
            journal(
                "umbrella-pass",
                "The umbrella install pass at this start could not install her Linux: $err — " +
                    "the failure is recorded in her setup status on disk, so her doors read it as a failed setup."
            )
        }
        // 3. The builder kit (vc140): the self-test proof
        // for the payload now on disk. The leg only runs
        // on a standing payload — a payload failure above
        // already wrote its witnesses, and the leg's own
        // gate reads not-installed as its answer.
        if (payloadOk) {
            try {
                NovaLinux.ensureBuilderSetup(ctx)
            } catch (t: Throwable) {
                // The leg journals its own failure.
            }
        }
        // 4. vc136's database leg (landed at the build 65
        // freeze, in this seat per the header).
        try {
            NovaLinux.ensureKbInstalled(ctx)
        } catch (t: Throwable) {
            // The leg journals its own failure.
        }
        // 5. Her failure indexes.
        try {
            NovaLinux.ensureIndexesInstalled(ctx)
        } catch (t: Throwable) {
            // The leg journals its own failure.
        }
        // 5b. Her CLI-Hub (CLI-Anything, build 61 freeze).
        try {
            NovaLinux.ensureCliHubInstalled(ctx)
        } catch (t: Throwable) {
            // The leg journals its own failure.
        }
        // 5c. Her Snaga registry (Snaga, build 63 freeze).
        try {
            NovaLinux.ensureSnagaInstalled(ctx)
        } catch (t: Throwable) {
            // The leg journals its own failure.
        }
        // 5d. Her promotion gate tool (gate build, build 65
        // freeze): a failure is witnessed, never fatal — the
        // gate state reads GATE_TOOL_UNAVAILABLE and every
        // affected case stays HOLD.
        try {
            NovaLinux.ensureGateToolInstalled(ctx)
        } catch (t: Throwable) {
            // The leg journals its own failure.
        }
        // 6. Blueprint alarms (audit #14).
        try {
            NovaBlueprintReceiver.reregisterAll(ctx)
        } catch (t: Throwable) {
            // Registration is best-effort beside the boot path.
        }
    }

    /**
     * Version hook (item 13): the coordinator calls this on
     * start BEFORE the new version's data changes apply.
     * On the first start under a new versionCode it takes
     * the pre-update snapshot — a file-level copy of the
     * store exactly as the prior version left it — and
     * registers its checksum. Returns true when this start
     * is an update's first start.
     */
    fun preUpdateGuard(ctx: Context): Boolean {
        val code = versionCodeFor(ctx)
        if (code <= 0) return false
        return preUpdateGuardAt(ctx.filesDir, code)
    }

    /** The files-dir core of [preUpdateGuard] (the host
     *  fixture drives this shape, as with start(filesDir)):
     *  everything the guard does once the versionCode is
     *  known. vc94: the store's write-time manifest hooks
     *  are installed HERE — the guard runs before the new
     *  version's data changes in the signed-in sequence, so
     *  the upgrade path's own writes (load-time migrations
     *  persisted by the first saves, first-run setup
     *  progress, the journal) are manifest-tracked from the
     *  first one, not from whenever start() happens to run. */
    internal fun preUpdateGuardAt(filesDir: File, code: Int): Boolean {
        installStoreHooks()
        currentVersionCode = code
        val heal = healDir(filesDir)
        val verdict = try {
            NovaRecovery.noteVersionStart(heal, code, System.currentTimeMillis())
        } catch (e: Exception) {
            return false
        }
        if (!verdict.changed) return false
        val storeFile = NovaStore.currentFile()
            ?: File(File(filesDir, NovaStore.STORE_DIR), NovaStore.STORE_FILE)
        if (storeFile.isFile) {
            try {
                val snaps = File(storeFile.parentFile, "snapshots")
                snaps.mkdirs()
                var ts = System.currentTimeMillis()
                while (File(snaps, "$ts.json").exists()) ts++
                val snap = File(snaps, "$ts.json")
                storeFile.copyTo(snap, overwrite = false)
                NovaRecovery.notePreUpdateSnapshot(heal, snaps, snap, verdict.previousVersion)
                journal(
                    "pre-update-snapshot",
                    "First start on version $code after version ${verdict.previousVersion}: " +
                        "before the new version changed any data I snapshotted my saved data " +
                        "as ${snap.name} and recorded its checksum, so a failed update can " +
                        "roll my data back to exactly this."
                )
            } catch (e: Exception) {
                notePassFailure("pre-update-snapshot", e)
            }
        } else {
            journal(
                "pre-update-snapshot",
                "First start on version $code after version ${verdict.previousVersion}: there " +
                    "was no saved data file yet, so no pre-update snapshot was needed."
            )
        }
        return true
    }

    private fun versionCodeFor(ctx: Context): Int {
        try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            @Suppress("DEPRECATION")
            return pi.versionCode
        } catch (e: Exception) {
            return -1
        }
    }

    // ---------------- integrity (item 11) ----------------

    /** The installed build's signing certificate SHA-256,
     *  read from the platform at runtime, or null when the
     *  platform hands back nothing readable. */
    fun signingCertSha256(ctx: Context): String? {
        try {
            val pm = ctx.packageManager
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                val pi = pm.getPackageInfo(
                    ctx.packageName,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                )
                val signers = pi.signingInfo?.apkContentsSigners
                if (!signers.isNullOrEmpty()) return NovaRecovery.sha256Hex(signers[0].toByteArray())
            }
            @Suppress("DEPRECATION")
            val pi = pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            val sigs = pi.signatures
            if (!sigs.isNullOrEmpty()) return NovaRecovery.sha256Hex(sigs[0].toByteArray())
        } catch (e: Exception) {
        }
        return null
    }

    /** The device integrity pass: read the certificate,
     *  compare it with the lineage of record, and report a
     *  failure exactly (queued for chat once per process —
     *  the journal keeps every pass's verdict). A pass
     *  clears the failure flag an update verdict reads. */
    fun checkAppIntegrity(ctx: Context) {
        val failure = NovaRecovery.appIntegrityFailure(signingCertSha256(ctx))
        if (failure == null) {
            integrityFailed = false
            return
        }
        integrityFailed = true
        journal("integrity", failure)
        if (!integrityReported) {
            integrityReported = true
            queueWatchReport("integrity", failure)
        }
    }

    // ---------------- management layer (owner 2026-11-19 00:48 EST) ----------------

    /**
     * HER management loop: the detectors feed diagnosed
     * faults to this pass; she runs only the approved
     * procedures (NovaRecovery.APPROVED_PROCEDURES) through
     * the same machinery the background pass uses — no
     * second implementation — then proves the repair with
     * the post-repair self-test before calling anything
     * healed, and reports in the owner's shape (what failed
     * / what she repaired / what still needs attention)
     * through the same queue + watchdog-log door (BUILD 69). A fault with no
     * approved procedure is NOT acted on: an authorization
     * request is queued instead. The coordinator wires this
     * after the start pass (hook in the lane report); the
     * background pass's own checks stay as they are, and a
     * fault they already repaired simply does not appear
     * here — the loop is idempotent.
     *
     * [watchSnapshot]/[stepsSeam]: the rendered-surface
     * watch's inputs, when the coordinator's collector has
     * a settled snapshot to hand over (wedged-state faults
     * answer to PROC_RESTART_WEDGED_STATE through the watch
     * pass's own seams). [selfTestSeam]: host fixtures
     * inject fakes; on device the real probes below run.
     */
    /** vc96 Defect C (C-2): what a management-pass store
     *  repair ACTUALLY did. The report names this outcome,
     *  never the diagnosed procedure: through v15.5.7 the
     *  repair branch returned a Boolean and the repaired
     *  entry was composed from the diagnosis, so a file that
     *  became healthy between the diagnose and repair loops
     *  was rewritten from memory yet reported as "via
     *  restore-from-verified-backup". */
    enum class RepairOutcome { RESTORED, REWROTE_FROM_MEMORY, SETTINGS_REPAIRED, DEFERRED_WRITE_IN_FLIGHT, NOT_LANDED }

    /** The management pass's store repair, extracted so the
     *  decision the pass uses is the decision the fixture
     *  drives: C-1's shared predicate decides whether a
     *  whole-store restore may fire at all, C-3's settle
     *  check guards its unparseable leg, and the returned
     *  outcome is what the report names. */
    fun managementStoreRepair(filesDir: File): RepairOutcome {
        val f = NovaStore.currentFile()
        if (storeParses(f) && storeDiskHealthy(f)) {
            // Healthy again by repair time (a save landed
            // between the diagnose and repair loops): the
            // repair is the rewrite from memory — the live
            // data is written back out, never overwritten by
            // a backup — and it is reported as a rewrite.
            NovaStore.saveNow()
            return RepairOutcome.REWROTE_FROM_MEMORY
        }
        if (!storeRestoreWarranted(f)) {
            // Parses, settings-lost on disk, live root
            // non-bare: the settings-only repair under the
            // recoverable-data procedure. The whole store is
            // NOT restored — her chats, memories and goals in
            // the live file stand.
            if (!restoreEssentialSettingsFromVerified(filesDir)) return RepairOutcome.NOT_LANDED
            NovaStore.saveNow()
            return RepairOutcome.SETTINGS_REPAIRED
        }
        if (!storeParses(f) && !storeUnparseableSettled(f)) {
            return RepairOutcome.DEFERRED_WRITE_IN_FLIGHT
        }
        return if (recoverStoreFromVerifiedBackup(filesDir) != null) RepairOutcome.RESTORED else RepairOutcome.NOT_LANDED
    }

    fun runManagementPass(
        filesDir: File,
        watchSnapshot: NovaSelfWatch.Snapshot? = null,
        stepsSeam: NovaSelfWatch.StepsSeam? = null,
        selfTestSeam: NovaRecovery.SelfTestSeam? = null
    ): JSONObject {
        val result = JSONObject()
            .put("diagnosed", JSONArray())
            .put("repaired", JSONArray())
            .put("needsAttention", JSONArray())
        if (!NovaStore.isLoaded()) return result
        val partition = partitionDir(filesDir)
        val heal = healDir(filesDir)
        val sealedBefore = NovaRecovery.sealedPartitionDigests(
            partition.parentFile ?: partition, partition.name
        )

        // MONITOR + DIAGNOSE: every detector's findings,
        // each with its stated cause (or honestly none).
        val diagnosed = mutableListOf<NovaRecovery.DiagnosedFault>()
        val manifest = NovaRecovery.readManifest(heal)
        if (manifest != null) {
            for (fault in NovaRecovery.verifyManifest(partition, manifest)) {
                // vc94 (Defect 3b): the same rule as the
                // background pass — a store file that parses
                // and passes integrity on disk is healthy
                // state, not damage. It is re-baselined on the
                // spot and never diagnosed as a
                // MANIFEST_MISMATCH, so the loop can neither
                // restore over it nor report a
                // restore-from-verified-backup "repair" for
                // what was her own verified write.
                if (fault.relPath == NovaStore.STORE_FILE &&
                    storeDiskHealthy(NovaStore.currentFile())
                ) {
                    try {
                        refreshRecoveryManifest(filesDir)
                    } catch (e: Exception) {
                        notePassFailure("manifest-refresh", e)
                    }
                    journal(
                        "manifest-rebaseline",
                        "Management pass: my saved data file diverged from the manifest " +
                            "but parses and passes integrity on disk, so I re-recorded " +
                            "the manifest over the live file — nothing was diagnosed as " +
                            "damage and nothing was restored."
                    )
                    continue
                }
                diagnosed.add(NovaRecovery.diagnoseManifestFault(fault))
            }
        }
        if (NovaRecovery.settingsLost(NovaStore.store())) {
            diagnosed.add(NovaRecovery.diagnoseSettingsLost())
        }
        val nullFields = NovaRecovery.nullStringFields(NovaStore.store())
        if (nullFields.isNotEmpty()) {
            diagnosed.add(NovaRecovery.diagnoseNullStringFields(nullFields))
        }
        var watchFaults: List<NovaSelfWatch.Fault> = emptyList()
        if (watchSnapshot != null) {
            watchFaults = NovaSelfWatch.inspect(watchSnapshot)
            for (wf in watchFaults) {
                diagnosed.add(
                    NovaRecovery.DiagnosedFault(
                        component = "selfwatch",
                        name = wf.name,
                        evidence = wf.tell(),
                        cause = if (wf.stateRepairable) {
                            "State left behind by a finished turn — the live step/episode state was never settled."
                        } else {
                            "A code defect in the shipped build's rendering — not repairable from inside the app."
                        },
                        procedure = if (wf.stateRepairable) NovaRecovery.PROC_RESTART_WEDGED_STATE else null
                    )
                )
            }
        }
        if (diagnosed.isEmpty()) return result
        for (d in diagnosed) {
            result.getJSONArray("diagnosed").put(d.diagnosisLine())
        }
        // NOTE: the diagnosis lines are journalled AFTER
        // the repair phase below, not here — a verified-
        // backup restore replaces the store root the
        // journal lives in, so a diagnosis written before
        // its own repair is wiped by that restore (the
        // runChecks ordering rule; vc92 Lane J root fix,
        // 2026-11-19). The result above carries the lines
        // from the moment of diagnosis either way.

        // vc98 (W2): the store-repair leg of this pass runs
        // inside a NovaDiagnose session — the owner's ten-step
        // debugging loop (symptom, cheap checks, ranked causes,
        // one test at a time, root cause) recorded BEFORE any
        // repair below lands, because the session's fix
        // snapshot is the ORIGINALS, taken before the fix.
        // The loop adds NO new repair power: the repair phase
        // below still runs only the existing repair functions
        // under vc96's warrant law, and a defect beyond that
        // domain stays report-only — the session records it
        // as "reported, not attempted". No session is started
        // when nothing was diagnosed (the early return above),
        // and a session failure never takes the pass down.
        var diagnoseSession: NovaDiagnose.Session? = null
        var diagnoseSettingsBefore: Map<String, String> = emptyMap()
        try {
            val startedDiagnosis = startStoreDiagnosis(partition, diagnosed)
            diagnoseSession = startedDiagnosis.first
            diagnoseSettingsBefore = startedDiagnosis.second
        } catch (e: Exception) {
            notePassFailure("diagnosis-session", e)
        }

        // INITIATE: approved procedures only, through the
        // existing machinery. Anything else is ask-first.
        val repaired = mutableListOf<String>()
        val needsAttention = mutableListOf<String>()
        var repairRan = false
        for (d in diagnosed) {
            when {
                NovaRecovery.procedureApproved(d.procedure) -> {
                    repairRan = true
                    // vc96 Defect C (C-2): a branch may compose
                    // its own report entry from the action it
                    // actually took; null keeps the default
                    // "via <procedure>" / "did not land" lines.
                    var repairEntry: String? = null
                    val done = when (d.procedure) {
                        NovaRecovery.PROC_RESTORE_VERIFIED_BACKUP -> {
                            // vc96 Defect C: the extracted repair
                            // decides (C-1's shared predicate +
                            // C-3's settle check) and the entry
                            // names its outcome. The vc94 branch
                            // this replaces restored on
                            // `!parses || !storeDiskHealthy`
                            // alone — no bare-root condition, no
                            // drift alternative — and labelled
                            // even a rewrite-from-memory as a
                            // restore (the owner's 09:14 report).
                            val outcome = managementStoreRepair(filesDir)
                            repairEntry = when (outcome) {
                                RepairOutcome.RESTORED -> "${d.name} via ${d.procedure}"
                                RepairOutcome.REWROTE_FROM_MEMORY -> "${d.name} via rewrite-from-memory (the file was healthy again by repair time; nothing was restored over)"
                                RepairOutcome.SETTINGS_REPAIRED -> "${d.name} via ${NovaRecovery.PROC_REPAIR_RECOVERABLE_DATA}"
                                RepairOutcome.DEFERRED_WRITE_IN_FLIGHT -> "${d.name}: a write was still landing when I checked, so I left the file alone and will re-check next pass."
                                RepairOutcome.NOT_LANDED -> null
                            }
                            outcome == RepairOutcome.RESTORED ||
                                outcome == RepairOutcome.REWROTE_FROM_MEMORY ||
                                outcome == RepairOutcome.SETTINGS_REPAIRED
                        }
                        NovaRecovery.PROC_REPAIR_RECOVERABLE_DATA ->
                            if (d.name == "NULL_STRING_FIELDS") {
                                repairNullSettingsFromVerified(filesDir)
                            } else {
                                restoreEssentialSettingsFromVerified(filesDir)
                            }
                        NovaRecovery.PROC_RESTART_WEDGED_STATE -> {
                            if (watchSnapshot != null && stepsSeam != null) {
                                NovaSelfWatch.runPass(watchSnapshot, stepsSeam).healed.isNotEmpty()
                            } else {
                                false
                            }
                        }
                        else -> false
                    }
                    if (done) {
                        repaired.add(repairEntry ?: "${d.name} via ${d.procedure}")
                    } else {
                        needsAttention.add(repairEntry ?: "${d.name}: the approved procedure (${d.procedure}) did not land.")
                    }
                }
                d.component == "selfwatch" -> {
                    // A code defect: named for the next build,
                    // never healed over, never an ask.
                    needsAttention.add("${d.name}: a code defect for the next build — ${d.evidence}")
                }
                else -> {
                    // Outside her boundaries: ask first, act never.
                    // The repair such a fault would need is a
                    // restore from a source no checksum verifies
                    // (no approved backup covers the file), so
                    // that is the ask-first action named.
                    val action = NovaRecovery.ASK_FIRST_ACTIONS[0]
                    val line = NovaRecovery.authorizationRequestLine(d, action)
                    queueWatchReport("management-ask", line)
                    needsAttention.add("${d.name}: authorization requested for '$action'; I have not acted.")
                }
            }
        }

        // The diagnosis record lands in the journal now
        // that every repair has landed (see the note at the
        // diagnosis loop above).
        for (d in diagnosed) {
            journal("management-diagnosis", d.diagnosisLine())
        }

        // A landed repair is a verified-good moment for the
        // manifest, under the same rule the background pass
        // follows at its end: re-record the manifest and
        // the snapshot registry from the repaired bytes, so
        // the self-test below verifies against the state
        // the repair actually left — and the next pass does
        // not re-diagnose the repair as fresh damage.
        if (repairRan) {
            try {
                refreshRecoveryManifest(filesDir)
            } catch (e: Exception) {
                notePassFailure("manifest-refresh", e)
            }
        }

        // POST-REPAIR SELF-TEST: a repair is not done until
        // the test passes. A failed test moves every claimed
        // repair to still-needs-attention — never "healed".
        if (repairRan) {
            val seam = selfTestSeam ?: deviceSelfTestSeam(filesDir, sealedBefore)
            val outcome = NovaRecovery.runSelfTest(seam)
            result.put("selfTestPassed", outcome.passed)
            if (!outcome.passed) {
                val failed = outcome.failedNames().joinToString(", ")
                for (r in repaired) {
                    needsAttention.add("$r — claimed repaired, but the post-repair self-test failed ($failed), so this still needs attention.")
                }
                repaired.clear()
            }
        }
        for (r in repaired) result.getJSONArray("repaired").put(r)
        for (n in needsAttention) result.getJSONArray("needsAttention").put(n)

        // vc98 (W2): steps 7 + 8 of the loop, recorded on the
        // session now that every repair has landed — verify
        // re-runs the same store probes the cheap checks ran,
        // compared against the step-1 baseline, and names what
        // this pass cannot re-check as unverified; the
        // side-effect diff names the settings keys the repair
        // phase changed, and only those keys.
        val sessionReport = try {
            val s = diagnoseSession
            if (s != null) {
                try {
                    val storeFileAfter = NovaStore.currentFile()
                    s.verify(
                        checked = listOf(
                            "store file parses after the repair phase: ${storeParses(storeFileAfter)}",
                            "store disk health after the repair phase (parses and settings pass integrity): ${storeDiskHealthy(storeFileAfter)}",
                            "newest good snapshot present after the repair phase: ${newestGoodSnapshot(partition) != null}",
                            "live store root bare after the repair phase: ${storeRootBare()}"
                        ),
                        unverified = listOf("her face and chat surfaces", "device-only state")
                    )
                    val settingsAfter = settingsKeyDigests()
                    val changedKeys = (diagnoseSettingsBefore.keys + settingsAfter.keys)
                        .filter { diagnoseSettingsBefore[it] != settingsAfter[it] }
                        .sorted()
                    s.recordSideEffects(changedKeys.map { "settings.$it changed" })
                } catch (e: Exception) {
                    notePassFailure("diagnosis-verify", e)
                }
                try {
                    s.report()
                } catch (e: Exception) {
                    ""
                }
            } else {
                ""
            }
        } catch (e: Exception) {
            ""
        }

        // REPORT: the owner's three-part shape, one note.
        val line = NovaRecovery.managementReport(
            whatFailed = diagnosed.joinToString(" ") { it.diagnosisLine() },
            whatRepaired = if (repaired.isEmpty()) "nothing yet." else repaired.joinToString("; ") + ".",
            needsAttention = if (needsAttention.isEmpty()) {
                "nothing — every fault I found is repaired and the post-repair self-test passed."
            } else {
                needsAttention.joinToString(" ")
            }
        )
        // vc97 (Item 1): the report also carries the error
        // journal's own line — her failures are countable by
        // her now, so the report says how many landed today
        // and which repeated most, read from the journal
        // summary (NovaErrorJournal), never from memory of
        // the pass. Read-only: an empty journal adds nothing.
        val journalLine = try {
            NovaErrorJournal.summaryLine(partition)
        } catch (e: Exception) {
            ""
        }
        val reportWithJournal = if (journalLine.isNotEmpty()) {
            "$line Error journal: $journalLine."
        } else {
            line
        }
        // vc98 (W2): the diagnosis session's own report is
        // APPENDED to the pass's report, exactly as the error
        // journal line is appended above — no existing report
        // line is rewritten, and with no session (no store
        // defect found) the report is byte-identical to the
        // pre-vc98 shape.
        val reportLine = if (sessionReport.isNotEmpty()) {
            "$reportWithJournal $sessionReport"
        } else {
            reportWithJournal
        }
        queueWatchReport("management-report", reportLine)
        result.put("report", reportLine)
        return result
    }

    /** vc98 (W2): the settings object's key → value-digest
     *  map, read WITHOUT NovaStore.settings() (which would
     *  create the object as a side effect — a heal pass must
     *  not manufacture the very state it is diffing). The
     *  side-effect step compares two of these maps and names
     *  changed keys only; values never enter the session
     *  record. */
    private fun settingsKeyDigests(): Map<String, String> {
        val out = mutableMapOf<String, String>()
        try {
            val settings = NovaStore.store().optJSONObject("settings") ?: return out
            val keys = settings.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = NovaRecovery.sha256Hex(
                    settings.opt(k).toString().toByteArray(Charsets.UTF_8)
                )
            }
        } catch (e: Exception) {
        }
        return out
    }

    /**
     * vc98 (W2): steps 1–6 of the owner's debugging loop for
     * this pass's store-repair leg, recorded on a fresh
     * NovaDiagnose session. Returns the session (null when no
     * diagnosed fault belongs to the store leg — the watch's
     * faults are not store repairs — or when the session
     * could not be started) and the pre-repair settings
     * digest map the side-effect step diffs against.
     *
     * Step 1 (symptom): the primary store fault's evidence,
     * with this build's versionCode and the platform's
     * version/device facts as they are available in-file.
     * Step 2 (cheap checks): the probes this pass already
     * runs — storeParses, storeDiskHealthy, newestGoodSnapshot
     * presence, storeRootBare — recorded as expected/actual.
     * Step 3 (causes): the four store-domain causes, each
     * with what it predicts. Step 4 (tests): ONE test at a
     * time, in ranked order; the vc96 settle double-read
     * ([storeUnparseableSettled]) IS the test for the torn
     * vs damaged causes, and the warrant/disk-health probes
     * test the other two. Step 5 (root cause): the
     * highest-ranked confirmed cause the primary fault maps
     * to, with the evidence chain. Step 6 (fix): recorded
     * BEFORE the repair phase runs, and only when an
     * approved store procedure will actually be attempted
     * on a cause that is not a torn write in flight — the
     * fix it names is the existing repair machinery under
     * vc96's warrant, nothing new. A torn write, a healthy
     * divergence and every beyond-domain defect stay
     * report-only: the evidence chain records "reported,
     * not attempted".
     */
    private fun startStoreDiagnosis(
        partition: File,
        diagnosed: List<NovaRecovery.DiagnosedFault>
    ): Pair<NovaDiagnose.Session?, Map<String, String>> {
        val settingsBefore = settingsKeyDigests()
        // The store leg only: rendered-surface (selfwatch)
        // faults run their own pass and are not store repairs.
        val storeFaults = diagnosed.filter { it.component != "selfwatch" }
        if (storeFaults.isEmpty()) return null to settingsBefore
        val primary = storeFaults.first()
        val storeFile = NovaStore.currentFile()

        // ---- step 1: the exact symptom, snapshotted as the
        // baseline by NovaDiagnose.start.
        val ctxCode = try {
            appCtx?.let { versionCodeFor(it) } ?: -1
        } catch (e: Exception) {
            -1
        }
        val effCode = if (ctxCode > 0) ctxCode else currentVersionCode
        val symptom = NovaDiagnose.Symptom(
            errorText = primary.evidence,
            failingStep = "management pass: store repair",
            appVersion = if (effCode > 0) "versionCode $effCode" else "versionCode unknown on this pass",
            osVersion = try {
                "Android " + android.os.Build.VERSION.RELEASE +
                    " (API " + android.os.Build.VERSION.SDK_INT + ")"
            } catch (e: Exception) {
                "Android version unknown on this pass"
            },
            deviceLabel = try {
                listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
                    .filter { it != null && it.isNotEmpty() }
                    .joinToString(" ")
                    .ifEmpty { "unknown device" }
            } catch (e: Exception) {
                "unknown device"
            }
        )
        val session = NovaDiagnose.start(partition, symptom) ?: return null to settingsBefore

        // ---- step 2: the cheapest checks first — the probes
        // this pass already runs, recorded as expected/actual.
        val parses = storeParses(storeFile)
        val healthy = storeDiskHealthy(storeFile)
        val snapPresent = newestGoodSnapshot(partition) != null
        val bare = storeRootBare()
        // vc114 (R9): the permission witness — this pass's own
        // two-witness read of READ_CONTACTS (NovaPermState)
        // plus the helper's HOUSE_STATE deviceidle line,
        // recorded as a cheap check below. Only values actually
        // read in this pass are recorded: a witness read that
        // itself throws is recorded with the failure as its
        // observed text, never as an invented state, and a
        // helper that is down is named as down.
        var witnessActual = ""
        var witnessOk = false
        try {
            val wctx = appCtx
                ?: throw IllegalStateException("no application context held on this pass")
            val witness = NovaPermState.read(wctx, android.Manifest.permission.READ_CONTACTS)
            // vc206 (B1): the helper's HOUSE_STATE deviceidle
            // witness stood here — removed with the helper
            // whole; no road in this build reads that state.
            val idleWord = "not read (no road reads it in this build)"
            witnessActual = "READ_CONTACTS: ${witness.state.name}; deviceidle: $idleWord"
            witnessOk = witness.state == NovaPermState.State.GRANTED
        } catch (e: Exception) {
            witnessActual = "the witness read itself failed: ${e.javaClass.simpleName}: " +
                (e.message ?: "no message")
            witnessOk = false
        }
        try {
            session.recordCheapChecks(
                listOf(
                    NovaDiagnose.Check(
                        name = "store file parses",
                        expected = "the store file on disk parses as a JSON store",
                        actual = if (parses) "parses" else "does not parse",
                        ok = parses
                    ),
                    NovaDiagnose.Check(
                        name = "store disk healthy",
                        expected = "the on-disk store parses and its settings pass integrity",
                        actual = if (healthy) "healthy on disk" else "not healthy on disk",
                        ok = healthy
                    ),
                    NovaDiagnose.Check(
                        name = "newest good snapshot present",
                        expected = "a timestamped snapshot in this partition still parses",
                        actual = if (snapPresent) "present" else "none present",
                        ok = snapPresent
                    ),
                    NovaDiagnose.Check(
                        name = "live store root bare",
                        expected = "recorded as observed — a bare root means nothing live would be rolled back",
                        actual = if (bare) "bare" else "carries live data",
                        ok = !bare
                    ),
                    NovaDiagnose.Check(
                        name = "Permission witness",
                        expected = "her declared permissions read the same from both witnesses",
                        actual = witnessActual,
                        ok = witnessOk
                    )
                )
            )
        } catch (e: Exception) {
        }

        // ---- step 3: the ranked cause list, each with what
        // it predicts. Probabilities are set from the cheap
        // checks above, so the ranking reflects this pass's
        // evidence; NovaDiagnose stores them ranked.
        val nullFieldsNow = NovaRecovery.nullStringFields(NovaStore.store())
        val settingsNulls = nullFieldsNow.any { it.startsWith("settings.") }
        val settingsLostNow = NovaRecovery.settingsLost(NovaStore.store())
        val causes = listOf(
            NovaDiagnose.Cause(
                id = "damaged-store",
                label = "Damaged store — the store file's settled bytes are corrupt",
                probability = if (!parses) 90 else 10,
                testEase = 60,
                prediction = "the file stays unparseable across the settle double-read and the vc96 restore warrant is true"
            ),
            NovaDiagnose.Cause(
                id = "torn-write",
                label = "Torn write — the store file was read while a write was still landing",
                probability = if (!parses) 70 else 15,
                testEase = 95,
                prediction = "the settle double-read sees the bytes move, or the file parses on re-read, so no repair fires"
            ),
            NovaDiagnose.Cause(
                id = "settings-leg",
                label = "Null or damaged settings leg — the store parses but its settings partition is lost or carries literal-null fields",
                probability = if ((parses && !healthy) || settingsLostNow || settingsNulls) 90 else 15,
                testEase = 70,
                prediction = "the file parses but its settings leg fails integrity, so only the settings repair lands and the rest of the store stands"
            ),
            NovaDiagnose.Cause(
                id = "healthy-divergent",
                label = "Healthy divergent store — the file diverged from the manifest but is itself good, newer state",
                probability = if (parses && healthy) 85 else 5,
                testEase = 80,
                prediction = "NO repair — the file parses and passes integrity and the vc96 restore warrant stays false"
            )
        )
        try {
            session.rankCauses(causes)
        } catch (e: Exception) {
        }
        val ranked = causes.sortedWith(
            compareByDescending<NovaDiagnose.Cause> { it.probability }
                .thenByDescending { it.testEase }
        )

        // ---- step 4: one test at a time, in ranked order.
        // The settle double-read is computed once and IS the
        // test evidence for both the torn and damaged causes
        // (the contract's wording); the other two causes are
        // tested by the warrant / disk-health probes.
        val settledUnparseable = if (!parses) storeUnparseableSettled(storeFile) else false
        val warranted = storeRestoreWarranted(storeFile)
        val probeLine = "store probe at ${System.currentTimeMillis()}: parses=$parses, " +
            "diskHealthy=$healthy, settledUnparseable=$settledUnparseable, " +
            "restoreWarranted=$warranted, rootBare=$bare, " +
            "fileBytes=${storeFile?.length() ?: -1L}, fileModified=${storeFile?.lastModified() ?: -1L}"
        val verdicts = mutableMapOf<String, String>()
        val testResults = mutableMapOf<String, String>()
        for (cause in ranked) {
            val outcome: Pair<String, String> = when (cause.id) {
                "torn-write" -> when {
                    parses ->
                        "the store file parses at test time, so its bytes are not torn" to "ruled-out"
                    settledUnparseable ->
                        "two settle samples taken apart agree on length and modified time and both fail to parse — the bytes are settled, not moving" to "ruled-out"
                    else ->
                        "the bytes were still moving across the settle double-read (or parsed on re-read) — a write was in flight" to "confirmed"
                }
                "damaged-store" -> when {
                    !parses && settledUnparseable ->
                        "the file stays unparseable across the settle double-read and the vc96 restore warrant is $warranted" to "confirmed"
                    parses ->
                        "the store file parses at test time, so the settled bytes are not corrupt" to "ruled-out"
                    else ->
                        "the file does not parse but its bytes have not settled, so settled corruption is not proven" to "ruled-out"
                }
                "settings-leg" -> when {
                    settingsLostNow || settingsNulls || (parses && !healthy) ->
                        "the settings leg fails its probe (settings lost in the live store: $settingsLostNow; literal-null settings fields: $settingsNulls; parses but not disk-healthy: ${parses && !healthy})" to "confirmed"
                    else ->
                        "the settings leg passes every probe — present in shape, no literal-null fields, disk health holds" to "ruled-out"
                }
                "healthy-divergent" -> when {
                    parses && healthy && !settingsLostNow && nullFieldsNow.isEmpty() ->
                        "the file parses and passes integrity, no settings or semantic defect stands, and the vc96 restore warrant is $warranted — this divergence is healthy, newer state" to "confirmed"
                    else ->
                        "the file is not fully healthy on its probes (parses=$parses, diskHealthy=$healthy), so the divergence is not healthy state standing alone" to "ruled-out"
                }
                else -> "no test defined for this cause" to "ruled-out"
            }
            testResults[cause.id] = outcome.first
            verdicts[cause.id] = outcome.second
            val testId = try {
                session.beginTest(cause.id)
            } catch (e: Exception) {
                null
            }
            if (testId != null) {
                try {
                    session.endTest(testId, outcome.first, listOf(probeLine), outcome.second)
                } catch (e: Exception) {
                }
            }
        }

        // ---- step 5: the root cause, with its evidence
        // chain from symptom to cause.
        val preferred = if (primary.name == "SETTINGS_LOST" || primary.name == "NULL_STRING_FIELDS") {
            listOf("settings-leg", "damaged-store", "torn-write", "healthy-divergent")
        } else {
            listOf("damaged-store", "torn-write", "settings-leg", "healthy-divergent")
        }
        val rootId = preferred.firstOrNull { verdicts[it] == "confirmed" } ?: preferred.first()
        // ---- step 6, decided here (the fix itself lands in
        // the repair phase below): a fix is attempted only
        // when an approved store procedure answers a store
        // fault AND the root cause is not a torn write still
        // in flight. Everything else is report-only.
        val willAttemptFix = storeFaults.any { NovaRecovery.procedureApproved(it.procedure) } &&
            rootId != "torn-write"
        val evidence = mutableListOf<String>()
        evidence.add("symptom: ${primary.diagnosisLine()}")
        for (cause in ranked) {
            evidence.add("test of '${cause.label}': ${testResults[cause.id]} — verdict ${verdicts[cause.id]}")
        }
        evidence.add("vc96 restore warrant at diagnosis time: $warranted")
        if (!willAttemptFix) {
            evidence.add("reported, not attempted")
        }
        try {
            session.concludeRootCause(rootId, evidence)
        } catch (e: Exception) {
        }
        if (willAttemptFix) {
            // recordFix BEFORE the caller's fix lands: its
            // snapshot is the originals, the backup the
            // session's report cites (step 6 — nothing is
            // changed in place, rollback stays trivial).
            // vc98 (W8): the coding loop's patch form (owner
            // steer 2026-11-19 13:29 EST) — recordFix's second
            // argument is the FULL reviewable patch text, not
            // a reference: the named procedure(s) that will
            // run, the exact keys they will set, and the
            // source snapshot the values come from. The exact
            // VALUES are not knowable at this pre-fix call
            // site — the settings repairs copy them at repair
            // time from the checksum-verified snapshot the
            // procedure itself selects — so the patch names
            // procedures, keys and sources, and invents no
            // value. The procedure lines, though, name the
            // branch the repair phase WILL run for the state
            // diagnosed here, derived below from the same
            // probes managementStoreRepair branches on — a
            // fault's canonical procedure is its worst case,
            // and naming it for a state that rules it out
            // would record a fix that will not be attempted
            // (the vc96 case2 defect: a settings-lost pass
            // whose patch claimed the whole-store restore).
            // Where the diagnosed state settles no branch,
            // the line says the branch is decided at repair
            // time instead. The source ids below are read
            // read-only (snapshotVerifies hashes + reads the
            // registry; nothing is quarantined or moved).
            val healForSource = File(partition, HEAL_DIR)
            val verifiedSnaps = try {
                File(partition, "snapshots").listFiles()
                    ?.filter {
                        it.isFile && it.name.endsWith(".json") &&
                            !it.name.contains(NovaRecovery.TAMPERED_MARK)
                    }
                    ?.sortedByDescending { it.name }
                    ?.filter { NovaRecovery.snapshotVerifies(healForSource, it) }
                    ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
            val newestVerifiedId = verifiedSnaps.firstOrNull()?.name?.removeSuffix(".json")
            val cleanSettingsSourceId = verifiedSnaps.firstOrNull { sf ->
                val parsedSnap = parseJson(readTextSafe(sf))
                parsedSnap != null && NovaRecovery.settingsObject(parsedSnap) != null &&
                    NovaRecovery.nullStringFields(parsedSnap).none { it.startsWith("settings.") }
            }?.name?.removeSuffix(".json")
            val affectedKeys = mutableListOf<String>()
            if (settingsLostNow) {
                affectedKeys.add(
                    "settings (the whole settings object — absent from the live store, " +
                        "so no individual live keys stand to name)"
                )
            }
            if (settingsNulls) {
                affectedKeys.addAll(nullFieldsNow.filter { it.startsWith("settings.") })
            }
            if (storeFaults.any { it.procedure == NovaRecovery.PROC_RESTORE_VERIFIED_BACKUP }) {
                affectedKeys.add("${NovaStore.STORE_FILE} (the whole store file)")
            }
            if (affectedKeys.isEmpty()) {
                affectedKeys.add(
                    "the store/settings keys the named procedure's own probes find " +
                        "damaged at repair time (decided then, not at this call site)"
                )
            }
            // The branch managementStoreRepair will run for
            // the diagnosed state, derived from the SAME
            // conditions it branches on, in its order, over
            // the probes already taken above (parses /
            // healthy / warranted / settledUnparseable):
            //   parses + disk-healthy -> rewrite-from-memory
            //   not restore-warranted -> the settings-only
            //     repair (parses, settings lost, live root
            //     non-bare: PROC_REPAIR_RECOVERABLE_DATA)
            //   unparseable + not settled -> no branch is
            //     settled by this state (null: decided at
            //     repair time, when the file is re-read)
            //   otherwise (unparseable + settled, or parses
            //     but unhealthy with a bare root) -> the
            //     whole-store restore.
            val restoreBranch: String? = when {
                parses && healthy -> "rewrite-from-memory"
                !warranted -> NovaRecovery.PROC_REPAIR_RECOVERABLE_DATA
                !parses && !settledUnparseable -> null
                else -> NovaRecovery.PROC_RESTORE_VERIFIED_BACKUP
            }
            val procedures = storeFaults
                .filter { NovaRecovery.procedureApproved(it.procedure) }
                .map { fault ->
                    when {
                        fault.procedure != NovaRecovery.PROC_RESTORE_VERIFIED_BACKUP ->
                            "${fault.name} via ${fault.procedure}"
                        restoreBranch != null ->
                            "${fault.name} via $restoreBranch"
                        else ->
                            "${fault.name} via branch decided at repair time " +
                                "(managementStoreRepair re-reads the file then; " +
                                "the diagnosed state settles none of its branches, " +
                                "so no procedure it rules out is named here)"
                    }
                }
                .distinct()
            val patchText = buildString {
                append("patch (reviewable, smallest fix — originals untouched; rollback is " +
                    "the backup snapshot recordFix takes at this call):\n")
                for (p in procedures) append("procedure: $p\n")
                append("concluded root cause: $rootId\n")
                append("keys set: ${affectedKeys.joinToString(", ")}\n")
                append("values: copied verbatim at repair time by the procedure itself — " +
                    "exact values are not knowable at this pre-fix call site and none " +
                    "is invented here\n")
                append("source for restore-from-verified-backup / essential-settings " +
                    "restore: newest checksum-verified snapshot " +
                    (newestVerifiedId ?: "— none verified stands at diagnosis time") + "\n")
                append("source for the literal-null settings repair: newest " +
                    "checksum-verified snapshot whose own settings are clean " +
                    (cleanSettingsSourceId ?: "— none verified with clean settings stands at diagnosis time") + "\n")
                append("the branch named above is derived from the diagnosis-time " +
                    "probes by the same conditions managementStoreRepair branches " +
                    "on, and it re-checks those probes (the vc96 warrant and settle " +
                    "probes) against the file at repair time; a rewrite-from-memory " +
                    "sets no snapshot values — it writes the live store back out")
            }
            try {
                session.recordFix(
                    "Smallest fix through the existing approved store repair only " +
                        "(managementStoreRepair / repairNullSettingsFromVerified / " +
                        "restoreEssentialSettingsFromVerified) under the vc96 restore " +
                        "warrant — the loop adds no new repair power",
                    patchText
                )
            } catch (e: Exception) {
            }
        }
        return session to settingsBefore
    }

    /** The device self-test probes: real checks over the
     *  live store, the prompt assembly, the steps engine, the
     *  settings read-back, and the sealed partitions whose
     *  digests were taken before the repair. */
    private fun deviceSelfTestSeam(
        filesDir: File,
        sealedBefore: Map<String, String>
    ): NovaRecovery.SelfTestSeam {
        val partition = partitionDir(filesDir)
        val heal = healDir(filesDir)
        return object : NovaRecovery.SelfTestSeam {
            override fun storeParsesAndVerifies(): Boolean {
                val f = NovaStore.currentFile() ?: return false
                if (!f.exists() || parseJson(readTextSafe(f)) == null) return false
                val manifest = NovaRecovery.readManifest(heal) ?: return true
                return NovaRecovery.verifyManifest(partition, manifest)
                    .none { it.relPath == NovaStore.STORE_FILE }
            }
            override fun promptAssembles(): Boolean {
                val ctx = appCtx ?: return false
                return try {
                    NovaContext.systemPrompt(ctx).isNotEmpty()
                } catch (e: Exception) {
                    false
                }
            }
            override fun stepsSettleSynthetic(): Boolean {
                val probe = NovaSteps.Step(
                    "selftest-" + System.currentTimeMillis(), "tool", "", "Self test"
                )
                probe.done()
                return probe.state == "done"
            }
            override fun settingsReadBack(): Boolean =
                NovaStore.settings().has("novaName")
            override fun sealedPartitionsUntouched(): Boolean {
                val after = NovaRecovery.sealedPartitionDigests(
                    partition.parentFile ?: partition, partition.name
                )
                return NovaRecovery.sealedUntouched(sealedBefore, after)
            }
        }
    }

    // ---------------- small helpers ----------------

    private fun journal(stage: String, text: String) {
        try {
            NovaJournal.write("selfheal", stage, text)
        } catch (e: Exception) {
            // The journal must never take healing down with it.
        }
    }

    /** The active partition's directory: the loaded store
     *  file's own folder, or the legacy store folder before any
     *  store loads. Heal state lives INSIDE the partition, so
     *  one account's heal record can never name another's. */
    fun partitionDir(filesDir: File): File =
        NovaStore.currentFile()?.parentFile ?: File(filesDir, NovaStore.STORE_DIR)

    fun healDir(filesDir: File): File = File(partitionDir(filesDir), HEAL_DIR)

    private fun processedKeys(dir: File): Set<String> {
        val state = parseJson(readTextSafe(File(File(dir, HEAL_DIR), STATE_FILE))) ?: return emptySet()
        val arr = state.optJSONArray("processed") ?: return emptySet()
        val out = mutableSetOf<String>()
        for (i in 0 until arr.length()) arr.optString(i, "").ifEmpty { null }?.let { out.add(it) }
        return out
    }

    private fun saveProcessedKeys(dir: File, keys: Set<String>) {
        try {
            val hd = File(dir, HEAL_DIR)
            hd.mkdirs()
            val arr = JSONArray()
            for (k in keys.toList().takeLast(MAX_PROCESSED_KEPT)) arr.put(k)
            File(hd, STATE_FILE).writeText(JSONObject().put("processed", arr).toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    private fun parseJson(text: String?): JSONObject? {
        if (text.isNullOrEmpty()) return null
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            null
        }
    }

    private fun readTextSafe(f: File): String? = try {
        if (f.exists()) f.readText(Charsets.UTF_8) else null
    } catch (e: Exception) {
        null
    }
}
