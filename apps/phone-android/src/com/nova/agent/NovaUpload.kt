package com.nova.agent

import android.content.Intent
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * vc213 §UPLOAD — the "Upload to Nova" door (Settings › Data).
 *
 * The owner's sentence is the whole design (2026-12-01
 * 09:50 EST): "upload what you pick, and she files each
 * piece to its home." His routing, given in his own words
 * (09:54 EST): "Her source → her workshop intake, and
 * data — change it this way." So:
 *
 *  - DATA (a zip carrying files for her data stores)
 *    files into her data stores, file by file — never a
 *    whole-store wipe.
 *  - HER SOURCE (her source bundle's shape, a project
 *    tree, loose code) files to her source workshop's
 *    intake.
 *  - A VAULT NOTE (.md, loose or zipped) files into her
 *    vault as HIS entry — his hand outranks, un-cullable.
 *  - An EVERYTHING EXPORT is not filed piecemeal at all:
 *    it is handed to the §RESTORE door, and the replace
 *    happens only through that door's own confirm (the
 *    confirm is his).
 *  - An APP PACKAGE (.apk) installs for real: handed
 *    to Android's system installer, his confirm in the
 *    system dialog (his widening, 09:55 EST).
 *  - Anything whose home is not decidable from what it
 *    is — documents, images, unknown shapes — goes to
 *    her in-hand holding (119 §B: the
 *    attachments store + the cabinet's in-hand registry),
 *    and the status says plainly that she is holding it
 *    and where.
 *
 * The door is MANUAL only — his data-load rule
 * (2026-12-01): data enters Nova only by his upload, by
 * hand; nothing in this file runs on any timer, boot, or
 * trigger. And the door takes WHATEVER he picks (his
 * widening, 09:55 EST: "I can upload whatever pieces I
 * want it will take it ok and install it ok — that's
 * how I want my app"): every whole piece is taken and
 * installed to its home, and an APP PACKAGE installs
 * for real — handed to Android's system installer, his
 * confirm in the system dialog. His pick + this door's
 * filing/install IS his word for that piece; the
 * three-levels RUN rule does not guard this door (it
 * stands untouched for things she pulls on her own —
 * repos, links). The only refusals left are BROKEN
 * files: a corrupt zip, a file that cannot be read, a
 * zip carrying a path that escapes her tree (it cannot
 * be installed safely) — plain line, zero writes for
 * that file, the rest still file.
 *
 * The end status is one plain line per picked file —
 * what it was judged to be and where it was filed, or
 * the plain refusal (a corrupt zip, an escaping path —
 * zero writes for that file; the other picks still
 * file). Every filing is journaled (her records-at-birth
 * road).
 */
object NovaUploadCore {

    enum class Home { RESTORE, DATA, VAULT, SOURCE, INSTALL, IN_HAND, REFUSED }

    data class Verdict(
        val home: Home,
        val why: String,
        val dataFiles: Int = 0,
        val noteFiles: Int = 0,
        val codeFiles: Int = 0
    )

    /** Loose-file code extensions: a loose file with one
     *  of these is her source's kind (code), filed to the
     *  workshop intake like a source bundle. */
    val CODE_EXTS = setOf(
        "kt", "java", "py", "js", "ts", "sh", "c", "h",
        "cpp", "cc", "hpp", "rb", "go", "rs", "swift"
    )

    /** A vault note's read ceiling: a note is text; a body
     *  past this is not filed as a note (named, skipped). */
    const val NOTE_READ_CAP = 10_000_000L

    fun extOf(name: String): String =
        name.substringAfterLast('/', name).substringAfterLast('.', "").lowercase()

    /** Zip-ness by the file's own magic, never its name. */
    fun isZipFile(f: File): Boolean = try {
        FileInputStream(f).use { ins ->
            val b = ByteArray(4)
            var n = 0
            while (n < 4) {
                val r = ins.read(b, n, 4 - n)
                if (r < 0) break
                n += r
            }
            n >= 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() &&
                (b[2] == 3.toByte() || b[2] == 5.toByte() || b[2] == 7.toByte())
        }
    } catch (e: Exception) {
        false
    }

    /**
     * THE CLASSIFICATION, pure over the held pick: what
     * the piece IS decides the home it already has. Reads
     * names and shapes only — classification never writes.
     */
    fun classify(held: File, name: String): Verdict {
        if (!isZipFile(held)) {
            return when {
                extOf(name) == "md" ->
                    Verdict(Home.VAULT, "a vault note", noteFiles = 1)
                extOf(name) in CODE_EXTS ->
                    Verdict(Home.SOURCE, "her source (a loose code file)", codeFiles = 1)
                extOf(name) == "zip" ->
                    Verdict(Home.REFUSED, "that file is named as a zip but could not be read as one — nothing was filed")
                extOf(name) == "apk" ->
                    Verdict(Home.REFUSED, "that file is named as an app package but could not be read as one — nothing was installed")
                else ->
                    Verdict(Home.IN_HAND, "a file with no other home in her layout")
            }
        }
        val zf = try {
            ZipFile(held)
        } catch (e: Exception) {
            return Verdict(Home.REFUSED, "that zip could not be read (${e.message ?: "not a zip"}) — nothing was filed")
        }
        zf.use {
            val files = mutableListOf<String>()
            val en = it.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                val rel = NovaRestoreAllCore.safeRel(e.name)
                    ?: return Verdict(Home.REFUSED, "that zip carries a path that escapes its own tree (${e.name}) — nothing was filed")
                if (!e.isDirectory && rel.isNotEmpty()) files.add(rel)
            }
            if (files.isEmpty()) return Verdict(Home.IN_HAND, "an empty zip")
            // An Everything export is the restore door's,
            // whole — never filed piecemeal.
            if (NovaRestoreAllCore.inspect(held).valid) {
                return Verdict(Home.RESTORE, "an Everything export")
            }
            val dataCount = files.count { f -> dataTarget(f) != null }
            if (dataCount > 0) {
                return Verdict(Home.DATA, "data for her stores", dataFiles = dataCount)
            }
            val apkShaped = files.any { f -> f == "AndroidManifest.xml" } &&
                files.any { f -> f.substringAfterLast('/') == "classes.dex" }
            if (apkShaped || extOf(name) == "apk") {
                return Verdict(Home.INSTALL, "an app package")
            }
            val codeCount = files.count { f -> extOf(f) in CODE_EXTS }
            if (isSourceShaped(files, codeCount)) {
                return Verdict(Home.SOURCE, "her source", codeFiles = codeCount)
            }
            if (files.all { f -> extOf(f) == "md" }) {
                return Verdict(Home.VAULT, "vault notes", noteFiles = files.size)
            }
            return Verdict(Home.IN_HAND, "a zip with no other home in her layout")
        }
    }

    /** Her source's shape: the carried bundle's own form
     *  (source/… entries of code), or a project tree
     *  (src/… / project/… / a manifest beside code). */
    fun isSourceShaped(files: List<String>, codeCount: Int): Boolean {
        if (codeCount == 0) return false
        if (files.any { it.startsWith("source/") && extOf(it) in CODE_EXTS }) return true
        val hasSrcTree = files.any {
            it.startsWith("src/") || it.contains("/src/") || it.startsWith("project/")
        }
        val hasManifest = files.any { it.substringAfterLast('/') == "AndroidManifest.xml" }
        return codeCount >= 2 && (hasSrcTree || hasManifest)
    }

    /**
     * Where one zip entry belongs in her data: its path
     * under a known data root (nova_store / skill-store /
     * local-speech), with or without the export's data/
     * prefix. Null when the entry is not store data.
     */
    fun dataTarget(rel: String): String? {
        val stripped = if (rel.startsWith("data/")) rel.removePrefix("data/") else rel
        val parts = stripped.split('/')
        if (parts.size < 2) return null
        return if (parts[0] in NovaRestoreAllCore.KNOWN_DATA_ROOTS) stripped else null
    }

    /**
     * File a data pick: every entry that belongs to a
     * store is streamed to filesDir/<root>/… — file-level
     * place, the same path overwritten, never a wipe.
     * Entries that are not store data are not placed.
     * Returns the placed paths (filesDir-relative).
     */
    fun fileDataPieces(zipFile: File, filesDir: File): List<String> {
        val placed = mutableListOf<String>()
        ZipFile(zipFile).use { zf ->
            val en = zf.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory) continue
                val rel = NovaRestoreAllCore.safeRel(e.name) ?: continue
                val target = dataTarget(rel) ?: continue
                val out = File(filesDir, target)
                out.parentFile?.mkdirs()
                zf.getInputStream(e).use { input ->
                    FileOutputStream(out).use { o -> input.copyTo(o) }
                }
                placed.add(target)
            }
        }
        return placed
    }

    /** Bounded read: the whole stream, or null when it
     *  runs past [cap] (the §OOM discipline — never a
     *  whole-body hold past the named ceiling). */
    fun readBounded(input: InputStream, cap: Long): ByteArray? {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) return null
            baos.write(buf, 0, n)
        }
        return baos.toByteArray()
    }

    data class Notes(val bodies: List<Pair<String, String>>, val skipped: Int)

    /** The .md bodies a zip carries, each read bounded;
     *  an over-ceiling note is counted skipped, not read. */
    fun noteBodies(zipFile: File): Notes {
        val bodies = mutableListOf<Pair<String, String>>()
        var skipped = 0
        ZipFile(zipFile).use { zf ->
            val en = zf.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory) continue
                val rel = NovaRestoreAllCore.safeRel(e.name) ?: continue
                if (extOf(rel) != "md") continue
                val bytes = zf.getInputStream(e).use { readBounded(it, NOTE_READ_CAP) }
                if (bytes == null) {
                    skipped++
                } else {
                    bodies.add(rel to bytes.toString(Charsets.UTF_8))
                }
            }
        }
        return Notes(bodies, skipped)
    }

    /** A loose note's body, bounded the same way. */
    fun noteBody(file: File): String? =
        FileInputStream(file).use { readBounded(it, NOTE_READ_CAP) }?.toString(Charsets.UTF_8)

    /** A leading YAML frontmatter block comes off — the
     *  vault renders the note's own props at filing. */
    fun stripFrontmatter(text: String): String {
        val t = text.replace("\r\n", "\n")
        if (!t.startsWith("---\n")) return text
        val close = t.indexOf("\n---", 4)
        if (close < 0) return text
        val after = t.substring(close + 4)
        return after.removePrefix("\n")
    }

    /** A note's label: its first "# " heading, else the
     *  file's own name without the .md. */
    fun noteLabel(entryName: String, body: String): String {
        for (line in body.lineSequence()) {
            val s = line.trim()
            if (s.startsWith("# ")) return s.removePrefix("# ").trim().take(120)
            if (s.isNotEmpty()) break
        }
        return entryName.substringAfterLast('/').removeSuffix(".md").ifEmpty { "Uploaded note" }
    }

    /** The install staging the standing installer road
     *  uses (NovaBridge.installApk / the chat install
     *  door): the package copied to exports/nova-install
     *  .apk, the one name her file provider serves to the
     *  system installer. Returns the staged file. */
    fun installStage(held: File, exportsDir: File): File {
        exportsDir.mkdirs()
        val dst = File(exportsDir, "nova-install.apk")
        FileInputStream(held).use { input ->
            FileOutputStream(dst).use { out -> input.copyTo(out) }
        }
        return dst
    }

    /**
     * Unpack a source pick into the workshop intake: the
     * bundle's source/ prefix re-roots (her extraction
     * leg's own rule), every other safe path stands as it
     * is. Streamed entry by entry. Returns the written
     * paths (intake-relative).
     */
    fun extractSource(zipFile: File, destDir: File): List<String> {
        val written = mutableListOf<String>()
        ZipFile(zipFile).use { zf ->
            val en = zf.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory) continue
                val rel = NovaRestoreAllCore.safeRel(e.name) ?: continue
                val target = if (rel.startsWith("source/")) rel.removePrefix("source/") else rel
                if (target.isEmpty()) continue
                val out = File(destDir, target)
                out.parentFile?.mkdirs()
                zf.getInputStream(e).use { input ->
                    FileOutputStream(out).use { o -> input.copyTo(o) }
                }
                written.add(target)
            }
        }
        return written
    }
}

