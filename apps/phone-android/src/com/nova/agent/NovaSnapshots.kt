package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaSnapshots — REAL saved snapshots (vc97 Item 2, owner order
 * 2026-11-19 12:07 EST): named, timestamped snapshots of her
 * working state — the store body plus the working files a
 * multi-step job touches — taken at step boundaries of
 * multi-step work (the NovaAutoRun run-start hook) and on
 * demand, each restorable, each with a one-line manifest entry
 * in the snapshot log kept beside them.
 *
 * Home (vc97 design contract, the ONE archive home under the
 * store directory — [storeDir] is the parent dir of the loaded
 * store file, NovaStore's `dir` convention, per-account by
 * construction):
 *
 *     <storeDir>/archive/snapshots/
 *         <id>/               one dir per snapshot
 *             store.json          settled store body at take time
 *             files/<i>-<name>    copies of the job's working files
 *             manifest.json       {id, ts, name, reason, entries[]}
 *         index.json          the snapshot log: one-line summary
 *                             entries {id, ts, name, reason, bytes}
 *                             (a JSON array of compact objects;
 *                             each object's serialisation is a
 *                             single line, and it carries ONLY
 *                             the summary fields — Item 5: the
 *                             snapshot log is summaries by design,
 *                             never raw bulk)
 *
 * This facility is DISTINCT from NovaStore's internal Rollback
 * snapshots (unnamed, store-only, minute-bucketed, under
 * <storeDir>/snapshots/): that net is untouched. The two meet at
 * exactly one point — a restore here force-snapshots the
 * current body through NovaStore's machinery first (below), so
 * a restore is reversible through the Rollback net as well.
 *
 * RESTORE LAW (vc96, governing): a store restore fires only
 * under a warrant —
 *   warranted = NovaSelfHeal.storeRestoreWarranted(storeFile)
 *               OR ownerRequested
 * The shared predicate is CALLED, never re-implemented (it is
 * public in NovaSelfHeal; the only mirrored probe is the
 * one-line parse check, because NovaSelfHeal.storeParses is
 * private — the parse result feeds the settle guard's
 * unparseable leg exactly as in NovaSelfHeal's own passes).
 * The owner's explicit restore act on the surface IS a warrant
 * (and is reported, never silent). On the unparseable leg the
 * vc96 settle discipline runs before any restore: bytes still
 * moving (a sister-process receiver write in flight) DEFER the
 * restore (Outcome.DEFERRED_MOVING) instead of restoring over
 * a file whose settled state may be healthy. A healthy settled
 * store with no warrant is REFUSED (Outcome.REFUSED_HEALTHY)
 * and left byte-identical. Before any store restore lands, the
 * current body is force-snapshotted — through
 * NovaStore.snapshotBackupNow() (its existing machinery, the
 * restoreSnapshotFrom precedent) when the loaded store IS this
 * storeDir; when it is not (the dir-based seam driven for
 * another partition), the current on-disk body is first taken
 * as an archive snapshot here, so the restore is reversible
 * either way. If that pre-restore snapshot cannot be taken,
 * the restore does not land. Working files restore to their
 * recorded original paths under the same warrant. Every take,
 * restore, refusal, deferral and miss is journalled through
 * NovaJournal (kind "snapshots") — restores are never silent.
 *
 * Caps and pruning belong to NovaArchive (vc97 Item 3); this
 * object exposes [totalBytes] and [entries] so that lane can
 * prune oldest-first.
 *
 * Dir-based seam throughout (no Android Context), in the
 * NovaStore.snapshotsIn / NovaSelfHeal host-fixture idiom.
 * Device proof is PENDING for everything here — code-level
 * claims only.
 */
object NovaSnapshots {

    /** What a restore attempt did — named honestly, never
     *  smoothed over. */
    enum class Outcome { RESTORED, REFUSED_HEALTHY, NOT_FOUND, DEFERRED_MOVING }

    /** One snapshot-log entry (index.json): the one-line
     *  summary of a snapshot — when, what it is called, why it
     *  was taken, how big it stands on disk. */
    data class Entry(
        val id: String,
        val ts: Long,
        val name: String,
        val reason: String,
        val bytes: Long
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("ts", ts).put("name", name)
            .put("reason", reason).put("bytes", bytes)

        /** The entry as ONE line (Item 5's snapshot-log
         *  principle): the compact serialisation, no embedded
         *  newline in any field. */
        fun oneLine(): String = toJson().toString()
    }

    private const val ARCHIVE_DIR = "archive"
    private const val SNAPS_DIR = "snapshots"
    private const val INDEX_FILE = "index.json"
    private const val MANIFEST_FILE = "manifest.json"
    private const val STORE_COPY = "store.json"
    private const val FILES_DIR = "files"

    /** The snapshots root for [storeDir]:
     *  <storeDir>/archive/snapshots. */
    fun snapshotsRoot(storeDir: File): File =
        File(File(storeDir, ARCHIVE_DIR), SNAPS_DIR)

    /** One snapshot's directory, or null when [id] is not a
     *  plain snapshot id (ids are "<ts>-<slug>", never a path). */
    fun snapshotDir(storeDir: File, id: String): File? {
        if (!isValidId(id)) return null
        return File(snapshotsRoot(storeDir), id)
    }

    private fun isValidId(id: String): Boolean =
        id.isNotEmpty() && id != "." && id != ".." &&
            id.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }

    // ---------------- settled store read (vc96 discipline) ----------------

    /** The one mirrored probe: NovaSelfHeal.storeParses is
     *  private, so the parse check is re-stated here in one
     *  line; every DECISION built on it (the warrant, the
     *  settle verdict) is NovaSelfHeal's own, called below. */
    private fun parses(text: String?): Boolean {
        if (text.isNullOrEmpty()) return false
        return try {
            JSONObject(text); true
        } catch (e: Exception) {
            false
        }
    }

    private fun readTextOrNull(f: File): String? = try {
        if (f.isFile) f.readText(Charsets.UTF_8) else null
    } catch (e: Exception) {
        null
    }

    /**
     * The store body at [storeFile], read SETTLED — the vc96
     * double-read discipline:
     *  - a body that parses must read back byte-identical on a
     *    second read (one bounded retry pair when the first
     *    two disagree) — a write in flight between the reads
     *    means this is not a settled body;
     *  - a body that does not parse is settled only when
     *    NovaSelfHeal.storeUnparseableSettled says so (its two
     *    samples, taken apart, agree and both fail to parse),
     *    and the bytes re-read after that verdict must agree.
     * Returns null when no settled body can be read (missing
     * file, unreadable, or bytes still moving): a take over
     * moving bytes is deferred, never taken torn.
     */
    fun settledStoreBody(storeFile: File): String? {
        if (!storeFile.isFile) return null
        val first = readTextOrNull(storeFile) ?: return null
        if (parses(first)) {
            val second = readTextOrNull(storeFile) ?: return null
            if (second == first) return first
            try {
                Thread.sleep(50)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
            val third = readTextOrNull(storeFile) ?: return null
            val fourth = readTextOrNull(storeFile) ?: return null
            return if (third == fourth && parses(third)) third else null
        }
        // Unparseable leg: vc96's own settle verdict, called.
        if (!NovaSelfHeal.storeUnparseableSettled(storeFile)) return null
        val a = readTextOrNull(storeFile) ?: return null
        val b = readTextOrNull(storeFile) ?: return null
        return if (a == b) a else null
    }

    // ---------------- take ----------------

    /**
     * Take a snapshot of the store at [storeDir] plus copies of
     * [workingFiles], named [name] for [reason]. The store body
     * is the SETTLED read above. Lands <id>/store.json, the
     * working-file copies under <id>/files/, <id>/manifest.json
     * (the full record: every entry with its recorded original
     * path, which is what restore writes back to), and appends
     * the one-line summary entry to index.json. Returns the
     * snapshot id ("<ts>-<slug(name)>"), or null when no settled
     * store body could be read or the write failed — a failed
     * take is journalled, never silent, and never half-indexed.
     */
    @Synchronized
    fun take(
        storeDir: File,
        name: String,
        reason: String,
        workingFiles: List<File> = emptyList()
    ): String? {
        val storeFile = File(storeDir, NovaStore.STORE_FILE)
        val body = settledStoreBody(storeFile)
        if (body == null) {
            journal(
                "snapshot-take-deferred",
                "Snapshot '$name' was not taken: the store file at ${storeFile.path} " +
                    "had no settled body to read (missing, unreadable, or a write was " +
                    "still in flight) — a snapshot is never taken over moving bytes."
            )
            return null
        }
        return takeWithBody(storeDir, name, reason, workingFiles, body)
    }

    /** The write half of [take], over an already-settled body. */
    private fun takeWithBody(
        storeDir: File,
        name: String,
        reason: String,
        workingFiles: List<File>,
        body: String
    ): String? {
        val ts = System.currentTimeMillis()
        val root = snapshotsRoot(storeDir)
        return try {
            root.mkdirs()
            var id = "$ts-${slug(name)}"
            var n = 2
            while (File(root, id).exists()) {
                id = "$ts-${slug(name)}-$n"
                n++
            }
            val dir = File(root, id)
            dir.mkdirs()
            val entries = JSONArray()
            File(dir, STORE_COPY).writeText(body, Charsets.UTF_8)
            entries.put(
                JSONObject().put("kind", "store").put("file", STORE_COPY)
                    .put("originalPath", File(storeDir, NovaStore.STORE_FILE).absolutePath)
                    .put("bytes", body.toByteArray(Charsets.UTF_8).size)
            )
            val filesDir = File(dir, FILES_DIR)
            var copied = 0
            for ((i, wf) in workingFiles.withIndex()) {
                if (!wf.isFile) continue
                filesDir.mkdirs()
                val copyName = "$i-${safeFileName(wf.name)}"
                wf.copyTo(File(filesDir, copyName), overwrite = false)
                entries.put(
                    JSONObject().put("kind", "file").put("file", "$FILES_DIR/$copyName")
                        .put("originalPath", wf.absolutePath)
                        .put("bytes", wf.length())
                )
                copied++
            }
            val flatName = oneLineText(name)
            val flatReason = oneLineText(reason)
            File(dir, MANIFEST_FILE).writeText(
                JSONObject()
                    .put("id", id).put("ts", ts).put("name", flatName)
                    .put("reason", flatReason)
                    .put("storeFile", NovaStore.STORE_FILE)
                    .put("entries", entries)
                    .toString(),
                Charsets.UTF_8
            )
            val bytes = dirBytes(dir)
            appendIndex(storeDir, Entry(id, ts, flatName, flatReason, bytes))
            journal(
                "snapshot-take",
                "Snapshot $id taken ('$flatName', $flatReason): the settled store plus " +
                    "$copied working file(s), $bytes bytes, recorded in the snapshot log."
            )
            id
        } catch (e: Exception) {
            journal(
                "snapshot-take-failed",
                "Snapshot '$name' failed to land: ${e.javaClass.simpleName}: " +
                    "${e.message ?: "no message"} — nothing was indexed for it."
            )
            null
        }
    }

    // ---------------- list / exposure for the lifecycle lane ----------------

    /** The snapshot log for [storeDir], newest first, read
     *  from index.json. */
    fun list(storeDir: File): List<Entry> {
        val arr = readIndex(storeDir)
        val out = mutableListOf<Entry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            if (id.isEmpty()) continue
            out.add(
                Entry(
                    id, o.optLong("ts", 0L), o.optString("name", ""),
                    o.optString("reason", ""), o.optLong("bytes", 0L)
                )
            )
        }
        return out.sortedWith(compareByDescending<Entry> { it.ts }.thenByDescending { it.id })
    }

    /** The entries exposure NovaArchive (Item 3) prunes and
     *  accounts from — the same newest-first list as [list]. */
    fun entries(storeDir: File): List<Entry> = list(storeDir)

    /** Total bytes the snapshot facility stands on disk for
     *  [storeDir] (every snapshot dir plus the index), the
     *  number the lifecycle caps judge by. */
    fun totalBytes(storeDir: File): Long = dirBytes(snapshotsRoot(storeDir))

    /**
     * Delete one snapshot outright — its directory and its
     * index entry (the learning cull's door, Universal
     * Learning Law, owner 2026-11-23: routine step snapshots
     * are working material, deleted at job end; the kept
     * residue is the lesson nodes in the vault). Returns
     * true when something was removed. The cull that calls
     * this owns the decision; this door owns only the
     * mechanics, and journals every deletion.
     */
    fun deleteSnapshot(storeDir: File, id: String): Boolean {
        val dir = snapshotDir(storeDir, id) ?: return false
        val arr = readIndex(storeDir)
        val kept = JSONArray()
        var found = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o != null && o.optString("id", "") == id) {
                found = true
            } else if (o != null) {
                kept.put(o)
            }
        }
        val hadDir = dir.isDirectory
        if (!found && !hadDir) return false
        try {
            if (found) {
                File(snapshotsRoot(storeDir), INDEX_FILE).writeText(kept.toString(), Charsets.UTF_8)
            }
            if (hadDir) dir.deleteRecursively()
            journal(
                "snapshot-deleted",
                "Snapshot $id was deleted (the learning cull at a job's end: its lesson, if any, stands in the vault; the snapshot itself was working material)."
            )
            return true
        } catch (e: Exception) {
            return false
        }
    }

    private fun dirBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        val files = dir.listFiles() ?: return 0L
        for (f in files) total += dirBytes(f)
        return total
    }

    // ---------------- restore ----------------

    /**
     * Restore snapshot [id] for [storeDir] under vc96's law
     * (see the header): warranted iff the shared predicate
     * (CALLED: NovaSelfHeal.storeRestoreWarranted) warrants it
     * OR [ownerRequested] — the owner's explicit act. Order of
     * the legs, each journalled:
     *  1. unknown / malformed id → NOT_FOUND;
     *  2. no warrant → REFUSED_HEALTHY, the store left
     *     byte-identical (nothing is written but the journal
     *     line, which lives in the loaded store's journal, not
     *     in this store file's bytes);
     *  3. the current store file unparseable and its bytes
     *     still moving (the settle check, CALLED:
     *     NovaSelfHeal.storeUnparseableSettled) →
     *     DEFERRED_MOVING, nothing touched;
     *  4. the pre-restore force-snapshot of the current body
     *     (NovaStore machinery when the loaded store is this
     *     one; an archive snapshot of the on-disk body when it
     *     is not) — if it cannot be taken, the restore does
     *     not land (REFUSED_HEALTHY, journalled with the real
     *     reason: reversibility could not be secured);
     *  5. the store body lands (through
     *     NovaStore.installMigratedState when the loaded store
     *     is this one, so the in-memory root and the file move
     *     together; an atomic tmp+rename write otherwise), then
     *     the working files land back at their recorded
     *     original paths, under the same warrant — a snapshot
     *     body that does not parse refuses the whole restore
     *     here (REFUSED_HEALTHY, journalled; vc137, fallback
     *     audit #9): an unparseable body is never written
     *     into the live store file;
     *  6. the restore is journalled AFTER it lands (the
     *     journal lives in the store root — a line written
     *     before an installMigratedState restore would be
     *     wiped by the very restore it describes; the vc92
     *     journal-ordering rule NovaSelfHeal follows).
     */
    @Synchronized
    fun restore(storeDir: File, id: String, ownerRequested: Boolean): Outcome {
        val dir = snapshotDir(storeDir, id)
        val manifest = if (dir != null && dir.isDirectory) {
            try {
                JSONObject(File(dir, MANIFEST_FILE).readText(Charsets.UTF_8))
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }
        if (dir == null || manifest == null) {
            journal(
                "snapshot-not-found",
                "Restore asked for snapshot '$id' in ${storeDir.path}, but no snapshot " +
                    "with that id and a readable manifest stands there — nothing was restored."
            )
            return Outcome.NOT_FOUND
        }
        val storeFile = File(storeDir, NovaStore.STORE_FILE)
        // The vc96 warrant — the shared predicate itself, called.
        val sharedWarrant = try {
            NovaSelfHeal.storeRestoreWarranted(storeFile)
        } catch (e: Exception) {
            false
        }
        if (!ownerRequested && !sharedWarrant) {
            journal(
                "snapshot-refused",
                "Restore of snapshot $id was REFUSED: the store at ${storeFile.path} is a " +
                    "healthy settled state and vc96's restore warrant does not cover it, " +
                    "and no owner restore was requested — the store and its working files " +
                    "were left exactly as they stand."
            )
            return Outcome.REFUSED_HEALTHY
        }
        // Settled double-read guard (vc96 C-3), on the
        // unparseable leg only — a parseable file needs no
        // settle wait, and a missing file has no bytes moving.
        if (storeFile.isFile && !parses(readTextOrNull(storeFile))) {
            val settled = try {
                NovaSelfHeal.storeUnparseableSettled(storeFile)
            } catch (e: Exception) {
                false
            }
            if (!settled) {
                journal(
                    "snapshot-deferred",
                    "Restore of snapshot $id was DEFERRED: the store file's bytes were " +
                        "still moving when checked — a write was in flight — so nothing " +
                        "was restored over it; the restore can be asked for again once " +
                        "the file settles."
                )
                return Outcome.DEFERRED_MOVING
            }
        }
        // Reversibility first: the current body is
        // force-snapshotted before anything is overwritten.
        val preRestore = preRestoreSnapshot(storeDir, id)
        if (preRestore == null) {
            journal(
                "snapshot-refused",
                "Restore of snapshot $id did NOT land: the pre-restore snapshot of the " +
                    "current body could not be taken, so the restore was refused rather " +
                    "than land irreversibly — the store was left exactly as it stands."
            )
            return Outcome.REFUSED_HEALTHY
        }
        // The store body lands.
        val snapStore = File(dir, STORE_COPY)
        var storeLanded = false
        if (snapStore.isFile) {
            val body = readTextOrNull(snapStore)
            if (body != null) {
                val parsed = try {
                    JSONObject(body)
                } catch (e: Exception) {
                    null
                }
                if (parsed == null) {
                    // vc137 (fallback audit #9): a snapshot
                    // body that does not parse is a REFUSAL,
                    // never a write — the pre-fix shape fell
                    // through to writeStoreAtomically and
                    // wrote the unparseable bytes into the
                    // live store file. The restore refuses
                    // whole: no working files land either, and
                    // the store is left exactly as it stands
                    // (the pre-restore snapshot taken above
                    // stands, unused).
                    journal(
                        "snapshot-refused",
                        "Restore of snapshot $id was REFUSED: the snapshot's stored body " +
                            "does not parse, so it was not written into the live store — " +
                            "the store and its working files were left exactly as they stand."
                    )
                    return Outcome.REFUSED_HEALTHY
                }
                storeLanded = if (loadedHere(storeDir)) {
                    NovaStore.installMigratedState(parsed)
                    true
                } else {
                    writeStoreAtomically(storeFile, body)
                }
            }
        }
        // The working files land at their recorded paths,
        // under the same warrant.
        var filesLanded = 0
        var filesNamed = 0
        val mEntries = manifest.optJSONArray("entries")
        if (mEntries != null) {
            for (i in 0 until mEntries.length()) {
                val e = mEntries.optJSONObject(i) ?: continue
                if (e.optString("kind") != "file") continue
                filesNamed++
                val copy = File(dir, e.optString("file", ""))
                val originalPath = e.optString("originalPath", "")
                if (!copy.isFile || originalPath.isEmpty()) continue
                try {
                    val target = File(originalPath)
                    target.parentFile?.mkdirs()
                    copy.copyTo(target, overwrite = true)
                    filesLanded++
                } catch (ignored: Exception) {
                }
            }
        }
        journal(
            "snapshot-restore",
            "Snapshot $id restored ('${manifest.optString("name", "")}'): warrant = " +
                (if (ownerRequested) "the owner's explicit restore request" else "vc96's shared restore-warrant predicate") +
                "; the pre-restore body was force-snapshotted first ($preRestore), so this " +
                "restore is reversible; store body " +
                (if (storeLanded) "landed" else "not present in the snapshot") +
                "; working files landed $filesLanded of $filesNamed at their recorded paths."
        )
        // LD-3: the landed restore earns ONE audit rollback
        // event, its clean-state claim computed from the bytes
        // (NovaAudit.recordRollback) — recorded once, here, at
        // completion, never asserted by the caller.
        if (dir != null) NovaAudit.recordRollback(storeDir, id, dir)
        return Outcome.RESTORED
    }

    /** True when the currently LOADED store is [storeDir]'s
     *  store — the condition under which NovaStore's own
     *  machinery (snapshotBackupNow / installMigratedState)
     *  speaks for this partition and no other. */
    private fun loadedHere(storeDir: File): Boolean {
        if (!NovaStore.isLoaded()) return false
        val current = NovaStore.currentFile()?.parentFile ?: return false
        return try {
            current.canonicalFile == storeDir.canonicalFile
        } catch (e: Exception) {
            current.absolutePath == storeDir.absolutePath
        }
    }

    /**
     * Force-snapshot the current body before a restore, so the
     * restore is reversible. When the loaded store IS this
     * storeDir: NovaStore's existing machinery
     * (snapshotBackupNow — the force write restoreSnapshotFrom
     * itself uses, into the Rollback net). When it is not (the
     * dir-based seam driven for another partition, whose
     * in-memory root is not this dir's body): the settled
     * on-disk body is taken as an archive snapshot here.
     * Returns a plain-words description of what stands, or
     * null when no pre-restore snapshot could be secured.
     */
    private fun preRestoreSnapshot(storeDir: File, restoringId: String): String? {
        if (loadedHere(storeDir)) {
            return if (NovaStore.snapshotBackupNow(
                    "taken so a restore could be undone — the state just before a restore landed"
                )
            ) {
                "a NovaStore Rollback snapshot of the current body"
            } else {
                null
            }
        }
        val storeFile = File(storeDir, NovaStore.STORE_FILE)
        if (!storeFile.isFile) return "no store file stands yet, so there was nothing to preserve"
        val preId = take(
            storeDir,
            "pre-restore",
            "pre-restore snapshot before restoring $restoringId",
            emptyList()
        )
        return preId?.let { "archive snapshot $it of the current on-disk body" }
    }

    /** Atomic store write (NovaStore's own discipline:
     *  tmp file in the same dir, then rename over). */
    private fun writeStoreAtomically(storeFile: File, body: String): Boolean {
        return try {
            storeFile.parentFile?.mkdirs()
            val tmp = File(storeFile.parentFile, storeFile.name + ".snapshots-tmp")
            tmp.writeText(body, Charsets.UTF_8)
            if (!tmp.renameTo(storeFile)) {
                storeFile.writeText(body, Charsets.UTF_8)
                tmp.delete()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    // ---------------- index + small helpers ----------------

    private fun readIndex(storeDir: File): JSONArray {
        val f = File(snapshotsRoot(storeDir), INDEX_FILE)
        if (!f.isFile) return JSONArray()
        return try {
            JSONArray(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun appendIndex(storeDir: File, entry: Entry) {
        val root = snapshotsRoot(storeDir)
        root.mkdirs()
        val arr = readIndex(storeDir)
        arr.put(entry.toJson())
        File(root, INDEX_FILE).writeText(arr.toString(), Charsets.UTF_8)
    }

    private fun slug(name: String): String {
        val s = name.lowercase()
            .map { if (it.isLetterOrDigit()) it else '-' }
            .joinToString("")
            .trim('-')
            .take(40)
            .trim('-')
        return s.ifEmpty { "snapshot" }
    }

    private fun safeFileName(name: String): String {
        val s = name.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '-' }
            .joinToString("")
        return s.ifEmpty { "file" }
    }

    /** Flatten a name / reason to ONE line (Item 5): snapshot
     *  log fields are summaries, never multi-line raw text. */
    private fun oneLineText(s: String): String =
        s.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim().take(120)

    private fun journal(stage: String, text: String) {
        try {
            NovaJournal.write("snapshots", stage, text)
        } catch (e: Exception) {
            // The journal must never take snapshots down.
        }
    }
}
