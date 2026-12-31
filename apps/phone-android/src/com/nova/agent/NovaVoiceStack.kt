package com.nova.agent

import android.content.Context
import android.media.MediaPlayer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaVoiceStack — THE VOICE STACK IN HER LINUX (build 93
 * strip): hearing = Whisper (local, pinned, the ONLY ear),
 * speaking = ElevenLabs ONLY, synthesized FROM her Linux
 * (NovaElevenLabs owns that road — Bella, the voice of
 * record; nova_eleven.py inside her Linux makes the
 * ElevenLabs call and hands MP3 chunks back, and the phone
 * only plays them). There is no other voice: no Linux local
 * TTS (the Chatterbox/Kokoro leg is cut), no phone speech
 * engine (the platform leg is cut). When
 * her Linux is down or the ElevenLabs job fails, [speak]
 * returns null and the caller names it — no silent
 * substitute voice, ever.
 *
 * The stack lives in her Linux home (~/nova-voice/), installed
 * by her own setup leg from the shipped assets
 * (assets/voice-stack/: setup-voice-stack.sh, nova_hear.py,
 * nova_eleven.py, requirements.txt) — never by the owner's
 * hand. Its readiness record (~/nova-voice/stack.json) is the
 * one truth the app side reads for the hearing leg.
 *
 * The legs ride her Linux's shipped job door
 * (submitTermCommand + pollTerm), utterance at a time: the
 * mic leg writes a 16 kHz WAV, nova_hear.py transcribes it;
 * the speak leg writes ONE transient job file for the whole
 * utterance (all sentence chunks — see NovaElevenLabs for
 * the key-delivery discipline), nova_eleven.py renders the
 * chunks to MP3, the phone plays them in order.
 *
 * The setup leg installs the pinned packages into the
 * stack's own venv (~/nova-voice/venv) and nowhere else —
 * so the hearing bridge runs that venv's python: the system
 * python3 has no faster-whisper to import, and a leg
 * launched under it can only ever write an empty transcript.
 */
object NovaVoiceStack {

    /** The stack's folder inside her Linux home. */
    const val STACK_DIR_NAME: String = "nova-voice"

    /** The readiness record's file name inside the stack dir. */
    const val STACK_RECORD_NAME: String = "stack.json"

    enum class SpeakEngine { CHATTERBOX_NANO, CHATTERBOX_TURBO, KOKORO, NONE }

    /** The readiness record, parsed: absent fields read as
     *  not-ready — an unreadable record is an unready stack,
     *  never a ready one. */
    data class StackRecord(
        val installed: Boolean,
        val hearReady: Boolean,
        val speakReady: Boolean,
        val speakEngine: SpeakEngine,
        val hearModel: String,
        val note: String
    )

    /** Parse the readiness record. Pure. */
    fun parseStackRecord(json: String?): StackRecord {
        if (json.isNullOrBlank()) {
            return StackRecord(false, false, false, SpeakEngine.NONE, "", "not set up")
        }
        val o = try {
            JSONObject(json)
        } catch (e: Exception) {
            return StackRecord(false, false, false, SpeakEngine.NONE, "", "unreadable record")
        }
        val engine = when (o.optString("speakEngine", "")) {
            "chatterbox-nano" -> SpeakEngine.CHATTERBOX_NANO
            "chatterbox-turbo" -> SpeakEngine.CHATTERBOX_TURBO
            "kokoro" -> SpeakEngine.KOKORO
            else -> SpeakEngine.NONE
        }
        return StackRecord(
            installed = o.optBoolean("installed", false),
            hearReady = o.optBoolean("hearReady", false),
            speakReady = o.optBoolean("speakReady", false) && engine != SpeakEngine.NONE,
            speakEngine = engine,
            hearModel = o.optString("hearModel", ""),
            note = o.optString("note", "")
        )
    }

    /** The stack dir on this phone (her Linux home + the
     *  stack folder), or null before her Linux exists. */
    fun stackDir(ctx: Context): File? = try {
        File(NovaLinux.homePath(ctx), STACK_DIR_NAME)
    } catch (e: Exception) {
        null
    }

    /** The live readiness record (read fresh — the setup may
     *  land mid-session). */
    fun record(ctx: Context): StackRecord {
        val dir = stackDir(ctx) ?: return parseStackRecord(null)
        val f = File(dir, STACK_RECORD_NAME)
        val text = try {
            if (f.isFile) f.readText() else null
        } catch (e: Exception) {
            null
        }
        return parseStackRecord(text)
    }

