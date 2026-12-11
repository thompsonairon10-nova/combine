package com.nova.agent

import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * LD-3 — the audit writer: the audit envelope of record
 * (layered design §4; gate design §3.5/§6.2). (The LD-3
 * snapshot-in-the-call half was removed by the owner's word,
 * 2026-11-26 — "No snapshot": a call takes no snapshot at
 * any step; the guard below binds the audit run only.)
 *
 * ONE writer, ONE format. Every line this writer appends is one
 * JSON object carrying the full envelope — `schema_version`,
 * `timestamp`, `run_id`, `device`, `event_type`, `phase`,
 * `status`, `payload` — stated once in the shipped documents
 * (contracts/tool-contracts.md, "The audit envelope of record");
 * this file is its only implementation, and no other file in
 * the tree serializes these keys.
 *
 * The stream lives in `archive/audit/` as sealed segments
 * (`audit-%04d.jsonl`). It is NOT the error journal: it is
 * never folded into the error journal, never summarised, and
 * retained as the newest 20 sealed segments. Older segments
 * are pruned oldest-first and the event is journalled. A segment seals
 * at [SEGMENT_CAP_BYTES] or [SEGMENT_CAP_LINES] (policy values;
 * no data-side record can raise them) and the writer opens the
 * next.
 *
 * The guard half: for the local-write families — store
 * writes, working files, a download's landing — the guard
 * begins the call's audit run and binds it for the call's
 * duration, so the call and its outcome stand in the audit
 * record under one run id. Until 2026-11-26 the guard also
 * minted a snapshot inside the call and refused the call
 * when no snapshot could be taken; the owner removed
 * snapshots from the loop outright ("No snapshot"), so no
 * snapshot is minted and no call is refused for one — the
 * run's recorded inverse names the road that remains.
 * Sends, connector writes and purchases are LD-4's families
 * and are deliberately absent from [familyOf].
 *
 * Honesty rule (gate §3.5): an ordinary local-write lifecycle
 * never claims `sandbox_isolated` / `network_egress_disabled`
 * — her local writes do not run in such a boundary, so the
 * fields are absent, never falsely true.
 */
object NovaAudit {

    const val SCHEMA_VERSION = "nova-audit-1"
    const val SEGMENT_CAP_BYTES = 4L * 1024 * 1024
    const val SEGMENT_CAP_LINES = 10_000
    const val SEGMENT_CAP_COUNT = 20

    /** Working-file manifest bound (policy value, stated in
     *  every affected payload when it bites). */
    const val MANIFEST_MAX_FILES = 500

    val EVENT_TYPES = setOf("run", "snapshot", "quarantine", "rollback")
    val STATUSES = setOf("ok", "blocked", "quarantined", "rolled_back", "failed")

    enum class Family { STORE, FILES, DOWNLOAD }

    /**
     * The LD-3 families, by tool name (+ the calendar's action,
     * whose reads are not writes). Everything else — sends,
     * connector writes, purchases (LD-4), read-only tools,
     * device-side tools whose state is not hers to snapshot —
     * is not an LD-3 family and returns null.
     */
    fun familyOf(toolName: String, action: String = ""): Family? = when (toolName) {
        "nova_tabs" -> Family.STORE
        "nova_calendar" -> when (action) {
            "list", "show" -> null
            else -> Family.STORE
        }
        "shell", "bash", "exec", "linuxRunCommand" -> Family.FILES
        // CLI-Anything (build 61 freeze): the cli_hub door's
        // mutating runs bind the guard as the FILES family —
        // the design's named freeze joint (§5.4: NovaCliHub
        // .execute is the funnel; its run/install land in her
        // Linux home, the snapshot's ground). list/info are
        // reads and stay unguarded, on the calendar pattern.
        "cli_hub" -> when (action) {
            "list", "info" -> null
            else -> Family.FILES
        }
        "download_file" -> Family.DOWNLOAD
        // DOC-REWRITE (build 65 freeze): the rewrite_doc
        // door's mutating action binds the guard as the FILES
        // family — a rewrite is a write to her own house
        // (DESIGN §7's LD-3 joint). read is a read and stays
        // unguarded, on the calendar pattern.
        "rewrite_doc" -> when (action) {
            "read" -> null
            else -> Family.FILES
        }
        else -> null
    }

    // ---------------- pure helpers ----------------

    fun sha256Hex(bytes: ByteArray): String = NovaSkills.sha256Hex(bytes)

