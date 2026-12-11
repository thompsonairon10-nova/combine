package com.nova.agent

import java.io.File

/**
 * NovaEbCleanup — vc73 one-time removal of the emergency
 * builder's on-device payload (owner order 2026-11-18: the
 * emergency builder is removed entirely).
 *
 * PROVEN DELETE SET (from the vc72 code of record,
 * NovaEmergencyBridge.java): the bridge pins the EB root at
 * `new File(activity.getFilesDir(), "emergency-build")`
 * (vc72 line 110), and every EB-provisioned path in
 * NovaEmergency.kt is ebRoot-relative (toolchain/, keys/
 * emergency.p12, state/java-mode-vc72.txt, projects/, out/).
 * So the complete proven set is exactly that one directory,
 * deleted recursively. NOTHING outside it is touched:
 *  - filesDir/exports/ is shared with the live
 *    NovaBridge.installApk door (same nova-install.apk name),
 *    so a file there cannot be proven EB-provisioned — left
 *    alone, named as residue in the vc73 Track-1 report.
 *  - the vc72 bridge's writeText comment (lines 351–355)
 *    describes a `<name>.tmp` staging file an OLD code path
 *    could leave in filesDir itself; vc72's code refuses
 *    before creating it and its name is target-dependent —
 *    no fixed path is provable, so it is not deleted either
 *    (residue, named in the report).
 *  - the keystore password vault entry (SecureKeyStore key
 *    "eb.keystore.pass") is not a file under the proven root;
 *    the keystore file it unlocked (keys/emergency.p12) IS
 *    under the root and is deleted with it. The vault entry
 *    is left untouched (residue, named in the report).
 *
 * One-time: a marker file in the existing store directory
 * (filesDir/nova_store/vc73-eb-cleanup.done) records that the
 * run happened; later runs are no-ops. The reclaimed byte
 * count is journalled through NovaJournal once the account
 * store is loaded (see [journalIfPending]).
 *
 * The census/delete core ([censusBytes], [deleteTree]) is
 * pure java.io file logic with no Android dependencies, so
 * the host fixture (tests/fixtures/Vc73CleanupFixture.kt)
 * exercises it directly against a temp tree.
 */
object NovaEbCleanup {

    /** The proven EB root name under filesDir (vc72 pin). */
    const val EB_ROOT_NAME = "emergency-build"

    /** One-time marker, inside the existing store directory. */
    const val FLAG_NAME = "vc73-eb-cleanup.done"

    @Volatile
    private var pendingBytes: Long = -1L

    @Volatile
    private var pendingExisted: Boolean = false

    /**
     * Total bytes of every regular file under [root],
     * measured by walking the tree. Symlinks are counted at
     * their own length and never followed (a planted link
     * cannot pull the census — or the delete — outside the
     * root). Missing root = 0.
     */
    fun censusBytes(root: File): Long {
        if (!root.exists()) return 0L
        if (isLink(root) || root.isFile) return safeLength(root)
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val f = stack.removeLast()
            val kids = try {
                f.listFiles()
            } catch (e: Exception) {
                null
            }
            if (kids == null) {
                if (f.isFile || isLink(f)) total += safeLength(f)
                continue
            }
            for (k in kids) {
                when {
                    isLink(k) -> total += safeLength(k)
                    k.isDirectory -> stack.add(k)
                    else -> total += safeLength(k)
                }
            }
        }
        return total
    }

    /**
     * Delete [root] recursively (links deleted as links, never
     * followed). Returns true when the root is gone afterwards.
     */
    fun deleteTree(root: File): Boolean {
        if (!root.exists() && !isLink(root)) return true
        if (isLink(root) || root.isFile) {
            try {
                root.delete()
            } catch (e: Exception) {
            }
            return !root.exists() && !isLink(root)
        }
        val kids = try {
            root.listFiles()
        } catch (e: Exception) {
            null
        }
        if (kids != null) {
            for (k in kids) deleteTree(k)
        }
        try {
            root.delete()
        } catch (e: Exception) {
        }
        return !root.exists()
    }

    /** Census + delete: returns the measured byte total. */
    fun censusAndDelete(root: File): Long {
        val bytes = censusBytes(root)
        deleteTree(root)
        return bytes
    }

    /**
     * The one-time run. [filesDir] is the app's filesDir.
     * Returns the reclaimed byte count when this call did the
     * run, or -1 when the marker says it already ran (or the
     * run could not be recorded). Never throws.
     */
    fun runOnce(filesDir: File): Long {
        return try {
            val flag = File(File(filesDir, NovaStore.STORE_DIR), FLAG_NAME)
            if (flag.exists()) return -1L
            val root = File(filesDir, EB_ROOT_NAME)
            val existed = root.exists()
            val bytes = if (existed) censusAndDelete(root) else 0L
            // If the delete did not fully land, do NOT set the
            // marker — a later run retries the remainder.
            if (existed && root.exists()) return -1L
            flag.parentFile?.mkdirs()
            flag.writeText("vc73 eb cleanup: existed=$existed bytes=$bytes at=${System.currentTimeMillis()}\n")
            pendingBytes = bytes
            pendingExisted = existed
            bytes
        } catch (e: Exception) {
            -1L
        }
    }

    /**
     * Journal the pending cleanup through the existing journal
     * mechanism. Call once the account store is loaded (the
     * migration callback chain in NovaMainActivity does).
     * No-op when no cleanup ran in this process.
     */
    fun journalIfPending() {
        val bytes = pendingBytes
        if (bytes < 0) return
        pendingBytes = -1L
        NovaJournal.write(
            "migration", "EB cleanup",
            if (pendingExisted) {
                "vc73: removed the emergency builder's on-device payload (files/emergency-build) — $bytes bytes reclaimed. The builder itself was removed by the owner's 2026-11-18 order."
            } else {
                "vc73: emergency-builder cleanup ran — no emergency-build directory was present on this device (0 bytes reclaimed)."
            }
        )
    }

    private fun isLink(f: File): Boolean = try {
        java.nio.file.Files.isSymbolicLink(f.toPath())
    } catch (e: Exception) {
        false
    }

    private fun safeLength(f: File): Long = try {
        f.length()
    } catch (e: Exception) {
        0L
    }
}
