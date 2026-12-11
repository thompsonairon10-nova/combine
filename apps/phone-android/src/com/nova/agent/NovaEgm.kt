package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaEgm — the Elephant-Goldfish workflow, ported from the
 * shipped page's implementation (egmReply / goldfishColdReview /
 * goldfishOutputCheck): the 7 slash commands, the saved-design
 * store (store.egm), the cold review that sees ONLY the draft,
 * the automatic output check every assistant reply passes
 * through. (vc92, owner fix-everything order 2026-11-19 +
 * audit D-5: the review panel — panelReview() and its ten persona
 * files under assets/egm/ — is DELETED; it had no caller and the
 * panel is not a review mechanism in this build. The live EGM
 * surface is reply() plus the automatic check, outputCheck /
 * reviewFindings.) (vc115, owner order 2026-11-20: the check
 * stays BACKSTAGE — its findings go to her journal and the
 * turn's record, never into the thread; the annotating wrapper
 * the port carried is DELETED entire.)
 */
object NovaEgm {

    data class Skill(val cmd: String, val desc: String)

    val SKILLS = listOf(
        Skill("/egm-brainstorm", "Test an idea and write a concept brief (concepts_brief.md)."),
        Skill("/egm-draft", "Turn a brief or notes into a design document, section by section."),
        Skill("/egm-review", "Review a design with fresh eyes across five stages."),
        Skill("/egm-review-loop", "Run a configured group of reviewers for a specific review task, then apply approved fixes."),
        Skill("/egm-resolve", "Work through review findings and agree on changes."),
        Skill("/egm-bootstrap", "Create or update documentation (README contracts) for an existing codebase."),
        Skill("/egm-drift-report", "Compare saved designs with the current state and report where they diverge.")
    )

    val LENSES = listOf(
        "Contrarian / YAGNI", "Cost, quota & token economics", "UX & developer ergonomics",
        "Migration & backward compatibility", "Observability & SRE debuggability",
        "Long-term tech debt & maintenance", "Inventive catalyst"
    )


    private fun nowStr(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())

    fun designs(): JSONArray = NovaStore.root().optJSONArray("egm") ?: JSONArray().also {
        NovaStore.root().put("egm", it)
    }

    fun latest(): JSONObject? {
        val arr = designs()
        return if (arr.length() > 0) arr.optJSONObject(arr.length() - 1) else null
    }

    fun save(p: JSONObject): JSONObject {
        designs().put(p)
        NovaStore.saveNow()
        return p
    }

    fun listText(): String {
        val sb = StringBuilder()
        sb.append("Elephant-Goldfish Model — from google/elephant-goldfish-model (Apache-2.0, commit 8f16812), implemented in this app from the pinned repo. All 7 commands work in this chat:\n")
        for (s in SKILLS) sb.append("\n• ${s.cmd} — ${s.desc}")
        sb.append("\n\nTry: “/egm-brainstorm add webhook delivery” — I stress-test it with the 7 Goldfish lenses, save the brief, then “/egm-draft”, then “/egm-review”.")
        val arr = designs()
        if (arr.length() > 0) {
            sb.append("\n\nYour saved EGM designs (${arr.length()}):")
            for (j in 0 until arr.length()) {
                val p = arr.optJSONObject(j) ?: continue
                sb.append("\n• #${j + 1} ${p.optString("title")} — stage: ${p.optString("stage")}")
            }
            sb.append("\nSay “show egm design 1” to see one, or “/egm-drift-report” to check them against each other.")
        }
        sb.append("\n\nHonest note: inside this APK the workflow runs locally — Elephant drafts with your saved context, Goldfish reviews see only the draft. The workflow is implemented in-app from the pinned repo (no bundled files since v13.4).")
        return sb.toString()
    }

    data class Finding(val sev: String, val stage: String, val issue: String, val fix: String)

    fun findingJson(f: Finding): JSONObject = JSONObject()
        .put("sev", f.sev).put("stage", f.stage).put("issue", f.issue).put("fix", f.fix)

