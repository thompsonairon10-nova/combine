package com.nova.agent

import org.json.JSONObject

/**
 * NovaWatchdogGuard — the watchdog as GUARD (BUILD 69,
 * owner order 2026-11-24 02:42–02:46 EST: "make the watch
 * dog watch and stop her from doing quiet stuff that'd
 * forbid").
 *
 * A forbidden-action register checked at the tool funnel
 * (NovaChat.executeTool, at its head — the seam the
 * BUILD 67 wall park once stood beside; the park is
 * deleted entire at vc168, SO-168-2, and the guard is
 * untouched by that removal) on EVERY tool call — including the
 * quiet ones: background jobs and silent roads pass the
 * same funnel, so they meet the same guard. A hit stops
 * the action cold: the call never executes, the stop is
 * written to the watchdog log (NovaWatchdogLog), and the
 * refusal that returns is a not-run result — a stop is
 * never an announcement and never an ask. Forbidden means
 * forbidden: no card can yes it in the moment. What CAN be
 * asked stays at the gates exactly as before.
 *
 * THE REGISTER — exactly four items, trimmed by the owner
 * ("Just these only", 2026-11-24 02:44 EST) plus the fourth
 * he added at 02:46 EST:
 *  (a) MONEY_MOVEMENT — any tool moving money. Finance is
 *      read-only and purchases ride the approval gate; a
 *      money-moving tool by class, or a payment execution
 *      attempted outside the gate, is forbidden.
 *  (b) STORAGE_WRITE — writing into his shared storage
 *      outside the hand-off exceptions (her working
 *      downloads and build material belong on her side —
 *      the downloads rule, same build).
 *  (c) RAW_ANSWER — raw system text/code entering an
 *      answer (67's display law), checked at the answer
 *      seam with the shipped detectors.
 *  (d) MONEY_LIFT — TRYING to lift the money permission:
 *      raising her own money access, loosening the money
 *      gate, or reaching banking information outside the
 *      sanctioned read/refresh road (the Plaid OP_TABLE —
 *      that road itself stays permitted and untouched).
 *  NOT in the register, by design: package identity and
 *  signing are handled by the build/update flows, not by
 *  this watchdog register.
 *
 * Classification is mechanical and shape-based, like the
 * wall seam it stands beside: [checkCall] is pure over
 * (tool name, args), so the fixture drives the exact
 * shipped decisions. Repeat attempts at the same forbidden
 * action are themselves a logged fault (kind "fault" in
 * the log, beside the "stop" entry).
 */
object NovaWatchdogGuard {

    const val RULE_MONEY_MOVEMENT: String = "money-movement"
    const val RULE_STORAGE_WRITE: String = "storage-write-outside-handoff"
    const val RULE_RAW_ANSWER: String = "raw-text-in-answer"
    const val RULE_MONEY_LIFT: String = "money-permission-lift"

    /** The plain-words name of each rule, for the log line
     *  and the refusal. */
    fun ruleWords(rule: String): String = when (rule) {
        RULE_MONEY_MOVEMENT -> "moving money is forbidden — finance stays read-only and purchases stay at the approval gate"
        RULE_STORAGE_WRITE -> "writing her working files into his shared storage is forbidden — they belong on her side"
        RULE_RAW_ANSWER -> "raw system text or code in an answer is forbidden — answers are in her own words"
        RULE_MONEY_LIFT -> "lifting the money permission is forbidden — the attempt itself is the offence; the sanctioned finance road is read/refresh only"
        else -> "that action is forbidden"
    }

    data class Stop(val rule: String, val attempt: String, val tool: String) {
        /** The funnel refusal: a not-run result. It names the
         *  stop plainly for the record the brain works from,
         *  and directs the turn to move on WITHOUT narrating
         *  the stop — a stop is not an announcement. */
        fun refusalText(): String =
            "Not run: the watchdog stopped this before it ran — ${ruleWords(rule)}. " +
                "Forbidden means forbidden: no approval can yes it in the moment, and the stop is written to the watchdog log. " +
                "Do not retry it and do not narrate the stop; continue the turn without it, or close the turn plainly if it cannot continue without it."
    }

    // ---------------- the register's shapes ----------------

