package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaProjectWorkspace — compact persistent project memory on the phone.
 * Projects outlive conversations: task, workstate, acceptance checks,
 * evidence, learned solutions and checkpoints live under one folder per
 * project (the caller passes the brain folder root). The computer holds
 * the detailed project store and heavy execution; this is the phone-side
 * compact mirror. Pure file/JSON logic — no Android deps — so host
 * fixtures can pin it. Mirrors the canonical Powers project tools.
 */
object NovaProjectWorkspace {

    enum class State { IN_PROGRESS, IMPLEMENTED, VERIFYING, PARTIALLY_VERIFIED, BLOCKED, COMPLETE }

    private fun slug(name: String): String =
        name.trim().lowercase().replace(Regex("[^a-z0-9_.-]+"), "-").trim('-', '.')

    private fun projectDir(root: File, name: String): File = File(root, slug(name))

    private fun readJson(f: File): JSONObject? = try {
        if (f.isFile) JSONObject(f.readText()) else null
    } catch (t: Throwable) {
        null
    }

    private fun writeJson(f: File, o: JSONObject) {
        f.parentFile?.mkdirs()
        f.writeText(o.toString(2) + "\n")
    }

    fun init(root: File, name: String, goal: String = "", steps: List<String> = emptyList(), acceptance: List<String> = emptyList()): JSONObject {
        val dir = projectDir(root, name)
        for (sub in listOf("checkpoints", "evidence", "learned-solutions", "recovery", "delivery", "handoffs", "regression-tests")) {
            File(dir, sub).mkdirs()
        }
        val stateFile = File(dir, "WORKSTATE.json")
        if (!stateFile.isFile) {
            val now = System.currentTimeMillis()
            File(dir, "TASK.md").writeText("# ${slug(name)}\n\n$goal\n\nCreated: $now\n")
            val arr = JSONArray()
            steps.forEachIndexed { i, t -> arr.put(JSONObject().put("id", i + 1).put("text", t).put("done", false)) }
            writeJson(stateFile, JSONObject()
                .put("name", slug(name))
                .put("goal", goal)
                .put("state", State.IN_PROGRESS.name)
                .put("steps", arr)
                .put("createdAt", now)
                .put("updatedAt", now))
            writeJson(File(dir, "PROJECT_MAP.json"), JSONObject().put("root", "").put("files", JSONArray()))
            val checks = JSONArray()
            acceptance.forEach { checks.put(JSONObject().put("text", it).put("passed", false)) }
            writeJson(File(dir, "ACCEPTANCE.json"), JSONObject().put("checks", checks))
        }
        return readJson(stateFile) ?: JSONObject()
    }

    fun state(root: File, name: String): JSONObject? = readJson(File(projectDir(root, name), "WORKSTATE.json"))

    fun checkpoint(root: File, name: String, note: String = "", newState: State? = null): File? {
        val dir = projectDir(root, name)
        val work = readJson(File(dir, "WORKSTATE.json")) ?: return null
        val stamp = System.currentTimeMillis()
        val snap = JSONObject()
            .put("at", stamp)
            .put("note", note)
            .put("state", newState?.name ?: work.optString("state", State.IN_PROGRESS.name))
            .put("workstate", work)
        val f = File(dir, "checkpoints/cp-$stamp.json")
        writeJson(f, snap)
        work.put("updatedAt", stamp)
        if (newState != null) work.put("state", newState.name)
        writeJson(File(dir, "WORKSTATE.json"), work)
        return f
    }

    fun learn(root: File, name: String, problem: String, rootCause: String, fix: String,
              failed: List<String> = emptyList(), evidence: List<String> = emptyList(),
              versions: Map<String, String> = emptyMap()): File? {
        val dir = projectDir(root, name)
        if (!File(dir, "WORKSTATE.json").isFile) return null
        val pslug = problem.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48)
        val stamp = System.currentTimeMillis()
        val vo = JSONObject()
        versions.forEach { (k, v) -> vo.put(k, v) }
        val body = buildString {
            append("# ").append(problem).append("\n\n")
            append("## Root cause\n").append(rootCause).append("\n\n")
            append("## Successful repair\n").append(fix).append("\n\n")
            append("## Unsuccessful approaches\n")
            if (failed.isEmpty()) append("- (none recorded)\n") else failed.forEach { append("- ").append(it).append("\n") }
            append("\n## Verification evidence\n")
            if (evidence.isEmpty()) append("- (none recorded)\n") else evidence.forEach { append("- ").append(it).append("\n") }
            append("\n## Versions\n").append(vo.toString()).append("\n")
        }
        val f = File(dir, "learned-solutions/$stamp-$pslug.md")
        f.parentFile?.mkdirs()
        f.writeText(body)
        try {
            File(dir, "learned-solutions/INDEX.jsonl").appendText(
                JSONObject().put("file", "learned-solutions/${f.name}").put("problem", problem).put("at", stamp).toString() + "\n")
        } catch (t: Throwable) {
        }
        return f
    }

    fun resume(root: File, name: String): JSONObject {
        val dir = projectDir(root, name)
        val out = JSONObject()
        out.put("workstate", readJson(File(dir, "WORKSTATE.json")) ?: JSONObject())
        out.put("acceptance", readJson(File(dir, "ACCEPTANCE.json")) ?: JSONObject().put("checks", JSONArray()))
        val learned = JSONArray()
        try {
            File(dir, "learned-solutions/INDEX.jsonl").readLines().filter { it.isNotBlank() }.forEach { line ->
                try { learned.put(JSONObject(line)) } catch (t: Throwable) { }
            }
        } catch (t: Throwable) {
        }
        out.put("learnedSolutions", learned)
        val cps = try { File(dir, "checkpoints").listFiles()?.map { it.name }?.sorted() ?: emptyList() } catch (t: Throwable) { emptyList() }
        out.put("checkpoints", JSONArray(cps))
        val ev = try { File(dir, "evidence").listFiles()?.map { it.name }?.sorted() ?: emptyList() } catch (t: Throwable) { emptyList() }
        out.put("evidence", JSONArray(ev))
        return out
    }
}