/**
 * The device glue for §UPLOAD: the picks' holding, the
 * filing per verdict, the journal, and the status the
 * Data page renders (the NovaRestoreAll pattern).
 */
object NovaUpload {

    @Volatile
    var statusText: String = ""

    @Volatile
    var running: Boolean = false

    /** Her source workshop's intake side (his routing,
     *  2026-12-01 09:54 EST): a holding folder in her
     *  Linux home beside the work copy, where picked
     *  source lands for the workshop. */
    fun sourceIntakeDir(act: android.app.Activity): File =
        File(NovaLinux.homeDir(act), "nova-source-intake")

    /**
     * The picks landed (NovaMainActivity's result leg):
     * each is copied into the upload holding folder
     * (streamed — a payload-class pick never attempts a
     * whole-body hold), classified from the held copy,
     * filed to its home, and named on the status. One
     * pick's refusal never takes the others down.
     */
    fun onPicked(act: android.app.Activity, uris: List<Uri>) {
        if (running) return
        running = true
        Thread {
            val lines = mutableListOf<String>()
            try {
                val holdDir = File(act.filesDir, "upload-incoming")
                holdDir.mkdirs()
                var n = 0
                for (uri in uris) {
                    n++
                    val name = queryPickedName(act, uri) ?: "picked-file-$n"
                    val held = File(holdDir, "pick-$n")
                    try {
                        val input = act.contentResolver.openInputStream(uri)
                            ?: throw IOException("the picker gave no readable stream for it")
                        input.use { ins ->
                            FileOutputStream(held).use { out -> ins.copyTo(out) }
                        }
                        lines.add(fileOne(act, held, name))
                    } catch (e: Exception) {
                        lines.add("Not filed: $name could not be read (${e.message ?: "unknown error"}) — nothing was filed from it.")
                        try {
                            NovaJournal.write("upload", "refused", "$name could not be read: ${e.message ?: "unknown error"} — nothing filed.")
                        } catch (je: Exception) {
                        }
                    } finally {
                        try {
                            held.delete()
                        } catch (e: Exception) {
                        }
                    }
                }
                try {
                    NovaJournal.write(
                        "upload", "filing",
                        "${lines.size} picked file(s) filed through the upload door: " + lines.joinToString(" · ")
                    )
                } catch (e: Exception) {
                }
            } catch (e: Exception) {
                lines.add("Upload stopped: ${e.message ?: "unknown error"} — the files named above stand as filed; nothing else was touched.")
            }
            statusText = lines.joinToString("\n")
            running = false
            act.runOnUiThread { (act as? NovaMainActivity)?.show("setpage", "datacontrols") }
        }.start()
    }

