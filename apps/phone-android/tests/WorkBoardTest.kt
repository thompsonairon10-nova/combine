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
    check(NovaWorkBoard.localAnswer("What failed?",rows) == "shell · failed")
    check(NovaWorkBoard.localAnswer("last step",rows) == "shell · pending")
    check(NovaWorkBoard.localAnswer("delete files",rows) == null)
    check(NovaWorkBoard.localAnswer("show recovery",emptyList()) == "No recovery events recorded")
    val tracker = NovaLoopRecovery.Tracker()
    val argsJson = JSONObject().put("command","cat sample.txt").toString()
    fun failed() = tracker.note("shell",argsJson,"same","same","Shell command failed with exit code 1")
    check(failed() !is NovaLoopRecovery.Tracker.Decision.Pivot)
    check(failed() is NovaLoopRecovery.Tracker.Decision.Pivot)
    check(NovaWorkBoard.refreshDelay(0,100) < NovaWorkBoard.refreshDelay(3,100))
    check(NovaWorkBoard.refreshDelay(0,9000) == 3000L)
    check(NovaWorkBoard.refreshDelay(20,90000) == 3500L)
    check(NovaWorkBoard.isShortcut("scroll down"))
    check(!NovaWorkBoard.isShortcut("scroll down and delete"))
    check(!NovaWorkBoard.isShortcut("press enter"))
    check(!NovaWorkBoard.desktopAllowed(ctx))
    check(NovaWorkBoard.desktopDraft("Desktop Open MyProject") == "/desktop Open MyProject")
    check(NovaWorkBoard.desktopDraft("status") == null)
    check(!NovaWorkBoard.desktopRequest("/desktop   "))
    val mac = NovaTurnRegistry.create("A",NovaChat.accountGeneration(),NovaStore.accountScope,TurnOrigin.OWNER,"/desktop open Notes",false,null)
    check(NovaWorkBoard.desktopAllowed(mac))
    check("nova_powers_computer" in NovaWorkBoard.hint(mac))
    mac.stopRequested = true
    check(!NovaWorkBoard.desktopAllowed(mac))
    NovaWorkBoard.release(ctx)
    println("Work history bounds, privacy, chat isolation and pending job checks passed")
}
