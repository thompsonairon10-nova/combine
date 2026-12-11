package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * NovaDeviceProofs — the device-proof family in her archive
 * home (gate design section 5): verification cases, the
 * append-only hash-chained promotion ledger, and the
 * derived per-leg / per-build states.
 *
 * The settlements this file carries, in the design's own
 * terms:
 *
 *  - A verification case binds one build, one device, one
 *    evidence bundle, one checker result, the owner's
 *    observed-hardware report, and at most one current
 *    decision. History is never rewritten: a correction is
 *    a new report version and a new ledger entry.
 *  - The ledger is the decision record. It is append-only
 *    and hash-chained — each entry names the SHA-256 of
 *    the entry before it and carries its own SHA-256 over
 *    the canonical form of everything else in it. The
 *    chain makes a quiet rewrite detectable, never
 *    impossible; any break derives HOLD.
 *  - Promotion states are DERIVED from the ledger, never
 *    stored as truth. index.json is a cache that may be
 *    deleted and rebuilt; if index and ledger disagree,
 *    the ledger wins.
 *  - The checker never promotes anything, and neither
 *    does a generated report. Only an owner
 *    decision_recorded entry promotes the named legs, and
 *    only for the scope it names (a smoke-scoped approval
 *    derives SMOKE_PROVEN, never PROMOTED).
 *  - If an evidence file or a sealed report no longer
 *    hashes to what the case recorded, the affected legs
 *    fall back to HOLD until the evidence is restored or
 *    a new case supersedes it.
 *
 * The ledger entry format and the canonical JSON form are
 * shared with the Nova Promotion Gate tool package
 * (tools/promotion-gate): one format, two implementations,
 * each verifying the other's records. Canonical form:
 * keys sorted recursively, minimal separators, strings
 * escaped the way the tool's canonical_json escapes them.
 * Entry values are strings, integers, booleans, null,
 * arrays and objects — never floating point.
 */
object NovaDeviceProofs {

    const val LEDGER_VERSION: Int = 1
    const val GENESIS: String = "GENESIS"

    val ENTRY_TYPES: Set<String> = setOf(
        "case_created", "evidence_attached", "checker_completed",
        "observations_confirmed", "decision_recorded",
        "decision_superseded", "regression_hold", "evidence_corrected"
    )

    const val PENDING: String = "PENDING"
    const val HOLD: String = "HOLD"
    const val SMOKE_PROVEN: String = "SMOKE_PROVEN"
    const val PROMOTED: String = "PROMOTED"
    const val REGRESSION_HOLD: String = "REGRESSION_HOLD"

    // ---------- canonical JSON (shared with the tool) ----------

    private fun quoteJson(s: String): String {
        val sb = StringBuilder()
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> {
                    if (c.code < 0x20) {
                        sb.append("\\u")
                        sb.append(c.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** The one canonical JSON form used for hashing in
     *  this family — identical to the tool package's
     *  canonical_json. */
    fun canonicalJson(o: Any?): String = when (o) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> {
            val keys = mutableListOf<String>()
            val it = o.keys()
            while (it.hasNext()) keys.add(it.next())
            keys.sort()
            keys.joinToString(",", "{", "}") { k -> quoteJson(k) + ":" + canonicalJson(o.opt(k)) }
        }
        is JSONArray -> (0 until o.length()).joinToString(",", "[", "]") { i -> canonicalJson(o.opt(i)) }
        is String -> quoteJson(o)
        is Boolean -> o.toString()
        is Int, is Long -> o.toString()
        is Double -> if (o == Math.floor(o) && !o.isInfinite()) o.toLong().toString() + ".0" else o.toString()
        else -> quoteJson(o.toString())
    }

    fun sha256Hex(bytes: ByteArray): String = NovaSkills.sha256Hex(bytes)

    fun sha256File(f: File): String? = try {
        if (!f.isFile) null else sha256FileStreamed(f)
    } catch (e: Exception) {
        null
    }
    /** vc212 amendment §OOM: the streamed file digest
     *  (64 KB chunks) — the pre-amendment sha256File held
     *  the whole file in memory to hash it. */
    fun sha256FileStreamed(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }


    fun canonicalSha256(o: Any?): String =
        sha256Hex(canonicalJson(o).toByteArray(Charsets.UTF_8))

    fun isoTs(ts: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(ts))
    }

    // ---------- the ledger ----------

    data class ChainResult(val entries: List<JSONObject>, val problems: List<String>)

    private fun entryHash(bodyWithoutHash: JSONObject): String = canonicalSha256(bodyWithoutHash)

    private fun bodyOf(entry: JSONObject): JSONObject {
        val body = JSONObject()
        val it = entry.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k != "entry_sha256") body.put(k, entry.opt(k))
        }
        return body
    }

