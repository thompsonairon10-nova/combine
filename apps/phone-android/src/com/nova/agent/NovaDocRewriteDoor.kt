package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

// ============================================================

object NovaDocRewriteDoor {

    const val REWRITE_DOC_DESC: String =
        "Rewrite one of Nova's own documents — the ONLY road that changes what her documents say. " +
            "action=read gives a target's effective text and where it came from (baseline / his edit / her amendment). " +
            "action=rewrite replaces a registered target's body: \"target\" names it (standing:<one of her eight standing documents>, " +
            "bundled:<section>/<name>.md from her Docs set, governing:<block id>, vault:<folder>/<note id>), \"body\" is the full new text, " +
            "\"cause\" says why, and \"trigger\" is owner-word when the owner directed it in chat or self-repair when she is fixing a " +
            "document defect she can prove from the document itself (the cause carries the proof). " +
            "Unregistered targets, code, gates and the source library refuse — documents only. Every rewrite is journaled."

    private fun strOa(d: String): JSONObject = NovaToolSchema.strOa(d)
    private fun strG(): JSONObject = NovaToolSchema.strG()

    private fun actionOa(): JSONObject {
        val e = JSONArray()
        for (v in listOf("read", "rewrite")) e.put(v)
        return JSONObject().put("type", "string").put("description", "What to do.").put("enum", e)
    }

    private fun actionG(): JSONObject {
        val e = JSONArray()
        for (v in listOf("read", "rewrite")) e.put(v)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    private fun triggerOa(): JSONObject {
        val e = JSONArray()
        for (v in listOf("owner-word", "self-repair")) e.put(v)
        return JSONObject().put("type", "string")
            .put("description", "For rewrite: owner-word when the owner directed the rewrite in chat; self-repair when she fixes a provable document defect (the cause carries the proof).")
            .put("enum", e)
    }

    private fun triggerG(): JSONObject {
        val e = JSONArray()
        for (v in listOf("owner-word", "self-repair")) e.put(v)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    fun oaRewriteDocTool(): JSONObject = oaTool(
        "rewrite_doc", REWRITE_DOC_DESC,
        JSONObject()
            .put("action", actionOa())
            .put("target", strOa("The document to read or rewrite — standing:<name>, bundled:<section>/<file>.md, governing:<block id>, or vault:<folder>/<note id>."))
            .put("body", strOa("For rewrite: the document's full new text."))
            .put("cause", strOa("For rewrite: why — his words, or the proof of the defect for a self-repair."))
            .put("trigger", triggerOa()),
        listOf("action", "target")
    )

    fun gRewriteDocTool(): JSONObject = gTool(
        "rewrite_doc", REWRITE_DOC_DESC,
        JSONObject()
            .put("action", actionG())
            .put("target", strG())
            .put("body", strG())
            .put("cause", strG())
            .put("trigger", triggerG()),
        listOf("action", "target")
    )

    /** The executor. Blocking — runs on the turn thread, like
     *  the other doors. */
    fun execute(args: JSONObject): String {
        val action = args.optString("action", "").trim().lowercase()
        if (action !in setOf("read", "rewrite")) {
            return "DocRewrite: unknown action \"$action\" — the door's actions are read and rewrite. Nothing was done."
        }
        val target = args.optString("target", "").trim()
        if (target.isEmpty()) return "DocRewrite: the door needs a target document. Nothing was done."
        val storeDir = try {
            NovaStore.currentFile()?.parentFile
        } catch (e: Exception) {
            null
        } ?: return "DocRewrite: her document store is not reachable on this phone. Nothing was done."
        val root = try {
            NovaStore.store()
        } catch (e: Exception) {
            return "DocRewrite: her document store could not be read. Nothing was done."
        }
        return when (action) {
            "read" -> {
                val eff = NovaDocRewrite.effectiveText(storeDir, root, target) { "" }
                val head = "Document $target — provenance: ${eff.provenance}" +
                    (if (eff.journalId.isNotEmpty()) " (journal ${eff.journalId})" else "") + "."
                if (eff.text.isEmpty()) {
                    "$head No rewrite stands; the shipped baseline governs."
                } else {
                    "$head The effective text:\n${eff.text}"
                }
            }
            else -> {
                val body = args.optString("body", "")
                if (body.isEmpty()) return "DocRewrite: a rewrite needs the document's full new text. Nothing was filed."
                val cause = args.optString("cause", "").trim()
                val trigger = when (args.optString("trigger", "owner-word").trim().lowercase()) {
                    "self-repair" -> NovaDocRewrite.Trigger.SELF_REPAIR
                    else -> NovaDocRewrite.Trigger.OWNER_WORD
                }
                val verdict = try {
                    NovaGate.awaitApproval("automation", "Rewrite her document $target")
                } catch (t: Throwable) {
                    return "DocRewrite: the approvals gate could not be read on this phone, so nothing was filed."
                }
                if (verdict != NovaGate.Verdict.ALLOW) {
                    return "DocRewrite: not done — ${NovaGate.refusalText(verdict, "Phone automation")}. Nothing was filed."
                }
                val r = NovaDocRewrite.rewrite(
                    storeDir, root, target, body, trigger, cause, "",
                    System.currentTimeMillis()
                )
                if (!r.ok) return "DocRewrite: ${r.reason}"
                try {
                    NovaStore.saveNow()
                } catch (e: Exception) {
                    // The vault-side layers already persisted;
                    // the standing layer's store save is the
                    // caller's persistence (NovaDocRewrite's
                    // contract) — a failure here is named, not
                    // hidden.
                    return "DocRewrite: the rewrite landed (${r.journalId}) but the store save failed: ${e.message}"
                }
                "Rewritten: $target — journaled as ${r.journalId}. The new text governs from her next turn."
            }
        }
    }
}
