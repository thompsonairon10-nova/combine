package com.nova.agent

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * NovaRecovery — the pure core of her self-recovery system
 * (vc92 Fix 11 expansion, owner order 2026-11-19 00:44 EST:
 * detection, verified-backup recovery, crash-loop safe
 * recovery, signing integrity, essential-settings restore,
 * and update rollback).
 *
 * Everything here is plain functions over files and state
 * models — no Android types — so host fixtures drive every
 * rule without a device. The device glue (PackageManager
 * certificate read, the store install, the chat report door)
 * lives in the heal engine, which calls these seams; this
 * module names no other class in the app except the store's
 * own constants, and carries no surface of any kind.
 *
 * The rules that govern every function below:
 *  - A backup is restored from ONLY when its recorded
 *    checksum still matches its bytes. A backup that fails
 *    verification is quarantined (kept aside under a
 *    tampered name, never deleted) and the next verified
 *    backup is used; when none verifies, the fault is
 *    reported unrepairable — a tampered backup is NEVER
 *    restored from.
 *  - Restores are scoped to the damaged partition's own
 *    files. Nothing here ever names another account's
 *    partition, and sealed per-account data is never wiped
 *    by a restore.
 *  - An integrity failure is reported exactly (what
 *    mismatched, expected vs observed) and never silently
 *    acted past.
 */
object NovaRecovery {

    // ---------------- constants of record ----------------

    /** The lineage signing certificate's SHA-256, of record
     *  (owner order 2026-11-19 00:44 EST). The device glue
     *  reads the installed certificate from the platform at
     *  runtime; this constant is the comparison it must meet. */
    const val LINEAGE_CERT_SHA256 =
        "88ab613295794b992ef2d21607e099845eedbb96db14c1b516effabeea22aaed"

    /** Crash-loop window: unclean exits inside this span
     *  count toward safe recovery (10 minutes). */
    const val CRASH_WINDOW_MS: Long = 600_000L

    /** Crash-loop threshold: this many unclean exits inside
     *  [CRASH_WINDOW_MS] trigger safe recovery. */
    const val CRASH_LOOP_THRESHOLD = 3

    /** The clean-exit marker file (inside the heal dir). */
    const val MARKER_FILE = "clean-exit-marker.json"

    /** The snapshot checksum registry file (inside the heal
     *  dir): snapshot file name → SHA-256 recorded at a
     *  verified-good moment. Kept OUT of the snapshots folder
     *  itself so the rollback list never sees it. */
    const val SNAPSHOT_CHECKSUMS_FILE = "snapshot-checksums.json"

    /** The pending-update state file (inside the heal dir). */
    const val UPDATE_STATE_FILE = "pending-update.json"

    /** The store manifest file (inside the heal dir). */
    const val MANIFEST_FILE = "store-manifest.json"

    /** Quarantine suffix marker for a backup whose checksum
     *  failed: the file is renamed, never deleted. */
    const val TAMPERED_MARK = ".tampered-"

    // ---------------- checksums ----------------

    fun sha256Hex(bytes: ByteArray): String = NovaSkills.sha256Hex(bytes)

    /** SHA-256 of a file's bytes, or null when unreadable. */
    fun sha256File(f: File): String? = try {
        if (f.isFile) sha256FileStreamed(f) else null
    } catch (e: Exception) {
        null
    }
    /** vc212 amendment §OOM: the streamed file digest
     *  (64 KB chunks) — the pre-amendment sha256File held
     *  the whole file in memory to hash it. */
    fun sha256FileStreamed(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }


    /** Normalise a certificate hash for comparison: platform
     *  readers hand back colon-separated upper-case forms. */
    fun normaliseHash(s: String?): String =
        (s ?: "").replace(":", "").replace(" ", "").lowercase()

    // ---------------- item 4: signing integrity (pure verdict) ----------------

    /**
     * The integrity verdict for an observed signing
     * certificate hash. Returns null when the observed hash
     * IS the lineage certificate; otherwise one exact line
     * naming what mismatched (expected vs observed, or that
     * the certificate could not be read at all). A non-null
     * result is a report, never a silent pass.
     */
    fun appIntegrityFailure(observedSha256: String?): String? {
        val observed = normaliseHash(observedSha256)
        if (observed.isEmpty()) {
            return "Integrity check failed: I could not read my own signing certificate from the " +
                "system at all, so I cannot prove this build is mine. Expected the lineage " +
                "certificate SHA-256 $LINEAGE_CERT_SHA256. I am naming it instead of running " +
                "past it — nothing was changed."
        }
        if (observed == LINEAGE_CERT_SHA256) return null
        return "Integrity check failed: my signing certificate does not match my lineage. " +
            "Expected SHA-256 $LINEAGE_CERT_SHA256 but the installed build carries $observed. " +
            "This build did not come from my own signing line, so I am naming it exactly and " +
            "changing nothing until it is looked at."
    }

