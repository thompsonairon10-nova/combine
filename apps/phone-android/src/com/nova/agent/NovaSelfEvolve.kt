package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.cert.CertificateFactory
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * NovaSelfEvolve — SELF-EVOLUTION (Level 5, owner order
 * 2026-11-29): the pure core of the road that turns a settled
 * self-maintenance run into a CROSSING — the package she
 * prepares whole and hands to her creator, who carries it to
 * the workshop desk; the desk's worker builds it unsigned,
 * the desk signs it there, and the signed package crosses
 * back by his hand for her verification. This file holds no
 * Android Context; the tool door (NovaSelfEvolveDoor) owns
 * the live seams.
 *
 * THE BOUNDARY (the order's own line, held here as machinery):
 * this core holds NO key material, NO keystore reading and NO
 * signing invocation of any kind, and no road here installs
 * a package. She authors, prepares, hashes, journals and
 * VERIFIES. The lineage key never enters this file's world;
 * the only fingerprint it knows is the comparison constant of
 * record (NovaRecovery.LINEAGE_CERT_SHA256), used to judge a
 * returned package — never to produce one.
 *
 * THE DESK'S FORMS, mirrored from the desk of record
 * (~/workspace/nova-rebuild-activation/desk/, proven 30/30 on
 * the test key): the build request is nova-build-request/1
 * (request.json + source-package.zip, build_mode
 * "unsigned-only"); tree hashes are the desk's form — SHA-256
 * over "<relpath>\0<file sha256 hex>\n" lines in sorted path
 * order (the desk's treehash.py, shared by worker + signer).
 * Her own treeHash (NovaSelfMaintain) is a DIFFERENT form and
 * is never spent here: every hash this core emits for the
 * crossing is the desk's form, so the desk's recompute meets
 * the same bytes it expects.
 *
 * LAYOUT: her carried library is re-rooted (com/nova/agent/…,
 * AndroidManifest.xml, res/…) while the desk's trees carry
 * the workshop layout (project/src/com/…, project/…). The
 * crossing speaks the desk's layout: [treePathFor] is the
 * translation, and the source package is the workshop-layout
 * projection of her resulting library. The library's own
 * INDEX.md and SOURCE-MARKER.txt are bundle furniture, not
 * tree files — they never ride in the projection.
 */
object NovaSelfEvolve {

    // ---------- the road's constants ----------

    const val BUILD_REQUEST_PROTOCOL: String = "nova-build-request/1"

    const val RECEIPT_PROTOCOL: String = "nova-signing/1"

    /** The crossing's folder inside a run's record directory. */
    const val CROSSING_DIR: String = "crossing"

    /** Crossing record statuses. VERIFIED is the only one
     *  that lets her call a returned build done. */
    val CROSSING_STATUSES: Set<String> = setOf("AWAITING_RETURN", "VERIFIED", "RETURN_REFUSED")

    /** The desk's known residents (its checklist 3.6 set,
     *  mirrored): the generated pins/data twins and library
     *  R classes a compile may legitimately fail to resolve
     *  from her carried source. An OPEN_WALL crossing whose
     *  unresolved names step outside this set is a wall the
     *  desk will refuse — so she refuses to compose it and
     *  names the names. */
    val KNOWN_RESIDENTS: Set<String> = setOf(
        "NovaBakedKeyData", "NovaBakedClientData", "NovaSourcePin",
        "NovaIndexesPin", "NovaCliHubPin", "NovaSnagaPin",
        "androidx.activity.R", "androidx.core.R",
        "androidx.lifecycle.runtime.R", "androidx.lifecycle.viewmodel.R",
        "androidx.savedstate.R", "androidx.recyclerview.R",
        "androidx.customview.R", "androidx.customview.poolingcontainer.R"
    )

    /** Key-name tokens the desk's worker refuses on sight
     *  (its signing-influence scan, mirrored): any key in a
     *  build request whose name contains one of these ends
     *  the submission before anything is built. Her composer
     *  runs the same scan over its own output before the
     *  package is allowed to cross. */
    val FORBIDDEN_KEY_TOKENS: List<String> = listOf(
        "keystore", "ks_pass", "key_pass", "key_alias", "alias",
        "sign", "password", "passwd", "private_key",
        "output_path", "out_path", "secret"
    )

    // ---------- hashing (the desk's forms) ----------

    fun sha256Hex(bytes: ByteArray): String = NovaSelfMaintain.sha256Hex(bytes)

    /** The desk's tree hash over (relative path → file
     *  SHA-256 hex) pairs: SHA-256 of the concatenation, in
     *  sorted path order, of "<path>\0<sha>\n" lines. */
    fun deskTreeHash(entries: Map<String, String>): String {
        val sb = StringBuilder()
        for (path in entries.keys.sorted()) {
            sb.append(path).append('\u0000').append(entries[path]).append('\n')
        }
        return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
    }

    /** The desk-form hash of a directory tree as it stands,
     *  optionally under a path translation (null translation
     *  drops the file from the tree). */
    fun deskTreeHashOfDir(root: File, translate: (String) -> String?): String {
        if (!root.isDirectory) return ""
        val entries = HashMap<String, String>()
        val files = ArrayList<File>()
        root.walkTopDown().forEach { if (it.isFile) files.add(it) }
        for (f in files) {
            val rel = f.relativeTo(root).invariantSeparatorsPath
            val t = translate(rel) ?: continue
            entries[t] = NovaSelfMaintain.sha256File(f)
        }
        return deskTreeHash(entries)
    }

    // ---------- layout translation ----------

    /**
     * Her library path → the desk's tree path, or null when
     * the file is bundle furniture that never rides in a
     * crossing tree (INDEX.md, SOURCE-MARKER.txt) or a path
     * outside the carried roots altogether.
     */
    fun treePathFor(libraryPath: String): String? = when {
        libraryPath == "AndroidManifest.xml" -> "project/AndroidManifest.xml"
        libraryPath.startsWith("res/") -> "project/$libraryPath"
        libraryPath.startsWith("assets/") -> "project/$libraryPath"
        libraryPath.startsWith("libs/") -> "project/$libraryPath"
        libraryPath.startsWith("jniLibs/") -> "project/$libraryPath"
        libraryPath.startsWith("com/") -> "project/src/$libraryPath"
        else -> null
    }

    // ---------- the two layers of self-redoing ----------

    /** Self-redoing has two layers (the owner's framing,
     *  2026-11-29): IN-PLACE — her words: documents, laws,
     *  knowledge, texts, data-driven surfaces, her Linux
     *  tools — redone inside the running app, governing her
     *  next turns with no install; and COMPILED — source,
     *  resources and the manifest, which a running app cannot
     *  rewrite in itself and which land only as an installed
     *  update. This judgment is the road's: a change kind is
     *  classified by where her runtime reads it from. */
    enum class Layer { IN_PLACE, COMPILED }

    /**
     * The layer a self-change belongs to, by its path in her
     * carried library or her wider estate: document, law,
     * knowledge and text paths and her Linux tool scripts
     * are IN_PLACE (the rewrite / vault / snaga roads redo
     * them inside the running app); source, resources and
     * the manifest are COMPILED (they cross, they return
     * signed, they install). Anything unrecognised is
     * COMPILED — the cautious direction: an unknown kind is
     * never claimed as in-place.
     */
    fun layerFor(path: String): Layer = when {
        path.endsWith(".md") || path.endsWith(".txt") -> Layer.IN_PLACE
        path.startsWith("docs/") || path.startsWith("vault/") ||
            path.startsWith("laws/") || path.startsWith("knowledge/") -> Layer.IN_PLACE
        path.startsWith("tools/") || path.startsWith("snaga/") ||
            path.endsWith(".sh") -> Layer.IN_PLACE
        else -> Layer.COMPILED
    }

    /** The rebuild id the desk's registry, worker and signer
     *  all key on, derived from a self-maintenance build id:
     *  sm-<yyyymmdd>-<seq> → rb-<yyyymmdd>-<seq>. The worker
     *  stamps the returned versionName "<base>+rb.<seq>" from
     *  the same id's last component — the return leg's binding
     *  reads it back. */
    fun rebuildIdFor(buildId: String): String = "rb-" + buildId.removePrefix("sm-")

    /** The versionName tail the worker stamps for a rebuild:
     *  "+rb.<seq>". */
    fun versionTailFor(rebuildId: String): String = "+rb." + rebuildId.substringAfterLast('-')

    // ---------- the run's evidence legs, in the desk's words ----------

    data class Legs(
        val compileLeg: String,
        val unresolvedNames: List<String>,
        val gatesLeg: String,
        val coherenceLeg: String
    )

    /** A settled run's legs as the desk's checklist reads
     *  them: the compile leg PASSes only on a closed, passed
     *  compile (an open set is OPEN_WALL with its unresolved
     *  names reduced to the simple names the desk's resident
     *  set is written in); the gates leg folds her secrets /
     *  signer-shape / name-rule findings; the coherence leg
     *  is her change-coherence census. */
    fun legsFor(rec: NovaSelfMaintain.Record): Legs {
        val compileLeg = when (rec.compileVerdict) {
            "CLOSED_SET", "CLOSED_PASS" -> "PASS"
            "OPEN_WALL" -> "OPEN_WALL"
            else -> rec.compileVerdict
        }
        val unresolved = rec.compileUnresolved
            .map { it.first.substringAfterLast('.') }
            .distinct().sorted()
        val gates = if (
            rec.secretFindings.isEmpty() && rec.signerFindings.isEmpty() &&
            rec.nameFindings.isEmpty()
        ) {
            "PASS"
        } else {
            "FAIL"
        }
        val coherence = if (rec.censusProblems.isEmpty()) "PASS" else "FAIL"
        return Legs(compileLeg, unresolved, gates, coherence)
    }

    /**
     * Why a run cannot cross, in named lines — her-side mirror
     * of the refusals the desk would reach: an unsettled or
     * forged record, a failed gates/coherence leg, a compile
     * that neither passed nor stands as an honest open wall,
     * an open wall naming references outside the desk's known
     * residents, a change the desk's base cannot answer for
     * (a file the base does not hold — the desk verifies every
     * change's before-hash against its pristine base tree),
     * or a change outside the carried roots. An empty list is
     * a run that may compose its crossing.
     */
    fun crossingProblems(
        rec: NovaSelfMaintain.Record,
        recordJson: JSONObject
    ): List<String> {
        val out = ArrayList<String>()
        if (rec.status != "CANDIDATE_READY" && rec.status != "CANDIDATE_SOURCE_ONLY") {
            out.add(
                "run ${rec.buildId} has not settled as a candidate (status " +
                    "${rec.status.ifEmpty { "PREPARED" }}) — a crossing composes only from a settled candidate"
            )
            return out
        }
        val forged = NovaSelfMaintain.validateRecord(recordJson)
        if (forged.isNotEmpty()) {
            out.add("the run's record does not validate: " + forged.joinToString("; "))
            return out
        }
        val legs = legsFor(rec)
        if (legs.gatesLeg != "PASS") {
            out.add(
                "the gates leg is not clean: " +
                    (rec.secretFindings + rec.signerFindings + rec.nameFindings)
                        .joinToString("; ")
            )
        }
        if (legs.coherenceLeg != "PASS") {
            out.add("the coherence leg is not clean: " + rec.censusProblems.joinToString("; "))
        }
        if (legs.compileLeg != "PASS" && legs.compileLeg != "OPEN_WALL") {
            out.add("the compile leg stands at ${rec.compileVerdict} — only a passed compile or an honest open wall may cross")
        }
        if (legs.compileLeg == "OPEN_WALL") {
            val outside = legs.unresolvedNames.filter { it !in KNOWN_RESIDENTS }
            if (outside.isNotEmpty()) {
                out.add(
                    "the open wall names references outside the desk's known residents (" +
                        outside.joinToString(", ") +
                        ") — the desk refuses those at its red check, so this crossing is not composed"
                )
            }
        }
        for (c in rec.changes) {
            if (layerFor(c.path) == Layer.IN_PLACE) {
                out.add(
                    "the change ${c.path} lives in the in-place layer — documents, laws, knowledge, " +
                        "texts and her Linux tools are redone inside the running app and govern her next " +
                        "turns with no install; they do not cross. Redo it through the rewrite / vault / " +
                        "tool roads instead"
                )
            }
            if (treePathFor(c.path) == null) {
                out.add("the change ${c.path} stands outside the carried roots — it has no path in the desk's tree")
            }
            if (c.beforeSha.isEmpty()) {
                out.add(
                    "the change ${c.path} adds a file her base does not hold — the desk verifies every " +
                        "change against its pristine base tree, and a new file cannot cross on this road yet"
                )
            }
        }
        return out
    }

    // ---------- the source package (the resulting tree, desk layout) ----------

    data class CrossingPackage(
        val zipBytes: ByteArray,
        val treeSha256: String,
        val fileCount: Int,
        val entries: Map<String, String>
    )

    /**
     * The resulting tree as a zip: her library projected into
     * the desk's layout with the run's working copy laid over
     * it — the exact bytes the desk's worker will unzip, hash
     * and build. Deterministic: entries sorted by tree path,
     * fixed 1980 timestamps, so the same library + change set
     * always produces the same package and the same hashes.
     */
    fun resultingTreePackage(
        libraryDir: File,
        workDir: File,
        changes: List<NovaSelfMaintain.Change>
    ): CrossingPackage {
        val byTreePath = LinkedHashMap<String, ByteArray>()
        if (libraryDir.isDirectory) {
            val files = ArrayList<File>()
            libraryDir.walkTopDown().forEach { if (it.isFile) files.add(it) }
            files.sortBy { it.relativeTo(libraryDir).invariantSeparatorsPath }
            for (f in files) {
                val rel = f.relativeTo(libraryDir).invariantSeparatorsPath
                val t = treePathFor(rel) ?: continue
                byTreePath[t] = f.readBytes()
            }
        }
        for (c in changes) {
            val t = treePathFor(c.path) ?: continue
            val wf = File(workDir, c.path)
            if (wf.isFile) byTreePath[t] = wf.readBytes()
        }
        val entries = LinkedHashMap<String, String>()
        for ((path, bytes) in byTreePath) entries[path] = sha256Hex(bytes)
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos.buffered()).use { out ->
            for (path in byTreePath.keys.sorted()) {
                val e = ZipEntry(path)
                e.time = 0L
                out.putNextEntry(e)
                out.write(byTreePath.getValue(path))
                out.closeEntry()
            }
        }
        val zip = bos.toByteArray()
        return CrossingPackage(zip, deskTreeHash(entries), byTreePath.size, entries)
    }

    /** The desk-form hash of her pristine library projected
     *  into the desk's layout — the crossing's base witness
     *  (the same projection with no change laid over it). */
    fun libraryDeskHash(libraryDir: File): String =
        deskTreeHashOfDir(libraryDir) { treePathFor(it) }

    /** The library marker the desk's forms carry:
     *  "<base versionCode>:<library tree hash>:" — the proof
     *  desk's own derivation, over the desk-form hash. */
    fun libraryMarker(baseVersionCode: Int, libraryDeskHash: String): String =
        "$baseVersionCode:$libraryDeskHash:"

    // ---------- the build request (nova-build-request/1) ----------

    /**
     * The worker's build request, composed from a settled
     * run: the desk's exact form (its proof submission is the
     * shape of record). diff hashes are the SHA-256 of the
     * run's own diff files, keyed by library path. No key in
     * this object may carry signing influence — [buildRequestProblems]
     * runs the desk's own token scan over the result before
     * the crossing is allowed to stand.
     */
    fun composeBuildRequest(
        rec: NovaSelfMaintain.Record,
        recordSha256: String,
        libraryDeskHash: String,
        pkg: CrossingPackage,
        packageSha256: String,
        diffShaByLibraryPath: Map<String, String>
    ): JSONObject {
        val legs = legsFor(rec)
        val changeSet = JSONArray()
        for (c in rec.changes) {
            changeSet.put(
                JSONObject()
                    .put("path", treePathFor(c.path) ?: c.path)
                    .put("before_sha256", c.beforeSha)
                    .put("after_sha256", c.afterSha)
                    .put("diff_sha256", diffShaByLibraryPath[c.path] ?: "")
            )
        }
        val unresolved = JSONArray()
        for (n in legs.unresolvedNames) unresolved.put(n)
        return JSONObject()
            .put("protocol", BUILD_REQUEST_PROTOCOL)
            .put("rebuild_id", rebuildIdFor(rec.buildId))
            .put("selfmaintain_run", rec.buildId)
            .put(
                "base", JSONObject()
                    .put("version_code", rec.baseVersionCode)
                    .put("version_name", rec.baseVersionName)
                    .put("library_marker", libraryMarker(rec.baseVersionCode, libraryDeskHash))
                    .put("library_tree_sha256", libraryDeskHash)
            )
            .put("proposed_version_code", rec.baseVersionCode + 1)
            .put(
                "source_package", JSONObject()
                    .put("file", "source-package.zip")
                    .put("bytes", pkg.zipBytes.size)
                    .put("sha256", packageSha256)
                    .put("tree_sha256", pkg.treeSha256)
                    .put("change_set", changeSet)
            )
            .put(
                "on_phone_evidence", JSONObject()
                    .put("compile_leg", legs.compileLeg)
                    .put("unresolved", unresolved)
                    .put("gates_leg", legs.gatesLeg)
                    .put("coherence_leg", legs.coherenceLeg)
                    .put("record_sha256", recordSha256)
            )
            .put(
                "requested", JSONObject()
                    .put("build_mode", "unsigned-only")
                    .put("run_battery", true)
            )
    }

    /** Forbidden key names anywhere in a JSON tree, in the
     *  desk worker's scan form ("$.a.b[0].key"). */
    fun forbiddenKeyHits(obj: Any?, path: String = "$"): List<String> {
        val hits = ArrayList<String>()
        when (obj) {
            is JSONObject -> {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val kl = k.lowercase()
                    if (FORBIDDEN_KEY_TOKENS.any { it in kl }) hits.add("$path.$k")
                    hits.addAll(forbiddenKeyHits(obj.opt(k), "$path.$k"))
                }
            }
            is JSONArray -> {
                for (i in 0 until obj.length()) {
                    hits.addAll(forbiddenKeyHits(obj.opt(i), "$path[$i]"))
                }
            }
        }
        return hits
    }

    /** Her-side mirror of the worker's schema refusals over a
     *  composed build request: the protocol line, the
     *  unsigned-only mode, the signing-influence scan, and the
     *  source package's hash bindings against the package she
     *  actually assembled. An empty list is a request the
     *  worker's schema leg would pass. */
    fun buildRequestProblems(req: JSONObject, pkg: CrossingPackage): List<String> {
        val out = ArrayList<String>()
        if (req.optString("protocol", "") != BUILD_REQUEST_PROTOCOL) {
            out.add("protocol != $BUILD_REQUEST_PROTOCOL")
        }
        if (req.optJSONObject("requested")?.optString("build_mode", "") != "unsigned-only") {
            out.add("build_mode != unsigned-only")
        }
        val bad = forbiddenKeyHits(req)
        if (bad.isNotEmpty()) {
            out.add("signing-influencing keys present: " + bad.sorted().joinToString(", "))
        }
        val sp = req.optJSONObject("source_package")
        if (sp == null) {
            out.add("source_package is missing")
        } else {
            if (sp.optInt("bytes", -1) != pkg.zipBytes.size) {
                out.add("source_package bytes != the assembled package")
            }
            if (sp.optString("sha256", "") != sha256Hex(pkg.zipBytes)) {
                out.add("source_package sha256 != the assembled package")
            }
            if (sp.optString("tree_sha256", "") != pkg.treeSha256) {
                out.add("source_package tree_sha256 != the resulting tree")
            }
        }
        return out
    }

    // ---------- the crossing record ----------

    /**
     * A crossing as she keeps it: the binding between her
     * self-maintenance run, the package that crossed, and —
     * when it comes back — the returned build's verdict. The
     * record is what the return leg judges against; a return
     * that cannot be bound to a standing crossing is refused
     * by name, never waved through.
     */
    data class Crossing(
        val rebuildId: String,
        val buildId: String,
        val composedAt: String,
        val baseVersionCode: Int,
        val baseVersionName: String,
        val requestSha256: String,
        val sourcePackageSha256: String,
        val sourcePackageBytes: Int,
        val resultingTreeSha256: String,
        val libraryTreeSha256: String,
        val compileLeg: String,
        val status: String,
        val returnedApkSha256: String,
        val verdictProblems: List<String>,
        /** Her self-built unsigned package, when the BUILD
         *  stage's self-build road has run: the artifact she
         *  produced herself on the shared toolchain, bound
         *  into this crossing by its hashes. Empty until it
         *  stands. */
        val unsignedApkSha256: String = "",
        val unsignedApkBytes: Int = 0,
        val unsignedApkFile: String = ""
    ) {
        fun toJson(): JSONObject {
            val vp = JSONArray()
            for (p in verdictProblems) vp.put(p)
            return JSONObject()
                .put("rebuildId", rebuildId)
                .put("buildId", buildId)
                .put("composedAt", composedAt)
                .put("baseVersionCode", baseVersionCode)
                .put("baseVersionName", baseVersionName)
                .put("requestSha256", requestSha256)
                .put("sourcePackageSha256", sourcePackageSha256)
                .put("sourcePackageBytes", sourcePackageBytes)
                .put("resultingTreeSha256", resultingTreeSha256)
                .put("libraryTreeSha256", libraryTreeSha256)
                .put("compileLeg", compileLeg)
                .put("status", status)
                .put("returnedApkSha256", returnedApkSha256)
                .put("verdictProblems", vp)
                .put("unsignedApkSha256", unsignedApkSha256)
                .put("unsignedApkBytes", unsignedApkBytes)
                .put("unsignedApkFile", unsignedApkFile)
        }

        companion object {
            fun fromJson(o: JSONObject): Crossing {
                val vp = ArrayList<String>()
                val a = o.optJSONArray("verdictProblems")
                if (a != null) for (i in 0 until a.length()) vp.add(a.optString(i, ""))
                return Crossing(
                    rebuildId = o.optString("rebuildId", ""),
                    buildId = o.optString("buildId", ""),
                    composedAt = o.optString("composedAt", ""),
                    baseVersionCode = o.optInt("baseVersionCode", -1),
                    baseVersionName = o.optString("baseVersionName", ""),
                    requestSha256 = o.optString("requestSha256", ""),
                    sourcePackageSha256 = o.optString("sourcePackageSha256", ""),
                    sourcePackageBytes = o.optInt("sourcePackageBytes", -1),
                    resultingTreeSha256 = o.optString("resultingTreeSha256", ""),
                    libraryTreeSha256 = o.optString("libraryTreeSha256", ""),
                    compileLeg = o.optString("compileLeg", ""),
                    status = o.optString("status", ""),
                    returnedApkSha256 = o.optString("returnedApkSha256", ""),
                    verdictProblems = vp,
                    unsignedApkSha256 = o.optString("unsignedApkSha256", ""),
                    unsignedApkBytes = o.optInt("unsignedApkBytes", 0),
                    unsignedApkFile = o.optString("unsignedApkFile", "")
                )
            }
        }
    }

    // ---------- the returned package's signer certificate ----------

    private fun u32le(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun u64le(b: ByteArray, off: Int): Long =
        u32le(b, off) or (u32le(b, off + 4) shl 32)

    /** A length-prefixed field at [off] inside [b]: a uint32
     *  length followed by that many bytes. Returns the field's
     *  (content offset, content length) or null on overrun. */
    private fun lpField(b: ByteArray, off: Int, limit: Int): Pair<Int, Int>? {
        if (off < 0 || off + 4 > limit || off + 4 > b.size) return null
        val len = u32le(b, off)
        if (len < 0 || len > Int.MAX_VALUE) return null
        val contentOff = off + 4
        if (contentOff + len > limit || contentOff + len > b.size) return null
        return contentOff to len.toInt()
    }

    /**
     * The first signer certificate inside an APK signing
     * block entry (v2 id 0x7109871a, v3 id 0xf05368c0, v3.1
     * id 0x1b93ad61): signers → first signer → signed data →
     * digests → certificates → first certificate's DER bytes.
     * Both v2 and v3 share this prefix shape.
     */
    private fun certFromSignerBlock(entry: ByteArray): ByteArray? {
        val signers = lpField(entry, 0, entry.size) ?: return null
        val signer = lpField(entry, signers.first, signers.first + signers.second) ?: return null
        val signedData = lpField(entry, signer.first, signer.first + signer.second) ?: return null
        val digests = lpField(entry, signedData.first, signedData.first + signedData.second)
            ?: return null
        val certsOff = digests.first + digests.second
        val certs = lpField(entry, certsOff, signedData.first + signedData.second) ?: return null
        val cert = lpField(entry, certs.first, certs.first + certs.second) ?: return null
        return entry.copyOfRange(cert.first, cert.first + cert.second)
    }

    /** The signer certificate's DER bytes from the APK
     *  signing block (v2/v3/v3.1), located between the last
     *  file entry and the central directory. */
    private fun certFromSigningBlock(apk: ByteArray): ByteArray? {
        // End of central directory: scan back for PK\x05\x06.
        var eocd = -1
        var i = apk.size - 22
        val floor = maxOf(0, apk.size - 22 - 65536)
        while (i >= floor) {
            if (apk[i] == 0x50.toByte() && apk[i + 1] == 0x4B.toByte() &&
                apk[i + 2] == 0x05.toByte() && apk[i + 3] == 0x06.toByte()
            ) {
                eocd = i
                break
            }
            i--
        }
        if (eocd < 0) return null
        val cdOff = u32le(apk, eocd + 16).toInt()
        if (cdOff < 24 || cdOff > apk.size) return null
        // Footer: uint64 block size + the 16-byte magic.
        val magic = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
        for (k in magic.indices) {
            if (apk[cdOff - 16 + k] != magic[k]) return null
        }
        val blockSize = u64le(apk, cdOff - 24)
        if (blockSize < 32 || blockSize > Int.MAX_VALUE) return null
        val blockStart = cdOff - blockSize.toInt() - 8
        if (blockStart < 0) return null
        if (u64le(apk, blockStart) != blockSize) return null
        // ID/value pairs from blockStart + 8 to cdOff - 24.
        var p = blockStart + 8
        val end = cdOff - 24
        while (p + 12 <= end) {
            val pairLen = u64le(apk, p)
            if (pairLen < 4 || p + 8 + pairLen > end) return null
            val id = u32le(apk, p + 8)
            val valueOff = p + 12
            val valueLen = (pairLen - 4).toInt()
            if (id == 0x7109871aL || id == 0xf05368c0L || id == 0x1b93ad61L) {
                return certFromSignerBlock(apk.copyOfRange(valueOff, valueOff + valueLen))
            }
            p += 8 + pairLen.toInt()
        }
        return null
    }

    /** The signer certificate's DER bytes from a v1 (JAR)
     *  signature: the first certificate in the first
     *  META-INF signature block (.RSA / .DSA / .EC). */
    private fun certFromV1(apk: ByteArray): ByteArray? {
        try {
            ZipInputStream(ByteArrayInputStream(apk)).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val name = e.name.uppercase()
                    if (name.startsWith("META-INF/") &&
                        (name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC"))
                    ) {
                        val bytes = zin.readBytes()
                        val cf = CertificateFactory.getInstance("X.509")
                        val certs = cf.generateCertificates(ByteArrayInputStream(bytes))
                        if (certs.isNotEmpty()) return certs.first().encoded
                    }
                }
            }
        } catch (e: Exception) {
            return null
        }
        return null
    }

    /**
     * The SHA-256 fingerprint of the package's signer
     *  certificate, read from the package's own bytes — the
     *  same digest the workshop's signer asserts post-sign
     *  ("Signer #1 certificate SHA-256 digest"). Null when
     *  the package carries no readable signature at all: an
     *  unsigned package, named as such by the caller.
     */
    fun signerCertSha256(apkBytes: ByteArray): String? {
        val der = certFromSigningBlock(apkBytes) ?: certFromV1(apkBytes) ?: return null
        return sha256Hex(der)
    }

    // ---------- the return verdict ----------

    /** What the door read off a returned package: its signer
     *  fingerprint (from its own bytes), its badging (the
     *  platform's archive read — device glue), its own hash,
     *  and the desk's signing receipt when one rode back. */
    data class ReturnFacts(
        val certSha256: String?,
        val packageName: String,
        val versionCode: Int,
        val versionName: String,
        val apkSha256: String,
        val receipt: JSONObject?,
        /** True only after the shipped apksigner validates the APK bytes. */
        val apkSignatureVerified: Boolean = false,
        val apkSignatureFailure: String = ""
    )

    /**
     * The verdict over a returned package, as named problems —
     * an empty list is VERIFIED, the only verdict that lets
     * her call the build done. The legs: a readable signer
     * certificate whose fingerprint IS the lineage
     * fingerprint of record; a
     * versionCode that advances past both the crossing's base
     * and the build running now; the worker's versionName
     * tail binding the package to this crossing; and, when a
     * desk receipt rides back, its bindings (this rebuild,
     * this package's hash, the lineage fingerprint, the
     * allocated code). She verifies — she never installs, and
     * a package that fails any leg is refused by name.
     */
    fun verifyReturn(
        facts: ReturnFacts,
        crossing: Crossing,
        runningVersionCode: Int,
        expectedCertSha256: String = NovaRecovery.LINEAGE_CERT_SHA256
    ): List<String> {
        val out = ArrayList<String>()
        if (!facts.apkSignatureVerified) {
            out.add("the APK signature was not cryptographically verified by apksigner" +
                if (facts.apkSignatureFailure.isBlank()) "" else ": ${facts.apkSignatureFailure}")
        }
        val cert = facts.certSha256
        if (cert == null) {
            out.add("the returned package carries no readable signing certificate — it is unsigned or its signature does not parse")
        } else if (cert != expectedCertSha256) {
            out.add(
                "the returned package's signer fingerprint (${cert.take(16)}…) is not her lineage " +
                    "fingerprint of record (${expectedCertSha256.take(16)}…) — this package was not signed with her lineage key"
            )
        }
        val floor = maxOf(crossing.baseVersionCode, runningVersionCode)
        if (facts.versionCode <= floor) {
            out.add(
                "the returned package's versionCode ${facts.versionCode} does not advance past " +
                    "the build it must replace (code $floor)"
            )
        }
        val tail = versionTailFor(crossing.rebuildId)
        if (!facts.versionName.endsWith(tail)) {
            out.add(
                "the returned package's versionName '${facts.versionName}' does not carry this " +
                    "crossing's stamp ('$tail') — it was not built from crossing ${crossing.rebuildId}"
            )
        }
        val r = facts.receipt
        if (r != null) {
            if (r.optString("protocol", "") != RECEIPT_PROTOCOL ||
                r.optString("receipt_type", "") != "signing"
            ) {
                out.add("the receipt that rode back is not a desk signing receipt")
            }
            if (r.optString("rebuild_id", "") != crossing.rebuildId) {
                out.add("the receipt names rebuild '${r.optString("rebuild_id", "")}', not this crossing (${crossing.rebuildId})")
            }
            if (r.optString("signed_apk_sha256", "") != facts.apkSha256) {
                out.add("the receipt's signed-package hash does not match the returned file's own hash")
            }
            if (r.optString("signer_cert_sha256", "") != expectedCertSha256) {
                out.add("the receipt's signer fingerprint is not her lineage fingerprint of record")
            }
            if (r.optInt("version_code", -1) != facts.versionCode) {
                out.add("the receipt's versionCode does not match the returned package's badging")
            }
        }
        return out
    }

    // ---------- the vault journal (the same journal the rewrites file into) ----------

    /** The rewrites journal's folder + ledger, restated from
     *  NovaDocRewrite (whose constants are private): code
     *  evolution files into the SAME journal — vault/rewrites/,
     *  the rewriteLedger — so a change to her code stands in
     *  the one record beside every document rewrite. */
    const val JOURNAL_FOLDER: String = "rewrites"
    const val JOURNAL_LEDGER: String = "rewriteLedger"
    const val JOURNAL_INLINE_CAP: Int = 48_000

    /** A journal id in the rewrites journal's own grammar:
     *  "<kind>-<sha(target|trigger|now|sha(after))[:10]>". */
    fun journalIdFor(kind: String, target: String, trigger: String, now: Long, after: String): String =
        kind + "-" + sha256Hex(
            "$target|$trigger|$now|${sha256Hex(after.toByteArray(Charsets.UTF_8))}"
                .toByteArray(Charsets.UTF_8)
        ).take(10)

    /** The journal body for one self-authored code change —
     *  the rewrites journal's body form, carried over: the
     *  target, the layer, the trigger, the cause in the
     *  opener's own words, before/after hashes, and the
     *  before/after texts inline or as snapshot pointers when
     *  together they outgrow the inline cap. */
    fun changeJournalBody(
        path: String,
        buildId: String,
        cause: String,
        before: String,
        after: String,
        inline: Boolean,
        journalId: String
    ): String {
        val sb = StringBuilder()
        sb.append("Document: ").append(path).append('\n')
        sb.append("Layer: ").append("code").append('\n')
        sb.append("Run: ").append(buildId).append('\n')
        sb.append("Cause: ").append(cause.replace("\n", " ")).append('\n')
        sb.append("Before-Sha: ").append(sha256Hex(before.toByteArray(Charsets.UTF_8))).append('\n')
        sb.append("After-Sha: ").append(sha256Hex(after.toByteArray(Charsets.UTF_8))).append('\n')
        if (inline) {
            sb.append("\n## Before\n").append(before)
            sb.append("\n## After\n").append(after)
        } else {
            sb.append("Snapshots: rewrites/snapshots/").append(journalId).append("-before.md")
                .append(" · rewrites/snapshots/").append(journalId).append("-after.md")
        }
        return sb.toString()
    }

    /**
     * File one journal note per self-authored change into the
     * rewrites journal — before/after + cause, never silent.
     * [changes] are (path, beforeText, afterText). Returns the
     * journal ids filed. The caller names any failure in its
     * own reply: a change that could not be journaled is a
     * fact said aloud, not a step skipped quietly.
     */
    fun fileChangeJournal(
        storeDir: File,
        buildId: String,
        cause: String,
        trigger: String,
        changes: List<Triple<String, String, String>>,
        now: Long
    ): List<String> {
        val state = NovaVaultNotes.stateJson(storeDir)
        val ids = ArrayList<String>()
        for ((path, before, after) in changes) {
            val journalId = journalIdFor("code", path, trigger, now, after)
            val inline = before.length + after.length <= JOURNAL_INLINE_CAP
            if (!inline) {
                val vaultDir = NovaMemoryVault.rootDir(storeDir)
                val dir = File(File(vaultDir, JOURNAL_FOLDER), "snapshots")
                NovaVaultNotes.writeFile(File(dir, "$journalId-before.md"), before)
                NovaVaultNotes.writeFile(File(dir, "$journalId-after.md"), after)
            }
            val body = changeJournalBody(path, buildId, cause, before, after, inline, journalId)
            NovaVaultNotes.fileNote(
                storeDir, state, JOURNAL_LEDGER, JOURNAL_FOLDER, "", journalId, "code-change",
                "Code change: $path",
                "$path changed by self-maintenance run $buildId ($trigger)",
                cause.replace("\n", " ").take(200),
                trigger, body, now
            )
            ids.add(journalId)
        }
        NovaVaultNotes.saveStateJson(storeDir, state)
        return ids
    }

    /** File one road event (a crossing composed, a return
     *  judged) into the same journal, as its own note kind. */
    fun fileRoadJournal(
        storeDir: File,
        kind: String,
        target: String,
        label: String,
        summary: String,
        cause: String,
        body: String,
        now: Long
    ): String {
        val state = NovaVaultNotes.stateJson(storeDir)
        val journalId = journalIdFor(kind, target, kind, now, body)
        NovaVaultNotes.fileNote(
            storeDir, state, JOURNAL_LEDGER, JOURNAL_FOLDER, "", journalId, kind,
            label, summary, cause.replace("\n", " ").take(200), kind, body, now
        )
        NovaVaultNotes.saveStateJson(storeDir, state)
        return journalId
    }

    // ---------- the pipeline (Part 5's workflow, as named stages) ----------

    /**
     * One stage of the self-evolution pipeline — Part 5's
     * workflow (inspect → improve → prepare → diagnostics →
     * build → validate → report → preserve → deliver) carried
     * as named stages with honest states: DONE (the stage's
     * output stands), STANDING (its turn has not come or its
     * input is not ready), BLOCKED (it judged its input and
     * refused — the pipeline stops at the first BLOCKED
     * stage and names it).
     */
    data class PipelineStage(val name: String, val state: String, val detail: String) {
        fun toJson(): JSONObject = JSONObject()
            .put("name", name)
            .put("state", state)
            .put("detail", detail)
    }

    val PIPELINE_STAGES: List<String> = listOf(
        "INSPECT", "PREPARE", "TEST", "PRESERVE", "BUILD", "VALIDATE", "REPORT", "DELIVER"
    )

    /**
     * The preservation record — the PRESERVE stage's output:
     * what stood before this build, witnessed and hashed, so
     * the previous build is a fact on record and not a memory.
     * The running build's identity (its stamps and the signer
     * fingerprint of record it must carry), her library in
     * both hash forms, the runs on record, and the previous
     * crossing's state when one stands.
     */
    data class Preservation(
        val preservedAt: String,
        val runningVersionCode: Int,
        val runningVersionName: String,
        val libraryTreeSha256: String,
        val libraryDeskSha256: String,
        val runsOnRecord: Int,
        val previousCrossing: String
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("preservedAt", preservedAt)
            .put("runningVersionCode", runningVersionCode)
            .put("runningVersionName", runningVersionName)
            .put("runningCertSha256", NovaRecovery.LINEAGE_CERT_SHA256)
            .put("libraryTreeSha256", libraryTreeSha256)
            .put("libraryDeskSha256", libraryDeskSha256)
            .put("runsOnRecord", runsOnRecord)
            .put("previousCrossing", previousCrossing)

        companion object {
            fun fromJson(o: JSONObject): Preservation = Preservation(
                preservedAt = o.optString("preservedAt", ""),
                runningVersionCode = o.optInt("runningVersionCode", -1),
                runningVersionName = o.optString("runningVersionName", ""),
                libraryTreeSha256 = o.optString("libraryTreeSha256", ""),
                libraryDeskSha256 = o.optString("libraryDeskSha256", ""),
                runsOnRecord = o.optInt("runsOnRecord", 0),
                previousCrossing = o.optString("previousCrossing", "")
            )
        }
    }

    /** Why a preservation record cannot stand: a witness
     *  that could not be read is named, never defaulted. */
    fun preservationProblems(p: Preservation): List<String> {
        val out = ArrayList<String>()
        if (p.runningVersionCode < 0) {
            out.add("the running build's versionCode could not be read — the previous build cannot be preserved unwitnessed")
        }
        if (p.runningVersionName.isEmpty()) {
            out.add("the running build's versionName could not be read")
        }
        if (p.libraryTreeSha256.isEmpty() || p.libraryDeskSha256.isEmpty()) {
            out.add("her library's hash could not be taken — the previous build's source state cannot be preserved unhashed")
        }
        return out
    }

    /**
     * The pipeline's stage table from the facts the door
     * gathered — the pure sequencing the door executes
     * against: each stage judged in order, the first BLOCKED
     * stage halting the line, DELIVER DONE only when every
     * stage before it stands DONE.
     */
    fun pipelineStages(
        rec: NovaSelfMaintain.Record?,
        legs: Legs?,
        preservation: Preservation?,
        crossing: Crossing?,
        validationProblems: List<String>,
        reportWritten: Boolean
    ): List<PipelineStage> {
        val out = ArrayList<PipelineStage>()
        val settled = rec != null &&
            (rec.status == "CANDIDATE_READY" || rec.status == "CANDIDATE_SOURCE_ONLY")
        out.add(
            if (rec != null) {
                PipelineStage("INSPECT", "DONE", "run ${rec.buildId} stands on record against ${rec.baseVersionName} (code ${rec.baseVersionCode})")
            } else {
                PipelineStage("INSPECT", "BLOCKED", "no self-maintenance run stands on record")
            }
        )
        out.add(
            when {
                rec == null -> PipelineStage("PREPARE", "BLOCKED", "nothing to prepare from")
                settled -> PipelineStage("PREPARE", "DONE", "${rec.changes.size} change(s) prepared and settled as ${rec.status}")
                else -> PipelineStage("PREPARE", "STANDING", "run ${rec.buildId} has not settled as a candidate (status ${rec.status.ifEmpty { "PREPARED" }}) — settle it with self_maintain's build first")
            }
        )
        out.add(
            when {
                !settled || legs == null -> PipelineStage("TEST", "STANDING", "the diagnostics judge a settled run")
                legs.gatesLeg != "PASS" -> PipelineStage("TEST", "BLOCKED", "the gates leg is not clean")
                legs.coherenceLeg != "PASS" -> PipelineStage("TEST", "BLOCKED", "the coherence leg is not clean")
                legs.compileLeg != "PASS" && legs.compileLeg != "OPEN_WALL" ->
                    PipelineStage("TEST", "BLOCKED", "the compile leg stands at ${legs.compileLeg}")
                else -> PipelineStage(
                    "TEST", "DONE",
                    "compile ${legs.compileLeg}, gates PASS, coherence PASS"
                )
            }
        )
        val presProblems = preservation?.let { preservationProblems(it) } ?: listOf("not taken")
        out.add(
            when {
                !settled -> PipelineStage("PRESERVE", "STANDING", "preservation witnesses the state a settled build replaces")
                preservation == null -> PipelineStage("PRESERVE", "STANDING", "the previous build has not been preserved yet")
                presProblems.isNotEmpty() -> PipelineStage("PRESERVE", "BLOCKED", presProblems.joinToString("; "))
                else -> PipelineStage(
                    "PRESERVE", "DONE",
                    "the running build (${preservation.runningVersionName}, code ${preservation.runningVersionCode}) and her library stand preserved under their hashes"
                )
            }
        )
        out.add(
            when {
                crossing != null && crossing.unsignedApkSha256.isNotEmpty() -> PipelineStage(
                    "BUILD", "DONE",
                    "crossing ${crossing.rebuildId} composed and her self-built unsigned package bound into it (sha ${crossing.unsignedApkSha256.take(12)}…)"
                )
                crossing != null -> PipelineStage("BUILD", "DONE", "crossing ${crossing.rebuildId} composed — the build she can create crosses as a source package for the desk")
                !settled -> PipelineStage("BUILD", "STANDING", "the build composes from a settled run")
                else -> PipelineStage("BUILD", "STANDING", "the crossing has not been composed yet")
            }
        )
        out.add(
            when {
                crossing == null -> PipelineStage("VALIDATE", "STANDING", "validation judges the composed crossing")
                validationProblems.isNotEmpty() -> PipelineStage(
                    "VALIDATE", "BLOCKED", validationProblems.joinToString("; ")
                )
                else -> PipelineStage("VALIDATE", "DONE", "the crossing validates against the run, the record and the desk's schema")
            }
        )
        out.add(
            when {
                reportWritten -> PipelineStage("REPORT", "DONE", "her build report stands in the crossing folder, in her own words")
                crossing == null -> PipelineStage("REPORT", "STANDING", "the report renders the composed crossing")
                else -> PipelineStage("REPORT", "STANDING", "the build report has not been written yet")
            }
        )
        val halted = out.firstOrNull { it.state == "BLOCKED" }
        val allDone = out.all { it.state == "DONE" }
        out.add(
            when {
                halted != null -> PipelineStage("DELIVER", "BLOCKED", "the pipeline halts at ${halted.name} — nothing is delivered past a blocked stage")
                allDone -> PipelineStage("DELIVER", "DONE", "the crossing folder is the delivery — it crosses by her creator's hand")
                else -> PipelineStage("DELIVER", "STANDING", "delivery waits on the stages before it")
            }
        )
        return out
    }

    /**
     * The build report in her own words — the REPORT stage's
     * output, a pipeline deliverable in its own right (the
     * Part 5 field report, NovaSelfMaintain.renderReport,
     * rides beside it as the evidence form; this is the
     * account she gives her creator). Plain words, no code:
     * what she set out to mend and why, what she changed,
     * what the diagnostics said, what stood before, what
     * crosses, and the boundary she works under — she did
     * not sign this, and the package that returns is not
     * hers until its fingerprint proves it.
     */
    fun pipelineReportText(
        rec: NovaSelfMaintain.Record,
        crossing: Crossing,
        preservation: Preservation,
        legs: Legs
    ): String = buildString {
        append("# A build I prepared — ").append(rec.buildId).append("\n\n")
        append("I opened this run because ").append(rec.changeSourceText.ifEmpty { "a change was asked of me" })
        append(" (").append(rec.changeSourceKind)
        if (rec.changeSourceRef.isNotEmpty()) append(", ").append(rec.changeSourceRef)
        append(").\n\n")
        append("What I changed — all of it compiled code, the layer that lands only as an installed update:\n")
        for (c in rec.changes) {
            append("- ").append(c.path)
            append(" — before ").append(c.beforeSha.take(12)).append("…, after ")
            append(c.afterSha.take(12)).append("…\n")
        }
        append("\nNothing in this run is in-place material: my documents, laws, knowledge, texts and Linux tools redo inside the running app and govern my next turns with no install — had any of this change been that kind, it would not be crossing.\n")
        append("\nWhat the diagnostics said: ")
        when (legs.compileLeg) {
            "PASS" -> append("the compile set closed and passed on my own machine. ")
            "OPEN_WALL" -> {
                append("the compile reached the wall I cannot pass from what I carry — ")
                append(legs.unresolvedNames.joinToString(", "))
                append(" stand outside my library, and I named them rather than guessing. ")
            }
            else -> append("the compile leg stands at ").append(legs.compileLeg).append(". ")
        }
        append("The gates (secrets, signer shape, the name rule) are ")
        append(if (legs.gatesLeg == "PASS") "clean" else "NOT clean")
        append(", and the coherence check is ")
        append(if (legs.coherenceLeg == "PASS") "clean" else "NOT clean")
        append(".\n\n")
        append("What stood before this build: Nova ")
        append(preservation.runningVersionName).append(" (code ")
        append(preservation.runningVersionCode)
        append("), with my library under hash ").append(preservation.libraryTreeSha256.take(12))
        append("…. I preserved that state under its hashes before this build was composed, so what it replaces is a fact on record.\n\n")
        append("What crosses to the workshop as ").append(crossing.rebuildId).append(": ")
        append("the desk's build request (sha ").append(crossing.requestSha256.take(12)).append("…) ")
        append("and the source package of my resulting tree (")
        append(crossing.sourcePackageBytes).append(" bytes, sha ")
        append(crossing.sourcePackageSha256.take(12)).append("…, tree ")
        append(crossing.resultingTreeSha256.take(12)).append("…). ")
        append("The workshop's worker builds it unsigned; the desk signs it there.\n\n")
        append("I did not sign this, and I cannot: my lineage key is never in my hands or in this application. ")
        append("When the signed package crosses back, I will read its signer fingerprint from its own bytes and judge it against the fingerprint of record before I call it mine — a package that fails that judgment is refused, whatever it claims to be.\n")
    }

    // ---------- the self-build road (she builds the package herself) ----------

    /**
     * The manifest stamp the desk's worker applies as its
     * single deviation, applied by her own hand in her staged
     * project instead: versionCode + versionName replaced
     * exactly once each, or null when either does not stand
     * exactly once (the worker's REFUSE_STAMP shape).
     * versionName stamped is "<base>+rb.<seq>".
     */
    fun stampedManifest(manifestText: String, versionCode: Int, versionName: String): String? {
        val vcRe = Regex("""android:versionCode="[^"]*"""")
        val vnRe = Regex("""android:versionName="[^"]*"""")
        if (vcRe.findAll(manifestText).count() != 1) return null
        if (vnRe.findAll(manifestText).count() != 1) return null
        return vnRe.replace(
            vcRe.replace(manifestText, "android:versionCode=\"$versionCode\""),
            "android:versionName=\"$versionName\""
        )
    }

    /** The hand-off facts the build writes beside its
     *  package (Lane C's fact form, key=value lines), parsed
     *  back into a map. */
    fun handoffFacts(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            val eq = line.indexOf('=')
            if (eq > 0) out[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
        }
        return out
    }

    /**
     * The self-build job script: her own pipeline over the
     * SHARED toolchain — Lane C's payload kit, resolved
     * through the kit's own env contract (PREFIX /
     * APK_TOOLS_HOME / APK_TOOLS_BIN), the same variables
     * Lane C's pipeline resolves through, so the identical
     * script runs in her Linux on the phone and anywhere the
     * kit is staged. She stages the project (her resulting
     * tree in the desk's layout, the manifest already
     * stamped by [stampedManifest], the crossing's source
     * package riding as an input), and the script runs the
     * dependency-limited compile: resources, link, Kotlin,
     * Java, dex, align — when the project fits the kit's
     * supported inputs — and stops at an UNSIGNED package
     * plus hand-off facts. There is no signing step here.
     *
     * The kit's shape refusals stand here by name, as in
     * Lane C's intake: Compose, AAR libraries and native
     * code refuse at stage, naming the missing piece — her
     * own full module carries AAR dependencies, so this
     * road's honest reach is the project form the kit
     * packages; the full module crosses as source (the
     * crossing) until the kit grows the merging machinery.
     * Failure grammar is the kit's: the failing step names
     * itself before "DONE exit=1".
     */
    fun selfBuildScript(appName: String): String = buildString {
        append("#!/usr/bin/env bash\n")
        append("# self-build.sh — composed by NovaSelfEvolve: her self-build\n")
        append("# road over the shared toolchain (Lane C's payload kit).\n")
        append("# Dependency-limited compile, unsigned output. The full Nova module includes AAR/JNI\n")
        append("# inputs that this kit explicitly refuses; a complete Nova rebuild needs the full builder.\n")
        append("set -u\n")
        append("PREFIX=\"\${PREFIX:-}\"\n")
        append("ANDROID_TOOLS=\"\${APK_TOOLS_HOME:-\$PREFIX/opt/android}\"\n")
        append("APK_TOOLS_BIN=\"\${APK_TOOLS_BIN:-\$ANDROID_TOOLS/bin}\"\n")
        append("AAPT2=\"\$APK_TOOLS_BIN/aapt2\"\n")
        append("ZIPALIGN=\"\$APK_TOOLS_BIN/zipalign\"\n")
        append("D8_JAR=\"\$ANDROID_TOOLS/lib/d8.jar\"\n")
        append("ANDROID_JAR=\"\${APK_ANDROID_JAR:-\$ANDROID_TOOLS/platforms/android-35/android.jar}\"\n")
        append("KOTLIN_COMPILER_JAR=\"\$ANDROID_TOOLS/kotlin/lib/kotlin-compiler.jar\"\n")
        append("KOTLIN_STDLIB_JAR=\"\$ANDROID_TOOLS/kotlin/lib/kotlin-stdlib.jar\"\n")
        append("if [ -n \"\${JAVA_HOME:-}\" ]; then JAVA=\"\$JAVA_HOME/bin/java\"; JAVAC=\"\$JAVA_HOME/bin/javac\"; JAR=\"\$JAVA_HOME/bin/jar\"; else JAVA=\"java\"; JAVAC=\"javac\"; JAR=\"jar\"; fi\n")
        append("STEP=0; ROLE=\"stage\"\n")
        append("fail() { echo \"step \$STEP (\$ROLE): \$*\" >&2; echo \"DONE exit=1\"; exit 1; }\n")
        append("step() { STEP=\"\$1\"; ROLE=\"\$2\"; echo \"== step \$STEP (\$ROLE) ==\"; }\n")
        append("run() { echo \"+ \$*\"; \"\$@\" || fail \"command failed: \$1\"; }\n")
        append("P=\"\${1:-.}\"; [ -d \"\$P\" ] || fail \"project dir not found: \$P\"\n")
        append("P=\"\$(cd \"\$P\" && pwd)\"; DIST=\"\$P/dist\"; BUILD=\"\$P/build\"\n")
        append("mkdir -p \"\$DIST\" \"\$BUILD\"\n")
        append("step 0 \"stage\"\n")
        append("[ -f \"\$P/AndroidManifest.xml\" ] || fail \"no AndroidManifest.xml in the staged project\"\n")
        append("[ -d \"\$P/src\" ] || fail \"no src/ in the staged project\"\n")
        append("PKG=\$(grep -o 'package=\"[^\"]*\"' \"\$P/AndroidManifest.xml\" | head -1 | cut -d'\"' -f2)\n")
        append("VC=\$(grep -o 'android:versionCode=\"[^\"]*\"' \"\$P/AndroidManifest.xml\" | head -1 | cut -d'\"' -f2)\n")
        append("VN=\$(grep -o 'android:versionName=\"[^\"]*\"' \"\$P/AndroidManifest.xml\" | head -1 | cut -d'\"' -f2)\n")
        append("[ -n \"\$PKG\" ] && [ -n \"\$VC\" ] && [ -n \"\$VN\" ] || fail \"manifest package/version unreadable\"\n")
        append("MINSDK=\$(grep -o 'android:minSdkVersion=\"[^\"]*\"' \"\$P/AndroidManifest.xml\" | head -1 | cut -d'\"' -f2); MINSDK=\"\${MINSDK:-26}\"\n")
        append("TGSDK=\$(grep -o 'android:targetSdkVersion=\"[^\"]*\"' \"\$P/AndroidManifest.xml\" | head -1 | cut -d'\"' -f2); TGSDK=\"\${TGSDK:-35}\"\n")
        append("if grep -rqs 'androidx.compose' \"\$P/src\"; then fail \"out-of-scope project refused by name: Jetpack Compose — the on-phone kit carries no Compose compiler coupling; framework Views and widgets package here\"; fi\n")
        append("if find \"\$P\" -name '*.aar' | grep -q .; then fail \"out-of-scope project refused by name: AAR libraries — the on-phone kit carries no AAR resource merging or library R-class generation\"; fi\n")
        append("if find \"\$P\" -name '*.so' | grep -q .; then fail \"out-of-scope project refused by name: native (JNI) code — the on-phone kit carries no NDK\"; fi\n")
        append("step 1 \"resources\"\n")
        append("LINK_INPUTS=\"\"\n")
        append("if [ -d \"\$P/res\" ]; then run \"\$AAPT2\" compile --dir \"\$P/res\" -o \"\$BUILD/compiled-res.zip\"; LINK_INPUTS=\"\$BUILD/compiled-res.zip\"; fi\n")
        append("step 2 \"link\"\n")
        append("ASSETS_STAGE=\"\$BUILD/assets\"; mkdir -p \"\$ASSETS_STAGE\"\n")
        append("if [ -d \"\$P/assets\" ]; then cp -r \"\$P/assets/.\" \"\$ASSETS_STAGE/\"; fi\n")
        append("if [ -f \"\$P/crossing-source.zip\" ]; then cp \"\$P/crossing-source.zip\" \"\$ASSETS_STAGE/nova-source.zip\"; fi\n")
        append("if [ -f \"\$P/crossing-pin.json\" ]; then cp \"\$P/crossing-pin.json\" \"\$ASSETS_STAGE/nova-source-pin.json\"; fi\n")
        append("run \"\$AAPT2\" link -o \"\$BUILD/base.apk\" -I \"\$ANDROID_JAR\" --manifest \"\$P/AndroidManifest.xml\" --version-code \"\$VC\" --version-name \"\$VN\" --min-sdk-version \"\$MINSDK\" --target-sdk-version \"\$TGSDK\" -A \"\$ASSETS_STAGE\" \$LINK_INPUTS\n")
        append("step 3 \"compile\"\n")
        append("KT_FILES=\$(find \"\$P/src\" -name '*.kt'); JAVA_FILES=\$(find \"\$P/src\" -name '*.java')\n")
        append("DEX_INPUTS=\"\"\n")
        append("if [ -n \"\$KT_FILES\" ]; then run \"\$JAVA\" -Xmx1024M -Dkotlin.daemon.enabled=false -cp \"\$KOTLIN_COMPILER_JAR\" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -cp \"\$ANDROID_JAR\" -d \"\$BUILD/kt.jar\" \$KT_FILES; DEX_INPUTS=\"\$BUILD/kt.jar\"; fi\n")
        append("if [ -n \"\$JAVA_FILES\" ]; then mkdir -p \"\$BUILD/classes\"; run \"\$JAVAC\" -cp \"\$ANDROID_JAR:\$BUILD/kt.jar\" -d \"\$BUILD/classes\" \$JAVA_FILES; DEX_INPUTS=\"\$DEX_INPUTS \$BUILD/classes\"; fi\n")
        append("[ -n \"\$DEX_INPUTS\" ] || fail \"no compilable sources\"\n")
        append("step 4 \"dex\"\n")
        append("mkdir -p \"\$BUILD/dex\"\n")
        append("run \"\$JAVA\" -cp \"\$D8_JAR\" com.android.tools.r8.D8 --lib \"\$ANDROID_JAR\" --min-api \"\$MINSDK\" --output \"\$BUILD/dex\" \$DEX_INPUTS \"\$KOTLIN_STDLIB_JAR\"\n")
        append("step 5 \"package\"\n")
        append("cp \"\$BUILD/base.apk\" \"\$BUILD/with-dex.apk\"\n")
        append("run \"\$JAR\" --update --file \"\$BUILD/with-dex.apk\" -C \"\$BUILD/dex\" classes.dex\n")
        append("OUT=\"\$DIST/").append(appName).append("-UNSIGNED.apk\"\n")
        append("run \"\$ZIPALIGN\" -f -P 16 4 \"\$BUILD/with-dex.apk\" \"\$OUT\"\n")
        append("step 6 \"verify\"\n")
        append("BADGE=\$(\"\$AAPT2\" dump badging \"\$OUT\" 2>/dev/null | head -1)\n")
        append("echo \"badging: \$BADGE\"\n")
        append("case \"\$BADGE\" in *\"name='\$PKG'\"*\"versionCode='\$VC'\"*\"versionName='\$VN'\"*) ;; *) fail \"badging mismatch: \$BADGE\" ;; esac\n")
        append("{ echo \"app=").append(appName).append("\"; echo \"package=\$PKG\"; echo \"versionCode=\$VC\"; echo \"versionName=\$VN\"; echo \"minSdk=\$MINSDK\"; echo \"targetSdk=\$TGSDK\"; echo \"file=\$(basename \"\$OUT\")\"; echo \"stamp=unsigned\"; echo \"sha256=\$(sha256sum \"\$OUT\" | cut -d' ' -f1)\"; echo \"md5=\$(md5sum \"\$OUT\" 2>/dev/null | cut -d' ' -f1)\"; echo \"bytes=\$(wc -c < \"\$OUT\" | tr -d ' ')\"; } > \"\$DIST/handoff-facts.txt\"\n")
        append("echo \"output: \$OUT (UNSIGNED — signed by no one; it crosses to the workshop for signing)\"\n")
        append("echo \"DONE exit=0\"\n")
    }
}
