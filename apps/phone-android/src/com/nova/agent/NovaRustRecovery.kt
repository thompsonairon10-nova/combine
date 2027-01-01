package com.nova.agent

import java.nio.ByteBuffer

internal object NovaRustRecovery {
    private val available by lazy {
        try { System.loadLibrary("nova_recovery"); true }
        catch (_: UnsatisfiedLinkError) { false }
        catch (_: SecurityException) { false }
    }

    private external fun diagnose(data: ByteBuffer): Int

    fun failure(text: String): String {
        val generic = "error:shell command failed"
        if (!available) return generic
        val bytes = text.take(16384).toByteArray(Charsets.UTF_8)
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
