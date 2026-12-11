package com.nova.agent

import org.json.JSONObject

/**
 * NovaSaveDetails — the FULL-DETAILS form for a save (owner
 * order 2026-11-26: he asked for it, saw the form, approved
 * it): every rollback save on the Rollback page and every
 * archive snapshot on the Logs & snapshots page opens with
 * the same eight fields, in this order —
 *
 *   What it is · Why taken · Belongs to · Last done ·
 *   Saved · Restoring does · Keeping it · Lives in
 *
 * HONESTY RULE (the order's own): a field the save's stored
 * record does not hold renders as "not recorded" — never
 * invented, never smoothed over. The builders below take
 * only what the records actually carry:
 *  - a Rollback-net save (NovaStore) is a bare store body;
 *    its why/belongs ride the snapshot-meta sidecar for
 *    saves taken since this build (NovaStore records them
 *    at save time), and its last-done derives from the
 *    journal inside the saved body itself;
 *  - an archive snapshot (NovaSnapshots) carries name +
 *    reason + manifest in its own record; its belongs-to
 *    derives from the name family its taker gave it, and
 *    its last-done from the journal inside its stored
 *    store copy.
 *
 * Pure (no Android, no store state): the pages hand it the
 * record's facts and render the lines. Host-fixture seam.
 */
object NovaSaveDetails {

    const val NOT_RECORDED = "not recorded"

    /** The eight fields, in the approved form's order. A
     *  null field renders as [NOT_RECORDED]. */
    data class Fields(
        val whatItIs: String,
        val whyTaken: String?,
        val belongsTo: String?,
        val lastDone: String?,
        val savedLine: String,
        val restoringDoes: String,
        val keepingIt: String,
        val livesIn: String
    )

    /** The form as labeled lines, in order. */
    fun lines(f: Fields): List<Pair<String, String>> = listOf(
        "What it is" to f.whatItIs,
        "Why taken" to (f.whyTaken ?: NOT_RECORDED),
        "Belongs to" to (f.belongsTo ?: NOT_RECORDED),
        "Last done" to (f.lastDone ?: NOT_RECORDED),
        "Saved" to f.savedLine,
        "Restoring does" to f.restoringDoes,
        "Keeping it" to f.keepingIt,
        "Lives in" to f.livesIn
    )

    /** The form as one render block (one field per line). */
    fun render(f: Fields): String =
        lines(f).joinToString("\n") { (label, value) -> "$label — $value" }

    // ---------------- derivations from stored records ----------------

    /**
     * Last done, from a save's own stored store body: the
     * newest journal entry the body carries (NovaJournal
     * writes {ts, kind, stage, text} into the store root's
     * "journal"). Returns its text, or null when the body
     * holds no journal entry — the field then renders
     * "not recorded", never a guess.
     */
    fun lastDoneFromBody(body: String?): String? {
        if (body.isNullOrEmpty()) return null
        return try {
            val arr = JSONObject(body).optJSONArray("journal") ?: return null
            if (arr.length() == 0) return null
            val last = arr.optJSONObject(arr.length() - 1) ?: return null
            last.optString("text", "").ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Belongs to, for an ARCHIVE snapshot: derived from the
     * name family its taker gave it (the name is part of
     * the stored record — NovaSnapshots' index + manifest):
     *  - "auto-<runId>..." — the multi-step job run;
     *  - "ld3-<label>" — the guarded call it rode with;
     *  - "diagnosis-..." — a diagnosis session's step;
     *  - "pre-restore" — the restore it safety-netted (its
     *    reason names the snapshot being restored);
     *  - anything else: not recorded (null).
     */
    fun archiveBelongs(name: String, reason: String): String? = when {
        name.startsWith("auto-") -> {
            val run = name.removePrefix("auto-").substringBefore("-beginning")
                .substringBefore("-middle").substringBefore("-end")
            "the multi-step job run $run"
        }
        name.startsWith("ld3-") ->
            "the guarded call it rode with (${name.removePrefix("ld3-")})"
        name.startsWith("diagnosis-") ->
            "a diagnosis session (its step: ${name.removePrefix("diagnosis-")})"
        name.startsWith("pre-restore") ->
            "the restore it safety-netted — $reason"
        else -> null
    }

    // ---------------- the two families' field sets ----------------

    /** Fields for one Rollback-net save (NovaStore). [why]
     *  and [belongs] come from the snapshot-meta sidecar
     *  (null for saves taken before this build — the form
     *  says "not recorded"); [lastDone] from the save's own
     *  body; [totalBytes]/[count] over the store's whole
     *  rollback family. */
    fun rollbackFields(
        why: String?,
        belongs: String?,
        lastDone: String?,
        savedLine: String,
        pinned: Boolean,
        sizeLine: String,
        totalLine: String,
        count: Int
    ): Fields = Fields(
        whatItIs = "A rollback save — a full copy of my whole store " +
            "(everything I hold: chats, memory, settings) at one moment.",
        whyTaken = why,
        belongsTo = belongs,
        lastDone = lastDone,
        savedLine = savedLine,
        restoringDoes = "Restoring swaps my whole store back to this save's copy — " +
            "chats, memory and settings return to how they were then. Where I am " +
            "now is saved first, so the rollback can itself be undone from this " +
            "same list. It never touches anything outside my store: my Linux " +
            "files, downloads and vault notes stay exactly as they are.",
        keepingIt = if (pinned) {
            "Pinned — the automatic cleanup never takes it, and it is not counted " +
                "toward the caps. Only your hand deletes it."
        } else {
            "Kept while it stands among the newest ${NovaStore.SNAPSHOT_CAP_COUNT} saves and " +
                "inside the rollback store's ${NovaStore.SNAPSHOT_CAP_BYTES / (1024 * 1024)} MB cap; " +
                "past that, the automatic cleanup prunes the oldest saves first " +
                "(the newest save is never pruned)."
        },
        livesIn = "Settings › Rollback — $sizeLine of $totalLine across $count save(s) in this store."
    )

    /** Fields for one archive snapshot (NovaSnapshots).
     *  [why] is the snapshot's recorded reason (its index /
     *  manifest field); [belongs] from [archiveBelongs];
     *  [lastDone] from its stored store copy. */
    fun archiveFields(
        why: String?,
        belongs: String?,
        lastDone: String?,
        savedLine: String,
        sizeLine: String,
        totalLine: String,
        count: Int
    ): Fields = Fields(
        whatItIs = "An archive snapshot — a named save of my store, plus copies of " +
            "the working files it names, kept in my archive.",
        whyTaken = why,
        belongsTo = belongs,
        lastDone = lastDone,
        savedLine = savedLine,
        restoringDoes = "Restoring writes this save's store copy back as my store and " +
            "returns its working files to their recorded paths. Where I am now is " +
            "snapshotted first, so the restore can be undone. It lands only under " +
            "the restore warrant — your tap on Restore is that warrant. It never " +
            "touches anything outside the store body and the files the save names.",
        keepingIt = "Kept under the archive caps (${NovaArchive.SNAPSHOT_CAP_COUNT} snapshots, " +
            "${NovaArchive.SNAPSHOT_CAP_BYTES / (1024 * 1024)} MB): past a cap the oldest are " +
            "pruned first, and every prune is recorded in her journal.",
        livesIn = "Logs & snapshots — $sizeLine of $totalLine across $count snapshot(s) in this store."
    )
}
