package com.nova.agent

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/**
 * NovaExportAll — EXPORT EVERYTHING (build 94 item 18, owner
 * order 2026-11-28): in Settings › Data controls, one door
 * that exports EVERYTHING out of the app for safety, as ONE
 * zip, through the standing exports-folder + Share pattern
 * the recovery export already uses (NovaSettingsMore's Data
 * controls page).
 *
 * CONTENTS (the owner's list, in his words: every piece of
 * information, the UI layer, the full source code she
 * carries, the framework, all documents, all README files):
 *  - data/ — the signed-in account's own world: her store
 *    (chats, sessions, memory, settings, blockers + the
 *    blocker log, goals — the store JSON and everything filed
 *    under it: the Cabinet/vault whole, the archive family —
 *    journal, watchdog, snapshots — the rollback snapshots,
 *    attachments), plus her skill store and local speech
 *    data. Accounts are SEALED: another account's partition
 *    never rides — an export is the current account's world.
 *  - carried/assets/ — EVERY asset the build carries,
 *    enumerated from the AssetManager itself, so the set is
 *    what she actually holds by construction: the vc125
 *    source bundle (nova-source.zip — the same source this
 *    build is made from, its SHA pinned in the build), the
 *    indexes and CLI-Hub bundles, the Linux payload, all
 *    documents and README files, the UI artwork.
 *  - keys/provider-keys.json — KEYS IN (his explicit
 *    amendment): the provider keys she runs on, read at
 *    export time from the same baked-key store the app
 *    itself reads (NovaBakedKeys). The lineage signing key
 *    is NOT in the app and is never sought.
 *
 * FORM: ONE zip named Nova-Everything-v<versionName>-
 * <yyyy-MM-dd>.zip. MANIFEST.md is the FIRST entry: it lists
 * every other file with its size + SHA-256 and carries the
 * running app's own stamp (package, versionName,
 * versionCode), so the export provably matches the build.
 *
 * NOT HELD (named in the manifest itself, never silent):
 * other accounts' sealed partitions; her Linux working tree
 * (derived on the phone from the carried payloads inside
 * this export); her private exports folder (it holds exports
 * — this file among them when shared from there); the
 * signing key (never in the app).
 *
 * The assembly is streaming end to end: every source is
 * digested in chunks and written in chunks; the whole zip is
 * never held in memory. The host fixture (ExportAllFixture)
 * drives [NovaExportAllCore] on fixture data; the device
 * glue is [NovaExportAll] below.
 */
object NovaExportAllCore {

    /** The running app's own stamp, as read at runtime. */
    data class Stamp(
        val packageName: String,
        val versionName: String,
        val versionCode: Int,
        val accountLabel: String
    )

    /**
     * One export source: a zip path plus a re-openable byte
     * stream. [size], [sha256] and [crc] are filled by
     * [digest] (the first pass); [stored] picks STORED
     * (already-compressed cargo) over DEFLATED.
     */
    class Source(
        val zipPath: String,
        val stored: Boolean,
        val open: () -> InputStream
    ) {
        var size: Long = -1
        var sha256: String = ""
        var crc: Long = 0
    }

    const val MANIFEST_NAME = "MANIFEST.md"
    const val KEYS_PATH = "keys/provider-keys.json"
    const val KEYS_OPENROUTER = "openrouter"
    const val KEYS_ELEVENLABS = "elevenlabs"

    /** Top-level filesDir entries that never ride: her Linux
     *  working tree (derived from the carried payloads), the
     *  exports folder itself (it holds exports), transient
     *  update work, and the per-account app-lock flag files
     *  (device flags, not data). */
    val EXCLUDED_TOP_LEVEL: Set<String> = setOf("linux", "exports", "nova-update-work")

    fun zipName(versionName: String, date: String): String =
        "Nova-Everything-v$versionName-$date.zip"

