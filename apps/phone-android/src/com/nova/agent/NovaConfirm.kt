package com.nova.agent

/**
 * NovaConfirm — the confirmation seam (owner's order
 * 2026-11-24 14:56 EST, Monitor Episode 11: "So fix it
 * the right way ok"). His approved wording is the spec:
 *
 * "When a job finishes, or a connection connects, tell
 * me once — what it is and that you checked it live. If
 * it fails, tell me that once, and the next step. Your
 * steps and your housekeeping stay quiet like I already
 * set — this is only for finished work I asked for."
 *
 * THE ROOT CAUSE THIS ANSWERS (read from this tree): a
 * connector connect's verdict lived only inside its
 * card. NovaConnectorCard.markConnected / markFailed
 * flipped an in-memory phase and re-rendered the card —
 * no chat message was ever appended, and the phase is
 * session state: once the card stopped being the active
 * card (another card, a restart, a settle), its render
 * fell back to a muted live-status line and the verdict
 * — which account was verified, that it was verified at
 * all — was nowhere. Four doors (GitHub, Spotify,
 * Dropbox, Zoom) never called the mark functions at all:
 * their cards sat in "connecting" dress until a settled
 * re-render quietly swapped in the muted line. The
 * The connect card carried the same shape in its own file.
 * The card faded; the chat never heard the verdict.
 *
 * THE SEAM: every connect completion and every finished
 * owner-set job posts exactly ONE line here, in the
 * chat, through the house note road. The line is spoken
 * only after the live verification has passed (success)
 * or has failed (one plain line: what failed + the next
 * step). The once-guard keys on the attempt (a card
 * session + its attempt count, a launch, a run id), so
 * a completion can never post twice — and a NEW attempt
 * always may.
 *
 * THE SCOPE GUARDS, structural: this seam has no other
 * callers and no other triggers. Internal steps confirm
 * nothing (nothing here is called from a step path);
 * housekeeping stays silent (the vc161 silence
 * settlement stands — no housekeeping surface calls
 * this); watchdog-guard stops stay log-only (the guard
 * never calls this); nothing posts mid-job (job lines
 * post at settle, on terminal states only).
 */
object NovaConfirm {

    // ---------- the lines (pure; the fixture drives these) ----------

    /** A connect that verified live: the service, and the
     *  account she verified, named. */
    fun connectLine(service: String, account: String): String =
        if (account.isNotEmpty()) {
            "$service is connected — I checked it live and $service named the account: $account."
        } else {
            "$service is connected — I checked the account live with $service and it answers."
        }

    /** A connect that failed: what failed, and the next
     *  step. Door reasons in this house already carry
     *  their next step ("…then tap Connect again"); when
     *  one does not, the card road's standing next step
     *  is appended so the line always carries one. */
    fun connectFailLine(service: String, reason: String): String {
        val r = reason.trim().trimEnd('.')
        val base = "$service is not connected — $r."
        return if (r.contains("again") || r.contains("next step", ignoreCase = true)) base
        else "$base Next step: fix that, then tap Connect again."
    }

    /** A finished job he asked for: what it is, and that
     *  its outcome stands checked in the run's record. */
    fun jobDoneLine(title: String, partial: Boolean, note: String): String {
        val what = title.ifEmpty { "The job" }
        return if (partial) {
            "Finished — $what settled partly done${if (note.isNotEmpty()) ": $note" else ""}. Its record stands in my journal."
        } else {
            "Finished — $what is done. Its record stands in my journal."
        }
    }

    /** A failed job he asked for: what failed, and the
     *  next step. */
    fun jobFailLine(title: String, note: String): String {
        val what = title.ifEmpty { "The job" }
        return "Failed — $what did not finish${if (note.isNotEmpty()) ": $note" else ""}. " +
            "Next step: its record is in my journal — say the word and I'll pick it up from there."
    }

    // ---------- the once-guard + the post road ----------

    private val spent = mutableSetOf<String>()

    /** The post road: her note into the active chat (the
     *  house surfaceNote road). Internal and replaceable
     *  so the fixture can count posts without a chat. */
    internal var poster: (String) -> Unit = { line ->
        try { NovaChat.surfaceNote(line) } catch (e: Exception) { }
    }

    /**
     * Post [line] under [key] — at most once per key, ever
     * (in this process). Returns true when this call is
     * the one that posted. A completion calls this with
     * its attempt's key; a re-render, a duplicate callback
     * or a second settle with the same key posts nothing.
     */
    @Synchronized
    fun postOnce(key: String, line: String): Boolean {
        if (!spent.add(key)) return false
        poster(line)
        return true
    }

    /** A connect's completion, spoken once: success only
     *  ever called after the door's live verification has
     *  passed; failure with the door's plain reason. */
    fun postConnect(key: String, service: String, account: String, ok: Boolean, reason: String): Boolean =
        postOnce(key, if (ok) connectLine(service, account) else connectFailLine(service, reason))

    /** A finished job's completion, spoken once. */
    fun postJob(key: String, title: String, ok: Boolean, partial: Boolean, note: String): Boolean =
        postOnce(key, if (ok) jobDoneLine(title, partial, note) else jobFailLine(title, note))
}
