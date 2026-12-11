package com.nova.agent

import android.content.Context
import org.json.JSONArray

/**
 * NovaMessageRead — HER MESSAGES, READ ALOUD IN CHAT
 * (owner order, 2026-11-27 02:37 EST: "Make 11 labs read
 * her messages, that is separate from the live phone ok";
 * the form is his, from his screenshot, 2026-11-27 02:39
 * EST: "i need a speaker icon inside the share tab speak
 * all her messages out loud").
 *
 * THE SURFACE: a speaker row inside the chat's Open menu
 * (the Share / Download / SOUL.md menu — NovaChatExport
 * owns the menu; this file owns the behaviour the row
 * calls). Tapping the row speaks ALL her messages in the
 * open conversation, in order, through the standing speak
 * door (NovaVoiceStack.speak — the ElevenLabs road in her
 * picked voice under the default pick). Tapping it again
 * stops the reading. Nothing here is wired into the
 * talk-back call: the call's files are untouched, its
 * state is never read, and its speak path is never
 * called — the two roads share only the speak door
 * itself, exactly as shipped.
 *
 * THE GATE: Settings › Voice carries one switch for this
 * behaviour (beside the free shelf) — a secondary gate
 * that defaults to ALLOWING (no stored value reads as
 * on). With the gate off, the menu row stands but starts
 * nothing, and says why in the chat. The gate touches
 * nothing else: not the shelf pick, not the call.
 *
 * THE READING: the message list is captured at the tap
 * (her stored messages in the open chat, kind "nova", in
 * chat order, blanks skipped) and spoken one message at
 * a time on a worker thread — the finished message, never
 * fragments. A stop (the row tapped again, or the gate
 * flipped off) runs the road's standing stop pair — the
 * same pair the call's hang-up runs: NovaVoice
 * .stopSpeaking() for the phone engine and
 * NovaVoiceStack.stopPlayback() for the rendered-file
 * engines — and a generation counter keeps a superseded
 * reading from speaking another message.
 *
 * NO FALLBACK (build 93): the reading rides
 * NovaVoiceStack.speak whole — ElevenLabs served from her
 * Linux is the ONLY voice. When it cannot serve, the speak
 * returns null, the reading stops, and the failure is named
 * in the chat and the journal (NovaElevenLabs.lastError
 * carries the word). No substitute voice ever speaks.
 *
 * BUILD 94 — THE SPEAKER FIX (owner report 2026-11-28
 * 06:04 EST, on 93: "every time I tap the speaker it plays
 * a message over top of each other it doesn't stop — it
 * should go to the last message she said not the top
 * first, and if I tap it again it stops"): the surface
 * paragraph above is superseded in its reading shape —
 * the row now reads ONLY her LAST message in the open
 * chat ([lastHerMessage]); a tap while she is speaking is
 * a STOP and nothing else ([tapAction]); and the speak
 * door itself is single-owner (NovaVoiceStack serializes
 * every utterance, and its stop stamp reaches the
 * synthesis leg), so no two playbacks can ever stack.
 *
 * vc212 §TALK (owner order 2026-12-01 05:12 EST: "the talk
 * back needs to stay on until I stop it"): TALK-BACK MODE
 * rides this same surface and this same road. A settings
 * flag ([TALKBACK_KEY], default OFF — absent reads as off,
 * so the shipped behaviour is unchanged until he turns it
 * on) persists across chats, sessions and restarts in the
 * settings store. The Open menu carries a talk-back row
 * beside the speaker row: its tap toggles the mode. While
 * the mode stands ON, every Nova reply speaks itself aloud
 * as it lands ([onReplyLanded], called from the one
 * terminal-append seam in NovaChat) through this road —
 * a newer reply replaces the playing one, never stacks
 * (the build-94 rule, above). HIS STOP ends it: a tap on
 * the speaker row — or on the talk-back row — while the
 * mode is ON stops the playback AND turns the mode OFF;
 * nothing else turns it off (not a new chat, not a
 * restart, not a timer). With the mode OFF, the speaker
 * row's behaviour is the shipped build-94 form untouched,
 * and the readHerMessages gate keeps governing only the
 * row's one-off readings — the mode is its own switch.
 */
