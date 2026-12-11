package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.io.File
import org.json.JSONArray

/**
 * NovaElevenLabs — HER REAL VOICE (owner order, 2026-11-26
 * 06:29 EST: "Ship it now" — the held last build, shipped).
 * ElevenLabs is the DEFAULT speak engine for the talk-back
 * road: her spoken answers are synthesized by ElevenLabs in
 * the voice [DEFAULT_VOICE_ID] — Bella ("Bella -
 * Professional, Bright, Warm"), a premade voice proven
 * live on his account 2026-11-26 (real audio back,
 * HTTP 200). Owner-changeable in the Voice section of the
 * Providers tab, where the real voice id stands shown and
 * typed-editable like every other pick.
 *
 * THE VOICE PICK (voice-free lane, 2026-11-26): the pick
 * was Monique ("Monique - Empathetic, Calm & Nurturing",
 * gYGXjks6FzTWwNQ6X7hC, his pick of 2026-11-25) until
 * ElevenLabs itself refused her: Monique is a library
 * voice, and his account is free-tier — the API answered
 * HTTP 402 paid_plan_required ("Free users cannot use
 * library voices via the API"), which is why her real
 * voice never served on device (Episode 42, root-caused
 * 2026-11-26 22:25 EST). The owner chose the free road
 * (2026-11-26 22:31 EST: "Switch her to a free voice
 * instead"), so the default became a premade voice —
 * tested against his live account the same night (Rachel,
 * also premade, was refused; Sarah served, and stood as
 * the interim pick). The owner then listened to the
 * samples and picked Callum (2026-11-26 22:48 EST),
 * likewise verified live on his account (HTTP 200);
 * his standing-voice choice settled on Bella the same
 * night (2026-11-26 22:55 EST) — Bella is the pick of
 * record, and Callum stays on the free shelf below as
 * a pick. Monique stands as the paid-plan upgrade path
 * only: if his plan is ever upgraded, her id can be
 * typed back in the tab and she serves again. She is
 * never named as the serving voice while Bella is the
 * pick of record.
 *
 * THE KEY + KEY DELIVERY (build 93): baked at build time
 * through the tree's standing baked-key channel (build.sh
 * turns NOVA_BAKED_KEY_ELEVENLABS into the generated
 * NovaBakedKeyData "elevenlabs" slot; NovaBakedKeys is the
 * one reader; the value is reassembled in phone memory
 * only). Synthesis now runs INSIDE her Linux, so the key
 * must cross per job — and it crosses exactly the way
 * hear-in.wav crosses today: [speak] writes ONE transient
 * job file (nova-voice/eleven-in.json, in her Linux private
 * working dir, the stack dir) carrying the key, the voice
 * id, the model and ALL the utterance's sentence chunks;
 * nova_eleven.py reads it, deletes it immediately, holds
 * the key in its process memory only, and deletes its copy
 * before writing its manifest. The phone side deletes the
 * job file again the moment the bridge settles. The key is
 * never in any tree file, any log, any journal line, or any
 * persistent Linux file.
 *
 * NO FALLBACK (build 93): ElevenLabs served from her Linux
 * is the ONLY voice. When it cannot serve — no key in the
 * build, her Linux down, a service error — [speak] returns
 * false, [lastError] names why, the failure is journalled,
 * and the caller names it. No other voice ever substitutes.
 *
 * LATENCY: ONE Linux job per utterance synthesizes ALL
 * sentence chunks (one bridge crossing, not one per chunk);
 * the phone then plays the returned MP3 chunks in order
 * through NovaVoiceStack's rendered-file player, so the
 * standing stop (stopPlayback) covers her voice. The model
 * is the flash form (eleven_flash_v2_5).
 */
object NovaElevenLabs {

    /** The baked-key slot (NovaBakedKeys) carrying the
     *  ElevenLabs key in a build that injected one. */
    const val SLOT: String = "elevenlabs"

    /** The settings key for the ElevenLabs voice id. */
    const val VOICE_ID_KEY: String = "speakVoiceId"

    const val ENGINE_ELEVENLABS: String = "elevenlabs"