    /** The Settings state line for the stack, from the record
     *  alone. Pure over the record. */
    fun stateLine(rec: StackRecord): String = when {
        !rec.installed ->
            "Her voice stack is not set up in her Linux yet \u2014 she cannot hear until Whisper is set up there, and she cannot speak until her ElevenLabs voice is served from her Linux."
        rec.hearReady ->
            "Her voice stack is ready in her Linux: Whisper hears (${rec.hearModel.ifBlank { "local model" }}) \u2014 her only ear \u2014 and she speaks with ElevenLabs, served from her Linux."
        else ->
            "Her voice stack is installed in her Linux but Whisper is not ready yet \u2014 she cannot hear until it is, and her ElevenLabs voice is served from her Linux."
    }

    /** EAR LANE (vc218): the stack's last setup failure word,
     *  from the setup job's own log (~/nova-voice/setup.log) —
     *  the last FAILED line the script wrote ("whisper
     *  download FAILED", "package install FAILED", …), or
     *  null when the log carries none. The setup script writes
     *  its readiness record either way, so this log is where a
     *  failed setup leg's word actually lives. */
    fun lastSetupFailureWord(ctx: Context): String? {
        val dir = stackDir(ctx) ?: return null
        val f = File(dir, "setup.log")
        val text = try {
            if (f.isFile) f.readText() else null
        } catch (e: Exception) {
            null
        } ?: return null
        return text.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.contains("FAILED") || it.contains("failed") }
            ?.takeIf { it.isNotEmpty() }
    }

    /** EAR LANE (vc218): the Settings status line for the
     *  whole voice road, in words — the composed truth the
     *  Voice settings surface shows. When her Linux itself is
     *  down, the line is the Linux word ([NovaLinux
     *  .setupStateLine]: setup not run, or the extraction
     *  refusal's own word) — the stack cannot stand without
     *  it, and silence about why helped nobody. When the
     *  stack stands, the line is [stateLine] over the record,
     *  and an unready ear adds its standing failure words:
     *  the setup job's last FAILED line, and the hear leg's
     *  last error ([lastHearError]) when one stands. */
    fun statusLine(ctx: Context): String {
        val rec = record(ctx)
        if (rec.hearReady) return stateLine(rec)
        if (!NovaLinux.isInstalled(ctx)) {
            return NovaLinux.setupStateLine(ctx) +
                " Her voice stack is not set up, so she cannot hear yet."
        }
        if (!rec.installed) return stateLine(rec)
        val parts = mutableListOf(stateLine(rec))
        lastSetupFailureWord(ctx)?.let {
            parts.add("The last setup attempt's failure: $it.")
        }
        lastHearError(ctx)?.let {
            parts.add("Her last hearing attempt failed: $it.")
        }
        return parts.joinToString(" ")
    }

    /** The settings key (NovaStore settings) holding the
     *  last setup kick SHE made herself, in millis. The kick
     *  is hers (zero-steps — a missing automatic leg is a
     *  defect, never a user task): the surfaces that need the
     *  ear start the setup. This stamp is only the retry
     *  discipline, so a kick that never landed is tried again
     *  by a later first use instead of standing forever as a
     *  one-time flag. */
    const val SETUP_KICK_KEY: String = "voiceStackSetupKickMs"

    /** How long a setup kick stands before a later first use
     *  may kick again. The setup itself is long (it downloads
     *  the models); this only bounds the re-kick rate. */
    const val SETUP_RETRY_WINDOW_MS: Long = 6L * 60L * 60L * 1000L

    /**
     * Should she kick the setup leg herself now? The one
     * rule: the hearing leg is not ready, and no kick is
     * standing inside the retry window. A kick that landed
     * (hearReady) never re-kicks; a kick that failed is
     * retried by a later first use, never treated as done.
     * Pure.
     */
    fun shouldKickSetup(rec: StackRecord, lastKickMs: Long, nowMs: Long): Boolean =
        !rec.hearReady && (lastKickMs <= 0L || nowMs - lastKickMs >= SETUP_RETRY_WINDOW_MS)

    /**
     * THE FIRST-USE DOOR: a surface that needs her ear (a
     * talk-back call connecting, a dictation tap) calls this
     * when it finds the hearing leg unready — she starts her
     * own setup, on a worker thread, under the retry
     * discipline of [shouldKickSetup]. The caller never waits
     * on it: the stand-in roads serve the moment, named as
     * such, and a setup that lands mid-call is picked up by
     * the call's fresh record reads. True when a kick was
     * made.
     */
    fun ensureSetupKicked(ctx: Context, why: String): Boolean {
        val rec = record(ctx)
        val lastKick = try {
            NovaStore.settings().optLong(SETUP_KICK_KEY, 0L)
        } catch (e: Exception) {
            0L
        }
        if (!shouldKickSetup(rec, lastKick, System.currentTimeMillis())) return false
        try {
            val s = NovaStore.settings()
            s.put(SETUP_KICK_KEY, System.currentTimeMillis())
            NovaStore.saveSoon()
        } catch (e: Exception) {
            // The stamp is discipline only; a broken store
            // never blocks the setup itself.
        }
        Thread {
            try {
                deployAndSetup(ctx)
            } catch (e: Exception) {
            }
        }.start()
        NovaJournal.logAction("Voice stack setup kicked by $why — the hearing leg was not ready", "started")
        return true
    }

    /**
     * THE SETUP DOOR: copy the shipped stack assets
     * (assets/voice-stack/) into the stack dir — idempotent,
     * same bytes same place — and start the setup script as
     * a job on her Linux seat. The setup is long (it
     * downloads the models) and runs as a job; the readiness
     * record it writes is what [record] reads. Called from
     * the Settings Talk-back section's button, and by
     * [ensureSetupKicked] — her own first-use kick, the road
     * that makes the setup hers rather than a step handed to
     * him. Returns the honest first word.
     */
    fun deployAndSetup(ctx: Context): String {
        return try {
            val dir = stackDir(ctx) ?: return "Her Linux is not up yet, so the voice stack has nowhere to land."
            dir.mkdirs()
            val names = listOf("setup-voice-stack.sh", "nova_hear.py", "nova_eleven.py", "requirements.txt")
            for (name in names) {
                val bytes = ctx.assets.open("voice-stack/$name").use { it.readBytes() }
                File(dir, name).writeBytes(bytes)
            }
            NovaJournal.logAction("Voice stack setup assets deployed to ~/nova-voice", "done")
            val jobId = "voice-stack-setup-" + System.currentTimeMillis()
            val sent = NovaLinux.submitTermCommand(
                ctx,
                "bash nova-voice/setup-voice-stack.sh",
                NovaLinux.homePath(ctx),
                jobId
            )
            if (sent > 0) {
                "Setting up Whisper's local hearing model in her Linux. Speaking is served by ElevenLabs from Linux when the build's key and network are available; no second speech model is downloaded. The status line above will say when Whisper is ready."
            } else {
                "The setup assets are in place, but the setup job would not start — her Linux may still be waking."
            }
        } catch (e: Exception) {
            "The voice stack setup could not start: ${e.message ?: "unknown error"}"
        }
    }

    // ---------- the Linux job door (bounded poll) ----------

    private val jobSeq = java.util.concurrent.atomic.AtomicInteger(0)

    /** Run one bridge command in her Linux and wait, bounded,
     *  for its job to settle. Returns the job's log tail on
     *  success, null on any failure — the caller names the
     *  failure honestly, never guesses and never substitutes.
     *
     *  MIC FIX LANE (2026-11-27): the poll reads the TERM
     *  witnesses of the TERM job this door submits —
     *  pollTerm over the nova-term-* status/log the term
     *  script writes. The poll that stood here read
     *  pollJob (the BUILD witnesses, nova-build-*): a term
     *  job never writes those files, and its recorded
     *  process result classifies under the build rules as
     *  BUILD_EMPTY (exit 0, no DONE line, no APK name) —
     *  never BUILD_OK. So this door could NEVER report a
     *  success: transcribe waited out its whole bound and
     *  returned null without reading the transcript file,
     *  and speakLinux hung its whole bound and fell to the
     *  stand-in, even with her Linux READY and the model
     *  downloaded. The ear was dead at this seam no matter
     *  what the setup leg achieved. */
    fun runBridge(ctx: Context, command: String, timeoutMs: Long): String? {
        var state = try {
            NovaLinux.currentState(ctx)
        } catch (e: Exception) {
            return null
        }
        if (state != NovaLinuxCore.BuilderState.READY && NovaLinux.isInstalled(ctx)) {
            // Voice was the one Linux client that trusted the
            // cached probe without opening a fresh one. On a cold
            // app start the cache is NO_ANSWER, so the speech job
            // was rejected before Linux ever got probed. Start the
            // normal bounded probe and wait for its real result.
            try { NovaLinux.probeIfDue(ctx) } catch (e: Exception) { }
            val probeDeadline = System.currentTimeMillis() + NovaLinuxCore.PROBE_TIMEOUT_MS + 500L
            while (System.currentTimeMillis() < probeDeadline) {
                state = try { NovaLinux.currentState(ctx) } catch (e: Exception) { state }
                if (state == NovaLinuxCore.BuilderState.READY) break
                try {
                    Thread.sleep(100L)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
        }
        if (state != NovaLinuxCore.BuilderState.READY) return null
        val jobId = "voice-" + jobSeq.incrementAndGet() + "-" + System.currentTimeMillis()
        val sent = try {
            NovaLinux.submitTermCommand(ctx, command, NovaLinux.homePath(ctx), jobId)
        } catch (e: Exception) {
            -1
        }
        if (sent <= 0) return null
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val outcome = try {
                NovaLinux.pollTerm(ctx, jobId)
            } catch (e: Exception) {
                return null
            }
            when (outcome.state) {
                NovaLinuxCore.TermState.OK -> return NovaLinux.readTermLogTail(ctx, jobId)
                NovaLinuxCore.TermState.FAILED,
                NovaLinuxCore.TermState.KILLED -> return null
                else -> {
                    try {
                        Thread.sleep(150)
                    } catch (e: InterruptedException) {
                        return null
                    }
                }
            }
        }
        return null
    }

    // ---------- hearing ----------

    /**
     * The hearing bridge's interpreter: the stack's OWN venv
     * python when the setup leg's venv stands — the pinned
     * packages (faster-whisper) are installed there and
     * nowhere else, so the system python3 cannot import them
     * and a leg launched under it writes only empty
     * transcripts. The system python is the fallback for a
     * stack whose packages stand system-wide. Pure over the
     * probe.
     */
    fun hearPython(venvStands: Boolean): String =
        if (venvStands) "nova-voice/venv/bin/python" else "python3"

    /** The full hearing bridge command (it runs from her
     *  Linux home, where the command's relative paths stand).
     *  Pure. */
    fun hearCommand(venvStands: Boolean): String =
        hearPython(venvStands) + " nova-voice/nova_hear.py nova-voice/hear-in.wav nova-voice/hear-out.json"

    /**
     * Transcribe [wav] through the Linux Whisper bridge.
     * Returns the transcript, or null when the leg cannot run
     * (stack unready, job failed, no speech found) — null is
     * "no hearing", never an invented transcript. A leg that
     * ran and failed says why in its result file — read it
     * back through [lastHearError]; a leg that heard no
     * speech leaves no error word.
     */
    fun transcribe(ctx: Context, wav: File): String? {
        latestHearFailure = null
        val rec = record(ctx)
        if (!rec.hearReady) return hearFailure(
            stackDir(ctx),
            lastSetupFailureWord(ctx) ?: "Whisper is not ready in her Linux voice stack"
        )
        val dir = stackDir(ctx) ?: return hearFailure(null, "her Linux voice stack has no home")
        val inFile = File(dir, "hear-in.wav")
        try {
            wav.copyTo(inFile, overwrite = true)
        } catch (e: Exception) {
            return hearFailure(dir, "the microphone recording could not be staged for Whisper")
        }
        // The result file is this run's own: a stale one from
        // an earlier run is deleted first, so the read-back
        // (the transcript, and the error word beside it) is
        // never an earlier run's leavings.
        try {
            File(dir, "hear-out.json").delete()
        } catch (e: Exception) {
        }
        // MIC FIX LANE (2026-11-27): the bound is 120 s, the
        // same as the speak leg's — nova_hear.py loads the
        // model fresh on every call, and on a phone CPU the
        // load plus a full-length clip can pass 60 s; a poll
        // that gives up at 60 s abandons a job that lands
        // seconds later, and its transcript is deleted
        // unread by the next call's cleanup above.
        runBridge(
            ctx,
            hearCommand(File(dir, "venv/bin/python").isFile),
            120_000
        ) ?: return hearFailure(dir, "the Whisper job did not finish in her Linux")
        val resultFile = File(dir, "hear-out.json")
        val text = try {
            if (resultFile.isFile) resultFile.readText()
            else return hearFailure(dir, "the Whisper job finished without its result file")
        } catch (e: Exception) {
            return hearFailure(dir, "the Whisper result could not be read")
        }
        return parseTranscript(text)
    }

    /** The transcript out of the bridge's JSON ({text: …}) —
     *  blank is no speech. Pure. */
    fun parseTranscript(json: String?): String? {
        if (json.isNullOrBlank()) return null
        val o = try {
            JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        val t = o.optString("text", "").trim()
        return if (t.isEmpty()) null else t
    }

    /**
     * The hearing leg's own failure word out of its result
     * JSON ({error: …}) — a leg that ran and heard no speech
     * carries none; a leg that FAILED names why, so a broken
     * ear is never mistaken for a quiet room. Pure.
     */
    fun parseHearError(json: String?): String? {
        if (json.isNullOrBlank()) return null
        val o = try {
            JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        val t = o.optString("error", "").trim()
        return if (t.isEmpty()) null else t
    }

    @Volatile
    private var latestHearFailure: String? = null

    private fun hearFailure(dir: File?, reason: String): String? {
        latestHearFailure = reason
        if (dir != null) {
            try {
                File(dir, "hear-out.json").writeText(
                    JSONObject().put("text", "").put("error", reason).toString()
                )
            } catch (_: Exception) { }
        }
        return null
    }

    /** The last hearing failure the bridge recorded in this
     *  stack (hear-out.json), or null when the last leg ran
     *  clean. Read beside a [transcribe] that came back
     *  empty: the pair tells a failed ear from no speech. */
    fun lastHearError(ctx: Context): String? {
        latestHearFailure?.let { return it }
        val dir = stackDir(ctx) ?: return null
        val f = File(dir, "hear-out.json")
        val text = try {
            if (f.isFile) f.readText() else null
        } catch (e: Exception) {
            null
        }
        return parseHearError(text)
    }

    // ---------- speaking ----------

    @Volatile
    private var activePlayer: MediaPlayer? = null

    @Volatile
    private var activeLatch: java.util.concurrent.CountDownLatch? = null

    /** The stop stamp (build 94, the speaker fix): bumped
     *  by EVERY stop, read by the synthesis/playback legs
     *  (NovaElevenLabs.speak captures it at entry and
     *  abandons the utterance when it moves) — so a stop
     *  reaches not just the chunk playing now but every
     *  chunk still coming: no orphan audio arrives after
     *  a stop. */
    @Volatile
    private var stopStamp: Int = 0

    /** The current stop stamp — a leg that captured an
     *  older stamp has been stopped. */
    fun playbackStamp(): Int = stopStamp

    /** Stop any rendered-file playback in flight. This is
     *  the speaking road's only stop: every caller that
     *  stops her pairs NovaVoice.stopSpeaking() (the old
     *  platform engine's registry, now unregistered by
     *  design — see NovaVoice) with this stop, so the pair
     *  still silences the one voice there is. */
    @Volatile private var pausedLive: MediaPlayer? = null
    internal fun liveHeld() = pausedLive != null
    internal fun livePlaying() = runCatching { activePlayer?.isPlaying == true }.getOrDefault(false)
    internal fun holdLive(hold: Boolean) {
        val player = activePlayer ?: return
        runCatching {
            if (hold && player.isPlaying) {
                player.pause()
                pausedLive = player
            } else if (!hold && pausedLive === player) {
                pausedLive = null
                player.start()
            }
        }
    }
    fun stopPlayback() {
        pausedLive = null
        stopStamp++
        try {
            activePlayer?.stop()
        } catch (e: Exception) {
        }
        try {
            activeLatch?.countDown()
        } catch (e: Exception) {
        }
    }

    /** Play a rendered audio file through the phone's
     *  speaker, blocking until it finishes (the speak legs
     *  are worker threads; blocking is their job). Plain
     *  media usage always — the old call-only
     *  voice-communication switch is cut with the call. */
    private fun playWav(wav: File): Boolean {
        val player = MediaPlayer()
        activePlayer = player
        return try {
            player.setDataSource(wav.absolutePath)
            player.prepare()
            val latch = java.util.concurrent.CountDownLatch(1)
            val completed = java.util.concurrent.atomic.AtomicBoolean(false)
            val failed = java.util.concurrent.atomic.AtomicBoolean(false)
            activeLatch = latch
            player.setOnCompletionListener {
                completed.set(true)
                latch.countDown()
            }
            player.setOnErrorListener { _, _, _ ->
                failed.set(true)
                latch.countDown()
                true
            }
            player.start()
            val signalled = latch.await(180, java.util.concurrent.TimeUnit.SECONDS)
            val done = signalled && completed.get() && !failed.get()
            player.release()
            done
        } catch (e: Exception) {
            try {
                player.release()
            } catch (e2: Exception) {
            }
            false
        } finally {
            if (pausedLive === player) pausedLive = null
            if (activePlayer === player) activePlayer = null
            activeLatch = null
        }
    }

    /** Play a rendered audio file (the ElevenLabs leg's
     *  MP3 chunks ride this player, so [stopPlayback]
     *  covers her voice). */
    fun playRendered(file: File): Boolean = playWav(file)

    /**
     * THE speak door — the single entry every speaking
     * surface rides. The ONLY voice is ElevenLabs,
     * synthesized from her Linux (NovaElevenLabs owns the
     * road; the performance tags are stripped for it — they
     * were the cut Linux engine's marks, and ElevenLabs
     * would read them aloud). Returns "elevenlabs" when she
     * spoke, or null when she could not — her Linux down,
     * no key in the build, or the ElevenLabs job failed
     * (NovaElevenLabs.lastError names it). There is NO
     * fallback voice: a null is named by the caller, never
     * covered by a substitute.
     */
    /** The speak door's single-owner lock (build 94, the
     *  speaker fix): EVERY utterance through this door is
     *  serialized — the ElevenLabs leg shares one job-file
     *  pair and one player, so two speaks running at once
     *  WAS the stacking the owner heard (a second playback
     *  over a running one). Under this lock a second speak
     *  waits for the first to finish or be stopped; two
     *  playbacks can never sound at once. */
    private val speakLock = Any()

    fun speak(ctx: Context, text: String): String? {
        synchronized(speakLock) {
            return if (NovaElevenLabs.speak(ctx, stripTags(text))) "elevenlabs" else null
        }
    }

    /**
     * The Voices tab's sample door (build 94): speak [text]
     * in ONE named ElevenLabs voice through the SAME road
     * [speak] rides (NovaElevenLabs' Linux leg — no second
     * road is built). Returns "elevenlabs" when the sample
     * played, or null when it could not — NovaElevenLabs'
     * lastError names why, and the caller names it honestly;
     * no substitute voice ever covers a failed sample.
     */
    fun speakInVoice(ctx: Context, text: String, voiceId: String): String? {
        return if (NovaElevenLabs.speakAs(ctx, stripTags(text), voiceId)) "elevenlabs" else null
    }

    // ---------- the speak tool's declarations ----------
    // BUILD 93 VOICE STRIP: these declarations lived in
    // NovaSpeech (the cut platform-TTS facade) as
    // toolOaSpeak/toolGSpeak. The speak TOOL still exists —
    // NovaChat dispatches it to [speak] above — so the
    // declarations move to the speaker door and tell the
    // truth about it: the words are spoken in her ElevenLabs
    // voice, synthesized from her Linux; there is no phone
    // speech engine anymore.

    const val SPEAK_DESC =
        "Say a text aloud in Nova's ElevenLabs voice, synthesized from her Linux (there is no speech engine on this phone anymore) — use when the owner asks you to say or read something aloud. The result confirms the words were spoken, or names the exact failure (her Linux down, no ElevenLabs key in the build, the voice job failed). This is not a call: nothing is dialled, no one is phoned — the words play aloud on this phone."

    fun toolOaSpeak(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "speak")
                .put("description", SPEAK_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("text", JSONObject().put("type", "string").put("description", "The words to say aloud."))
                        )
                        .put("required", JSONArray().put("text"))
                )
        )

    fun toolGSpeak(): JSONObject = JSONObject()
        .put("name", "speak")
        .put("description", SPEAK_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("text", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("text"))
        )

    /** The performance tags ([pause], [laugh], …) removed for
     *  an engine that would read them aloud. Pure. */
    fun stripTags(text: String): String =
        text.replace(Regex("\\[(pause|laugh|sigh|gasp|whisper|breath|chuckle|clear throat)]", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
