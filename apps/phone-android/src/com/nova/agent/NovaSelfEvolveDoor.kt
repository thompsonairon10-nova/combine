package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The self-evolution door (tool `self_evolve`): the crossing
 * half of self-maintenance, the Part 5 pipeline as named
 * stages, and the self-build road.
 *
 * A settled self_maintain run (self_maintain prepare + build)
 * is the input: her authored change set, closure-compiled and
 * gated on this phone, standing in the record validateRecord
 * vouches for. The door:
 *
 *  - compose: rebuilds the run's resulting tree in the desk's
 *    layout and hashes, composes the desk's build request
 *    (nova-build-request/1) and the crossing folder —
 *    request.json, the full resulting-tree source package,
 *    and the Part 5 field report. Nothing is sent anywhere:
 *    the folder is the whole crossing material and it travels
 *    by the creator's hand.
 *  - pipeline: runs Part 5's workflow as named stages over
 *    the run — inspect, prepare, diagnostics/tests, PRESERVE
 *    the previous build (a named stage: her standing base's
 *    identity pinned under its hashes before anything
 *    crosses), create the build, validate it against the
 *    desk's own checks, REPORT in her own words (a pipeline
 *    output standing in its own file), deliver. A stage that
 *    cannot stand halts the pipeline by name.
 *  - build: the dependency-limited self-build road — she stages
 *    the run's resulting tree in her Linux and runs the kit.
 *    AAR and JNI inputs are refused, so it cannot rebuild Nova's
 *    current full module. Compatible projects produce an
 *    UNSIGNED package bound into the crossing by its hashes
 *    (artifact.json). There is no signing or install step here.
 *  - verify_return: judges the package that crossed back by
 *    its own bytes — signer certificate read from the signing
 *    block, badging read from the package — against the
 *    lineage fingerprint of record and the crossing it
 *    answers. A package that fails is refused, whatever it
 *    claims to be.
 *
 * Self-redoing's two layers stand in this door's shape: the
 * changes that cross are compiled code, which lands only as
 * an installed update; in-place material (her documents,
 * laws, knowledge, texts and Linux tools) never crosses —
 * the core's layer judgment refuses it here by name and
 * routes it to the roads that redo it inside the running
 * app.
 *
 * HARD BOUNDARY (the lane's, standing): no lineage key
 * material is read, held or requested here; nothing signs
 * inside the app with Nova's update identity; no road here
 * installs her own unsigned or separately-signed package as
 * herself. The trusted build environment signs on the workshop
 * side; installation rides the ordinary update road, which
 * verifies the lineage signer and leaves the owner's confirm
 * tap to Android.
 *
 * The door writes nothing into her carried library and
 * nothing into a run's record — crossings stand in their own
 * folder, and every crossing, preservation, self-build and
 * verdict is journaled into the vault beside the document
 * rewrites (the same ledger), never silent.
 */
object NovaSelfEvolveDoor {

    const val SELF_EVOLVE_DESC =
        "Self-evolution: the crossing, the Part 5 pipeline and the self-build road for a settled " +
            "self-maintenance run. Two layers: documents, laws, knowledge, texts and her Linux tools redo " +
            "IN PLACE inside the running app (the rewrite, vault and tool roads); compiled code crosses. " +
            "For source fixes from inside Nova, use the source workshop: open the writable copy, edit and inspect the diff, then run its compile check and file the reviewed diff. The pristine carried source stays untouched. " +
            "Actions: 'pipeline' runs the self-maintenance workflow as named stages over a run " +
            "(build_id required): inspect, prepare, diagnostics, preserve the previous build, create the " +
            "build, validate, report in her own words, deliver — the crossing folder lands ready for the " +
            "creator's hand. 'compose' composes just the crossing for a settled run. 'build' runs her " +
            "self-build: the dependency-limited kit in her Linux; it refuses AAR and JNI inputs, so it " +
            "cannot yet rebuild Nova's current full module. Compatible projects produce an UNSIGNED package " +
            "bound into the crossing by its hashes; she never signs. 'crossings' lists the " +
            "crossings and their states. 'status' reads one crossing. 'verify_return' judges the package " +
            "that crossed back (build_id + apk_path, receipt_path optional): signer fingerprint read from " +
            "its own bytes against the lineage fingerprint of record, package, allocated version and the " +
            "desk's receipt — VERIFIED only when every leg stands. The current on-phone self-build is " +
            "unsigned, dependency-limited, and cannot update Nova herself; only the trusted lineage build " +
            "can produce an APK accepted by Nova's updater."

    /** The self_evolve tool in the OpenAI shape. */
    fun oaSelfEvolveTool(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "self_evolve")
                .put("description", SELF_EVOLVE_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("action", JSONObject().put("type", "string").put("description", "pipeline, compose, build, crossings, status or verify_return."))
                                .put("build_id", JSONObject().put("type", "string").put("description", "The self-maintenance run's build id (sm-…), for pipeline, compose, build, status and verify_return."))
                                .put("apk_path", JSONObject().put("type", "string").put("description", "verify_return only: the returned package's path (~/… in her Linux, or a plain path)."))
                                .put("receipt_path", JSONObject().put("type", "string").put("description", "verify_return only: the desk's signing receipt path, when it crossed back with the package. Optional."))
                        )
                        .put("required", JSONArray().put("action"))
                )
        )

    /** The self_evolve tool in the Google shape. */
    fun gSelfEvolveTool(): JSONObject = JSONObject()
        .put("name", "self_evolve")
        .put("description", SELF_EVOLVE_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "object")
                .put(
                    "properties", JSONObject()
                        .put("action", JSONObject().put("type", "STRING").put("description", "pipeline, compose, build, crossings, status or verify_return."))
                        .put("build_id", JSONObject().put("type", "STRING").put("description", "The self-maintenance run's build id (sm-…)."))
                        .put("apk_path", JSONObject().put("type", "STRING").put("description", "verify_return only: the returned package's path."))
                        .put("receipt_path", JSONObject().put("type", "STRING").put("description", "verify_return only: the desk's signing receipt path. Optional."))
                )
                .put("required", JSONArray().put("action"))
        )

    private const val WAIT_MS: Long = 280_000L
    private const val POLL_MS: Long = 3_000L

    fun execute(args: JSONObject): String {
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return "SelfEvolve: no app context stands for the self-evolution door — nothing was run."
        }
        return when (args.optString("action", "").trim().lowercase()) {
            "pipeline" -> pipeline(ctx, args.optString("build_id", "").trim())
            "compose" -> compose(ctx, args.optString("build_id", "").trim())
            "build" -> build(ctx, args.optString("build_id", "").trim())
            "crossings" -> crossings(ctx)
            "status" -> status(ctx, args.optString("build_id", "").trim())
            "verify_return" -> verifyReturn(
                ctx,
                args.optString("build_id", "").trim(),
                args.optString("apk_path", "").trim(),
                args.optString("receipt_path", "").trim()
            )
            else -> "SelfEvolve: name the action — pipeline, compose, build, crossings, status or verify_return."
        }
    }

    // ---------- shared seats (the self_maintain door's forms) ----------

    private fun recordsDir(ctx: Context): File =
        File(ctx.filesDir, NovaSelfMaintain.RECORDS_NAME).apply { mkdirs() }

    private fun runDir(ctx: Context, buildId: String): File =
        File(recordsDir(ctx), buildId)

    private fun recordFile(ctx: Context, buildId: String): File =
        File(runDir(ctx, buildId), "record.json")

    private fun workDir(ctx: Context, buildId: String): File =
        File(File(NovaLinux.homePath(ctx), NovaSelfMaintain.WORK_NAME), buildId)

    private fun library(ctx: Context): File = NovaLinux.sourceDir(ctx)

    private fun loadRecord(ctx: Context, buildId: String): NovaSelfMaintain.Record? {
        val f = recordFile(ctx, buildId)
        if (!f.isFile) return null
        return try {
            NovaSelfMaintain.Record.fromJson(JSONObject(f.readText()))
        } catch (e: Exception) {
            null
        }
    }

    private fun crossingsRoot(ctx: Context): File =
        File(ctx.filesDir, "selfevolve").apply { mkdirs() }

    private fun crossingDir(ctx: Context, buildId: String): File =
        File(crossingsRoot(ctx), buildId)

    private fun loadCrossing(ctx: Context, buildId: String): NovaSelfEvolve.Crossing? {
        val f = File(crossingDir(ctx, buildId), "crossing.json")
        if (!f.isFile) return null
        return try {
            NovaSelfEvolve.Crossing.fromJson(JSONObject(f.readText()))
        } catch (e: Exception) {
            null
        }
    }

    private fun saveCrossing(ctx: Context, buildId: String, crossing: NovaSelfEvolve.Crossing) {
        val dir = crossingDir(ctx, buildId)
        dir.mkdirs()
        File(dir, "crossing.json").writeText(crossing.toJson().toString(2))
    }

    private fun gate(label: String): String? {
        val turnCtx = NovaTurnRegistry.current()
        val verdict = NovaGate.awaitApproval(
            "automation",
            "You asked me to run a self-evolution step in my Linux on your phone: “$label”",
            stopRequested = { turnCtx?.stopRequested == true }
        )
        return when {
            verdict == NovaGate.Verdict.ALLOW -> null
            verdict == NovaGate.Verdict.DENY_STOPPED ->
                "SelfEvolve: stopped at the gate — you stopped the turn while the approval ask was waiting, so nothing was run."
            else -> "SelfEvolve: not approved — ${NovaGate.refusalText(verdict, "Phone automation")}. Nothing was run."
        }
    }

    private fun nowText(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())

    // ---------- shared gates ----------

    /**
     * The crossing's gate, shared by compose, the pipeline's
     * BUILD stage and the self-build: the run must stand
     * settled and clean under the core's judgment, its work
     * folder standing. Returns the refusal text, or null when
     * the crossing may be composed.
     */
    private fun crossingFailure(
        rec: NovaSelfMaintain.Record,
        recordJson: JSONObject,
        work: File
    ): String? {
        val problems = NovaSelfEvolve.crossingProblems(rec, recordJson)
        if (problems.isNotEmpty()) {
            return "SelfEvolve: this run cannot cross:\n- " + problems.joinToString("\n- ")
        }
        if (!work.isDirectory) {
            return "SelfEvolve: the run's work folder is gone — nothing stands to compose the resulting tree from."
        }
        return null
    }

    private data class Composed(
        val crossing: NovaSelfEvolve.Crossing,
        val pkg: NovaSelfEvolve.CrossingPackage
    )

    private var lastAssemblyProblems: List<String> = emptyList()

    /**
     * The assembly half of a crossing: the resulting tree
     * packaged whole, the desk's request composed and checked
     * against the worker's schema mirror, the folder written
     * (request.json, source-package.zip, report.md), the
     * crossing record saved standing AWAITING_RETURN.
     */
    private fun assembleCrossing(
        ctx: Context,
        buildId: String,
        rec: NovaSelfMaintain.Record
    ): Composed? {
        lastAssemblyProblems = emptyList()
        val lib = library(ctx)
        val work = workDir(ctx, buildId)
        val pkg = NovaSelfEvolve.resultingTreePackage(lib, work, rec.changes)
        val packageSha = NovaSelfEvolve.sha256Hex(pkg.zipBytes)
        val libraryHash = NovaSelfEvolve.libraryDeskHash(lib)
        val recFile = recordFile(ctx, buildId)
        val recordSha = if (recFile.isFile) {
            NovaSelfEvolve.sha256Hex(recFile.readBytes())
        } else {
            ""
        }
        val diffShas = rec.changes.associate { c ->
            val df = File(runDir(ctx, buildId), c.diffName)
            c.path to if (df.isFile) NovaSelfEvolve.sha256Hex(df.readBytes()) else ""
        }
        val request = NovaSelfEvolve.composeBuildRequest(
            rec, recordSha, libraryHash, pkg, packageSha, diffShas
        )
        val schemaProblems = NovaSelfEvolve.buildRequestProblems(request, pkg)
        if (schemaProblems.isNotEmpty()) {
            lastAssemblyProblems = schemaProblems
            return null
        }
        val dir = crossingDir(ctx, buildId)
        dir.mkdirs()
        val requestText = request.toString(2)
        File(dir, "request.json").writeText(requestText)
        File(dir, "source-package.zip").writeBytes(pkg.zipBytes)
        File(dir, "report.md").writeText(NovaSelfMaintain.renderReport(rec))
        val legs = NovaSelfEvolve.legsFor(rec)
        val crossing = NovaSelfEvolve.Crossing(
            rebuildId = NovaSelfEvolve.rebuildIdFor(buildId),
            buildId = buildId,
            composedAt = nowText(),
            baseVersionCode = rec.baseVersionCode,
            baseVersionName = rec.baseVersionName,
            requestSha256 = NovaSelfEvolve.sha256Hex(requestText.toByteArray()),
            sourcePackageSha256 = packageSha,
            sourcePackageBytes = pkg.zipBytes.size,
            resultingTreeSha256 = pkg.treeSha256,
            libraryTreeSha256 = libraryHash,
            compileLeg = legs.compileLeg,
            status = "AWAITING_RETURN",
            returnedApkSha256 = "",
            verdictProblems = emptyList()
        )
        saveCrossing(ctx, buildId, crossing)
        return Composed(crossing, pkg)
    }

    // ---------- compose ----------

    private fun compose(ctx: Context, buildId: String): String {
        if (buildId.isEmpty()) {
            return "SelfEvolve: name the run — build_id of a settled self_maintain run."
        }
        gate("compose the workshop crossing for self-maintenance run $buildId")?.let { return it }
        val rec = loadRecord(ctx, buildId)
            ?: return "SelfEvolve: no self-maintenance run stands under $buildId."
        val recordJson = try {
            JSONObject(recordFile(ctx, buildId).readText())
        } catch (e: Exception) {
            return "SelfEvolve: the run's record does not read back — nothing crosses on a record that cannot be read."
        }
        crossingFailure(rec, recordJson, workDir(ctx, buildId))?.let { return it }
        val composed = assembleCrossing(ctx, buildId, rec)
            ?: return "SelfEvolve: the crossing would not stand the desk's own checks:\n- " +
                lastAssemblyProblems.joinToString("\n- ")
        val crossing = composed.crossing
        val journalLine = journalRoad(
            ctx, buildId, "crossing",
            "Crossing composed: ${crossing.rebuildId}",
            "crossing ${crossing.rebuildId} composed from run $buildId",
            rec.changeSourceText,
            "The resulting tree (${composed.pkg.fileCount} files, package sha256 " +
                "${crossing.sourcePackageSha256}, tree ${crossing.resultingTreeSha256}) and the desk's " +
                "build request (sha256 ${crossing.requestSha256}) stand in the crossing folder, " +
                "composed from settled run $buildId. The folder crosses by the creator's hand; " +
                "nothing was sent anywhere by the door."
        )
        try {
            NovaJournal.write(
                "self-evolve", "crossing",
                "Crossing ${crossing.rebuildId} composed for run $buildId: resulting tree " +
                    "${composed.pkg.fileCount} files, package sha ${crossing.sourcePackageSha256.take(12)}…"
            )
        } catch (e: Exception) {
            // The crossing folder is the record; the store
            // ring is a courtesy line.
        }
        return buildString {
            append("SelfEvolve: crossing ").append(crossing.rebuildId).append(" composed for run ").append(buildId).append(".\n")
            append("The resulting tree stands whole: ").append(composed.pkg.fileCount)
            append(" files, package sha256 ").append(crossing.sourcePackageSha256.take(16)).append("…, tree ")
            append(crossing.resultingTreeSha256.take(16)).append("…\n")
            append("The crossing folder (selfevolve/").append(buildId).append("/) holds request.json, ")
            append("source-package.zip and report.md — it crosses to the workshop by your hand; the desk ")
            append("allocates the version code, builds, runs its battery and signs there. Nothing was sent ")
            append("anywhere by this door.\n")
            append("When the signed package crosses back, run verify_return with its path — it is not ")
            append("called mine until its signer fingerprint reads as the lineage fingerprint of record.")
            if (journalLine.isNotEmpty()) append("\n").append(journalLine)
        }
    }

    // ---------- crossings / status ----------

    private fun crossings(ctx: Context): String {
        val ids = crossingsRoot(ctx).listFiles()
            ?.filter { it.isDirectory }?.map { it.name }?.sorted()
            ?: emptyList()
        if (ids.isEmpty()) {
            return "SelfEvolve: no crossings stand yet — compose one from a settled self_maintain run."
        }
        return buildString {
            append("SelfEvolve: ").append(ids.size).append(" crossing(s):\n")
            for (id in ids) {
                val c = loadCrossing(ctx, id)
                if (c == null) {
                    append("- ").append(id).append(": the crossing record does not read back\n")
                } else {
                    append("- ").append(id).append(" (").append(c.rebuildId).append("): ").append(c.status)
                    append(" — base ").append(c.baseVersionCode)
                    if (c.unsignedApkSha256.isNotEmpty()) {
                        append(", self-built unsigned package bound")
                    }
                    append("\n")
                }
            }
        }
    }

    private fun status(ctx: Context, buildId: String): String {
        if (buildId.isEmpty()) {
            return "SelfEvolve: name the crossing — build_id."
        }
        val c = loadCrossing(ctx, buildId)
            ?: return "SelfEvolve: no crossing stands under $buildId."
        return buildString {
            append("SelfEvolve: crossing ").append(c.rebuildId).append(" for run ").append(c.buildId).append("\n")
            append("Status: ").append(c.status).append("\n")
            append("Base: ").append(c.baseVersionCode).append(" (").append(c.baseVersionName).append(")")
            append(" — proposed next code ").append(c.baseVersionCode + 1)
            append(" (the desk's registry allocates the real one)\n")
            append("Source package sha256: ").append(c.sourcePackageSha256).append("\n")
            append("Resulting tree: ").append(c.resultingTreeSha256).append("\n")
            append("Request sha256: ").append(c.requestSha256).append("\n")
            append("On-phone compile leg: ").append(c.compileLeg).append("\n")
            if (c.unsignedApkSha256.isNotEmpty()) {
                append("Self-built unsigned package: ").append(c.unsignedApkFile)
                append(" (").append(c.unsignedApkBytes).append(" bytes, sha256 ")
                append(c.unsignedApkSha256.take(16)).append("…) — built by her road on the shared ")
                append("toolchain, signed by no one; it is not her and installs as nothing until the ")
                append("workshop signs a package that crosses back.\n")
            }
            if (c.returnedApkSha256.isNotEmpty()) {
                append("Returned package sha256: ").append(c.returnedApkSha256).append("\n")
            }
            if (c.verdictProblems.isNotEmpty()) {
                append("Verdict problems:\n- ").append(c.verdictProblems.joinToString("\n- ")).append("\n")
            }
            when (c.status) {
                "AWAITING_RETURN" -> append("The signed package has not crossed back yet — it travels by the creator's hand.")
                "VERIFIED" -> append("The returned package stands verified against the lineage fingerprint of record.")
                "RETURN_REFUSED" -> append("The returned package was refused — it does not stand as her update.")
            }
        }
    }

    // ---------- the pipeline (Part 5's workflow, as named stages) ----------

    private fun pipeline(ctx: Context, buildId: String): String {
        if (buildId.isEmpty()) {
            return "SelfEvolve: name the run — build_id of a self_maintain run."
        }
        gate("run the self-evolution pipeline over self-maintenance run $buildId")?.let { return it }
        val rec = loadRecord(ctx, buildId)
            ?: return "SelfEvolve: no self-maintenance run stands under $buildId."
        val recordJson = try {
            JSONObject(recordFile(ctx, buildId).readText())
        } catch (e: Exception) {
            return "SelfEvolve: the run's record does not read back — the pipeline does not run on a record that cannot be read."
        }
        val dir = crossingDir(ctx, buildId)
        dir.mkdirs()
        val legs = NovaSelfEvolve.legsFor(rec)
        val settled = rec.status == "CANDIDATE_READY" || rec.status == "CANDIDATE_SOURCE_ONLY"

        // PRESERVE — a named stage: her standing base pinned
        // whole before anything is built or crossed.
        var preservation: NovaSelfEvolve.Preservation? = null
        if (settled) {
            try {
                val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                val lib = library(ctx)
                val prev = loadCrossing(ctx, buildId)
                val p = NovaSelfEvolve.Preservation(
                    preservedAt = nowText(),
                    runningVersionCode = info.longVersionCode.toInt(),
                    runningVersionName = info.versionName ?: "",
                    libraryTreeSha256 = NovaSelfMaintain.treeHash(lib),
                    libraryDeskSha256 = NovaSelfEvolve.libraryDeskHash(lib),
                    runsOnRecord = recordsDir(ctx).listFiles()
                        ?.count { it.isDirectory } ?: 0,
                    previousCrossing = prev?.let { "${it.rebuildId} (${it.status})" } ?: ""
                )
                if (NovaSelfEvolve.preservationProblems(p).isEmpty()) {
                    preservation = p
                    File(dir, "preservation.json").writeText(p.toJson().toString(2))
                } else {
                    preservation = p
                }
            } catch (e: Exception) {
                preservation = null
            }
        }

        // BUILD — the crossing, gated by the crossing judgment.
        var crossing = loadCrossing(ctx, buildId)
        val buildProblems = ArrayList<String>()
        if (settled && preservation != null &&
            NovaSelfEvolve.preservationProblems(preservation).isEmpty()
        ) {
            val failure = crossingFailure(rec, recordJson, workDir(ctx, buildId))
            if (failure != null) {
                buildProblems.add(failure.removePrefix("SelfEvolve: "))
            } else if (crossing == null) {
                val composed = assembleCrossing(ctx, buildId, rec)
                if (composed == null) {
                    buildProblems.add(
                        "the crossing would not stand the desk's own checks: " +
                            lastAssemblyProblems.joinToString("; ")
                    )
                } else {
                    crossing = composed.crossing
                }
            }
        }

        // VALIDATE — the standing crossing re-read from disk
        // and re-judged, never trusted from memory.
        val validationProblems = ArrayList<String>()
        validationProblems.addAll(buildProblems)
        if (crossing != null && buildProblems.isEmpty()) {
            val reqFile = File(dir, "request.json")
            if (!reqFile.isFile) {
                validationProblems.add("request.json is missing from the crossing folder")
            } else {
                val diskSha = NovaSelfEvolve.sha256Hex(reqFile.readBytes())
                if (diskSha != crossing.requestSha256) {
                    validationProblems.add("request.json on disk does not hash to the crossing record")
                }
                try {
                    val reqJson = JSONObject(reqFile.readText())
                    val hits = NovaSelfEvolve.forbiddenKeyHits(reqJson)
                    if (hits.isNotEmpty()) {
                        validationProblems.add("the request carries forbidden keys: ${hits.joinToString(", ")}")
                    }
                } catch (e: Exception) {
                    validationProblems.add("request.json does not parse back")
                }
            }
            validationProblems.addAll(NovaSelfEvolve.crossingProblems(rec, recordJson))
        }

        // REPORT — her own words, a pipeline output standing
        // in its own file, written when the stages before it
        // stand.
        var reportWritten = File(dir, "pipeline-report.md").isFile &&
            crossing != null && crossing.buildId == buildId
        if (!reportWritten && crossing != null && preservation != null &&
            validationProblems.isEmpty() &&
            NovaSelfEvolve.preservationProblems(preservation).isEmpty()
        ) {
            val text = NovaSelfEvolve.pipelineReportText(rec, crossing, preservation, legs)
            File(dir, "pipeline-report.md").writeText(text)
            reportWritten = true
        }

        val stages = NovaSelfEvolve.pipelineStages(
            rec, legs, preservation, crossing, validationProblems, reportWritten
        )
        val arr = JSONArray()
        for (s in stages) arr.put(s.toJson())
        File(dir, "pipeline.json").writeText(
            JSONObject()
                .put("build_id", buildId)
                .put("rebuild_id", NovaSelfEvolve.rebuildIdFor(buildId))
                .put("taken_at", nowText())
                .put("stages", arr)
                .toString(2)
        )
        if (preservation != null &&
            NovaSelfEvolve.preservationProblems(preservation).isEmpty()
        ) {
            journalRoad(
                ctx, buildId, "preservation",
                "Previous build preserved: ${preservation.runningVersionName} (code ${preservation.runningVersionCode})",
                "the previous build preserved before run $buildId's crossing",
                rec.changeSourceText,
                "Running build ${preservation.runningVersionName} (code " +
                    "${preservation.runningVersionCode}), library hash " +
                    "${preservation.libraryTreeSha256} (desk form ${preservation.libraryDeskSha256}), " +
                    "${preservation.runsOnRecord} run(s) on record, previous crossing: " +
                    preservation.previousCrossing.ifEmpty { "none" } + "."
            )
        }
        try {
            NovaJournal.write(
                "self-evolve", "pipeline",
                "Pipeline over run $buildId: " +
                    stages.joinToString(", ") { "${it.name}=${it.state}" }
            )
        } catch (e: Exception) {
            // The pipeline folder is the record.
        }
        return buildString {
            append("SelfEvolve: the pipeline over run ").append(buildId)
            append(" (").append(NovaSelfEvolve.rebuildIdFor(buildId)).append("):\n")
            for (s in stages) {
                append("- ").append(s.name).append(": ").append(s.state)
                append(" — ").append(s.detail).append("\n")
            }
            val halted = stages.firstOrNull { it.state == "BLOCKED" }
            if (halted != null) {
                append("The pipeline halted at ").append(halted.name)
                append(" — nothing beyond it was claimed, and the crossing was not delivered.")
            } else if (stages.all { it.state == "DONE" }) {
                append("The crossing folder (selfevolve/").append(buildId).append("/) stands whole: ")
                append("preservation.json, request.json, source-package.zip, report.md, ")
                append("pipeline-report.md (the build report in her own words) and pipeline.json. ")
                append("It crosses by the creator's hand; the signed package returns the same way and ")
                append("is judged by verify_return before it is called hers.")
            } else {
                append("The pipeline stands part-way — the stages above say exactly where, and nothing ")
                append("past a standing stage was claimed.")
            }
        }
    }

    // ---------- the self-build road (she builds the package herself) ----------

    private fun build(ctx: Context, buildId: String): String {
        if (buildId.isEmpty()) {
            return "SelfEvolve: name the run — build_id of a settled self_maintain run."
        }
        gate("run her self-build for self-maintenance run $buildId")?.let { return it }
        val rec = loadRecord(ctx, buildId)
            ?: return "SelfEvolve: no self-maintenance run stands under $buildId."
        val recordJson = try {
            JSONObject(recordFile(ctx, buildId).readText())
        } catch (e: Exception) {
            return "SelfEvolve: the run's record does not read back — nothing builds on a record that cannot be read."
        }
        val work = workDir(ctx, buildId)
        crossingFailure(rec, recordJson, work)?.let { return it }
        var crossing = loadCrossing(ctx, buildId)
        if (crossing == null) {
            assembleCrossing(ctx, buildId, rec)
                ?: return "SelfEvolve: the crossing would not stand the desk's own checks:\n- " +
                    lastAssemblyProblems.joinToString("\n- ")
            crossing = loadCrossing(ctx, buildId)
                ?: return "SelfEvolve: the crossing did not stand after composing — the self-build has nothing to bind to."
        }
        val lib = library(ctx)
        val proposedVc = rec.baseVersionCode + 1
        val proposedVn = rec.baseVersionName +
            NovaSelfEvolve.versionTailFor(NovaSelfEvolve.rebuildIdFor(buildId))
        // Stage the project beside her other work in her
        // Linux: the resulting tree in the desk's layout, the
        // manifest stamped by her own hand, the crossing's
        // source package riding as the carried bundle input.
        val stageRoot = File(NovaLinux.homePath(ctx), "selfbuild-$buildId")
        val project = File(stageRoot, "project")
        try {
            stageRoot.deleteRecursively()
            project.mkdirs()
            // The script's project root is the desk tree's
            // project/ folder itself (manifest at its root),
            // so the desk prefix comes off as files stage.
            val files = ArrayList<File>()
            lib.walkTopDown().forEach { if (it.isFile) files.add(it) }
            for (f in files) {
                val rel = f.relativeTo(lib).invariantSeparatorsPath
                val tp = NovaSelfEvolve.treePathFor(rel) ?: continue
                val out = File(project, tp.removePrefix("project/"))
                out.parentFile?.mkdirs()
                f.copyTo(out, overwrite = true)
            }
            for (c in rec.changes) {
                val tp = NovaSelfEvolve.treePathFor(c.path) ?: continue
                val wf = File(work, c.path)
                if (!wf.isFile) continue
                val out = File(project, tp.removePrefix("project/"))
                out.parentFile?.mkdirs()
                wf.copyTo(out, overwrite = true)
            }
            val manifestFile = File(project, "AndroidManifest.xml")
            if (!manifestFile.isFile) {
                return "SelfEvolve: the staged project carries no manifest — the self-build has nothing to stamp."
            }
            val stamped = NovaSelfEvolve.stampedManifest(
                manifestFile.readText(), proposedVc, proposedVn
            ) ?: return "SelfEvolve: the staged manifest does not carry versionCode and versionName exactly once each — the stamp refuses, and nothing builds on an unstamped manifest."
            manifestFile.writeText(stamped)
            File(crossingDir(ctx, buildId), "source-package.zip")
                .copyTo(File(project, "crossing-source.zip"), overwrite = true)
            File(project, "crossing-pin.json").writeText(
                JSONObject()
                    .put("version_code", proposedVc)
                    .put("source_zip_sha256", crossing.sourcePackageSha256)
                    .put("tree_sha256", crossing.resultingTreeSha256)
                    .toString()
            )
            File(stageRoot, "self-build.sh")
                .writeText(NovaSelfEvolve.selfBuildScript("Nova"))
        } catch (e: Exception) {
            return "SelfEvolve: the self-build staging failed: ${e.message ?: e.javaClass.simpleName}"
        }
        val jobId = "selfbuild-$buildId"
        val sent = try {
            NovaLinux.submitTermCommand(
                ctx, "bash self-build.sh project", stageRoot.absolutePath, jobId
            )
        } catch (e: Exception) {
            -1
        }
        if (sent <= 0) {
            return "SelfEvolve: her Linux didn't accept the self-build job — ${NovaLinux.lastSendRefusal ?: "no reason carried"}. Nothing was built."
        }
        val deadline = System.currentTimeMillis() + WAIT_MS
        var tail = ""
        var doneOk: Boolean? = null
        while (System.currentTimeMillis() < deadline) {
            if (NovaTurnRegistry.current()?.stopRequested == true) {
                return "SelfEvolve: the self-build job is still running in her Linux (job $jobId) — it was not killed; ask for the crossing's status and I'll read the job's own words."
            }
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                break
            }
            val outcome = try {
                NovaLinux.pollTerm(ctx, jobId)
            } catch (e: Exception) {
                null
            }
            if (outcome != null && outcome.state != NovaLinuxCore.TermState.RUNNING) {
                tail = try {
                    NovaLinux.readTermLogTail(ctx, jobId)
                } catch (e: Exception) {
                    ""
                }
                doneOk = tail.lineSequence().any { it.trim() == "DONE exit=0" }
                break
            }
        }
        if (doneOk == null) {
            return "SelfEvolve: the self-build job outlasted the wait and keeps running in her Linux (job $jobId) — it was not killed and will not be re-submitted."
        }
        if (doneOk != true) {
            val stepLine = tail.lineSequence()
                .lastOrNull { it.startsWith("step ") || it.contains("error:") }
                ?: "the job ended without its DONE line"
            return "SelfEvolve: the self-build did not produce a package — $stepLine\n" +
                tail.takeLast(800)
        }
        val factsFile = File(project, "dist/handoff-facts.txt")
        if (!factsFile.isFile) {
            return "SelfEvolve: the build finished but its hand-off facts do not stand — the package is not bound on missing facts."
        }
        val facts = NovaSelfEvolve.handoffFacts(factsFile.readText())
        val apkSha = facts["sha256"] ?: ""
        val apkBytes = facts["bytes"]?.toIntOrNull() ?: 0
        val apkFile = facts["file"] ?: ""
        val builtApk = File(project, "dist/$apkFile")
        if (apkSha.isEmpty() || apkBytes <= 0 || apkFile.isEmpty() || !builtApk.isFile) {
            return "SelfEvolve: the build finished but its hand-off facts are incomplete — the package is not bound on incomplete facts."
        }
        val dir = crossingDir(ctx, buildId)
        dir.mkdirs()
        builtApk.copyTo(File(dir, apkFile), overwrite = true)
        val updated = crossing.copy(
            unsignedApkSha256 = apkSha,
            unsignedApkBytes = apkBytes,
            unsignedApkFile = apkFile
        )
        saveCrossing(ctx, buildId, updated)
        File(dir, "artifact.json").writeText(
            JSONObject()
                .put("rebuild_id", crossing.rebuildId)
                .put("built_by", "her self-build road on the shared toolchain")
                .put("unsigned_apk_file", apkFile)
                .put("unsigned_apk_sha256", apkSha)
                .put("unsigned_apk_bytes", apkBytes)
                .put("version_code", proposedVc)
                .put("version_name", proposedVn)
                .put("source_package_sha256", crossing.sourcePackageSha256)
                .put("resulting_tree_sha256", crossing.resultingTreeSha256)
                .put("signed_by", "no one — the signature is the workshop's step")
                .toString(2)
        )
        journalRoad(
            ctx, buildId, "self-build",
            "Self-built package: $apkFile",
            "she built $apkFile herself for crossing ${crossing.rebuildId}",
            rec.changeSourceText,
            "Compiled end to end by her self-build road on the shared toolchain: $apkFile, " +
                "$apkBytes bytes, sha256 $apkSha, badging com.nova.agent $proposedVc / $proposedVn. " +
                "Unsigned — signed by no one; it crosses for signing and is judged on its return."
        )
        try {
            NovaJournal.write(
                "self-evolve", "self-build",
                "Self-build for ${crossing.rebuildId}: $apkFile ($apkBytes bytes, sha ${apkSha.take(12)}…) — unsigned."
            )
        } catch (e: Exception) {
            // The artifact record is the record.
        }
        return buildString {
            append("SelfEvolve: she built the package herself. ").append(apkFile)
            append(" — ").append(apkBytes).append(" bytes, sha256 ").append(apkSha.take(16))
            append("…, badging com.nova.agent ").append(proposedVc).append(" / ").append(proposedVn)
            append(", compiled by her dependency-limited self-build kit in her Linux.\n")
            append("It is UNSIGNED — signed by no one. It is not her and installs as nothing: the ")
            append("signature is the workshop's step, the signed package crosses back by the creator's ")
            append("hand, and verify_return judges it before it is called hers. The artifact stands ")
            append("bound into crossing ").append(crossing.rebuildId).append(" by its hashes ")
            append("(artifact.json in the crossing folder).")
        }
    }

    // ---------- verify the return ----------

    /** Verify the APK's signing schemes over its full bytes with
     *  the bundled Android apksigner before its certificate can be
     *  treated as trusted evidence. Certificate parsing alone is
     *  not signature verification. */
    internal fun verifyApkWithApksigner(ctx: Context, apk: File): Pair<String?, String?> {
        val quoted = "'" + apk.absolutePath.replace("'", "'\\''") + "'"
        val command = "java -cp \"\$APK_TOOLS_HOME/lib/apksigner.jar\" com.android.apksigner.ApkSignerTool verify --verbose --print-certs " + quoted
        val jobId = "selfverify-" + System.currentTimeMillis()
        val sent = try {
            NovaLinux.submitTermCommand(ctx, command, NovaLinux.homeDir(ctx).absolutePath, jobId)
        } catch (e: Exception) {
            -1
        }
        if (sent <= 0) return null to "could not start apksigner verification: ${NovaLinux.lastSendRefusal ?: "no execution id returned"}"
        val deadline = System.currentTimeMillis() + WAIT_MS
        var outcome: NovaLinuxCore.TermOutcome? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return null to "apksigner verification is still running; it was not marked verified"
            }
            val current = try { NovaLinux.pollTerm(ctx, jobId) } catch (e: Exception) { null } ?: continue
            if (current.state != NovaLinuxCore.TermState.RUNNING) {
                outcome = current
                break
            }
        }
        val result = outcome ?: return null to "apksigner verification did not finish before the wait limit"
        if (result.state != NovaLinuxCore.TermState.OK || result.exitCode != 0) {
            val tail = try { NovaLinux.readTermLogTail(ctx, jobId, 80) } catch (e: Exception) { "" }
            return null to ("apksigner rejected the APK (exit ${result.exitCode ?: "unknown"})" +
                if (tail.isBlank()) "" else ": ${tail.takeLast(800)}")
        }
        val tail = try { NovaLinux.readTermLogTail(ctx, jobId, 80) } catch (e: Exception) { "" }
        val certs = NovaApkRoad.signerDigestsFromVerifyOutput(tail)
        if (certs.isEmpty()) return null to "apksigner succeeded but returned no signer certificate digest"
        if (certs.size != 1) return null to "apksigner reported ${certs.size} signers; this update path requires exactly one signer"
        return certs.single() to null
    }

    private fun verifyReturn(
        ctx: Context,
        buildId: String,
        apkPath: String,
        receiptPath: String
    ): String {
        if (buildId.isEmpty()) {
            return "SelfEvolve: name the crossing — build_id."
        }
        if (apkPath.isEmpty()) {
            return "SelfEvolve: name the returned package — apk_path."
        }
        val crossing = loadCrossing(ctx, buildId)
            ?: return "SelfEvolve: no crossing stands under $buildId — a return can only be judged against its crossing."
        val apkFile = resolvePath(ctx, apkPath)
            ?: return "SelfEvolve: the returned package does not stand at $apkPath."
        val apkSha = try {
            NovaRecovery.sha256FileStreamed(apkFile)
        } catch (e: Exception) {
            return "SelfEvolve: the returned package could not be read: ${e.message}"
        }
        val (verifiedSigner, signatureFailure) = verifyApkWithApksigner(ctx, apkFile)
        var pkgName = ""
        var vc = -1
        var vn = ""
        try {
            val info = ctx.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            if (info != null) {
                pkgName = info.packageName
                vc = info.longVersionCode.toInt()
                vn = info.versionName ?: ""
            }
        } catch (e: Exception) {
            // The verdict names the unreadable badging below.
        }
        var runningVc = -1
        try {
            runningVc = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                .longVersionCode.toInt()
        } catch (e: Exception) {
            // Named in the verdict legs if it matters.
        }
        var receipt: JSONObject? = null
        val receiptFile = if (receiptPath.isNotEmpty()) {
            resolvePath(ctx, receiptPath)
        } else {
            apkFile.parentFile?.let { File(it, "receipt.json") }?.takeIf { it.isFile }
        }
        if (receiptFile != null && receiptFile.isFile) {
            receipt = try {
                JSONObject(receiptFile.readText())
            } catch (e: Exception) {
                null
            }
        }
        val facts = NovaSelfEvolve.ReturnFacts(
            certSha256 = verifiedSigner,
            packageName = pkgName,
            versionCode = vc,
            versionName = vn,
            apkSha256 = apkSha,
            receipt = receipt,
            apkSignatureVerified = signatureFailure == null,
            apkSignatureFailure = signatureFailure ?: ""
        )
        val problems = NovaSelfEvolve.verifyReturn(
            facts, crossing, runningVc, NovaRecovery.LINEAGE_CERT_SHA256
        )
        val updated = crossing.copy(
            status = if (problems.isEmpty()) "VERIFIED" else "RETURN_REFUSED",
            returnedApkSha256 = facts.apkSha256,
            verdictProblems = problems
        )
        saveCrossing(ctx, buildId, updated)
        journalRoad(
            ctx, buildId, "verdict",
            "Return judged: ${updated.status} for ${crossing.rebuildId}",
            "the returned package for crossing ${crossing.rebuildId} was judged ${updated.status}",
            "",
            "Package ${facts.packageName} ${facts.versionCode} (${facts.versionName}), sha256 " +
                "${facts.apkSha256}, signer fingerprint ${facts.certSha256 ?: "unreadable"}. " +
                if (problems.isEmpty()) {
                    "Every leg stands — the package is hers."
                } else {
                    "Problems: " + problems.joinToString("; ")
                }
        )
        try {
            NovaJournal.write(
                "self-evolve", "verdict",
                "Return judged for ${crossing.rebuildId}: ${updated.status}" +
                    if (problems.isEmpty()) "" else " — ${problems.first()}"
            )
        } catch (e: Exception) {
            // The crossing record is the record.
        }
        return if (problems.isEmpty()) {
            buildString {
                append("SelfEvolve: VERIFIED. The returned package is hers: package ")
                append(facts.packageName).append(", version ").append(facts.versionCode)
                append(" (").append(facts.versionName).append("), signer fingerprint ")
                append((facts.certSha256 ?: "").take(16)).append("… — the lineage fingerprint ")
                append("of record, read from the package's own signing block. It may ride the ")
                append("ordinary update road.")
            }
        } else {
            buildString {
                append("SelfEvolve: RETURN REFUSED — this package does not stand as her update:\n- ")
                append(problems.joinToString("\n- "))
            }
        }
    }

    // ---------- paths & the journal ----------

    /** A path in her Linux (~/…) resolved against her real
     *  home, or a plain filesystem path. */
    private fun resolvePath(ctx: Context, path: String): File? {
        val f = if (path.startsWith("~/")) {
            File(NovaLinux.homePath(ctx), path.removePrefix("~/"))
        } else {
            File(path)
        }
        return if (f.isFile) f else null
    }

    /**
     * File one road event into the vault journal — the same
     * rewrites ledger the document rewrites and her
     * self-authored code changes file into. Returns "" when
     * the entry stands, or the owed-note when it could not be
     * filed (named, never silent).
     */
    private fun journalRoad(
        ctx: Context,
        buildId: String,
        kind: String,
        label: String,
        summary: String,
        cause: String,
        body: String
    ): String {
        val storeDir = NovaStore.currentFile()?.parentFile
            ?: return "SelfEvolve: the vault journal could not be reached (her document store is not reachable) — this $kind stands unjournaled, named here, not hidden."
        return try {
            NovaSelfEvolve.fileRoadJournal(
                storeDir, kind, buildId, label, summary, cause, body,
                System.currentTimeMillis()
            )
            ""
        } catch (e: Exception) {
            "SelfEvolve: the vault journal filing failed (${e.message ?: e.javaClass.simpleName}) — this $kind stands unjournaled, named here, not hidden."
        }
    }
}
