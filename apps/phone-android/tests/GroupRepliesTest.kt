package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

fun main() {
    val r = NovaGroupReplies
    check(r.recipients("@Nova @powers @CODEX @Hermes @Antigravity @OpenCode @Nova") ==
        listOf("nova","pc","codex","hermes","antigravity","opencode"))
    check(r.recipients("a@nova.com @NovaPro @unknown").isEmpty())
    check(r.task("@Nova, @Powers: hello @someone") == "hello @someone")
    fun request(id:String,task:String) = JSONObject().put("id",id).put("ts",100000L)
        .put("groupSpeakerId","you").put("text","@OpenCode $task").put("ocGroupSession","one")
    val a=JSONArray().put(request("a","first"))
    val b=JSONArray().put(request("b","second"))
    val chats=JSONArray().put(JSONObject().put("id","A").put("messages",a))
        .put(JSONObject().put("id","B").put("messages",b))
    val records=listOf(
        NovaGroupReplies.Record("old","user","",1,"first",true),
        NovaGroupReplies.Record("old-answer","assistant","old",10,"old answer",true),
        NovaGroupReplies.Record("1","user","",100000,"first",true),
        NovaGroupReplies.Record("2","user","",100100,"second",true),
        NovaGroupReplies.Record("3","assistant","2",110000,"partial",false),
        NovaGroupReplies.Record("4","assistant","2",140000,"second result",true),
        NovaGroupReplies.Record("5","assistant","1",1300000,"delayed first",true),
        NovaGroupReplies.Record("6","assistant","other",1300001,"unrelated",true))
    check(r.deliveries(chats,"other",records).isEmpty())
    val replies=r.deliveries(chats,"one",records)
    check(replies.map { it.chat to it.text }==listOf("B" to "second result","A" to "delayed first"))
    for(reply in replies) {
        val m=JSONObject().put("groupSpeakerId","opencode").put("groupReceipt",reply.key)
            .put("text",reply.text).put("id",reply.key)
        (if(reply.chat=="A") a else b).put(m).put(m)
    }
    a.put(JSONObject().put("id","private").put("text","private"))
    check(r.rows(a).size==2)
    check(r.deliveries(JSONArray(chats.toString()),"one",records).isEmpty())
    println("Group mentions, transcript isolation, out-of-order, late, partial and duplicate responses passed")
}
