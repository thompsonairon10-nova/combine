package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaStepPayload — vc216 §STEPS-INFORMATION (DESIGN §1.2–§1.6):
 * the payload a step's result fills its record with, the caps
 * that bound it, the secrets scrub every payload string passes,
 * the generic derivation (the engine net's pure seam), and the
 * per-turn results stash the linksCard rides.
 *
 * THE DISCIPLINE. Every string that enters a step record
 * through this door is scrubbed with
 * [NovaSecrets.scan]`.redacted` FIRST (§1.6 — terminal output
 * can echo a token inside a clone URL; no raw secret ever
 * persists in a record), then capped (§1.5). The caps bind the
 * RECORD; live surfaces keep their own whole forms.
 */
object NovaStepPayload {

    // ---------- §1.5 caps ----------

    const val FOUND_CAP: Int = 120
    const val DETAIL_CAP: Int = 240
    const val TERM_LINES_CAP: Int = 40
    const val TERM_LINE_CHARS: Int = 200
    const val EXCERPT_LINES_CAP: Int = 12
    const val SITES_CAP: Int = 10
    const val DOCS_CAP: Int = 10
    const val PICS_CAP: Int = 4
    const val DIFF_LINES_CAP: Int = 60
    const val STEP_PAYLOAD_CAP: Int = 6000
    const val CUT_MARKER: String = "…(earlier output cut)"

    /** One step's payload: the findings line, the family
     *  arrays, the content lines (terminal tail or a read /
     *  fetch excerpt — the breakdown's termLines slot), the
     *  diff lines and counts, the pictures, and an optional
     *  target the fill names. Empty everywhere = no payload. */
    data class Payload(
        val found: String = "",
        val sites: List<String> = emptyList(),
        val docs: List<String> = emptyList(),
        val contentLines: List<String> = emptyList(),
        val diffLines: List<String> = emptyList(),
        val adds: Int? = null,
        val dels: Int? = null,
        val pics: List<NovaSteps.Pic> = emptyList(),
        val target: String = ""
    ) {
        fun isEmpty(): Boolean =
            found.isEmpty() && sites.isEmpty() && docs.isEmpty() &&
                contentLines.isEmpty() && diffLines.isEmpty() &&
                pics.isEmpty() && adds == null && dels == null && target.isEmpty()
    }

    /** One item of the turn's results set: title + url +
     *  snippet, an optional source thumbnail, and a host-only
     *  site icon for the result card. */
    data class ResultItem(
        val title: String,
        val url: String,
        val snippet: String = "",
        val image: String = "",
        val icon: String = ""
    )

    // ---------- scrub + clip primitives ----------

    /** §1.6: the secrets scrub — every payload string passes
     *  the standing key-hiding scanner's redacted copy. */
    fun scrub(text: String): String =
        try { NovaSecrets.scan(text).redacted } catch (e: Exception) { text }

    /** Scrub, collapse to one line, clip at [cap]. */
    fun clipLine(text: String, cap: Int = FOUND_CAP): String {
        val one = scrub(text).replace(Regex("\\s+"), " ").trim()
        return if (one.length <= cap) one else one.substring(0, cap).trimEnd()
    }

    /** Scrub one line and clip it at the content-line cap. */
    private fun clipContentLine(text: String): String {
        val one = scrub(text).trimEnd()
        return if (one.length <= TERM_LINE_CHARS) one else one.substring(0, TERM_LINE_CHARS)
    }

    /** The first substance line of a result text: the first
     *  non-blank line that is not boilerplate furniture (a
     *  bare marker, a separator, a truncation note). "" when
     *  the text holds none. Pure. */
    fun firstSubstanceLine(text: String): String {
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("…") || line.startsWith("[Truncated")) continue
            if (line.all { it == '-' || it == '=' || it == '*' }) continue
            return line
        }
        return ""
    }

    /** Is this result a failure / refusal lead? The standing
     *  classifiers (§LOOP-RECOVERY's own reads): a refusal
     *  (NovaLoopHarness.isRefusal), a wall
     *  (NovaTurnWall.kindFor), or a failure-shaped head. A
     *  failed call's text is never dressed as a finding. */
    fun isFailureShaped(out: String): Boolean {
        val t = out.trim()
        if (t.isEmpty()) return true
        return try {
            NovaLoopHarness.isRefusal(t) ||
                NovaTurnWall.kindFor(t) != null ||
                NovaLoopHarness.failureKind(t).isNotEmpty() ||
                t.startsWith("Not downloaded") || t.startsWith("Not built") ||
                t.startsWith("Not run") || t.startsWith("Not done") ||
                t.contains(" failed — ") || t.contains(" failed: ")
        } catch (e: Exception) {
            false
        }
    }

    // ---------- capped field composers (pure) ----------

    /** Content lines, TAIL-kept (terminal output): at most
     *  [TERM_LINES_CAP] lines, the cut named by the standing
     *  marker riding as the first kept line. */
    fun tailLines(text: String): List<String> {
        val lines = text.split("\n").map { clipContentLine(it) }
            .dropLastWhile { it.isBlank() }
        if (lines.size <= TERM_LINES_CAP) return lines
        val kept = lines.takeLast(TERM_LINES_CAP - 1)
        return listOf(CUT_MARKER) + kept
    }

    /** Content lines, HEAD-kept (a read / fetch excerpt): the
     *  first [EXCERPT_LINES_CAP] lines. */
    fun excerptLines(text: String, cap: Int = EXCERPT_LINES_CAP): List<String> =
        text.split("\n").take(cap).map { clipContentLine(it) }

    fun capSites(urls: List<String>): List<String> =
        urls.map { scrub(it).trim() }.filter { it.isNotEmpty() }.distinct().take(SITES_CAP)

    fun capDocs(names: List<String>): List<String> =
        names.map { clipLine(it, TERM_LINE_CHARS) }.filter { it.isNotEmpty() }.take(DOCS_CAP)

    fun capPics(pics: List<NovaSteps.Pic>): List<NovaSteps.Pic> =
        pics.filter { it.image.isNotEmpty() }.take(PICS_CAP).map {
            NovaSteps.Pic(scrub(it.image).trim(), scrub(it.link).trim(), clipLine(it.label, TERM_LINE_CHARS))
        }

    fun capDiff(lines: List<String>): List<String> =
        lines.take(DIFF_LINES_CAP).map { clipContentLine(it) }

    /** The whole-payload cap (§1.5): fields stand in family
     *  order — found, sites, docs, pics, diff, counts — and
     *  the CONTENT LINES are cut first when the total runs
     *  past [STEP_PAYLOAD_CAP]; the findings line and the
     *  object are never cut. */
    fun enforceCap(p: Payload): Payload {
        fun size(q: Payload): Int =
            q.found.length + q.target.length +
                q.sites.sumOf { it.length } + q.docs.sumOf { it.length } +
                q.contentLines.sumOf { it.length } + q.diffLines.sumOf { it.length } +
                q.pics.sumOf { it.image.length + it.link.length + it.label.length }
        if (size(p) <= STEP_PAYLOAD_CAP) return p
        var content = p.contentLines
        var cur = p.copy(contentLines = content)
        while (size(cur) > STEP_PAYLOAD_CAP && content.isNotEmpty()) {
            content = content.dropLast(1)
            cur = cur.copy(contentLines = content)
        }
        if (size(cur) <= STEP_PAYLOAD_CAP) return cur
        var diff = cur.diffLines
        while (size(cur) > STEP_PAYLOAD_CAP && diff.isNotEmpty()) {
            diff = diff.dropLast(1)
            cur = cur.copy(diffLines = diff)
        }
        return cur
    }

    // ---------- the fill door ----------

    /**
     * Fill [step] from [payload] through the caps + scrub.
     * [blanksOnly] (the engine net on an adopted step): a
     * field the branch already filled is NEVER overwritten —
     * only blanks are filled. Branch fills call with
     * blanksOnly = false for their own fields. The step's
     * `found` setter already runs cleanStepText; every value
     * here is scrubbed before it reaches the record.
     */
    fun fillStep(step: NovaSteps.Step, payload: Payload, blanksOnly: Boolean = false) {
        val p = enforceCap(
            Payload(
                found = if (payload.found.isEmpty()) "" else clipLine(payload.found),
                sites = capSites(payload.sites),
                docs = capDocs(payload.docs),
                contentLines = payload.contentLines.take(TERM_LINES_CAP).map { clipContentLine(it) },
                diffLines = capDiff(payload.diffLines),
                adds = payload.adds, dels = payload.dels,
                pics = capPics(payload.pics),
                target = if (payload.target.isEmpty()) "" else clipLine(payload.target, DETAIL_CAP)
            )
        )
        if (p.found.isNotEmpty() && (!blanksOnly || step.found.isEmpty())) step.found = p.found
        if (p.target.isNotEmpty() && (!blanksOnly || step.target.isEmpty())) step.target = p.target
        // Lists: blanks-only fills a list only when the branch
        // left it empty (the branch's own list stands whole);
        // a branch fill replaces nothing — it appends its own
        // entries in order, deduped.
        if (!blanksOnly || step.sites.isEmpty()) {
            for (s in p.sites) if (s !in step.sites) step.sites.add(s)
        }
        if (!blanksOnly || step.docs.isEmpty()) {
            for (d in p.docs) if (d !in step.docs) step.docs.add(d)
        }
        if (step.docs.size > DOCS_CAP) {
            val keep = step.docs.take(DOCS_CAP); step.docs.clear(); step.docs.addAll(keep)
        }
        if (step.sites.size > SITES_CAP) {
            val keep = step.sites.take(SITES_CAP); step.sites.clear(); step.sites.addAll(keep)
        }
        if (p.contentLines.isNotEmpty() && (!blanksOnly || step.termLines.isEmpty())) {
            if (!blanksOnly) step.termLines.clear()
            step.termLines.addAll(p.contentLines)
        }
        if (p.diffLines.isNotEmpty() && (!blanksOnly || step.diffLines.isEmpty())) {
            if (!blanksOnly) step.diffLines.clear()
            step.diffLines.addAll(p.diffLines)
        }
        if (p.adds != null && (!blanksOnly || step.adds == null)) step.adds = p.adds
        if (p.dels != null && (!blanksOnly || step.dels == null)) step.dels = p.dels
        for (pic in p.pics) if (pic !in step.pics && step.pics.size < PICS_CAP) step.pics.add(pic)
    }

    /** Convenience: fill only the findings line (the connector
     *  branches' one-line settle, §1.3). */
    fun fillFound(step: NovaSteps.Step, found: String) {
        if (found.isEmpty()) return
        fillStep(step, Payload(found = found))
    }

    /** The generic findings line for a result text: its first
     *  substance line, clipped + scrubbed; "" for a failure /
     *  refusal-shaped result. */
    fun foundOf(out: String): String {
        if (isFailureShaped(out)) return ""
        val line = firstSubstanceLine(out)
        return if (line.isEmpty()) "" else clipLine(line)
    }

    // ---------- §1.4 the generic derivation (pure) ----------

    private val URL_RE = Regex("""https?://[^\s"'<>\)\]]+""")

    /**
     * The engine net's derivation from a call's raw result:
     * a failure / refusal lead derives NOTHING; otherwise the
     * first substance line is `found`, the http(s) URLs in
     * order are `sites` (≤ cap), and the remainder's first
     * ≤12 lines are the content lines.
     */
    fun deriveGeneric(out: String): Payload {
        if (out.isBlank() || isFailureShaped(out)) return Payload()
        val foundLine = firstSubstanceLine(out)
        if (foundLine.isEmpty()) return Payload()
        val sites = URL_RE.findAll(out).map { it.value.trimEnd('.', ',', ';') }.toList()
        val rest = out.lineSequence()
            .dropWhile { it.trim() != foundLine }
            .drop(1)
            .joinToString("\n")
        return Payload(
            found = clipLine(foundLine),
            sites = capSites(sites),
            contentLines = if (rest.isBlank()) emptyList() else excerptLines(rest)
        )
    }

    // ---------- device_files family composers (pure, §1.3) ----------

    /** Read: the excerpt + the first substance line. The
     *  LegResult text of a read carries a "— path (bytes) —"
     *  furniture head; the substance starts after it. */
    fun readPayload(resultText: String, fileName: String): Payload {
        val body = resultText.substringAfter("\n", resultText)
        return Payload(
            found = clipLine(firstSubstanceLine(body)),
            docs = if (fileName.isEmpty()) emptyList() else listOf(fileName),
            contentLines = excerptLines(body)
        )
    }

    /** List: "N entries — <first names…>". */
    fun listPayload(resultText: String): Payload {
        val lines = resultText.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        val entryLines = lines.drop(1)
        val names = entryLines.take(3).map { it.removePrefix("• ").substringBefore(" —").substringBefore(" (").trim().trimEnd('/') }
        val found = when {
            entryLines.isEmpty() -> firstSubstanceLine(resultText)
            else -> "${entryLines.size} entries — ${names.joinToString(", ")}"
        }
        return Payload(found = clipLine(found))
    }

    /** Photos: "N photos — newest <name> (<date>)". */
    fun photosPayload(resultText: String): Payload {
        val lines = resultText.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        val photoLines = lines.filter { Regex("""^\d+\.\s""").containsMatchIn(it) }
        if (photoLines.isEmpty()) return Payload(found = clipLine(firstSubstanceLine(resultText)))
        val first = photoLines.first().substringAfter(". ").trim()
        val name = first.substringBefore(" —").trim()
        val date = first.split(" — ").getOrNull(1)?.trim() ?: ""
        val found = "${photoLines.size} photos — newest $name" + if (date.isNotEmpty()) " ($date)" else ""
        return Payload(found = clipLine(found))
    }

    /** Search (device_files): the staged hit line + its path. */
    fun searchPayload(resultText: String, hitPath: String): Payload {
        val first = firstSubstanceLine(resultText)
        val also = resultText.split("\n").drop(1)
            .map { it.trim() }.filter { it.isNotEmpty() }
        return Payload(
            found = clipLine(first),
            docs = also,
            target = hitPath
        )
    }

    // ---------- the step-payload stash (executor -> engine) ----------

    private val stepPayloadStash = ThreadLocal<Payload>()

    /** Stash a step payload an executor composed for the
     *  engine's close door (the self_view picture mirror —
     *  a branch with no step of its own). */
    fun stashStepPayload(p: Payload) { stepPayloadStash.set(p) }

    /** Consume the stashed step payload (null when none). */
    fun consumeStepPayload(): Payload? {
        val v = stepPayloadStash.get()
        stepPayloadStash.remove()
        return v
    }

    // ---------- the per-turn results stash (§2.4) ----------

    private val resultsStash = ThreadLocal<MutableList<ResultItem>>()

    /** Stash this call's results set for the turn's reply:
     *  the LAST results-bearing call of the turn wins (the
     *  pendingAttachRecord idiom — a new stash replaces the
     *  old whole). */
    fun stashResults(items: List<ResultItem>) {
        if (items.isEmpty()) return
        resultsStash.set(items.take(5).toMutableList())
    }

    /** Consume the turn's results set (null when the turn
     *  produced none) and clear the stash in the same breath. */
    fun consumeResults(): List<ResultItem>? {
        val v = resultsStash.get()
        resultsStash.remove()
        return v?.toList()
    }

    /** The linksCard rider JSON for a results set (≤5 items). */
    fun linksCardJson(items: List<ResultItem>): JSONObject {
        val arr = JSONArray()
        for (it in items.take(5)) {
            val o = JSONObject()
                .put("title", clipLine(it.title, TERM_LINE_CHARS))
                .put("url", it.url)
                .put("snippet", clipLine(it.snippet, 240))
            if (it.image.isNotEmpty()) o.put("image", it.image)
            if (it.icon.isNotEmpty()) o.put("icon", it.icon)
            arr.put(o)
        }
        return JSONObject().put("items", arr)
    }
}