    /**
     * Read the ledger and verify the chain. A corrupt line,
     * a hash mismatch, or a broken link is a named problem,
     * never skipped — and reading stops there, so states
     * derive only from the verified prefix plus the named
     * break (which itself derives HOLD wherever it bites).
     */
    fun readLedger(storeDir: File): ChainResult {
        val entries = mutableListOf<JSONObject>()
        val problems = mutableListOf<String>()
        val f = NovaArchive.deviceProofLedgerFile(storeDir)
        if (!f.isFile) return ChainResult(entries, problems)
        var previous = GENESIS
        val lines = try {
            f.readLines(Charsets.UTF_8)
        } catch (e: Exception) {
            problems.add("ledger_unreadable")
            return ChainResult(entries, problems)
        }
        for ((idx, raw) in lines.withIndex()) {
            val n = idx + 1
            val line = raw.trim()
            if (line.isEmpty()) continue
            val entry = try {
                JSONObject(line)
            } catch (e: Exception) {
                problems.add("ledger_line_$n:invalid_json")
                break
            }
            val claimed = entry.optString("entry_sha256", "")
            if (entryHash(bodyOf(entry)) != claimed) {
                problems.add("ledger_line_$n:entry_hash_mismatch")
                break
            }
            if (entry.optString("previous_entry_sha256", "") != previous) {
                problems.add("ledger_line_$n:chain_link_broken")
                break
            }
            if (entry.optString("entry_type", "") !in ENTRY_TYPES) {
                problems.add("ledger_line_$n:unknown_entry_type:${entry.optString("entry_type", "")}")
                break
            }
            entries.add(entry)
            previous = claimed
        }
        return ChainResult(entries, problems)
    }

