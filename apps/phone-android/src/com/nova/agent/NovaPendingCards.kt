package com.nova.agent

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList

/**
 * vc88 Change 21 (owner orders 2026-11-18 15:07–15:11 EST):
 * ONE pending-card mechanism for ALL her cards, Muse-style.
 *
 * Every card family that genuinely waits on the owner —
 * approval asks (NovaGate), setup cards (NovaAgentMailDoor),
 * the secure tab (NovaChatDoors), job-card drafts
 * (NovaJobCards) — registers its waiting state HERE, in one
 * card-type-agnostic registry. The registry drives both of
 * the owner's signals:
 *  - OUT of the app: NovaMainActivity's onChanged consumer
 *    posts the "a card is waiting" notification (NovaNotify
 *    .postCardWaiting, fixed id 4401) when — and only when —
 *    [shouldNotify] passes: something is pending, he is NOT
 *    in the app (the foreground marker is stale), and the
 *    Settings notifications toggle is on.
 *  - IN the app: the header REVIEW icon, visible exactly
 *    while [count] > 0; its tap lands on the chat thread,
 *    where every family already renders its card.
 *
 * Nothing is approved or blocked silently in the background:
 * registration never answers anything — it only names that a
 * card is waiting, and the card itself waits in the thread
 * for his tap. Options cards ([[options:]] in NovaChat) are
 * deliberately NOT registered: they ride a settled message
 * and block nothing.
 *
 * The registry is in-memory session state (a pending card is
 * a live wait — a parked latch, an open capture, a live door
 * phase, a stored draft); it holds no secrets — ids, kinds
 * and plain-words labels only.
 */
object NovaPendingCards {

    /** One waiting card: [id] is the family's own pending id
     *  (an ask id, a card id, a door's stable id), [kind] the
     *  family ("approval" / "setup" / "secure" / "job"), and
     *  [label] the plain-words name shown on the notification. */
    data class Entry(val id: String, val kind: String, val label: String)

    private val entries = CopyOnWriteArrayList<Entry>()

    /** Fired on every ACTUAL change (a register that adds or
     *  renames, a clear that removes). NovaMainActivity wires
     *  it to the notification gate + the review icon + a chat
     *  re-render. */
    @Volatile var onChanged: (() -> Unit)? = null

    private fun fire() {
        try {
            onChanged?.invoke()
        } catch (e: Exception) {
            // A broken listener never breaks a card family.
        }
    }

    /** Register (or refresh) a waiting card. Re-registering
     *  the same id with the same kind+label is a no-op, so a
     *  family may re-assert its state freely. */
    fun register(id: String, kind: String, label: String) {
        if (id.isEmpty()) return
        val existing = entries.firstOrNull { it.id == id }
        if (existing != null && existing.kind == kind && existing.label == label) return
        entries.removeAll { it.id == id }
        entries.add(Entry(id, kind, label))
        fire()
    }

    /** Clear one waiting card by id (no-op when absent). */
    fun clear(id: String) {
        if (entries.removeAll { it.id == id }) fire()
    }

    /** Clear every waiting card of one kind (no-op when none). */
    fun clearKind(kind: String) {
        if (entries.removeAll { it.kind == kind }) fire()
    }

    fun count(): Int = entries.size

    fun isEmpty(): Boolean = entries.isEmpty()

    /** The waiting cards, in registration order. */
    fun snapshot(): List<Entry> = entries.toList()

    /**
     * The notification gate, pure (fixture-pinned truth
     * table): notify only when at least one card is pending,
     * he is NOT in the app (marker not fresh), and the
     * Settings notifications toggle is on. In the app the
     * review icon is the signal instead — never both.
     */
    fun shouldNotify(pendingCount: Int, markerFresh: Boolean, notificationsOn: Boolean): Boolean =
        pendingCount > 0 && !markerFresh && notificationsOn

    /**
     * Is he in the app right now, by the foreground marker of
     * record? The marker file (NovaForegroundMarker) is read
     * here — behind this seam, so callers and fixtures pin
     * the seam, not Android file calls — and its epoch is
     * judged by NovaNotify.isAppForeground, the pure twin of
     * the receivers' isForegroundMarkerFresh seam (fresh =
     * age 0..NovaNotify.FOREGROUND_MARKER_TTL_MS). A missing
     * or unparseable marker reads as NOT in the app (fail
     * toward notifying, never toward swallowing).
     */
    fun markerFresh(ctx: Context): Boolean {
        val epochMs = try {
            val f = NovaForegroundMarker.markerFile(ctx.filesDir)
            if (!f.exists()) {
                0L
            } else {
                f.readText().trim().split(" ").firstOrNull()?.toLongOrNull() ?: 0L
            }
        } catch (e: Exception) {
            0L
        }
        return NovaNotify.isAppForeground(epochMs, System.currentTimeMillis())
    }
}
