package com.nova.agent

/**
 * NovaSocialDoors — vc118-B (Track C6): the PURE decision
 * behind NovaChatDoors.backendNote's social leg, split out so
 * the re-rule is host-fixture provable without Android.
 *
 * The shipped leg (vc94 truth, superseded for two of the four
 * names by this build) refused every post/publish/share ask
 * naming instagram / facebook / threads / messenger with one
 * canned line: "social accounts have no door on this phone".
 * That is no longer true for the three chartered connectors,
 * and this build re-rules the leg minimally:
 *
 *  - instagram / facebook: when that door is CONNECTED (its
 *    driving road live — app installed + accessibility on),
 *    the leg does NOT refuse: [refusalFor] returns null and
 *    the request falls through to the brain, whose
 *    instagram / facebook tool does the work in the app.
 *    When NOT connected, the refusal names the Connectors
 *    door and the driving road, honestly.
 *  - messenger: post/share phrasing routes the same way —
 *    connected (the accessibility road live) falls through
 *    to the brain, whose shipped messenger tool does the
 *    work; not connected names the Connectors door.
 *  - threads: NOT chartered in this build — the refusal
 *    survives, with corrected wording: Threads has no door;
 *    the line no longer claims the whole set has none.
 *
 * The trigger regexes are the shipped leg's own, unchanged —
 * the re-rule changes only what a matched ask MEETS. The
 * function is pure over (lowercased ask, three door facts);
 * NovaChatDoors.backendNote passes the doors' live states.
 */
object NovaSocialDoors {

    /** The shipped leg's trigger, unchanged: a post/publish/
     *  share verb near a social name, or a name-first post/
     *  publish phrasing. */
    fun isSocialPostAsk(low: String): Boolean =
        Regex("""\b(post|publish|share)\b.*\b(instagram|facebook|threads|messenger)\b""").containsMatchIn(low) ||
            Regex("""\b(instagram|facebook|threads)\b.*\b(post|publish)\b""").containsMatchIn(low)

    /** Which chartered door a matched ask names, or "" when it
     *  names none of the three (a Threads-only ask, or a
     *  matched ask naming no service this build connects). */
    fun namedDoor(low: String): String = when {
        Regex("""\binstagram\b""").containsMatchIn(low) -> "instagram"
        Regex("""\bfacebook\b""").containsMatchIn(low) -> "facebook"
        Regex("""\bmessenger\b""").containsMatchIn(low) -> "messenger"
        else -> ""
    }

    /**
     * The leg's decision, pure: the refusal line to answer
     * with, or null when the request must FALL THROUGH to the
     * brain (a named door is connected — its tool does the
     * work). [instagramConnected] / [facebookConnected] /
     * [messengerConnected] are the three doors' live
     * doorState() == "CONNECTED" facts.
     */
    fun refusalFor(
        low: String,
        instagramConnected: Boolean,
        facebookConnected: Boolean,
        messengerConnected: Boolean
    ): String? {
        if (!isSocialPostAsk(low)) return null
        return when (namedDoor(low)) {
            "instagram" -> if (instagramConnected) null
            else "Instagram is not connected on this phone — open Connectors and connect it; I drive it in its own app."
            "facebook" -> if (facebookConnected) null
            else "Facebook is not connected on this phone — open Connectors and connect it; I drive it in its own app."
            "messenger" -> if (messengerConnected) null
            else "Messenger is not connected on this phone — open Connectors and connect it; I drive it in its own app."
            else -> if (Regex("""\bthreads\b""").containsMatchIn(low))
                "Threads has no door on this phone, so I cannot post there from here — I will not fake it. Instagram, Facebook and Messenger do have doors, under Connectors."
            else null
        }
    }
}
