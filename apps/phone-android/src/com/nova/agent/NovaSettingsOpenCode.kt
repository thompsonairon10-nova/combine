package com.nova.agent

import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * NovaSettingsOpenCode — vc220 (build 29): the OpenCode
 * door on the Settings › Link page (NovaSettingsLink
 * calls [section]). Its OWN door, never inside another
 * (charter §5, fork F1): the counterparts keep separate
 * doors, separate vault slots, separate switches.
 *
 * The charter's door, whole:
 *
 *  - pair by pasting the pairing link `opencode pair`
 *    (or `opencode pair --remote`) prints — or the bare
 *    code, when the computer's address already stands.
 *    The code works once and lives five minutes; she
 *    redeems it the moment it is pasted. (A live QR scan
 *    is not in this build: NovaLinkScan is NovaLink's own
 *    flow, and generalising it is its own cut — the paste
 *    is the road.)
 *  - status in plain words, through NovaOpenCodeLink's
 *    one status seam, and a check he can trigger;
 *  - the designated-session pick (the seat fronts that
 *    session; the most recently active by default);
 *  - TWO switches, never merged: "OpenCode in the group"
 *    (the seat) and "Steering from the room" (a room line
 *    addressed to the seat crosses into the session as a
 *    prompt);
 *  - the session's live step, from the seat's last read;
 *  - the standing permission asks, each answered by HIS
 *    tap — allow once, always allow (named in the door
 *    as what it is: a standing permission saved on his
 *    PC), or reject — and the standing questions, each
 *    answered in HIS words typed here. Nothing answers
 *    an ask but him;
 *  - the interrupt (his STOP's road to a live session)
 *    and unpair, which forgets the address, the session
 *    and the vault token on this phone — with the
 *    revocation truth stated plainly: upstream has no
 *    per-device sign-out, so the clean break is changing
 *    the PC's server password, which signs every paired
 *    session out.
 *
 * Pairing alone opens nothing: both switches stand as
 * they were (off, on a fresh pair), and a switch cannot
 * open an unpaired road (NovaBus's rule, carried whole).
 * The server password is never asked for anywhere on
 * this page — it never crosses.
 */
object NovaSettingsOpenCode {

    /** Page state held on the object so it survives the
     *  refresh a failed pair triggers (the NovaSettingsLink
     *  rescue idiom): his pasted link is never retyped, and
     *  a refusal shows verbatim. */
    private var pairMessage: String = ""
    private var pairDraft: String = ""
    private var switchMessage: String = ""
    private var answerMessage: String = ""
    private var sessionsDraft: List<NovaOpenCodeLink.Session> = emptyList()
    private var sessionsMessage: String = ""

    fun section(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.section(act, inner, "OpenCode link")

        // ---------- Status ----------
        val status = NovaUi.text(act, NovaOpenCodeLink.statusText(act), 13.5f, act.theme.text)
        inner.addView(status)
        NovaScreens.actionButton(act, inner, "Check now") {
            status.text = "Checking the connection…"
            NovaOpenCodeLink.checkNow(act) { _, _ ->
                act.runOnUiThread { refresh() }
            }
        }

        if (NovaOpenCodeLink.paired()) {
            pairedSection(act, inner, refresh, status)
        } else {
            unpairedSection(act, inner, refresh)
        }
    }

    // ---------- not paired ----------

    private fun unpairedSection(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        if (pairMessage.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, pairMessage)
        }
        val input = NovaScreens.styledInput(act)
        input.hint = "Paste the http://…/auth/connect/… link here"
        input.setText(pairDraft)
        val inputLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        inputLp.bottomMargin = NovaUi.dp(act, NovaTheme.Spacing.SM)
        inner.addView(input, inputLp)
        NovaScreens.actionButton(act, inner, "Pair with this link") {
            val raw = input.text.toString()
            pairDraft = raw
            redeem(act, raw, refresh)
        }
    }

    /** The one redemption road, shared by the Pair button
     *  and by a link shared to Nova (leg 6): the pairing
     *  runs on a thread, its report — paired, spent,
     *  refused, in the link core's own plain words — lands
     *  in the door's message line, and a success clears
     *  the draft and runs the first check. A link whose
     *  code is spent names itself spent here, never a
     *  silent failure. */
    private fun redeem(act: NovaMainActivity, raw: String, refresh: () -> Unit) {
        pairMessage = "Pairing…"
        refresh()
        Thread {
            val (ok, report) = try {
                NovaOpenCodeLink.pairFromLink(act, raw)
            } catch (e: Exception) {
                false to "The pairing itself failed: ${e.message ?: "unknown"}."
            }
            act.runOnUiThread {
                pairMessage = if (ok) "" else report
                if (ok) {
                    pairDraft = ""
                    NovaOpenCodeLink.checkNow(act, null)
                }
                refresh()
            }
        }.start()
    }

    /** BUILD 29 LEG 6: an OpenCode connect link shared to
     *  Nova lands in this door and redeems on arrival,
     *  exactly as the Pair button does. The page itself is
     *  opened by the activity's intake routing; the
     *  re-render here rides the same show. */
    fun acceptIncoming(act: NovaMainActivity, raw: String) {
        pairDraft = raw
        redeem(act, raw) { act.show("setpage", "link") }
    }

    // ---------- paired ----------

    private fun pairedSection(
        act: NovaMainActivity,
        inner: LinearLayout,
        refresh: () -> Unit,
        status: android.widget.TextView
    ) {
        val root = NovaOpenCodeLink.ocRoot()

        // The two switches — never merged.
        if (switchMessage.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, switchMessage)
        }
        NovaScreens.switchRow(
            act, inner,
            "OpenCode in the group",
            "The seat: the designated session's work lands in the group room, and its asks surface there and here.",
            NovaOpenCodeLink.seatOn(root)
        ) { on ->
            val refusal = NovaOpenCodeLink.setSeat(NovaOpenCodeLink.ocRoot(), on)
            if (refusal == null) {
                NovaOpenCodeLink.saveOc()
                NovaOpenCodeLink.journalOc("switch", NovaOpenCodeLink.switchJournalLine("group seat", on))
                NovaJournal.logAction("OpenCode group seat switch ${if (on) "ON" else "OFF"}", "done")
                switchMessage = ""
            } else {
                switchMessage = refusal
            }
            refresh()
        }
        NovaScreens.switchRow(
            act, inner,
            "Steering from the room",
            "A room line you address to the seat — it starts with \"opencode\" — crosses into the session as a prompt, in your words. Unaddressed lines never steer.",
            NovaOpenCodeLink.steerOn(root)
        ) { on ->
            val refusal = NovaOpenCodeLink.setSteer(NovaOpenCodeLink.ocRoot(), on)
            if (refusal == null) {
                NovaOpenCodeLink.saveOc()
                NovaOpenCodeLink.journalOc("switch", NovaOpenCodeLink.switchJournalLine("steering", on))
                NovaJournal.logAction("OpenCode steering switch ${if (on) "ON" else "OFF"}", "done")
                switchMessage = ""
            } else {
                switchMessage = refusal
            }
            refresh()
        }

        // The designated session.
        val title = root.optString("sessionTitle", "")
        NovaScreens.bodyText(
            act, inner,
            if (title.isNotEmpty()) "The seat fronts the session \"$title\"."
            else "No session is designated yet — a check names the most recently active one."
        )
        val stepLine = root.optString("lastStepLine", "")
        val active = root.optBoolean("sessionActive", false)
        NovaScreens.bodyText(
            act, inner,
            when {
                stepLine.isNotEmpty() -> "Right now, from the seat's last read: $stepLine."
                active -> "The session stood executing at the seat's last read."
                title.isNotEmpty() -> "The session stood idle at the seat's last read."
                else -> "The seat has not read the session yet."
            }
        )
        NovaScreens.secondaryButton(act, inner, "Read the session now") {
            Thread {
                try {
                    NovaOpenCodeSeat.pollNow(act, force = true)
                } catch (e: Exception) {
                }
                act.runOnUiThread { refresh() }
            }.start()
        }
        if (sessionsMessage.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, sessionsMessage)
        }
        NovaScreens.secondaryButton(act, inner, "Read the sessions") {
            sessionsMessage = "Reading the sessions…"
            refresh()
            Thread {
                val sessions = try {
                    NovaOpenCodeLink.fetchSessions(NovaOpenCodeLink.HttpOpenCodeTransport())
                } catch (e: Exception) {
                    null
                }
                act.runOnUiThread {
                    if (sessions == null) {
                        sessionsMessage = "The sessions did not answer — check the connection first."
                        sessionsDraft = emptyList()
                    } else {
                        sessionsMessage = "Tap a session to designate it:"
                        sessionsDraft = sessions
                    }
                    refresh()
                }
            }.start()
        }
        for (s in sessionsDraft) {
            val where = if (s.directory.isNotEmpty()) " — ${s.directory}" else ""
            NovaScreens.secondaryButton(act, inner, "${s.title}$where") {
                NovaOpenCodeLink.setDesignated(NovaOpenCodeLink.ocRoot(), s.id, s.title)
                NovaOpenCodeLink.saveOc()
                NovaOpenCodeLink.journalOc(
                    "designated",
                    NovaOpenCodeLink.crossingLine("door", "Harlem designated the session \"${s.title}\" for the OpenCode seat.")
                )
                sessionsDraft = emptyList()
                sessionsMessage = ""
                refresh()
            }
        }

        // Standing asks — answered by him only.
        val perms = NovaOpenCodeLink.permsOf(root)
        val questions = NovaOpenCodeLink.questionsOf(root)
        if (perms.isNotEmpty() || questions.isNotEmpty()) {
            NovaScreens.section(act, inner, "OpenCode is asking — your call")
            if (answerMessage.isNotEmpty()) {
                NovaScreens.bodyText(act, inner, answerMessage)
            }
        }
        for (a in perms) {
            val what = if (a.patterns.isEmpty()) a.permission
            else "${a.permission} — ${a.patterns.joinToString(", ")}"
            NovaScreens.bodyText(act, inner, "May it $what?")
            NovaScreens.actionButton(act, inner, "Allow once") {
                answerPermission(act, a.id, "once", refresh)
            }
            NovaScreens.secondaryButton(act, inner, "Always allow — saves a standing permission on the PC") {
                answerPermission(act, a.id, "always", refresh)
            }
            NovaScreens.secondaryButton(act, inner, "Reject") {
                answerPermission(act, a.id, "reject", refresh)
            }
        }
        for (a in questions) {
            val inputs = ArrayList<android.widget.EditText>()
            for (q in a.questions) {
                val head = if (q.header.isNotEmpty()) "${q.header}: " else ""
                val opts = if (q.options.isNotEmpty()) "\nOptions: ${q.options.joinToString(" · ")}" else ""
                NovaScreens.bodyText(act, inner, "$head${q.question}$opts")
                val answerInput = NovaScreens.styledInput(act)
                answerInput.hint = "Your answer, in your words"
                val aLp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                aLp.bottomMargin = NovaUi.dp(act, NovaTheme.Spacing.SM)
                inner.addView(answerInput, aLp)
                inputs.add(answerInput)
            }
            NovaScreens.actionButton(act, inner, "Send my answer") {
                val answers = inputs.map { it.text.toString() }
                Thread {
                    val (ok, report) = try {
                        NovaOpenCodeSeat.answerQuestion(act, a.id, answers)
                    } catch (e: Exception) {
                        false to "The answer itself failed: ${e.message ?: "unknown"}."
                    }
                    act.runOnUiThread {
                        answerMessage = if (ok) "" else report
                        refresh()
                    }
                }.start()
            }
            NovaScreens.secondaryButton(act, inner, "Refuse the question") {
                Thread {
                    val (ok, report) = try {
                        NovaOpenCodeSeat.rejectQuestion(act, a.id)
                    } catch (e: Exception) {
                        false to "The refusal itself failed: ${e.message ?: "unknown"}."
                    }
                    act.runOnUiThread {
                        answerMessage = if (ok) "" else report
                        refresh()
                    }
                }.start()
            }
        }

        // STOP's road + unpair.
        NovaScreens.secondaryButton(act, inner, "Interrupt the session") {
            status.text = "Interrupting…"
            Thread {
                try {
                    NovaOpenCodeSeat.interrupt()
                } catch (e: Exception) {
                }
                act.runOnUiThread { refresh() }
            }.start()
        }
        NovaScreens.mutedText(
            act, inner,
            "Unpairing forgets the computer's address, the designated session and the session token on this phone. OpenCode has no per-device sign-out: to revoke this phone's token everywhere, change the computer's server password — that signs every paired session out, and you pair again with a fresh link."
        )
        NovaScreens.dangerButton(act, inner, "Unpair") {
            NovaOpenCodeLink.unpair()
            pairMessage = ""
            pairDraft = ""
            switchMessage = ""
            answerMessage = ""
            sessionsDraft = emptyList()
            sessionsMessage = ""
            refresh()
        }
    }

    /** One of his three taps on a permission ask: the
     *  exact reply value crosses, nothing composed. */
    private fun answerPermission(act: NovaMainActivity, requestId: String, reply: String, refresh: () -> Unit) {
        Thread {
            val (ok, report) = try {
                NovaOpenCodeSeat.answerPermission(act, requestId, reply)
            } catch (e: Exception) {
                false to "The answer itself failed: ${e.message ?: "unknown"}."
            }
            act.runOnUiThread {
                answerMessage = if (ok) "" else report
                refresh()
            }
        }.start()
    }
}
