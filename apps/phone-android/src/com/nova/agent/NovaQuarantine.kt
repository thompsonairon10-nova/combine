package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * NovaQuarantine — LD-2: fail-closed input quarantine for all
 * machine input seams (layered design §3; the rule's one home
 * is contracts/connectors.md, general rules).
 *
 * The unreadable rule, generalized from chat to every input
 * seam: a machine payload is examined BEFORE it is believed.
 * Connector replies, mail lists, web-search records and import
 * rows pass [inspect] (or the import door's scans) at the seam
 * where they enter; what passes crosses into her working
 * memory and store exactly as before, and what fails is held
 * in `archive/quarantine/` beside the journal and snapshots —
 * named with its reason, never silently dropped and never
 * silently admitted. Quarantined material is evidence about a
 * broken feed, never data: it lives outside the store and
 * outside every retrieval root, and no road reads it back as
 * fact. The only roads out are a fresh, valid payload from the
 * same seam (admitted on its own merits; the held one stays as
 * evidence) and the owner's word (the release door in
 * NovaChat), and a release is recorded in the index.
 *
 * Shape of the file, in the NovaSnapshots / NovaStopTrigger
 * mould:
 *  - [validate] is PURE — the agri guard-engine form (§11(c)):
 *    a fixed order (parse → shape → records → provenance),
 *    every rejection a named reason. No IO.
 *  - The store core is dir-based (a storeDir in, files under
 *    NovaArchive's archive home), so the host fixture drives
 *    it directly.
 *  - [inspect] is the live seam the tools call: it holds what
 *    fails, journals it, throws [Refusal] on a payload-level
 *    refusal (the line built on the tool's own failure lead,
 *    so the funnel's step settle needs no new wording), and
 *    returns the CLEANED body for the tool's existing parsers.
 *
 * The index is append-only JSONL (one line per event). A hold
 * line carries the gate envelope's quarantine payload keys
 * under their own names — reason, quarantine_path, source,
 * sha256 — plus seam, ts and expect, with run_id / snapshot_id
 * standing null: LD-3's audit writer lifts these lines into
 * envelope quarantine events without renaming a key (the
 * LD-3 joint, named in the lane's design paper).
 */
object NovaQuarantine {

    // ---------- caps (policy values; home: contracts/connectors.md) ----------

    const val MAX_PAYLOAD_FILES = 100
    const val MAX_TOTAL_BYTES = 8L * 1024 * 1024

    // ---------- the reason vocabulary ----------

    const val REASON_UNPARSEABLE = "unparseable_payload"
    const val REASON_MISSING_LIST = "missing_record_list"
    const val REASON_UNEXPECTED_SHAPE = "unexpected_shape"
    const val REASON_RECORD_MISSING_SUBJECT = "record_missing_subject"
    const val REASON_MISSING_SUBJECT = "missing_subject_identifier"
    const val REASON_MISSING_FIELD = "missing_required_field"
    const val REASON_MISSING_PROVENANCE = "missing_provenance"
    const val REASON_QUARANTINE_UNAVAILABLE = "quarantine_unavailable"

    /** The plain-words form of a reason, for the refusal line
     *  (the unreadable rule's voice: what was wrong, plainly). */
    fun plainReason(reason: String): String = when (reason) {
        REASON_UNPARSEABLE -> "it wasn't readable data at all"
        REASON_MISSING_LIST -> "it carried no list where its contract names one"
        REASON_UNEXPECTED_SHAPE -> "it came back in a shape its contract doesn't name"
        REASON_RECORD_MISSING_SUBJECT, REASON_MISSING_SUBJECT ->
            "it named no subject I can tie it to"
        REASON_MISSING_FIELD -> "it carried neither of the lists its contract names"
        REASON_MISSING_PROVENANCE -> "it carried no source or receipt time I can stamp"
        REASON_QUARANTINE_UNAVAILABLE -> "my quarantine store isn't available to hold it"
        else -> "it didn't pass inspection"
    }

    // ---------- the contract a seam declares ----------

    enum class Expect { STATE, RECORDS, ANY }

    /**
     * One seam's declared expectation: the payload's shape,
     * the wrapper keys a record list may live under, the
     * subject keys a record must name at least one of, whether
     * records are checked at all (positional result arrays —
     * Spotify's library_check booleans — declare false), and
     * whether a STATE payload must name its subject.
     */
    data class Spec(
        val expect: Expect,
        val wrapperKeys: List<String> = emptyList(),
        val subjectKeys: List<String> = emptyList(),
        val recordCheck: Boolean = true,
        val subjectRequired: Boolean = false,
        /** When a record names no subject itself, look inside
         *  these sub-objects for one (Spotify's {track: {…}}
         *  list items are the standing case). */
        val recordUnwrapKeys: List<String> = emptyList(),
        /** For a STATE payload whose subject check is
         *  required: the sub-objects the subject may stand in
         *  (a wrapped message may stand under "message"/"data"). */
        val stateUnwrapKeys: List<String> = emptyList()
    )

    /** A payload-level refusal, carrying the composed result
     *  line. Thrown by [inspect], caught by the calling tool's
     *  executor beside its own failure paths. */
    class Refusal(val line: String) : Exception(line)

    data class HeldRecord(val raw: String, val reason: String)

    sealed class Verdict {
        data class Admitted(val cleanBody: String, val held: List<HeldRecord>) : Verdict()
        data class Refused(val reason: String) : Verdict()
    }

    // ---------- the pure validator ----------

    private fun subjectValue(o: JSONObject, keys: List<String>): String {
        for (k in keys) {
            if (o.isNull(k)) continue
            val v = o.opt(k) ?: continue
            val s = when (v) {
                is String -> v.trim()
                is Number, is Boolean -> v.toString()
                // A structured value under a subject key is a
                // subject tie (Dropbox search matches carry
                // their subject as a "metadata" object).
                is JSONObject -> if (v.length() > 0) "object" else ""
                is JSONArray -> if (v.length() > 0) "array" else ""
                else -> ""
            }
            if (s.isNotEmpty()) return s
        }
        return ""
    }

    private fun recordSubject(el: JSONObject, spec: Spec): String {
        val own = subjectValue(el, spec.subjectKeys)
        if (own.isNotEmpty()) return own
        for (unwrap in spec.recordUnwrapKeys) {
            val inner = el.optJSONObject(unwrap) ?: continue
            val v = subjectValue(inner, spec.subjectKeys)
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    /** Split [arr] into (kept, held) under the record rule. */
    private fun checkRecords(arr: JSONArray, spec: Spec): Pair<JSONArray, List<HeldRecord>> {
        val kept = JSONArray()
        val held = mutableListOf<HeldRecord>()
        for (i in 0 until arr.length()) {
            val el = arr.opt(i)
            val ok = el is JSONObject &&
                (spec.subjectKeys.isEmpty() || recordSubject(el, spec).isNotEmpty())
            if (!spec.recordCheck) {
                kept.put(el)
            } else if (ok) {
                kept.put(el)
            } else {
                held.add(HeldRecord(el?.toString() ?: "null", REASON_RECORD_MISSING_SUBJECT))
            }
        }
        return kept to held
    }

    /** Every record list inside [o] under the declared
     *  wrapper keys: directly under a key, or one level down
     *  as a section's "items" array (the Spotify sections
     *  form). Each entry is (owner, key, array) — putting the
     *  cleaned array back at (owner, key) rebuilds the body. */
    private fun findAllLists(o: JSONObject, keys: List<String>): List<Triple<JSONObject, String, JSONArray>> {
        val out = mutableListOf<Triple<JSONObject, String, JSONArray>>()
        for (k in keys) {
            val direct = o.optJSONArray(k)
            if (direct != null) {
                out.add(Triple(o, k, direct))
                continue
            }
            val section = o.optJSONObject(k) ?: continue
            val items = section.optJSONArray("items") ?: continue
            out.add(Triple(section, "items", items))
        }
        return out
    }

    /** Record-check every list in [o]; returns (changed, held). */
    private fun checkObjectLists(o: JSONObject, spec: Spec): Pair<Boolean, List<HeldRecord>> {
        var heldAll: List<HeldRecord> = emptyList()
        var changed = false
        for ((owner, key, list) in findAllLists(o, spec.wrapperKeys)) {
            val (kept, held) = checkRecords(list, spec)
            if (held.isNotEmpty()) {
                owner.put(key, kept)
                heldAll = heldAll + held
                changed = true
            }
        }
        return changed to heldAll
    }

    /**
     * The validator. Fixed order — parse, shape, records,
     * provenance (the seam presents source + receipt time; a
     * seam that cannot stamp them has not examined anything).
     * A blank body is admitted untouched: it carries no payload
     * and there is nothing to hold as fact.
     */
    fun validate(body: String, spec: Spec, source: String, retrievedAt: Long): Verdict {
        if (source.isEmpty() || retrievedAt <= 0L) return Verdict.Refused(REASON_MISSING_PROVENANCE)
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return Verdict.Admitted(body, emptyList())
        var obj: JSONObject? = null
        var arr: JSONArray? = null
        if (trimmed.startsWith("[")) {
            arr = try { JSONArray(trimmed) } catch (e: Exception) { null }
            if (arr == null) obj = try { JSONObject(trimmed) } catch (e: Exception) { null }
        } else {
            obj = try { JSONObject(trimmed) } catch (e: Exception) { null }
            if (obj == null) arr = try { JSONArray(trimmed) } catch (e: Exception) { null }
        }
        if (obj == null && arr == null) return Verdict.Refused(REASON_UNPARSEABLE)
        return when (spec.expect) {
            Expect.STATE -> {
                if (arr != null) return Verdict.Refused(REASON_UNEXPECTED_SHAPE)
                val o = obj!!
                if (spec.subjectRequired) {
                    var subject = subjectValue(o, spec.subjectKeys)
                    if (subject.isEmpty()) {
                        for (k in spec.stateUnwrapKeys) {
                            val inner = o.optJSONObject(k) ?: continue
                            subject = subjectValue(inner, spec.subjectKeys)
                            if (subject.isNotEmpty()) break
                        }
                    }
                    if (subject.isEmpty()) return Verdict.Refused(REASON_MISSING_SUBJECT)
                }
                Verdict.Admitted(body, emptyList())
            }
            Expect.RECORDS -> {
                if (arr != null) {
                    val (kept, held) = checkRecords(arr, spec)
                    Verdict.Admitted(if (held.isEmpty()) body else kept.toString(), held)
                } else {
                    val o = obj!!
                    if (findAllLists(o, spec.wrapperKeys).isEmpty()) {
                        return Verdict.Refused(REASON_MISSING_LIST)
                    }
                    val (changed, held) = checkObjectLists(o, spec)
                    Verdict.Admitted(if (changed) o.toString() else body, held)
                }
            }
            Expect.ANY -> {
                if (arr != null) {
                    val (kept, held) = checkRecords(arr, spec)
                    Verdict.Admitted(if (held.isEmpty()) body else kept.toString(), held)
                } else {
                    val o = obj!!
                    val (changed, held) = checkObjectLists(o, spec)
                    Verdict.Admitted(if (changed) o.toString() else body, held)
                }
            }
        }
    }

    // ---------- hashes ----------

    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // ---------- the store (dir-based core) ----------

    fun quarantineDir(storeDir: File): File = NovaArchive.quarantineDir(storeDir)

    fun indexFile(storeDir: File): File = File(quarantineDir(storeDir), "index.jsonl")

    private fun readIndexLines(storeDir: File): List<String> {
        val f = indexFile(storeDir)
        if (!f.exists()) return emptyList()
        return try {
            f.readLines().filter { it.isNotBlank() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Every index event, oldest first. */
    fun entries(storeDir: File): List<JSONObject> =
        readIndexLines(storeDir).mapNotNull { try { JSONObject(it) } catch (e: Exception) { null } }

    fun heldCount(storeDir: File): Int =
        entries(storeDir).count { it.optString("event", "") == "hold" }

    private fun appendIndex(storeDir: File, line: JSONObject) {
        val dir = quarantineDir(storeDir)
        dir.mkdirs()
        indexFile(storeDir).appendText(line.toString() + "\n", Charsets.UTF_8)
    }

    private fun journal(text: String) {
        try {
            NovaJournal.write("quarantine", "input", text)
        } catch (e: Exception) {
            // The journal must never take the seam down; the
            // index is the record of record.
        }
    }

    /**
     * Hold one payload (a whole body, one record, or one
     * import row) under a fresh quarantine id. Writes the
     * payload file (named from the id only — no name ever
     * derives from payload content), appends the hold line,
     * prunes to the caps, and journals unless [journalIt] is
     * false (a record batch journals once, at the seam).
     * Returns the quarantine id.
     */
    @Synchronized
    fun hold(
        storeDir: File, seam: String, source: String, reason: String,
        payload: String, retrievedAt: Long, expect: String, journalIt: Boolean = true
    ): String {
        val seq = readIndexLines(storeDir).size
        val id = "q$retrievedAt-$seq"
        val dir = quarantineDir(storeDir)
        dir.mkdirs()
        val file = File(dir, "$id.payload")
        file.writeText(payload, Charsets.UTF_8)
        appendIndex(
            storeDir, JSONObject()
                .put("event", "hold")
                .put("id", id)
                .put("ts", retrievedAt)
                .put("seam", seam)
                .put("source", source)
                .put("reason", reason)
                .put("sha256", sha256(payload))
                .put("quarantine_path", "archive/quarantine/$id.payload")
                .put("expect", expect)
                .put("run_id", JSONObject.NULL)
                .put("snapshot_id", JSONObject.NULL)
        )
        pruneCaps(storeDir)
        if (journalIt) journal("Held $id from $source at the $seam seam: $reason. It is set aside in quarantine and has not been used.")
        return id
    }

    /** Oldest-first pruning past the caps; the index lines of
     *  pruned payloads stay, and each prune is recorded. */
    @Synchronized
    fun pruneCaps(storeDir: File) {
        val dir = quarantineDir(storeDir)
        if (!dir.exists()) return
        val files = (dir.listFiles { f -> f.name.endsWith(".payload") } ?: return)
            .sortedWith(
                compareBy(
                    { it.lastModified() },
                    { it.name.removeSuffix(".payload").substringAfterLast('-').toLongOrNull() ?: Long.MAX_VALUE },
                    { it.name }
                )
            )
        var count = files.size
        var bytes = files.sumOf { it.length() }
        var pruned = 0
        val it = files.iterator()
        val now = System.currentTimeMillis()
        while ((count > MAX_PAYLOAD_FILES || bytes > MAX_TOTAL_BYTES) && it.hasNext()) {
            val f = it.next()
            val id = f.name.removeSuffix(".payload")
            bytes -= f.length()
            count--
            if (f.delete()) {
                pruned++
                appendIndex(
                    storeDir, JSONObject()
                        .put("event", "prune")
                        .put("id", id)
                        .put("ts", now)
                        .put("reason", "cap")
                )
            }
        }
        if (pruned > 0) journal("Quarantine pruned $pruned held payload(s) past its caps (at most $MAX_PAYLOAD_FILES files, at most $MAX_TOTAL_BYTES bytes); their index lines stay.")
    }

    // ---------- release by his word ----------

    private val ID_FORM = Regex("^q\\d+-\\d+$")

    /**
     * The release door's pure matcher: the owner's exact forms
     * — "release quarantine <id>" or "release <id>" — with the
     * id in its closed grammar. Anything else is ordinary chat
     * text (null), never a release.
     */
    fun releaseCommand(text: String): String? {
        val t = text.trim().lowercase()
        val rest = when {
            t.startsWith("release quarantine ") -> t.removePrefix("release quarantine ").trim()
            t.startsWith("release ") -> t.removePrefix("release ").trim()
            else -> return null
        }
        return if (ID_FORM.matches(rest)) rest else null
    }

    sealed class ReleaseOutcome {
        data class Released(val seam: String, val source: String, val reason: String) : ReleaseOutcome()
        object NotFound : ReleaseOutcome()
        object AlreadyReleased : ReleaseOutcome()
    }

    /** Release one held item by id: appends the release line
     *  (the hold line is never edited — the index is
     *  append-only), journals it, and reports the outcome. */
    @Synchronized
    fun release(storeDir: File, id: String, ts: Long): ReleaseOutcome {
        val evs = entries(storeDir)
        val holdLine = evs.firstOrNull {
            it.optString("event", "") == "hold" && it.optString("id", "") == id
        } ?: return ReleaseOutcome.NotFound
        if (evs.any { it.optString("event", "") == "release" && it.optString("id", "") == id }) {
            return ReleaseOutcome.AlreadyReleased
        }
        appendIndex(
            storeDir, JSONObject()
                .put("event", "release")
                .put("id", id)
                .put("ts", ts)
                .put("by", "owner word")
                .put("seam", holdLine.optString("seam", ""))
                .put("sha256", holdLine.optString("sha256", ""))
        )
        journal("Released $id by the owner's word (held from ${holdLine.optString("source", "")}: ${holdLine.optString("reason", "")}). The release is recorded; the held bytes stay as evidence.")
        return ReleaseOutcome.Released(
            holdLine.optString("seam", ""),
            holdLine.optString("source", ""),
            holdLine.optString("reason", "")
        )
    }

    /** True when the index carries a release standing for this
     *  exact payload (by hash) at this seam. */
    fun isReleased(storeDir: File, seam: String, payloadSha256: String): Boolean =
        entries(storeDir).any {
            it.optString("event", "") == "release" &&
                it.optString("seam", "") == seam &&
                it.optString("sha256", "") == payloadSha256
        }

    // ---------- the held-count note (read by the funnel) ----------

    private val pendingHeld = ThreadLocal<Int>()

    private fun noteHeld(n: Int) {
        if (n > 0) pendingHeld.set((pendingHeld.get() ?: 0) + n)
    }

    /** The count note NovaChat's connector/mail branches
     *  append to a call's result ("" when nothing was held
     *  during the call). Reading it clears it. */
    fun takeHeldNote(displayName: String): String {
        val n = pendingHeld.get() ?: 0
        pendingHeld.set(0)
        if (n <= 0) return ""
        return "\nQuarantine: $n record(s) from $displayName didn't pass inspection and were set aside — not used. The rest passed."
    }

    // ---------- the seam ----------

    /** The refusal line, built on the calling tool's own
     *  failure lead so the funnel's step settle marks the step
     *  failed with no new wording anywhere. */
    fun refusalLine(lead: String, displayName: String, reason: String, id: String?): String =
        "$lead — the reply from $displayName didn't pass inspection: ${plainReason(reason)}." +
            " I set it aside in quarantine${if (id != null) " ($id)" else ""} and haven't used it;" +
            " nothing from it is in this answer or my memory."

    /** The store dir of the currently loaded store, or null. */
    fun liveStoreDir(): File? = try {
        NovaStore.currentFile()?.parentFile
    } catch (e: Exception) {
        null
    }

    /**
     * Examine one seam payload. Returns the CLEANED body for
     * the tool's existing parsers; throws [Refusal] on a
     * payload-level refusal (already held + journalled). Held
     * records are held + journalled here and counted into the
     * funnel's note. A payload the owner released (same seam,
     * same hash) is admitted as-is, and the admission is
     * journalled as under his release.
     */
    fun inspect(
        storeDir: File?, seam: String, source: String, lead: String,
        displayName: String, body: String, spec: Spec,
        retrievedAt: Long = System.currentTimeMillis()
    ): String {
        if (storeDir == null) {
            throw Refusal(refusalLine(lead, displayName, REASON_QUARANTINE_UNAVAILABLE, null))
        }
        if (isReleased(storeDir, seam, sha256(body))) {
            journal("A payload from $source at the $seam seam matched a release the owner gave; admitted under his release.")
            return body
        }
        return when (val v = validate(body, spec, source, retrievedAt)) {
            is Verdict.Refused -> {
                val id = hold(storeDir, seam, source, v.reason, body, retrievedAt, spec.expect.name)
                throw Refusal(refusalLine(lead, displayName, v.reason, id))
            }
            is Verdict.Admitted -> {
                if (v.held.isNotEmpty()) {
                    for (h in v.held) {
                        hold(storeDir, seam, source, h.reason, h.raw, retrievedAt, spec.expect.name, journalIt = false)
                    }
                    journal("Held ${v.held.size} record(s) from $source at the $seam seam: ${v.held.first().reason}. They are set aside in quarantine and have not been used.")
                    noteHeld(v.held.size)
                }
                v.cleanBody
            }
        }
    }

    /** The live seam: [inspect] against the loaded store. */
    fun inspectLive(
        seam: String, source: String, lead: String, displayName: String,
        body: String, spec: Spec
    ): String = inspect(liveStoreDir(), seam, source, lead, displayName, body, spec)
}