object NovaMessageRead {

    /** The settings key for the gate switch (Settings ›
     *  Voice, beside the free shelf). Absent reads as ON —
     *  the gate defaults to allowing the speaker row. */
    const val GATE_KEY: String = "readHerMessages"

    /** vc212 §TALK: the settings key for TALK-BACK MODE.
     *  Absent reads as OFF — the mode defaults to off, and
     *  only his tap on the talk-back row turns it on. The
     *  settings store persists it across chats, sessions
     *  and restarts; nothing but his stop turns it off. */
    const val TALKBACK_KEY: String = "talkBackMode"

    /** The talk-back row's label while the mode is off. */
    const val TALKBACK_LABEL_OFF: String = "Talk-back: Off"

    /** The talk-back row's label while the mode is on —
     *  the same row, tapped, is his stop. */
    const val TALKBACK_LABEL_ON: String = "Talk-back: On — tap to stop"

    /** The speaker row's label when no reading is running. */
    const val LABEL_START: String = "Speak her messages"

    /** The speaker row's label while a reading is running —
     *  the same row, tapped again, stops it. */
    const val LABEL_STOP: String = "Stop speaking"

    // ---------- pure seams ----------

    /** The gate from its stored value: no stored value
     *  allows (the owner's form works as described, out of
     *  the box); a stored value rules. Pure. */
    fun gateOf(stored: Boolean?): Boolean = stored ?: true

    /** vc212 §TALK: the mode from its stored value: no
     *  stored value reads as OFF (the shipped behaviour is
     *  unchanged until he turns it on); a stored value
     *  rules. Pure. */
    fun talkBackOf(stored: Boolean?): Boolean = stored ?: false

    /** vc212 §TALK: the talk-back row's label for the mode
     *  state. Pure. */
    fun talkBackLabel(modeOn: Boolean): String =
        if (modeOn) TALKBACK_LABEL_ON else TALKBACK_LABEL_OFF

    /** vc212 §TALK: what a tap on the SPEAKER row does
     *  about the mode, as a pure decision: while the mode
     *  is ON, any speaker-row tap is his stop (playback
     *  stops, the mode turns off) — whatever the reading
     *  state; while the mode is OFF the tap is the shipped
     *  form and the mode is untouched. Pure. */
    enum class ModeTap { STOP_MODE, PASS }

    fun modeTap(modeOn: Boolean): ModeTap =
        if (modeOn) ModeTap.STOP_MODE else ModeTap.PASS

    /**
     * Her messages out of a conversation's (kind, text)
     * pairs, in chat order: kind "nova" only, blanks
     * skipped, wording untouched. His messages and the
     * note rows are never read. Pure.
     */
    fun herMessages(messages: List<Pair<String, String>>): List<String> =
        messages
            .filter { it.first == "nova" }
            .map { it.second.trim() }
            .filter { it.isNotEmpty() }

    /**
     * THE READ TARGET (build 94, the speaker fix — owner
     * report 2026-11-28 06:04 EST: "it should go to the
     * last message she said not the top first"): the most
     * recent of her messages in the conversation, and
     * nothing else. The reading speaks this one message —
     * never the conversation from the top. Pure.
     */
    fun lastHerMessage(messages: List<Pair<String, String>>): String? =
        herMessages(messages).lastOrNull()

    /** What a tap on the speaker row DOES, as a pure
     *  decision (build 94, the speaker fix): silent → START
     *  a reading; speaking → STOP it. There is no third
     *  outcome — a tap can never start a second playback
     *  over a running one, because while a reading runs
     *  every tap is a stop. */
    enum class TapAction { START, STOP }

    fun tapAction(speaking: Boolean): TapAction =
        if (speaking) TapAction.STOP else TapAction.START

