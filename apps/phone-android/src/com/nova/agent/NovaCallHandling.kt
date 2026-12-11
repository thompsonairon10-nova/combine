package com.nova.agent

/**
 * vc225 (build 34) — LEG 6 §PANEL-PHONE-ICON, call
 * settings half (bundle call-runtime/INTEGRATION.md:
 * call settings modes; "do not display a mode as active
 * until verified").
 *
 * NovaCallHandling: the call-handling modes as pure data.
 * The modes are Off, Unknown callers, Busy, All forwarded
 * calls, VIP bypass, manual — exactly as INTEGRATION.md
 * names them. NO mode is ever active until it is verified
 * on the owner's phone + carrier: [activeMode] returns
 * null for every stored value while [verified] is false,
 * and [canActivate] refuses every activation until then.
 * The settings surface renders from this object, so a
 * mode can never be shown as active by a rendering slip.
 * Android-free, so the rule is fixture-pinnable host-side.
 */
object NovaCallHandling {

    /** The modes, in INTEGRATION.md's order. */
    val MODES = listOf("off", "unknown", "busy", "all", "vip", "manual")

    /** The mode's shown name, exactly as INTEGRATION.md
     *  names it. */
    fun modeLabel(mode: String): String = when (mode) {
        "off" -> "Off"
        "unknown" -> "Unknown callers"
        "busy" -> "Busy"
        "all" -> "All forwarded calls"
        "vip" -> "VIP bypass"
        "manual" -> "Manual"
        else -> mode
    }

    /** The mode that is actually ACTIVE — the stored mode
     *  only once it is verified; null before that. A null
     *  here means "nothing is handling calls", whatever
     *  the stored preference says. */
    fun activeMode(stored: String, verified: Boolean): String? =
        if (verified && stored in MODES) stored else null

    /** A mode may be activated only once it is verified.
     *  Until then every activation is refused. */
    fun canActivate(mode: String, verified: Boolean): Boolean =
        verified && mode in MODES

    /** The stored mode, defaulting to "off" for an unknown
     *  value — the store never holds a mode that is not
     *  one of the six. */
    fun storedOrOff(stored: String): String =
        if (stored in MODES) stored else "off"
}
