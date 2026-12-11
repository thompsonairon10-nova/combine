package com.nova.agent

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process

/**
 * NovaPermState — vc114 (v15.5.22, "the helper handles it"): the
 * ONE two-witness permission-state reader, seated beside the
 * pivot. Before vc114 every "is X granted" seat in the tree
 * (the bridge, the phone tools, the device profile, per-feature
 * checks) ran the same single witness — her own process's
 * checkSelfPermission — and treated its one boolean as the
 * whole truth. The contacts defect (design §5) is what that
 * buys: a grant standing on the sibling app (Nova AI,
 * com.nova.ai) reads DENIED here with no way to say WHICH
 * world the denial lives in; a grant whose app-op sits at
 * ignore reads GRANTED while the read behind it comes back
 * empty; a refused read was swallowed into the same empty
 * result as an empty address book.
 *
 * THE TWO WITNESSES. Witness A is her own grant state, read
 * two ways that must agree: checkSelfPermission, and the
 * PackageManager record of what her own package declares
 * (GET_PERMISSIONS on her own package — a permission she does
 * not declare is NOT_DECLARED, never a grant case). Witness B
 * is the system's second gate: the app-op that shadows the
 * permission (AppOpsManager's mode for the op named by
 * NovaDirectApi's PERMISSION_OPS table — the table is the
 * single source of that mapping; this file reads it, never
 * duplicates it), plus, when her own state is denied, the
 * sibling package's grant flags — the wrong-app witness that
 * lets her say "the grant I can see is on Nova AI, not on me"
 * instead of a bare "grant permission". The read returns a
 * NAMED state ([State]), never a boolean, and the wording
 * seats ([wrongAppWording], [stateSummary]) are pure and
 * verbatim-pinned, so a wall composition quotes the witness
 * instead of improvising one.
 *
 * SHAPE: a pure core ([deriveState], [opShadowFor],
 * [wrongAppWording], [stateSummary], [parseHouseState],
 * [healPlan]) over a thin Android shell ([read],
 * [siblingGranted]). The pure core touches only framework
 * constants and NovaDirectApi's tables — this file references
 * no other app class — so host fixtures load and pin it the
 * way they pin NovaPivot. The shell never throws: every leg
 * that fails reads as its honest unknown (an op read that
 * fails is OP_UNKNOWN, a sibling that cannot be read is
 * null), never as a guessed state.
 *
 * Consumers of record: the bridge's contacts wall
 * (NovaBridge.contactsWall), NovaSelfHeal's system-level
 * legs and the Diagnose cheap-check vocabulary (both read
 * [read] / [parseHouseState] / [healPlan] over the helper's
 * HOUSE_STATE), and wall composition through NovaPivot.
 *
 * DEVICE PROOF PENDING: the witness reads are platform APIs
 * exercised only by host fixtures so far; whether One UI 9's
 * permission manager keeps the grant flag and the app-op in
 * the shapes this reader expects is proven only on the
 * owner's phone, like every vc114 leg.
 */
object NovaPermState {

    /** The named states a witness read can land on. */
    enum class State {
        GRANTED,
        DENIED,
        GRANTED_BUT_OP_IGNORED,
        GRANTED_BUT_READ_REFUSED,
        NOT_DECLARED
    }

    /**
     * One permission's two-witness read: the permission, the
     * named [state] derived from the witnesses, and the
     * witnesses themselves — [selfGranted] (witness A),
     * [opMode] (witness B's op gate, one of the OP_* ints;
     * OP_UNKNOWN when the permission has no shadow op or the
     * op read failed), and [siblingGranted] (the wrong-app
     * witness: the sibling package's grant flag for this
     * permission, or null when the sibling is absent or does
     * not declare it).
     */
    data class Witness(
        val perm: String,
        val state: State,
        val selfGranted: Boolean,
        val opMode: Int,
        val siblingGranted: Boolean?
    )