    private fun queryPickedName(act: android.app.Activity, uri: Uri): String? {
        return try {
            act.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** File one held pick to its home; returns its one
     *  plain status line. */
    private fun fileOne(act: android.app.Activity, held: File, name: String): String {
        val v = NovaUploadCore.classify(held, name)
        return when (v.home) {
            NovaUploadCore.Home.REFUSED -> {
                NovaJournal.write("upload", "refused", "$name — ${v.why}")
                "Not filed: $name — ${v.why}."
            }
            NovaUploadCore.Home.RESTORE -> {
                if (NovaRestoreAll.armFromHeld(act, held, name)) {
                    "$name — an Everything export: handed to the restore card on this page. Nothing is replaced until you tap \u201CYes, replace everything\u201D there."
                } else {
                    "Not filed: $name looked like an Everything export, but the restore door refused it — nothing was changed."
                }
            }
            NovaUploadCore.Home.DATA -> {
                val placed = NovaUploadCore.fileDataPieces(held, act.filesDir)
                for (p in placed) {
                    NovaJournal.write("upload", "data-piece", "$name: $p filed to her ${p.substringBefore('/')} store")
                }
                val roots = placed.map { it.substringBefore('/') }.distinct()
                "$name — data for her stores: ${placed.size} file(s) filed into ${roots.joinToString(", ")}."
            }
            NovaUploadCore.Home.VAULT -> {
                val (filed, skipped) = fileVaultNotes(act, held, name, v)
                val skipBit = if (skipped > 0) " $skipped note(s) were too large or empty and were not filed." else ""
                "$name — ${v.why}: $filed note(s) filed into her vault's library as your entries.$skipBit"
            }
            NovaUploadCore.Home.SOURCE -> {
                val dest = sourceIntakeDir(act)
                dest.mkdirs()
                val count = if (NovaUploadCore.isZipFile(held)) {
                    NovaUploadCore.extractSource(held, dest).size
                } else {
                    held.copyTo(File(dest, name), overwrite = true)
                    1
                }
                NovaJournal.write("upload", "source", "$name: $count source file(s) filed to her source workshop's intake (~/nova-source-intake)")
                "$name — her source: $count file(s) filed to her source workshop's intake."
            }
            NovaUploadCore.Home.INSTALL -> installPicked(act, held, name)
            NovaUploadCore.Home.IN_HAND -> {
                val rec = FileInputStream(held).use { ins ->
                    NovaAttach.receiptFromStream(name, "", ins, held.length(), NovaAttach.attachmentsDir())
                }
                if (rec.optBoolean("stored", false)) {
                    NovaAttach.registerReceipts(listOf(rec))
                    "$name — ${v.why}: she is holding it in her in-hand holding (${NovaInHandFiles.cabinetAddress(rec.optString("id", ""))})."
                } else {
                    "Not filed: $name could not be held (${rec.optString("readError", "her storage was not ready")}) — nothing was filed."
                }
            }
        }
    }

    /**
     * Install an app-package pick for real, on the
     * standing installer road (NovaBridge.installApk's
     * discipline, mirrored): the file is checked as a
     * real app package before the installer ever sees
     * it, staged as exports/nova-install.apk behind her
     * file provider, and handed to Android's installer —
     * the system's own dialog is his confirm. A package
     * Android cannot read is a broken file: plain line,
     * nothing installed.
     */
    private fun installPicked(act: android.app.Activity, held: File, name: String): String {
        val pi = try {
            act.packageManager.getPackageArchiveInfo(held.absolutePath, 0)
        } catch (e: Exception) {
            null
        } ?: return "Not installed: $name is not a valid Android app package — nothing was installed."
        return try {
            val staged = NovaUploadCore.installStage(held, File(act.filesDir, "exports"))
            val uri = Uri.parse("content://" + NovaFileProvider.AUTHORITY + "/" + staged.name)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, "application/vnd.android.package-archive")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            act.startActivity(i)
            NovaJournal.write(
                "upload", "install",
                "$name: app package ${pi.packageName} handed to Android's installer from the upload door — the install confirm is his in the system dialog"
            )
            "$name — an app package (${pi.packageName}): Android's installer is open — the install confirm is yours in the system dialog."
        } catch (e: Exception) {
            "Not installed: opening the installer for $name failed (${e.message ?: "unknown error"}) — nothing was installed."
        }
    }

    /**
     * File a pick's notes into her vault's library as HIS
     * entries (source "owner:upload-door" — the standing
     * convention by which the cabinet index knows his
     * hand, so the cull guard protects them). Returns
     * filed to skipped.
     */
    private fun fileVaultNotes(
        act: android.app.Activity, held: File, name: String, v: NovaUploadCore.Verdict
    ): Pair<Int, Int> {
        val storeDir = File(act.filesDir, NovaStore.STORE_DIR)
        val bodies: List<Pair<String, String>>
        var skipped = 0
        if (NovaUploadCore.isZipFile(held)) {
            val nb = NovaUploadCore.noteBodies(held)
            bodies = nb.bodies
            skipped = nb.skipped
        } else {
            val b = NovaUploadCore.noteBody(held)
            if (b == null) return 0 to 1
            bodies = listOf(name to b)
        }
        val state = NovaVaultNotes.stateJson(storeDir)
        var filed = 0
        val now = System.currentTimeMillis()
        for ((entryName, raw) in bodies) {
            val body = NovaUploadCore.stripFrontmatter(raw).trim()
            if (body.isEmpty()) {
                skipped++
                continue
            }
            val label = NovaUploadCore.noteLabel(entryName, body)
            val id = "upload-" + NovaMemoryVault.slugOf(label) + "-" + NovaVaultNotes.sha(body).take(10)
            val r = NovaVaultNotes.fileNote(
                storeDir, state, "cabinetLibrary", "library", "", id, "library",
                label, label, "", "owner:upload-door", body, now
            )
            filed++
            NovaJournal.write("upload", "vault-note", "$name: note \u201C$label\u201D filed into her vault's library as his entry (${r.relPath})")
        }
        NovaVaultNotes.saveStateJson(storeDir, state)
        try {
            NovaMemoryVault.refreshIndex(storeDir)
        } catch (e: Exception) {
        }
        return filed to skipped
    }
}