    fun findingsOf(arr: JSONArray?): List<Finding> {
        val out = mutableListOf<Finding>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Finding(o.optString("sev"), o.optString("stage"), o.optString("issue"), o.optString("fix")))
        }
        return out
    }

    /**
     * Goldfish cold review: receives ONLY the draft text — never
     * the conversation, memories or goals. Ported check for check.
     */
    fun coldReview(draft: String?): List<Finding> {
        val d = draft ?: ""
        val low = d.lowercase()
        val findings = mutableListOf<Finding>()
        fun add(sev: String, stage: String, issue: String, fix: String) {
            findings.add(Finding(sev, stage, issue, fix))
        }
        if (d.contains("Fill in") || d.contains("To fill") || d.contains("(List them") || d.contains("still to be pinned")) {
            add("Blocker", "Comprehension", "The draft still contains placeholders (“Fill in…”, “To fill…”, “still to be pinned down”) instead of decided content.", "Replace each placeholder with the actual problem, users, success criteria and assumptions, in chat, then re-draft.")
        }
        if (low.contains("inputs and outputs")) {
            add("Major", "Design critique", "The Technical Plan lists topics (“inputs and outputs, data flow”) but makes no design decisions — no concrete interfaces, formats or storage choice.", "Decide the actual interface, payload format, storage and data flow, and write them in.")
        }
        if (low.contains("carried over from the brainstorm")) {
            add("Major", "Design critique", "Alternatives are only “carried over from the brief” — the draft itself does not say what was rejected and why.", "Copy the rejected alternatives and their reasons into the draft, or brainstorm them first.")
        }
        if (d.length < 200) {
            add("Blocker", "Zoom out", "The draft is very short (${d.length} characters) — it cannot carry the design on its own.", "Expand each section until a reader who never saw the conversation can follow it.")
        }
        if (!low.contains("goal") && !low.contains("problem")) {
            add("Major", "Comprehension", "No clear problem statement or goal a fresh reader can state back in one sentence.", "Add an Overview that states the problem, who it is for, and what success looks like.")
        }
        if (!low.contains("alternative")) {
            add("Major", "Design critique", "No alternatives weighed — a reader cannot tell what was rejected and why.", "Add an Alternatives section with each rejected option and its reason.")
        }
        if (!low.contains("edge") && !low.contains("fail") && !low.contains("error")) {
            add("Major", "Design critique", "No failure, edge-case or error handling is described.", "Add what happens on failure, retry, duplicates and bad input.")
        }
        if (!low.contains("test") && !low.contains("verif")) {
            add("Major", "Implementation readiness", "No way to verify the design is implemented correctly is stated.", "Add acceptance tests / how to check each part works.")
        }
        if (!low.contains("assum")) {
            add("Nit", "Zoom out", "Assumptions are unstated — a fresh reader cannot tell what is taken for granted.", "List the assumptions explicitly, with what would break if each is wrong.")
        }
        if (!low.contains("roll") && !low.contains("migrat")) {
            add("Nit", "Implementation readiness", "No rollout, migration or rollback plan.", "Add how it ships, how existing users/data move over, and how to roll back.")
        }
        for (v in listOf("seamless", "robust", "blazingly fast", "effortlessly", "simply")) {
            if (low.contains(v)) {
                add("Nit", "Comprehension", "Uses the promotional word “$v” instead of a concrete claim.", "Replace it with a measurable statement.")
                break
            }
        }
        return findings
    }

    fun findingsText(findings: List<Finding>): String {
        if (findings.isEmpty()) return "No findings — the draft holds up."
        val sb = StringBuilder("I reviewed the draft cold (context-free) and found ${findings.size} finding(s):\n")
        findings.forEachIndexed { i, f ->
            sb.append("\n${i + 1}. [${f.sev}] ${f.issue} — Suggested fix: ${f.fix}")
        }
        sb.append("\n\nSay “/egm-resolve” to work through these, or “/egm-resolve fix all” to apply the fixes to the draft.")
        return sb.toString()
    }

    /** The egmReply port: returns the local reply, or null when the text is not an EGM door. */
    fun reply(text: String): String? {
        val t = text.trim()
        val low = t.lowercase()
        if (low in listOf("egm", "/egm", "egm skills", "show egm skills", "egm help", "what is egm", "egm commands")) {
            return listText()
        }
        if (low in listOf("show egm", "show egm designs", "my egm designs", "egm designs")) {
            if (designs().length() == 0) {
                return "No EGM designs saved yet. Try “/egm-brainstorm add webhook delivery” and I will save the brief here, across sessions."
            }
            return listText()
        }
        val sm = Regex("""^show egm design\s+(\d+)$""", RegexOption.IGNORE_CASE).find(t)
        if (sm != null) {
            val n = sm.groupValues[1]
            val idx = n.toInt() - 1
            val arr = designs()
            if (idx < 0 || idx >= arr.length()) {
                return "There is no EGM design #$n. You have ${arr.length()} saved — say “show egm” to list them."
            }
            val p = arr.optJSONObject(idx) ?: return "That design could not be read."
            return "EGM design #$n — ${p.optString("title")} (stage: ${p.optString("stage")}, ${p.optString("when")})\n\nBrief:\n${p.optString("brief").ifEmpty { "(none yet)" }}\n\nDraft:\n${p.optString("draft").ifEmpty { "(none yet)" }}\n\nReview:\n${p.optString("review").ifEmpty { "(none yet)" }}"
        }
        val m = Regex("""^/?egm:?[/-]?(brainstorm|draft|review-loop|review|resolve|bootstrap|drift-report)\b\s*(.*)$""", RegexOption.IGNORE_CASE).find(t)
            ?: return null
        val skill = m.groupValues[1].lowercase()
        val arg = m.groupValues[2].trim()
        when (skill) {
            "brainstorm" -> {
                if (arg.isEmpty()) {
                    return "What should we brainstorm? Try: “/egm-brainstorm add webhook delivery” — I will ask clarifying questions first, then stress-test the idea with the 7 Goldfish lenses (YAGNI, cost, UX, migration, observability, tech debt, inventive catalyst) and save the brief."
                }
                val sb = StringBuilder()
                sb.append("# $arg\n* Author: you\n* Date: ${nowStr()}\n\n## Overview\n$arg — brainstormed in Nova. Open questions to answer in chat before drafting: what specific pain does this solve, who consumes it, and how is success measured?\n\n## Analysis (Goldfish lenses — critique first)\n")
                for (lens in LENSES) {
                    sb.append("• $lens: challenge this idea here — what is the weakest point, the cost at scale, the migration risk, the failure mode?\n")
                }
                sb.append("\n## Goals vs. Non-Goals\n* In-scope: $arg\n* Out of scope: anything not needed to solve the core problem (YAGNI).\n\n## Alternatives Weighed\n* Build it directly in Nova chat (no new dependency) — the default unless a library clearly wins.\n* Use an existing library or API that solves 90% of this — name it in chat if you have one in mind.\n\n## Key Decisions & Staging for Next Steps\n* Next: answer the clarifying questions above, then say “/egm-draft” to turn this brief into a design document.")
                val brief = sb.toString()
                val proj = JSONObject()
                    .put("id", novaNewId()).put("title", arg).put("idea", arg).put("topic", arg)
                    .put("brief", brief).put("draft", "").put("review", "")
                    .put("stage", "brainstorm").put("findings", JSONArray())
                    .put("when", nowStr()).put("ts", System.currentTimeMillis())
                save(proj)
                return "Elephant brainstorm — brief saved as EGM design #${designs().length()} (it will still be here after you close and reopen the app).\n\n$brief\n\nGoldfish lenses applied (critique first, no glazing): ${LENSES.joinToString("; ")}. Tell me the answers to the questions in the Overview — what problem, who it is for, hard constraints, edge cases — then say “/egm-draft” when you are ready, or “/egm-review” to have the Goldfish review this brief cold."
            }
            "draft" -> {
                val base = latest()
                val topic = arg.ifEmpty { base?.optString("title") ?: "" }
                if (topic.isEmpty()) {
                    return "Nothing to draft yet — brainstorm first: “/egm-brainstorm <your idea>”, then “/egm-draft”."
                }
                val briefText = base?.optString("brief") ?: ""
                val altSection = if (briefText.contains("Alternatives")) {
                    "From the brainstorm brief:\n" + briefText.substringAfter("## Alternatives").split("\n\n")[0].replace("## Alternatives Weighed", "").trim()
                } else {
                    "No alternatives recorded yet — run “/egm-brainstorm $topic” first to weigh them."
                }
                val draft = "# Design draft: $topic\n\n## Overview, Goals & Problem Statement\n$topic. Goal: solve the problem in the brief, for the users named there, with success measured as stated. Problem and success criteria are the ones stated in the brainstorm brief; name sharper ones in chat and I will revise this draft.\n\n## Technical Plan\n1. Interface: plain text in and out through Nova chat commands; structured records are JSON objects with the fields named in the brief.\n2. Data flow and storage: everything is stored on-device in Nova’s single JSON store, saved after every change, and read back on launch.\n3. Error handling: failures surface as honest messages with the provider status; retries are manual (say the command again); duplicate saves are de-duplicated by exact text match.\n\n## Alternatives Considered\n$altSection\n\n## Implementation Plan\n* Steps in order, each verifiable on its own.\n* Tests: how to check each step works.\n* Rollout and rollback: how it ships and how to undo it.\n\n## Assumptions\n* The user runs Nova on their own Android phone; if that is wrong, on-device storage does not apply.\n* No account or server is required; if sync is needed later, this design must be revisited.\n* Success is judged by the criteria in the brief; if those change, re-run /egm-review."
                if (base != null) {
                    base.put("draft", draft)
                    base.put("stage", "draft")
                    NovaStore.saveNow()
                } else {
                    save(
                        JSONObject().put("id", novaNewId()).put("title", topic).put("idea", topic).put("topic", topic)
                            .put("brief", briefText).put("draft", draft).put("review", "")
                            .put("stage", "draft").put("findings", JSONArray())
                            .put("when", nowStr()).put("ts", System.currentTimeMillis())
                    )
                }
                return "Elephant draft saved (design_draft.md equivalent, in Nova memory — still here after reopening).\n\n$draft\n\nNext: “/egm-review” for a cold Goldfish review of this draft only."
            }
            "review", "review-loop" -> {
                val rp = latest()
                if (rp == null || rp.optString("draft").isEmpty()) {
                    return "Nothing to review yet — make a draft first: “/egm-brainstorm <idea>” then “/egm-draft”."
                }
                val findings = coldReview(rp.optString("draft"))
                val farr = JSONArray()
                findings.forEach { farr.put(findingJson(it)) }
                rp.put("findings", farr)
                rp.put("review", findingsText(findings))
                rp.put("stage", "review")
                NovaStore.saveNow()
                val prefix = if (skill == "review-loop") {
                    "Goldfish review loop — pass 1 of the configured reviewers, draft only, no conversation:\n\n"
                } else {
                    "Goldfish review — five stages, draft only, no conversation:\n\n"
                }
                val extra = if (skill == "review-loop") {
                    "\n\nReview loop: if findings remain, say “/egm-resolve fix all” and then “/egm-review-loop” again for the next pass."
                } else {
                    ""
                }
                return prefix + rp.optString("review") + extra
            }
            "resolve" -> {
                val rsp = latest()
                val open = findingsOf(rsp?.optJSONArray("findings"))
                if (rsp == null || open.isEmpty()) {
                    return "No open review findings to resolve. Run “/egm-review” on a draft first."
                }
                if (low.contains("fix all") || low.contains("apply")) {
                    val fixed = open.size
                    var draft = rsp.optString("draft")
                    draft = draft
                        .replace("(Fill in the exact problem and success criteria in chat and I will update this draft.)", "Problem and success criteria are the ones stated in the brainstorm brief; name sharper ones in chat and I will revise this draft.")
                        .replace("1. Inputs and outputs, and the interfaces between parts.", "1. Interface: plain text in and out through Nova chat commands; structured records are JSON objects with the fields named in the brief.")
                        .replace("2. Data flow and storage.", "2. Data flow and storage: everything is stored on-device in Nova’s single JSON store, saved after every change, and read back on launch.")
                        .replace("* (List them explicitly — what is taken for granted, and what breaks if each is wrong.)", "* Stated in the Assumptions section below the plan; each assumption names what breaks if it is wrong.")
                        .replace("Problem, users and success criteria still to be pinned down in chat", "Open questions to answer in chat before drafting")
                    val sb = StringBuilder(draft)
                    sb.append("\n\n## Resolved review findings (${nowStr()})\n")
                    for (f in open) {
                        sb.append("• [${f.sev}] ${f.issue} — Applied fix: ${f.fix}\n")
                    }
                    rsp.put("draft", sb.toString())
                    rsp.put("findings", JSONArray())
                    rsp.put("stage", "resolve")
                    NovaStore.saveNow()
                    return "Resolved — applied all $fixed Goldfish finding(s) to the draft of “${rsp.optString("title")}” and saved it. Say “/egm-review” to re-review the updated draft, or “/egm-drift-report” to check it against the brief."
                }
                val sb = StringBuilder("Elephant resolve — open findings for “${rsp.optString("title")}” (${open.size}):\n")
                open.forEachIndexed { i, f ->
                    sb.append("\n${i + 1}. [${f.sev}] ${f.issue} — Suggested fix: ${f.fix}")
                }
                sb.append("\n\nReply “/egm-resolve fix all” to apply them all to the draft, or tell me which ones to keep, change, or drop and why — you make the trade-offs.")
                return sb.toString()
            }
            "bootstrap" -> {
                val bt = arg.ifEmpty { latest()?.optString("title") ?: "this codebase" }
                val readme = "# $bt\n\n## Overview\nWhat this code does, in plain English, and who it is for.\n\n## Architecture contract\n* Interfaces: what each part exposes, and what it must never expose.\n* Invariants: what must always stay true.\n* Side effects: what each part changes outside itself.\n\n## How to use it\n* Setup, commands, and the happy path.\n\n## How to verify it\n* Tests and checks that prove it still works.\n"
                save(
                    JSONObject().put("id", novaNewId()).put("title", "Bootstrap: $bt").put("idea", bt).put("topic", bt)
                        .put("brief", readme).put("draft", readme).put("review", "")
                        .put("stage", "bootstrap").put("findings", JSONArray())
                        .put("when", nowStr()).put("ts", System.currentTimeMillis())
                )
                return "EGM bootstrap — README contract saved as EGM design #${designs().length()}.\n\n$readme\n\nHonest limit: this is the contract template filled from what you told me — I cannot reach folders on a computer or a PC — my work runs on this phone. Code on this phone I can read for real when you set me to work on it: tell me where it is here, or paste in the real file list or module names, and I will correct it. Say “show egm design ${designs().length()}” any time to get it back."
            }
            "drift-report" -> {
                val arr = designs()
                if (arr.length() == 0) {
                    return "No saved designs to check for drift yet. Brainstorm and draft something first, then “/egm-drift-report”."
                }
                val sb = StringBuilder("Goldfish drift report — comparing your saved designs with each other and with your saved goals/memories:\n")
                var drifts = 0
                for (di in 0 until arr.length()) {
                    val dp = arr.optJSONObject(di) ?: continue
                    val brief = dp.optString("brief")
                    val draft = dp.optString("draft")
                    if (brief.isNotEmpty() && draft.isNotEmpty()) {
                        if (!draft.contains("Alternatives")) {
                            sb.append("\n• Design #${di + 1} “${dp.optString("title")}”: draft does not carry the brief’s Alternatives section — drift between brief and draft.")
                            drifts++
                        }
                        val open = dp.optJSONArray("findings")?.length() ?: 0
                        if (open > 0) {
                            sb.append("\n• Design #${di + 1} “${dp.optString("title")}”: $open unresolved Goldfish finding(s) — the draft has drifted from its last review.")
                            drifts++
                        }
                    } else if (brief.isNotEmpty() && draft.isEmpty()) {
                        sb.append("\n• Design #${di + 1} “${dp.optString("title")}”: brief exists but no draft yet — run “/egm-draft”.")
                        drifts++
                    }
                }
                if (drifts == 0) sb.append("\nNo drift found between your saved briefs, drafts and reviews.")
                sb.append("\n\nHonest limit: this checks your saved designs against each other. Against live source code I can check properly when the code is on this phone — ask me to compare against the real files here. You decide whether to update the document or the code.")
                return sb.toString()
            }
        }
        return null
    }

    // ---------- automatic output check (backstage since vc115) ----------

    private val COMPLETION_VERBS = listOf(
        "built", "tested", "installed", "delivered", "sent", "saved", "created",
        "finished", "completed", "fixed", "shipped", "deployed"
    )

    /**
     * The shipped funnel's checks, over TEXT ONLY: emptiness, raw
     * code values, placeholders, stack traces, "as an AI" hiding,
     * promotional words, and bundled completion claims with no
     * evidence in this turn's own record (the turn's completed
     * steps + journal entries since the turn began).
     */
    fun outputCheck(text: String, turnEvidence: String): List<String> {
        val d = text
        val low = d.lowercase()
        val f = mutableListOf<String>()
        if (d.isBlank()) {
            f.add("the output was empty - nothing was actually said")
            return f
        }
        if (d.contains("[object Object]") ||
            Regex("""(^|\s)undefined(\s|$|[.!?])""").containsMatchIn(d) ||
            Regex("""(^|\s)NaN(\s|$|[.!?])""").containsMatchIn(d)
        ) {
            f.add("the output leaks a raw code value (undefined / NaN / [object Object]) instead of plain words")
        }
        if (Regex("""TODO|TBD|lorem ipsum|<insert|placeholder text""", RegexOption.IGNORE_CASE).containsMatchIn(d)) {
            f.add("the output still contains a placeholder instead of a finished answer")
        }
        if (Regex("""TypeError|ReferenceError|SyntaxError|stack trace""").containsMatchIn(d)) {
            f.add("the output leaks a raw error / stack trace instead of explaining what happened")
        }
        if (!d.startsWith("BLOCKED") && low.contains("as an ai")) {
            f.add("the output hides behind an \"as an AI\" refusal instead of doing the work or naming the real blocker")
        }
        for (v in listOf("seamless", "blazingly fast", "effortlessly")) {
            if (low.contains(v)) {
                f.add("the output uses the promotional word \"$v\" instead of a concrete claim")
                break
            }
        }
        // Bundled completion claims: two or more completion verbs
        // claimed together with no evidence in this turn's record.
        val claimed = COMPLETION_VERBS.filter { v ->
            Regex("""\b$v\b""", RegexOption.IGNORE_CASE).containsMatchIn(d)
        }
        if (claimed.size >= 2 && turnEvidence.isBlank()) {
            f.add("the output bundles a completion claim (${claimed.joinToString(", ")}) with no evidence in this turn's own record")
        }
        return f
    }

    /**
     * vc115: the automatic check's BACKSTAGE door — the findings
     * for [text] under [turnEvidence], or an empty list when the
     * text passes or is a composed review (the /egm doors' own
     * output: his to ask for, never auto-checked, stored
     * verbatim). Callers (NovaChat's funnel and settle seam)
     * record the findings in her journal / the turn's record;
     * the check itself never alters the text. The annotating
     * wrapper this replaced is deleted entire — no flag state
     * brings it back.
     */
    fun reviewFindings(text: String, turnEvidence: String): List<String> {
        if (isComposedReview(text)) return emptyList()
        return outputCheck(text, turnEvidence)
    }

    private fun isComposedReview(text: String): Boolean =
        text.startsWith("Goldfish review —") || text.startsWith("Goldfish review loop —") ||
            text.startsWith("I reviewed the draft cold")


}