    /**
     * Her own package's system-side summary, parsed from the
     * helper's HOUSE_STATE answer (ruling R3's wire shape):
     * whether the deviceidle whitelist holds her, the set of
     * permission names the system records as granted, and the
     * raw app-ops census line, carried verbatim for reports.
     */
    data class HouseState(
        val deviceidleWhitelisted: Boolean?,
        val grantedPerms: Set<String>,
        val opsLine: String
    ) {
        /** Derived, never parsed: the boot-arming grant is
         *  held exactly when WRITE_SECURE_SETTINGS stands in
         *  the system's granted set. */
        val wssHeld: Boolean
            get() = grantedPerms.contains("android.permission.WRITE_SECURE_SETTINGS")
    }

    // Op-mode ints, mirroring AppOpsManager's MODE_* values
    // (the shell reads them from AppOpsManager directly, and
    // the helper's OP_STATE words map onto the same ints).
    const val OP_ALLOWED: Int = 0
    const val OP_IGNORED: Int = 1
    const val OP_DENIED: Int = 2
    const val OP_DEFAULT: Int = 3
    const val OP_UNKNOWN: Int = -1

    // ------------------------------------------------------------
    // Pure core
    // ------------------------------------------------------------

    /**
     * The named state from the witnesses (pure): undeclared
     * outranks everything; a standing grant whose shadow op
     * is at ignore or deny is GRANTED_BUT_OP_IGNORED (the op
     * verdict outranks a probe refusal — the read comes back
     * empty, not refused, in that world); a standing grant
     * whose probe read was refused is
     * GRANTED_BUT_READ_REFUSED; a standing grant is GRANTED;
     * anything else declared is DENIED.
     */
    fun deriveState(
        declared: Boolean,
        selfGranted: Boolean,
        opMode: Int,
        probeRefused: Boolean
    ): State = when {
        !declared -> State.NOT_DECLARED
        selfGranted && (opMode == OP_IGNORED || opMode == OP_DENIED) ->
            State.GRANTED_BUT_OP_IGNORED
        selfGranted && probeRefused -> State.GRANTED_BUT_READ_REFUSED
        selfGranted -> State.GRANTED
        else -> State.DENIED
    }

    /**
     * The app-op shadowing [perm] (pure), read from
     * NovaDirectApi's PERMISSIONS / PERMISSION_OPS tables —
     * the single source of the mapping. "" when the
     * permission has no shadow op or no row in the table.
     */
    fun opShadowFor(perm: String): String {
        val perms = NovaDirectApi.PERMISSIONS
        val ops = NovaDirectApi.PERMISSION_OPS
        for (i in perms.indices) {
            if (perms[i] == perm) {
                return if (i < ops.size) ops[i] ?: "" else ""
            }
        }
        return ""
    }

    /**
     * The wrong-app wording (pure, VERBATIM-PINNED): her own
     * grant is off while the sibling's stands. [friendly] is
     * substituted for both "Contacts" occurrences of the
     * pinned form, the possessive formed as "Nova's <friendly>
     * permission". Carries no prompt claim beyond what the
     * caller knows: the caller fires the runtime ask first,
     * and the wording covers both prompt shapes ("if one is
     * showing", else the Settings path for her own entry).
     */
    fun wrongAppWording(friendly: String): String =
        "BLOCKED: The $friendly grant I can see is on Nova AI, not " +
            "on me — Android keeps a separate switch for each app's " +
            "permissions, and the switch for the entry named Nova is " +
            "still off. I just asked Android for Nova's $friendly " +
            "permission: grant it in the prompt if one is showing, or " +
            "in Settings › Apps › Nova › Permissions, then ask me " +
            "again. I will not make up a number."

