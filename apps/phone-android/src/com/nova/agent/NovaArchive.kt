package com.nova.agent

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * NovaArchive — vc97 Item 3 (owner order 2026-11-19 12:07 EST):
 * ONE lifecycle for the in-app archive home that the error
 * journal (Item 1+5, Lane W1) and the snapshot store (Item 2,
 * Lane W2) share:
 *
 *     <storeDir>/archive/
 *         journal/        W1's home (raw.log, raw-archive-<ts>.log,
 *                         summary.json)
 *         snapshots/      W2's home (<id>/ dirs + index.json)
 *         exports.json    the export index written HERE
 *
 * Caps of record (DESIGN-VC97, Item 3): snapshots max 24 entries
 * AND 64 MB total; journal raw segment 256 KB with at most 2
 * rolled archives (so the raw store's byte cap is 3 x 256 KB)
 * and 20 summary keys (W1's cap — this file only MEASURES
 * the journal against them; W1 rolls and evicts). Near-cap is
 * 80% of either leg (count or bytes), per store.
 *
 * Rules of the house:
 *  - Pruning is oldest-first, journalled per snapshot via
 *    NovaJournal ("archive" / "prune"), and the newest snapshot
 *    is NEVER pruned by the cap pass — a store over its byte cap
 *    on the newest alone stays over, said plainly, not silently
 *    fixed by deleting the only copy.
 *  - Near-cap trips ONCE per store: the first [nearCap] call
 *    that finds a store at/over 80% writes the NovaJournal
 *    entry ("archive" / "near-cap") and drops a marker file;
 *    repeat calls while it stays near stay quiet. When usage
 *    falls back under the line the marker clears, so a later
 *    re-trip is said again.
 *  - Exports are never silent: success AND failure are
 *    journalled ("archive" / "export"), and success appends
 *    the exports.json index entry — where it went, what it
 *    holds ("so it can still find them", Item 4's EXPORT_INDEX
 *    stage reads that file).
 *
 * Everything here is dir-based on storeDir (the parent dir of
 * the loaded store file — NovaStore's convention), with NO
 * Android Context except inside [MediaStorePublisher], so the
 * host fixture (Vc97ArchiveFixture) drives every seam but that
 * one publisher directly. The publish seam mirrors
 * NovaChatExport.saveBytes / NovaAttach.publishViaMediaStore:
 * MediaStore IS_PENDING dance on API 29+, an honest refusal
 * below it without the storage permission.
 */
object NovaArchive {

    // ---------- caps of record ----------

    const val SNAPSHOT_CAP_COUNT = 24
    const val SNAPSHOT_CAP_BYTES = 64L * 1024 * 1024
    const val JOURNAL_CAP_COUNT = 20 // summary keys (W1)
    const val JOURNAL_RAW_SEGMENT_BYTES = 256L * 1024
    const val JOURNAL_RAW_ARCHIVES = 2
    const val JOURNAL_CAP_BYTES = JOURNAL_RAW_SEGMENT_BYTES * (1 + JOURNAL_RAW_ARCHIVES)
    const val NEAR_CAP_FRACTION = 0.80
    /** vc117: the repos intake's total cap — held repos are
     *  holdings, not a cache, so this cap is a report line
     *  (see [repoIntakeNearCap]), never an eviction trigger. */
    const val REPO_INTAKE_CAP_BYTES = 2L * 1024 * 1024 * 1024
    /** vc117: one held repo at/over this size is reported
     *  prominently, with its size named. */
    const val REPO_REPORT_BYTES = 250L * 1024 * 1024
    const val EXPORT_RELATIVE_PATH = "Download/Nova-Exports"

    // ---------- layout ----------

    fun archiveHome(storeDir: File): File = File(storeDir, "archive")
    fun journalDir(storeDir: File): File = File(archiveHome(storeDir), "journal")
    fun snapshotsDir(storeDir: File): File = File(archiveHome(storeDir), "snapshots")
    /** vc108 (Mechanism 3): the tool-record store's home inside
     *  the archive home — NovaToolRecord's layout seam, counted
     *  with the archive family (its cap/prune live in
     *  NovaToolRecord, in this file's idiom). */
    fun toolResultsDir(storeDir: File): File = File(archiveHome(storeDir), "tool-results")
    /** LD-2: the input-quarantine store — held payloads and
     *  their JSONL index (NovaQuarantine), beside the journal
     *  and the snapshots in the archive family. */
    fun quarantineDir(storeDir: File): File = File(archiveHome(storeDir), "quarantine")
    /** LD-3: the audit stream's home inside the archive home —
     *  NovaAudit's layout seam. The stream's caps are policy
     *  values on NovaAudit (segment bytes / lines); they are
     *  NOT the journal caps above and no data-side record can
     *  raise them. */
    fun auditDir(storeDir: File): File = File(archiveHome(storeDir), "audit")
    /** LD-4: the snapshot packets' home inside the archive
     *  home — NovaPackets' layout seam. One append-only JSONL
     *  file per packet, named from its packet id only. */
    fun packetsDir(storeDir: File): File = File(archiveHome(storeDir), "packets")
    fun snapshotIndexFile(storeDir: File): File = File(snapshotsDir(storeDir), "index.json")
    fun exportsFile(storeDir: File): File = File(archiveHome(storeDir), "exports.json")

    // ---------- gate build: the device-proof family ----------

    /** The device-proof family home (gate design section
     *  5.1): cases, the append-only promotion ledger, and
     *  its derived index live inside the archive home,
     *  beside journal/ and snapshots/ — v1 uses the current
     *  archive home (per loaded store), the shape the gate
     *  design names for v1. */
    fun deviceProofsDir(storeDir: File): File = File(archiveHome(storeDir), "device-proofs")
    fun deviceProofCasesDir(storeDir: File): File = File(deviceProofsDir(storeDir), "cases")
    fun deviceProofLedgerFile(storeDir: File): File = File(deviceProofsDir(storeDir), "ledger.jsonl")
    fun deviceProofIndexFile(storeDir: File): File = File(deviceProofsDir(storeDir), "index.json")

    /** One case's directory:
     *  cases/<versionCode>-<versionName>/<report-id>/. */
    fun deviceProofCaseDir(storeDir: File, versionCode: Int, versionName: String, reportId: String): File =
        File(File(deviceProofCasesDir(storeDir), "$versionCode-$versionName"), reportId)

    /** vc111 E9: the archive index lock — [appendExportIndex]'s
     *  read-append-rewrite of exports.json and [writeSnapshotIndex]'s
     *  write of the snapshot index serialise on this, so two index
     *  writers cannot interleave and lose an entry. Distinct from
     *  [pruneSnapshots]' @Synchronized (the object monitor, guarding
     *  the prune pass as a whole) — the two are not merged. */
    private val indexLock = Any()

    /** vc117: the repos index file — the intake bookkeeping
     *  of record. It lives HERE, in the archive home beside
     *  exports.json, NOT in the Linux tree: the archive home
     *  is where her indexes live, and the held trees in her
     *  Linux intake stay plain holdings. */
    fun reposFile(storeDir: File): File = File(archiveHome(storeDir), "repos.json")
    private fun nearCapMarkerFile(storeDir: File): File = File(archiveHome(storeDir), "near-cap.json")

    // ---------- small pure helpers ----------

    /** The house date+time stamp (yyyy-MM-dd HH:mm — the same
     *  rendering NovaSettingsRollback.stampLine uses). */
    fun stampLine(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))

    /** Human size line (the NovaSettingsRollback.sizeLine shape). */
    fun sizeLine(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    /** A filesystem-safe slug for export names. */
    fun slug(name: String): String {
        val s = name.trim().lowercase(Locale.US).map { c ->
            if (c.isLetterOrDigit()) c else '-'
        }.joinToString("").trim('-')
        return s.ifEmpty { "snapshot" }
    }

    /** True when [used] is at or over the near-cap line of [cap]. */
    fun atNearCap(used: Long, cap: Long): Boolean =
        cap > 0 && used.toDouble() >= cap.toDouble() * NEAR_CAP_FRACTION

    // ---------- reading the stores (contract layouts, defensive) ----------

    private fun readJsonFile(f: File): Any? {
        if (!f.exists()) return null
        val text = try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        if (text.isBlank()) return null
        return try {
            if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
        } catch (e: Exception) {
            null
        }
    }

    /** A JSON value that may be an array, an object wrapping an
     *  array under [wrapKey], or an object whose VALUES are the
     *  entries — flattened to entry objects. */
    private fun entriesOf(parsed: Any?, wrapKey: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        fun fromArray(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(it) }
            }
        }
        when (parsed) {
            is JSONArray -> fromArray(parsed)
            is JSONObject -> {
                val wrapped = parsed.optJSONArray(wrapKey)
                if (wrapped != null) {
                    fromArray(wrapped)
                } else {
                    val names = parsed.names()
                    if (names != null) {
                        for (i in 0 until names.length()) {
                            parsed.optJSONObject(names.optString(i))?.let { out.add(it) }
                        }
                    }
                }
            }
        }
        return out
    }

    /** The journal's collapsed summary entries (Item 5's
     *  summary.json: {key, where, sample, newest, count,
     *  firstSeen, lastSeen} per distinct failure). */
    fun summaryEntries(storeDir: File): List<JSONObject> =
        entriesOf(readJsonFile(File(journalDir(storeDir), "summary.json")), "entries")

    /** Total raw bytes under the journal dir (raw segment +
     *  rolled archives + summary.json — everything the journal
     *  store holds in-app). */
    fun journalBytes(storeDir: File): Long {
        val dir = journalDir(storeDir)
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f -> if (f.isFile) total += f.length() }
        return total
    }

    /**
     * The snapshot index entries (index.json: {id, ts, name,
     * reason, bytes}), sorted by ts. [newestFirst] picks the
     * order: the surface lists newest first; the prune pass
     * walks oldest first.
     */
    fun snapshotEntries(storeDir: File, newestFirst: Boolean = true): List<JSONObject> {
        val entries = entriesOf(readJsonFile(snapshotIndexFile(storeDir)), "entries")
            .filter { it.optString("id", "").isNotEmpty() }
        return if (newestFirst) {
            entries.sortedByDescending { it.optLong("ts", 0) }
        } else {
            entries.sortedBy { it.optLong("ts", 0) }
        }
    }

    /** One snapshot's manifest one-liner — the line the index,
     *  the surface and the export `holds` all speak: name,
     *  reason, when. */
    fun manifestLine(entry: JSONObject): String {
        val parts = mutableListOf<String>()
        entry.optString("name", "").trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        entry.optString("reason", "").trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        val ts = entry.optLong("ts", 0)
        if (ts > 0) parts.add(stampLine(ts))
        return parts.joinToString(" · ")
    }

    /** Bound for the snapshot-content follow-up read (vc108
     *  G4): the read_text 16 KB mould. */
    const val SNAPSHOT_READ_CAP: Int = 16_384

    /**
     * A bounded READ of one snapshot's content by [id] (vc108
     * G4 — the second step behind a stage-2 snapshot hit): the
     * manifest line, the manifest.json body when the snapshot
     * carries one, and the snapshot's file list with sizes —
     * capped at [SNAPSHOT_READ_CAP] chars with the cut named.
     * This READS; it never restores (restore stays the owner's
     * surface action). Null when no snapshot with [id] stands —
     * an unknown id reads as nothing, never as an error. An
     * [id] that is not a plain snapshot id (path separators,
     * "..") is refused as null: ids come from the index, never
     * from a path.
     */
    fun snapshotContent(storeDir: File, id: String): String? {
        if (id.isEmpty() || id.contains('/') || id.contains('\\') || id.contains("..")) return null
        val entry = snapshotEntries(storeDir).firstOrNull { it.optString("id", "") == id } ?: return null
        val dir = File(snapshotsDir(storeDir), id)
        if (!dir.isDirectory) return null
        val sb = StringBuilder()
        sb.append("Snapshot: ").append(manifestLine(entry))
        val manifest = File(dir, "manifest.json")
        if (manifest.isFile) {
            val body = try {
                manifest.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                ""
            }
            if (body.isNotEmpty()) sb.append("\nManifest:\n").append(body.trim())
        }
        val files = try {
            dir.walkTopDown().filter { it.isFile }
                .sortedBy { it.relativeTo(dir).path }.toList()
        } catch (e: Exception) {
            emptyList()
        }
        if (files.isNotEmpty()) {
            sb.append("\nFiles:")
            for (f in files) {
                sb.append("\n- ").append(f.relativeTo(dir).path.replace('\\', '/'))
                    .append(" (").append(f.length()).append(" bytes)")
            }
        }
        val out = sb.toString()
        if (out.length <= SNAPSHOT_READ_CAP) return out
        return out.take(SNAPSHOT_READ_CAP) +
            "\n… (snapshot read capped at $SNAPSHOT_READ_CAP chars — the snapshot on file holds the rest.)"
    }

    /** The export index entries (exports.json), oldest first
     *  as appended. */
    fun exports(storeDir: File): List<JSONObject> =
        entriesOf(readJsonFile(exportsFile(storeDir)), "exports")

    // ---------- repos index (vc117) ----------

    /** The repos index entries (repos.json), oldest first as
     *  appended. Tolerant read, in [exports]' idiom: a missing
     *  or unparseable file reads as no repos held. Entry
     *  shape: {identity, name, host, url, slug, bytes,
     *  clonedTs, headSha, verdict, verdictLine, verdictTs,
     *  lastSentAt, holds} — written by [writeRepoEntry], the
     *  verdict fields by [updateRepoVerdict]. */
    fun repoEntries(storeDir: File): List<JSONObject> =
        entriesOf(readJsonFile(reposFile(storeDir)), "repos")

    /** One held repo's entry by its normalised [identity]
     *  (the entry's "identity" field), matched
     *  case-insensitively. Null when she holds no repo under
     *  that identity. */
    fun repoEntry(storeDir: File, identity: String): JSONObject? =
        repoEntries(storeDir).firstOrNull {
            it.optString("identity", "").equals(identity, ignoreCase = true)
        }

    /** The repos index write, shared by every repos writer
     *  below: temp + rename exactly like [appendExportIndex],
     *  so a torn write never takes the whole index. */
    private fun writeRepoEntries(storeDir: File, entries: List<JSONObject>) {
        val arr = JSONArray()
        for (e in entries) arr.put(e)
        val f = reposFile(storeDir)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "repos.json.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(arr.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** The index of the entry named by [identity]
     *  (case-insensitive), or -1 when absent. */
    private fun repoEntryIndex(entries: List<JSONObject>, identity: String): Int =
        entries.indexOfFirst {
            it.optString("identity", "").equals(identity, ignoreCase = true)
        }

    /**
     * Write one repos entry: an entry already standing under
     * the same "identity" (case-insensitive) is replaced in
     * place; a new identity appends. Only ever called for a
     * repo she actually holds — a failed clone writes no
     * entry (the export family's rule: on failure nothing is
     * indexed).
     */
    @Synchronized
    fun writeRepoEntry(storeDir: File, entry: JSONObject) {
        val entries = repoEntries(storeDir).toMutableList()
        val at = repoEntryIndex(entries, entry.optString("identity", ""))
        if (at >= 0) entries[at] = entry else entries.add(entry)
        writeRepoEntries(storeDir, entries)
    }

    /**
     * Set the review verdict on the ONE entry named by
     * [identity] (verdict / verdictLine / verdictTs), in
     * place — the rest of the entry, and every other entry,
     * is untouched. False when she holds no repo under
     * [identity]: an absent repo is never invented by a
     * verdict.
     */
    @Synchronized
    fun updateRepoVerdict(
        storeDir: File,
        identity: String,
        verdict: String,
        verdictLine: String,
        verdictTs: Long
    ): Boolean {
        val entries = repoEntries(storeDir).toMutableList()
        val at = repoEntryIndex(entries, identity)
        if (at < 0) return false
        entries[at]
            .put("verdict", verdict)
            .put("verdictLine", verdictLine)
            .put("verdictTs", verdictTs)
        writeRepoEntries(storeDir, entries)
        return true
    }

    /** Stamp [ts] as the one entry's lastSentAt (when that
     *  repo's review was last sent on) — nothing else on the
     *  entry moves. An absent identity writes nothing. */
    @Synchronized
    fun touchRepoLastSent(storeDir: File, identity: String, ts: Long) {
        val entries = repoEntries(storeDir).toMutableList()
        val at = repoEntryIndex(entries, identity)
        if (at < 0) return
        entries[at].put("lastSentAt", ts)
        writeRepoEntries(storeDir, entries)
    }

    /** Total bytes of every held repo — the sum of the
     *  entries' "bytes" (measured when each clone landed).
     *  Pure read. */
    fun repoIntakeBytes(storeDir: File): Long =
        repoEntries(storeDir).sumOf { it.optLong("bytes", 0) }

    /** True when the repos intake stands at/over its
     *  near-cap line — [REPO_INTAKE_CAP_BYTES] read through
     *  the family's [NEAR_CAP_FRACTION], the [atNearCap]
     *  shape every store here uses. A report flag only:
     *  held repos are never pruned by it. */
    fun repoIntakeNearCap(storeDir: File): Boolean =
        atNearCap(repoIntakeBytes(storeDir), REPO_INTAKE_CAP_BYTES)

    // ---------- usage + near-cap (Item 3) ----------

    data class StoreUsage(
        val count: Int,
        val bytes: Long,
        val capCount: Int,
        val capBytes: Long,
        val nearCap: Boolean
    )

    data class Usage(
        val journal: StoreUsage,
        val snapshots: StoreUsage
    ) {
        val nearCap: Boolean get() = journal.nearCap || snapshots.nearCap
    }

    /** Per-store usage against the caps of record. Pure reads —
     *  no journalling here; the trip is [nearCap]'s job. */
    fun usage(storeDir: File): Usage {
        val jCount = summaryEntries(storeDir).size
        val jBytes = journalBytes(storeDir)
        val journal = StoreUsage(
            count = jCount,
            bytes = jBytes,
            capCount = JOURNAL_CAP_COUNT,
            capBytes = JOURNAL_CAP_BYTES,
            nearCap = atNearCap(jCount.toLong(), JOURNAL_CAP_COUNT.toLong()) ||
                atNearCap(jBytes, JOURNAL_CAP_BYTES)
        )
        val snapEntries = snapshotEntries(storeDir)
        val sCount = snapEntries.size
        val sBytes = snapEntries.sumOf { it.optLong("bytes", 0) }
        val snapshots = StoreUsage(
            count = sCount,
            bytes = sBytes,
            capCount = SNAPSHOT_CAP_COUNT,
            capBytes = SNAPSHOT_CAP_BYTES,
            nearCap = atNearCap(sCount.toLong(), SNAPSHOT_CAP_COUNT.toLong()) ||
                atNearCap(sBytes, SNAPSHOT_CAP_BYTES)
        )
        return Usage(journal, snapshots)
    }

    /**
     * Is either store at/over its near-cap line? The FIRST call
     * that finds a store newly near writes the trip-once
     * NovaJournal entry and the marker; later calls while it
     * stays near do not repeat it. A store that falls back
     * under the line has its marker cleared so a re-trip is
     * said again. She SAYS so — the Settings surface shows the
     * same flag as its banner.
     */
    @Synchronized
    fun nearCap(storeDir: File): Boolean {
        val u = usage(storeDir)
        val marker = readMarker(storeDir)
        var changed = false
        if (u.journal.nearCap && !marker.journal) {
            NovaJournal.write(
                "archive", "near-cap",
                "Error journal is close to full: ${u.journal.count} distinct failures " +
                    "(${u.journal.capCount} cap), ${sizeLine(u.journal.bytes)} of " +
                    "${sizeLine(u.journal.capBytes)}. Export it from Settings › Logs & snapshots to keep it."
            )
            marker.journal = true
            changed = true
        }
        if (!u.journal.nearCap && marker.journal) {
            marker.journal = false
            changed = true
        }
        if (u.snapshots.nearCap && !marker.snapshots) {
            NovaJournal.write(
                "archive", "near-cap",
                "Snapshots are close to full: ${u.snapshots.count} saved " +
                    "(${u.snapshots.capCount} cap), ${sizeLine(u.snapshots.bytes)} of " +
                    "${sizeLine(u.snapshots.capBytes)}. Export what you want to keep from " +
                    "Settings › Logs & snapshots — the oldest are pruned first when the cap is hit."
            )
            marker.snapshots = true
            changed = true
        }
        if (!u.snapshots.nearCap && marker.snapshots) {
            marker.snapshots = false
            changed = true
        }
        if (changed) writeMarker(storeDir, marker)
        return u.nearCap
    }

    private class NearCapMarker(var journal: Boolean = false, var snapshots: Boolean = false)

    private fun readMarker(storeDir: File): NearCapMarker {
        val parsed = readJsonFile(nearCapMarkerFile(storeDir)) as? JSONObject
            ?: return NearCapMarker()
        return NearCapMarker(
            journal = parsed.optBoolean("journal", false),
            snapshots = parsed.optBoolean("snapshots", false)
        )
    }

    private fun writeMarker(storeDir: File, marker: NearCapMarker) {
        try {
            val f = nearCapMarkerFile(storeDir)
            f.parentFile?.mkdirs()
            f.writeText(
                JSONObject()
                    .put("journal", marker.journal)
                    .put("snapshots", marker.snapshots)
                    .put("ts", System.currentTimeMillis())
                    .toString(),
                Charsets.UTF_8
            )
        } catch (e: Exception) {
            // The marker is bookkeeping; the flag itself is
            // recomputed from usage on every call.
        }
    }

    // ---------- prune (Item 3) ----------

    /**
     * Prune snapshots oldest-first until BOTH caps hold again
     * (count <= 24 AND bytes <= 64 MB). Every prune is
     * journalled ("archive" / "prune": what, when, why) — never
     * silent. The newest snapshot is never pruned: the pass
     * stops at one remaining entry even if it alone is over
     * the byte cap. Returns the pruned ids, oldest first.
     */
    @Synchronized
    fun pruneSnapshots(storeDir: File): List<String> {
        val pruned = mutableListOf<String>()
        var entries = snapshotEntries(storeDir, newestFirst = false).toMutableList()
        var bytes = entries.sumOf { it.optLong("bytes", 0) }
        while (entries.size > 1 &&
            (entries.size > SNAPSHOT_CAP_COUNT || bytes > SNAPSHOT_CAP_BYTES)
        ) {
            val victim = entries[0]
            val id = victim.optString("id", "")
            if (id.isEmpty() || id.contains('/') || id.contains('\\')) {
                // An entry we cannot safely resolve to a dir is
                // dropped from the walk, not deleted blind.
                entries.removeAt(0)
                bytes -= victim.optLong("bytes", 0)
                continue
            }
            val dir = File(snapshotsDir(storeDir), id)
            val deleted = if (dir.exists()) dir.deleteRecursively() else true
            if (!deleted && dir.exists()) {
                // Could not remove it: stop rather than spin or
                // claim a prune that did not happen.
                NovaJournal.write(
                    "archive", "prune",
                    "Could not prune snapshot '${victim.optString("name", id)}' ($id) — " +
                        "its folder would not delete; it is still in the store."
                )
                break
            }
            entries.removeAt(0)
            bytes -= victim.optLong("bytes", 0)
            writeSnapshotIndex(storeDir, entries)
            pruned.add(id)
            NovaJournal.write(
                "archive", "prune",
                "Pruned snapshot '${victim.optString("name", id)}' ($id, " +
                    "${sizeLine(victim.optLong("bytes", 0))}) — oldest first, over the cap " +
                    "($SNAPSHOT_CAP_COUNT snapshots / ${sizeLine(SNAPSHOT_CAP_BYTES)}); " +
                    "${entries.size} snapshot(s) remain."
            )
        }
        return pruned
    }

    private fun writeSnapshotIndex(storeDir: File, entriesOldestFirst: List<JSONObject>) {
        val arr = JSONArray()
        for (e in entriesOldestFirst) arr.put(e)
        val f = snapshotIndexFile(storeDir)
        f.parentFile?.mkdirs()
        synchronized(indexLock) {
            f.writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    // ---------- export door (Item 3) ----------

    /**
     * The publish seam: takes the finished bytes + display name
     * + MIME and puts the file where the owner can reach it,
     * returning a locator (MediaStore uri / file path). ONE
     * production implementation: [MediaStorePublisher]. The
     * host fixture drives a fake writing to a temp dir.
     */
    interface Publisher {
        fun publish(displayName: String, mime: String, bytes: ByteArray): String

        /** §OOM: publish a body that already stands as a
         *  FILE, streaming it — the default keeps the old
         *  bytes behaviour for small bodies and test
         *  doubles; the production publisher overrides it
         *  to stream, so an export-class body is never
         *  pulled whole into memory to be published. */
        fun publishFile(displayName: String, mime: String, file: File): String =
            publish(displayName, mime, file.readBytes())
    }

    /**
     * The production publisher: NovaChatExport.saveBytes'
     * MediaStore IS_PENDING dance, aimed at
     * RELATIVE_PATH "Download/Nova-Exports" on the
     * MediaStore.Files collection. Below API 29 it writes the
     * public Download/Nova-Exports folder directly and refuses
     * honestly, in NovaAttach's wording, without the storage
     * permission.
     */
    class MediaStorePublisher(private val ctx: Context) : Publisher {
        override fun publish(displayName: String, mime: String, bytes: ByteArray): String {
            if (Build.VERSION.SDK_INT >= 29) {
                val cr = ctx.contentResolver
                val cv = ContentValues()
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                cv.put(MediaStore.MediaColumns.MIME_TYPE, mime)
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, EXPORT_RELATIVE_PATH)
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
                val collection = MediaStore.Files.getContentUri("external")
                val uri = cr.insert(collection, cv)
                    ?: throw java.io.IOException("Android's media store refused the file")
                try {
                    val out = cr.openOutputStream(uri)
                        ?: throw java.io.IOException("no output stream for the media store entry")
                    out.use { o ->
                        o.write(bytes)
                        o.flush()
                    }
                    val done = ContentValues()
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    cr.update(uri, done, null, null)
                    return uri.toString()
                } catch (e: Exception) {
                    try {
                        cr.delete(uri, null, null)
                    } catch (ignored: Exception) {
                    }
                    throw java.io.IOException(e.message)
                }
            }
            @Suppress("DEPRECATION")
            if (ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                throw java.io.IOException(
                    "On this Android version, saving to Downloads needs the storage " +
                        "permission, which Nova does not have — nothing was published."
                )
            }
            @Suppress("DEPRECATION")
            val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: throw java.io.IOException("This device has no Downloads folder.")
            val dir = File(base, "Nova-Exports")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, displayName)
            FileOutputStream(file).use { o ->
                o.write(bytes)
                o.flush()
            }
            return file.absolutePath
        }

        /** §OOM: the file-bodied publish — the body streams
         *  from disk to the media store (or the public
         *  folder) in chunks; it never stands whole in
         *  memory on this road. */
        override fun publishFile(displayName: String, mime: String, file: File): String {
            if (Build.VERSION.SDK_INT >= 29) {
                val cr = ctx.contentResolver
                val cv = ContentValues()
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                cv.put(MediaStore.MediaColumns.MIME_TYPE, mime)
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, EXPORT_RELATIVE_PATH)
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
                val collection = MediaStore.Files.getContentUri("external")
                val uri = cr.insert(collection, cv)
                    ?: throw java.io.IOException("Android's media store refused the file")
                try {
                    val out = cr.openOutputStream(uri)
                        ?: throw java.io.IOException("no output stream for the media store entry")
                    out.use { o ->
                        file.inputStream().use { input -> input.copyTo(o) }
                        o.flush()
                    }
                    val done = ContentValues()
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    cr.update(uri, done, null, null)
                    return uri.toString()
                } catch (e: Exception) {
                    try {
                        cr.delete(uri, null, null)
                    } catch (ignored: Exception) {
                    }
                    throw java.io.IOException(e.message)
                }
            }
            @Suppress("DEPRECATION")
            if (ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                throw java.io.IOException(
                    "On this Android version, saving to Downloads needs the storage " +
                        "permission, which Nova does not have — nothing was published."
                )
            }
            @Suppress("DEPRECATION")
            val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: throw java.io.IOException("This device has no Downloads folder.")
            val dir = File(base, "Nova-Exports")
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, displayName)
            FileOutputStream(dest).use { o ->
                file.inputStream().use { input -> input.copyTo(o) }
                o.flush()
            }
            return dest.absolutePath
        }
    }

    /**
     * vc98 (Lane W4 — closes vc97's chat export-before-
     * conversion PARTIAL): the production publisher FACTORY.
     * Call sites that need the MediaStore door without
     * constructing the publisher class themselves take the
     * publisher from here and pass it into
     * NovaChatSummaries.runPass, so a settled chat's full
     * transcript is published to Download/Nova-Exports (and
     * indexed in exports.json, kind "chat-transcript", by
     * the conversion seam) BEFORE its summary replaces it.
     * Memory build 52 (the owner's memory law, 2026-11-22):
     * the automatic startup pass that once called from here
     * is repealed — nothing invokes the pass automatically
     * and no production caller stands at this build; the
     * no-arg production form in NovaChatSummaries, which
     * builds its publisher here, is the door a save flow
     * calls when one is asked for.
     * It IS [MediaStorePublisher] — no second door, no
     * behaviour beyond the wiring.
     */
    fun productionPublisher(ctx: Context): Publisher = MediaStorePublisher(ctx)

    /** One export's outcome — success carries the index facts;
     *  failure carries the honest error and NO index entry. */
    data class ExportResult(
        val ok: Boolean,
        val displayName: String,
        val locator: String,
        val holds: String,
        val bytes: Long,
        val error: String
    )

    /** The journal export's `holds` one-liner: distinct count,
     *  total count, first..last seen stamps. Pure. */
    fun journalHolds(entries: List<JSONObject>): String {
        if (entries.isEmpty()) return "error journal: 0 distinct failures, 0 total"
        var total = 0L
        var first = Long.MAX_VALUE
        var last = Long.MIN_VALUE
        for (e in entries) {
            total += e.optLong("count", 0)
            val f = e.optLong("firstSeen", 0)
            val l = e.optLong("lastSeen", 0)
            if (f > 0 && f < first) first = f
            if (l > last) last = l
        }
        val span = if (first != Long.MAX_VALUE && last != Long.MIN_VALUE && last >= first) {
            ", ${stampLine(first)}..${stampLine(last)}"
        } else {
            ""
        }
        return "error journal: ${entries.size} distinct failures, $total total$span"
    }

    /** The journal export body: the collapsed summary entries
     *  plus every raw segment's text, one JSON file. Pure. */
    fun journalExportJson(storeDir: File): JSONObject {
        val root = JSONObject()
        root.put("kind", "nova-journal-export")
        root.put("exportedAt", System.currentTimeMillis())
        val arr = JSONArray()
        for (e in summaryEntries(storeDir)) arr.put(e)
        root.put("summary", arr)
        val raw = JSONObject()
        val dir = journalDir(storeDir)
        if (dir.exists()) {
            val files = dir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("raw") && it.name.endsWith(".log") }
                ?.sortedBy { it.name }
                ?: emptyList()
            for (f in files) {
                raw.put(f.name, try {
                    f.readText(Charsets.UTF_8)
                } catch (e: Exception) {
                    ""
                })
            }
        }
        root.put("raw", raw)
        return root
    }

    /**
     * Export the error journal (summary + raw segments) as
     * nova-journal-<ts>.json through [publish]. On success the
     * exports.json index entry is appended and the export is
     * journalled; on failure nothing is indexed and the failure
     * is journalled — never silent either way.
     */
    fun exportJournal(storeDir: File, publish: Publisher): ExportResult {
        val ts = System.currentTimeMillis()
        val name = "nova-journal-$ts.json"
        val entries = summaryEntries(storeDir)
        val holds = journalHolds(entries)
        val bytes = journalExportJson(storeDir).toString().toByteArray(Charsets.UTF_8)
        return try {
            val locator = publish.publish(name, "application/json", bytes)
            appendExportIndex(
                storeDir, ts, "journal", "error journal", name, holds, bytes.size.toLong()
            )
            NovaJournal.write(
                "archive", "export",
                "Exported the error journal to $EXPORT_RELATIVE_PATH/$name — $holds."
            )
            ExportResult(true, name, locator, holds, bytes.size.toLong(), "")
        } catch (e: Exception) {
            val msg = e.message ?: "unknown error"
            NovaJournal.write(
                "archive", "export",
                "Exporting the error journal to $EXPORT_RELATIVE_PATH/$name failed: $msg — nothing was published."
            )
            ExportResult(false, name, "", holds, 0L, msg)
        }
    }

    /** Zip one snapshot dir's contents (store.json,
     *  manifest.json, files/…) into archive bytes. Pure. */
    fun snapshotZipBytes(dir: File): ByteArray {
        val baos = ByteArrayOutputStream()
        snapshotZipToStream(dir, baos)
        return baos.toByteArray()
    }

    /** vc212 amendment §OOM: the same zip, written to any
     *  stream (a file on the export roads) — entries stream
     *  through, so a snapshot of any size never stands
     *  whole in memory. The pre-amendment export roads
     *  built the whole zip as bytes and handed the bytes
     *  to the publisher: two whole-body holds of a body
     *  that can reach the export class. */
    fun snapshotZipToStream(dir: File, out: java.io.OutputStream) {
        ZipOutputStream(out).use { zip ->
            val files = dir.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.relativeTo(dir).path }
                .toList()
            for (f in files) {
                zip.putNextEntry(ZipEntry(f.relativeTo(dir).path.replace('\\', '/')))
                f.inputStream().use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }


    /**
     * Export one device-proof case as
     * nova-device-proof-<report-id>-<ts>.zip through
     * [publish], indexed under kind "device-proof" (gate
     * design section 5.1: bulky evidence follows the
     * existing export discipline; the case stores the
     * evidence manifest and hashes, and the exported case
     * is a copy of its moment — later ledger entries do not
     * alter it). A missing case fails honestly: no publish,
     * no index entry, the failure journalled.
     */
    fun exportDeviceProofCase(
        storeDir: File,
        versionCode: Int,
        versionName: String,
        reportId: String,
        publish: Publisher
    ): ExportResult {
        val ts = System.currentTimeMillis()
        val dir = deviceProofCaseDir(storeDir, versionCode, versionName, reportId)
        if (reportId.isEmpty() || reportId.contains('/') || reportId.contains('\\') || !dir.isDirectory) {
            val msg = "No device-proof case '$reportId' is in the archive — nothing was exported."
            NovaJournal.write("archive", "export", "Device-proof export refused: $msg")
            return ExportResult(false, "", "", "", 0L, msg)
        }
        val name = "nova-device-proof-${slug(reportId)}-$ts.zip"
        val holds = "device-proof case $reportId (build $versionCode-$versionName): report, observations, evidence manifest"
        // §OOM: the zip is built to a temp FILE and published
        // by streaming — never whole in memory.
        val tmpZip = File(storeDir, ".export-tmp-$ts.zip")
        return try {
            tmpZip.outputStream().use { out -> snapshotZipToStream(dir, out) }
            val size = tmpZip.length()
            val locator = publish.publishFile(name, "application/zip", tmpZip)
            appendExportIndex(
                storeDir, ts, "device-proof", reportId, name, holds, size
            )
            NovaJournal.write(
                "archive", "export",
                "Exported device-proof case '$reportId' to $EXPORT_RELATIVE_PATH/$name — $holds."
            )
            ExportResult(true, name, locator, holds, size, "")
        } catch (e: Exception) {
            val msg = e.message ?: "unknown error"
            NovaJournal.write(
                "archive", "export",
                "Exporting device-proof case '$reportId' to $EXPORT_RELATIVE_PATH/$name failed: $msg — nothing was published."
            )
            ExportResult(false, name, "", holds, 0L, msg)
        } finally {
            try { tmpZip.delete() } catch (ignored: Exception) { }
        }
    }

    /**
     * Export one snapshot as nova-snapshot-<name>-<ts>.zip
     * through [publish], indexed with its manifest one-liner
     * as `holds`. A missing snapshot fails honestly: no publish,
     * no index entry, the failure journalled.
     */
    fun exportSnapshot(storeDir: File, id: String, publish: Publisher): ExportResult {
        val ts = System.currentTimeMillis()
        val entry = snapshotEntries(storeDir).firstOrNull { it.optString("id", "") == id }
        val dir = if (id.isEmpty() || id.contains('/') || id.contains('\\')) null
        else File(snapshotsDir(storeDir), id)
        if (entry == null || dir == null || !dir.exists()) {
            val msg = "No snapshot with id '$id' is in the store — nothing was exported."
            NovaJournal.write("archive", "export", "Snapshot export refused: $msg")
            return ExportResult(false, "", "", "", 0L, msg)
        }
        val snapName = entry.optString("name", "").ifEmpty { id }
        val name = "nova-snapshot-${slug(snapName)}-$ts.zip"
        val holds = manifestLine(entry)
        // §OOM: zip to a temp FILE, publish by streaming.
        val tmpZip = File(storeDir, ".export-tmp-$ts.zip")
        return try {
            tmpZip.outputStream().use { out -> snapshotZipToStream(dir, out) }
            val size = tmpZip.length()
            val locator = publish.publishFile(name, "application/zip", tmpZip)
            appendExportIndex(
                storeDir, ts, "snapshot", snapName, name, holds, size
            )
            NovaJournal.write(
                "archive", "export",
                "Exported snapshot '$snapName' to $EXPORT_RELATIVE_PATH/$name — $holds."
            )
            ExportResult(true, name, locator, holds, size, "")
        } catch (e: Exception) {
            val msg = e.message ?: "unknown error"
            NovaJournal.write(
                "archive", "export",
                "Exporting snapshot '$snapName' to $EXPORT_RELATIVE_PATH/$name failed: $msg — nothing was published."
            )
            ExportResult(false, name, "", holds, 0L, msg)
        } finally {
            try { tmpZip.delete() } catch (ignored: Exception) { }
        }
    }

    /** Remove the exports.json entries [match] accepts and
     *  return them (memory build 52: the session-file purge —
     *  a deleted session's export entries leave the index
     *  with its files). Same lock and atomic-ish rewrite as
     *  [appendExportIndex]. */
    fun removeExportsWhere(storeDir: File, match: (JSONObject) -> Boolean): List<JSONObject> {
        synchronized(indexLock) {
            val removed = ArrayList<JSONObject>()
            val kept = JSONArray()
            for (e in exports(storeDir)) {
                if (match(e)) removed.add(e) else kept.put(e)
            }
            if (removed.isEmpty()) return removed
            val f = exportsFile(storeDir)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "exports.json.tmp")
            tmp.writeText(kept.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(kept.toString(), Charsets.UTF_8)
                tmp.delete()
            }
            return removed
        }
    }

    /** Append one entry to exports.json — {ts, kind, name,
     *  displayName, relativePath, holds, bytes}. Written
     *  atomically-ish (temp + rename) so a torn write never
     *  takes the whole index. */
    @Synchronized
    fun appendExportIndex(
        storeDir: File,
        ts: Long,
        kind: String,
        name: String,
        displayName: String,
        holds: String,
        bytes: Long
    ) {
        synchronized(indexLock) {
            val arr = JSONArray()
            for (e in exports(storeDir)) arr.put(e)
            arr.put(
                JSONObject()
                    .put("ts", ts)
                    .put("kind", kind)
                    .put("name", name)
                    .put("displayName", displayName)
                    .put("relativePath", EXPORT_RELATIVE_PATH)
                    .put("holds", holds)
                    .put("bytes", bytes)
            )
            val f = exportsFile(storeDir)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "exports.json.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(arr.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