    // ---------------- item 1: the store manifest ----------------

    /** One manifest divergence: [relPath] is the covered file
     *  (relative to the partition dir), [kind] is "mismatch"
     *  or "missing", [expected]/[actual] the recorded and
     *  observed SHA-256 (actual empty when missing). */
    data class ManifestFault(val relPath: String, val kind: String, val expected: String, val actual: String) {
        fun line(): String =
            if (kind == "missing") {
                "Store integrity fault: the file '$relPath' in my saved data is missing — the " +
                    "manifest recorded it (SHA-256 $expected) at the last verified-good write."
            } else {
                "Store integrity fault: the file '$relPath' in my saved data no longer matches " +
                    "its manifest checksum — recorded $expected, on disk now $actual."
            }
    }

    /** Build the manifest body over [relPaths] under [root]:
     *  {files: {relPath: {sha256, bytes}}}. Files that cannot
     *  be read are omitted (a later verify reports them). */
    fun buildManifest(root: File, relPaths: List<String>): JSONObject {
        val files = JSONObject()
        for (rel in relPaths) {
            val f = File(root, rel)
            val hash = sha256File(f) ?: continue
            files.put(rel, JSONObject().put("sha256", hash).put("bytes", f.length()))
        }
        return JSONObject().put("files", files)
    }