    /** The speaker row's label for the reading state.
     *  Pure. */
    fun menuLabel(speaking: Boolean): String =
        if (speaking) LABEL_STOP else LABEL_START

    // ---------- the live leg (device) ----------

    /** True while a reading is running. Read by the Open
     *  menu at build time, so a reopened menu shows the
     *  row's stop form mid-reading. */
    @Volatile
    var speaking: Boolean = false
        private set

    /** The reading generation: a stop or a new reading
     *  bumps it, and a worker holding an older generation
     *  speaks no further message. */
    @Volatile
    private var generation: Int = 0

    /** The gate, live from settings. */
    fun gateOn(): Boolean {
        val s = try {
            NovaStore.settings()
        } catch (e: Exception) {
            return true
        }
        return gateOf(
            if (s.has(GATE_KEY)) s.optBoolean(GATE_KEY, true) else null
        )
    }

    /** vc212 §TALK: the mode, live from settings. A store
     *  that cannot be read answers OFF — a mode that makes
     *  noise never defaults on from a failed read. */
    fun talkBackOn(): Boolean {
        val s = try {
            NovaStore.settings()
        } catch (e: Exception) {
            return false
        }
        return talkBackOf(
            if (s.has(TALKBACK_KEY)) s.optBoolean(TALKBACK_KEY, false) else null
        )
    }

