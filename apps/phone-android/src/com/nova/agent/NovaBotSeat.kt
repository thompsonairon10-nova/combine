package com.nova.agent

import java.io.File

/**
 * NovaBotSeat — legacy script-launch specification and fence
 * validator (build 127, vc219). It does NOT create an OS
 * sandbox and has no production launcher.
 *
 * Her Linux payload ALREADY carries usr/bin/node and
 * usr/bin/python3.14 at the standing pin (sha256
 * 2ebe7554…) — the seat rides those interpreters, so NO
 * payload change and NO embed change ride this file.
 *
 * The seat is a pure spec-builder + path/env validator. A
 * spec names ONE bot, ONE
 * interpreter, its script and its work dir INSIDE the
 * bot's own cabinet folder, a bounded wall, and an env of
 * exactly {BOT_ID, BOT_NAME} — NEVER any key material: a
 * spec that would carry a baked-key-shaped entry is
 * refused. These checks do not confine filesystem access;
 * production bots instead run through the read-only worker
 * loop and never execute these scripts.
 *
 * PURE: no Android Context. Pure Kotlin + java.io.File.
 */
object NovaBotSeat {

    data class SeatSpec(
        val botId: String,
        val interpreter: String,
        val scriptPath: String,
        val workDir: String,
        val wallMs: Long,
        val env: Map<String, String>
    )

    /** The wall's hard ceiling: ten minutes, never more. */
    const val MAX_WALL_MS = 600_000L

    private val SERVED_INTERPRETERS = setOf("node", "python3")

    /** Key-shaped names that must never ride a spec's env:
     *  the baked-key slots and their kin. */
    private val KEY_WORDS = listOf("openrouter", "elevenlabs", "api_key", "token", "secret")

    private fun carriesKeyMaterial(key: String, value: String): Boolean {
        val k = key.lowercase()
        val v = value.lowercase()
        return KEY_WORDS.any { it in k || it in v }
    }

    private fun envCarriesKeyMaterial(env: Map<String, String>): Boolean =
        env.any { (k, v) -> carriesKeyMaterial(k, v) }

    /** The interpreter for a design language, or null — the
     *  seat serves script bots only. */
    private fun interpreterFor(language: String): String? =
        when (language.trim().lowercase()) {
            "javascript", "js", "node" -> "node"
            "python" -> "python3"
            else -> null
        }

    /**
     * Build the seat spec for a filed bot, or null: the
     * bot's language is not one the seat serves, or the
     * spec would carry key material, or the spec fails its
     * own fence. The script and the work dir sit INSIDE the
     * bot's own cabinet folder (vault bots/<id>/, the
     * script at bots/<id>/script.txt — the registry's
     * filing writes it there). The env is exactly
     * {BOT_ID, BOT_NAME}.
     */
    fun specFor(storeDir: File, bot: NovaBotRegistry.BotRecord, wallMs: Long): SeatSpec? {
        val interpreter = interpreterFor(bot.definition.optString("language", "")) ?: return null
        val botFolder = File(File(NovaMemoryVault.rootDir(storeDir), "bots"), bot.id)
        val env = mapOf("BOT_ID" to bot.id, "BOT_NAME" to bot.name)
        // The key fence, asserted at build time: no env key
        // or value names a baked-key slot — a spec that
        // would carry one is refused whole.
        if (envCarriesKeyMaterial(env)) return null
        val spec = SeatSpec(
            botId = bot.id,
            interpreter = interpreter,
            scriptPath = File(botFolder, "script.txt").absolutePath,
            workDir = botFolder.absolutePath,
            wallMs = wallMs,
            env = env
        )
        if (validateSpec(spec).isNotEmpty()) return null
        return spec
    }

    /**
     * The fence, pure: a spec stands only when its script
     * path stays inside its own bot folder (canonical-path
     * fence — a `..` escape never stands), its wall is
     * within (0, 600_000], its env carries no key-shaped
     * entry, and its interpreter is one the seat serves.
     * Returns the refusal reasons; empty = the spec stands.
     */
    fun validateSpec(spec: SeatSpec): List<String> {
        val problems = mutableListOf<String>()
        if (spec.interpreter !in SERVED_INTERPRETERS) {
            problems.add("interpreter '${spec.interpreter}' is not served by the seat — refused")
        }
        if (spec.wallMs <= 0L || spec.wallMs > MAX_WALL_MS) {
            problems.add("wall ${spec.wallMs}ms is outside (0, $MAX_WALL_MS] — refused")
        }
        try {
            val work = File(spec.workDir).canonicalFile
            val script = File(spec.scriptPath).canonicalFile
            if (script.path != work.path &&
                !script.path.startsWith(work.path + File.separator)
            ) {
                problems.add("script path escapes the bot folder — refused")
            }
        } catch (e: Exception) {
            problems.add("script path cannot be fenced — refused")
        }
        if (envCarriesKeyMaterial(spec.env)) {
            problems.add("env carries key material — refused")
        }
        return problems
    }
}