    /**
     * The one-line witness summary (pure, pinned forms), for
     * a pivot composition's read part: what she can read,
     * named plainly, with [friendly] substituted for
     * "Contacts". A DENIED read whose sibling witness stands
     * names the wrong app; every other state names itself.
     */
    fun stateSummary(w: Witness, friendly: String): String = when (w.state) {
        State.DENIED ->
            if (w.siblingGranted == true) {
                "What I can read: $friendly is granted to Nova AI, not to me."
            } else {
                "What I can read: $friendly is not granted to me."
            }
        State.GRANTED_BUT_OP_IGNORED ->
            "What I can read: $friendly shows granted to me, but the " +
                "phone's app-op behind it is set to ignore, so the read " +
                "comes back empty."
        State.GRANTED_BUT_READ_REFUSED ->
            "What I can read: $friendly shows granted to me, and the " +
                "read itself was refused by the system."
        State.GRANTED ->
            "What I can read: $friendly is granted to me."
        State.NOT_DECLARED ->
            "What I can read: $friendly is not among the permissions " +
                "this build of Nova declares."
    }

    /**
     * Parse the helper's HOUSE_STATE answer (pure; ruling
     * R3's wire shape — "deviceidle=whitelisted|absent", a
     * "grants=granted:<csv> denied:<csv>" line, an "ops=…"
     * census line). Null when there is nothing to parse: a
     * null/blank answer (the helper is down — the caller
     * treats that as no house read, never as an empty house),
     * an "unknown:…" answer, or a string carrying none of the
     * three lines. A line that is present but unreadable
     * leaves its field at its unknown (deviceidle null, no
     * grants, empty ops line) rather than failing the parse.
     */
    fun parseHouseState(raw: String?): HouseState? {
        if (raw.isNullOrBlank()) return null
        if (raw.trim().startsWith("unknown:")) return null
        var deviceidle: Boolean? = null
        var granted: Set<String> = emptySet()
        var opsLine = ""
        var saw = false
        for (line0 in raw.lines()) {
            val line = line0.trim()
            when {
                line.startsWith("deviceidle=") -> {
                    saw = true
                    deviceidle = when (line.removePrefix("deviceidle=")) {
                        "whitelisted" -> true
                        "absent" -> false
                        else -> null
                    }
                }
                line.startsWith("grants=") -> {
                    saw = true
                    granted = parseGrantedCsv(line.removePrefix("grants="))
                }
                line.startsWith("ops=") -> {
                    saw = true
                    opsLine = line.removePrefix("ops=")
                }
            }
        }
        if (!saw) return null
        return HouseState(deviceidle, granted, opsLine)
    }