    /** Her voice of record: Bella — "Bella -
     *  Professional, Bright, Warm", a premade ElevenLabs
     *  voice, proven live on his ElevenLabs account
     *  2026-11-26 (HTTP 200, real audio) after Monique, a
     *  library voice, was refused by the API on his
     *  free-tier account (HTTP 402 paid_plan_required).
     *  The owner's free-voice choice (2026-11-26 22:31
     *  EST) first stood as Sarah, then Callum (22:48 EST)
     *  after he listened to the samples; his standing
     *  choice settled on Bella the same night (22:55
     *  EST). The id is the pick's default; the tab's
     *  typed edit replaces it. */
    const val DEFAULT_VOICE_ID: String = "hpp4J3VqNfWAUOO0d1Us"
    const val DEFAULT_VOICE_NAME: String = "Bella"

    /** One voice on the free shelf: its plain name and its
     *  ElevenLabs voice id. */
    data class FreeVoice(val name: String, val id: String)

    /**
     * THE FREE SHELF (owner, 2026-11-26 22:50 EST: "I want
     * all the free ones they have a lot of them"): every
     * premade ElevenLabs voice verified live on his
     * free-tier account the night of 2026-11-26 — each one
     * answered a synthesis request with real audio
     * (HTTP 200), where the library voices were refused
     * (HTTP 402). These 21 are the selectable voices on
     * Settings › Voice, by their plain names; the pick
     * persists through [VOICE_ID_KEY], the road's standing
     * store. Library voices stand OUT of the shelf
     * entirely — on the free plan they would be silent
     * traps (a pick that can never serve). The default
     * pick is Bella (the owner's standing choice,
     * 2026-11-26 22:55 EST); she speaks her until another
     * shelf voice is picked.
     */
    val FREE_VOICES: List<FreeVoice> = listOf(
        FreeVoice("Roger", "CwhRBWXzGAHq8TQ4Fs17"),
        FreeVoice("Sarah", "EXAVITQu4vr4xnSDxMaL"),
        FreeVoice("Laura", "FGY2WhTYpPnrIDTdsKH5"),
        FreeVoice("Charlie", "IKne3meq5aSn9XLyUdCD"),
        FreeVoice("George", "JBFqnCBsd6RMkjVDRZzb"),
        FreeVoice("Callum", "N2lVS1w4EtoT3dr4eOWO"),
        FreeVoice("River", "SAz9YHcvj6GT2YYXdXww"),
        FreeVoice("Harry", "SOYHLrjzK2X1ezoPC6cr"),
        FreeVoice("Liam", "TX3LPaxmHKxFdv7VOQHJ"),
        FreeVoice("Alice", "Xb7hH8MSUJpSbSDYk0k2"),
        FreeVoice("Matilda", "XrExE9yKIg1WjnnlVkGX"),
        FreeVoice("Will", "bIHbv24MWmeRgasZH58o"),
        FreeVoice("Jessica", "cgSgspJ2msm6clMCkdW9"),
        FreeVoice("Eric", "cjVigY5qzO86Huf0OWal"),
        FreeVoice("Bella", "hpp4J3VqNfWAUOO0d1Us"),
        FreeVoice("Chris", "iP95p4xoKVk53GoZ742B"),
        FreeVoice("Brian", "nPczCjzI2devNBz1zQrb"),
        FreeVoice("Daniel", "onwK4e9ZLuTAKqWW03F9"),
        FreeVoice("Lily", "pFZP5JQG7iQjIQuC4Bku"),
        FreeVoice("Adam", "pNInz6obpgDQGcFmaJgB"),
        FreeVoice("Bill", "pqHfZKP75CvOlQylNhV4")
    )

    /** The plain name of a shelf voice, or null when [id]
     *  is not on the free shelf. Pure. */
    fun freeVoiceName(id: String): String? =
        FREE_VOICES.firstOrNull { it.id == id }?.name

    /** True when [id] is one of the free shelf's voices.
     *  Pure. */
    fun isFreeVoice(id: String): Boolean = freeVoiceName(id) != null

    /** The synthesis model: ElevenLabs' low-latency flash
     *  form — a live call cannot wait on the full-quality
     *  model's render time. */
    const val MODEL_ID: String = "eleven_flash_v2_5"

    /** After a failure, ElevenLabs is not retried for this
     *  long in this process — a dead network must not tax
     *  every sentence of a call with a fresh timeout. */
    const val DOWN_WINDOW_MS: Long = 60_000L