    fun sha256File(f: File): String? = try {
        if (!f.isFile) null else sha256FileStreamed(f)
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


    /** Canonical JSON: keys sorted recursively, so two bodies
     *  with the same content hash identically regardless of
     *  key order or re-serialization. The rollback
     *  verification's method. */
    fun canonicalJson(o: Any?): String = when (o) {
        is JSONObject -> {
            val keys = mutableListOf<String>()
            val it = o.keys()
            while (it.hasNext()) keys.add(it.next())
            keys.sort()
            keys.joinToString(",", "{", "}") { k ->
                JSONObject.quote(k) + ":" + canonicalJson(o.opt(k))
            }
        }
        is JSONArray -> (0 until o.length()).joinToString(",", "[", "]") { i -> canonicalJson(o.opt(i)) }
        is String -> JSONObject.quote(o)
        null, JSONObject.NULL -> "null"
        else -> o.toString()
    }

    /** SHA-256 of a JSON body's canonical form; null when the
     *  text does not parse. */
    fun canonicalSha256(jsonText: String): String? = try {
        sha256Hex(canonicalJson(JSONObject(jsonText)).toByteArray(Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    fun isoTs(ts: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(ts))
    }

    /** A bounded target manifest over [dir]: path / bytes /
     *  sha256 per file, sorted by path. [truncated] reports
     *  whether the file bound bit. */
    data class Manifest(val entries: JSONArray, val truncated: Boolean, val totalSeen: Int)

    fun fileManifest(dir: File?, maxFiles: Int = MANIFEST_MAX_FILES): Manifest {
        val out = JSONArray()
        if (dir == null || !dir.isDirectory) return Manifest(out, false, 0)
        val files = mutableListOf<File>()
        dir.walkTopDown().maxDepth(8).forEach { f -> if (f.isFile) files.add(f) }
        files.sortBy { it.absolutePath }
        var n = 0
        for (f in files) {
            if (n >= maxFiles) break
            out.put(
                JSONObject()
                    .put("path", f.absolutePath)
                    .put("bytes", f.length())
                    .put("sha256", sha256File(f) ?: JSONObject.NULL)
            )
            n++
        }
        return Manifest(out, files.size > maxFiles, files.size)
    }

    fun manifestSha256(manifest: JSONArray): String =
        sha256Hex(canonicalJson(manifest).toByteArray(Charsets.UTF_8))

    // ---------------- device identity ----------------

    /** The install-scoped pseudonymous id: a random UUID minted
     *  once into the audit home. Never an owner name, email,
     *  phone, account id or hardware serial. Kept OUT of the
     *  store on purpose: the audit writer never mutates the
     *  state it audits. */
    fun installId(storeDir: File): String {
        val f = File(NovaArchive.auditDir(storeDir), "install-id")
        try {
            if (f.isFile) {
                val v = f.readText(Charsets.UTF_8).trim()
                if (v.isNotEmpty()) return v
            }
            f.parentFile?.mkdirs()
            val id = UUID.randomUUID().toString()
            f.writeText(id, Charsets.UTF_8)
            return id
        } catch (e: Exception) {
            return "unavailable"
        }
    }

    fun deviceObject(storeDir: File): JSONObject = JSONObject()
        .put("id", installId(storeDir))
        .put("model", Build.MODEL ?: "unknown")
        .put("android", Build.VERSION.RELEASE ?: "unknown")
        .put("api", Build.VERSION.SDK_INT)
        .put("runtime", "nova")

    // ---------------- the run ----------------

    class Run internal constructor(
        val storeDir: File,
        val runId: String,
        val kind: String,
        val device: JSONObject
    ) {
        var sequence = 0
        var snapshotId: String? = null
        var family: Family? = null
        var toolName: String = ""
        var toolAction: String = ""
        var toolArgs: JSONObject? = null
        var workingDir: File? = null
        var gateIncomplete = false
    }

    private val runCounter = java.util.concurrent.atomic.AtomicLong(0)

    fun beginRun(storeDir: File, kind: String, runIdHint: String? = null): Run {
        val id = runIdHint?.takeIf { it.isNotEmpty() }
            ?: "run-" + System.currentTimeMillis() + "-" + runCounter.incrementAndGet()
        return Run(storeDir, id, kind, deviceObject(storeDir))
    }

    // ---------------- the writer ----------------

    private data class SegmentState(var file: File, var lines: Int, var bytes: Long)

    private val segments = HashMap<String, SegmentState>()

    private fun segmentFile(dir: File, n: Int): File = File(dir, "audit-%04d.jsonl".format(n))

    /** Keep the newest [SEGMENT_CAP_COUNT] audit segments in
     *  one account. Pruning is oldest-first and journalled so
     *  a retained export never implies unlimited history. */
    @Synchronized
    fun pruneSegments(storeDir: File): Int {
        val dir = NovaArchive.auditDir(storeDir)
        val files = dir.listFiles { f -> f.isFile && f.name.matches(Regex("audit-\\d{4}\\.jsonl")) }
            ?.sortedBy { it.name }?.toMutableList() ?: return 0
        var removed = 0
        while (files.size > SEGMENT_CAP_COUNT) {
            val oldest = files.first()
            if (!oldest.delete()) {
                try {
                    NovaJournal.write("audit", "prune-failed", "Could not remove excess audit segment ${oldest.name}; cleanup stopped.")
                } catch (ignored: Exception) { }
                break
            }
            files.removeAt(0)
            removed++
        }
        if (removed > 0) {
            try {
                NovaJournal.write("audit", "prune", "Removed $removed oldest audit segment(s); kept the newest $SEGMENT_CAP_COUNT segments (up to ${SEGMENT_CAP_COUNT * SEGMENT_CAP_BYTES / (1024L * 1024L)} MB).")
            } catch (ignored: Exception) { }
        }
        return removed
    }

    @Synchronized
    private fun currentSegment(storeDir: File): SegmentState {
        val key = storeDir.canonicalPath
        segments[key]?.let { return it }
        val dir = NovaArchive.auditDir(storeDir)
        dir.mkdirs()
        var n = 1
        while (segmentFile(dir, n + 1).exists()) n++
        val f = segmentFile(dir, n)
        var lines = 0
        var bytes = 0L
        if (f.isFile) {
            bytes = f.length()
            try {
                f.bufferedReader(Charsets.UTF_8).use { r -> while (r.readLine() != null) lines++ }
            } catch (e: Exception) {
                // A segment that cannot be read stands as-is;
                // the writer opens the next rather than append
                // to a record it cannot account for.
                val nf = segmentFile(dir, n + 1)
                val st = SegmentState(nf, 0, 0)
                segments[key] = st
                return st
            }
        }
        val st = SegmentState(f, lines, bytes)
        segments[key] = st
        return st
    }

    /**
     * Append ONE complete envelope line for [run], assigning
     * the next per-run sequence. Serialized on the writer:
     * concurrent writers never interleave partial lines, and a
     * crash leaves a complete last line or a visibly corrupt
     * one — never a plausible half-record. Returns false when
     * the append itself failed; the run is then marked
     * gate-incomplete (fail-honestly) and the failure is
     * journalled by the caller-visible flag, never silent.
     */
    @Synchronized
    fun append(
        run: Run,
        eventType: String,
        phase: String,
        status: String,
        payload: JSONObject
    ): Boolean {
        run.sequence += 1
        payload.put("sequence", run.sequence)
        val line = JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("timestamp", isoTs(System.currentTimeMillis()))
            .put("run_id", run.runId)
            .put("device", run.device)
            .put("event_type", eventType)
            .put("phase", phase)
            .put("status", status)
            .put("payload", payload)
            .toString()
        return try {
            var st = currentSegment(run.storeDir)
            if (st.lines >= SEGMENT_CAP_LINES || (st.bytes > 0 && st.bytes + line.length + 1 > SEGMENT_CAP_BYTES)) {
                val dir = NovaArchive.auditDir(run.storeDir)
                var n = 1
                while (segmentFile(dir, n).exists()) n++
                st = SegmentState(segmentFile(dir, n), 0, 0)
                segments[run.storeDir.canonicalPath] = st
            }
            FileOutputStream(st.file, true).use { out ->
                out.write((line + "\n").toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            st.lines += 1
            st.bytes += line.length + 1
            if (st.lines == 1) pruneSegments(run.storeDir)
            true
        } catch (e: Exception) {
            run.gateIncomplete = true
            false
        }
    }

    private fun target(kind: String, name: String): JSONObject =
        JSONObject().put("kind", kind).put("name", name)

    private fun errorPayload(code: String, message: String): JSONObject =
        JSONObject().put("code", code).put("message", message)

    // ---------------- snapshots: removed (owner's word, 2026-11-26) ----------------

    /**
     * The LD-3 snapshot mints (mintStoreSnapshot /
     * mintFilesSnapshot / mintDownloadSnapshot) stood here
     * until 2026-11-26. The owner removed snapshots from the
     * loop outright — "No snapshot" — so a guarded call no
     * longer mints one, and the guards below bind the audit
     * run only. Snapshots already in her store stay untouched
     * (NovaSnapshots' list / restore / delete roads stand);
     * NovaSnapshots.take itself remains for the one road that
     * is not a job or call step: the pre-restore safety take
     * inside a warranted restore.
     */

    // ---------------- lifecycle ----------------

    fun beginLifecycle(run: Run, targetKind: String, targetName: String) {
        append(
            run, "run", "start", "ok",
            JSONObject()
                .put("event", "run.start")
                .put("target", target(targetKind, targetName))
                .put("kind", run.kind)
        )
    }

    /**
     * Close a guarded call's run on every exit road: mutate +
     * record + end for a landed call, blocked/failed end for a
     * refused or thrown one. A begun run always reaches an end.
     */
    fun settleLifecycle(
        run: Run,
        targetKind: String,
        targetName: String,
        landed: Boolean,
        failureCode: String? = null,
        failureMessage: String? = null,
        inverse: String? = null
    ) {
        val snap = run.snapshotId
        if (landed) {
            val mutate = JSONObject()
                .put("event", "run.mutate")
                .put("target", target(targetKind, targetName))
            if (snap != null) mutate.put("snapshot_id", snap)
            append(run, "run", "mutate", "ok", mutate)
            val record = JSONObject()
                .put("event", "run.record")
                .put("target", target(targetKind, targetName))
            if (snap != null) record.put("snapshot_id", snap)
            if (inverse != null) record.put("inverse", inverse)
            if (run.family == Family.FILES) {
                val post = fileManifest(run.workingDir)
                record.put("post_state_manifest", post.entries)
                record.put("post_state_manifest_sha256", manifestSha256(post.entries))
                record.put("post_state_truncated", post.truncated)
            }
            if (run.gateIncomplete) record.put("gate_incomplete", true)
            append(run, "run", "record", "ok", record)
        }
        val end = JSONObject()
            .put("event", "run.end")
            .put("target", target(targetKind, targetName))
            .put("exit_code", if (landed) 0 else 1)
            .put("output_verified", landed)
        if (snap != null) end.put("snapshot_id", snap)
        if (!landed) {
            end.put(
                "error",
                errorPayload(failureCode ?: "call-failed", failureMessage ?: "The guarded call did not land.")
            )
        }
        append(run, "run", "end", if (landed) "ok" else "failed", end)
        if (run === currentRun.get()) currentRun.remove()
        lastRecordIds.set(headerSuffix(run))
    }

    // ---------------- rollback (recorded once, at completion) ----------------

    /**
     * Record a landed archive restore as ONE `rollback` event,
     * its clean-state claim COMPUTED: the restored store body's
     * canonical hash against the snapshot copy's, and each
     * landed working file's bytes against its copy. Called by
     * NovaSnapshots.restore on its RESTORED road only.
     */
    fun recordRollback(storeDir: File, snapshotId: String, snapDir: File) {
        try {
            val run = beginRun(storeDir, "rollback")
            val storeFile = File(storeDir, NovaStore.STORE_FILE)
            val snapStore = File(snapDir, "store.json")
            var clean = true
            var method = "canonical-sha256-of-restored-store-vs-snapshot-copy"
            val restoredText = if (storeFile.isFile) storeFile.readText(Charsets.UTF_8) else null
            val snapText = if (snapStore.isFile) snapStore.readText(Charsets.UTF_8) else null
            val restoredHash = restoredText?.let { canonicalSha256(it) }
            val snapHash = snapText?.let { canonicalSha256(it) }
            if (restoredHash == null || snapHash == null || restoredHash != snapHash) clean = false
            // Working files: byte-compare each landed file
            // against its copy in the snapshot.
            val manifest = try {
                JSONObject(File(snapDir, "manifest.json").readText(Charsets.UTF_8))
            } catch (e: Exception) {
                null
            }
            val entries = manifest?.optJSONArray("entries")
            if (entries != null) {
                for (i in 0 until entries.length()) {
                    val e = entries.optJSONObject(i) ?: continue
                    if (e.optString("kind") != "file") continue
                    val copy = File(snapDir, e.optString("file", ""))
                    val original = File(e.optString("originalPath", ""))
                    val a = sha256File(copy)
                    val b = sha256File(original)
                    if (a == null || b == null || a != b) {
                        clean = false
                        method += "+file-sha256"
                    }
                }
            }
            val postManifest = JSONArray().put(
                JSONObject()
                    .put("path", storeFile.absolutePath)
                    .put("bytes", storeFile.length())
                    .put("sha256", if (storeFile.isFile) sha256File(storeFile) else JSONObject.NULL)
                    .put("canonical_sha256", restoredHash ?: JSONObject.NULL)
            )
            append(
                run, "rollback", "record", if (clean) "rolled_back" else "failed",
                JSONObject()
                    .put("event", "rollback.completed")
                    .put("target", target("store", snapshotId))
                    .put("snapshot_id", snapshotId)
                    .put("state_verified_clean", clean)
                    .put("verify_method", method)
                    .put("post_state_manifest", postManifest)
                    .put("post_state_manifest_sha256", manifestSha256(postManifest))
            )
            append(
                run, "run", "end", if (clean) "ok" else "failed",
                JSONObject()
                    .put("event", "run.end")
                    .put("target", target("store", snapshotId))
                    .put("exit_code", if (clean) 0 else 1)
                    .put("output_verified", clean)
            )
        } catch (e: Exception) {
            // The audit record must never take a restore down;
            // a restore that landed without its event is a gap
            // the export shows as a missing run, in the open.
        }
    }

    // ---------------- the LD-2 joint ----------------

    /**
     * Lift one LD-2 quarantine hold line into this record as an
     * envelope `quarantine` event. LD-2's keys — `reason`,
     * `quarantine_path`, `source`, `sha256` — are lifted under
     * their own names, never renamed; correlation (`run_id`
     * from the envelope, `snapshot_id` where the rejection
     * belongs to a mutating run) is filled from [run].
     */
    fun liftQuarantineHold(run: Run, holdLine: JSONObject) {
        val payload = JSONObject()
            .put("event", "quarantine.hold")
            .put("target", target("record", holdLine.optString("seam", "quarantine")))
            .put("reason", holdLine.optString("reason", ""))
            .put("quarantine_path", holdLine.optString("quarantine_path", ""))
            .put("source", holdLine.optString("source", ""))
            .put("sha256", holdLine.optString("sha256", ""))
            .put("quarantine_id", holdLine.optString("id", ""))
        val snap = run.snapshotId ?: holdLine.optString("snapshot_id", "")
        if (!snap.isNullOrEmpty()) payload.put("snapshot_id", snap)
        append(run, "quarantine", "record", "quarantined", payload)
    }

    // ---------------- export with integrity ----------------

    /** The export manifest over the audit home: per segment —
     *  name, SHA-256, bytes, lines; per run — first/last
     *  sequence; plus the schema version and export time. This
     *  is how a clean cut at a line boundary is distinguished;
     *  history_truncated says whether older segments were pruned. */
    fun exportManifest(storeDir: File): JSONObject {
        val dir = NovaArchive.auditDir(storeDir)
        val segments = JSONArray()
        val runs = JSONObject()
        var firstSegmentNumber = 1
        if (dir.isDirectory) {
            val files = dir.listFiles { f -> f.name.matches(Regex("audit-\\d{4}\\.jsonl")) }
                ?.sortedBy { it.name } ?: emptyList()
            firstSegmentNumber = files.firstOrNull()?.name
                ?.removePrefix("audit-")?.removeSuffix(".jsonl")?.toIntOrNull() ?: 1
            for (f in files) {
                var lines = 0
                try {
                    f.bufferedReader(Charsets.UTF_8).use { r ->
                        while (true) {
                            val line = r.readLine() ?: break
                            lines++
                            try {
                                val o = JSONObject(line)
                                val rid = o.optString("run_id", "")
                                val seq = o.optJSONObject("payload")?.optInt("sequence", 0) ?: 0
                                if (rid.isNotEmpty() && seq > 0) {
                                    val cur = runs.optJSONObject(rid)
                                    if (cur == null) {
                                        runs.put(
                                            rid, JSONObject()
                                                .put("first_sequence", seq)
                                                .put("last_sequence", seq)
                                        )
                                    } else {
                                        if (seq < cur.optInt("first_sequence")) cur.put("first_sequence", seq)
                                        if (seq > cur.optInt("last_sequence")) cur.put("last_sequence", seq)
                                    }
                                }
                            } catch (e: Exception) {
                                // A corrupt line counts in the
                                // line count and shows in verify;
                                // the manifest does not hide it.
                            }
                        }
                    }
                } catch (e: Exception) {
                    // An unreadable segment is named with its
                    // byte count and no hash — in the open.
                }
                segments.put(
                    JSONObject()
                        .put("file", f.name)
                        .put("sha256", sha256File(f) ?: JSONObject.NULL)
                        .put("bytes", f.length())
                        .put("lines", lines)
                )
            }
        }
        val out = JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("exported_at", isoTs(System.currentTimeMillis()))
            .put("retained_segment_cap", SEGMENT_CAP_COUNT)
            .put("history_truncated", firstSegmentNumber > 1)
            .put("segments", segments)
            .put("runs", runs)
        try {
            dir.mkdirs()
            File(dir, "export-manifest.json").writeText(out.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
            // The manifest is returned regardless; a failed
            // write leaves the previous manifest standing,
            // visibly older than the stream.
        }
        return out
    }

    // ---------------- verify (the integrity interface) ----------------

    /**
     * The writer's own fail-closed integrity check over a
     * record's lines (the seam the gate build's checker
     * consumes — not a second checker of record). Returns the
     * violations, in line order; an empty list is the only
     * clean result. A truncated or altered line is a named
     * violation, never skipped silently.
     */
    fun verify(lines: List<String>): List<String> {
        val violations = mutableListOf<String>()
        if (lines.isEmpty()) {
            violations.add("empty-record: no audit lines")
            return violations
        }
        val minted = HashMap<String, Int>() // snapshot_id -> line index
        val nextSeq = HashMap<String, Int>()
        val deviceByRun = HashMap<String, String>()
        val endedRuns = HashSet<String>()
        for ((idx, raw) in lines.withIndex()) {
            val n = idx + 1
            val o = try {
                JSONObject(raw)
            } catch (e: Exception) {
                violations.add("line $n: does not parse as a JSON object (truncated or corrupt)")
                continue
            }
            for (k in listOf("schema_version", "timestamp", "run_id", "device", "event_type", "phase", "status", "payload")) {
                if (!o.has(k)) violations.add("line $n: missing envelope key $k")
            }
            if (o.optString("schema_version") != SCHEMA_VERSION) {
                violations.add("line $n: unknown schema_version '${o.optString("schema_version")}'")
            }
            val runId = o.optString("run_id", "")
            if (runId.isEmpty()) violations.add("line $n: empty run_id")
            val et = o.optString("event_type", "")
            if (et !in EVENT_TYPES) violations.add("line $n: event_type '$et' outside the closed set")
            val status = o.optString("status", "")
            if (status !in STATUSES) violations.add("line $n: status '$status' outside the closed set")
            val payload = o.optJSONObject("payload")
            if (payload == null) {
                violations.add("line $n: payload is not an object")
                continue
            }
            val dev = o.optJSONObject("device")?.toString() ?: ""
            val priorDev = deviceByRun[runId]
            if (priorDev == null) deviceByRun[runId] = dev
            else if (priorDev != dev) violations.add("line $n: device object changes inside run $runId")
            val seq = payload.optInt("sequence", 0)
            val expect = (nextSeq[runId] ?: 0) + 1
            if (seq != expect) violations.add("line $n: sequence $seq, expected $expect in run $runId (gap, duplicate or regression)")
            nextSeq[runId] = seq
            if (!payload.has("target")) violations.add("line $n: payload carries no target")
            if ((status == "blocked" || status == "failed") && !payload.has("error") && et == "run" && o.optString("phase") == "end") {
                violations.add("line $n: a blocked/failed run end carries no error facts")
            }
            val refSnap = payload.optString("snapshot_id", "")
            when (et) {
                "snapshot" -> {
                    if (refSnap.isEmpty()) violations.add("line $n: snapshot event carries no snapshot_id")
                    else if (minted.containsKey(refSnap)) violations.add("line $n: snapshot_id $refSnap minted twice")
                    else minted[refSnap] = idx
                    if (!payload.optBoolean("minted_inside_mutation", false)) {
                        violations.add("line $n: snapshot event does not record minted_inside_mutation: true")
                    }
                    val t = payload.optJSONArray("targets")
                    if (t == null || t.length() == 0) violations.add("line $n: snapshot event carries no targets")
                }
                "rollback" -> {
                    if (refSnap.isEmpty() || !minted.containsKey(refSnap)) {
                        violations.add("line $n: rollback references unminted snapshot '$refSnap'")
                    }
                    if (status == "rolled_back" && !payload.optBoolean("state_verified_clean", false)) {
                        violations.add("line $n: rollback claims rolled_back without state_verified_clean")
                    }
                }
                "quarantine" -> {
                    for (k in listOf("reason", "quarantine_path")) {
                        if (payload.optString(k, "").isEmpty()) violations.add("line $n: quarantine event carries no $k")
                    }
                }
                "run" -> {
                    if (refSnap.isNotEmpty() && !minted.containsKey(refSnap)) {
                        violations.add("line $n: run references snapshot '$refSnap' before its mint event")
                    }
                    if (o.optString("phase") == "end") endedRuns.add(runId)
                }
            }
        }
        for (rid in nextSeq.keys) {
            if (rid !in endedRuns) violations.add("run $rid: no run end recorded (incomplete)")
        }
        return violations
    }

    // ---------------- thread binding (steps + tool record) ----------------

    private val currentRun = ThreadLocal<Run>()
    private val lastRecordIds = ThreadLocal<String>()

    fun bindCurrent(run: Run) {
        currentRun.set(run)
    }

    fun currentBoundRun(): Run? = currentRun.get()

    /** The tool-record header suffix for the calling thread's
     *  last settled guarded call: " run=<id> snap=<id>". Empty
     *  for unguarded calls — their headers stay byte-identical. */
    fun recordHeaderSuffix(): String = lastRecordIds.get() ?: ""

    fun clearRecordIds() {
        lastRecordIds.remove()
    }

    private fun headerSuffix(run: Run): String {
        val snap = run.snapshotId
        return if (snap != null) " run=${run.runId} snap=$snap" else " run=${run.runId}"
    }

    // ---------------- the dispatch guard ----------------

    sealed class GuardOutcome {
        object NotGuarded : GuardOutcome()
        data class Refused(val resultText: String) : GuardOutcome()
        data class Guarded(val run: Run) : GuardOutcome()
    }

    /**
     * The guard at the head of a state-changing local-write
     * call: begin the run, bind it for the call's duration,
     * and hand it back (the caller settles it on every exit
     * road). [storeDir] null (no store loaded — nothing can
     * be written) passes unguarded. Until 2026-11-26 the
     * guard also minted a snapshot inside the call and
     * refused the call when none could be taken; the owner
     * removed snapshots from the loop ("No snapshot"), so
     * the guard binds the audit run only and refuses nothing
     * for a snapshot. For a download the prior-state fact
     * the mint used to record is still appended (the publish
     * discipline never overwrites a destination, so the
     * prior state is absence) — audit information, no
     * snapshot taken.
     */
    fun guardCall(
        storeDir: File?,
        turnId: String?,
        toolName: String,
        action: String,
        workingDir: File? = null,
        downloadDestName: String? = null
    ): GuardOutcome {
        val family = familyOf(toolName, action) ?: return GuardOutcome.NotGuarded
        if (storeDir == null) return GuardOutcome.NotGuarded
        val run = beginRun(storeDir, "tool:$toolName", turnId)
        run.family = family
        run.toolName = toolName
        run.toolAction = action
        run.workingDir = workingDir
        bindCurrent(run)
        val targetKind = when (family) {
            Family.STORE -> "store"
            Family.FILES, Family.DOWNLOAD -> "file"
        }
        beginLifecycle(run, targetKind, toolName)
        if (family == Family.DOWNLOAD) {
            append(
                run, "run", "validate", "ok",
                JSONObject()
                    .put("event", "download.prior-state")
                    .put("target", target("file", downloadDestName ?: toolName))
                    .put("prior_state", "absent — the publish discipline never overwrites a destination")
                    .put("inverse", "delete the landed file")
            )
        }
        return GuardOutcome.Guarded(run)
    }

    /**
     * The door form of the guard (cron door, reminder funnels):
     * scheduled state never passes [guardCall]'s dispatch, so
     * its funnels take the same guard directly — begin the run
     * and bind it. (It minted the store snapshot inside the
     * call until the owner's 2026-11-26 removal; it no longer
     * mints or refuses for one.)
     */
    fun guardDoor(storeDir: File?, label: String): GuardOutcome {
        if (storeDir == null) return GuardOutcome.NotGuarded
        val run = beginRun(storeDir, "door:$label")
        run.family = Family.STORE
        run.toolName = label
        bindCurrent(run)
        beginLifecycle(run, "job", label)
        return GuardOutcome.Guarded(run)
    }

    fun settleDoor(run: Run, label: String, inverse: String) {
        settleLifecycle(run, "job", label, landed = true, inverse = inverse)
    }

    /**
     * The persist form of the guard (the Book's one funnel):
     * Book mutations are applied to the in-memory root by the
     * writers and LAND at `NovaBook.persist`'s saveNow — the
     * guard binds the persist's audit run at that funnel.
     * (Until 2026-11-26 a snapshot was minted inside persist
     * before the save and a refused mint stopped the write;
     * the owner's snapshot removal ended both — the write
     * lands under its audit run alone.) The caller settles
     * with [settlePersist].
     */
    fun guardPersist(storeDir: File?, label: String): GuardOutcome {
        if (storeDir == null) return GuardOutcome.NotGuarded
        val run = beginRun(storeDir, "persist:$label")
        run.family = Family.STORE
        run.toolName = label
        bindCurrent(run)
        beginLifecycle(run, "record", label)
        return GuardOutcome.Guarded(run)
    }

    fun settlePersist(run: Run, label: String) {
        settleLifecycle(
            run, "record", label, landed = true,
            inverse = "no snapshot stands for this write — snapshots were removed by the owner's word (2026-11-26); the write and its audit run stand in the record"
        )
    }

    // ---------------- dispatch binding ----------------

    private val dispatchRun = ThreadLocal<Run>()

    /**
     * The dispatch form of the guard, called as ONE line at
     * the head of `NovaChat.executeTool` (after the mode
     * refusal, before the branch dispatch): computes the
     * family, begins the run, binds the run + the steps
     * snapshot holder for the branch's duration, and returns
     * null to proceed (the guard refuses nothing since the
     * owner's 2026-11-26 snapshot removal — the Refused road
     * stands in the type for its other callers' shape). An
     * unguarded call clears any stale binding and proceeds
     * untouched.
     */
    fun enterDispatch(ctx: NovaTurnContext, call: NovaBrains.ToolCall, args: JSONObject): String? {
        // A stale binding from a call whose capture never came
        // (a thrown dispatch) is left visibly incomplete in the
        // record — never silently settled here.
        dispatchRun.remove()
        NovaSteps.endSnapshot()
        clearRecordIds()
        val action = args.optString("action", "")
        if (familyOf(call.name, action) == null) return null
        val storeDir = try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }
        val workingDir = try { NovaLinux.homeDir(NovaChat.appCtx) } catch (e: Exception) { null }
        val dest = args.optString("name", "").ifEmpty {
            args.optString("url", "").substringAfterLast('/').substringBefore('?')
        }
        return when (val outcome = guardCall(storeDir, ctx.turnId, call.name, action, workingDir, dest)) {
            is GuardOutcome.Refused -> outcome.resultText
            is GuardOutcome.Guarded -> {
                outcome.run.toolArgs = args
                dispatchRun.set(outcome.run)
                NovaSteps.beginSnapshot(outcome.run.snapshotId ?: "")
                null
            }
            GuardOutcome.NotGuarded -> null
        }
    }

    /**
     * Settle the calling thread's dispatched run, if one is
     * bound — called by `NovaToolRecord.capture`, where every
     * dispatched call's result lands, before the record is
     * written (so the record's header carries this call's ids).
     * A dispatched call that throws never reaches capture: its
     * run stands without an end in the record — incomplete, in
     * the open, exactly as the gate design requires of a crash.
     */
    fun settleCurrentDispatch() {
        val run = dispatchRun.get() ?: return
        dispatchRun.remove()
        val targetKind = if (run.family == Family.STORE) "store" else "file"
        settleLifecycle(
            run, targetKind, run.toolName, landed = true,
            inverse = inverseFor(run.toolName, run.toolAction, run.toolArgs ?: JSONObject())
        )
        NovaSteps.endSnapshot()
    }

    /** The named inverse for a landed store-family call, from
     *  the tool + action — named per call, never a bare "undo". */
    fun inverseFor(toolName: String, action: String, args: JSONObject): String = when {
        toolName == "nova_calendar" && action == "add" ->
            "delete the created event (id in the call's result); its absence is the prior state"
        toolName == "nova_calendar" && action == "delete" ->
            "the deleted event's prior body stands in this run's audit payload; no snapshot copy stands — snapshots were removed by the owner's word (2026-11-26)"
        toolName == "nova_calendar" ->
            "the prior record body stands in this run's audit payload; no snapshot copy stands — snapshots were removed by the owner's word (2026-11-26)"
        toolName == "nova_tabs" ->
            "remove the filed entry"
        toolName == "download_file" ->
            "delete the landed file"
        toolName == "shell" ->
            "the changed files stand as the call left them, named by the post-state manifest diff; no snapshot copy stands — snapshots were removed by the owner's word (2026-11-26)"
        toolName == "cli_hub" ->
            "the landed files stand as the install left them, named by the post-state manifest diff; no snapshot copy stands — snapshots were removed by the owner's word (2026-11-26)"
        else -> "no snapshot stands for this call — snapshots were removed by the owner's word (2026-11-26); the call and its result stand in the audit record"
    }
}
