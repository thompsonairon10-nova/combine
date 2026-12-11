package com.nova.agent

import android.app.Activity

/**
 * NovaMigration — the store-carry leg.
 *
 * PRIMARY LEG (the shipped reality): the current app's store is a
 * FILE — files/nova_store/nova_state_v1.json, written by the
 * NovaStore discipline. This build installs OVER the current app
 * (same package, same lineage signer), so files/ survives
 * untouched and NovaStore simply opens the same file. Nothing is
 * copied; nothing can be lost in transit. Attachments, snapshots,
 * catalog caches, local-models, vault prefs and the Keystore alias
 * ride the same way. In the account build this leg is honoured by
 * ADOPTION, not by this object: the first account's creation MOVES
 * the legacy store file into that account's partition before any
 * store load (NovaLoginLogic.adoptLegacyStore, guarded one-shot by
 * the registry's legacyAdoptedBy).
 *
 * vc92 (owner fix-everything order 2026-11-19, audit D-6): the
 * FALLBACK LEG is DELETED at the root. It read a WebView profile's
 * localStorage through a headless WebView loaded on
 * assets/index.html — an asset REMOVED in vc73 and absent from
 * every shipped APK since, so the leg could never fire (both
 * entry points gated on pagePresent()). With it go runIfNeeded
 * (no caller anywhere), the per-account WebView import leg inside
 * runForAccountIfNeeded, pagePresent(), and the WebView imports.
 * The only upgrader who could ever have used the leg — a
 * pre-native WebView-era install jumping straight to a vc73+
 * build with localStorage-only state and no store file — gets the
 * honest empty-store start, exactly as the vc73 header recorded.
 *
 * What remains live, and why this object still exists:
 * [runForAccountIfNeeded] is called once per signed-in run from
 * NovaMainActivity's account load. Its remaining work is the
 * one-time emergency-builder payload cleanup (NovaEbCleanup,
 * wired in vc73): device-level state, account-independent, run
 * before the account store loads, on whichever signed-in run
 * comes first. The [done] callback then lets the caller load the
 * account. That is the whole of this object now.
 */
object NovaMigration {

    fun runForAccountIfNeeded(activity: Activity, accountId: String, done: () -> Unit) {
        // vc73 one-time EB payload cleanup (NovaEbCleanup):
        // device-level, account-independent — runs before the
        // caller loads the account store; its journal line lands
        // via NovaEbCleanup.journalIfPending() once the caller has
        // loaded the account store.
        try {
            NovaEbCleanup.runOnce(activity.filesDir)
        } catch (e: Exception) {
        }
        done()
    }
}