    /** The longest single synthesis chunk (characters) —
     *  a sentence longer than this is split at a word
     *  boundary so no request carries a whole paragraph. */
    const val MAX_CHUNK_CHARS: Int = 320

    /** A chunk shorter than this is merged into the chunk
     *  before it — a call should not spend a round-trip on
     *  a word-or-two fragment. An ordinary short sentence
     *  stands as its own chunk. */
    const val MIN_CHUNK_CHARS: Int = 12

    /** The stored voice id, or Bella's when none stands.
     *  A blank stored id reads as the default. Pure. */
    fun voiceIdOf(stored: String?): String =
        stored?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_VOICE_ID

    /** The live voice id from settings. */
    fun voiceId(): String = voiceIdOf(
        try {
            NovaStore.settings().optString(VOICE_ID_KEY, "")
        } catch (e: Exception) {
            ""
        }
    )

    /** True when this build carries the ElevenLabs key. */
    fun keyBaked(): Boolean = try {
        NovaBakedKeys.hasBaked(SLOT)
    } catch (e: Exception) {
        false
    }

    /**
     * The one line the surfaces show for the speaking road
     * (the Providers tab's Voice section; the Settings Voice
     * page): ElevenLabs served from her Linux, named as what
     * it is, with the honest reason when it cannot serve.
     * Pure.
     */
    fun servingLine(keyBaked: Boolean, linuxSetUp: Boolean, voiceId: String): String = when {
        !keyBaked ->
            "She cannot speak aloud yet \u2014 the ElevenLabs key is not in this build. There is no other voice."
        !linuxSetUp ->
            "She cannot speak aloud yet \u2014 her voice stack is not set up in her Linux, and her ElevenLabs voice is served from there."
        else -> {
            val shelfName = freeVoiceName(voiceId)
            if (shelfName != null) {
                "She speaks with ElevenLabs \u2014 $shelfName, voice $voiceId, served from her Linux. That is her real voice, and her only voice."
            } else {
                "She speaks with ElevenLabs \u2014 voice $voiceId, served from her Linux. That is her real voice, and her only voice."
            }
        }
    }