    /** The granted set out of a PKG_STATE summary
     *  ("granted:<csv> denied:<csv>"): the csv between the
     *  "granted:" marker and the denied half. Empty when the
     *  marker is absent or the csv is. */
    private fun parseGrantedCsv(summary: String): Set<String> {
        val gIdx = summary.indexOf("granted:")
        if (gIdx < 0) return emptySet()
        var rest = summary.substring(gIdx + "granted:".length)
        val dIdx = rest.indexOf("denied:")
        if (dIdx >= 0) rest = rest.substring(0, dIdx)
        return rest.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /**
     * The repair plan over a house read (pure): "deviceidle"
     * when the whitelist read says absent (an unreadable
     * whitelist is never planned on); one "perm:<name>" per
     * PERMISSIONS row the system's granted set lacks, in
     * NovaDirectApi table order; one "op:<opstr>" per
     * [opModes] entry sitting at IGNORED or DENIED, in OPS
     * table order (entries outside the table follow, in map
     * order). A null house plans nothing — the helper was
     * down, and a missing helper is not damage.
     */
    fun healPlan(house: HouseState?, opModes: Map<String, Int>): List<String> {
        if (house == null) return emptyList()
        val out = mutableListOf<String>()
        if (house.deviceidleWhitelisted == false) out.add("deviceidle")
        for (perm in NovaDirectApi.PERMISSIONS) {
            if (perm != null && perm !in house.grantedPerms) {
                out.add("perm:$perm")
            }
        }
        val planned = mutableSetOf<String>()
        for (op in NovaDirectApi.OPS) {
            if (op == null) continue
            val mode = opModes[op]
            if (mode == OP_IGNORED || mode == OP_DENIED) {
                out.add("op:$op")
                planned.add(op)
            }
        }
        for ((op, mode) in opModes) {
            if (op !in planned && (mode == OP_IGNORED || mode == OP_DENIED)) {
                out.add("op:$op")
            }
        }
        return out
    }

    // ------------------------------------------------------------
    // Android shell (thin; every leg fail-honest, never throws)
    // ------------------------------------------------------------

    /**
     * The two-witness read of [perm] on this phone.
     * [probeRefused] is the caller's probe verdict (a contacts
     * query that threw SecurityException, say) folded into the
     * derivation; gate reads pass false — no probe has run —
     * and let the query itself be the probe.
     */
    @JvmOverloads
    fun read(ctx: Context, perm: String, probeRefused: Boolean = false): Witness {
        val declared = declaredHere(ctx, perm)
        val selfGranted = try {
            ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            false
        }
        val opMode = opModeHere(ctx, perm)
        val sibling = siblingGranted(ctx, perm)
        return Witness(
            perm = perm,
            state = deriveState(declared, selfGranted, opMode, probeRefused),
            selfGranted = selfGranted,
            opMode = opMode,
            siblingGranted = sibling
        )
    }

    /**
     * Whether HER OWN package declares [perm]: the
     * PackageManager GET_PERMISSIONS record of her own
     * package is the witness of record; when that record
     * cannot be read at all, the fallback is NovaDirectApi's
     * permission table (itself derived from her manifest's
     * declared set) — declared exactly when the table carries
     * a row for it.
     */
    private fun declaredHere(ctx: Context, perm: String): Boolean {
        try {
            val info = ctx.packageManager.getPackageInfo(
                ctx.packageName, PackageManager.GET_PERMISSIONS
            )
            val requested = info?.requestedPermissions
            if (requested != null) return requested.contains(perm)
        } catch (t: Throwable) {
            // Fall through to the table fallback below.
        }
        return try {
            NovaDirectApi.permIndex(perm) >= 0
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Witness B's op gate: AppOpsManager's mode for the op
     * shadowing [perm], read for her own uid and package
     * (unsafeCheckOpNoThrow on API 29+, checkOpNoThrow
     * below). OP_UNKNOWN when the permission has no shadow
     * op, no AppOpsManager is available, or the read fails —
     * an unread op is never reported as a verdict.
     */
    private fun opModeHere(ctx: Context, perm: String): Int {
        val op = opShadowFor(perm)
        if (op.isEmpty()) return OP_UNKNOWN
        return try {
            val aom = ctx.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return OP_UNKNOWN
            if (Build.VERSION.SDK_INT >= 29) {
                aom.unsafeCheckOpNoThrow(op, Process.myUid(), ctx.packageName)
            } else {
                aom.checkOpNoThrow(op, Process.myUid(), ctx.packageName)
            }
        } catch (t: Throwable) {
            OP_UNKNOWN
        }
    }

    /**
     * The wrong-app witness: the sibling package's grant flag
     * for [perm] (GET_PERMISSIONS on NovaDirectApi's
     * SIBLING_PACKAGE, the REQUESTED_PERMISSION_GRANTED flag
     * of its requested-permissions record). Null when the
     * sibling is not installed, does not declare [perm], or
     * its record cannot be read — an unread sibling is not a
     * verdict either way.
     */
    fun siblingGranted(ctx: Context, perm: String): Boolean? {
        return try {
            val info = ctx.packageManager.getPackageInfo(
                NovaDirectApi.SIBLING_PACKAGE, PackageManager.GET_PERMISSIONS
            ) ?: return null
            val requested = info.requestedPermissions ?: return null
            val flags = info.requestedPermissionsFlags ?: return null
            val idx = requested.indexOf(perm)
            if (idx < 0 || idx >= flags.size) {
                null
            } else {
                (flags[idx] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
            }
        } catch (t: Throwable) {
            null
        }
    }
}
