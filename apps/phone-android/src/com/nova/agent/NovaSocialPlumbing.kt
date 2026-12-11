package com.nova.agent

/**
 * The social drivers' shared plumbing — the ONE body of
 * record for the helpers that are byte-identical across
 * NovaFacebook, NovaInstagram and NovaMessenger (cleanup
 * Class 7, 2026-11-24). Each driver keeps its private
 * one-line delegate, so every call site stands unchanged.
 * The drivers' remaining shared-shape helpers (bands,
 * clickAny, gateFirst, typeIntoComposer, readyBridge,
 * openPost) differ per app in wording, labels or shape —
 * they are per-driver substance, not copies, and stay local.
 * The full shared-driver refactor the audit sketched is a
 * rewrite of live app-driving code; it wants its own charter
 * and on-device proof, and is NOT attempted in this lane
 * (cleanup BUILD-REPORT, Class 7e note).
 */
object NovaSocialPlumbing {

    fun displayText(f: NovaAutoRun.FieldLine): String =
        f.text.ifEmpty { f.label }.trim()

    fun readStructured(b: NovaBridge): String? {
        val raw = try {
            b.readScreenStructured()
        } catch (e: Exception) {
            null
        } ?: return null
        return if (raw.startsWith("BLOCKED")) null else raw
    }

    fun readFlat(b: NovaBridge): String {
        return try {
            b.readScreen() ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