    /**
     * Split [text] into sentence chunks for synthesis: a
     * cut after sentence-ending punctuation, fragments
     * under [MIN_CHUNK_CHARS] merged into the chunk before
     * them, and any run longer than [MAX_CHUNK_CHARS] split
     * at a word boundary. Order and wording are preserved —
     * joining the chunks with a space returns the text.
     * Pure.
     */
    fun sentenceChunks(text: String): List<String> {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return emptyList()
        val raw = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < clean.length) {
            val c = clean[i]
            if ((c == '.' || c == '!' || c == '?' || c == '…') &&
                (i == clean.length - 1 || clean[i + 1] == ' ')
            ) {
                raw.add(clean.substring(start, i + 1))
                start = i + 1
                while (start < clean.length && clean[start] == ' ') start++
                i = start
            } else {
                i++
            }
        }
        if (start < clean.length) raw.add(clean.substring(start))
        // Merge tiny fragments into the chunk before them.
        val merged = ArrayList<String>()
        for (piece in raw) {
            val p = piece.trim()
            if (p.isEmpty()) continue
            if (merged.isNotEmpty() && p.length < MIN_CHUNK_CHARS) {
                merged[merged.size - 1] = merged[merged.size - 1] + " " + p
            } else {
                merged.add(p)
            }
        }
        // Cap long chunks at a word boundary.
        val out = ArrayList<String>()
        for (piece in merged) {
            var rest = piece
            while (rest.length > MAX_CHUNK_CHARS) {
                var cut = rest.lastIndexOf(' ', MAX_CHUNK_CHARS)
                if (cut < MIN_CHUNK_CHARS) cut = MAX_CHUNK_CHARS
                out.add(rest.substring(0, cut).trim())
                rest = rest.substring(cut).trim()
            }
            if (rest.isNotEmpty()) out.add(rest)
        }
        return out
    }

    /** The synthesis speed for a stored speaking rate: the
     *  ElevenLabs speed dial's own range is 0.7–1.2, so the
     *  stored rate (0.5–2.0 for the phone engine) is clamped
     *  into it — her pace carries over, bounded by the
     *  service's own dial. Pure. */
    fun speedFor(stored: Double): Double = stored.coerceIn(0.7, 1.2)

    /** The request body for one chunk. Pure. */
    fun requestBody(text: String, storedSpeed: Double): String =
        JSONObject()
            .put("text", text)
            .put("model_id", MODEL_ID)
            .put(
                "voice_settings", JSONObject()
                    .put("stability", 0.5)
                    .put("similarity_boost", 0.75)
                    .put("speed", speedFor(storedSpeed))
            )
            .toString()

    /** The failure word for a synthesis attempt: the HTTP
     *  status when the service answered, the exception's
     *  name when the road itself failed. The word goes to
     *  her journal only — never spoken, never carrying the
     *  key. Pure. */
    fun failureWord(httpCode: Int?, error: Exception?): String = when {
        httpCode != null -> "HTTP $httpCode"
        error != null -> error.javaClass.simpleName + (error.message?.let { ": $it" } ?: "")
        else -> "no audio returned"
    }

    /** The retry discipline: after a failure at
     *  [lastFailMs], ElevenLabs is down until the window
     *  passes. Pure. */
    fun breakerOpen(lastFailMs: Long, nowMs: Long): Boolean =
        lastFailMs > 0L && nowMs - lastFailMs < DOWN_WINDOW_MS

    // ---------- the live leg (device) ----------

    @Volatile
    private var lastFailMs: Long = 0L

    /** The last ElevenLabs failure word, or null when the
     *  last attempt served (or none was made). Read by the
     *  speak door beside a fallback — the pair tells a dead
     *  real voice from a pick that never pointed here. */
    @Volatile
    var lastError: String? = null
        private set

    /** The transient per-job input file name in the stack
     *  dir — the key-delivery channel (see the file header). */
    const val JOB_IN_NAME: String = "eleven-in.json"

    /** The synthesis manifest file name in the stack dir:
     *  {files: [...], error: "..."} written by
     *  nova_eleven.py. */
    const val JOB_OUT_NAME: String = "eleven-out.json"

    /** Keep the Linux bridge current with the installed app's
     *  asset. An app update can change nova_eleven.py while the
     *  existing Linux home still has the previous copy. */
    private fun ensureLinuxBridgeCurrent(ctx: Context, dir: File): String? {
        return try {
            val bytes = ctx.assets.open("voice-stack/nova_eleven.py").use { it.readBytes() }
            val target = File(dir, "nova_eleven.py")
            if (target.isFile && target.readBytes().contentEquals(bytes)) {
                null
            } else {
                val pending = File(dir, "nova_eleven.py.tmp")
                pending.writeBytes(bytes)
                if (target.exists() && !target.delete()) {
                    pending.delete()
                    "the previous Linux bridge file could not be replaced"
                } else {
                    if (!pending.renameTo(target)) {
                        pending.copyTo(target, overwrite = true)
                        pending.delete()
                    }
                    if (!target.isFile || target.length() != bytes.size.toLong()) {
                        "the refreshed Linux bridge file did not verify"
                    } else null
                }
            }
        } catch (e: Exception) {
            "the current ElevenLabs bridge could not be staged in her Linux"
        }
    }

    /** The Linux leg's command (run from her Linux home).
     *  Stdlib-only script, so the system python3 serves. Pure. */
    fun elevenCommand(): String =
        "python3 nova-voice/nova_eleven.py nova-voice/$JOB_IN_NAME nova-voice/$JOB_OUT_NAME"

    /** The job JSON for one utterance: the key (transient —
     *  see the header; never logged, never journalled), the
     *  voice, the model, the clamped speed and ALL chunks.
     *  Pure apart from carrying the key value through. */
    fun jobJson(key: String, voiceId: String, storedSpeed: Double, chunks: List<String>): String {
        val arr = JSONArray()
        for (c in chunks) arr.put(c)
        return JSONObject()
            .put("api_key", key)
            .put("voice_id", voiceId)
            .put("model_id", MODEL_ID)
            .put("speed", speedFor(storedSpeed))
            .put("chunks", arr)
            .toString()
    }

    /** The manifest out of nova_eleven.py: (chunk file
     *  names in order, error word). A non-empty error, or no
     *  files, is a failed leg. Pure. */
    fun parseElevenOut(json: String?): Pair<List<String>, String?> {
        if (json.isNullOrBlank()) return emptyList<String>() to "the ElevenLabs leg wrote no result"
        val o = try {
            JSONObject(json)
        } catch (e: Exception) {
            return emptyList<String>() to "the ElevenLabs leg's result was unreadable"
        }
        val err = o.optString("error", "").trim()
        val files = ArrayList<String>()
        val arr = o.optJSONArray("files")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val n = arr.optString(i, "").trim()
                if (n.isNotEmpty()) files.add(n)
            }
        }
        return files to if (err.isEmpty()) null else err
    }

    /**
     * Speak [text] through ElevenLabs SERVED FROM HER
     * LINUX: one bridge job synthesizes every sentence
     * chunk (nova_eleven.py), then the returned MP3 chunks
     * play in order through the stack's rendered-file
     * player. True when the utterance played. False when
     * nothing could be synthesized or played — [lastError]
     * names why (no key in the build, her Linux not ready,
     * the job's own error word, playback failed) and the
     * breaker keeps the next utterance off a dead road for
     * the window. NO other voice substitutes, ever.
     */
    /** The sample line a Voices-tab sample speaks in one
     *  shelf voice (build 94, owner order 2026-11-28): the
     *  voice names itself, so the owner hears whose voice
     *  it is while it plays. Pure. */
    fun sampleLine(voice: FreeVoice): String =
        "This is ${voice.name} — this is how I sound."

    /** Speak [text] in the standing pick (the speaker's
     *  road, unchanged). */
    fun speak(ctx: Context, text: String): Boolean = speakRoad(ctx, text, voiceId())

    /** Speak [text] in ONE named voice — the Voices tab's
     *  sample road (build 94). The SAME road as [speak]:
     *  the same transient job file, the same nova_eleven.py
     *  leg, the same rendered-file player; only the job's
     *  voice id differs. The standing pick is NOT written —
     *  a sample never changes her voice. False (with
     *  [lastError] naming why) when the road cannot serve;
     *  no other voice substitutes, ever. */
    fun speakAs(ctx: Context, text: String, voice: String): Boolean =
        speakRoad(ctx, text, voiceIdOf(voice))

    /** BUILD 95: one wall hit on the speaker's own blocker
     *  (speaker-road-down), recorded at the road's failure
     *  exits below through the program seam — the speak
     *  road's failure is never only a journal word from this
     *  build on. Guarded by the seam itself. */
    private fun noteSpeakWall(reason: String) {
        NovaBlockerLog.programHit(
            "speaker-road-down", "speaker · elevenlabs road", reason,
            "speak", "nothing was spoken"
        )
    }

    private fun speakRoad(ctx: Context, text: String, voice: String): Boolean {
        // Build 94 (the speaker fix): the stop stamp this
        // utterance stands under. A stop anywhere bumps it
        // (NovaVoiceStack.stopPlayback); the checks below
        // abandon the utterance the moment it moves — the
        // chunk playing is stopped by the stop itself, and
        // no later chunk of THIS utterance may start, so no
        // orphan audio arrives after a stop. Abandoning for
        // a stop is not a failure: no journal failure word,
        // no breaker stamp, lastError untouched. (Freeze
        // vc186 composition: the stamp rides speakRoad, the
        // one body both speak and speakAs run — the fix and
        // the sample road share the discipline.)
        val stamp = NovaVoiceStack.playbackStamp()
        if (breakerOpen(lastFailMs, System.currentTimeMillis())) {
            if (lastError == null) lastError = "ElevenLabs is resting after a failure"
            noteSpeakWall("the ElevenLabs breaker is open after a failure")
            return false
        }
        val key = try {
            NovaBakedKeys.keyFor(SLOT)
        } catch (e: Exception) {
            ""
        }
        if (key.isEmpty()) {
            lastError = "the ElevenLabs key is not in this build"
            noteSpeakWall("the ElevenLabs key is not in this build")
            return false
        }
        val chunks = sentenceChunks(text)
        if (chunks.isEmpty()) return false
        val dir = NovaVoiceStack.stackDir(ctx) ?: run {
            lastError = "her Linux is not up, so her ElevenLabs voice cannot be served"
            noteSpeakWall("her Linux is not up, so the voice stack has no home")
            return false
        }
        val bridgeError = ensureLinuxBridgeCurrent(ctx, dir)
        if (bridgeError != null) {
            lastError = bridgeError
            noteSpeakWall(bridgeError)
            return false
        }
        val stored = try {
            NovaStore.settings().optDouble(NovaVoice.SPEED_KEY, NovaVoice.DEFAULT_SPEED)
        } catch (e: Exception) {
            NovaVoice.DEFAULT_SPEED
        }
        val inFile = File(dir, JOB_IN_NAME)
        val outFile = File(dir, JOB_OUT_NAME)
        try {
            outFile.delete()
        } catch (e: Exception) {
        }
        try {
            inFile.writeText(jobJson(key, voice, stored, chunks))
        } catch (e: Exception) {
            lastError = "the ElevenLabs job input could not be written in her Linux"
            noteSpeakWall("the ElevenLabs job input could not be written in her Linux")
            return false
        }
        // Each chunk has its own 60-second HTTP bound in the
        // Linux script, so the bridge poll must cover all chunks
        // in this one utterance rather than timing out after the
        // first few responses.
        val bridgeTimeoutMs = (chunks.size.toLong() * 65_000L + 20_000L)
            .coerceIn(180_000L, 600_000L)
        val log = NovaVoiceStack.runBridge(ctx, elevenCommand(), bridgeTimeoutMs)
        // The transient job file (it carried the key) dies
        // on this side too, whatever the job did with it.
        try {
            inFile.delete()
        } catch (e: Exception) {
        }
        if (log == null) {
            val linuxState = try { NovaLinux.currentState(ctx) } catch (e: Exception) { null }
            val stateWord = when (linuxState) {
                NovaLinuxCore.BuilderState.NOT_SET_UP -> "her Linux is not installed"
                NovaLinuxCore.BuilderState.SETTING_UP -> "her Linux is still setting up"
                NovaLinuxCore.BuilderState.SETUP_FAILED -> "her Linux failed its readiness check"
                NovaLinuxCore.BuilderState.NO_ANSWER -> "her Linux did not answer its readiness check"
                NovaLinuxCore.BuilderState.READY -> "the Linux voice job did not settle"
                else -> "her Linux could not run the voice job"
            }
            lastError = "$stateWord, so her ElevenLabs voice could not be served"
            lastFailMs = System.currentTimeMillis()
            journalFailure(lastError ?: "the Linux bridge did not settle")
            noteSpeakWall(lastError ?: "the Linux bridge did not settle")
            return false
        }
        val manifest = try {
            if (outFile.isFile) outFile.readText() else null
        } catch (e: Exception) {
            null
        }
        val (files, error) = parseElevenOut(manifest)
        if (error != null || files.isEmpty()) {
            lastError = error ?: "no audio returned"
            lastFailMs = System.currentTimeMillis()
            journalFailure(lastError ?: "no audio returned")
            noteSpeakWall(lastError ?: "no audio returned")
            return false
        }
        var played = 0
        for (name in files) {
            // Stopped while synthesizing or between chunks:
            // the rest of this utterance never plays.
            if (NovaVoiceStack.playbackStamp() != stamp) return played > 0
            val f = File(dir, name)
            if (!f.isFile || f.length() == 0L || !NovaVoiceStack.playRendered(f)) {
                // A stop landing mid-chunk also fails the
                // play (its latch was counted down) — that
                // is the stop landing, not a playback
                // failure, and is answered as one.
                if (NovaVoiceStack.playbackStamp() != stamp) return played > 0
                lastError = "playback failed"
                lastFailMs = System.currentTimeMillis()
                journalFailure("audio chunk ${played + 1} of ${files.size} could not be played on this phone")
                noteSpeakWall("audio chunk ${played + 1} of ${files.size} could not be played on this phone")
                return played > 0
            }
            played++
        }
        lastError = null
        return played > 0
    }

    /** The one journal line for a failed ElevenLabs leg —
     *  the failure word only, never the key, never the text. */
    private fun journalFailure(word: String) {
        try {
            NovaJournal.write(
                "voice", "speak-elevenlabs-failed",
                "ElevenLabs synthesis (served from her Linux) failed: $word. No other voice serves in its place."
            )
        } catch (e: Exception) { }
    }
}
