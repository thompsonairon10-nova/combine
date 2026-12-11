package com.nova.agent

/**
 * NovaEngineCodegen — a pure workflow specification retained
 * for host-side fixtures. This object has no production caller.
 * Shipped CODEGEN and DEPLOYMENT tasks run through
 * NovaEngineWiring into the source-work and app-build doors;
 * this helper must not be presented as their runtime engine.
 *
 * CODEGEN. She already had a real workshop (NovaSourceWork),
 * a real compile-check road (build 119 §E) and a real app
 * road (NovaAppBuild) — what lived in the loop was the
 * DISCIPLINE: write, check, read the errors, fix, check
 * again, and never call it done on a hope. That discipline
 * is this engine: bounded rounds over injected workshop
 * ports, the compiler's own error text as the evidence, and
 * success reported ONLY off a passing compile check.
 *
 * DEPLOYMENT. Three real modules stood scattered —
 * packaging (NovaAppBuild / NovaApkRoad), verified publish
 * (NovaDeliver), the workshop crossing (NovaSelfEvolve).
 * This engine is their one lifecycle door: package → verify
 * (bytes + SHA-256 read-back) → publish → receipt, with a
 * receipt minted ONLY after verification passes — the
 * NovaDeliver discipline, carried whole. No new powers: the
 * standing gates on installing Nova herself are untouched
 * and outside this file's world.
 *
 * PURE: no Android Context. Ports are injected by fixtures
 * over temp-dir files; this file does not perform production
 * source edits, APK packaging, or publishing.
 */
object NovaEngineCodegen {

    // ================= CODE GENERATOR =================

    /** The fixture workshop port: write a file and compile-check
     *  a file against a temp-dir test workspace. */
    interface WorkshopPort {
        fun writeFile(path: String, content: String): Boolean
        fun compileCheck(path: String): CompileResult
    }

    data class CompileResult(val ok: Boolean, val errors: List<String>)

    /** The fixer's hand: given the compiler's errors for a
     *  file, return revised content — or null to give up. */
    fun interface FixerPort {
        fun fix(path: String, content: String, errors: List<String>): String?
    }

    data class GenOutcome(
        val ok: Boolean,
        val rounds: Int,
        val filesWritten: List<String>,
        val finalErrors: Map<String, List<String>>,
        val why: String = ""
    )

    const val MAX_FIX_ROUNDS = 2

    /**
     * Generate: write every file, compile-check every file,
     * and iterate the failures through the fixer for at most
     * [MAX_FIX_ROUNDS] rounds. The outcome is honest by
     * construction: ok=true exists only when every file's
     * LAST compile check passed; otherwise the final compiler
     * errors ride the outcome verbatim.
     */
    fun generate(
        files: Map<String, String>,
        workshop: WorkshopPort,
        fixer: FixerPort
    ): GenOutcome {
        if (files.isEmpty()) {
            return GenOutcome(false, 0, emptyList(), emptyMap(),
                "nothing to generate — an empty file set is refused")
        }
        val written = mutableListOf<String>()
        val current = LinkedHashMap(files)
        for ((path, content) in current) {
            if (!workshop.writeFile(path, content)) {
                return GenOutcome(false, 0, written, emptyMap(),
                    "workshop refused the write of $path")
            }
            written.add(path)
        }
        var rounds = 0
        var errors = checkAll(current.keys, workshop)
        while (errors.isNotEmpty() && rounds < MAX_FIX_ROUNDS) {
            rounds += 1
            var anyFixed = false
            for ((path, errs) in errors) {
                val revised = fixer.fix(path, current[path] ?: "", errs)
                if (revised != null && revised != current[path]) {
                    if (workshop.writeFile(path, revised)) {
                        current[path] = revised
                        anyFixed = true
                    }
                }
            }
            if (!anyFixed) break
            errors = checkAll(current.keys, workshop)
        }
        return if (errors.isEmpty()) {
            GenOutcome(true, rounds, written, emptyMap())
        } else {
            GenOutcome(false, rounds, written, errors,
                "compile check still failing after $rounds fix round(s)")
        }
    }

    private fun checkAll(
        paths: Set<String>,
        workshop: WorkshopPort
    ): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        for (path in paths) {
            val r = workshop.compileCheck(path)
            if (!r.ok) out[path] = r.errors
        }
        return out
    }

    /** Parse a compiler's output into per-line error strings:
     *  lines carrying "error:" (the kotlinc/javac shape),
     *  trimmed, capped — the evidence the fixer reads. */
    fun parseCompilerErrors(output: String, cap: Int = 20): List<String> {
        return output.lineSequence()
            .map { it.trim() }
            .filter { it.contains("error:", ignoreCase = true) || it.startsWith("e: ") }
            .take(cap)
            .toList()
    }

    // ================= DEPLOYMENT =================

    /** The fixture packaging port: a test project in, artifact
     *  path out (null = packaging failed). */
    fun interface PackagePort {
        fun packageProject(projectId: String): String?
    }

    /** Fixture verification reads the test artifact's bytes. */
    interface VerifyPort {
        fun sizeBytes(path: String): Long
        fun sha256(path: String): String?
    }

    /** Fixture publisher returns a synthetic receipt id for
     *  the verified test artifact. */
    fun interface PublishPort {
        fun publish(path: String): String?
    }

    /** A deployment receipt: minted ONLY after the artifact
     *  verified — never off a tool's say-so. */
    data class DeployReceipt(
        val projectId: String,
        val artifact: String,
        val sizeBytes: Long,
        val sha256: String,
        val receiptId: String
    )

    sealed class DeployOutcome {
        data class Deployed(val receipt: DeployReceipt) : DeployOutcome()
        data class Failed(val stage: String, val why: String) : DeployOutcome()
    }

    /**
     * Deploy: package → verify → publish → receipt. Each
     * stage's failure is named by stage; a package that
     * verifies to zero bytes or no hash never publishes.
     */
    fun deploy(
        projectId: String,
        packager: PackagePort,
        verifier: VerifyPort,
        publisher: PublishPort
    ): DeployOutcome {
        val artifact = packager.packageProject(projectId)
            ?: return DeployOutcome.Failed("package", "packaging produced no artifact for $projectId")
        val size = verifier.sizeBytes(artifact)
        if (size <= 0L) {
            return DeployOutcome.Failed("verify", "artifact $artifact verified to $size bytes — refused")
        }
        val sha = verifier.sha256(artifact)
        if (sha.isNullOrBlank()) {
            return DeployOutcome.Failed("verify", "artifact $artifact produced no SHA-256 — refused")
        }
        val receiptId = publisher.publish(artifact)
            ?: return DeployOutcome.Failed("publish", "publisher refused $artifact")
        return DeployOutcome.Deployed(DeployReceipt(projectId, artifact, size, sha, receiptId))
    }
}
