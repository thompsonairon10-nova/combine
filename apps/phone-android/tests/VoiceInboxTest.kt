package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

fun main() {
    val rows = JSONArray()
    fun add(id: String, kind: String, text: String) {
        rows.put(JSONObject().put("id",id).put("kind",kind).put("text",text))
    }
    repeat(40) { add("old$it","nova","same answer") }
    val inbox = NovaVoiceInbox(rows)
    add("voice","user","hello")
    repeat(10) { rows.remove(0) }
    check(inbox.latestOwner(rows) == "voice")
    check(inbox.next(rows,"voice") == null)
    add("reply","nova","same answer")
    val reply = checkNotNull(inbox.next(rows,"voice"))
    check(reply.id == "reply")
    inbox.delivered(reply)
    check(inbox.next(rows) == null)
    add("other","user","new request")
    add("new","nova","same answer")
    check(inbox.next(rows,"voice") == null)
    check(inbox.next(rows,"other")?.id == "new")
    val wav = File.createTempFile("voice-test",".wav")
    try {
        wav.writeText("fixture")
        var attempts = 0
        val text = NovaClipRetry.transcribe(wav,{true}) {
            check(it == wav && it.readText()=="fixture")
            if (++attempts == 1) null else "words"
        }
        check(text=="words" && attempts==2)
        attempts=0
        check(NovaClipRetry.transcribe(wav,{true}) { attempts++; error("offline") } == null)
        check(attempts==2)
        var active=true
        attempts=0
        check(NovaClipRetry.transcribe(wav,{active}) { attempts++; active=false; "late" } == null)
        check(attempts==1)
    } finally { wav.delete() }
    println("Compaction, repeated replies, delivery, supersession, retry cap and cancellation passed")
}