    /**
     * Append one entry. [fields] carries everything except
     * entry_id / previous_entry_sha256 / entry_sha256, which
     * are computed here. The write is one complete line,
     * flushed and synced, in the audit stream's own writer
     * discipline. The entry is returned as written.
     */
    @Synchronized
    fun appendEntry(storeDir: File, fields: JSONObject): JSONObject {
        val (entries, _) = readLedger(storeDir)
        val previous = if (entries.isEmpty()) GENESIS else entries.last().optString("entry_sha256", GENESIS)
        val entry = JSONObject(fields.toString())
        entry.put("ledger_version", LEDGER_VERSION)
        entry.put("previous_entry_sha256", previous)
        val idSeed = JSONObject()
            .put("previous", previous)
            .put("fields", JSONObject(fields.toString()))
        entry.put("entry_id", "le_%06d_".format(entries.size + 1) + canonicalSha256(idSeed).substring(0, 12))
        entry.put("entry_sha256", entryHash(bodyOf(entry)))
        val f = NovaArchive.deviceProofLedgerFile(storeDir)
        f.parentFile?.mkdirs()
        FileOutputStream(f, true).use { out ->
            out.write((canonicalJson(entry) + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
            try {
                out.fd.sync()
            } catch (e: Exception) {
                // The line stands or the next chain read names
                // the break; a sync failure is not hidden —
                // it surfaces as that break.
            }
        }
        return entry
    }

    /** A fresh entry skeleton with the section 5.2 fields,
     *  in their settled names; values default to null where
     *  the entry type does not carry them. */
    fun entryFields(
        entryType: String,
        versionCode: Int,
        versionName: String,
        deviceRef: String?,
        reportId: String?,
        legIds: List<String>,
        decision: String?,
        scope: String?,
        actor: String,
        rationaleRef: String?,
        reportSha256: String?,
        reportJsonSha256: String?,
        auditSha256: String?,
        checkerResultSha256: String?,
        impeachesEvidence: Boolean = false
    ): JSONObject {
        val legs = JSONArray()
        for (id in legIds) legs.put(id)
        val build = JSONObject()
            .put("version_code", versionCode)
            .put("version_name", versionName)
        val o = JSONObject()
            .put("entry_type", entryType)
            .put("timestamp", isoTs(System.currentTimeMillis()))
            .put("build", build)
            .put("device_ref", deviceRef ?: JSONObject.NULL)
            .put("report_id", reportId ?: JSONObject.NULL)
            .put("leg_ids", legs)
            .put("decision", decision ?: JSONObject.NULL)
            .put("scope", scope ?: JSONObject.NULL)
            .put("actor", actor)
            .put("rationale_ref", rationaleRef ?: JSONObject.NULL)
            .put("report_sha256", reportSha256 ?: JSONObject.NULL)
            .put("report_json_sha256", reportJsonSha256 ?: JSONObject.NULL)
            .put("audit_sha256", auditSha256 ?: JSONObject.NULL)
            .put("checker_result_sha256", checkerResultSha256 ?: JSONObject.NULL)
        if (impeachesEvidence) o.put("impeaches_evidence", true)
        return o
    }

    // ---------- derived states ----------

    /**
     * Derive per-leg and per-build states from verified
     * ledger entries plus the leg manifest, under the rules
     * of record (gate design sections 2.3 and 5.4):
     * only an owner decision_recorded approval promotes,
     * for the scope it names; a superseded decision returns
     * its legs to HOLD; a regression_hold reopens the named
     * legs (or every leg, when it impeaches the evidence);
     * a broken chain returns every promoted leg to HOLD.
     * The result is a JSON object shaped like the tool's
     * derived index body: {legs: {id: {state, mandatory,
     * decided_by_entry}}, build_state, regression_active,
     * problems}.
     */
    fun deriveStates(
        entries: List<JSONObject>,
        manifest: JSONObject?,
        chainProblems: List<String>
    ): JSONObject {
        val legs = JSONObject()
        val legOrder = mutableListOf<String>()
        val manifestLegs = manifest?.optJSONArray("legs")
        if (manifestLegs != null) {
            for (i in 0 until manifestLegs.length()) {
                val leg = manifestLegs.optJSONObject(i) ?: continue
                val id = leg.optString("id", "")
                if (id.isEmpty()) continue
                legs.put(
                    id, JSONObject()
                        .put("state", PENDING)
                        .put("mandatory", leg.optBoolean("mandatory", false))
                        .put("decided_by_entry", JSONObject.NULL)
                )
                legOrder.add(id)
            }
        }
        val problems = JSONArray()
        for (p in chainProblems) problems.put(p)
        val regressionActive = mutableListOf<String>()

        fun holdLeg(id: String, state: String, entryId: String?) {
            val leg = legs.optJSONObject(id) ?: return
            leg.put("state", state)
            leg.put("decided_by_entry", entryId ?: JSONObject.NULL)
        }

        for (entry in entries) {
            val type = entry.optString("entry_type", "")
            val entryId = entry.optString("entry_id", "")
            val legIds = mutableListOf<String>()
            val arr = entry.optJSONArray("leg_ids")
            if (arr != null) for (i in 0 until arr.length()) legIds.add(arr.optString(i, ""))
            when (type) {
                "decision_recorded" -> {
                    val decision = entry.optString("decision", "")
                    val scope = entry.optString("scope", "full").ifEmpty { "full" }
                    val actor = entry.optString("actor", "")
                    for (id in legIds) {
                        if (decision == "approve" && actor == "owner") {
                            holdLeg(id, if (scope == "full") PROMOTED else SMOKE_PROVEN, entryId)
                            regressionActive.remove(id)
                        } else if (decision == "approve") {
                            holdLeg(id, HOLD, entryId)
                            problems.put("${entryId}:approval_actor_not_owner")
                        } else {
                            holdLeg(id, HOLD, entryId)
                        }
                    }
                }
                "decision_superseded" -> for (id in legIds) holdLeg(id, HOLD, entryId)
                "regression_hold" -> {
                    val targets = if (entry.optBoolean("impeaches_evidence", false)) legOrder else legIds
                    for (id in targets) {
                        holdLeg(id, REGRESSION_HOLD, entryId)
                        if (!regressionActive.contains(id)) regressionActive.add(id)
                    }
                }
            }
        }

        if (chainProblems.isNotEmpty()) {
            for (id in legOrder) {
                val leg = legs.optJSONObject(id) ?: continue
                val st = leg.optString("state", "")
                if (st == PROMOTED || st == SMOKE_PROVEN) leg.put("state", HOLD)
            }
        }

        var anyMandatory = false
        var allMandatoryPromoted = true
        var anyDecided = false
        for (id in legOrder) {
            val leg = legs.optJSONObject(id) ?: continue
            if (leg.optBoolean("mandatory", false)) {
                anyMandatory = true
                if (leg.optString("state", "") != PROMOTED) allMandatoryPromoted = false
            }
            if (leg.optString("state", "") != PENDING) anyDecided = true
        }
        val buildState = when {
            anyMandatory && allMandatoryPromoted -> PROMOTED
            anyDecided -> HOLD
            else -> PENDING
        }
        val reg = JSONArray()
        for (id in regressionActive.sorted()) reg.put(id)
        return JSONObject()
            .put("legs", legs)
            .put("build_state", buildState)
            .put("regression_active", reg)
            .put("problems", problems)
    }

    /** The case consistency check: a sealed report whose
     *  file hash no longer matches the hash its ledger
     *  entry recorded is named — the tool package's
     *  verify_report_binding, in this family's hand. */
    fun verifyReportBinding(entry: JSONObject, reportFile: File): List<String> {
        val declared = entry.optString("report_sha256", "")
        if (declared.isEmpty()) return listOf("report_binding_missing_hash")
        val actual = sha256File(reportFile) ?: return listOf("report_binding_file_missing")
        return if (actual != declared) listOf("report_binding_hash_mismatch") else emptyList()
    }

    /**
     * Rebuild the derived index from the ledger alone and
     * write it (atomically-ish, temp + rename). Beyond the
     * ledger derivation, every decision_recorded entry's
     * sealed report is hash-checked against its case on
     * disk: a mismatch returns that entry's legs to HOLD
     * and names the problem in the index (gate design
     * section 5.1). The index is a cache; deleting it loses
     * nothing.
     */
    @Synchronized
    fun rebuildIndex(storeDir: File, manifest: JSONObject?): JSONObject {
        val (entries, problems) = readLedger(storeDir)
        val derived = deriveStates(entries, manifest, problems)
        val extra = derived.optJSONArray("problems") ?: JSONArray()
        val legs = derived.optJSONObject("legs") ?: JSONObject()
        for (entry in entries) {
            if (entry.optString("entry_type", "") != "decision_recorded") continue
            val reportId = entry.optString("report_id", "")
            val build = entry.optJSONObject("build") ?: continue
            val caseDir = NovaArchive.deviceProofCaseDir(
                storeDir,
                build.optInt("version_code", 0),
                build.optString("version_name", ""),
                reportId
            )
            val bindingProblems = verifyReportBinding(entry, File(caseDir, "report.md"))
            if (bindingProblems.isNotEmpty()) {
                for (p in bindingProblems) extra.put("${entry.optString("entry_id", "")}:$p")
                val arr = entry.optJSONArray("leg_ids")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val leg = legs.optJSONObject(arr.optString(i, "")) ?: continue
                        val st = leg.optString("state", "")
                        if (st == PROMOTED || st == SMOKE_PROVEN) leg.put("state", HOLD)
                    }
                }
            }
        }
        var anyMandatory = false
        var allMandatoryPromoted = true
        var anyDecided = false
        val legIds = legs.keys()
        while (legIds.hasNext()) {
            val leg = legs.optJSONObject(legIds.next()) ?: continue
            if (leg.optBoolean("mandatory", false)) {
                anyMandatory = true
                if (leg.optString("state", "") != PROMOTED) allMandatoryPromoted = false
            }
            if (leg.optString("state", "") != PENDING) anyDecided = true
        }
        derived.put(
            "build_state", when {
                anyMandatory && allMandatoryPromoted -> PROMOTED
                anyDecided -> HOLD
                else -> PENDING
            }
        )
        val ledgerFile = NovaArchive.deviceProofLedgerFile(storeDir)
        val index = JSONObject()
            .put("index_version", 1)
            .put("generated_from_ledger_sha256", sha256File(ledgerFile) ?: JSONObject.NULL)
            .put("entries_read", entries.size)
            .put("chain_problems", JSONArray(problems))
            .put("legs", derived.optJSONObject("legs") ?: JSONObject())
            .put("build_state", derived.optString("build_state", PENDING))
            .put("regression_active", derived.optJSONArray("regression_active") ?: JSONArray())
            .put("problems", derived.optJSONArray("problems") ?: JSONArray())
        val f = NovaArchive.deviceProofIndexFile(storeDir)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "index.json.tmp")
        tmp.writeText(index.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(index.toString(), Charsets.UTF_8)
            tmp.delete()
        }
        return index
    }

    /** The standing index, rebuilt when absent or when its
     *  ledger hash no longer matches the ledger on disk. */
    fun derivedIndex(storeDir: File, manifest: JSONObject?): JSONObject {
        val f = NovaArchive.deviceProofIndexFile(storeDir)
        val ledgerSha = sha256File(NovaArchive.deviceProofLedgerFile(storeDir))
        if (f.isFile) {
            try {
                val standing = JSONObject(f.readText(Charsets.UTF_8))
                val recorded = if (standing.isNull("generated_from_ledger_sha256")) null
                else standing.optString("generated_from_ledger_sha256", "")
                if (recorded == ledgerSha) return standing
            } catch (e: Exception) {
                // A torn or foreign index is a cache problem,
                // never a state problem: rebuild it.
            }
        }
        return rebuildIndex(storeDir, manifest)
    }

    // ---------- cases ----------

    /**
     * Open a verification case on disk: the case directory
     * (cases/<versionCode>-<versionName>/<report-id>/), its
     * case input as supplied, its leg manifest, and an
     * evidence manifest whose hashes are verified LIVE at
     * creation (a file that does not hash to its declared
     * value is recorded with its true status, never
     * silently repaired). Appends the case_created ledger
     * entry. Returns the case directory.
     */
    @Synchronized
    fun createCase(
        storeDir: File,
        versionCode: Int,
        versionName: String,
        reportId: String,
        caseInput: JSONObject,
        manifest: JSONObject?,
        deviceRef: String?
    ): File {
        val dir = NovaArchive.deviceProofCaseDir(storeDir, versionCode, versionName, reportId)
        dir.mkdirs()
        File(dir, "case-input.json").writeText(
            caseInputForStoredManifest(caseInput, manifest).toString(),
            Charsets.UTF_8
        )
        if (manifest != null) {
            File(dir, "leg-manifest.json").writeText(manifest.toString(), Charsets.UTF_8)
        }
        val evidenceResults = JSONArray()
        val evidence = caseInput.optJSONArray("evidence")
        if (evidence != null) {
            for (i in 0 until evidence.length()) {
                val item = evidence.optJSONObject(i) ?: continue
                val rel = item.optString("path", "")
                val candidate = File(dir, rel)
                val actual = sha256File(candidate)
                val status = when {
                    actual == null -> "missing"
                    actual != item.optString("sha256", "") -> "hash_mismatch"
                    else -> "ok"
                }
                evidenceResults.put(
                    JSONObject()
                        .put("kind", item.optString("kind", ""))
                        .put("path", rel)
                        .put("source", item.optString("source", ""))
                        .put("declared_sha256", item.optString("sha256", ""))
                        .put("actual_sha256", actual ?: JSONObject.NULL)
                        .put("status", status)
                )
            }
        }
        File(dir, "evidence-manifest.json").writeText(
            JSONObject()
                .put("report_id", reportId)
                .put("recorded_at", isoTs(System.currentTimeMillis()))
                .put("evidence", evidenceResults)
                .toString(),
            Charsets.UTF_8
        )
        val legIds = mutableListOf<String>()
        val manifestLegs = manifest?.optJSONArray("legs")
        if (manifestLegs != null) {
            for (i in 0 until manifestLegs.length()) {
                val id = manifestLegs.optJSONObject(i)?.optString("id", "") ?: ""
                if (id.isNotEmpty()) legIds.add(id)
            }
        }
        appendEntry(
            storeDir,
            entryFields(
                "case_created", versionCode, versionName, deviceRef, reportId,
                legIds, null, null, "nova", null, null, null, null, null
            )
        )
        NovaJournal.write(
            "archive", "device-proof-case",
            "Opened device-proof case $reportId for build $versionCode-$versionName (${legIds.size} legs in its manifest)."
        )
        return dir
    }

    /** Keep the report CLI's case loader connected to a
     *  manifest written beside case-input.json. A caller may
     *  supply an inline manifest or its own path; both already
     *  describe the source of record and are left untouched. */
    fun caseInputForStoredManifest(caseInput: JSONObject, manifest: JSONObject?): JSONObject {
        val out = JSONObject(caseInput.toString())
        if (manifest != null && !out.has("leg_manifest") &&
            out.optString("leg_manifest_path", "").isBlank()) {
            out.put("leg_manifest_path", "leg-manifest.json")
        }
        return out
    }

    /** Every case directory on disk, oldest build first. */
    fun caseDirs(storeDir: File): List<File> {
        val root = NovaArchive.deviceProofCasesDir(storeDir)
        if (!root.isDirectory) return emptyList()
        val out = mutableListOf<File>()
        for (buildDir in root.listFiles()?.sortedBy { it.name } ?: emptyList()) {
            if (!buildDir.isDirectory) continue
            for (caseDir in buildDir.listFiles()?.sortedBy { it.name } ?: emptyList()) {
                if (caseDir.isDirectory) out.add(caseDir)
            }
        }
        return out
    }

    /** A case's leg manifest, read back from its directory
     *  (null when the case carries none). */
    fun caseManifest(caseDir: File): JSONObject? {
        val f = File(caseDir, "leg-manifest.json")
        if (!f.isFile) return null
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    // ---------- the owner's decision (the chat card) ----------

    /** A case summary waiting on the owner's decision —
     *  the v1 decision surface is the case-summary card in
     *  chat (gate design section 5.3): Approve named legs /
     *  Hold / Correct the record. The Settings surface is
     *  read-and-export only and never carries this. */
    data class PendingDecision(
        val caseId: String,
        val reportId: String,
        val versionCode: Int,
        val versionName: String,
        val legIds: List<String>,
        val scope: String,
        val summary: String,
        val reportSha256: String?,
        val reportJsonSha256: String?,
        val auditSha256: String?,
        val checkerResultSha256: String?,
        val deviceRef: String?
    )

    @Volatile
    var pending: PendingDecision? = null
        private set

    @Volatile
    var onPendingChanged: (() -> Unit)? = null

    fun offerDecision(p: PendingDecision) {
        pending = p
        onPendingChanged?.invoke()
    }

    fun clearPending() {
        pending = null
        onPendingChanged?.invoke()
    }

    /**
     * Record the owner's answer from the card. "approve"
     * appends the decision_recorded entry with actor
     * "owner" — the tap on the card IS his decision, and
     * nothing else in this family may write that actor —
     * bound to the report, evidence and checker-result
     * hashes the summary carried. "hold" records his hold
     * the same way. "correct" writes NO decision: it clears
     * the card and returns the note the chat surfaces,
     * asking him to say what is wrong; his correction then
     * lands as case evidence, and a corrected case is
     * re-presented as a new summary. Returns the line the
     * chat surfaces, or null when nothing was pending.
     */
    @Synchronized
    fun answerPending(storeDir: File, decision: String): String? {
        val p = pending ?: return null
        pending = null
        onPendingChanged?.invoke()
        return when (decision) {
            "approve", "hold" -> {
                appendEntry(
                    storeDir,
                    entryFields(
                        "decision_recorded", p.versionCode, p.versionName, p.deviceRef,
                        p.reportId, p.legIds,
                        if (decision == "approve") "approve" else "hold",
                        if (decision == "approve") p.scope else null,
                        "owner", "chat-card:${p.caseId}",
                        p.reportSha256, p.reportJsonSha256, p.auditSha256, p.checkerResultSha256
                    )
                )
                val caseDir = NovaArchive.deviceProofCaseDir(
                    storeDir, p.versionCode, p.versionName, p.reportId
                )
                rebuildIndex(storeDir, caseManifest(caseDir))
                if (decision == "approve") {
                    "Recorded: you approved ${p.legIds.joinToString(", ")} for build ${p.versionName} — the decision is in the promotion ledger, bound to the report's hashes."
                } else {
                    "Recorded: build ${p.versionName} stays on hold — the decision is in the promotion ledger."
                }
            }
            else -> {
                "Understood — no decision recorded. Tell me what is wrong in the case and I will correct the record and present it again."
            }
        }
    }
}
