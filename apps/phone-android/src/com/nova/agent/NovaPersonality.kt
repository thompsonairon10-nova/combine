package com.nova.agent

import org.json.JSONArray

/**
 * NovaPersonality — HER STANDING PERSONALITY, shaped by his
 * word (owner, 2026-11-22 08:26 EST: "Her personality is her
 * if I tell her how I want her to be").
 *
 * The rule this file carries: Nova's personality is her own —
 * NovaPersona.PERSONA_TEXT is the base and is NOT edited by
 * anything here — and it takes the shape he tells her in
 * plain words. He says how he wants her to be; she becomes
 * that and REMEMBERS it as her standing personality across
 * chats, voice and surfaces, until he changes it by his word.
 * Not a per-chat costume, not a settings dig: told once,
 * carried everywhere.
 *
 * The record lives in the SAME memories[] store his other
 * memories live in — reserved id [PERSONALITY_ID], text
 * carrying [PERSONALITY_LABEL] — the NovaVoice style record's
 * mould (NovaVoice.STYLE_ID), so the owner memory surface
 * renders, edits and deletes it exactly like any other
 * memory, by construction. It is seeded EMPTY: absent until
 * he sets it — no personality is ever fabricated for him.
 *
 * Pure seams (host-fixtureable): [personalityText] (the
 * record read), [personalityLine] (the one prompt line),
 * [personalityFrom] (his spoken/typed setting words -> the
 * personality he stated, or null). The store write itself is
 * NovaChat's door work, beside the style door.
 */
object NovaPersonality {

    /** The reserved memories[] id of the personality record. */
    const val PERSONALITY_ID: String = "personality"

    /** The label the record's text carries, so it is
     *  recognisable in the owner memory surface (and so
     *  [personalityText] can strip it back off). */
    const val PERSONALITY_LABEL: String = "Personality: "

    /** The record text for a personality he stated. */
    fun recordText(personality: String): String = PERSONALITY_LABEL + personality.trim()

    /**
     * His standing personality out of a memories[] array: the
     * text of the [PERSONALITY_ID] record, label stripped, or
     * "" when the record is absent or blank — absent until
     * set, never fabricated. A record he edited by hand in the
     * memory surface (label reworded or removed) still reads:
     * its whole text is his personality then.
     */
    fun personalityText(memories: JSONArray?): String {
        if (memories == null) return ""
        for (i in 0 until memories.length()) {
            val m = memories.optJSONObject(i) ?: continue
            if (m.optString("id", "") != PERSONALITY_ID) continue
            val raw = m.optString("text", "").trim()
            return if (raw.startsWith(PERSONALITY_LABEL)) {
                raw.removePrefix(PERSONALITY_LABEL).trim()
            } else {
                raw
            }
        }
        return ""
    }

    /** The one instruction line the prompt carries when a
     *  standing personality is stored — it rides BESIDE her
     *  soul (PERSONA_TEXT), never inside it. */
    fun personalityLine(personality: String): String =
        "Her standing personality, in the owner's words: " + personality.trim() +
            " — be that, in chat and in voice alike, until he changes it by his word."

    /**
     * His personality-setting words -> the personality he
     * stated, or null when the words do not set one. Narrow
     * like the house's other doors (NovaVoice.styleFrom /
     * ruleFrom): the WHOLE message must open with one of the
     * named shapes and carry a non-empty personality after
     * it. A mention of personality anywhere else in a
     * sentence maps to null and falls through untouched.
     * The opener itself IS the setting shape — a message
     * that opens with a named shape is taken as the setting,
     * exactly as the style door takes its opener; the door
     * answers with a visible confirmation naming what it
     * saved, and the record is an ordinary memory he can
     * edit or delete, so a capture is never silent or
     * permanent.
     */
    fun personalityFrom(spoken: String): String? {
        val t = spoken.trim()
        val low = t.lowercase()
        val prefixes = listOf(
            "your personality is ",
            "your personality: ",
            "remember your personality: ",
            "remember your personality is ",
            "i want you to be ",
            "i want her to be "
        )
        for (p in prefixes) {
            if (low.startsWith(p)) {
                val body = t.substring(p.length).trim().trimEnd('.', ' ').trim()
                return if (body.isEmpty()) null else body
            }
        }
        return null
    }
}