    fun writeManifest(healDir: File, manifest: JSONObject) {
        try {
            healDir.mkdirs()
            File(healDir, MANIFEST_FILE).writeText(manifest.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    fun readManifest(healDir: File): JSONObject? {
        val f = File(healDir, MANIFEST_FILE)
        if (!f.isFile) return null
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    /** Verify the partition against [manifest]: one fault per
     *  covered file that is missing or whose bytes no longer
     *  hash to the recorded checksum. */
    fun verifyManifest(root: File, manifest: JSONObject): List<ManifestFault> {
        val out = mutableListOf<ManifestFault>()
        val files = manifest.optJSONObject("files") ?: return out
        val keys = files.keys()
        while (keys.hasNext()) {
            val rel = keys.next()
            val expected = files.optJSONObject(rel)?.optString("sha256", "") ?: ""
            val f = File(root, rel)
            if (!f.isFile) {
                out.add(ManifestFault(rel, "missing", expected, ""))
            } else {
                val actual = sha256File(f) ?: ""
                if (actual != expected) out.add(ManifestFault(rel, "mismatch", expected, actual))
            }
        }
        return out
    }

    // ---------------- item 2: verified backups ----------------

    /** Record checksums for every parseable snapshot in
     *  [snapshotsDir] into the registry in [healDir]. Called
     *  at verified-good moments (a pass where the store
     *  parsed and verified), so a checksum in the registry
     *  means "these bytes were good when recorded". Returns
     *  how many snapshots the registry now covers. */
    fun registerSnapshotChecksums(healDir: File, snapshotsDir: File): Int {
        val reg = readSnapshotChecksums(healDir)
        val files = snapshotsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedBy { it.name } ?: emptyList()
        var dirty = false
        for (sf in files) {
            if (reg.has(sf.name)) continue
            val body = try {
                sf.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                null
            } ?: continue
            val parses = try {
                JSONObject(body); true
            } catch (e: Exception) {
                false
            }
            if (!parses) continue
            reg.put(sf.name, sha256Hex(body.toByteArray(Charsets.UTF_8)))
            dirty = true
        }
        if (dirty) writeSnapshotChecksums(healDir, reg)
        return reg.length()
    }

    fun readSnapshotChecksums(healDir: File): JSONObject {
        val f = File(healDir, SNAPSHOT_CHECKSUMS_FILE)
        if (!f.isFile) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            JSONObject()
        }
    }

    private fun writeSnapshotChecksums(healDir: File, reg: JSONObject) {
        try {
            healDir.mkdirs()
            File(healDir, SNAPSHOT_CHECKSUMS_FILE).writeText(reg.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    /** True only when [snapshot] has a recorded checksum AND
     *  its current bytes still hash to it. No record, no
     *  restore — an unrecorded backup is unverified. */
    fun snapshotVerifies(healDir: File, snapshot: File): Boolean {
        val recorded = readSnapshotChecksums(healDir).optString(snapshot.name, "")
        if (recorded.isEmpty()) return false
        val actual = sha256File(snapshot) ?: return false
        return actual == recorded
    }

    data class VerifiedPick(val file: File?, val quarantined: List<File>)

    /**
     * The newest snapshot in [snapshotsDir] whose checksum
     * verifies, newest first. Every snapshot examined on the
     * way that HAS a recorded checksum but no longer matches
     * it is quarantined (renamed with [TAMPERED_MARK], bytes
     * kept) and named in the result — it is never returned,
     * never restored from. Snapshots with no recorded
     * checksum are unverified and are skipped (left in
     * place; only a proven mismatch is quarantined).
     */
    fun newestVerifiedSnapshot(healDir: File, snapshotsDir: File): VerifiedPick {
        val reg = readSnapshotChecksums(healDir)
        val files = snapshotsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") && !it.name.contains(TAMPERED_MARK) }
            ?.sortedByDescending { it.name } ?: emptyList()
        val quarantined = mutableListOf<File>()
        for (sf in files) {
            val recorded = reg.optString(sf.name, "")
            if (recorded.isEmpty()) continue
            val actual = sha256File(sf)
            if (actual == recorded) return VerifiedPick(sf, quarantined)
            val aside = File(snapshotsDir, sf.name + TAMPERED_MARK + System.currentTimeMillis())
            if (sf.renameTo(aside)) quarantined.add(aside) else quarantined.add(sf)
        }
        return VerifiedPick(null, quarantined)
    }

    // ---------------- item 3: clean-exit marker + crash loop ----------------

    /** What a start concludes from the marker it found.
     *  [crashesInWindow] counts RECORDED CRASHES only (vc94,
     *  Defect 3a — the field is honest about what it counts):
     *  exits evidenced by the crash recorder's own exception
     *  records, inside the window. An unclean marker exit is
     *  NOT a crash and never enters that count. */
    data class StartVerdict(
        val unclean: Boolean,
        val crashesInWindow: Int,
        val safeRecovery: Boolean,
        val previousCrashTs: Long
    )

    /**
     * Start-of-run marker step: read the marker the previous
     * run left. State "running" (or a crash record's
     * presence, folded in by the caller via [crashRecordTs])
     * means the previous run never reached its clean exit —
     * an unclean shutdown.
     *
     * vc94 (Defect 3a) — TWO histories, kept separate:
     *  - the UNCLEAN history: every unclean exit (marker left
     *    "running", or a crash record folded in). It feeds
     *    the journal's unclean-exit line and nothing else.
     *    An installer force-stop, an OS background kill and a
     *    relaunch pattern all land here — none of them is a
     *    crash, and this history can never, by itself, reach
     *    the loop threshold or arm an update rollback.
     *  - the CRASH history: only exits the crash recorder
     *    evidenced with an actual exception record
     *    ([crashRecordTs] > 0). [CRASH_LOOP_THRESHOLD]
     *    counts THIS history alone. It is pruned by the
     *    window only — a clean exit or a backgrounding
     *    writes the marker "clean" but never erases an
     *    in-window crash record.
     * A marker written by a pre-vc94 build carries only an
     * unclean history; those entries stay unclean-history
     * entries — they are never promoted to crashes after the
     * fact. The marker is rewritten "running" for THIS run.
     */
    fun onStart(healDir: File, now: Long, crashRecordTs: Long = 0L): StartVerdict {
        healDir.mkdirs()
        val markerFile = File(healDir, MARKER_FILE)
        var state = ""
        var uncleanHistory = mutableListOf<Long>()
        var crashHistory = mutableListOf<Long>()
        if (markerFile.isFile) {
            try {
                val m = JSONObject(markerFile.readText(Charsets.UTF_8))
                state = m.optString("state", "")
                val arr = m.optJSONArray("uncleanHistory")
                if (arr != null) {
                    for (i in 0 until arr.length()) uncleanHistory.add(arr.optLong(i))
                }
                val carr = m.optJSONArray("crashHistory")
                if (carr != null) {
                    for (i in 0 until carr.length()) crashHistory.add(carr.optLong(i))
                }
            } catch (e: Exception) {
                // An unreadable marker is itself an unclean
                // sign: the previous run's state is unknown.
                // Unclean — but still not a recorded crash.
                state = "running"
            }
        }
        val unclean = state == "running" || crashRecordTs > 0L
        if (unclean) {
            uncleanHistory.add(if (crashRecordTs > 0L) crashRecordTs else now)
        }
        if (crashRecordTs > 0L) {
            crashHistory.add(crashRecordTs)
        }
        uncleanHistory = uncleanHistory.filter { now - it <= CRASH_WINDOW_MS }.toMutableList()
        crashHistory = crashHistory.filter { now - it <= CRASH_WINDOW_MS }.toMutableList()
        writeMarker(healDir, "running", uncleanHistory, crashHistory, now)
        val safe = crashHistory.size >= CRASH_LOOP_THRESHOLD
        return StartVerdict(unclean, crashHistory.size, safe, if (crashRecordTs > 0L) crashRecordTs else 0L)
    }

    /** Graceful-shutdown step: the marker goes "clean" and
     *  the unclean history clears — the next start is a
     *  fresh run, not an unclean exit. The recorded-crash
     *  history is NOT erased (vc94, Defect 3a): in-window
     *  crash records survive a clean exit and age out by
     *  the window only. */
    fun onCleanExit(healDir: File, now: Long) {
        healDir.mkdirs()
        val crashes = readMarkerHistories(healDir).second
            .filter { now - it <= CRASH_WINDOW_MS }
        writeMarker(healDir, "clean", emptyList(), crashes, now)
    }

    /** Backgrounding step (vc94, Defect 3b — the door the
     *  coordinator's onPause call site uses): the run
     *  reached backgrounding without crashing, so the
     *  marker goes "clean" — a later OS kill of the
     *  backgrounded process is then not even an unclean
     *  exit. Neither history is cleared: unclean entries
     *  stay as the record they are, and recorded crashes
     *  are never erased here (window pruning only). */
    fun onBackgroundedClean(healDir: File, now: Long) {
        healDir.mkdirs()
        val (uncleanHistory, crashHistory) = readMarkerHistories(healDir)
        writeMarker(
            healDir, "clean",
            uncleanHistory.filter { now - it <= CRASH_WINDOW_MS },
            crashHistory.filter { now - it <= CRASH_WINDOW_MS },
            now
        )
    }

    /** The marker's two histories as last written (empty
     *  lists when the marker is absent or unreadable). */
    private fun readMarkerHistories(healDir: File): Pair<List<Long>, List<Long>> {
        val markerFile = File(healDir, MARKER_FILE)
        if (!markerFile.isFile) return emptyList<Long>() to emptyList<Long>()
        return try {
            val m = JSONObject(markerFile.readText(Charsets.UTF_8))
            fun read(key: String): List<Long> {
                val arr = m.optJSONArray(key) ?: return emptyList()
                val out = mutableListOf<Long>()
                for (i in 0 until arr.length()) out.add(arr.optLong(i))
                return out
            }
            read("uncleanHistory") to read("crashHistory")
        } catch (e: Exception) {
            emptyList<Long>() to emptyList<Long>()
        }
    }

    private fun writeMarker(
        healDir: File,
        state: String,
        uncleanHistory: List<Long>,
        crashHistory: List<Long>,
        now: Long
    ) {
        try {
            val uarr = org.json.JSONArray()
            for (t in uncleanHistory) uarr.put(t)
            val carr = org.json.JSONArray()
            for (t in crashHistory) carr.put(t)
            val m = JSONObject()
                .put("state", state)
                .put("ts", now)
                .put("uncleanHistory", uarr)
                .put("crashHistory", carr)
            File(healDir, MARKER_FILE).writeText(m.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    // ---------------- item 3b: the native-generate breadcrumb (Episode 35) ----------------

    /** The native-generate breadcrumb file (inside the heal
     *  dir): written by NovaLocalBrain immediately BEFORE a
     *  native generate call and deleted when the call returns.
     *  A native fault (SIGSEGV / SIGABRT inside the on-device
     *  engine) is a signal, not a Throwable — no Java handler
     *  runs, the crash recorder writes nothing, and the finally
     *  that would delete this file never executes. A marker
     *  still standing at the next start is therefore the only
     *  evidence a native death leaves, and [consumeNativeGenerateMarker]
     *  turns it into a named record: her crash accounting can
     *  see this class of death, where before it read a native
     *  death as "recorded crashes: 0". */
    const val NATIVE_MARKER_FILE = "native-generate-marker.json"

    /** Breadcrumb down: a native generate is starting. [model]
     *  is the model file's name, [door] the generate door that
     *  started it ("text", "litert-text", "image", "audio",
     *  "speech", "decide", "probe"). Best-effort by design —
     *  the breadcrumb must never take a generate down. */
    fun noteNativeGenerateStart(healDir: File, model: String, door: String, now: Long) {
        try {
            healDir.mkdirs()
            val m = JSONObject()
                .put("state", "generating")
                .put("model", model)
                .put("door", door)
                .put("ts", now)
            File(healDir, NATIVE_MARKER_FILE).writeText(m.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    /** Breadcrumb up: the native call returned (any outcome
     *  the JVM can see), so this run's generate is not the
     *  thing a future start should name. */
    fun noteNativeGenerateEnd(healDir: File) {
        try {
            File(healDir, NATIVE_MARKER_FILE).delete()
        } catch (e: Exception) {
        }
    }

    /** The plain-words record for a native death, in the
     *  owner's register: what was running, and why it left no
     *  crash record. An unreadable marker still names the
     *  road, without inventing the model or door it carried. */
    fun nativeDeathLine(model: String, door: String): String {
        val what = if (model.isNotEmpty()) {
            "my on-phone brain was in the middle of a generate (model $model" +
                (if (door.isNotEmpty()) ", through the $door door" else "") + ")"
        } else {
            "my on-phone brain was in the middle of a generate"
        }
        return "My last run ended while $what — the crash happened inside the " +
            "on-device engine itself, where my crash recorder cannot see it, so it " +
            "left no crash record. That is a native crash, named here so it is not silent."
    }

    /**
     * Start-of-run breadcrumb step (the heal engine calls this
     * beside the clean-exit marker step): read the marker a
     * previous run left and ALWAYS clear it — a marker is one
     * run's evidence, never carried twice. Returns the record
     * line to file when this start is [unclean] (the previous
     * run never reached its clean exit) and a marker stands:
     * the generate it names is where that run died. On a clean
     * start the marker can only be a leftover of a generate
     * that was in flight when the run backgrounded — the run
     * itself exited cleanly, so it is cleared without a record.
     */
    fun consumeNativeGenerateMarker(healDir: File, unclean: Boolean): String? {
        val f = File(healDir, NATIVE_MARKER_FILE)
        if (!f.isFile) return null
        var model = ""
        var door = ""
        try {
            val m = JSONObject(f.readText(Charsets.UTF_8))
            model = m.optString("model", "")
            door = m.optString("door", "")
        } catch (e: Exception) {
            // An unreadable marker still names the road.
        }
        try {
            f.delete()
        } catch (e: Exception) {
        }
        if (!unclean) return null
        return nativeDeathLine(model, door)
    }

    /** The exact chat line for a crash-loop safe recovery:
     *  the RECORDED-crash count (vc94, Defect 3c — the count
     *  is the crash recorder's evidence, never an unclean-
     *  exit count), the window, and what was restored. */
    fun crashLoopReportLine(verdict: StartVerdict, restoredFrom: String?): String {
        val windowMin = CRASH_WINDOW_MS / 60_000L
        val base = "I crashed ${verdict.crashesInWindow} times inside " +
            "$windowMin minutes — each one a crash my recorder caught — that is a " +
            "crash loop, so I ran my safe recovery. "
        return if (restoredFrom != null) {
            base + "I restored my settings and saved state from my last verified good save " +
                "($restoredFrom), whose checksum verified before I used it. Nothing outside " +
                "this account's own saved data was touched, and no other account's data was touched."
        } else {
            base + "I looked for a verified good save to restore from and found none whose " +
                "checksum verified, so I changed nothing rather than restore from an " +
                "unproven copy — the loop itself is named here so it is not silent."
        }
    }

    // ---------------- item 5: essential settings ----------------

    /** The settings object inside a store body, or null when
     *  the body carries none in shape. */
    fun settingsObject(storeBody: JSONObject): JSONObject? =
        if (storeBody.has("settings") && !storeBody.isNull("settings")) {
            storeBody.optJSONObject("settings")
        } else {
            null
        }

    /** True when a live store body has lost its settings
     *  partition (missing, null, or not an object). */
    fun settingsLost(storeBody: JSONObject): Boolean = settingsObject(storeBody) == null

    // ---------------- item 6: update gate + rollback ----------------

    /** What the first start on a version concludes. */
    data class VersionVerdict(val changed: Boolean, val previousVersion: Int, val currentVersion: Int)

    /**
     * Record this start's version in the update state. When
     * [currentVersion] differs from the last recorded one,
     * the verdict says so and the state is stamped
     * "pre-update-pending" — the caller takes the pre-update
     * snapshot BEFORE any migration or data change runs and
     * calls [notePreUpdateSnapshot] with its name. When the
     * version is unchanged, a pending state from an earlier
     * update is left exactly as it stands (its health verdict
     * is still owed).
     */
    fun noteVersionStart(healDir: File, currentVersion: Int, now: Long): VersionVerdict {
        healDir.mkdirs()
        val f = File(healDir, UPDATE_STATE_FILE)
        var previous = -1
        var pending = false
        if (f.isFile) {
            try {
                val s = JSONObject(f.readText(Charsets.UTF_8))
                previous = s.optInt("versionCode", -1)
                pending = s.optBoolean("pending", false)
            } catch (e: Exception) {
            }
        }
        if (previous == currentVersion) return VersionVerdict(false, previous, currentVersion)
        if (previous < 0) {
            // First recorded start ever: baseline, not an update.
            writeUpdateState(healDir, currentVersion, false, "", -1, -1L, now)
            return VersionVerdict(false, previous, currentVersion)
        }
        if (!pending) {
            writeUpdateState(healDir, currentVersion, true, "", previous, -1L, now)
        }
        return VersionVerdict(true, previous, currentVersion)
    }

    /** Stamp the pending update with the pre-update snapshot
     *  that was taken for it (name + the version it came
     *  from), and register that snapshot's checksum so the
     *  rollback path can verify it before restoring. */
    fun notePreUpdateSnapshot(healDir: File, snapshotsDir: File, snapshot: File, fromVersion: Int) {
        val body = try {
            snapshot.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            null
        } ?: return
        val reg = readSnapshotChecksums(healDir)
        reg.put(snapshot.name, sha256Hex(body.toByteArray(Charsets.UTF_8)))
        writeSnapshotChecksums(healDir, reg)
        val f = File(healDir, UPDATE_STATE_FILE)
        var current = -1
        if (f.isFile) {
            try {
                current = JSONObject(f.readText(Charsets.UTF_8)).optInt("versionCode", -1)
            } catch (e: Exception) {
            }
        }
        writeUpdateState(healDir, current, true, snapshot.name, fromVersion, -1L, System.currentTimeMillis())
    }

    /** The pending update's snapshot name, or "" when no
     *  update is awaiting its health verdict. */
    fun pendingUpdateSnapshot(healDir: File): String {
        val f = File(healDir, UPDATE_STATE_FILE)
        if (!f.isFile) return ""
        return try {
            val s = JSONObject(f.readText(Charsets.UTF_8))
            if (s.optBoolean("pending", false)) s.optString("snapshot", "") else ""
        } catch (e: Exception) {
            ""
        }
    }

    fun pendingUpdateFromVersion(healDir: File): Int {
        val f = File(healDir, UPDATE_STATE_FILE)
        if (!f.isFile) return -1
        return try {
            JSONObject(f.readText(Charsets.UTF_8)).optInt("fromVersion", -1)
        } catch (e: Exception) {
            -1
        }
    }

    /** Close out a pending update (rolled back, or accepted
     *  after a healthy pass): the current version becomes the
     *  recorded baseline and nothing stays pending. */
    fun settleUpdate(healDir: File, currentVersion: Int, now: Long) {
        writeUpdateState(healDir, currentVersion, false, "", -1, -1L, now)
    }

    private fun writeUpdateState(
        healDir: File,
        versionCode: Int,
        pending: Boolean,
        snapshot: String,
        fromVersion: Int,
        unused: Long,
        now: Long
    ) {
        try {
            healDir.mkdirs()
            val s = JSONObject()
                .put("versionCode", versionCode)
                .put("pending", pending)
                .put("snapshot", snapshot)
                .put("fromVersion", fromVersion)
                .put("ts", now)
            File(healDir, UPDATE_STATE_FILE).writeText(s.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    /**
     * The rollback decision, pure: a pending update rolls
     * back when its health checks failed — a crash loop, or
     * an integrity failure — and a verified pre-update
     * snapshot exists to roll back TO. No pending update, no
     * failure, or no snapshot means no rollback.
     */
    fun decideUpdateRollback(pendingSnapshot: String, crashLoop: Boolean, integrityFailed: Boolean): Boolean =
        pendingSnapshot.isNotEmpty() && (crashLoop || integrityFailed)

    // ---------------- management layer (owner 2026-11-19 00:48 EST) ----------------
    //
    // She manages her own health as a loop: the detectors
    // (manifest, crash marker, integrity, the rendered-
    // surface watch) hand her DIAGNOSED faults; she may run
    // the APPROVED PROCEDURES below on her own authority;
    // anything outside that set is ask-first through her
    // existing approval door, never acted on silently.
    // After any repair she runs the post-repair self-test;
    // a repair counts as done only when the test passes.

    /** Procedure: restore the store (or the damaged part of
     *  it) from a checksum-verified timestamped backup. */
    const val PROC_RESTORE_VERIFIED_BACKUP = "restore-from-verified-backup"

    /** Procedure: repair a recoverable configuration/data
     *  fault in place (essential settings restored from a
     *  verified backup's settings; a damaged store file
     *  rewritten from intact live memory). */
    const val PROC_REPAIR_RECOVERABLE_DATA = "repair-recoverable-configuration-or-data"

    /** Procedure: restart wedged state — settle steps left
     *  running after their turn ended and drain stale
     *  episodes, through the watch pass's seams. */
    const val PROC_RESTART_WEDGED_STATE = "restart-wedged-state"

    /** Procedure: roll a bad update's DATA back to the
     *  pre-update snapshot (the binary itself is never part
     *  of any autonomous procedure — see the ask-first list). */
    const val PROC_ROLLBACK_UPDATE_DATA = "roll-back-update-data"

    /** THE autonomous set: the only procedures she may run
     *  on her own authority. Anything not named here is not
     *  autonomous, by construction. */
    val APPROVED_PROCEDURES: List<String> = listOf(
        PROC_RESTORE_VERIFIED_BACKUP,
        PROC_REPAIR_RECOVERABLE_DATA,
        PROC_RESTART_WEDGED_STATE,
        PROC_ROLLBACK_UPDATE_DATA
    )

    /** Ask-first actions: a repair needing one of these
     *  requires the owner's authorization through the
     *  existing approval door BEFORE anything is done. */
    val ASK_FIRST_ACTIONS: List<String> = listOf(
        "restore-from-an-unverified-backup",
        "wipe-or-rebuild-account-data",
        "touch-another-accounts-partition",
        "delete-quarantined-evidence",
        "install-or-downgrade-the-app-binary",
        "change-security-or-credential-state"
    )

    fun procedureApproved(procedure: String?): Boolean =
        procedure != null && procedure in APPROVED_PROCEDURES

    fun requiresAuthorization(action: String): Boolean = action in ASK_FIRST_ACTIONS

    /** One fault as SHE owns it: which component detected
     *  it, what exactly is wrong, the stated cause (null =
     *  undiagnosed, reported as such — never an invented
     *  cause), and the approved procedure that answers it
     *  (null = no autonomous procedure; ask-first). */
    data class DiagnosedFault(
        val component: String,
        val name: String,
        val evidence: String,
        val cause: String?,
        val procedure: String?
    ) {
        fun diagnosisLine(): String {
            val causeText = cause ?: "I have not diagnosed the cause — I am reporting it undiagnosed rather than guessing one."
            val procText = when {
                procedure != null -> "Approved procedure I can run myself: $procedure."
                else -> "No approved procedure of mine covers this, so I will ask before acting."
            }
            return "[$component] $name — $evidence Cause: $causeText $procText"
        }
    }

    /** Diagnosis for a manifest fault (item 1 feeding the
     *  loop): the store file answers to the verified-backup
     *  restore; any other covered file has no backup behind
     *  it, so it escalates. */
    fun diagnoseManifestFault(fault: ManifestFault): DiagnosedFault {
        val cause = if (fault.kind == "missing") {
            "The file was present at the last verified-good write and is now gone — something " +
                "outside my verified writes removed it, or a write was interrupted before it landed."
        } else {
            "The file's bytes changed outside a verified-good write — the checksum recorded at " +
                "that write no longer matches what is on disk."
        }
        return DiagnosedFault(
            component = "manifest",
            name = "MANIFEST_" + fault.kind.uppercase(),
            evidence = fault.line(),
            cause = cause,
            procedure = if (fault.relPath == NovaStore.STORE_FILE) PROC_RESTORE_VERIFIED_BACKUP else null
        )
    }

    /** Diagnosis for lost essential settings (item 5). */
    fun diagnoseSettingsLost(): DiagnosedFault = DiagnosedFault(
        component = "store",
        name = "SETTINGS_LOST",
        evidence = "The live store carries no settings object in its expected shape.",
        cause = "The settings partition of the store was lost or damaged while the rest of the store survived.",
        procedure = PROC_REPAIR_RECOVERABLE_DATA
    )

    /** Bounded semantic check (audit E-S1, second leg):
     *  a store can parse perfectly and still carry the
     *  E-1 species — a critical text field whose value is
     *  the literal string "null", written by a producer
     *  that coerced a missing value to text. Returns the
     *  field paths: "settings.<key>" inside the settings
     *  object, "<key>" for the root's own string fields.
     *  Bounded by construction: the root's string values
     *  plus one level of the settings object — no deep
     *  walk, no transcript scan. */
    fun nullStringFields(storeBody: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val rootKeys = storeBody.keys()
        while (rootKeys.hasNext()) {
            val k = rootKeys.next()
            val v = storeBody.opt(k)
            if (v is String && v == "null") out.add(k)
        }
        val settings = settingsObject(storeBody)
        if (settings != null) {
            val sk = settings.keys()
            while (sk.hasNext()) {
                val k = sk.next()
                val v = settings.opt(k)
                if (v is String && v == "null") out.add("settings.$k")
            }
        }
        return out.sorted()
    }

    /** Diagnosis for the semantic leg: fields inside the
     *  settings object answer to the approved settings
     *  repair; a field anywhere else has no approved
     *  procedure (its value cannot be invented), so it
     *  escalates to ask-first. */
    fun diagnoseNullStringFields(fields: List<String>): DiagnosedFault = DiagnosedFault(
        component = "store",
        name = "NULL_STRING_FIELDS",
        evidence = "The store parses, but ${fields.size} critical text field(s) hold the " +
            "literal string \"null\": ${fields.joinToString(", ")}.",
        cause = "A producer wrote a missing value through a string coercion — the E-1 " +
            "species — so the field reads as the word null instead of holding its value.",
        procedure = if (fields.all { it.startsWith("settings.") }) PROC_REPAIR_RECOVERABLE_DATA else null
    )

    /** The post-repair self-test's checks, by name — the
     *  device glue supplies the real probes through this
     *  seam; host fixtures supply fakes. */
    interface SelfTestSeam {
        fun storeParsesAndVerifies(): Boolean
        fun promptAssembles(): Boolean
        fun stepsSettleSynthetic(): Boolean
        fun settingsReadBack(): Boolean
        fun sealedPartitionsUntouched(): Boolean
    }

    /** The self-test's named checks, in report order. */
    val SELF_TEST_CHECKS: List<String> = listOf(
        "store parses and verifies",
        "prompt assembles",
        "steps engine settles a synthetic step",
        "settings read back",
        "sealed partitions untouched"
    )

    data class SelfTestOutcome(val results: List<Pair<String, Boolean>>) {
        val passed: Boolean get() = results.all { it.second }
        fun failedNames(): List<String> = results.filter { !it.second }.map { it.first }
    }

    fun runSelfTest(seam: SelfTestSeam): SelfTestOutcome {
        fun probe(f: () -> Boolean): Boolean = try {
            f()
        } catch (e: Exception) {
            false
        }
        return SelfTestOutcome(
            listOf(
                SELF_TEST_CHECKS[0] to probe { seam.storeParsesAndVerifies() },
                SELF_TEST_CHECKS[1] to probe { seam.promptAssembles() },
                SELF_TEST_CHECKS[2] to probe { seam.stepsSettleSynthetic() },
                SELF_TEST_CHECKS[3] to probe { seam.settingsReadBack() },
                SELF_TEST_CHECKS[4] to probe { seam.sealedPartitionsUntouched() }
            )
        )
    }

    /** A digest over every OTHER account partition's store
     *  bytes (relative name → SHA-256), taken before a
     *  repair so the self-test can prove they are untouched
     *  after it. The active partition is excluded by name. */
    fun sealedPartitionDigests(accountsRoot: File, activePartitionName: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val dirs = accountsRoot.listFiles()?.filter { it.isDirectory && it.name != activePartitionName } ?: return out
        for (d in dirs) {
            val store = File(d, NovaStore.STORE_FILE)
            if (store.isFile) sha256File(store)?.let { out[d.name] = it }
        }
        return out
    }

    fun sealedUntouched(before: Map<String, String>, after: Map<String, String>): Boolean = before == after

    /** Her management report, in the owner's shape: what
     *  failed / what she repaired / what still needs
     *  attention. */
    fun managementReport(whatFailed: String, whatRepaired: String, needsAttention: String): String =
        "Self-repair report. What failed: $whatFailed " +
            "What I repaired: $whatRepaired " +
            "What still needs attention: $needsAttention"

    /** The authorization request line for a repair outside
     *  her boundaries: named, exact, and sent BEFORE any
     *  action — the action itself is not taken. */
    fun authorizationRequestLine(diagnosed: DiagnosedFault, action: String): String =
        "I found a fault I am not permitted to repair on my own authority, so I have NOT " +
            "acted on it. ${diagnosed.diagnosisLine()} The repair it needs is '$action', " +
            "which is on my ask-first list — give me your go-ahead and I will run it, or tell " +
            "me to leave it and I will."

    /** The exact chat line for an update rollback: what
     *  failed, what the data rolled back to, and the honest
     *  binary limit — the platform will not let an app
     *  silently reinstall or downgrade itself, so the prior
     *  build's file, installed by the owner's own tap, is
     *  the way back for the binary itself. */
    fun updateRollbackReportLine(fromVersion: Int, snapshotName: String, reason: String): String =
        "The update from version $fromVersion did not pass my health checks ($reason), so I " +
            "rolled my settings and saved data back to the snapshot I took before the update " +
            "applied anything ($snapshotName) — its checksum verified before I used it, and " +
            "no other account's data was touched. One limit, named plainly: I cannot reinstall " +
            "or downgrade my own app file — the system requires your tap for any install and " +
            "refuses downgrades — so if the new build itself keeps failing, the prior build's " +
            "file is the way back and installing it stays your tap."
}
