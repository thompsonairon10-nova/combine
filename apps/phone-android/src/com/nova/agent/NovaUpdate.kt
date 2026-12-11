package com.nova.agent

import android.content.Context
import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * NovaUpdate — her own update road (defect 9, preparation lane
 * 2026-11-23; DESIGN.md in the lane).
 *
 * WHY THIS FILE EXISTS: her updates used to arrive through Chrome,
 * and Chrome's downloads are sealed inside Chrome's private storage
 * where no other app can reach them — ~1.16 GB of her own update
 * files stranded there, unreachable and undeletable by her. This
 * file is the road that replaces that: she fetches her update
 * HERSELF (the shipped NovaBigDownload engine), stages it in SHARED
 * storage she can reach and re-read (Download/Nova-Updates/), has it
 * judged before anything proceeds (bytes + checksum read back from
 * the staged file itself; the archive must be her own package and
 * NEWER than what is installed), offers it to the system installer
 * through the shipped door's discipline, and — once the install is
 * KNOWN to have landed, at the next start's reconcile — deletes the
 * staged file and fills the road-proof done-marker. The marker is
 * filled at verify time and nowhere else; it is also the key that
 * unlocks the Chrome cleanup leg (NovaUpdateCore.cleanupUnlocked),
 * so the cleanup can never run before the road has proven itself.
 *
 * Shape, per the house: [NovaUpdateCore] is pure (no Android
 * imports — the fixture drives it with fakes); [NovaUpdate] is the
 * thin glue that runs the engine, reads live package state, fires
 * the installer and journals. The glue never throws to a caller.
 */
object NovaUpdateCore {

    const val OWN_PACKAGE: String = "com.nova.agent"

    /** The shared staging folder's name under public Downloads. */
    const val STAGING_DIR_NAME: String = "Nova-Updates"

    /** Her update files' name scope — the Chrome cleanup leg deletes
     *  ONLY entries matching this scope (DESIGN §3.2). */
    fun isHerUpdateFileName(name: String): Boolean {
        val n = name.trim()
        return n.endsWith(".apk", ignoreCase = true) &&
            (n.startsWith("Nova-v") || n.startsWith("Nova-"))
    }

    data class Staged(
        val fileName: String,
        val versionCode: Int,
        val versionName: String,
        val sha256: String,
        val bytes: Long,
        val url: String,
        val stagedAtMs: Long
    )

    data class RoadProof(val versionCode: Int, val verifiedAtMs: Long)

    data class Ledger(
        val staged: Staged? = null,
        val installOfferedAtMs: Long = 0L,
        val roadProof: RoadProof? = null,
        val lastOutcome: String = ""
    )

    // ---------------------------------------------------------------
    // Ledger JSON (the core owns the shape; the glue owns the file)
    // ---------------------------------------------------------------

    fun ledgerToJson(l: Ledger): JSONObject {
        val o = JSONObject()
        val s = l.staged
        if (s == null) {
            o.put("staged", JSONObject.NULL)
        } else {
            o.put("staged", JSONObject()
                .put("fileName", s.fileName)
                .put("versionCode", s.versionCode)
                .put("versionName", s.versionName)
                .put("sha256", s.sha256)
                .put("bytes", s.bytes)
                .put("url", s.url)
                .put("stagedAtMs", s.stagedAtMs))
        }
        o.put("installOfferedAtMs", l.installOfferedAtMs)
        val p = l.roadProof
        if (p == null) {
            o.put("roadProof", JSONObject.NULL)
        } else {
            o.put("roadProof", JSONObject()
                .put("versionCode", p.versionCode)
                .put("verifiedAtMs", p.verifiedAtMs))
        }
        o.put("lastOutcome", l.lastOutcome)
        return o
    }

    fun ledgerFromJson(o: JSONObject?): Ledger {
        if (o == null) return Ledger()
        val so = o.optJSONObject("staged")
        val staged = if (so == null) null else Staged(
            so.optString("fileName", ""),
            so.optInt("versionCode", -1),
            so.optString("versionName", ""),
            so.optString("sha256", ""),
            so.optLong("bytes", -1L),
            so.optString("url", ""),
            so.optLong("stagedAtMs", 0L)
        )
        val po = o.optJSONObject("roadProof")
        val proof = if (po == null) null else RoadProof(
            po.optInt("versionCode", -1),
            po.optLong("verifiedAtMs", 0L)
        )
        return Ledger(
            staged = staged,
            installOfferedAtMs = o.optLong("installOfferedAtMs", 0L),
            roadProof = proof,
            lastOutcome = o.optString("lastOutcome", "")
        )
    }

    // ---------------------------------------------------------------
    // The judge — a staged file is kept only if it is hers and newer
    // ---------------------------------------------------------------

    enum class Judge { OK, WRONG_PACKAGE, NOT_NEWER, WRONG_SIGNER, UNREADABLE }

