package com.nova.agent

import org.json.JSONObject

/**
 * NovaPending — the ONE stored pending owner-action item
 * (vc102 Scope C, owner order 2026-11-19 16:26 EST: "if the
 * app close and I open back up it should be a review sitting
 * on top of the chat bar for me to pull up the card").
 *
 * THE RULE: when she has an action waiting on HIM, the ask
 * does not live and die inside one conversation turn. It is
 * stored HERE — four flat fields on the settings object
 * (seeded by NovaStore's settings defaults) — and the pull-up
 * card (NovaPendingCard) renders from this record on every
 * app open / chat-face show until the item clears.
 *
 * SINGLE ITEM, BY CONSTRUCTION: there is exactly one set of
 * fields, so a second [applySet] REPLACES the first — the
 * pending ask can never duplicate. The mechanism serves
 * pending owner-action items generally. Its first tenant
 * (vc102 Scope B's permission ask) retired in vc107 with
 * the door that owned it; the vc103 direct route's pairing
 * ask (kind "direct-pairing", owned by NovaChatDoors) is
 * the standing tenant. No general notification system is
 * invented here.
 *
 * RESOLVING IS THE TENANT'S BUSINESS: this file stores and
 * clears the record; it never acts on it. The card's action
 * button fires the tenant's own door (the activity's
 * runPendingAction), and the tenant clears the record when
 * the action resolves — the card then removes itself on its
 * next refresh because [current] reads null.
 *
 * The core ([applySet] / [applyClear] / [read]) is pure
 * org.json — no Android types — so a host fixture exercises
 * the exact shipped code, following NovaDueDate's pattern.
 * The store wrappers below are the only Android-adjacent
 * part, and they only touch NovaStore.
 */
object NovaPending {

    /** The settings-field names (seeded in NovaStore's
     *  settings defaults; every read tolerates their absence,
     *  so a pre-vc102 store reads as "no pending item"). */
    const val KEY_KIND: String = "pendingAskKind"
    const val KEY_TITLE: String = "pendingAskTitle"
    const val KEY_BODY: String = "pendingAskBody"
    const val KEY_MS: String = "pendingAskMs"

    /** One pending owner-action item, read out of the
     *  settings JSON. [sinceMs] is when the ask was stored —
     *  the card uses it to tell a NEW ask (arrives collapsed)
     *  from the one already on screen. */
    data class Pending(
        val kind: String,
        val title: String,
        val body: String,
        val sinceMs: Long
    )

    /** Store [kind]/[title]/[body] as THE pending item,
     *  stamped [nowMs]. Any item already stored is replaced
     *  whole — the four fields are written together, so no
     *  half-old / half-new record can ever be read back. */
    fun applySet(json: JSONObject, kind: String, title: String, body: String, nowMs: Long) {
        json.put(KEY_KIND, kind)
        json.put(KEY_TITLE, title)
        json.put(KEY_BODY, body)
        json.put(KEY_MS, nowMs)
    }

    /** Remove the pending item entire: the four keys are
     *  REMOVED (not blanked), so a cleared record is
     *  byte-identical in shape to a store that never held
     *  one. */
    fun applyClear(json: JSONObject) {
        json.remove(KEY_KIND)
        json.remove(KEY_TITLE)
        json.remove(KEY_BODY)
        json.remove(KEY_MS)
    }

    /** Read the pending item, or null when there is none:
     *  the kind key absent, JSON-null, or blank means no
     *  item — a title/body without a kind is not an ask.
     *  Title and body default to "" and [Pending.sinceMs]
     *  to 0 when their keys are somehow absent, so a
     *  partial record still renders honestly rather than
     *  crashing the card. */
    fun read(json: JSONObject): Pending? {
        val kind = json.optString(KEY_KIND, "")
        if (kind.isBlank()) return null
        return Pending(
            kind = kind,
            title = json.optString(KEY_TITLE, ""),
            body = json.optString(KEY_BODY, ""),
            sinceMs = json.optLong(KEY_MS, 0L)
        )
    }

    // ── Store wrappers (NovaStore.settings + saveNow) ─────

    /** Store a pending ask and persist it NOW — the whole
     *  point of the record is surviving the app closing, so
     *  a deferred save would defeat it. */
    fun set(kind: String, title: String, body: String) {
        val s = NovaStore.settings()
        applySet(s, kind, title, body, System.currentTimeMillis())
        NovaStore.saveNow()
    }

    /** Clear the pending ask and persist the clearing NOW,
     *  so a resolved ask never resurrects on the next open. */
    fun clear() {
        val s = NovaStore.settings()
        applyClear(s)
        NovaStore.saveNow()
    }

    /** The pending item as currently stored, or null. */
    fun current(): Pending? = read(NovaStore.settings())
}