    /** vc212 §TALK: write the mode flag (the settings store
     *  persists it — across chats, sessions, restarts). */
    fun setTalkBack(on: Boolean) {
        try {
            NovaStore.settings().put(TALKBACK_KEY, on)
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    /**
     * vc212 §TALK: THE TALK-BACK ROW'S DOOR. Tapped while
     * OFF: the mode turns on (nothing speaks until the next
     * reply lands). Tapped while ON: his stop — the current
     * playback stops AND the mode turns off, final until he
     * turns it back on. Both turns are journalled.
     */
    fun toggleTalkBack(act: NovaMainActivity) {
        if (talkBackOn()) {
            stop()
            setTalkBack(false)
            try {
                NovaJournal.logAction("Talk-back mode turned off (his stop)", "done")
            } catch (e: Exception) {
            }
            return
        }
        setTalkBack(true)
        try {
            NovaJournal.logAction("Talk-back mode turned on — her replies speak as they land until he stops it", "done")
        } catch (e: Exception) {
        }
    }

    /**
     * vc212 §TALK: a Nova reply has landed (NovaChat's one
     * terminal-append seam calls this with the settled reply
     * text). While the mode stands ON, the reply speaks
     * itself aloud through this road: the standing stop pair
     * runs first, so the new reply REPLACES whatever is
     * playing — never stacks (the build-94 rule) — and the
     * fresh generation supersedes any reading still queued.
     * While OFF, or for a blank reply, this seam is inert.
     * The readHerMessages gate does not govern the mode:
     * the mode is its own switch, of record above.
     */
    fun onReplyLanded(ctx: Context, text: String) {
        if (!talkBackOn()) return
        val t = text.trim()
        if (t.isEmpty()) return
        stop()
        val gen = ++generation
        speaking = true
        Thread {
            readAll(ctx, listOf(t), gen)
        }.start()
    }

    /** (kind, text) pairs out of a stored chat object, in
     *  order — the same read NovaChatExport.transcriptFor
     *  makes of the same record. */
    private fun pairsOf(chat: org.json.JSONObject): List<Pair<String, String>> {
        val msgs = chat.optJSONArray("messages") ?: JSONArray()
        val pairs = mutableListOf<Pair<String, String>>()
        for (j in 0 until msgs.length()) {
            val m = msgs.optJSONObject(j) ?: continue
            // vc216 §STEPS-INFORMATION (§3.3.3): the render
            // gate's text element — an unsplit record never
            // exports / speaks its options markup raw.
            val gateText = if (NovaChat.isHerWordsKind(m.optString("kind"))) {
                NovaChat.displayTextFor(m.optString("text", "")).first
            } else {
                m.optString("text", "")
            }
            pairs.add(m.optString("kind") to gateText)
        }
        return pairs
    }

    /**
     * THE ROW'S ONE DOOR (build 94 form): the tap decision
     * is [tapAction]'s — tapped while reading, STOP (never
     * a second reading stacked over the first); tapped
     * while silent, start reading ONLY her last message in
     * the open conversation ([lastHerMessage]). A
     * gated-off tap and a conversation with none of hers
     * each say their word in the chat (NovaChat
     * .surfaceNote — the menu's own idiom, from the export
     * door) and start nothing. Start and stop are
     * journalled, per the standing journal rules.
     */
    fun toggle(act: NovaMainActivity) {
        // vc212 §TALK: while talk-back mode stands ON, a tap
        // on this row is HIS STOP — playback stops AND the
        // mode turns off (see modeTap). With the mode OFF,
        // everything below is the shipped build-94 form,
        // untouched.
        if (modeTap(talkBackOn()) == ModeTap.STOP_MODE) {
            stop()
            setTalkBack(false)
            try {
                NovaJournal.logAction("Talk-back mode turned off (his stop, on the speaker row)", "done")
            } catch (e: Exception) {
            }
            return
        }
        if (tapAction(speaking) == TapAction.STOP) {
            stop()
            try {
                NovaJournal.logAction("Reading her message aloud stopped from the speaker row", "done")
            } catch (e: Exception) {
            }
            return
        }
        if (!gateOn()) {
            NovaChat.surfaceNote(
                "Reading her messages aloud is off — its switch stands in Settings › Voice, under Her real voice."
            )
            return
        }
        val text = try {
            lastHerMessage(pairsOf(NovaChat.activeChat()))
        } catch (e: Exception) {
            null
        }
        if (text == null) {
            NovaChat.surfaceNote("She has no messages in this chat to read aloud.")
            return
        }
        val gen = ++generation
        speaking = true
        try {
            NovaJournal.logAction("Reading her last message aloud (speaker row)", "done")
        } catch (e: Exception) {
        }
        val ctx = act.applicationContext
        Thread {
            readAll(ctx, listOf(text), gen)
        }.start()
    }

    /** Speak the captured messages one at a time, in
     *  order, through the standing speak door; a bumped
     *  generation (a stop, a newer reading) ends the run
     *  before another message starts. */
    private fun readAll(ctx: Context, texts: List<String>, gen: Int) {
        try {
            for (text in texts) {
                if (gen != generation) break
                if (NovaVoiceStack.speak(ctx, text) == null) {
                    // Honest failure naming (build 93): no
                    // substitute voice — the reading stops and
                    // the failure is named in the chat + journal.
                    val word = NovaElevenLabs.lastError ?: "her Linux did not answer"
                    try {
                        NovaJournal.write("voice", "speak-read-failed", "Reading her messages aloud stopped: ElevenLabs (served from her Linux) could not speak — $word. No other voice serves in its place.")
                    } catch (e: Exception) { }
                    try {
                        NovaChat.surfaceNote("I could not read that aloud — my ElevenLabs voice is served from my Linux and it could not serve just now ($word). There is no other voice to read it in.")
                    } catch (e: Exception) { }
                    break
                }
            }
        } catch (e: Exception) {
            // A failed reading ends quietly — the speak
            // road journals its own failure words.
        } finally {
            if (gen == generation) speaking = false
        }
    }

    /**
     * THE STOP: the road's standing stop pair:
     * NovaVoice.stopSpeaking() (the interrupt registry —
     * unregistered by design since the platform engine was
     * cut in build 93, so it answers its honest false) and
     * NovaVoiceStack.stopPlayback(), which is the stop that
     * silences her ElevenLabs playback. The generation bump
     * keeps the reading from starting its next message.
     */
    fun stop() {
        generation++
        speaking = false
        try {
            NovaVoice.stopSpeaking()
        } catch (e: Exception) {
        }
        NovaVoiceStack.stopPlayback()
    }
}
