package com.nova.agent

/**
 * NovaLinkIntake — vc220 (build 29 leg 6): the embedded
 * links' intake. Owner order 2026-12-02 15:19 EST:
 * "Embedded the links so it automatically link up" — a
 * pairing link that reaches the phone links her up
 * without copy-paste-hunting for the right field.
 *
 * This object is the pure recognizer the activity's
 * intake roads run through (anything shared to Nova
 * as text). It classifies the WHOLE handed text —
 * a pairing shape is a link or a code standing alone,
 * which is what a share sheet or a tap hands over. A
 * link buried inside a longer message does NOT classify:
 * that text stays a chat message on the vc117 road,
 * untouched. Classification is shape only — redemption
 * is each door's own core, with its own honesty (a spent
 * or refused link names itself in its door).
 *
 * The two shapes:
 *  - OPENCODE — an http(s) connect link, …/auth/connect/…
 *    (the bare code does not classify — it is opaque text
 *    until the door reads it against a standing origin,
 *    so a shared bare code still rides the door's field);
 *  - TAILSCALE — her own NOVA1- pairing code.
 */
object NovaLinkIntake {

    enum class Door { OPENCODE, TAILSCALE }

    data class Found(val door: Door, val payload: String)

    fun classify(text: String): Found? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if ((t.startsWith("http://") || t.startsWith("https://")) &&
            t.contains("/auth/connect/")
        ) return Found(Door.OPENCODE, t)
        if (t.startsWith("NOVA1-")) return Found(Door.TAILSCALE, t)
        return null
    }
}
