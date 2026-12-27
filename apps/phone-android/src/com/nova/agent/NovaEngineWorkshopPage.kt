package com.nova.agent

import android.app.AlertDialog
import android.text.InputType
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The native workshop surface for the registered engines.
 *  Runs are handed to NovaChat's ordinary tool path, where the
 *  same permission, approval, watchdog and stop gates apply. */
object NovaEngineWorkshopPage {

    fun page(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(
            act, inner,
            "One workshop for Nova's engine modules. Each card shows its wired route and recent ledger jobs. External access is checked when an operation runs."
        )
        NovaScreens.secondaryButton(act, inner, "Refresh engine jobs") { refresh() }
        val ledger = NovaEngineWiring.ledger()
        val activityById = NovaOmegaCore.engines().associateBy { it.id }

        for (descriptor in NovaEngines.DESCRIPTORS) {
            val engine = descriptor.id
            val card = NovaScreens.v14Card(act, inner)
            NovaScreens.section(act, card, descriptor.title)
            NovaScreens.mutedText(act, card, descriptor.backing)
            val ops = NovaEngineWiring.operationsFor(engine)
            val routeLine = when {
                ops.isEmpty() -> "Internal service · called by Nova's work loop"
                engine in setOf(NovaEngines.EngineId.CREATIVE, NovaEngines.EngineId.REASONING, NovaEngines.EngineId.PLANNING, NovaEngines.EngineId.DEBUGGER, NovaEngines.EngineId.UI_HARNESS) -> "Connected · engine core · ${ops.joinToString()}"
                else -> "Connected · allowlisted tool route · ${ops.joinToString()}"
            }
            NovaScreens.bodyText(act, card, routeLine)

            val activity = activityById[engine.name.lowercase()]
            if (activity == null) {
                NovaScreens.mutedText(act, card, "No workshop activity recorded yet.")
            } else {
                val stamp = if (activity.lastBeatMs > 0L) {
                    SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(activity.lastBeatMs))
                } else "registered; no task heartbeat yet"
                NovaScreens.mutedText(act, card, "Last recorded activity: $stamp · ${activity.state}")
            }

            val recent = ledger.jobsFor(engine).sortedByDescending { it.admittedAtMs }.take(3)
            if (recent.isEmpty()) {
                NovaScreens.mutedText(act, card, "No engine jobs in the ledger yet.")
            } else {
                for (job in recent) {
                    val time = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(job.admittedAtMs))
                    NovaScreens.bodyText(
                        act, card,
                        "${job.jobId} · ${job.state.name.lowercase()} · $time" +
                            if (job.note.isNotBlank()) "\n${job.note}" else ""
                    )
                }
            }

            if (ops.isNotEmpty()) {
                NovaScreens.secondaryButton(act, card, "Run in workshop") { runDialog(act, engine, descriptor.title, ops) }
            }
        }
    }

    private fun runDialog(
        act: NovaMainActivity,
        engine: NovaEngines.EngineId,
        title: String,
        operations: List<String>
    ) {
        val form = LinearLayout(act)
        form.orientation = LinearLayout.VERTICAL
        val pad = NovaUi.dp(act, 18)
        form.setPadding(pad, NovaUi.dp(act, 8), pad, 0)

        val task = NovaUi.input(act, "Task, goal, problem, or brief", singleLine = false)
        task.minLines = 2
        form.addView(task, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(act, 78)))

        val operation = Spinner(act)
        operation.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, operations)
        val opLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        opLp.topMargin = NovaUi.dp(act, 12)
        form.addView(operation, opLp)

        val args = EditText(act)
        args.hint = "Operation inputs when needed, as a JSON object: {}"
        args.setText("{}")
        args.setTextSize(15f)
        args.setTextColor(NovaTheme.text())
        args.setHintTextColor(NovaTheme.muted())
        args.background = NovaUi.flatInput(act, NovaTheme.Radius.MEDIUM)
        args.setPadding(pad, pad, pad, pad)
        args.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        args.minLines = 2
        val argsLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(act, 76))
        argsLp.topMargin = NovaUi.dp(act, 10)
        form.addView(args, argsLp)

        NovaScreens.mutedText(act, form, "Some operations need fields such as a URL, project, target, or server in this JSON. The request runs through Nova's existing permission and approval checks.")
        if (engine == NovaEngines.EngineId.DEBUGGER) {
                NovaScreens.mutedText(act, form, "Debugger inputs: job_id reads that Linux terminal job's observed status and log; source_paths reads up to four relative files from Nova's carried source library; work_paths reads up to four relative files from a current-build, marker-verified source workshop; log_text supplies an unverified excerpt; session_id reviews a saved diagnosis or links a follow-up when you also provide a new task/evidence. Reads are bounded and likely secrets are redacted.")
        }
        val dialog = AlertDialog.Builder(act)
            .setTitle("$title task")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Run", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val goal = task.text.toString().trim()
                val selectedOperation = operation.selectedItem?.toString() ?: operations.first()
                val argumentText = args.text.toString().trim().ifEmpty { "{}" }
                val parsedArgs = try {
                    JSONObject(argumentText)
                } catch (e: Exception) {
                    args.error = "Enter a JSON object, such as {}"
                    return@setOnClickListener
                }
                val debugReview = engine == NovaEngines.EngineId.DEBUGGER &&
                    selectedOperation == "diagnose" && parsedArgs.optString("session_id").isNotBlank()
                val debugEvidence = engine == NovaEngines.EngineId.DEBUGGER &&
                    selectedOperation == "diagnose" &&
                    (parsedArgs.has("job_id") || parsedArgs.has("log_text") || parsedArgs.has("source_paths") || parsedArgs.has("work_paths"))
                if (goal.isEmpty() && !debugReview && !debugEvidence) {
                    task.error = "Enter a task, or pass session_id, job_id, source_paths, or work_paths in the debugger inputs"
                    return@setOnClickListener
                }
                val request = JSONObject()
                    .put("action", "run")
                    .put("engine", engine.name.lowercase())
                    .put("task", goal)
                    .put("operation", selectedOperation)
                    .put("arguments", argumentText)
                dialog.dismiss()
                act.show("chat")
                NovaChat.sendUser(
                    "Use Nova's engines tool with this exact request. Run the task and report the tool result; do not just describe the request.\n" + request.toString(2)
                )
            }
        }
        dialog.show()
    }
}