    fun judgeStaged(
        installedVc: Int,
        stagedPackage: String?,
        stagedVc: Int,
        installedSignerSha256: String?,
        stagedSignerSha256: String?
    ): Judge {
        if (stagedPackage.isNullOrEmpty() || stagedVc < 0) return Judge.UNREADABLE
        if (stagedPackage != OWN_PACKAGE) return Judge.WRONG_PACKAGE
        if (stagedVc <= installedVc) return Judge.NOT_NEWER
        if (installedSignerSha256.isNullOrBlank() || stagedSignerSha256.isNullOrBlank()) return Judge.UNREADABLE
        if (!installedSignerSha256.equals(stagedSignerSha256, ignoreCase = true)) return Judge.WRONG_SIGNER
        return Judge.OK
    }

    fun judgeRefusal(j: Judge, stagedVc: Int, installedVc: Int): String = when (j) {
        Judge.OK -> ""
        Judge.WRONG_PACKAGE ->
            "That file is not a Nova update — its package is not mine, so I deleted it from staging and will not offer it to the installer."
        Judge.NOT_NEWER ->
            "That file is not newer than what you already have (it is version $stagedVc, you are running $installedVc), so it could never install — I deleted it from staging rather than leave it parked."
        Judge.WRONG_SIGNER ->
            "That APK is not signed by the same certificate as this installed Nova, so it cannot safely update this app. I deleted it from staging and will not offer it to the installer."
        Judge.UNREADABLE ->
            "That file's package, version, or signing certificate could not be read, so I deleted it from staging and will not offer it to the installer."
    }

    // ---------------------------------------------------------------
    // Transitions — every ledger change happens here, nowhere else
    // ---------------------------------------------------------------

    enum class Act { DELETE_STAGED, DELETE_INSTALL_COPY }

    /** A new fetch begins by clearing the slot: any previously staged
     *  file is deleted first (supersede-at-start), so a failure from
     *  here leaves staging empty — nothing behind, by construction. */
    fun beginFetch(l: Ledger): Pair<List<Act>, Ledger> {
        val acts = if (l.staged != null) listOf(Act.DELETE_STAGED, Act.DELETE_INSTALL_COPY) else emptyList()
        return acts to l.copy(
            staged = null, installOfferedAtMs = 0L,
            lastOutcome = if (acts.isEmpty()) "fetch started" else "fetch started — the previously staged update was removed to make room"
        )
    }

    /** A judged, verified file takes the slot. */
    fun onStaged(l: Ledger, s: Staged): Ledger =
        l.copy(staged = s, installOfferedAtMs = 0L,
            lastOutcome = "staged ${s.fileName} (version ${s.versionCode}) in shared staging, verified from the staged file itself")

    /** The installer was offered (the owner's confirm tap is his). */
    fun onInstallOffered(l: Ledger, nowMs: Long): Ledger =
        l.copy(installOfferedAtMs = nowMs,
            lastOutcome = "the system installer was opened for the staged update — the install tap is the owner's")

    /** A terminal fetch failure: the slot is already empty (beginFetch
     *  cleared it); the glue deletes the engine's partial + meta, so a
     *  failed fetch leaves nothing behind anywhere. */
    fun onFetchFailed(l: Ledger, reason: String): Ledger =
        l.copy(staged = null, installOfferedAtMs = 0L,
            lastOutcome = "the update fetch failed and left nothing behind: $reason")

    /** The owner's cancel: the staged file leaves by his word. */
    fun onCancel(l: Ledger): Pair<List<Act>, Ledger> =
        listOf(Act.DELETE_STAGED, Act.DELETE_INSTALL_COPY) to l.copy(
            staged = null, installOfferedAtMs = 0L,
            lastOutcome = "the staged update was deleted on the owner's word")

    // ---------------------------------------------------------------
    // Reconcile — the ONLY writer of the road-proof done-marker
    // ---------------------------------------------------------------

    enum class ReconcileAct { DELETE_STAGED, DELETE_INSTALL_COPY, MARK_ROAD_PROOF, CLEAR_STAGED, NOTE_PENDING }

    /**
     * Run at a start, over (installed versionCode, ledger, now).
     * The install is KNOWN only here: her process was replaced, and
     * the new start reads a versionCode at or past the staged one.
     * MARK_ROAD_PROOF is emitted only on that evidence, with
     * verifiedAt = now — verify time, never pre-marked.
     */
    fun reconcile(installedVc: Int, l: Ledger, nowMs: Long): Pair<List<ReconcileAct>, Ledger> {
        val s = l.staged ?: return emptyList<ReconcileAct>() to l
        if (installedVc >= s.versionCode) {
            val proof = RoadProof(s.versionCode, nowMs)
            return listOf(
                ReconcileAct.DELETE_STAGED, ReconcileAct.DELETE_INSTALL_COPY,
                ReconcileAct.MARK_ROAD_PROOF, ReconcileAct.CLEAR_STAGED
            ) to l.copy(
                staged = null, installOfferedAtMs = 0L, roadProof = proof,
                lastOutcome = "the staged update (version ${s.versionCode}) is installed — verified at this start; the staged file was deleted and the road is proven"
            )
        }
        return listOf(ReconcileAct.NOTE_PENDING) to l.copy(
            lastOutcome = "a verified update (version ${s.versionCode}) is staged and waiting — it has not been installed yet"
        )
    }

