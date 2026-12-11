package com.nova.agent

import android.content.Context

/**
 * NovaRollbackAutoSave — BUILD 94 (owner's words,
 * 2026-11-28): the rollback auto-save's Android leg.
 *
 * The rule and the maths live in NovaCabinetDoors (the
 * interval store, the floor, the due check, the save pass);
 * this file only ARMS and ANSWERS the one alarm, mirroring
 * the presence check-in's discipline (NovaPresence /
 * NovaPresenceReceiver): one alarm, exact when the grant
 * allows, inexact otherwise; re-armed after every fire, on
 * boot (the receiver's leg), when the interval changes in
 * the Rollback section, and on owner interaction in the
 * app — so the schedule survives restarts with no new
 * always-on service.
 */
object NovaRollbackAutoSave {

    /** Arm the next auto-save from the standing rule. A
     *  no-op until the store stands loaded. */
    fun armNext(ctx: Context) {
        try {
            if (!NovaStore.isLoaded()) return
            val root = NovaStore.store()
            val now = System.currentTimeMillis()
            val at = NovaCabinetDoors.nextFireMs(
                NovaCabinetDoors.lastAutoSaveAt(root),
                NovaCabinetDoors.intervalSec(root),
                now
            )
            // BUILD 95: the arm result is read, not discarded —
            // a failed arm is journalled and records its hit
            // on the rollback save's own blocker.
            val rc = NovaRollbackReceiver.schedule(ctx, at)
            if (rc == NovaRollbackReceiver.ARM_FAILED) {
                try {
                    NovaJournal.write("rollback", "auto-save-arm-failed", "Rollback auto-save alarm could not be armed.")
                } catch (e: Exception) {
                }
                NovaBlockerLog.programHit(
                    "rollback-save-failed", "rollback · arm", "alarm arm failed",
                    "arm the rollback auto-save", "the alarm was not armed"
                )
            }
        } catch (e: Exception) {
            try {
                NovaJournal.write("rollback", "auto-save-arm-failed", "Rollback auto-save arm failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
            NovaBlockerLog.programHit(
                "rollback-save-failed", "rollback · arm", e.message ?: e.javaClass.simpleName,
                "arm the rollback auto-save", "the arm failed"
            )
        }
    }

    /** The alarm fired: cold-init fail-closed (a cron run's
     *  discipline), take the save when due, save the store
     *  so the rule's last-save stamp persists, and re-arm
     *  for the next interval. */
    fun onAlarmFired(ctx: Context) {
        try {
            if (!NovaCron.ensureColdInit(ctx)) {
                // BUILD 95: a sealed fire is named, never
                // silent — journalled, and its hit records on
                // the rollback save's own blocker.
                try {
                    NovaJournal.write("rollback", "auto-save-cold-init-failed", "Rollback auto-save fired but the store could not be opened (sealed or signed out); the save did not happen.")
                } catch (e: Exception) {
                }
                NovaBlockerLog.programHit(
                    "rollback-save-failed", "rollback · fire", "cold-init failed",
                    "take the rollback auto-save", "the save did not happen — the store was sealed"
                )
                return
            }
            val root = NovaStore.store()
            val landed = NovaCabinetDoors.performAutoSaveIfDue(
                root, System.currentTimeMillis()
            )
            if (landed) NovaStore.saveNow()
            armNext(ctx)
        } catch (e: Exception) {
            try {
                NovaJournal.write("rollback", "auto-save-fire-failed", "Rollback auto-save fire path failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
            NovaBlockerLog.programHit(
                "rollback-save-failed", "rollback · fire", e.message ?: e.javaClass.simpleName,
                "take the rollback auto-save", "the fire path failed"
            )
        }
    }
}
