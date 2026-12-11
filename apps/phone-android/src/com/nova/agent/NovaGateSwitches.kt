package com.nova.agent

import org.json.JSONObject

/**
 * NovaGateSwitches — BUILD 31 §GATES-TO-PERMISSIONS +
 * §SHELL-PERMISSION (owner's orders, 2026-12-02 23:18–23:19
 * EST: "Any thing that has gates refusal make it like the
 * rest in permissions" + "And add it to permissions"; the
 * Shell permission door by his tap "Yes — Shell permission
 * door in 31").
 *
 * Every gate / refusal mechanism in her source is named in
 * the census (FREEZE-REPORT.md carries the full table), and
 * the gates with a real governing seam stand as switches in
 * Settings › Permissions, in HIS hand. This file is the
 * switch store those doors and gates share.
 *
 * THE RULE OF THE STORE: a switch reads STANDING (true)
 * unless he has flipped it down himself — every default is
 * today's behaviour exactly, so nothing silently changes
 * when this build lands. ON = the gate stands (refuses as
 * it does today); OFF = the gate stands down, at the seam
 * named in the census.
 *
 * The pure core carries the census data + the standing
 * rule so fixtures read them without a store; the glue
 * object reads/writes the standing record in NovaStore's
 * settings (the NovaSwarmGate idiom — that gate keeps its
 * OWN standing record of record, "swarmGate.v1"; its door
 * in the gates section writes through NovaSwarmGate
 * itself, never through here, so the two records can
 * never disagree).
 */
object NovaGateSwitchesCore {

    /** §SHELL-PERMISSION: her launching shell SCRIPT FILES
     *  through her Linux (the build roads — NovaLinux's
     *  submitBuild / submitApkRoadBuild). Her built-in
     *  Linux steps (the terminal road) are NOT under it. */
    const val SHELL_SCRIPTS: String = "shell_scripts"

    /** The money lock: purchases always ask (NovaGate's
     *  purchases mode is locked to 'always'). */
    const val MONEY_LOCK: String = "money_lock"

    /** Every switch id this store governs. The account
     *  lock is NOT among them, deliberately: it ships
     *  CENSUS-ONLY — named in the Permissions gates
     *  records card with no switch (a switch with no real
     *  seam behind it would be a fake switch, and the
     *  wiring for one was refused above the workshop;
     *  NovaLogin stands byte-identical to the base). */
    val IDS: List<String> = listOf(SHELL_SCRIPTS, MONEY_LOCK)

    /** The standing rule, pure: an id stands unless the
     *  stored record explicitly holds false for it. An
     *  absent record, an absent id, or an unreadable value
     *  all read STANDING — today's behaviour. */
    fun standing(stored: JSONObject?, id: String): Boolean =
        stored?.optBoolean(id, true) ?: true

    /** The shell refusal, verbatim where it lands (the
     *  build doors surface NovaLinux.lastSendRefusal into
     *  the chat / steps): the reason named, never silent,
     *  never a fake run. */
    const val SHELL_REFUSAL_LINE: String =
        "Shell permission is off — that script launch is refused and nothing ran. " +
            "The switch is yours: Settings › Permissions › Shell permission."
}

/** The glue: the standing record in NovaStore's settings,
 *  under one key, read live at every gate seam and every
 *  render — a flip anywhere is the value every surface
 *  shows and the very next gated act follows. */
object NovaGateSwitches {

    const val STORE_KEY: String = "gateSwitches.v1"

    private fun root(): JSONObject {
        val st = NovaStore.settings()
        return st.optJSONObject(STORE_KEY) ?: JSONObject().also { st.put(STORE_KEY, it) }
    }

    private fun stored(): JSONObject? = try {
        NovaStore.settings().optJSONObject(STORE_KEY)
    } catch (t: Throwable) {
        null
    }

    /** Whether [id]'s gate stands. Default: standing
     *  (today's behaviour), per the core's rule. */
    fun standing(id: String): Boolean = NovaGateSwitchesCore.standing(stored(), id)

    /** His flip, written through at once (the swarm gate's
     *  saveNow idiom — a failed save shows on the next live
     *  read, never faked). */
    fun setStanding(id: String, on: Boolean) {
        root().put(id, on)
        try {
            NovaStore.saveNow()
        } catch (t: Throwable) {
            // A failed save shows on the next live read; never faked.
        }
    }
}