    // ---------------------------------------------------------------
    // The cleanup leg's key + its drive goals (DESIGN §3)
    // ---------------------------------------------------------------

    /** The Chrome cleanup leg unlocks ONLY behind a proven road. */
    fun cleanupUnlocked(l: Ledger): Boolean = l.roadProof != null

    fun cleanupRefusal(l: Ledger): String =
        "I won't clean Chrome's downloads yet: my own update road has not proven itself on this phone. " +
            (if (l.staged != null) "An update is staged — once it has been fetched by me, installed, and verified at the next start, the cleanup unlocks."
             else "Once an update has been fetched by me, installed, and verified at the next start, the cleanup unlocks.")

    /** The drive goal for the Downloads pass. The scope sentence is
     *  load-bearing: ONLY her update files are deleted (the fixture
     *  pins its presence). */
    const val CLEANUP_GOAL_DOWNLOADS: String =
        "You are in Chrome, on its Downloads page. Read the list of downloaded files on screen. " +
            "Delete ONLY entries whose file name starts with \"Nova-\" and ends with \".apk\" — those are Nova's own stranded update files. " +
            "For each such entry: open the entry's menu (the three dots on its row), tap Delete, and confirm the deletion dialog. " +
            "After each deletion, read the screen again before touching the next entry. " +
            "Do not delete, open, or rename anything else on the page. " +
            "When no entry matching that scope remains visible, scroll the list once and read it again to be sure, then report: how many entries you deleted, and whether any matching entry remains."

    /** The drive goal for the storage-breakdown fallback (DESIGN
     *  §3.5): read the numbers; Clear cache only; Clear storage /
     *  Clear data is NEVER pressed by her — it is the owner's tap. */
    const val CLEANUP_GOAL_STORAGE: String =
        "You are in Android Settings, on Chrome's App info page, in its Storage section. " +
            "Read the storage breakdown shown on screen — the app size, user data size, and cache size — and report those numbers exactly as shown. " +
            "You may tap \"Clear cache\" if it is enabled — cache only. " +
            "Never tap \"Clear storage\" or \"Clear data\": that would erase the owner's browser data and is his tap alone. " +
            "After reading (and clearing cache if you did), report the numbers you read."

    // ---------------------------------------------------------------
    // Plain-words status (mode `status` reports this, from the
    // ledger + a live staging listing the glue supplies)
    // ---------------------------------------------------------------

    fun statusLine(l: Ledger, stagingNames: List<String>): String {
        val sb = StringBuilder()
        val s = l.staged
        if (s != null) {
            sb.append("A verified update is staged in Download/${STAGING_DIR_NAME}: ${s.fileName} (version ${s.versionCode}, ${s.bytes} bytes, checksum read back from the staged file).")
            if (l.installOfferedAtMs > 0) sb.append(" The installer was opened for it; the install tap is yours.")
            else sb.append(" It has not been offered to the installer yet.")
        } else {
            sb.append("No update is staged right now.")
        }
        val stray = stagingNames.filter { it != s?.fileName }
        if (stray.isNotEmpty()) {
            sb.append(" Also sitting in the staging folder: ${stray.joinToString(", ")} — not recorded as a verified update.")
        }
        val p = l.roadProof
        if (p != null) sb.append(" My own update road has proven itself here (version ${p.versionCode} fetched, installed and verified), so the Chrome cleanup is unlocked.")
        else sb.append(" My own update road has not proven itself on this phone yet, so the Chrome cleanup stays locked.")
        if (l.lastOutcome.isNotEmpty()) sb.append(" Last: ${l.lastOutcome}.")
        return sb.toString()
    }
}

/**
 * The glue: runs the shipped engine into shared staging, judges the
 * staged file from live reads, offers the installer through the
 * shipped door, reconciles at start, and dispatches the cleanup
 * drive when (and only when) the core unlocks it.
 */
object NovaUpdate {

    private const val ENGINE_ID = "nova-update"
    private const val LEDGER_NAME = "nova-update-ledger.json"
    private const val INSTALL_COPY_NAME = "nova-install.apk"

