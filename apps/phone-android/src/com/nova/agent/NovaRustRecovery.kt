package com.nova.agent

import java.nio.ByteBuffer

internal object NovaRustRecovery {
    private val available by lazy {
        try { System.loadLibrary("nova_recovery"); true }
        catch (_: UnsatisfiedLinkError) { false }
        catch (_: SecurityException) { false }
    }

    private external fun diagnose(data: ByteBuffer): Int

    // Internal planning input only. Never interpolate untrusted shell output.
    fun nextCheck(kind: String): String = when (kind) {
        "error:permission" -> "Check granted access and use an authorized file reader for inspection. Do not elevate privileges. "
        "error:storage" -> "Inspect free space on the output volume and estimate required space before another write. Do not delete files. "
        "error:dependency" -> "Inspect the working directory, dependency manifest and available tool paths before choosing a supported build entry. "
        "error:compiler" -> "Use the first compiler location to read the source and check declarations before a targeted compile. "
        "error:test" -> "Read the failing assertion and fixture, then isolate the failing test before a wider run. "
        else -> ""
    }

    fun failure(text: String): String {
        val generic = "error:shell command failed"
        if (!available) return generic
        // Bound direct-memory use while preserving the final diagnostic.
        val sample = if (text.length <= 16384) text
            else text.take(8192) + "\n" + text.takeLast(8192)
        val bytes = sample.toByteArray(Charsets.UTF_8)
        val buffer = ByteBuffer.allocateDirect(bytes.size)
        buffer.put(bytes)
        return when (try { diagnose(buffer) } catch (_: UnsatisfiedLinkError) { 0 }) {
            1 -> "error:storage"
            2 -> "error:permission"
            3 -> "error:dependency"
            4 -> "error:compiler"
            5 -> "error:test"
            else -> generic
        }
    }
}
