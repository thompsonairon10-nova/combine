package com.nova.agent

/**
 * NovaSlashTrigger — the PURE (Android-free) grammar of the slash-command
 * layer (PINNED-SLASH-COMMANDS, owner 2026-11-22: "/ commands of everything
 * Nova can do", used inside the chat bar). Modelled on NovaTermTrigger.
 *
 * Two distinct moments, two distinct matchers:
 *
 *  1. PICKER ([pickerState]): while he is typing, the composer asks this
 *     whether the text-so-far is a command being composed — the text is
 *     exactly "/" or starts with "/" and contains no space and no newline
 *     yet. Only then does the command list card show, filtered by the
 *     typed fragment. A "/" anywhere else (mid-sentence, a path, a URL)
 *     never opens the picker.
 *
 *  2. SEND ([match]): on send, a trimmed line of the form "/name" or
 *     "/name <args>" (case-insensitive name) whose name resolves in
 *     [NovaSlashRegistry] is a command. Everything else — an unknown
 *     "/zzz", a bare "/", plain words — is NOT_A_COMMAND and falls
 *     through the send path byte-identical, exactly as before this layer
 *     existed. (The pre-existing doors /model, /compress, /term,
 *     /systems, /rules and /skills are intercepted EARLIER in
 *     NovaChat.sendUser and never reach this matcher; the registry lists
 *     them so the picker can offer them, and their dispatch stays theirs.)
 *
 * Pure so the host fixture pins both directions exactly: a listed command
 * dispatches; an unlisted line never does.
 */
object NovaSlashTrigger {

    enum class Kind { NOT_A_COMMAND, SHOW_LIST, RUN }

    /** [command] is the resolved registry entry for RUN; [args] is the
     *  verbatim remainder after the command name (internal spacing and
     *  line breaks preserved; only the separator whitespace goes). */
    data class Match(
        val kind: Kind,
        val command: NovaSlashRegistry.Command? = null,
        val args: String = ""
    )

    /** The fragment the picker filters by, or null when the picker must
     *  not show for this composer text. "" means "just typed /". */
    fun pickerFragment(composerText: String): String? {
        if (!composerText.startsWith("/")) return null
        if (composerText.contains(' ') || composerText.contains('\n')) return null
        return composerText.substring(1).lowercase()
    }

    fun match(raw: String): Match {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("/")) return Match(Kind.NOT_A_COMMAND)
        val body = trimmed.substring(1)
        if (body.isBlank()) return Match(Kind.SHOW_LIST) // a bare "/" asks for the list
        val name = body.takeWhile { !it.isWhitespace() }.lowercase()
        val cmd = NovaSlashRegistry.bySlash(name) ?: return Match(Kind.NOT_A_COMMAND)
        val args = body.substring(name.length).trimStart(' ', '\t', '\r', '\n')
        return Match(Kind.RUN, cmd, args)
    }
}