    // FREEZE-REBASE (53) — LANDED at the build 65 freeze
    // (2026-11-23): the NovaReach pre-flight stands at
    // [stagingPreflight] below and runs at the head of every
    // fetch: OPEN → proceed; ASK → her all-files ask fires
    // in-app and the state is re-read; SEALED → reported in
    // the sealed wording, no fetch attempted.
    /** Dropped settle callbacks under the account-switch seal
     *  (evidence counter, NovaAttach's shape). */
    @Volatile private var droppedBySwitch = 0

    fun droppedBySwitchCount(): Int = droppedBySwitch

    /** The staging path's reach, judged before a fetch: null
     *  proceeds; a text is the whole report (the ask fired for
     *  an ASK verdict before this returns, and the re-read
     *  still closed — the owner grants on the system screen
     *  and asks again). */
    private fun stagingPreflight(ctx: Context): String? {
        val path = stagingDir().absolutePath
        fun decide(): NovaReachCore.Decision = NovaReachCore.decideOne(
            NovaReachCore.Access(rawExpr = path, path = path, necessity = NovaReachCore.Necessity.REQUIRED),
            NovaReach.roots(ctx), NovaReach.state(ctx)
        )
        var d = decide()
        if (d.verdict == NovaReachCore.Verdict.ASK) {
            NovaReach.askAllFiles(ctx)
            d = decide()
        }
        return when (d.verdict) {
            NovaReachCore.Verdict.OPEN, NovaReachCore.Verdict.DEFERRED -> null
            NovaReachCore.Verdict.SEALED -> NovaReachCore.sealedText(path)
            else -> NovaReachCore.askText(d)
        }
    }

    fun stagingDir(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        NovaUpdateCore.STAGING_DIR_NAME
    )

