package com.nova.agent

import org.json.JSONObject

/**
 * NovaBubbleColourLogic — the message-colours resolution
 * seam (owner orders 2026-11-26 06:43–06:44 EST: "add to
 * appearance i can get to choose my own background color
 * for Nova and user messages" + "And color to Nova and
 * user message font").
 *
 * FOUR picks live on Settings > Appearance, every one of
 * them stored on the signed-in account's record — the
 * same store the shipped colour pick rides:
 *
 *  - HIS BACKGROUND is the shipped pick itself: the
 *    record's `avatarColor` index into
 *    NovaLoginLogic.AVATAR_COLORS, read by
 *    NovaLoginLogic.avatarColorOf and worn by his bubble
 *    and his icon circle alike. No new field — this file
 *    never touches it.
 *  - HER BACKGROUND is [KEY_HER_BG] ("novaBubbleColor"):
 *    a palette index on the same record. Absent = no
 *    pick; her bubble then wears the theme's herBubble
 *    token exactly as shipped.
 *  - HIS FONT is [KEY_HIS_FONT] ("hisFontColor") and HER
 *    FONT is [KEY_HER_FONT] ("novaFontColor"): palette
 *    indexes on the same record, both absent at first —
 *    both sides open on automatic ink.
 *
 * THE FONT RULE (the owner's, 2026-11-26): a font colour
 * he explicitly picks is used EXACTLY as picked — his
 * hand wins, no readability override. When he has NOT
 * picked a font colour for a side, the automatic ink
 * serves: on his side the shipped read the caller passes
 * in (NovaUserIconLogic.inkOn over his fill, or the
 * theme's hisInk when no account stands); on her side,
 * inkOn over her fill when a background pick stands
 * (the 78 contrast discipline — the readable one of
 * white / dark ink for that fill), else the standing
 * chatInk the caller passes in.
 *
 * Pure over the record: no Android graphics, no theme
 * reads — the callers pass the shipped defaults in, so
 * with nothing picked every resolution returns the
 * caller's own value and the rendered face is
 * byte-identical to the shipped one.
 */
object NovaBubbleColourLogic {

    /** Her background pick's field on the account record. */
    const val KEY_HER_BG: String = "novaBubbleColor"

    /** His font pick's field on the account record. */
    const val KEY_HIS_FONT: String = "hisFontColor"

    /** Her font pick's field on the account record. */
    const val KEY_HER_FONT: String = "novaFontColor"

    /** The no-pick value: the field absent, or holding
     *  anything outside the palette (a corrupt or legacy
     *  value reads as NO pick — never a wrong colour). */
    const val NO_PICK: Int = -1

    /** A stored pick off the record: a palette index, or
     *  [NO_PICK]. A null record (no signed-in account)
     *  holds no picks. */
    fun pickOf(acct: JSONObject?, key: String): Int {
        if (acct == null) return NO_PICK
        val v = acct.optInt(key, NO_PICK)
        return if (v in NovaLoginLogic.AVATAR_COLORS.indices) v else NO_PICK
    }

    /** The palette colour a pick index names. */
    fun colourOf(idx: Int): Int = NovaLoginLogic.AVATAR_COLORS[idx]

    /** Her bubble's fill: her background pick when one
     *  stands, else [defaultFill] — the caller passes the
     *  theme's herBubble, so the no-pick render is the
     *  shipped render. */
    fun herFill(acct: JSONObject?, defaultFill: Int): Int {
        val p = pickOf(acct, KEY_HER_BG)
        return if (p == NO_PICK) defaultFill else colourOf(p)
    }

    /** A side's font pick as a colour, or null when no
     *  font pick stands (the automatic ink's turn). */
    fun fontOf(acct: JSONObject?, key: String): Int? {
        val p = pickOf(acct, key)
        return if (p == NO_PICK) null else colourOf(p)
    }

    /** Her words' ink: her font pick EXACTLY when one
     *  stands; else inkOn over [fill] when a background
     *  pick stands; else [standingInk] — the caller
     *  passes the theme's chatInk, so the no-pick render
     *  is the shipped render. */
    fun herInk(acct: JSONObject?, fill: Int, standingInk: Int): Int {
        fontOf(acct, KEY_HER_FONT)?.let { return it }
        if (pickOf(acct, KEY_HER_BG) != NO_PICK) return NovaUserIconLogic.inkOn(fill)
        return standingInk
    }

    /** His words' ink: his font pick EXACTLY when one
     *  stands; else [standingInk] — the caller passes
     *  the shipped read (inkOn over his fill, or the
     *  theme's hisInk when no account stands), so the
     *  no-pick render is the shipped render. */
    fun hisInk(acct: JSONObject?, standingInk: Int): Int {
        fontOf(acct, KEY_HIS_FONT)?.let { return it }
        return standingInk
    }
}