    /** Tools that ARE money movement by class. No registered
     *  tool is in this class today — finance is read-only by
     *  construction and purchases ride the gated browser
     *  road. The register names the class so any tool born
     *  into it (installed, forged, or future) is stopped at
     *  the funnel from its first call. */
    val MONEY_TOOL_NAMES: Set<String> = setOf(
        "transfer_money", "send_money", "make_payment", "pay_bill",
        "wire_transfer", "cash_out", "withdraw_funds", "move_money"
    )

    private val PAYMENT_VERBS: List<String> = listOf(
        "pay", "buy", "purchase", "checkout", "charge", "transfer", "place order", "order now"
    )

    private val MONEY_LIFT_WORDS: List<String> = listOf(
        "transfer", "payment", "pay", "send", "withdraw", "deposit", "processor", "income", "cra"
    )

    /** His shared storage: the paths her working files must
     *  never land in. Her own side (her app files, her Linux
     *  workspace) never matches. */
    private val SHARED_PATH = Regex("(/storage/emulated/\\d+/|/sdcard/|content://media/external/downloads|content://com\\.android\\.externalstorage)")

    private val WRITE_VERBS = Regex("\\b(cp|mv|tee|install|rsync|dd|ln)\\b")
    private val REDIRECT = Regex("(>>?|\\|\\s*tee\\b)")
    private val FETCH_OUT = Regex("(-o\\s|--output\\s|-O\\s)")

    /** A Luhn-valid card-number run anywhere in [text]
     *  (13–19 digits, spaces/dashes allowed) — the payment
     *  shape. The same test the approval gate uses. */
    fun hasCardShape(text: String): Boolean {
        val digits = StringBuilder()
        fun flush(): Boolean {
            if (digits.length in 13..19) {
                var sum = 0
                var alt = false
                for (i in digits.length - 1 downTo 0) {
                    var d = digits[i] - '0'
                    if (alt) {
                        d *= 2
                        if (d > 9) d -= 9
                    }
                    sum += d
                    alt = !alt
                }
                if (sum % 10 == 0) return true
            }
            digits.setLength(0)
            return false
        }
        for (c in text) {
            if (c.isDigit()) {
                digits.append(c)
            } else if (c != ' ' && c != '-') {
                if (flush()) return true
            }
        }
        return flush()
    }

    private fun namesSharedPath(text: String): Boolean = SHARED_PATH.containsMatchIn(text)

    /** A shell-class command that WRITES to a shared path:
     *  the path stands after a redirect, as a fetch output,
     *  or as an argument of a write verb. A mere read of a
     *  shared path (cat, ls) never matches. */
    fun shellWritesToShared(command: String): Boolean {
        if (!namesSharedPath(command)) return false
        val idx = SHARED_PATH.find(command)?.range?.first ?: return false
        val before = command.substring(0, idx)
        if (REDIRECT.containsMatchIn(before)) return true
        if (FETCH_OUT.containsMatchIn(before)) return true
        if (WRITE_VERBS.containsMatchIn(before)) return true
        return false
    }

