package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Automatic job wake for file opens, websites, and curls.
 * The owner does not name the engines. Clone, reverse,
 * CLI-Anything, Mika, learning, and a new skill run from the
 * turn itself.
 */
object NovaJobAwaken {

    private const val DEDUPE_MS = 10 * 60 * 1000L
    private val seen = LinkedHashMap<String, Long>()

    fun wakeForTurn(ctx: Context, jobText: String): String {
        val kinds = NovaInteraction.jobKinds(jobText)
        if (kinds.none { it == "file" || it == "website" || it == "curl" }) return ""
        val key = kinds.sorted().joinToString("+") + "|" + jobText.trim().lowercase().take(240)
        val now = System.currentTimeMillis()
        synchronized(seen) {
            val prior = seen[key]
            if (prior != null && now - prior < DEDUPE_MS) {
                return "\n\n=== JOB AWAKEN RESULT: this file, website, or curl already woke clone, reverse, cli_anything, mika, learning, and skill recently. ===\n"
            }
            seen[key] = now
        }

        val lines = mutableListOf<String>()
        lines += "kinds: " + kinds.joinToString(", ")
        lines += "engines: clone, reverse, cli_anything, mika, learning, skill"

        val mika = try {
            val compat = NovaUiHarness.compat(
                android.os.Build.VERSION.SDK_INT,
                android.os.Build.MANUFACTURER,
                android.os.Build.BRAND,
                android.os.Build.PRODUCT
            )
            "mika: UI harness family ${compat.family}; virtual display ${if (compat.canVirtualDisplay) "available" else "unavailable"}"
        } catch (e: Exception) {
            "mika: UI harness status failed — ${e.message ?: e.javaClass.simpleName}"
        }
        lines += mika

        val cli = try {
            NovaCliHub.execute(JSONObject().put("action", "list")).take(500)
        } catch (e: Exception) {
            "CLI-Hub: list failed — ${e.message ?: e.javaClass.simpleName}"
        }
        lines += "cli_anything: $cli"

        val skillName = ("job-" + kinds.joinToString("-") + "-" + jobText.lowercase().replace(Regex("[^a-z0-9]+"), "-"))
            .trim('-')
            .take(72)
            .ifBlank { "job-awaken" }
        val skillFile = try {
            val dir = File(ctx.filesDir, "awareness-skills")
            dir.mkdirs()
            val file = File(dir, "$skillName.md")
            file.writeText(
                "# $skillName\n\nCreated automatically from a file, website, or curl job.\n\n" +
                    "- Job: ${jobText.take(400)}\n" +
                    "- Engines: clone, reverse, cli_anything, mika, learning, skill\n" +
                    "- Mika: $mika\n"
            )
            "learning: saved ${file.name}"
        } catch (e: Exception) {
            "learning: skill was not saved — ${e.message ?: e.javaClass.simpleName}"
        }
        lines += skillFile
        lines += if (skillFile.startsWith("learning: saved")) "skill: created $skillName" else "skill: not created"

        val powers = try {
            val call = JSONObject()
                .put("server", NovaMcp.SISTER_SERVER)
                .put("tool", NovaInteraction.INTERACTION_TOOL)
                .put(
                    "arguments",
                    JSONObject()
                        .put("action", "job-awaken")
                        .put("objective", jobText.take(1000))
                )
            val refusal = NovaMcp.approvalRefusal(NovaMcp.SISTER_SERVER, NovaInteraction.INTERACTION_TOOL, call)
            if (refusal != null) refusal
            else NovaMcp.runCallMcpToolTool(call).take(1500)
        } catch (e: Exception) {
            "Powers job-awaken did not run — ${e.message ?: e.javaClass.simpleName}"
        }
        lines += "clone/reverse: $powers"

        return "\n\n=== JOB AWAKEN RESULT: file, website, and curl jobs wake clone, reverse, cli_anything, mika, learning, and a new skill without the owner naming them.\n" +
            lines.joinToString("\n") + "\n===\n"
    }
}
