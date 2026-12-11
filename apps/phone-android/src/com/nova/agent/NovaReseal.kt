package com.nova.agent

import java.io.File

/**
 * NovaReseal — the switch-time re-seal (W-SEAL, 2026-11-16).
 *
 * The store partition (NovaStore.initForAccount) seals account
 * DATA at rest: a signed-in session's root is deserialized from
 * its own file and nothing else (work/close-login.md §3). What
 * a partition cannot seal by itself is PROCESS state — the
 * objects that live across an activity recreate in the same
 * process and were hydrated from the outgoing account. This
 * object is the SINGLE entry point that re-seals them:
 *
 *   NovaReseal.onAccountChanged(newAccountId, filesDir)
 *
 * newAccountId is the account the process is transitioning TO,
 * or "" for signed out (the picker / create gate). It is wired
 * into every transition path (NovaMainActivity):
 *  - sign-out / switch: returnToAccountGate() calls it with ""
 *    BEFORE the outgoing store's final saveNow() and before
 *    NovaAccounts.signOut() — so bookkeeping it settles (gate
 *    asks denied, automation runs settled) is journalled into
 *    the OUTGOING account's own file, and the cleared in-memory
 *    state is never persisted anywhere;
 *  - sign-in (picker / create / persisted session): 
 *    proceedSignedIn() calls it with the new id AFTER
 *    NovaStore.initForAccount(newId) has loaded that account's
 *    partition and BEFORE buildFace() — so the link layer's
 *    re-hydration, the face's presence reads and every live
 *    surface start from the NEW account's state alone, and the
 *    stream resumes only once the new store is the loaded one;
 *  - the gate branch of onCreate() calls it with "" as a
 *    safety net, so any path that ever reaches the gate
 *    without the face door still lands sealed.
 *
 * IDEMPOTENCY / SINGLE-ACCOUNT PRESERVATION: the bound account
 * is remembered. A call naming the account already bound (an
 * activity recreate inside one signed-in session, a cold start
 * into the persisted session) performs NO clears — it only
 * refreshes the reminder pointer file — so his current
 * one-account daily flow (one account, adopted legacy data) is
 * byte-for-byte the old behaviour: nothing is reset, dropped
 * or re-hydrated that was not reset before this object existed.
 * Clears run only on a REAL transition (bound != new, with a
 * bound account or a signed-out state on one side).
 *
 * ORDER INSIDE A REAL TRANSITION (each step's reason):
 *  1. Link stream suspend + disconnect FIRST — after this, no
 *     frame can leave or arrive on the outgoing account's
 *     authenticated socket.
 *  2. Pending gate asks are withdrawn (verdict DENY_OWNER —
 *     a withdrawal never manufactures an approval): an ask
 *     parked under the outgoing account can never be answered
 *     into, or surface under, the incoming one.
 *  3. A chat turn in flight is sealed (W-SEAL2):
 *     NovaChat.resetForAccountSwitch bumps the turn generation,
 *     asks the turn to stop, drops its queued / reply / reminder
 *     / voice / streaming state and releases the busy
 *     bookkeeping — a stale turn's completion drops, never
 *     lands in the incoming account (close-seal.md §8.1).
 *     Beside it (W-SEAL3), NovaChatDoors.resetForAccountSwitch
 *     drops the held intake credential unsaved and the last
 *     calendar ids a door produced (close-seal.md §11.1).
 *  4. Unsettled automation runs are settled STOPPED while the
 *     outgoing store is still loaded, so their summaries land
 *     in the outgoing account's partition (leaving path only).
 *  5. In-process surfaces drop: NovaLinkOne's ledgers/outbox
 *     (non-persisting clear + bound scope), NovaSteps.live,
 *     the former NovaCallReadout's call snapshot (removed in vc90, Change 3a), the former
 *     NovaMonitor's frame/session/clipboard state (NovaMonitor
 *     removed in vc73), and (W-SEAL2) NovaAutoRun's
 *     run registry — cleared, live runs generation-fenced, and
 *     re-seeded only from the incoming account's persisted
 *     history (close-seal.md §8.2).
 *  6. (vc73: the Firebase Google leg was removed with the
 *     Google-setup removal — there is no in-flight Firebase
 *     verifier left to clear. The Workspace mirror in step 6
 *     of the code below is unchanged.)
 *  7. The reminder pointer file is written (new id) or deleted
 *     (""): the separate-process NovaReminderReceiver cannot
 *     read the encrypted registry, so this plain file — an
 *     account ID only, no data, no secret — is how it resolves
 *     the ACTIVE account's partition. See the receiver's own
 *     doc for the firing rule.
 *  8. On a signed-in transition, the stream is resumed (it
 *     re-arms a connect attempt against the NEW store's
 *     secret/endpoints; buildFace's hydrate() then re-reads
 *     the NEW account's outbox/ledgers).
 */
object NovaReseal {

    /** The reminder pointer: nova_store/active_account.txt —
     *  the same literal is duplicated in NovaReminderReceiver
     *  (a Java file in a separate process); keep them in sync. */
    const val POINTER_DIR = "nova_store"
    const val POINTER_FILE = "active_account.txt"

    /** The account this process's in-process state is bound
     *  to: null = no reseal has run yet in this process (cold
     *  start — nothing in memory can be another account's),
     *  "" = sealed signed-out, else the signed-in account id. */
    @Volatile private var boundAccount: String? = null

