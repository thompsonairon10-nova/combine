package com.nova.agent

/**
 * NovaLimits — the transfer ceiling of record (owner order
 * 2026-11-16 05:28 EST, fence F-AF §3): uploads and downloads
 * run up to 2 GB per file/transfer. There is NO artificial cap
 * below this anywhere in the native face; the only honest
 * binding limit under it is the device's free storage, which
 * the download engine states plainly when it binds.
 *
 * The constant itself lives on the engine that enforces it
 * (NovaBigDownload.TRANSFER_CEILING_BYTES) so the pure-JVM
 * engine carries it without a Kotlin dependency; this object
 * is the Kotlin-facing name for the same value — one source,
 * never two numbers.
 */
object NovaLimits {

    /** 2 GB per file/transfer: 2_147_483_648 bytes. */
    val TRANSFER_CEILING_BYTES: Long = NovaBigDownload.TRANSFER_CEILING_BYTES

    /** True when a transfer of [bytes] exceeds the ceiling. */
    fun overCeiling(bytes: Long): Boolean = bytes > TRANSFER_CEILING_BYTES

}
