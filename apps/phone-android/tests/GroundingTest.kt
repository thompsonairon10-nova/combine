package com.nova.agent

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

fun main() {
    val g = NovaTurnGrounding
    check(g.classify("What’s on your screen right now?").look)
    check(!g.classify("Don't read your screen").look)
    check(!g.classify("What was on your screen yesterday?").look)
    check(!g.classify("Are you connected?").historical)
    check(g.classify("what build is installed").live)
    check(g.classify("how are you built?").architecture)
    check(g.classify("how do u remember things?").architecture)
    check(g.classify("what did we decide yesterday?").historical)
    check(!g.classify("hey").needsEvidence)
    check(!g.classify("hey").resume)
    check(g.classify("continue").resume)
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for (name in listOf("NovaChat","NovaContext","Other")) {
            zip.putNextEntry(ZipEntry("source/com/nova/agent/$name.kt"))
            zip.write("// fun windowHistory(\nprivate fun windowHistory(secret: String)\nfun assemblePrompt()".toByteArray())
            zip.closeEntry()
        }
    }
    val report = g.implementation { out.toByteArray().inputStream() }
    check(report == "NovaChat.kt:2 windowHistory, NovaContext.kt:3 assemblePrompt") { report }
    println("Turn routing and installed-source evidence passed")
}
