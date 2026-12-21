package com.nova.agent

import java.io.File
import org.json.JSONObject
import org.json.JSONArray

fun main(args: Array<String>) {
    NovaStore.init(File(args.single()))
    val chats = JSONArray()
    for (id in listOf("A","B")) chats.put(JSONObject().put("id",id).put("messages",JSONArray()))
    NovaStore.store().put("chats",chats).put("activeChatId","A")
    val ctx = NovaTurnRegistry.create("A",NovaChat.accountGeneration(),NovaStore.accountScope,TurnOrigin.OWNER,"test",false,null)
    repeat(42) { NovaWorkBoard.record(ctx,"private-input","returned") }
    NovaWorkBoard.result(ctx,"shell","Shell command failed private-output")
    NovaWorkBoard.result(ctx,"shell","Shell command is still running")
    val rows = NovaWorkBoard.history("A")
    check(rows.size == 40 && rows.take(2) == listOf("shell · pending","shell · failed"))
    check("private" !in NovaWorkBoard.hint(ctx))
    check(NovaWorkBoard.history("B").isEmpty())
    NovaWorkBoard.release(ctx)
    println("Work history bounds, privacy, chat isolation and pending job checks passed")
}
