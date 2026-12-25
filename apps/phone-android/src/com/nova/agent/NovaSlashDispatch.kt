package com.nova.agent

/**
 * NovaSlashDispatch — what a resolved slash command DOES (pure decision
 * layer; the Android wiring lives in the integration notes and is a
 * freeze-lane step, see the lane's DESIGN.md §Integration).
 *
 * Routes:
 *  - TOOL with args → [Outcome.Turn]: the template, with {args} replaced
 *    verbatim, becomes ONE ordinary user turn. It runs the normal turn
 *    path (brain, tool schemas, NovaGate approvals) — the command is a
 *    shortcut for asking, never a bypass around a gate, and the command
 *    line itself is never stored as a chat message (the expanded turn
 *    is what is stored, exactly as if he had typed it).
 *  - TOOL without args → [Outcome.AskArgs]: nothing fires blank. She
 *    answers with the argument ask naming args_hint; his reply is a new
 *    ordinary message (standing flow law: a typed message is never
 *    consumed as a flow answer — there is no pending-command state).
 *  - DOOR → [Outcome.Door]: handed back to the door's own interceptor
 *    semantics (the existing /model, /compress, /term, /systems,
 *    /skills handling in NovaChat.sendUser / NovaChatDoors).
 *  - PAGE → [Outcome.Page]: NovaMainActivity.show(target).
 *  - SELF → [Outcome.ShowList]: the picker/list card itself.
 */
object NovaSlashDispatch {

    sealed class Outcome {
        data class Turn(val text: String) : Outcome()
        data class AskArgs(val command: NovaSlashRegistry.Command) : Outcome()
        data class Door(val target: String) : Outcome()
        data class Page(val target: String) : Outcome()
        object ShowList : Outcome()
    }

    fun dispatch(m: NovaSlashTrigger.Match): Outcome {
        val cmd = m.command ?: return Outcome.ShowList
        return when (cmd.route) {
            NovaSlashRegistry.Route.TOOL ->
                if (cmd.tool == "skill") {
                    val ask = m.args.ifBlank { "Follow this skill." }
                    Outcome.Turn(cmd.template.replace("{args}", ask))
                } else if (m.args.isBlank()) Outcome.AskArgs(cmd)
                else Outcome.Turn(cmd.template.replace("{args}", m.args))
            NovaSlashRegistry.Route.DOOR -> Outcome.Door(cmd.target)
            NovaSlashRegistry.Route.PAGE -> Outcome.Page(cmd.target)
            NovaSlashRegistry.Route.SELF -> Outcome.ShowList
        }
    }

    /** The one-line argument ask for AskArgs, in her voice. */
    fun askArgsText(cmd: NovaSlashRegistry.Command): String =
        "What should I use with /${cmd.slash}" +
            (if (cmd.argsHint.isNotEmpty()) " — ${cmd.argsHint}" else "") +
            "? Just tell me in your next message, or type /${cmd.slash} followed by it."

    /** The grouped list body for ShowList / the picker card's text form.
     *  vc206 (Section G2): groups stand alphabetical and the
     *  commands inside each group stand alphabetical by their
     *  shown name, whatever order the caller hands in — the
     *  list reads sorted in every place it is shown. */
    fun listText(commands: List<NovaSlashRegistry.Command>): String {
        val sb = StringBuilder("My commands:\n")
        val byGroup = commands.groupBy { it.group }
        for (group in byGroup.keys.sorted()) {
            sb.append("\n").append(group).append("\n")
            for (c in byGroup.getValue(group).sortedBy { it.slash.lowercase() }) {
                sb.append("/").append(c.slash).append(" — ").append(c.label).append("\n")
            }
        }
        return sb.toString().trim()
    }
}
