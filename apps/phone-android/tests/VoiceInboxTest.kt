package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

fun main() {
    val lease = NovaDictationLease()
    val a = lease.begin("one")
    check(lease.accepts(a,"one") && !lease.accepts(a,"two"))
    val b = lease.begin("one")
    check(!lease.accepts(a,"one") && lease.accepts(b,"one"))
    lease.cancel()
    check(!lease.accepts(b,"one"))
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
    add("job","nova","unrelated background result")
    check(inbox.next(rows,"voice") == null)
    add("reply","nova","same answer")
    rows.getJSONObject(rows.length()-1).put("voiceOwnerId","voice")
    val reply = checkNotNull(inbox.next(rows,"voice"))
    check(reply.id == "reply")
    inbox.delivered(reply)
    check(inbox.next(rows,"voice") == null)
    add("other","user","new request")
    add("new","nova","same answer")
    check(inbox.next(rows,"voice") == null)
    check(inbox.next(rows,"other") == null)
    rows.getJSONObject(rows.length()-1).put("voiceOwnerId","other")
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