    // ---------- vc211 §A: the Downloads outcome lines ----------
    // The export also reaches the owner's public Downloads
    // (the glue's publish leg, NovaExportAll). The lines are
    // composed here, pure, so the host fixture pins the
    // honesty both ways: landed is named as landed; not
    // landed names that the exports file stands — the
    // build_app hand-over wording pattern of NovaChatDoors
    // ("the copy to your Downloads did not land — the
    // exports file stands").

    /** The Settings status line after the zip stands. */
    fun downloadsStatusLine(published: Boolean, name: String, sizeLine: String, count: Int): String =
        if (published) {
            "Export written: exports/$name ($sizeLine, $count files). " +
                "The file stands in my exports and in your Downloads — " +
                "keep it private: it holds her keys."
        } else {
            "Export written: exports/$name ($sizeLine, $count files). " +
                "It sits in Nova's private exports folder (the copy to your Downloads " +
                "did not land — the exports file stands) — share it somewhere safe, " +
                "and keep it private: it holds her keys."
        }

    /** The chat surface note after the zip stands. */
    fun downloadsSurfaceNote(published: Boolean, name: String, sizeLine: String): String =
        if (published) {
            "Export everything finished: $name ($sizeLine) — in her exports folder " +
                "and in your Downloads, ready to share from Settings › Data controls."
        } else {
            "Export everything finished: $name ($sizeLine) — in her exports folder " +
                "(the copy to your Downloads did not land — the exports file stands), " +
                "ready to share from Settings › Data controls."
        }

    /** The journal line for the publish outcome, either way. */
    fun downloadsJournalLine(published: Boolean, name: String, bytes: Long, count: Int, error: String): String =
        if (published) {
            "Everything export published to Downloads: $name ($bytes bytes, $count files)"
        } else {
            "Everything export Downloads copy did not land: $name ($bytes bytes, $count files) — $error; the exports file stands"
        }

