package com.nova.agent

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File

/**
 * NovaSessionFiles — memory build 52 (owner's delete flows,
 * 2026-11-22 20:38 EST): a session's FILES, as opposed to
 * its chat record. The inventory the build ships (the
 * lane's INVESTIG-MEMORYLAW.md §2.3):
 *
 *  - Tool results: <storeDir>/archive/tool-results/<chatId>/
 *    — per-session, addressable by chatId.
 *  - Transcript exports: Download/Nova-Exports/<name> via
 *    MediaStore, indexed in archive/exports.json where a
 *    "chat-transcript" entry's `holds` names its chatId —
 *    per-session, addressable by the index.
 *
 * NOT session files, and never touched here: whole-store
 * exports (filesDir/exports/nova-export-<ts>.json — the
 * whole store, not one session) and the snapshot families
 * (whole-store rollback copies; a deleted session survives
 * inside them until the snapshot byte cap ages them out —
 * decision D-1, stated in the delete note, never silently).
 * The attachments store is addressed by attachment id, not
 * by session, and its files are re-readable copies she
 * keeps — also untouched.
 *
 * Dir-based on storeDir like NovaArchive/NovaToolRecord, so
 * the host fixture drives every seam; the one Context leg
 * is the MediaStore delete, the publish door's twin.
 */
object NovaSessionFiles {

    data class PurgeReport(
        val toolResultFiles: Int,
        val toolResultBytes: Long,
        val exportEntriesRemoved: Int,
        val exportNames: List<String>
    )

    data class SweepPlan(
        val deadChatIds: List<String>,
        val toolResultFiles: Int,
        val toolResultBytes: Long,
        val exportEntries: Int,
        val exportBytes: Long
    ) {
        val totalBytes: Long get() = toolResultBytes + exportBytes
        val isEmpty: Boolean get() = deadChatIds.isEmpty() && exportEntries == 0
    }

    data class SweepReport(
        val chatsPurged: Int,
        val toolResultFiles: Int,
        val toolResultBytes: Long,
        val exportEntriesRemoved: Int,
        val exportBytes: Long,
        val exportFilesDeleted: Int
    )

    private fun dirBytes(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        var total = 0L
        val kids = f.listFiles() ?: return 0L
        for (k in kids) total += dirBytes(k)
        return total
    }

    private fun countFiles(f: File): Int {
        if (!f.exists()) return 0
        if (f.isFile) return 1
        var n = 0
        val kids = f.listFiles() ?: return 0
        for (k in kids) n += countFiles(k)
        return n
    }

    /** True when an exports.json entry is a chat transcript
     *  held for [chatId]. */
    private fun isChatExportFor(e: JSONObject, chatId: String): Boolean =
        e.optString("kind", "") == "chat-transcript" && e.optString("holds", "") == chatId

    /**
     * Purge ONE session's files: its tool-results directory
     * (recursively) and its transcript-export index entries.
     * Returns what went, including the removed exports'
     * display names — the caller deletes the MediaStore
     * files themselves through [deleteExportByName] (the
     * Context leg), so this seam stays host-drivable.
     */
    fun purgeChatFiles(storeDir: File, chatId: String): PurgeReport {
        val dir = File(NovaToolRecord.toolResultsDir(storeDir), chatId)
        val files = countFiles(dir)
        val bytes = dirBytes(dir)
        if (dir.exists()) dir.deleteRecursively()
        val removed = NovaArchive.removeExportsWhere(storeDir) { isChatExportFor(it, chatId) }
        return PurgeReport(
            toolResultFiles = files,
            toolResultBytes = bytes,
            exportEntriesRemoved = removed.size,
            exportNames = removed.map { it.optString("displayName", "") }.filter { it.isNotEmpty() }
        )
    }

    /**
     * The delete twin of NovaArchive.MediaStorePublisher:
     * remove one published export from Download/Nova-Exports
     * by display name. API 29+ deletes through the media
     * store; older Android deletes the file the publisher
     * wrote. Returns true when a row/file was removed.
     */
    fun deleteExportByName(ctx: Context, displayName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val collection = MediaStore.Files.getContentUri("external")
                val where = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
                ctx.contentResolver.delete(collection, where, arrayOf(displayName, NovaArchive.EXPORT_RELATIVE_PATH)) > 0
            } else {
                @Suppress("DEPRECATION")
                if (ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                    PackageManager.PERMISSION_GRANTED
                ) return false
                @Suppress("DEPRECATION")
                val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    ?: return false
                val f = File(File(base, "Nova-Exports"), displayName)
                f.exists() && f.delete()
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * What "old session files" means (the sweep door's
     * inventory): files held for chats that no longer exist
     * in the store — dead chats' tool-results directories
     * and dead chats' transcript-export entries. Live chats'
     * files are never "old". Pure read; nothing is deleted.
     */
    fun oldSessionFiles(storeDir: File, liveChatIds: Set<String>): SweepPlan {
        val dead = ArrayList<String>()
        var trFiles = 0
        var trBytes = 0L
        val trRoot = NovaToolRecord.toolResultsDir(storeDir)
        val dirs = trRoot.listFiles() ?: emptyArray()
        for (d in dirs) {
            if (!d.isDirectory) continue
            if (d.name in liveChatIds) continue
            dead.add(d.name)
            trFiles += countFiles(d)
            trBytes += dirBytes(d)
        }
        var expEntries = 0
        var expBytes = 0L
        for (e in NovaArchive.exports(storeDir)) {
            if (e.optString("kind", "") != "chat-transcript") continue
            val holds = e.optString("holds", "")
            if (holds.isEmpty() || holds in liveChatIds) continue
            expEntries++
            expBytes += e.optLong("bytes", 0L)
            if (holds !in dead) dead.add(holds)
        }
        return SweepPlan(dead, trFiles, trBytes, expEntries, expBytes)
    }

    /**
     * Execute the sweep [oldSessionFiles] inventoried: purge
     * each dead chat's files and delete its export files
     * through the MediaStore door. [ctx] may be null on the
     * host seam — export index entries still leave; the file
     * deletions are counted only when a Context ran them.
     */
    fun purgeOldSessionFiles(ctx: Context?, storeDir: File, liveChatIds: Set<String>): SweepReport {
        val plan = oldSessionFiles(storeDir, liveChatIds)
        var files = 0
        var bytes = 0L
        var entries = 0
        var expBytes = 0L
        var expDeleted = 0
        for (chatId in plan.deadChatIds) {
            val r = purgeChatFiles(storeDir, chatId)
            files += r.toolResultFiles
            bytes += r.toolResultBytes
            entries += r.exportEntriesRemoved
            if (ctx != null) {
                for (name in r.exportNames) {
                    if (deleteExportByName(ctx, name)) expDeleted++
                }
            }
        }
        // Export bytes are counted from the index (the files
        // live in MediaStore, not under storeDir).
        expBytes = plan.exportBytes
        return SweepReport(plan.deadChatIds.size, files, bytes, entries, expBytes, expDeleted)
    }
}