    fun boundAccount(): String? = boundAccount

    @Synchronized
    fun onAccountChanged(newAccountId: String, filesDir: File? = null) {
        val prev = boundAccount
        val realTransition = prev != null && prev != newAccountId
        if (realTransition) {
            // 1 — (vc73: the link wire-down is gone with the
            // PC-remote stack — there is no stream to suspend.)
            // 2 — outstanding approval asks die with the session
            // that raised them (DENY_OWNER, never an approval).
            try {
                for (ask in NovaGate.pending.toList()) {
                    NovaGate.withdraw(ask.id)
                }
            } catch (e: Exception) {
            }
            // 3 — chat turn seal (W-SEAL2): bump NovaChat's turn
            // generation and drop its transients in one seam.
            // This subsumes the old public-door calls (requestStop
            // + queuedText / pendingReplyQuote clears — the reset
            // does all three and more: pendingReminder*, voice
            // state, streaming state, turnAttachment, and the
            // busy bookkeeping, with the generation guard that
            // keeps a turn in flight from completing into the
            // incoming account — close-seal.md §7.1, closed).
            try {
                NovaChat.resetForAccountSwitch(newAccountId)
            } catch (e: Exception) {
            }
            // 3b — chat-door statics (W-SEAL3): beside the
            // NovaChat call, per close-seal.md §10.4.1 — the
            // held intake credential (dropped unsaved, counted
            // dropped-by-switch) and the last calendar ids a
            // door produced die with the outgoing session.
            try {
                NovaChatDoors.resetForAccountSwitch()
            } catch (e: Exception) {
            }
            // 4 — settle unsettled automation runs into the
            // OUTGOING store, which is still the loaded one at
            // both call sites that leave an account (the gate
            // door runs before the store switch; a direct
            // A→B reseal never happens — switches pass through
            // the signed-out state by construction).
            if (prev.isNotEmpty() && NovaStore.accountScope == prev) {
                try {
                    for (run in NovaAutoRun.allRuns()) {
                        if (run.settledAt == 0L) {
                            NovaAutoRun.settle(
                                run, NovaAutoRun.State.STOPPED,
                                "Stopped — the account changed on this phone."
                            )
                        }
                    }
                } catch (e: Exception) {
                }
            }
            // 5 — the in-process surfaces. (vc73: NovaLinkOne's
            // ledgers/outbox and NovaMonitor's published state
            // are gone with the PC-remote stack.)
            try {
                NovaSteps.resetForAccountSwitch()
            } catch (e: Exception) {
            }
            // vc90 Change 3a: the NovaCallReadout reset that
            // stood here is deleted with the in-chat voice call
            // — no call snapshot exists to drop.
            // 5b — automation-run registry (W-SEAL2): AFTER the            // step-4 settles (they persisted into the outgoing
            // partition under the old generation), reset the
            // in-memory registry to the incoming account's world:
            // live runs fence at their next action boundary, the
            // registry clears without persisting, and it re-seeds
            // only from the incoming account's own persisted
            // history (never on the signed-out leg) —
            // close-seal.md §7.2, closed.
            try {
                NovaAutoRun.resetForAccountSwitch(newAccountId)
            } catch (e: Exception) {
            }
            // 5c — self-heal's queued unrepairable reports
            // (panel seat-3 m1): they belong to the outgoing
            // account's session and clear with it, so a report
            // raised under one account can never land in
            // another's thread. (Entries are also scope-stamped
            // at queue time and dropped on mismatch at delivery,
            // for a heal pass that straddles the switch.)
            try {
                NovaSelfHeal.resetForAccountSwitch()
            } catch (e: Exception) {
            }
            // 5d — the work service's visible job label (panel
            // seat-3 m3): it names the outgoing account's work
            // in a device-level notification. When the service
            // is up (or carrying a label), its stop door runs —
            // stopping it and clearing the label statics — so
            // nothing of the outgoing session is displayed under
            // the incoming one. An idle service is untouched (its
            // owner's enabled flag is preserved).
            try {
                val c = NovaChat.appCtx
                if (c != null && (NovaWorkService.isRunning() || NovaWorkService.currentJobLabel().isNotEmpty())) {
                    NovaWorkService.stop(c)
                }
            } catch (e: Exception) {
            }
            // 6 — REMOVED in vc94 (Order 12): this leg cleared
            // the Google Workspace connect flow's pending state
            // on an account switch. The Google connector is
            // removed entire (NovaGooglePhone is deleted), so
            // there is no Workspace flow state to clear — the
            // leg goes with its subject.
        } else if (prev == null) {
            // Cold start into a session (or the gate): nothing
            // in memory is another account's. (vc73: the link
            // layer's bound-scope arming is gone with the stack.)
        }
        boundAccount = newAccountId
        // 7 — reminder pointer (an account id only).
        if (filesDir != null) {
            try {
                val dir = File(filesDir, POINTER_DIR)
                val pointer = File(dir, POINTER_FILE)
                if (newAccountId.isEmpty()) {
                    if (pointer.exists()) pointer.delete()
                } else {
                    dir.mkdirs()
                    pointer.writeText(newAccountId, Charsets.UTF_8)
                }
            } catch (e: Exception) {
            }
        }
        // 8 — (vc73: no stream to resume — the PC link is
        // removed.)
    }
}