    fun dateStr(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    fun stampStr(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    /** Already-compressed cargo rides STORED. */
    fun storedFor(name: String): Boolean {
        val n = name.lowercase(Locale.US)
        return n.endsWith(".zip") || n.endsWith(".jar") || n.endsWith(".png") ||
            n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".so") ||
            n.endsWith(".apk") || n.endsWith(".gz")
    }

    /**
     * The provider-keys file body: the two key NAMES she runs
     * on, values as read from the baked-key store at export
     * time. A slot this build did not bake reads "" and the
     * name still stands — the file's shape never changes.
     */
    fun keysJson(openrouter: String, elevenlabs: String): String =
        JSONObject()
            .put(KEYS_OPENROUTER, openrouter)
            .put(KEYS_ELEVENLABS, elevenlabs)
            .toString(2)

    /** First pass: stream one source once, filling its size,
     *  SHA-256 and CRC-32. Never holds the source in memory. */
    fun digest(src: Source) {
        val md = MessageDigest.getInstance("SHA-256")
        val crc = CRC32()
        var total = 0L
        src.open().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                crc.update(buf, 0, n)
                total += n
            }
        }
        src.size = total
        src.crc = crc.value
        src.sha256 = md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * The signed-in account's data sources: everything under
     * filesDir/nova_store EXCEPT another account's sealed
     * partition (accounts/<other-id>), plus the skill store
     * and local speech dirs. Zip paths ride under data/.
     */
    fun collectDataSources(filesDir: File, accountId: String): List<Source> {
        val out = mutableListOf<Source>()
        fun addTree(root: File, zipRoot: String, skip: (File) -> Boolean) {
            if (!root.exists()) return
            val files = try {
                root.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(root).path }.toList()
            } catch (e: Exception) {
                // BUILD 95: a data tree that cannot be walked
                // is a wall, not a quiet shortening of the
                // export — it records its hit on the export's
                // blocker, so an export that comes out missing
                // a tree never reads as whole in silence.
                NovaBlockerLog.programHit(
                    "export-failed", "export · collect data", "a data tree could not be walked: ${e.message ?: e.javaClass.simpleName}",
                    "collect the account's data", "that tree was left out of the export"
                )
                emptyList()
            }
            for (f in files) {
                if (skip(f)) continue
                val rel = f.relativeTo(root).path.replace('\\', '/')
                out.add(Source("$zipRoot/$rel", storedFor(f.name)) { f.inputStream() })
            }
        }
        val storeDir = File(filesDir, NovaStore.STORE_DIR)
        val accountsDir = File(storeDir, "accounts")
        addTree(storeDir, "data/${NovaStore.STORE_DIR}") { f ->
            // Sealed: a file under accounts/<id> rides only
            // when <id> is the signed-in account.
            val rel = try { f.relativeTo(storeDir).path.replace('\\', '/') } catch (e: Exception) { "" }
            if (!rel.startsWith("accounts/")) return@addTree false
            val owner = rel.removePrefix("accounts/").substringBefore('/')
            owner != accountId
        }
        if (accountsDir.exists() && accountId.isEmpty()) {
            // No signed-in account: no partition rides at all.
            out.removeAll { it.zipPath.startsWith("data/${NovaStore.STORE_DIR}/accounts/") }
        }
        addTree(File(filesDir, "skill-store"), "data/skill-store") { false }
        addTree(File(filesDir, "local-speech"), "data/local-speech") { false }
        return out.sortedBy { it.zipPath }
    }

    /** The carried set: every asset path the lister names,
     *  under carried/assets/. The lister is the AssetManager
     *  on device, a fixture directory in the host proof — the
     *  set is whatever she actually holds, never a hand list. */
    fun collectAssetSources(paths: List<String>, open: (String) -> InputStream): List<Source> =
        paths.sorted().map { p -> Source("carried/assets/$p", storedFor(p)) { open(p) } }

    /** The manifest body: the app's stamp, the scope in plain
     *  words, and every file (except the manifest itself —
     *  it cannot carry its own hash, and says so) with size
     *  + SHA-256. All sources must be digested first. */
    fun manifestText(stamp: Stamp, zipName: String, exportedAtMs: Long, entries: List<Source>): String {
        val sb = StringBuilder()
        sb.append("# Nova — Everything export\n\n")
        sb.append("- Package: ").append(stamp.packageName).append('\n')
        sb.append("- Version: ").append(stamp.versionName)
            .append(" (versionCode ").append(stamp.versionCode).append(")\n")
        sb.append("- Exported: ").append(stampStr(exportedAtMs)).append('\n')
        if (stamp.accountLabel.isNotEmpty()) {
            sb.append("- Account: ").append(stamp.accountLabel).append('\n')
        }
        sb.append("- Zip: ").append(zipName).append('\n')
        sb.append("\n## What this holds\n\n")
        sb.append("- data/ — the signed-in account's own world: her store whole (chats, sessions, memory, settings, blockers and the blocker log, goals), the Cabinet/vault, the journal, watchdog and snapshot logs, the rollback snapshots, attachments, her skill store and local speech data.\n")
        sb.append("- carried/assets/ — everything the build carries, as shipped: her full source code (nova-source.zip, the same source this build is made from), the framework bundles (indexes, CLI-Hub, the Linux payload), all documents and README files, the UI artwork.\n")
        sb.append("- keys/provider-keys.json — the provider keys she runs on (OpenRouter + ElevenLabs), in the clear, by the owner's order: this export is a safety copy, keep it private.\n")
        sb.append("\n## What this does not hold\n\n")
        sb.append("- Any other account's sealed partition — accounts are sealed; an export is the signed-in account's world only.\n")
        sb.append("- Her Linux working tree — it is derived on the phone from the carried payloads inside this export.\n")
        sb.append("- Her private exports folder — it holds exports, this one among them when it is shared from there.\n")
        sb.append("- The signing key — the app never holds it; it lives only in the workshop.\n")
        sb.append("\n## Files\n\n")
        for (e in entries) {
            sb.append("- `").append(e.zipPath).append("` — ").append(e.size)
                .append(" bytes — sha256 `").append(e.sha256).append("`\n")
        }
        sb.append("\nMANIFEST.md is the first entry in the zip and is not listed above: it cannot carry its own hash.\n")
        return sb.toString()
    }

    /**
     * Assemble the whole export into [out], streaming:
     * MANIFEST.md first, then the keys file, then [sources]
     * in the order given. Every source must already be
     * digested (the caller runs [digest] over all of them,
     * keys included). [onProgress] fires after each entry
     * lands: (entries done, entries total, zip path just
     * written). Returns the total entry count written.
     */
    fun buildZip(
        out: OutputStream,
        stamp: Stamp,
        zipName: String,
        exportedAtMs: Long,
        keys: Source,
        sources: List<Source>,
        onProgress: (done: Int, total: Int, path: String) -> Unit
    ): Int {
        val all = listOf(keys) + sources
        val manifest = manifestText(stamp, zipName, exportedAtMs, all)
            .toByteArray(Charsets.UTF_8)
        val total = all.size + 1
        var done = 0
        ZipOutputStream(out).use { zip ->
            fun writeEntry(name: String, stored: Boolean, size: Long, crc: Long, open: () -> InputStream) {
                val e = ZipEntry(name)
                e.time = exportedAtMs
                if (stored) {
                    e.method = ZipEntry.STORED
                    e.size = size
                    e.crc = crc
                } else {
                    e.method = ZipEntry.DEFLATED
                }
                zip.putNextEntry(e)
                open().use { input -> input.copyTo(zip, 64 * 1024) }
                zip.closeEntry()
                done++
                onProgress(done, total, name)
            }
            val mEntry = ZipEntry(MANIFEST_NAME)
            mEntry.time = exportedAtMs
            mEntry.method = ZipEntry.DEFLATED
            zip.putNextEntry(mEntry)
            zip.write(manifest)
            zip.closeEntry()
            done++
            onProgress(done, total, MANIFEST_NAME)
            writeEntry(keys.zipPath, keys.stored, keys.size, keys.crc) { keys.open() }
            for (s in sources) {
                writeEntry(s.zipPath, s.stored, s.size, s.crc) { s.open() }
            }
        }
        return done
    }
}