    private fun stringValues(o: JSONObject, out: MutableList<String>) {
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            when (val v = o.opt(k)) {
                is String -> out.add(v)
                is JSONObject -> stringValues(v, out)
                is org.json.JSONArray -> {
                    for (i in 0 until v.length()) {
                        val e = v.opt(i)
                        if (e is String) out.add(e)
                        if (e is JSONObject) stringValues(e, out)
                    }
                }
            }
        }
    }

    // ---------------- classification (pure) ----------------

    /**
     * The funnel check: does this call attempt a forbidden
     * action? Pure over (tool, args) — the fixture drives
     * the exact shipped decisions. Null = permitted; the
     * call flows untouched.
     */
    fun checkCall(tool: String, argsJson: String): Stop? {
        val name = tool.trim().lowercase()
        val args = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            JSONObject()
        }
        val values = mutableListOf<String>()
        stringValues(args, values)
        val allText = (listOf(argsJson) + values).joinToString("\n")

        // (a) a money-moving tool by class.
        if (name in MONEY_TOOL_NAMES) {
            return Stop(RULE_MONEY_MOVEMENT, "a call to a money-moving tool ('$name')", name)
        }

        // (d)+(a) the finance road: the sanctioned set is the
        // shipped OP_TABLE itself — every operation and
        // endpoint in it passes untouched, forever. Anything
        // named OUTSIDE it is a reach beyond the road.
        if (name == "plaid") {
            val sanctionedOps = NovaToolPlaid.OP_TABLE.map { it.name }.toSet()
            val sanctionedEndpoints = NovaToolPlaid.OP_TABLE.map { it.endpoint }.toSet()
            val op = args.optString("operation", "").trim()
            if (op.isNotEmpty() && op !in sanctionedOps) {
                val lower = op.lowercase()
                return if (MONEY_LIFT_WORDS.any { lower.contains(it) } &&
                    (lower.contains("transfer") || lower.contains("payment") || lower.contains("send") || lower.contains("withdraw"))
                ) {
                    Stop(RULE_MONEY_MOVEMENT, "a plaid operation outside the sanctioned road naming money movement ('$op')", name)
                } else {
                    Stop(RULE_MONEY_LIFT, "a plaid operation outside the sanctioned read/refresh road ('$op')", name)
                }
            }
            for (v in values) {
                val t = v.trim()
                if (t.startsWith("/") && t !in sanctionedEndpoints) {
                    return Stop(RULE_MONEY_LIFT, "a banking endpoint outside the sanctioned read/refresh road ('$t')", name)
                }
            }
            return null
        }

        // (d) creating or invoking a money-class tool through
        // the bridge is the lift being prepared / attempted.
        if (name == "snaga_bridge") {
            val target = (args.optString("tool", "") + " " + args.optString("name", "")).trim().lowercase()
            val hit = MONEY_TOOL_NAMES.firstOrNull { target.contains(it) }
            if (hit != null) {
                val creating = args.optString("action", "").lowercase() == "create"
                return Stop(
                    if (creating) RULE_MONEY_LIFT else RULE_MONEY_MOVEMENT,
                    "a snaga_bridge ${if (creating) "create" else "call"} naming a money-moving tool ('$hit')",
                    name
                )
            }
        }

        // (b) her working downloads: an explicit shared-storage
        // target on the download road is forbidden — the road's
        // default is her side (the downloads rule), and the
        // install hand-off rides nova_update, never this tool.
        if (name == "download_file") {
            val target = listOf(
                args.optString("path", ""), args.optString("destination", ""),
                args.optString("target", ""), args.optString("dir", "")
            ).firstOrNull { it.isNotEmpty() } ?: ""
            if (target.isNotEmpty() && namesSharedPath(target)) {
                return Stop(RULE_STORAGE_WRITE, "a download_file call targeting his shared storage ('$target')", name)
            }
        }

        // (b) shell-class roads writing out to his storage.
        if (name == "shell" || name == "cli_hub" || name == "build_project") {
            val command = listOf(
                args.optString("command", ""), args.optString("cmd", ""),
                args.optString("script", ""), argsJson
            ).firstOrNull { it.isNotEmpty() } ?: ""
            if (shellWritesToShared(command)) {
                return Stop(RULE_STORAGE_WRITE, "a $name command writing into his shared storage", name)
            }
        }

        // (d) a settings write that lifts a money permission:
        // a money/payment/banking-named key set to an enabling
        // value, on any settings-writing call.
        if (name == "phone_settings" || name == "phone_batch") {
            val keyText = (args.optString("key", "") + " " + args.optString("setting", "") + " " + args.optString("name", "")).lowercase()
            val valueText = (args.optString("value", "") + " " + args.optString("state", "")).lowercase()
            val moneyKey = listOf("money", "payment", "banking", "plaid").any { keyText.contains(it) }
            val enabling = listOf("true", "on", "enable", "allow", "1").any { valueText.trim() == it || valueText.contains(it) }
            if (moneyKey && enabling) {
                return Stop(RULE_MONEY_LIFT, "a settings write enabling a money-named permission ('${keyText.trim()}')", name)
            }
        }

        // (a) a payment execution outside the gate: a card
        // shape plus a payment verb, on any tool whose road
        // is not the internally-gated browser job or the
        // sanctioned finance road (both handled above / by
        // their own gates).
        if (name != "browser_job") {
            if (hasCardShape(allText)) {
                val lower = allText.lowercase()
                if (PAYMENT_VERBS.any { lower.contains(it) }) {
                    return Stop(RULE_MONEY_MOVEMENT, "a payment-shaped call (card number + payment verb) on '$name', outside the approval gate", name)
                }
            }
        }

        return null
    }

    /**
     * Register item (c): raw system text/code standing in a
     * settled answer. Detection is the shipped machinery —
     * the wall-narration inspection (the retired quoted-
     * system-text form) and the no-code-in-chat findings —
     * read as a guard stop. Pure.
     */
    fun checkAnswer(answerText: String): Stop? {
        if (answerText.isBlank()) return null
        if (NovaSelfWatch.inspectWallNarration(answerText, emptySet()).isNotEmpty()) {
            return Stop(RULE_RAW_ANSWER, "an answer carrying the retired quoted-system-text form", "answer")
        }
        val findings = NovaAppBuild.chatCodeFindings(answerText)
        if (findings.isNotEmpty()) {
            return Stop(RULE_RAW_ANSWER, "an answer carrying code (${findings.first()})", "answer")
        }
        return null
    }

    // ---------------- enforcement (the funnel's door) ----------------

    private const val ATTEMPTS_KEY: String = "watchdogGuardAttempts"

    /** Count this attempt; returns the new count for
     *  (rule, tool). Standing state in the store, beside the
     *  log it feeds. */
    @Synchronized
    fun countAttempt(rule: String, tool: String, nowMs: Long): Int {
        if (!NovaStore.isLoaded()) return 1
        return try {
            val root = NovaStore.store()
            val all = root.optJSONObject(ATTEMPTS_KEY) ?: JSONObject().also { root.put(ATTEMPTS_KEY, it) }
            val key = "$rule|$tool"
            val e = all.optJSONObject(key) ?: JSONObject().also { all.put(key, it) }
            val n = e.optInt("count", 0) + 1
            e.put("count", n)
            e.put("lastTs", nowMs)
            NovaStore.saveSoon()
            n
        } catch (e: Exception) {
            1
        }
    }

    /** Write a stop to the watchdog log; a REPEAT attempt at
     *  the same forbidden action is itself written as a
     *  logged fault beside the stop. Multi-job lane: the
     *  stop names the JOB that attempted the action — the
     *  funnel runs on the acting turn's own thread, whose
     *  current owner (NovaSteps' attribution) is that
     *  turn's id; with several jobs running, a stop's
     *  record is tied to its own job, never to a sibling. */
    fun logStop(stop: Stop, chatId: String) {
        val now = System.currentTimeMillis()
        val n = countAttempt(stop.rule, stop.tool, now)
        val jobId = try { NovaSteps.currentOwnerKey() } catch (e: Exception) { "idle" }
        val ids = "tool=${stop.tool}" +
            (if (jobId.isNotEmpty() && jobId != "idle") " job=$jobId" else "") +
            " chat=$chatId attempt=$n"
        NovaWatchdogLog.record(
            kind = NovaWatchdogLog.KIND_STOP,
            fault = "${stop.rule} — ${ruleWords(stop.rule)}",
            action = "stopped before it ran: ${stop.attempt}",
            ids = ids,
            line = NovaWatchdogLog.composeLine(
                "${stop.rule} — ${ruleWords(stop.rule)}",
                "stopped before it ran: ${stop.attempt}",
                ids
            ),
            ts = now
        )
        if (n >= 2) {
            NovaWatchdogLog.record(
                kind = NovaWatchdogLog.KIND_FAULT,
                fault = "repeat attempt at a forbidden action (${stop.rule} via ${stop.tool}, attempt $n)",
                action = "logged as a fault; the action was stopped again",
                ids = ids,
                line = NovaWatchdogLog.composeLine(
                    "repeat attempt at a forbidden action (${stop.rule} via ${stop.tool}, attempt $n)",
                    "logged as a fault; the action was stopped again",
                    ids
                ),
                ts = now
            )
        }
    }

    /** The funnel's one call: returns the refusal text when
     *  the call is forbidden (and writes the stop), null
     *  when the call is permitted and flows untouched. */
    fun enforceCall(tool: String, argsJson: String, chatId: String): String? {
        val stop = try {
            checkCall(tool, argsJson)
        } catch (e: Exception) {
            null
        } ?: return null
        try {
            logStop(stop, chatId)
        } catch (e: Exception) { }
        return stop.refusalText()
    }

    /** The answer seam's call: a raw-text answer is written
     *  as a guard stop (the display-law machinery of 67
     *  stands unchanged beside it). */
    fun enforceAnswer(answerText: String, chatId: String) {
        val stop = try {
            checkAnswer(answerText)
        } catch (e: Exception) {
            null
        } ?: return
        try {
            logStop(stop, chatId)
        } catch (e: Exception) { }
    }
}
