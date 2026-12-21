package com.nova.agent

import android.app.Dialog
import android.widget.*
import android.os.BatteryManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Only fixed labels cross the persistence and prompt boundary. */
object NovaWorkBoard {
    private val paused = ConcurrentHashMap.newKeySet<String>()
    private val live = ConcurrentHashMap<String, String>()
    private val screens = ConcurrentHashMap<String, String>()
    private val tools = setOf("phone_hands","self_view","self_drive","phone_settings","shell",
        "call_mcp_tool","browser_job","web_search","web_fetch","build_project","build_app",
        "verify_signed_app","manage_subagents","self_maintain","run_workflow","phone_batch")
    private val states = setOf("failed","pending","exit 0","returned","screen changed","screen unchanged","switch method","blocked","stopped")
    private const val KEY = "workHistoryV1"

    fun release(ctx: NovaTurnContext) {
        paused.remove(ctx.turnId)
        live.remove(ctx.turnId)
        screens.remove(ctx.turnId + "/phone_hands")
        screens.remove(ctx.turnId + "/self_view")
    }

    fun gate(ctx: NovaTurnContext) {
        while (ctx.turnId in paused && !ctx.isStopRequested()) {
            try { Thread.sleep(150) } catch (_: InterruptedException) {
                ctx.stopRequested = true
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    fun begin(ctx: NovaTurnContext, name: String) {
        live[ctx.turnId] = tools.firstOrNull { it == name } ?: "tool"
    }

    fun result(ctx: NovaTurnContext, name: String, output: String) {
        val state = when {
            ctx.isStopRequested() -> "stopped"
            output.isBlank() || NovaLoopRecovery.failureKindOf(output).isNotEmpty() -> "failed"
            name == "shell" && output.trimStart().startsWith("Shell command is still running") -> "pending"
            name == "shell" && output.trimStart().startsWith("Shell command finished") -> "exit 0"
            name == "self_view" || name == "phone_hands" -> {
                val sig = NovaLoopRecovery.screenSigOf(output)
                when (screens.put(ctx.turnId + "/" + name, sig)) {
                    null -> "returned"
                    sig -> "screen unchanged"
                    else -> "screen changed"
                }
            }
            else -> "returned"
        }
        record(ctx, name, state)
    }

    fun record(ctx: NovaTurnContext, name: String, state: String) {
        if (ctx.stale() || state !in states) return
        val label = if (name in tools) name else "tool"
        live[ctx.turnId] = "$label · $state"
        NovaStore.mutate {
            if (ctx.accountScope != NovaStore.accountScope || ctx.accountGeneration != NovaChat.accountGeneration()) return@mutate
            val chat = NovaChat.chatById(ctx.chatId) ?: return@mutate
            val a = chat.optJSONArray(KEY) ?: JSONArray().also { chat.put(KEY,it) }
            while (a.length() >= 40) a.remove(0)
            a.put(JSONObject().put("tool",label).put("state",state).put("time",System.currentTimeMillis()))
        }
        NovaStore.saveSoon()
    }

    fun history(id: String): List<String> = NovaStore.mutate {
        val a = NovaChat.chatById(id)?.optJSONArray(KEY) ?: JSONArray()
        (a.length()-1 downTo maxOf(0,a.length()-40)).mapNotNull {
            val row = a.optJSONObject(it) ?: return@mapNotNull null
            val name = row.optString("tool")
            val state = row.optString("state")
            if ((name in tools || name == "tool") && state in states) "$name · $state" else null
        }
    }

    fun hint(ctx: NovaTurnContext): String {
        if (ctx.stale()) return ""
        val recent = history(ctx.chatId).take(5)
        if (recent.isEmpty()) return ""
        return "\nRecent tool observations in this chat, newest first: " + recent.joinToString(", ") +
            ". Recheck current state before resuming. A returned call or exit 0 does not prove the goal. " +
            "For phone work use available phone tools, for local commands use shell, for PC work check Powers availability. " +
            "Respect permissions and target boundaries. Check pending operations before retrying. Verify the requested outcome.\n"
    }

    fun open(a: NovaMainActivity, draft: (String) -> Unit, mic: () -> Unit) {
        val id = NovaChat.activeChat().optString("id")
        val generation = NovaChat.accountGeneration()
        val dialog = Dialog(a, android.R.style.Theme_DeviceDefault_NoActionBar)
        val body = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val inset = NovaUi.dp(a,20)
            setPadding(inset,inset,inset,inset)
        }
        fun label(value: String, size: Float = 16f) = TextView(dialog.context).apply {
            text = value
            textSize = size
            setPadding(0,16,0,16)
            body.addView(this)
        }
        fun current() = generation == NovaChat.accountGeneration() && NovaStore.store().optString("activeChatId") == id
        fun action(title: String, run: () -> Unit) {
            body.addView(Button(dialog.context).apply {
                text = title
                isAllCaps = false
                setOnClickListener { if (current()) run() else dialog.dismiss() }
            })
        }
        label("Live work",26f)
        val status = label("")
        val held = mutableSetOf<String>()
        fun resume() { held.forEach { paused.remove(it) }; held.clear() }
        action("Pause before next tool") {
            NovaTurnRegistry.runningTurnsFor(id).forEach {
                if (paused.add(it.turnId)) held.add(it.turnId)
            }
        }
        action("Resume") { resume() }
        action("Stop this chat") { NovaChat.requestStop(); resume() }
        label("Closing resumes paused turns. Running commands may continue.",14f)
        action("Interrupt speech and use microphone") {
            dialog.dismiss()
            NovaVoice.stopSpeaking()
            mic()
        }
        label("Recent tools · newest first",20f)
        val search = EditText(dialog.context).apply { hint = "Filter this chat offline"; setSingleLine() }
        body.addView(search)
        val log = label("")
        log.setTextIsSelectable(true)
        label("Prepare a draft",20f)
        for ((title,prompt) in listOf(
            "Review unfinished work" to "Check the last task in this chat against current state. Identify pending actions and verify results before continuing.",
            "Debug and test" to "Reproduce the issue, inspect the failing source, snapshot affected files, repair and run regression tests. Restore only your edits if verification fails. Issue: ",
            "Build a project" to "Inspect the project, plan the implementation, build it, run its tests and verify the result. Project: ",
            "Group review" to "@Nova @Codex @OpenCode Review independently and report evidence for: "
        )) action(title) { dialog.dismiss(); draft(prompt) }
        action("Back to chat") { dialog.dismiss() }
        dialog.setContentView(ScrollView(dialog.context).apply { addView(body) })
        val refresh = object : Runnable {
            override fun run() {
                if (!dialog.isShowing || !current() || a.isFinishing || a.isDestroyed) {
                    dialog.dismiss()
                    return
                }
                if (body.isShown && body.hasWindowFocus()) {
                    val turns = NovaTurnRegistry.runningTurnsFor(id)
                    val jobs = NovaStore.mutate { NovaJobs.listJobs().filter { it.optString("conversation_id") == id }
                        .groupingBy { it.optString("state") }.eachCount() }
                    val team = NovaRoomJobs.liveJobs(System.currentTimeMillis()).count { it.chatId == id }
                    val runtime = Runtime.getRuntime()
                    val mb = (runtime.totalMemory()-runtime.freeMemory())/1048576
                    val battery = a.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    status.text = listOf(
                        if (NovaLink.isConnected()) "NovaLink connected" else "NovaLink offline",
                        "Heap $mb MB" + if (battery != null && battery in 0..100) " · Battery $battery%" else "",
                        "Group jobs $team · Active turns " + turns.size,
                        jobs.entries.joinToString(" · ") { it.key + " " + it.value },
                        turns.joinToString("\n") { (if (it.turnId in paused) "Pause requested · " else "") + (live[it.turnId] ?: "Working") }
                    ).filter { it.isNotBlank() }.joinToString("\n")
                    val query = search.text.toString().trim()
                    val lines = history(id).filter { it.contains(query,true) }.joinToString("\n").ifEmpty { "No matching activity" }
                    if (log.text.toString() != lines) log.text = lines
                }
                body.postDelayed(this,1500)
            }
        }
        dialog.setOnDismissListener { body.removeCallbacks(refresh); resume() }
        dialog.show()
        body.post(refresh)
    }
}