/**
 * The device glue: gathers the stamp, the account, the keys
 * and the asset set from the running app, then builds the
 * zip into her private exports folder on a background thread
 * (the house Thread idiom), reporting progress and the plain
 * outcome through [onStatus]. The finished file leaves by
 * the standing Share door on the Data controls page.
 */
object NovaExportAll {

    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    var statusLine: String = ""
        private set

    /** The last finished export's file name ("" until one
     *  lands) — the page's Share door renders on it, exactly
     *  like the recovery export's. */
    @Volatile
    var lastExportName: String = ""
        private set

    /** Every asset path she carries, recursively — the
     *  AssetManager's own census, so the carried set is what
     *  she actually holds by construction. */
    fun assetPaths(ctx: Context): List<String> {
        val out = mutableListOf<String>()
        fun walk(path: String) {
            val names = try {
                ctx.assets.list(path) ?: emptyArray()
            } catch (e: Exception) {
                // BUILD 95: an asset folder that cannot be
                // listed is a wall, not an empty folder — its
                // hit lands on the export's blocker.
                NovaBlockerLog.programHit(
                    "export-failed", "export · collect assets", "an asset folder could not be listed: ${e.message ?: e.javaClass.simpleName}",
                    "collect the carried assets", "that folder was left out of the export"
                )
                emptyArray<String>()
            }
            if (names.isEmpty()) {
                if (path.isNotEmpty()) out.add(path)
                return
            }
            for (n in names) walk(if (path.isEmpty()) n else "$path/$n")
        }
        walk("")
        return out
    }