    private fun workDir(ctx: Context): File {
        val d = File(ctx.filesDir, "nova-update-work")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun ledgerFile(ctx: Context): File = File(ctx.filesDir, LEDGER_NAME)

    fun loadLedger(ctx: Context): NovaUpdateCore.Ledger = try {
        val f = ledgerFile(ctx)
        if (!f.exists()) NovaUpdateCore.Ledger()
        else NovaUpdateCore.ledgerFromJson(JSONObject(f.readText()))
    } catch (e: Exception) {
        NovaUpdateCore.Ledger()
    }

    private fun saveLedger(ctx: Context, l: NovaUpdateCore.Ledger) {
        try {
            val f = ledgerFile(ctx)
            val tmp = File(ctx.filesDir, "$LEDGER_NAME.tmp")
            tmp.writeText(NovaUpdateCore.ledgerToJson(l).toString())
            if (!tmp.renameTo(f)) { f.writeText(NovaUpdateCore.ledgerToJson(l).toString()); tmp.delete() }
        } catch (e: Exception) {
            NovaLog.w("NovaUpdate:saveLedger", e)
        }
    }

    private fun applyActs(ctx: Context, acts: List<NovaUpdateCore.Act>, stagedName: String?) {
        for (a in acts) {
            try {
                when (a) {
                    NovaUpdateCore.Act.DELETE_STAGED ->
                        if (!stagedName.isNullOrEmpty()) File(stagingDir(), stagedName).delete()
                    NovaUpdateCore.Act.DELETE_INSTALL_COPY ->
                        File(File(ctx.filesDir, "exports"), INSTALL_COPY_NAME).delete()
                }
            } catch (e: Exception) { NovaLog.w("NovaUpdate:applyActs", e) }
        }
    }

    /** NovaBigDownload.sanitiseName's rules, mirrored (that one is
     *  package-private in Java): keep [A-Za-z0-9._-], cap the length,
     *  never empty/dot names. */
    private fun sanitiseFileName(name: String): String {
        var s = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dot = s.lastIndexOf('.')
        if (dot > 0 && s.length > 80) s = s.substring(0, 60) + s.substring(dot)
        if (s.isEmpty() || s == "." || s == "..") s = "nova-update"
        return s
    }

    private fun sha256Of(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { inp ->
            val buf = ByteArray(NovaBigDownload.BUFFER_BYTES)
            var n: Int
            while (inp.read(buf).also { n = it } != -1) md.update(buf, 0, n)
        }
        return NovaBigDownload.toHex(md.digest())
    }

    private data class PackageIdentity(val packageName: String, val versionCode: Int, val signerSha256: String?)

    private fun signerSha256(info: android.content.pm.PackageInfo?): String? {
        if (info == null) return null
        val signatures = try {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                info.signatures
            }
        } catch (e: Exception) { null } ?: return null
        if (signatures.size != 1) return null // refuse ambiguous multi-signer packages
        return try {
            MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray())
                .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        } catch (e: Exception) { null }
    }

    private fun installedIdentity(ctx: Context): PackageIdentity? = try {
        val flags = if (android.os.Build.VERSION.SDK_INT >= 28)
            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        else android.content.pm.PackageManager.GET_SIGNATURES
        val pi = ctx.packageManager.getPackageInfo(NovaUpdateCore.OWN_PACKAGE, flags)
        @Suppress("DEPRECATION")
        PackageIdentity(pi.packageName, pi.versionCode, signerSha256(pi))
    } catch (e: Exception) { null }

    private fun archiveIdentity(ctx: Context, f: File): PackageIdentity? = try {
        val flags = if (android.os.Build.VERSION.SDK_INT >= 28)
            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        else android.content.pm.PackageManager.GET_SIGNATURES
        ctx.packageManager.getPackageArchiveInfo(f.absolutePath, flags)?.let { pi ->
            @Suppress("DEPRECATION")
            PackageIdentity(pi.packageName, pi.versionCode, signerSha256(pi))
        }
    } catch (e: Exception) { null }

    private fun archiveSignerSha256(ctx: Context, f: File): String? {
        return try {
            val pm = ctx.packageManager
            val pi = if (android.os.Build.VERSION.SDK_INT >= 28) {
                pm.getPackageArchiveInfo(f.absolutePath, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(f.absolutePath, android.content.pm.PackageManager.GET_SIGNATURES)
            } ?: return null
            val cert = if (android.os.Build.VERSION.SDK_INT >= 28) {
                pi.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                pi.signatures?.firstOrNull()?.toByteArray()
            } ?: return null
            NovaRecovery.sha256Hex(cert)
        } catch (e: Exception) { null }
    }

    class FetchOutcome(val ok: Boolean, val message: String)

    /**
     * The chat entry (mode fetch): the downloads approval gate runs
     * FIRST, synchronously — call on the turn/worker thread, never
     * the UI thread (NovaAttach.startDownloadFromChat's discipline).
     * The fetch then runs on its own thread; [onDone] receives the
     * plain outcome. Returns "" when the engine would not start
     * (reason delivered via onDone), else the engine id.
     */
    fun startFetchFromChat(
        ctx: Context,
        url: String,
        name: String,
        expectedSha256: String = "",
        onDone: (FetchOutcome) -> Unit
    ): String {
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            onDone(FetchOutcome(false, "Not fetched: an update needs an http(s) address."))
            return ""
        }
        val safeName = sanitiseFileName(
            name.ifEmpty { url.substringAfterLast('/').substringBefore('?') }
        )
        stagingPreflight(ctx)?.let { report ->
            onDone(FetchOutcome(false, "Not fetched: $report"))
            return ""
        }
        // Account-switch seal (W-SEAL3, NovaAttach's
        // discipline): the generation + scope this fetch
        // starts under ride to the settle; a mid-fetch switch
        // stales the settle callback.
        val generationAtStart = NovaChat.accountGeneration()
        val scopeAtStart = try { NovaStore.accountScope } catch (e: Exception) { "" }
        val verdict = NovaGate.awaitApproval("downloads", "Download my update “$safeName” from $url to this phone, into my own staging folder")
        if (verdict != NovaGate.Verdict.ALLOW) {
            val reason = "Not fetched — ${NovaGate.refusalText(verdict, "Downloads")}"
            onDone(FetchOutcome(false, reason))
            return ""
        }
        // Clear the slot first (supersede-at-start).
        val before = loadLedger(ctx)
        val (acts, cleared) = NovaUpdateCore.beginFetch(before)
        applyActs(ctx, acts, before.staged?.fileName)
        saveLedger(ctx, cleared)

        val step = NovaSteps.emit(
            "download", "download", "Fetching my update $safeName", url,
            tell = "I'm fetching my update myself this time — straight into my own staging folder, where I can verify it and clean it up after.",
            doing = "Fetching my update"
        )
        val engine = NovaBigDownload(
            workDir(ctx), ENGINE_ID,
            NovaBigDownload.HttpTransport(),
            NovaBigDownload.DirectoryPublisher(stagingDir())
        )
        Thread({
            val st = engine.download(url, safeName, "application/vnd.android.package-archive", expectedSha256)
            settleFetch(ctx, engine, st, safeName, url, step, onDone, generationAtStart, scopeAtStart)
        }, "nova-update-fetch").start()
        return ENGINE_ID
    }

    private fun settleFetch(
        ctx: Context,
        engine: NovaBigDownload,
        st: NovaBigDownload.Status,
        safeName: String,
        url: String,
        step: NovaSteps.Step,
        onDone: (FetchOutcome) -> Unit,
        generationAtStart: Int = NovaChat.accountGeneration(),
        scopeAtStart: String = try { NovaStore.accountScope } catch (e: Exception) { "" }
    ) {
        // The switch seal: a settle under a different account
        // than the fetch started under drops its callback —
        // the staged file + ledger stand as they are for the
        // new account's own reconcile to read; nothing is
        // reported into another account's chat or store.
        if (generationAtStart != NovaChat.accountGeneration() ||
            scopeAtStart != (try { NovaStore.accountScope } catch (e: Exception) { "" })
        ) {
            droppedBySwitch++
            return
        }
        try {
            when (st.state) {
                NovaBigDownload.State.DONE -> {
                    // Read back from the STAGED file itself, then judge.
                    val stagedFile = File(stagingDir(), safeName)
                    if (!stagedFile.isFile) {
                        failFetch(ctx, step, onDone, "the download finished but the staged file is not in shared staging where I put it")
                        return
                    }
                    val bytes = stagedFile.length()
                    val sha = sha256Of(stagedFile)
                    if (bytes != st.bytesDone || (st.sha256.isNotEmpty() && !sha.equals(st.sha256, ignoreCase = true))) {
                        stagedFile.delete()
                        failFetch(ctx, step, onDone, "the staged file failed its read-back check (bytes or checksum differ from the verified download), so I deleted it")
                        return
                    }
                    val stagedIdentity = archiveIdentity(ctx, stagedFile)
                    val installedIdentity = installedIdentity(ctx)
                    val pkg = stagedIdentity?.packageName.orEmpty()
                    val vc = stagedIdentity?.versionCode ?: -1
                    val installed = installedIdentity?.versionCode ?: -1
                    when (val j = NovaUpdateCore.judgeStaged(
                        installed, pkg, vc,
                        installedIdentity?.signerSha256,
                        stagedIdentity?.signerSha256
                    )) {
                        NovaUpdateCore.Judge.OK -> {
                            val signer = archiveSignerSha256(ctx, stagedFile)
                            val (verifiedSigner, signatureFailure) =
                                NovaSelfEvolveDoor.verifyApkWithApksigner(ctx, stagedFile)
                            if (NovaRecovery.normaliseHash(signer) != NovaRecovery.LINEAGE_CERT_SHA256 ||
                                signatureFailure != null ||
                                NovaRecovery.normaliseHash(verifiedSigner) != NovaRecovery.LINEAGE_CERT_SHA256
                            ) {
                                stagedFile.delete()
                                val msg = "Fetched APK refused: its cryptographic signature or signer does not match Nova's lineage certificate" +
                                    (signatureFailure?.let { " ($it)" } ?: ".") + " The staged file was deleted."
                                saveLedger(ctx, NovaUpdateCore.onFetchFailed(loadLedger(ctx), msg))
                                step.fail(msg)
                                onDone(FetchOutcome(false, msg))
                                return
                            }
                            val staged = NovaUpdateCore.Staged(safeName, vc, "", sha, bytes, url, System.currentTimeMillis())
                            saveLedger(ctx, NovaUpdateCore.onStaged(loadLedger(ctx), staged))
                            val msg = "Fetched and verified: $safeName is in my staging folder (Download/${NovaUpdateCore.STAGING_DIR_NAME}), $bytes bytes, checksum read back from the staged file itself, and it is a newer Nova (version $vc) than the one running ($installed). Say the word and I'll open the installer — the install tap stays yours."
                            step.done(msg)
                            onDone(FetchOutcome(true, msg))
                        }
                        else -> {
                            stagedFile.delete()
                            val msg = NovaUpdateCore.judgeRefusal(j, vc, installed)
                            saveLedger(ctx, NovaUpdateCore.onFetchFailed(loadLedger(ctx), msg))
                            step.fail(msg)
                            onDone(FetchOutcome(false, msg))
                        }
                    }
                }
                NovaBigDownload.State.INTERRUPTED -> {
                    // The engine's standing contract: the private
                    // partial is kept for resume; nothing was staged.
                    val msg = "The update fetch was interrupted at ${st.bytesDone} bytes — nothing was staged. Fetch again and it resumes from there."
                    saveLedger(ctx, loadLedger(ctx).copy(lastOutcome = msg))
                    step.fail(msg)
                    onDone(FetchOutcome(false, msg))
                }
                else -> {
                    // Terminal failure: nothing behind — delete the
                    // engine's partial + meta from the private work dir.
                    try { engine.partialFile().delete() } catch (e: Exception) { }
                    try { File(workDir(ctx), "$ENGINE_ID.meta").delete() } catch (e: Exception) { }
                    failFetch(ctx, step, onDone, st.error.ifEmpty { "the download engine reported ${st.state}" })
                }
            }
        } catch (e: Exception) {
            NovaLog.w("NovaUpdate:settleFetch", e)
            failFetch(ctx, step, onDone, "settling the fetch failed: ${e.message}")
        }
    }

    private fun failFetch(ctx: Context, step: NovaSteps.Step, onDone: (FetchOutcome) -> Unit, reason: String) {
        saveLedger(ctx, NovaUpdateCore.onFetchFailed(loadLedger(ctx), reason))
        // BUILD 95: the failed fetch records its hit on the
        // update's own blocker, here at the one failure door
        // every fetch failure runs through.
        NovaBlockerLog.programHit(
            "update-failed", "update · fetch", reason,
            "fetch the update", "the update did not land"
        )
        val msg = "The update fetch failed and left nothing behind: $reason."
        try { step.fail(msg) } catch (e: Exception) { }
        onDone(FetchOutcome(false, msg))
    }

    /** Mode install: offer the staged file through the shipped
     *  door's discipline (NovaChatDoors.installDownloadedApk finds
     *  it in staging). The system installer's confirm tap is his. */
    fun offerInstall(ctx: Context): String {
        val l = loadLedger(ctx)
        val s = l.staged ?: return "There is no staged update to install — fetch one first and I'll offer it here."
        val stagedFile = File(stagingDir(), s.fileName)
        if (!stagedFile.isFile) {
            saveLedger(ctx, NovaUpdateCore.onFetchFailed(l, "the staged file ${s.fileName} is no longer in staging"))
            return "The staged file ${s.fileName} is no longer in my staging folder, so there is nothing to install — the record is cleared."
        }
        val identity = archiveIdentity(ctx, stagedFile)
        val actualSha = try { sha256Of(stagedFile) } catch (e: Exception) { "" }
        val signer = archiveSignerSha256(ctx, stagedFile)
        val (verifiedSigner, signatureFailure) =
            NovaSelfEvolveDoor.verifyApkWithApksigner(ctx, stagedFile)
        val intact = stagedFile.length() == s.bytes && actualSha.equals(s.sha256, ignoreCase = true)
        val valid = intact && identity != null && identity.packageName == NovaUpdateCore.OWN_PACKAGE && identity.versionCode == s.versionCode &&
            NovaRecovery.normaliseHash(signer) == NovaRecovery.LINEAGE_CERT_SHA256 &&
            signatureFailure == null &&
            NovaRecovery.normaliseHash(verifiedSigner) == NovaRecovery.LINEAGE_CERT_SHA256
        if (!valid) {
            stagedFile.delete()
            saveLedger(ctx, NovaUpdateCore.onFetchFailed(l, "the staged APK changed or failed its package, version, hash, or lineage-signer check before installation"))
            return "The staged update failed its final integrity check (package, version, file hash, cryptographic signature, or lineage signer)" +
                (signatureFailure?.let { ": $it" } ?: ".") + " I deleted it and did not open the installer."
        }
        val line = NovaChatDoors.installDownloadedApk(s.fileName, s.sha256)
        if (line.startsWith("I opened")) {
            saveLedger(ctx, NovaUpdateCore.onInstallOffered(loadLedger(ctx), System.currentTimeMillis()))
        }
        return line
    }

    /** Mode cancel: the staged file leaves by the owner's word. */
    fun cancelStaged(ctx: Context): String {
        val l = loadLedger(ctx)
        if (l.staged == null) return "Nothing is staged, so nothing was deleted."
        val (acts, next) = NovaUpdateCore.onCancel(l)
        applyActs(ctx, acts, l.staged?.fileName)
        saveLedger(ctx, next)
        return "Deleted the staged update (${l.staged?.fileName}) from my staging folder — nothing is left behind."
    }

    /** Mode status: the ledger + a live staging listing. */
    fun status(ctx: Context): String {
        val names = try { stagingDir().list()?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
        return NovaUpdateCore.statusLine(loadLedger(ctx), names)
    }

    /**
     * The reconcile seat: called at start beside
     * NovaSelfHeal.preUpdateGuard (NovaMainActivity). Applies the
     * core's reconcile actions to the real files and persists the
     * ledger. This is the ONLY caller that can produce
     * MARK_ROAD_PROOF — the done-marker is filled here, at verify
     * time, and nowhere else.
     */
    fun reconcileOnStart(ctx: Context) {
        try {
            val l = loadLedger(ctx)
            if (l.staged == null) return
            val installed = installedIdentity(ctx)?.versionCode ?: -1
            val (acts, next) = NovaUpdateCore.reconcile(installed, l, System.currentTimeMillis())
            for (a in acts) {
                when (a) {
                    NovaUpdateCore.ReconcileAct.DELETE_STAGED ->
                        File(stagingDir(), l.staged!!.fileName).delete()
                    NovaUpdateCore.ReconcileAct.DELETE_INSTALL_COPY ->
                        File(File(ctx.filesDir, "exports"), INSTALL_COPY_NAME).delete()
                    NovaUpdateCore.ReconcileAct.MARK_ROAD_PROOF,
                    NovaUpdateCore.ReconcileAct.CLEAR_STAGED,
                    NovaUpdateCore.ReconcileAct.NOTE_PENDING -> { /* ledger-side; saved below */ }
                }
            }
            if (next != l) {
                saveLedger(ctx, next)
                NovaJournal.write("update", "reconcile", next.lastOutcome)
            }
        } catch (e: Exception) {
            NovaLog.w("NovaUpdate:reconcileOnStart", e)
        }
    }

    /**
     * Mode cleanup_chrome: the sequencing gate is the core's, in
     * code — while the road is unproven this refuses, plainly. When
     * unlocked, the Downloads pass drives through her shipped hands
     * (the manner gate inside runHands applies, like every drive);
     * the storage-breakdown fallback is a second, separate drive the
     * caller runs when the first reports weight unaccounted for.
     */
    fun cleanupChrome(ctx: Context, words: String?): String {
        val l = loadLedger(ctx)
        if (!NovaUpdateCore.cleanupUnlocked(l)) return NovaUpdateCore.cleanupRefusal(l)
        val args = JSONObject()
            .put("action", "drive")
            .put("goal", NovaUpdateCore.CLEANUP_GOAL_DOWNLOADS)
        val out = NovaPhoneHands.runPhoneHandsTool(args, words)
        // FREEZE-REBASE (53) — LANDED at the build 65 freeze:
        // the verification deep find (DESIGN §3 step 4) runs
        // through the post-53 files door's reach discipline —
        // NovaReach's up-front wall report over the shared
        // root first, then the bounded name walk in the files
        // door's own bounds — never a raw find.
        val verify = deepFindUpdates(ctx)
        val full = "$out\n$verify"
        saveLedger(ctx, loadLedger(ctx).copy(lastOutcome = "Chrome Downloads cleanup drive ran: $full"))
        return full
    }

    /** The cleanup's verification read: how many Nova-*.apk
     *  files remain in the storage she can reach, with the
     *  reach wall named up front when the shared zone is not
     *  open (the files door's wall report, NovaReach's words). */
    private fun deepFindUpdates(ctx: Context): String {
        val root = android.os.Environment.getExternalStorageDirectory()
        val decision = NovaReachCore.decideOne(
            NovaReachCore.Access(
                rawExpr = root.absolutePath, path = root.absolutePath,
                necessity = NovaReachCore.Necessity.REQUIRED
            ),
            NovaReach.roots(ctx), NovaReach.state(ctx)
        )
        if (decision.verdict == NovaReachCore.Verdict.SEALED) {
            return "Deep find: " + NovaReachCore.sealedText(root.absolutePath)
        }
        if (decision.verdict == NovaReachCore.Verdict.ASK) {
            return "Deep find: " + NovaReachCore.askText(decision) +
                " — the find did not run, so remaining files are unverified, not absent."
        }
        var visits = 0
        var found = 0
        try {
            for (f in root.walkTopDown().maxDepth(8)) {
                if (++visits > 20_000) break
                if (f.isFile && f.name.startsWith("Nova-") && f.name.endsWith(".apk", ignoreCase = true)) found++
            }
        } catch (e: Exception) {
            return "Deep find: the storage walk failed (${e.javaClass.simpleName}) — remaining files are unverified, not absent."
        }
        return if (found == 0) {
            "Deep find over the storage I can reach: no Nova-*.apk files remain."
        } else {
            "Deep find over the storage I can reach: $found Nova-*.apk file(s) remain outside Chrome's page."
        }
    }

    fun cleanupChromeStorage(ctx: Context, words: String?): String {
        val l = loadLedger(ctx)
        if (!NovaUpdateCore.cleanupUnlocked(l)) return NovaUpdateCore.cleanupRefusal(l)
        val args = JSONObject()
            .put("action", "drive")
            .put("goal", NovaUpdateCore.CLEANUP_GOAL_STORAGE)
        return NovaPhoneHands.runPhoneHandsTool(args, words)
    }

    /** The tool's dispatch (NovaChat's arm calls this). */
    fun runUpdateTool(ctx: Context, args: JSONObject, words: String?): String {
        return when (args.optString("mode", "status").trim().lowercase()) {
            "fetch" -> {
                val url = args.optString("url", "")
                val name = args.optString("name", "")
                val sha = args.optString("sha256", "")
                if (url.isEmpty()) return "Not fetched: no URL was given."
                var reply = "Fetching my update now — progress is in the step above."
                val id = startFetchFromChat(ctx, url, name, sha) { out ->
                    NovaChat.noteWithIdleSteps(out.message)
                }
                if (id.isEmpty()) reply = "The update fetch did not start — the note above says why."
                reply
            }
            "install" -> offerInstall(ctx)
            "cancel" -> cancelStaged(ctx)
            "cleanup_chrome" -> cleanupChrome(ctx, words)
            "cleanup_storage" -> cleanupChromeStorage(ctx, words)
            "status" -> status(ctx)
            else -> "Unknown nova_update mode — use fetch, install, status, cancel, cleanup_chrome or cleanup_storage."
        }
    }
}