    fun runExport(act: android.app.Activity, onStatus: () -> Unit) {
        if (running) return
        running = true
        statusLine = "Exporting everything — gathering what she holds…"
        onStatus()
        Thread {
            var failure: String? = null
            var doneName = ""
            var doneBytes = 0L
            var doneCount = 0
            try {
                val pi = act.packageManager.getPackageInfo(act.packageName, 0)
                @Suppress("DEPRECATION")
                val stamp = NovaExportAllCore.Stamp(
                    packageName = act.packageName,
                    versionName = pi.versionName ?: "",
                    versionCode = try { pi.longVersionCode.toInt() } catch (e: Exception) { pi.versionCode },
                    accountLabel = NovaAccounts.sessionAccount()?.optString("email", "") ?: ""
                )
                val now = System.currentTimeMillis()
                val name = NovaExportAllCore.zipName(stamp.versionName, NovaExportAllCore.dateStr(now))
                val accountId = NovaAccounts.sessionId()
                val keysBody = NovaExportAllCore.keysJson(
                    NovaBakedKeys.keyFor(NovaExportAllCore.KEYS_OPENROUTER),
                    NovaBakedKeys.keyFor(NovaExportAllCore.KEYS_ELEVENLABS)
                ).toByteArray(Charsets.UTF_8)
                val keys = NovaExportAllCore.Source(
                    NovaExportAllCore.KEYS_PATH, false
                ) { java.io.ByteArrayInputStream(keysBody) }
                val dataSources = NovaExportAllCore.collectDataSources(act.filesDir, accountId)
                val assetSources = NovaExportAllCore.collectAssetSources(assetPaths(act)) { p ->
                    act.assets.open(p)
                }
                val sources = dataSources + assetSources
                val all = listOf(keys) + sources
                var d = 0
                for (s in all) {
                    NovaExportAllCore.digest(s)
                    d++
                    if (d % 25 == 0 || d == all.size) {
                        statusLine = "Exporting everything — reading what she holds ($d of ${all.size} files)…"
                        act.runOnUiThread { onStatus() }
                    }
                }
                val dir = File(act.filesDir, "exports")
                dir.mkdirs()
                val tmp = File(dir, "$name.tmp")
                val target = File(dir, name)
                tmp.outputStream().buffered().use { out ->
                    doneCount = NovaExportAllCore.buildZip(out, stamp, name, now, keys, sources) { done, total, _ ->
                        if (done % 25 == 0 || done == total) {
                            statusLine = "Exporting everything — writing the zip ($done of $total files)…"
                            act.runOnUiThread { onStatus() }
                        }
                    }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                doneName = name
                doneBytes = target.length()
                lastExportName = name
                NovaJournal.logAction(
                    "Everything export written to exports/$name ($doneBytes bytes, $doneCount files)",
                    "done"
                )
                // vc211 §A (owner order, 2026-11-30): the
                // export also REACHES his Downloads, by the
                // standing MediaStore road (publishZipToDownloads
                // below). The publish leg never fails the
                // export: either outcome is journalled, and the
                // status line + chat note tell the truth both
                // ways (the core's downloads lines).
                var published = false
                var publishError = ""
                try {
                    publishZipToDownloads(act, target, name)
                    published = true
                } catch (e: Exception) {
                    publishError = e.message ?: "unknown error"
                }
                NovaJournal.logAction(
                    NovaExportAllCore.downloadsJournalLine(published, name, doneBytes, doneCount, publishError),
                    if (published) "done" else "failed"
                )
                statusLine = NovaExportAllCore.downloadsStatusLine(
                    published, name, NovaArchive.sizeLine(doneBytes), doneCount
                )
                NovaChat.surfaceNote(
                    NovaExportAllCore.downloadsSurfaceNote(published, name, NovaArchive.sizeLine(doneBytes))
                )
            } catch (e: Exception) {
                failure = e.message ?: "unknown error"
                NovaJournal.logAction("Everything export failed: $failure — nothing was written.", "failed")
                // BUILD 95: the failed export records its hit
                // on its own blocker through the program seam.
                NovaBlockerLog.programHit(
                    "export-failed", "export · run", failure,
                    "export everything", "the export did not finish"
                )
                statusLine = "Export failed: $failure — nothing was written."
                NovaChat.surfaceNote("Export everything failed: $failure — nothing was written.")
            } finally {
                running = false
                act.runOnUiThread { onStatus() }
            }
        }.start()
    }

    /**
     * vc211 §A: publish the finished Everything zip into the
     * owner's public Downloads — NovaChatExport.saveBytes'
     * MediaStore IS_PENDING dance on the MediaStore.Files
     * collection (API 29+), streamed from the exports file so
     * the zip is never held in memory. Below API 29 the public
     * Downloads folder is written directly, refusing honestly
     * in saveBytes' wording without the storage permission.
     * Returns the locator (MediaStore uri / file path). Throws
     * on any failure — the caller keeps the export itself
     * standing and names the miss.
     *
     * vc212 §VERIFY (owner report 2026-12-01: the Everything
     * export "produced NOTHING in my Downloads"): the shipped
     * dance never CHECKED its publish step — cr.update's row
     * count went unread, so a media store that accepted the
     * insert and the bytes but would not clear IS_PENDING
     * (or cleared it onto an entry of the wrong size) still
     * read as published=true, the status line claimed the
     * file stood in his Downloads, and the entry sat pending
     * forever — invisible in Downloads, exactly his report.
     * The publish is now VERIFIED before it is believed: the
     * IS_PENDING-clearing update must report exactly one row,
     * and the published entry's size is read back and must
     * equal the exports file's. Either miss deletes the entry
     * and throws, so the status line's claim is true or the
     * failure is named — never a success-shaped silence.
     * (NovaChatExport.saveBytes carries the same unchecked
     * shape on the chat-save road; it is a different leg and
     * is named in the vc212 freeze report, not changed here.)
     */
    private fun publishZipToDownloads(act: android.app.Activity, src: File, name: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val cr = act.contentResolver
            val cv = ContentValues()
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val collection = MediaStore.Files.getContentUri("external")
            val uri = cr.insert(collection, cv)
                ?: throw IOException("Android's media store refused the file")
            try {
                val out = cr.openOutputStream(uri)
                    ?: throw IOException("no output stream for the media store entry")
                out.use { o ->
                    FileInputStream(src).use { input -> input.copyTo(o) }
                    o.flush()
                }
                val done = ContentValues()
                done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                // vc212 §VERIFY: the publish must be proven,
                // not assumed (see this function's doc) — the
                // update's row count and a size read-back.
                val updated = cr.update(uri, done, null, null)
                if (updated != 1) {
                    throw IOException("the media store would not publish the file (its publish step updated $updated rows)")
                }
                var publishedSize = -1L
                cr.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) publishedSize = c.getLong(0)
                }
                if (publishedSize != src.length()) {
                    throw IOException("the published copy reads back at $publishedSize bytes against the export's ${src.length()} — not the same file")
                }
                return uri.toString()
            } catch (e: Exception) {
                try {
                    cr.delete(uri, null, null)
                } catch (ignored: Exception) {
                }
                throw IOException(e.message)
            }
        }
        @Suppress("DEPRECATION")
        if (act.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw IOException(
                "On this Android version, saving to Downloads needs the storage " +
                    "permission, which Nova does not have — nothing was published."
            )
        }
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            ?: throw IOException("This device has no Downloads folder.")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, name)
        FileInputStream(src).use { input ->
            FileOutputStream(file).use { o -> input.copyTo(o) }
        }
        return file.absolutePath
    }
}
