package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaBrains — the carried-over brain layer (owner 2026-11-15
 * 18:17 EST: brains exactly as shipped). Cloud providers behind
 * their shipped doors + the local fallback brain (see
 * NovaFallback). vc80 (T5): the OpenAI and Anthropic legs are
 * NEW in this build — the charter's keys page + provider picker
 * name five cloud brains (Gemini, OpenRouter, Abliteration,
 * OpenAI, Muse AI), and a picker row that cannot answer would
 * be a fake, so both providers got real send/stream legs below,
 * built on the incumbents' exact patterns (same key read via
 * NovaVault.plainKey(provider), same pick state, same error
 * surfacing). Per-side picks: this phone's pick lives in its
 * own settings and never leaks to the PC, nor the PC's here —
 * brain cards are the only crossing, under the §3.5 guards.
 */
object NovaBrains {
    data class ToolCall(val id: String, val name: String, val argsJson: String)

    /**
     * Who ACTUALLY answered a role-dispatched call (INV-070):
     * the role/tier it was dispatched as and the provider · model
     * that produced the reply — which is a later chain entry, not
     * the assignment's first entry, when the chain was walked.
     * Attached by the dispatch legs only; plain pick() calls and
     * provider legs leave it null.
     */
    data class Dispatch(
        val role: String, val tier: String,
        val provider: String, val model: String,
        val chainIndex: Int // 0 = the assignment itself; >0 = that step into its fallback chain
    )

    data class BrainReply(
        val text: String, val toolCalls: List<ToolCall>, val error: String?,
        val dispatch: Dispatch? = null,
        // vc106 Rider 2: the cached prompt tokens the provider's
        // usage reported for this reply (0 = none reported — no
        // usage object, or no cache hit in it). Only the router
        // legs read it, for the measured cache journal line.
        val cachedTokens: Int = 0
    )

    /**
     * vc92 Lane B2 (audit E-1, Blocker): the ONE text seam for
     * provider payloads. Android org.json's optString returns
     * the literal string "null" when a key holds a JSON null —
     * providers routinely send "reasoning": null / "text": null
     * on legs with no reasoning, and before this seam that
     * literal rode straight into the thinking sink and, on the
     * Google leg, into the ANSWER itself. [optText] treats a
     * JSON-null value, a missing key, and the literal "null"
     * alike: absent — the fallback. Every thought/answer read
     * in the legs below goes through here. Pure (org.json
     * only), so the fixture shares it.
     */
    fun optText(o: JSONObject, name: String, fallback: String = ""): String {
        if (o.isNull(name)) return fallback
        val v = o.optString(name, fallback)
        return if (v == "null") fallback else v
    }

    // vc130 (the router law build): "abliteration", "openai"
    // and "anthropic" LEAVE the registry entire — the owner's
    // order (2026-11-20 15:55 EST) is that those three
    // providers have no door, section, key or knowledge in
    // the tab, and the removal is one coordinated edit across
    // registry, dispatch, catalogue and docs. Their models
    // stay reachable through the OpenRouter door and the
    // router's seats, whose ids are OpenRouter ids.
    // vc212 (owner order 2026-12-01): "local" LEAVES the
    // registry with the local brain entire — the provider
    // no longer exists, so no pick, chain or dispatch can
    // name it; a stored "local" pick is normalised at the
    // pick() read seam to the standing default system.
    val PROVIDER_IDS = listOf("google", "openrouter", "opencode", "nova-router")
    // vc101: "nova-router" is deliberately NOT a cloud id —
    // chainFrom walks CLOUD_IDS, and the router must never be
    // walked from or into: a router call is terminal (its seat
    // answers, or one exact error surfaces), and no other
    // provider's chain may land on it.
    private val CLOUD_IDS = listOf("google", "openrouter", "opencode")

    // ---------- vc101: the Nova router ----------
    //
    // The router is hers and carries her name: one door, one
    // key (the vault's "nova-router" slot — its own slot, NOT
    // the peer "openrouter" provider's), one upstream route,
    // and a pinned seat per kind of work. The seat set is
    // code-pinned here (the localEntries precedent), never
    // read from a catalogue. A seat is never substituted for
    // a failed seat: the router legs below return one exact
    // error naming the seat and the provider's own error
    // text, and the turn's existing failure path takes it to
    // the local model, announced.

    /** The router's provider id — the choosable thing in the picker. */
    const val ROUTER_PROVIDER = "nova-router"

    /** The router's one upstream route (OpenAI-shape chat completions). */
    const val ROUTER_URL = "https://openrouter.ai/api/v1/chat/completions"

    /** The sections (the pick family, re-pointed at the
     *  tab build's freeze, owner 2026-11-22): the ONE model
     *  system's areas standing as sections of the
     *  OpenRouter page, each a chain of the owner-variable
     *  form (a primary + as many fallbacks as he wants), no
     *  slot provider-locked. The Phone area is REMOVED
     *  entire (rider 1 — he never ordered it; its label
     *  claimed the driving job that belongs to Hands
     *  alone). Phone-shaped rounds ride MAIN (see
     *  pickForRound); a stored Phone chain is retired by
     *  name in migrateToSections, never carried into
     *  another section. The CallShape.PHONE tool machinery
     *  is not this area and stands untouched.
     *  THE ROUTER DELETION (owner, 2026-11-25 23:11 EST —
     *  "Delete router… just have 1 model for everything
     *  except for video and voice and audio") removed the
     *  Code, Hands (AUTOMATION) and Image sections entire —
     *  the intent classifier and every seat choice went
     *  with them.
     *  THE ROUTER'S FINAL SHAPE (owner, 2026-11-27 02:50
     *  EST — "Delete the voice and hands and code out the
     *  router… it should be main, video, image"; precision
     *  the same minute: "Main does everything but video
     *  and image"; correction 02:57 EST — "Main, video,
     *  image, audio", "Thats for my videos"): the family
     *  is FOUR picks — MAIN · VIDEO · IMAGE · AUDIO. The
     *  deletions are only VOICE · CODE · HANDS. MAIN does
     *  everything but video, image and audio: chat, coding
     *  and debugging (the deleted Code pick's whole job
     *  passes to it), driving this phone, her background
     *  jobs, research and scheduled work all walk its one
     *  chain. VIDEO keeps its own pick and its seat
     *  exactly as it stands — a video job is picture +
     *  sound together (his clarification, 02:54 EST).
     *  IMAGE stands exactly as it stood in the shipped
     *  tree — seat, chain and road untouched; the router
     *  deletion's interval, when picture making walked
     *  the one chain and its stored chain was retired, is
     *  withdrawn. AUDIO stands as a pick, unset as it
     *  stood — it is the sound for his videos (narration,
     *  music, sound): when a video needs its sound made,
     *  the model in the Audio seat makes it; the seat is
     *  his to fill when he chooses. VOICE is deleted as a
     *  pick entire: her voice is ElevenLabs — her mouth,
     *  never a router lane — and the thinking behind a
     *  voice conversation is brain work that rides MAIN
     *  like everything else outside Video, Image and
     *  Audio. HANDS/AUTOMATION stays out, as it was.
     *  Stored chains under the deleted picks' keys are
     *  retired by name in migrateToMainPicks, never
     *  carried into another pick. */
    enum class Pick { MAIN, VIDEO, IMAGE, AUDIO }

    /** The call shapes — the tool-derivation enum (formerly
     *  the old router kind enum, renamed CallShape under nova1): it feeds ONLY
     *  the tool seat; it no longer picks a model. */
    enum class CallShape { TALK, PLANNING, WORKING, REASONING, PHONE, VOICE }

    /**
     * vc110: a turn's class — TALK (plain conversation) or
     * WORK (a turn that is work by origin). Latched once per
     * turn at runTurn's head and fed to [callShapeFor] on
     * every round; it decides only the tool-free rounds'
     * seat (talk seat vs planning seat) — escalation to the
     * working / phone / voice seats rides tool evidence in
     * the messages, exactly as shipped.
     */
    enum class TurnClass { TALK, WORK }

    // vc110: the classifier that latches a turn's class
    // lives with the turn object itself —
    // NovaTurnContext.turnClassFor. The brain layer receives
    // the latched class as a parameter; it does not read
    // turn origins.

    /**
     * The pure kind derivation (the fixture drives this):
     * a voice conversation stays on the voice seat for the
     * whole conversation; a round whose history already
     * carries phone automation runs on the phone seat; a
     * round whose history carries tool activity has
     * escalated and runs on the working seat; a tool-free
     * round runs on the talk seat (ERNIE 5.5 Flash) for a
     * TALK turn, and on the planning seat for a WORK turn —
     * a work turn's tool-free opening round is PLANNING,
     * as shipped (vc111 composition contract §4.1: the
     * tool-free round reads the turn's latched class,
     * carried on the one NovaTurnContext). Escalation is
     * sticky by construction: the message list only grows,
     * so once tool activity is in a turn's history the turn
     * never returns to TALK or PLANNING within that turn.
     * Explicit scoped
     * PLANNING calls (the roster legs, via withCallShape)
     * never pass through this derivation and still run the
     * planning seat. Explicit scoped REASONING calls (via
     * withCallShape) are nameable the same way and likewise
     * never pass through this derivation.
     *
     * The [deliberation] latch is the per-turn context's
     * work-side escalation state, set only by deterministic
     * code events — never by message-text guessing. In this
     * build nothing sets it yet: the debugging loop reasons
     * in deterministic code and runs outside chat turns, so
     * there is no dispatch to scope; the latch's first
     * setter arrives with a model-driven deliberation call.
     * It ranks below voice, phone
     * and tool-activity escalation and above the turn-class
     * default: REASONING is never a turn-head default.
     */
    fun callShapeFor(voiceConversation: Boolean, hasPhoneBatch: Boolean, hasToolActivity: Boolean, turnClass: TurnClass, deliberation: Boolean = false): CallShape = when {
        voiceConversation -> CallShape.VOICE
        hasPhoneBatch -> CallShape.PHONE
        hasToolActivity -> CallShape.WORKING
        deliberation -> CallShape.REASONING
        turnClass == TurnClass.TALK -> CallShape.TALK
        else -> CallShape.PLANNING
    }

    // ---------- ONE model system: the five sections (owner, 2026-11-22) ----------
    // nova1 is REMOVED entire (his word, 05:02 EST: "Remove
    // nova 1 and in open router add automation"), and the
    // five AREAS stand as SECTIONS of the one system on the
    // OpenRouter page (his word, 05:10 EST: "It should be
    // main, automation, voice, image video") — Main ·
    // Automation · Voice · Image · Video, each a chain of
    // the owner-variable form (a primary + as many fallbacks
    // as he wants; the Phone area stays removed, rider 1).
    // What is dead: nova1 entire, the separate picks TAB,
    // and the separate-system split. What stands: the
    // pick-family machinery below, re-pointed at sections —
    // the Pick enum IS the section family, its chains are
    // the sections' chains, and migrateToSections carries
    // the stored state over, by name.
    // (The router's final shape, owner 2026-11-27,
    // narrows the family to four picks — MAIN · VIDEO ·
    // IMAGE · AUDIO, Main doing everything but video,
    // image and audio; see the Pick enum's own note above
    // and migrateToMainPicks below.)

    /**
     * The one-system migration, once (the sectionsMigrated
     * flag) — the owner's orders at the tab build's freeze
     * (2026-11-22 05:02 + 05:10 EST), named in the freeze
     * report as following his nova1-removal word. Runs from
     * pick() and pickChain(), the read doors. The carry,
     * all of it journalled BY NAME, never silent:
     *  - the running system: a stored nova1 provider id
     *    becomes the one system (the sections serve).
     *  - the MAIN section takes nova1's Planning & Code
     *    chain WHOLE (his floor: fugu → sol → glm → ember →
     *    ernie → minimax on his phone) — its head is the ON
     *    model, its fallbacks stand as Main's fallbacks.
     *  - the AUTOMATION section takes nova1's Automation
     *    chain WHOLE at its full length (nemotron → ember →
     *    astra → sol → ernie → minimax on his phone),
     *    superseding the pick's own stored automation chain
     *    where the nova1 route stands.
     *  - a stored PHONE pick chain retires by name here too
     *    if rider 1's retirement has not already run.
     * Then the retired store ("nova1Routes") is removed.
     * Image / Video keep their stored chains and fills of
     * record; Voice keeps its stored chain too, EXCEPT a
     * stored chain equal to the old default fill, which is
     * re-headed to the new floor (GLM head — owner rider,
     * 2026-11-22 08:01 EST). The Gemini door, the
     * catalogues, the image roads and the local brain are
     * untouched.
     */
    fun migrateToSections() {
        try {
            val st = NovaStore.settings()
            if (st.optBoolean("sectionsMigrated", false)) return
            st.put("sectionsMigrated", true)
            fun readArr(obj: JSONObject?, key: String): List<String> {
                val arr = obj?.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).map { arr.optString(it, "") }.filter { it.isNotEmpty() }
            }
            val notes = mutableListOf<String>()
            if (st.optString("provider", "") == NOVA1_PROVIDER) {
                st.put("provider", ROUTER_PROVIDER)
                notes.add("nova1 was the running system; the one system — the sections on the OpenRouter page — runs now")
            }
            val picksObj = st.optJSONObject("sixPicks") ?: JSONObject()
            // Rider 1's retirement, if it has not already run:
            // the Phone pick's stored chain retires by name.
            if (!st.optBoolean("phonePickRetired", false)) {
                val phone = readArr(picksObj, "PHONE")
                if (phone.isNotEmpty()) {
                    picksObj.remove("PHONE")
                    st.put("sixPicks", picksObj)
                    notes.add("the phone pick is retired (your order — its chain, ${phone.joinToString(" → ")}, is not carried into any section)")
                }
                st.put("phonePickRetired", true)
            }
            val routes = st.optJSONObject("nova1Routes")
            val pcChain = readArr(routes, "PLANNING_CODE")
            val novaAutoChain = readArr(routes, "AUTOMATION")
            fun writeChain(key: String, ids: List<String>) {
                val arr = JSONArray()
                for (id in ids) arr.put(id)
                picksObj.put(key, arr)
            }
            if (pcChain.isNotEmpty()) {
                // Main's floor (owner riders, 2026-11-22,
                // pre-freeze: 07:46 EST — "Main is glm 5.3
                // flash": GLM heads the section; 07:49 EST —
                // Ember is Main's FIRST fallback, directly
                // behind GLM): the carried Planning & Code
                // chain follows whole behind those two, in
                // its existing order (Fugu Ultra drops to
                // second fallback; nothing removed).
                val mainChain = listOf("z-ai/glm-5.3-flash", "meta/muse-ember") +
                    pcChain.filter { it != "z-ai/glm-5.3-flash" && it != "meta/muse-ember" }
                writeChain("MAIN", mainChain)
                notes.add("the Main section is nova1's Planning & Code chain whole, headed by GLM 5.3 Flash with Ember as its first fallback (your orders, 2026-11-22): ${mainChain.joinToString(" → ")} — its head, ${pickSlotFriendly(mainChain.first())}, is the ON model")
            }
            if (novaAutoChain.isNotEmpty()) {
                // Hands' floor (owner riders, 2026-11-22,
                // pre-freeze: 07:42 EST headed the section
                // with GLM 5.3 Flash; SUPERSEDED 07:45 EST by
                // "Set hands automation to openai 6 astra"):
                // GPT-6.2 Astra heads the section, GLM 5.3
                // Flash is its first fallback, and the settled
                // automation chain follows whole, in its
                // existing order (neither head is duplicated
                // from the carried chain).
                val handsChain = listOf("openai/gpt-6.2-astra", "z-ai/glm-5.3-flash") +
                    novaAutoChain.filter { it != "openai/gpt-6.2-astra" && it != "z-ai/glm-5.3-flash" }
                writeChain("AUTOMATION", handsChain)
                notes.add("the Hands section is headed by GPT-6 Astra (your order, 2026-11-22), GLM 5.3 Flash as its first fallback, with nova1's Automation chain whole behind them at its full length: ${handsChain.joinToString(" → ")}")
            }
            // Voice's floor (owner rider, 2026-11-22 08:01
            // EST, pre-freeze): a stored Voice chain that IS
            // the old default fill (never owner-edited) is
            // re-headed to the new floor — GLM 5.3 Flash
            // heads Voice, ERNIE first fallback. An
            // owner-edited Voice chain stands untouched.
            val voiceStored = readArr(picksObj, "VOICE")
            val voiceOldFill = listOf(
                "baidu/ernie-5.5-flash-preview:free", "minimax/minimax-m3.1-flash",
                "xiaomi/mimo-v2.6-flash", "z-ai/glm-5.3-flash"
            )
            if (voiceStored == voiceOldFill) {
                // The Voice pick's floor of record (owner
                // rider, 2026-11-22 08:01 EST), inlined: the
                // Voice pick itself is deleted in the router's
                // final shape (owner, 2026-11-27 — her voice
                // is ElevenLabs, not a pick), and this standing
                // migration keeps its exact behavior on any
                // store that has not run it; the stored Voice
                // chain it writes here is retired by name in
                // migrateToMainPicks like every Voice chain.
                val voiceNew = listOf(
                    "z-ai/glm-5.3-flash", "baidu/ernie-5.5-flash-preview:free",
                    "minimax/minimax-m3.1-flash", "xiaomi/mimo-v2.6-flash"
                )
                writeChain("VOICE", voiceNew)
                notes.add("the Voice section is headed by GLM 5.3 Flash (your order, 2026-11-22): ${voiceNew.joinToString(" → ")}")
            }
            if (routes != null) {
                st.put("sixPicks", picksObj)
                st.remove("nova1Routes")
                notes.add("nova1 is removed entire — its tab, its routes, its system")
            }
            NovaStore.saveNow()
            if (notes.isNotEmpty()) {
                NovaJournal.write(
                    "brain", "systems",
                    "One model system now (your orders, 2026-11-22 — nova1 removed, the areas standing as sections): " +
                        notes.joinToString("; ") +
                        ". Each section lands on its own chain; a failure is surfaced plainly. (vc212: the local brain that once landed sections at the end is removed entire.)"
                )
            }
        } catch (e: Exception) {
            // The migration is store truth only — never fatal to a call.
        }
    }

    /**
     * The router's final-shape migration, once (the
     * mainPicksMigrated flag) — the owner's orders of
     * 2026-11-25 23:11 EST (the router deleted) and
     * 2026-11-27 02:50 EST (the final shape: "Delete the
     * voice and hands and code out the router… it should
     * be main, video, image" — "Main does everything but
     * video and image"). Runs from pick() and
     * pickChain(), the read doors, beside
     * migrateToSections, in that migration's house form —
     * journalled BY NAME, never silent:
     *  - the stored chains of the deleted picks — CODE,
     *    AUTOMATION (Hands) and VOICE — are removed from
     *    sixPicks BY NAME, each journalled with the chain
     *    it held. They are NOT carried into any standing
     *    pick: Main's chain is Main's chain, standing
     *    exactly as it stood (Ember at its head, his
     *    fallbacks in their order behind her).
     *  - MAIN, VIDEO, IMAGE and AUDIO chains are not
     *    touched: the Image pick stands exactly as it
     *    stood in the shipped tree (this migration never
     *    retires an Image chain — the router deletion's
     *    retirement of it is withdrawn), and the Audio
     *    pick stands unset as it stood.
     * (This migration supersedes the router deletion's
     * merge migration, which is removed with the shape it
     * served — it never shipped, so no live store carries
     * its flag; a store it ever touched in a fixture is
     * carried the rest of the way by this one. The router
     * fix's seat migration,
     * migrateRouterSeats, was removed with the router it
     * served: its one work — the Ember re-head of the
     * stored Main chain — ran on every live store under
     * its own flag, and the head stands in the fill and
     * the store seed besides.)
     * The migration runs once and never again, so a chain
     * he edits afterward stands exactly as he leaves it.
     */
    fun migrateToMainPicks() {
        try {
            val st = NovaStore.settings()
            if (st.optBoolean("mainPicksMigrated", false)) return
            st.put("mainPicksMigrated", true)
            val picks = st.optJSONObject("sixPicks")
            val notes = mutableListOf<String>()
            if (picks != null) {
                for (key in listOf("CODE", "AUTOMATION", "VOICE")) {
                    val arr = picks.optJSONArray(key) ?: continue
                    val ids = (0 until arr.length()).map { arr.optString(it, "") }.filter { it.isNotEmpty() }
                    picks.remove(key)
                    val name = when (key) {
                        "CODE" -> "the Code section"
                        "AUTOMATION" -> "the Hands section"
                        else -> "the Voice section"
                    }
                    notes.add(
                        if (ids.isEmpty()) "$name is removed — it stood unset, so no chain is lost"
                        else "$name is removed — its chain (${ids.joinToString(" → ")}) is retired with it, not carried into any standing pick"
                    )
                }
                if (notes.isNotEmpty()) st.put("sixPicks", picks)
            }
            NovaStore.saveNow()
            if (notes.isNotEmpty()) {
                NovaJournal.write(
                    "brain", "systems",
                    "Four picks now (your orders, 2026-11-25 and 2026-11-27): the router is deleted — no intent classification, no seat choice; the router carries Main, Video, Image and Audio in Settings › Providers API. Main does everything but video, image and audio — chat, coding and debugging, driving this phone, background work and research walk Main's chain — and Video, Image and Audio keep their own picks: a video job is picture and sound together, and Audio is the sound for your videos, its seat standing unset until you fill it. Her voice is ElevenLabs, not a pick. " +
                        notes.joinToString("; ") + "."
                )
            }
        } catch (e: Exception) {
            // The migration is store truth only — never fatal to a call.
        }
    }

    // ---------- the six picks: chain storage, slot semantics, migration ----------

    /** The ERNIE model's id — the free road whose 429 is the talk ceiling. */
    const val ERNIE_MODEL_ID = "baidu/ernie-5.5-flash-preview:free"

    /** The slots in every pick: one primary + exactly 3 fallbacks. */

    /** The owner's default fill for [pick] (owner, 2026-11-21; sixpick design §2). */
    fun pickDefaultChain(pick: Pick): List<String> = when (pick) {
        // Main's floor (owner riders, 2026-11-22, pre-freeze:
        // 07:46 EST — "Main is glm 5.3 flash": GLM 5.3 Flash
        // HEADS the section; 07:49 EST — Ember is Main's
        // FIRST fallback, directly behind GLM; the rest of
        // the previously settled fill follows whole, in its
        // existing order). The first-open SEED was split from
        // this head by the same 07:49 order: a fresh install
        // OPENS on Ember (NovaStore seeds sixPicks.MAIN
        // Ember-headed); this fill — the chain of record —
        // headed GLM.
        // SUPERSEDED at the head (the router fix, owner
        // 2026-11-24 18:09 EST — talking is Ember):
        // Ember HEADS the chain. The four fallbacks stand in
        // their existing order behind her (GLM first among
        // them); nothing is removed. Seed and fill agree
        // again — the 07:49 split is closed by the same
        // hand that opened it.
        // MAIN (the router's final shape, owner
        // 2026-11-27 02:50 EST): this chain is the chain
        // for everything but video, image and audio — chat,
        // coding and debugging, driving this phone,
        // background and scheduled work, and research all
        // walk it. Video, Image and Audio walk their own
        // picks. The chain itself is unchanged by the
        // order: Ember first, his fallbacks behind her —
        // the fallback road, not a routing.
        Pick.MAIN -> listOf(
            "meta/muse-ember", "z-ai/glm-5.3-flash", "minimax/minimax-m3.1-flash",
            "openai/gpt-6-sol", "baidu/ernie-5.5-flash-preview:free"
        )
        // The Image pick's fill of record (owner,
        // 2026-11-21/22): Recraft V4.1 Flash heads it, Muse
        // Image behind it, then MiniMax M3.1 Flash and
        // ERNIE 5.5 Flash — the roads picture making walks.
        // The pick stood merged into the one section under
        // the router deletion (2026-11-25) and stands as
        // its own pick again in the router's final shape
        // (owner, 2026-11-27).
        Pick.IMAGE -> listOf(
            NovaImage.IMAGE_ROAD_FIRST, NovaImage.IMAGE_ROAD_FALLBACK,
            "minimax/minimax-m3.1-flash", "baidu/ernie-5.5-flash-preview:free"
        )
        Pick.VIDEO -> listOf(
            // "Muse Video" — the owner's name for this pick's
            // primary. No such id exists in the tree's catalogue
            // or constants today (sixpick design §1.8, OPEN
            // ITEM): the pick is the standing slot for the video
            // pipeline, nothing dispatches on it yet, and the
            // id resolves only when a catalogue names it.
            "meta/muse-video", NovaImage.IMAGE_ROAD_FIRST,
            "minimax/minimax-m3.1-flash", "baidu/ernie-5.5-flash-preview:free"
        )
        // AUDIO (owner, 2026-11-22 05:19 EST): NO fill of
        // record — the section starts unset ("not set yet")
        // until he picks; a fill is never invented for it.
        // Its purpose (owner, 2026-11-27 02:57 EST: "Thats
        // for my videos"): the sound for his videos — when
        // a video needs its sound made (narration, music,
        // sound), the model he puts in this seat makes it.
        // The seat stands unset and untouched, his to fill
        // when he chooses.
        Pick.AUDIO -> emptyList()
    }

    /** The pick's display name, as the tab and the serving face speak it. */
    fun pickDisplayName(pick: Pick): String = when (pick) {
        Pick.MAIN -> "Main"
        Pick.VIDEO -> "Video"
        Pick.IMAGE -> "Image"
        Pick.AUDIO -> "Audio"
    }

    /** The pick's lower-case display name, for journal and error lines. */
    fun pickDisplayLower(pick: Pick): String = when (pick) {
        Pick.MAIN -> "main"
        Pick.VIDEO -> "video"
        Pick.IMAGE -> "image"
        Pick.AUDIO -> "audio"
    }

    /** The pick a role door walks (the router's final
     *  shape, owner 2026-11-27: every role walks MAIN —
     *  background roles rode AUTOMATION once, and the
     *  talk-back call's one-shot legs rode the Voice pick
     *  while it stood; with Voice deleted as a pick, the
     *  thinking behind a call is brain work and rides
     *  Main like everything else outside Video, Image
     *  and Audio. Her voice itself is ElevenLabs — her
     *  mouth, never
     *  a pick — so no role door names it). */
    fun pickForRole(role: String): Pick = Pick.MAIN

    /**
     * The pick a chat round walks (sixpick design §2.3, as
     * the router's final shape leaves it, owner
     * 2026-11-27): EVERY round rides MAIN — a voice
     * conversation's rounds included (her voice is
     * ElevenLabs, her mouth; the thinking behind the
     * conversation is brain work on Main), a
     * scheduled/queued origin included, where the
     * AUTOMATION section once stood, and phone work
     * included, where the Phone pick once stood. Video
     * and Image never come through this door: they walk
     * their own picks on their own roads. The parameters
     * stand because the call-shape evidence is unchanged
     * (the CallShape.PHONE tool machinery is not the
     * pick).
     */
    fun pickForRound(automationOrigin: Boolean, voiceConversation: Boolean, phoneShape: Boolean): Pick = Pick.MAIN

    /**
     * The ids the merged catalogue named the last time a
     * Context-carrying read built it this process
     * (mergedCatalog refreshes it — both provider halves, the
     * provider-agnostic rule of design §3). While the cache is
     * cold a slot id is given the benefit of the doubt.
     */
    @Volatile private var catalogueIdCache: Set<String> = emptySet()

    /** A slot id resolves when it IS a default-fill id of some pick or the merged catalogue names it. No slot is provider-locked: any provider's model may sit in any slot. */
    fun slotResolves(id: String): Boolean {
        if (Pick.values().any { id in pickDefaultChain(it) }) return true
        val cache = catalogueIdCache
        return cache.isEmpty() || slotModelOf(id) in cache || id in cache
    }

    /** nova1's provider id — RETIRED at the tab build's freeze (owner, 2026-11-22: nova1 removed entire). The constant stands only so migrateToSections can recognise a stored nova1 pick and carry it into the one system; nothing serves on it. */
    const val NOVA1_PROVIDER = "nova1-router"

    
    
    /** The active model-provider tab: this is independent of any
     * per-chat paired OpenCode session provider. */
    fun activeSystem(): String = when (pick().first) {
        "google" -> "gemini"
        "opencode" -> "opencode"
        else -> "openrouter"
    }

    // ---------- provider doors (owner's chooser riders, 2026-11-21) ----------
    // A slot value rides the OpenRouter door as it always has,
    // unless it carries the Gemini-door prefix: "gemini:" + the
    // bare Gemini model id rides the Gemini API door (Google's
    // own door, the baked Gemini key). The same model name can
    // stand under both doors — "google/gemini-x" on OpenRouter,
    // "gemini:gemini-x" on the Gemini door — and the stored
    // value itself says which door the slot rides.

    /** The Gemini API door's slot prefix over a bare Gemini model id. */
    const val GEMINI_DOOR_PREFIX = "gemini:"

    /** The door a stored slot value rides: "google" (the Gemini API door) or "openrouter". */
    fun slotDoorOf(value: String): String =
        if (value.startsWith(GEMINI_DOOR_PREFIX)) "google" else "openrouter"

    /** The model id a stored slot value names on its own door. */
    fun slotModelOf(value: String): String = value.removePrefix(GEMINI_DOOR_PREFIX)

    /** The stored slot value for a bare Gemini model id picked under the Gemini API door. */
    fun geminiDoorValue(bareId: String): String = GEMINI_DOOR_PREFIX + bareId

    /** The plain door name a slot value rides, for rows and lines. */
    fun slotDoorLabel(value: String): String =
        if (slotDoorOf(value) == "google") "Gemini API" else "OpenRouter"

    /** Whether a Gemini key is built into this build (the Gemini door can run). */
    fun geminiKeyPresent(): Boolean = NovaVault.plainKey("google").isNotEmpty()

    private val slotToldLock = Any()

    /** Once per pick per day: journal the unresolvable slot, so a bad id is told, not spammed. */
    private fun noteUnresolvableSlot(pick: Pick, id: String) {
        val today = java.time.LocalDate.now().toString()
        synchronized(slotToldLock) {
            val st = NovaStore.settings()
            val told = st.optJSONObject("sixPickTold") ?: JSONObject()
            if (told.optString(pick.name, "") == today) return
            told.put(pick.name, today)
            st.put("sixPickTold", told)
            NovaStore.saveNow()
        }
        NovaJournal.write(
            "brain", "picks",
            "One model in your ${pickDisplayLower(pick)} section — $id — isn't in the model list, so that slot is skipped in the walk until the id is fixed in Settings › Providers API. Your chain is saved, not erased."
        )
    }

    /**
     * vc216 §CHAIN-RESTORE (owner order, 2026-12-01 21:24 EST:
     * "Restore the full chain in the next build"): the pure
     * read decision behind [pickChain]. A stored chain stands
     * verbatim at any valid length — owner-variable (his word,
     * 2026-11-22 05:07 EST) — with ONE exception: a stored
     * MAIN chain standing at exactly one entry is treated as
     * COLLAPSED (his phone's seat dropdown showed a single
     * seat — the chain had fallen to one entry, leaving
     * nothing to pick and no fallback road) and the chain of
     * record, [pickDefaultChain] of MAIN, is served instead.
     * The repair lives in the read door, not the standing
     * migrations: those are run-once and flag-gated, so a fix
     * inside them could never fire on his phone, while the
     * read door both lands there and holds if a chain ever
     * collapses again. The store is not rewritten by a read;
     * the next standing write (a seat promotion, a Settings
     * save) persists the restored chain whole. VIDEO / IMAGE
     * / AUDIO are untouched, and a MAIN chain of 2+ entries
     * stands exactly as he left it.
     */
    fun chainForRead(pick: Pick, storedIds: List<String>): List<String> {
        val valid = storedIds.isNotEmpty() && storedIds.all { it.isNotEmpty() }
        if (!valid) return pickDefaultChain(pick)
        if (pick == Pick.MAIN && storedIds.size == 1) return pickDefaultChain(pick)
        return storedIds
    }

    /** The stored chain for [pick] when it stands (exactly 4 non-empty slots), else the default fill. */
    fun pickChain(pick: Pick): List<String> {
        return try {
            migrateToSections()
            migrateToMainPicks()
            val picks = NovaStore.settings().optJSONObject("sixPicks") ?: return pickDefaultChain(pick)
            val arr = picks.optJSONArray(pick.name) ?: return pickDefaultChain(pick)
            val ids = (0 until arr.length()).map { arr.optString(it, "") }
            // A section's chain is owner-variable (his word,
            // 2026-11-22 05:07 EST): the stored chain stands
            // at its full length, whatever it is; the default
            // fill serves only when nothing valid is stored.
            // vc216 §CHAIN-RESTORE: the one-entry MAIN collapse
            // is the single exception — see chainForRead.
            chainForRead(pick, ids)
        } catch (e: Exception) {
            pickDefaultChain(pick)
        }
    }

    /** One slot of [pick]'s chain (the tab rows read this). */
    fun pickSlot(pick: Pick, index: Int): String =
        pickChain(pick).getOrElse(index) { pickDefaultChain(pick).getOrElse(index) { "" } }

    /** Write a whole chain for [pick]; the stored chain is read back verbatim by [pickChain]. */
    fun setPickChain(pick: Pick, ids: List<String>) {
        val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }
        val st = NovaStore.settings()
        val picks = st.optJSONObject("sixPicks") ?: JSONObject()
        val arr = JSONArray()
        for (id in if (clean.isEmpty()) pickDefaultChain(pick) else clean) arr.put(id)
        picks.put(pick.name, arr)
        st.put("sixPicks", picks)
        NovaStore.saveNow()
        val (pp, mm) = pick()
        notifyPickChanged(pp, mm)
    }

    /** The tab's writer: materialise the chain, replace one slot, save. An empty id restores that slot's default fill. */
    fun setPickSlot(pick: Pick, index: Int, id: String) {
        val chain = pickChain(pick).toMutableList()
        if (index !in chain.indices) return
        val v = id.trim()
        chain[index] = if (v.isEmpty()) pickDefaultChain(pick).getOrElse(index) { chain[index] } else v
        setPickChain(pick, chain)
    }

    /** The section card's Delete writer (owner-variable chains, 2026-11-22 05:07 EST): remove one row — the next fallback stands as primary when the head goes. A chain never empties: its last row cannot be deleted. */
    fun removePickSlot(pick: Pick, index: Int) {
        val chain = pickChain(pick).toMutableList()
        if (chain.size <= 1 || index !in chain.indices) return
        chain.removeAt(index)
        setPickChain(pick, chain)
    }

    /** The section card's "+ Add a fallback" writer: append one model at the chain's end — as many as he wants. */
    fun addPickSlot(pick: Pick, id: String) {
        val v = id.trim()
        if (v.isEmpty()) return
        setPickChain(pick, pickChain(pick) + v)
    }

    /** vc215 §STEPS-VSCODE (the seat line's dropdown): the
     *  chain with [chosenId] promoted to its head — slot 0 is
     *  the ON model, so promoting a seat IS selecting it; the
     *  rest keep their order as her fallbacks. Pure: the
     *  composer seat dropdown reads pickChain, promotes
     *  through this seam, and writes back through
     *  [setPickChain] — the standing write door, no second
     *  pick machinery. An id not in the chain returns the
     *  chain unchanged. */
    fun promotedChain(chain: List<String>, chosenId: String): List<String> {
        if (chosenId !in chain) return chain
        return listOf(chosenId) + chain.filter { it != chosenId }
    }

    /** The walk's slots for [pick]: (slot index, model id) pairs with unresolvable slots skipped (told once per pick per day, kept in the store). */
    fun pickWalkSlots(pick: Pick): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        for ((idx, id) in pickChain(pick).withIndex()) {
            if (slotResolves(id)) out.add(idx to id) else noteUnresolvableSlot(pick, id)
        }
        return out
    }

    /** The shipped friendly name for a model id, or the id itself. */
    fun pickSlotFriendly(id: String): String = when (slotModelOf(id)) {
        "meta/muse-ember" -> "Ember"
        "openai/gpt-6-sol" -> "GPT-6 Sol"
        "baidu/ernie-5.5-flash-preview:free" -> "ERNIE 5.5 Flash"
        "minimax/minimax-m3.1-flash" -> "MiniMax M3.1 Flash"
        "xiaomi/mimo-v2.6-flash" -> "MiMo-V2.6-Flash"
        "z-ai/glm-5.3-flash" -> "GLM 5.3 Flash"
        NovaImage.IMAGE_ROAD_FIRST -> "Recraft V4.1 Flash"
        NovaImage.IMAGE_ROAD_FALLBACK -> "Muse Image"
        "meta/muse-video" -> "Muse Video"
        else -> id
    }

    /** A short nickname for a model id, for slot-naming lines. */
    fun pickSlotNick(id: String): String = when (slotModelOf(id)) {
        "meta/muse-ember" -> "Ember"
        "openai/gpt-6-sol" -> "Sol"
        "baidu/ernie-5.5-flash-preview:free" -> "ERNIE"
        "minimax/minimax-m3.1-flash" -> "MiniMax"
        "xiaomi/mimo-v2.6-flash" -> "MiMo"
        "z-ai/glm-5.3-flash" -> "GLM"
        NovaImage.IMAGE_ROAD_FIRST -> "Recraft"
        NovaImage.IMAGE_ROAD_FALLBACK -> "Muse Image"
        "meta/muse-video" -> "Muse Video"
        else -> id
    }

    /** The display name of the model a slot ACTUALLY runs: the shipped friendly name while a default fill serves, else the catalogue's name for the id (or the id itself). */
    fun pickSlotDisplay(ctx: Context, pick: Pick, index: Int): String {
        val id = pickSlot(pick, index)
        return if (id in pickDefaultChain(pick)) pickSlotFriendly(id)
        else displayName(ctx, slotDoorOf(id), slotModelOf(id))
    }

    /** The plain name of a slot, for the picks' exact error lines. */
    fun pickSlotName(pick: Pick, index: Int, model: String): String =
        "${pickDisplayLower(pick)} slot ${index + 1} (${pickSlotNick(model)})"

    // ---------- (the pre-sections migration legs stood here; migrateToSections above is the one-system carry) ----------

    
    
    

    // ---------- the sections' prompt face ----------

    
    


    
    // ---------- vc108 Leg 4: per-seat tool loading ----------
    //
    // Until this leg the 18 tool schemas rode WHOLE on every
    // call on every route and were re-sent on every round
    // (OpenAI form 22,066 chars ≈ 5,517 tokens per call, before
    // the fat trim below). Now the array is SELECTED per call:
    // each router seat sends its relevant tools + the universal
    // core, under a stated budget, exactly as Leg 1 put the
    // permanent context under a stated budget. Selection is a
    // filter at array assembly — the per-tool builders are
    // untouched, and executeTool's dispatch is untouched: every
    // one of the 34 names stays executable on every round; only
    // the ADVERTISING narrows. The safety valve in NovaChat
    // covers a reach for a known-but-unsent tool: the blind call
    // is never executed, and the full set rides the rest of the
    // turn (the fullSet argument here), so a turn never fails
    // for a missing tool. The seat is a per-round fact (it moves
    // as a turn works), so selection is computed at each request
    // from the same stash the seat model is read from — never
    // latched at turn start. Non-router direct routes narrow the
    // same way: the stash is set for every chat call, and the
    // model serving the call does not change — only the array
    // narrows. (LEG4-INSPECTION.md §2/§3 is the design of
    // record; Vc108ToolLoadingFixture pins it.)

    /**
     * The stated budget for the tools array on one call, in
     * OpenAI-form chars (the worst-case form; Gemini runs ~15%
     * smaller, Anthropic ~2% smaller, so a seat inside budget in
     * OA form is inside budget on every form). The valve's full
     * set is the single named exception, exactly as Leg 1's
     * fixed pool is its protected exception.
     *
     * vc118-A re-derivation (coordinator ruling, measured,
     * pre-freeze): the 14,000 figure was derived from the
     * pre-mail census (largest seat 12,842). vc118-A charters
     * six mail tools onto the WORKING seat; measured exactly,
     * WORKING = 17,223 OA chars with them. The budget is
     * re-derived to 17,500 on that measurement rather than
     * cutting chartered tools off the seat the design
     * assigned them to; every other seat stays at or under
     * ~14,712 (PHONE carries the design's named cut:
     * email_draft off PHONE).
     *
     * vc128 re-derivation (measured, pre-freeze, the same
     * precedent): vc128 charters the 26th tool,
     * edit_chat_message, onto the core (PLANNING + WORKING) and
     * explicitly onto PHONE, VOICE and LOCAL. Measured exactly
     * the fixture's way (oaToolsForSeat(seat, false).toString()
     * .length, host, this tree): the edit tool's OA form is
     * 1,533 chars; WORKING moves 17,228 -> 18,762, PHONE
     * 15,489 -> 17,023, PLANNING 13,333 -> 14,867, VOICE
     * 11,579 -> 13,113, LOCAL 2,487 -> 4,021, WORKER unchanged
     * at 10,413 (no edit tool, by design). WORKING at 18,762
     * passes the 17,500 figure by 1,262 — more than the edit
     * description's whole 670 chars, so no description trim
     * can fit it (the bare schema alone overflows). The budget
     * is therefore re-derived to 19,000 on the measured
     * maximum (18,762, rounded up to the next 500 exactly as
     * vc118-A rounded 17,223 -> 17,500) rather than cutting a
     * chartered tool off the seats the design assigned it to.
     * Both numbers stand here: measured 18,762, budget 19,000.
     *
     * vc129 re-derivation (measured, pre-freeze — the
     * §6.3 precedent followed exactly): the book tool
     * (11-operation enum, the largest single addition since
     * phone_batch) lands on PLANNING, WORKING, PHONE, VOICE
     * and LOCAL. Track D first measured with a spec-faithful
     * stub of §6.1's schema (2,111 OA chars; WORKING read
     * 19,340); the integration pass re-measured with the
     * SHIPPED schema compiled in (NovaBook.oaBookTool =
     * 1,627 OA chars, gBookTool = 1,109): WORKING = 18,856
     * OA chars, PHONE = 17,117, PLANNING = 14,961, VOICE =
     * 13,207, LOCAL = 4,115, WORKER unchanged at 10,413
     * (book absent, as designed), FULL = 26,684 over 26
     * tools. The budget is re-derived to 19,100 (max
     * measured seat + ~250, rounded to the nearest 50)
     * rather than trimming the tool off any seat — the
     * tool never leaves PLANNING. Fixture B12 pins it; the
     * stub record is in workers/track-d/REPORT.md.
     *
     * Track G completion (pre-freeze): the declaration was
     * widened to declare every argument NovaBookTool's
     * executor reads (op, name, company, deal, done,
     * action, dueAt, due, timeMin join the original twelve),
     * which took the book schema to 2,350 OA chars and
     * WORKING to 19,579 — over the line. Per §6.3's trim
     * order the book descriptions shortened first (schema
     * back to 1,853 OA chars, gBookTool 1,101), and the
     * final measured seats are: WORKING = 19,082 OA chars,
     * PHONE = 17,343, PLANNING = 15,187, VOICE = 13,433,
     * LOCAL = 4,341, WORKER unchanged at 10,413, FULL =
     * 26,910 over 26 tools. Every seat fits the standing
     * 19,100 — the constant does not move.
     *
     * vc129-freeze re-derivation (measured, pre-freeze, the
     * vc129 rule above — measured maximum + 250, rounded to
     * the nearest 50): the merged freeze tree carries both
     * lanes' tools — edit_chat_message 26th, book 27th and
     * last, 27 tools in all. Measured exactly the fixture's
     * way (oaToolsForSeat(seat, false).toString().length,
     * host, the merged build's classes, the fixtures'
     * org.json jar; Track D's Measure.kt harness): PLANNING
     * = 16,721, WORKING = 20,616, PHONE = 18,877, VOICE =
     * 14,967, LOCAL = 5,875, WORKER unchanged at 10,413
     * (neither new tool sits there, by design), FULL =
     * 28,444 over 27 tools (the valve latch's named
     * exception, over budget by design). Every merged seat
     * is exactly its vc118-A base plus both tools' OA forms
     * and their array commas where both sit (edit 1,533 + 1,
     * book 1,853 + 1): WORKING 17,228 + 1,534 + 1,854 =
     * 20,616 — the number both lanes' delta arithmetic
     * predicted independently. That maximum passes both
     * lanes' standing constants (19,000 / 19,100), so the
     * budget is re-derived on it: 20,616 + 250 = 20,866,
     * rounded to the nearest 50 = 20,850. Both numbers
     * stand here: measured 20,616, budget 20,850.
     *
     * vc118-B freeze re-derivation (measured, pre-freeze,
     * the same method): the seven connector tools enter the
     * PLANNING and WORKING seats while their connector is
     * connected (NovaConnectorTools' connected-only seat
     * inclusion). On this base the nothing-connected seats
     * stand at the vc125-freeze figures (WORKING 20,775);
     * the connected union adds 20,658 (the seven OA forms'
     * 20,651 + 7 array commas, the same delta measured on
     * both seats), so all-connected WORKING = 41,433
     * (measured exactly by Vc108ToolLoadingFixture on this
     * tree at freeze; the fixture's readout is the number
     * of record). The budget is re-derived on that maximum
     * (41,433 + 250 = 41,683, rounded to the nearest 50,
     * the vc129-freeze rule) rather than cutting chartered
     * tools off the seats the design assigned them to.
     * Both numbers stand here: measured 41,433,
     * budget 41,700.
     *
     * Chat-render freeze re-derivation (2026-11-22,
     * measured, pre-freeze, the same method): the TURN
     * GATE's mandated sentence (289 chars, the owner's
     * gate text) enters device_files's description — no
     * tool is added or cut — so all-connected WORKING =
     * 41,828 (measured exactly by
     * Vc108ToolLoadingFixture on this tree at freeze).
     * The budget is re-derived on that maximum
     * (41,828 + 250 = 42,078, rounded to the nearest 50,
     * the vc129-freeze rule). Both numbers stand here:
     * measured 41,828, budget 42,100.
     *
     * PHONE HANDS re-derivation (prepared lane,
     * 2026-11-21, on its 135 base): phone_hands joins the
     * PLANNING, WORKING, PHONE and VOICE seats and
     * phone_settings joins PLANNING and WORKING, growing
     * that base's all-connected WORKING maximum by 3,075
     * (41,433 → 44,508, budget 44,750 there).
     *
     * PHONE HANDS FREEZE re-derivation (2026-11-22,
     * measured, pre-freeze, the same method): the same
     * seat additions land on the chat-render base; the
     * fixture's readout on this tree is the number of
     * record — the all-connected WORKING maximum
     * measures 44,817 (the lane's 3,075 delta was
     * measured on its 135 base; on this base the growth
     * over the chat-render measured 41,828 is 2,989).
     * The budget is re-derived on that maximum
     * (measured + 250, rounded to the nearest 50, the
     * vc129-freeze rule: 44,817 + 250 = 45,067, rounded
     * 45,050) rather than cutting the chartered tools
     * off the seats the design assigned them to. Both
     * numbers stand here: measured 44,817, budget
     * 45,050.
     *
     * SELF-VIEW FREEZE re-derivation (2026-11-23,
     * measured, pre-freeze, the same method): self_view
     * joins TOOL_CORE — the core set every seat carries —
     * growing the all-connected WORKING maximum by 2,001
     * over build 59's shipped readout (45,012 -> 47,013,
     * the fixture's readout on this tree). The budget is
     * re-derived on that maximum (47,013 + 250 = 47,263,
     * rounded to the nearest 50, the vc129-freeze rule:
     * 47,250) rather than cutting the chartered tool off
     * the seats the design assigned it to. Both numbers
     * stand here: measured 47,013, budget 47,250.
     *
     * CLI-ANYTHING FREEZE re-derivation (2026-11-23,
     * measured, pre-freeze, the same method): cli_hub
     * joins TOOL_CORE — the core set every seat carries —
     * growing the all-connected WORKING maximum by 1,127
     * over build 60's shipped readout (47,013 -> 48,140,
     * the fixture's readout on this tree). The budget is
     * re-derived on that maximum (48,140 + 250 = 48,390,
     * rounded to the nearest 50, the vc129-freeze rule:
     * 48,400) rather than cutting the chartered tool off
     * the seats the design assigned it to. Both numbers
     * stand here: measured 48,140, budget 48,400.
     *
     * SNAGA FREEZE re-derivation (2026-11-23, measured,
     * pre-freeze, the same method): snaga_bridge joins
     * TOOL_CORE — the core set every seat carries —
     * growing the all-connected WORKING maximum by 2,473
     * over build 61's shipped readout (48,140 -> 50,613,
     * the fixture's readout on this tree). The budget is
     * re-derived on that maximum (50,613 + 250 = 50,863,
     * rounded to the nearest 50, the vc129-freeze rule:
     * 50,850) rather than cutting the chartered tool off
     * the seats the design assigned it to. Both numbers
     * stand here: measured 50,613, budget 50,850.
     *
     * FULL-APP FREEZE re-derivation (2026-11-23, measured,
     * pre-freeze, the same method): the merged tree's five
     * new tools land — rewrite_doc, build_project and
     * self_maintain join TOOL_CORE, self_drive joins
     * PLANNING/WORKING/VOICE, nova_update joins WORKING —
     * growing the all-connected WORKING maximum by 8,049
     * over build 63's shipped readout (50,613 -> 58,662,
     * the fixture's readout on this tree). The budget is
     * re-derived on that maximum (58,662 + 250 = 58,912,
     * rounded to the nearest 50, the vc129-freeze rule:
     * 58,900) rather than cutting the chartered tools off
     * the seats the design assigned them to. Both numbers
     * stand here: measured 58,662, budget 58,900.
     * BUILD 68 (vc160) FREEZE RE-PIN (2026-11-24, pre-freeze;
     * parent sign-off SO-2 in ~/workspace/nova-slot65/SIGN-OFFS.md):
     * browser_job (Slot 65) joins PLANNING/WORKING, growing the
     * all-connected WORKING maximum to 59,765 (the Slot 65 lane's
     * Vc108 readout on the merged base). Re-derived by the same
     * vc129 rule: 59,765 + 250 = 60,015, rounded to the nearest
     * 50 = 60,000. Both numbers stand here: measured 59,765,
     * budget 60,000 (58,900 superseded).
     * BUILD 73 (vc165) FREEZE RE-PIN (2026-11-25, pre-bake;
     * parent sign-off SO-165-1 in
     * ~/workspace/nova-vc165/SIGN-OFFS-SO-165.md): GitHub full
     * power (set 4 of the combined build) grows the
     * all-connected WORKING maximum to 61,191 (the vc165
     * freeze's Vc108 readout on the merged tree). Re-derived
     * by the same vc129 rule: 61,191 + 250 = 61,441, rounded
     * to the nearest 50 = 61,450. Both numbers stand here:
     * measured 61,191, budget 61,450 (60,000 superseded).
     * BUILD 101 (vc193) FREEZE RE-PIN (2026-11-29; parent
     * authorization — BLOCKER 2 grant of record in
     * ~/workspace/nova-vc193/FREEZE-REPORT.md): Lane C's two
     * tools (build_app, verify_signed_app) join TOOL_CORE,
     * growing the all-connected WORKING maximum to 64,624
     * (the vc193 freeze's Vc108 readout on the merged tree).
     * Re-derived by the same vc129 rule: 64,624 + 250 =
     * 64,874, rounded to the nearest 50 = 64,850. The parent
     * resolves the budget by re-derivation, NOT by trimming
     * tool descriptions. Both numbers stand here: measured
     * 64,624, budget 64,850 (61,450 superseded).
     * BUILD 102 (vc194) FREEZE RE-PIN (2026-11-29; parent
     * grant in the vc194 freeze packet — RP-A-6): Lane A's
     * five tools (invoke_subagent, define_subagent,
     * manage_subagents, swarm, run_workflow) join PLANNING
     * and WORKING, growing the all-connected WORKING maximum
     * to 68,489 (this freeze's Vc108 readout on the merged
     * tree, measured fresh — the lane's own-base readout
     * of 65,232 does not carry over). Re-derived by the same
     * vc129 rule: 68,489 + 250 = 68,739, rounded to the
     * nearest 50 = 68,750. Both numbers stand here: measured
     * 68,489, budget 68,750 (64,850 superseded).
     * BUILD 103 (vc195) FREEZE RE-PIN (2026-11-29; parent
     * grant in the vc195 freeze packet — RP-B-6): Lane B's
     * four tools (call_mcp_tool, read_resource, list_resources,
     * search_marketplace) join PLANNING and WORKING, growing
     * the all-connected WORKING maximum to 71,274 (this
     * freeze's Vc108 readout on the merged tree, measured
     * fresh — the lane's own-base readout of 64,152 does not
     * carry over). Re-derived by the same vc129 rule:
     * 71,274 + 250 = 71,524, rounded to the nearest 50 =
     * 71,500. Both numbers stand here: measured 71,274,
     * budget 71,500 (68,750 superseded).
     * BUILD 104 (vc196) FREEZE RE-PIN (2026-11-29; parent
     * grant in the vc196 freeze packet — RP-104-3): Lane G's
     * self_evolve joins TOOL_CORE, PLANNING and WORKING,
     * growing the all-connected WORKING maximum to 73,104
     * (this freeze's Vc108 readout on the merged tree,
     * measured fresh — the lane's own-base readout of 63,197
     * does not carry over). Re-derived by the same vc129
     * rule: 73,104 + 250 = 73,354, rounded to the nearest
     * 50 = 73,350. Both numbers stand here: measured 73,104,
     * budget 73,350 (71,500 superseded).
     * vc206 (Section C) FREEZE RE-PIN (2026-11-30 —
     * RP-206-C6): the eight new connector tools (gmail,
     * gcal, gdrive, youtube, x, linkedin, slack, notion)
     * join the connector block; with ALL FIFTEEN connector
     * tools connected through the fixture seam (the
     * all-connected worst case this budget is derived on),
     * the WORKING maximum grows to 92,485 (this freeze's
     * Vc108 readout on the merged tree, measured fresh).
     * Re-derived by the same vc129 rule: 92,485 + 250 =
     * 92,735, rounded to the nearest 50 = 92,750. The
     * parent resolves the budget by re-derivation, NOT by
     * trimming tool descriptions. Both numbers stand here:
     * measured 92,485, budget 92,750 (82,300 superseded —
     * its own derivation, measured 82,032 on the
     * seven-connector seam of the build-109 freeze, stands
     * in that freeze's record).
     * vc209 FREEZE RE-PIN (2026-11-30 — RP-209-1): the
     * build_app tool description and its two stamp
     * parameter descriptions grow to name the hers mode
     * (Section 1 — her key, full pipeline); the measured
     * all-connected WORKING maximum grows to 92,993 (this
     * freeze's Vc108 readout). Re-derived by the same
     * vc129 rule: 92,993 + 250 = 93,243, rounded to the
     * nearest 50 = 93,250. Both numbers stand here:
     * measured 92,993, budget 93,250 (92,750 superseded).
     * vc210 AMENDMENT RE-PIN (2026-11-30 — RP-210G-2,
     * owner's order: the Google doors out): the three
     * Google connector tools (gmail, gcal, gdrive) leave
     * the census whole — door, tool, commands, client
     * surface — and the measured all-connected WORKING
     * maximum falls to 89,020 (the amendment freeze's
     * Vc108 readout; delta vs vc209's 92,993 is exactly
     * 3,973, the three tools' working-seat forms).
     * Re-derived by the same vc129 rule: 89,020 + 250 =
     * 89,270, rounded to the nearest 50 = 89,250. Both
     * numbers stand here: measured 89,020, budget 89,250
     * (93,250 superseded).
     *
     * vc211 §F re-derivation (RP-211-4, 2026-11-30): the
     * diff tool joins TOOL_CORE (its OA form measured on
     * host at 725 chars) and the shell tool's OA form
     * grows by its cwd arg (1,709 → 1,989, +280, measured
     * on host against the merged-118 classes) — the
     * all-connected WORKING maximum moves 89,020 → 90,025.
     * Re-derived by the same vc129 rule: 90,025 + 250 =
     * 90,275, rounded to the nearest 50 = 90,300 (the tie
     * rounds up, so the +250 slack stands whole). Both
     * numbers stand here: measured 90,025, budget 90,300
     * (89,250 superseded).
     *
     * vc211 §J + §F-REVISED re-derivation (RP-211-10,
     * 2026-11-30): the marketing tool is OUT whole (its OA
     * form measured on host at 6,337 chars) and §F is
     * revised back out (the diff tool's 725 and the shell
     * cwd arg's 280 leave with it) — the all-connected
     * WORKING maximum moves 90,025 → 82,683. Re-derived
     * by the same vc129 rule: 82,683 + 250 = 82,933,
     * rounded to the nearest 50 = 82,950. Both numbers
     * stand here: measured 82,683, budget 82,950 (90,300
     * superseded).
     *
     * vc218 §ENGINE-WIRING re-derivation (2026-12-02): the
     * engines door joins the roster (64 tools) and rides
     * the PLANNING + WORKING seats — the all-connected
     * WORKING maximum moves 82,683 → 83,798 (measured on
     * host by Vc108ToolLoadingFixture's INFO line against
     * the freeze build). Re-derived by the same vc129
     * rule: 83,798 + 250 = 84,048, rounded to the nearest
     * 50 = 84,050. Both numbers stand here: measured
     * 83,798, budget 84,050 (82,950 superseded).
     */
    const val TOOLS_BUDGET_CHARS = 84_050

    /** The seats tool selection knows: the four router seats, plus WORKER (the roster worker loop's named read-only set). (vc212: LOCAL — the on-device brain's text-call seat — leaves with the local brain; its only live consumer was localToolDeclarations.) */
    enum class ToolSeat { PLANNING, WORKING, PHONE, VOICE, WORKER }

    /** The tool seat a call shape sends. */
    fun toolSeatFor(kind: CallShape): ToolSeat = when (kind) {
        CallShape.TALK -> ToolSeat.PLANNING
        CallShape.PLANNING -> ToolSeat.PLANNING
        CallShape.WORKING -> ToolSeat.WORKING
        // REASONING is deliberation-first: the PLANNING set
        // (the universal core plus the shipped valve, which
        // reaches any tool by name) is its tool seat, while
        // execution as a turn's centre is WORKING's; a real
        // tool reach escalates the turn to WORKING anyway,
        // and the PLANNING set's measured size keeps the
        // seat inside the tools budget.
        CallShape.REASONING -> ToolSeat.PLANNING
        CallShape.PHONE -> ToolSeat.PHONE
        CallShape.VOICE -> ToolSeat.VOICE
    }

    /**
     * Every model-facing tool name, in the shipped array order.
     * Promoted from the unknown-tool refusal's prose list (the
     * inspection's valve design): the valve splits a call's name
     * against THIS set — in it but unsent is the valve's case;
     * outside it is a hallucinated or removed name and keeps the
     * plain refusal.
     */
    val ALL_TOOL_NAMES: List<String> = listOf(
        "download_file", "phone_batch", "shell", "sandbox_test", "nova_calendar", "nova_tabs",
        "skill_shelf", "messenger", "sms", "call_phone", "contacts",
        "device_calendar", "notifications", "phone_settings", "apps",
        "device_files", "web_fetch", "web_search", "speak", "generate_image",
        "email_list", "email_read", "email_search", "email_send", "email_reply", "email_draft",
        "edit_chat_message",
        // vc129 §6.1: "book" appended at the END — the shipped
        // order of the existing 25 names is untouched.
        "book",
        // vc118-B (Track C0): the connector block — one
        // operation-enum tool per connector (track-d §2.3).
        // Messenger gains NO tool (driving-only; the shipped
        // "messenger" tool is its surface; "messenger_api"
        // stays reserved, unused).
        "github", "plaid", "spotify", "dropbox", "zoom", "instagram", "facebook",
        // vc206 (Section C): the new connector tools at the
        // tail, in NovaConnectorTools.CONNECTOR_TOOLS order
        // (tiktok/whatsapp are driving doors — no tool).
        // vc210 AMENDMENT (2026-11-30, owner's order): the
        // three Google tools (gmail, gcal, gdrive) are OUT
        // with their doors — five stand.
        "youtube", "x", "linkedin", "slack", "notion",
        // PHONE HANDS (2026-11-21): the general driving tool,
        // appended at the END — the shipped order of the
        // existing 34 names is untouched (the book precedent,
        // vc129 §6.1). 35 tools in all.
        "phone_hands",
        // SELF-VIEW (self-view lane, 2026-11-23): her eyes
        // turned at her own window — appended at the END, the
        // shipped order of the existing 35 names untouched
        // (the phone_hands precedent). 36 tools in all.
        "self_view",
        // CLI-ANYTHING (build 61 freeze, 2026-11-23): the
        // CLI-Hub door — appended at the END, the shipped
        // order of the existing 36 names untouched (the
        // self_view precedent). 37 tools in all.
        "cli_hub",
        // SNAGA (build 63 freeze, 2026-11-23): the
        // runtime-tool-creation bridge — appended at the
        // END, the shipped order of the existing 37 names
        // untouched (the cli_hub precedent). 38 tools in all.
        "snaga_bridge",
        // DOC-REWRITE (build 65 freeze, 2026-11-23): the
        // rewrite_doc door — appended at the END, the shipped
        // order of the existing 38 names untouched (the
        // snaga_bridge precedent). Its final census position
        // is set by the merged landing order.
        "rewrite_doc",
        // SELF-DRIVE (build 65 freeze, 2026-11-23): self_drive
        // appended after rewrite_doc per the merged landing
        // order — the shipped order of the existing names is
        // untouched.
        "self_drive",
        // APP-BUILD (build 65 freeze, 2026-11-23): the
        // build_project tool — appended after self_drive per
        // the merged landing order.
        "build_project",
        // SELF-MAINTENANCE (build 65 freeze, 2026-11-23):
        // the self_maintain tool — appended after
        // build_project per the merged landing order.
        "self_maintain",
        // DEFECT 9 (build 65 freeze, 2026-11-23): her own
        // update road — appended after self_maintain per
        // the merged landing order.
        "nova_update",
        // SLOT 65 (browser job class, built 2026-11-24 on the
        // frozen 159 base, merge-ready): browser_job appended
        // at the END — the shipped order of the existing 43
        // names untouched (the standing append rule).
        "browser_job",
        // FULL APK ROAD (Lane C, 2026-11-29): build_app +
        // verify_signed_app appended at the END — the shipped
        // order of the existing names untouched (the standing
        // append rule).
        "build_app",
        "verify_signed_app",
        // SISTER SET Lane A (2026-11-29): sub-agents +
        // workflows — invoke_subagent, define_subagent,
        // manage_subagents, swarm, run_workflow appended at
        // the END in that order, the shipped order of the
        // existing names untouched (the standing append
        // rule). 51 tools in all on this tree (46 + 5).
        "invoke_subagent", "define_subagent", "manage_subagents", "swarm", "run_workflow",
        // SISTER SET Lane B (owner word 2026-11-29): her MCP
        // client (call_mcp_tool / read_resource /
        // list_resources) and her marketplace search
        // (search_marketplace) — appended at the END, the
        // shipped order of the existing 44 names untouched
        // (the standing append rule). 55 tools in all on
        // this tree (51 + 4).
        "call_mcp_tool", "read_resource", "list_resources", "search_marketplace",
        // SELF-EVOLUTION (Level 5, owner order 2026-11-29):
        // the self_evolve door — appended at the END, the
        // shipped order of the existing names untouched
        // (the standing append rule). 56 tools in all on
        // this tree (55 + 1).
        "self_evolve",
        // LEVEL 5 Lane F (build 107 freeze, 2026-11-30): the
        // adversarial swarm gate + the shared consciousness
        // bus — appended at the END in that order, the shipped
        // order of the existing names untouched (the standing
        // append rule). 58 tools in all on this tree (56 + 2).
        "adversarial_verify", "bus_sync"
        // vc211 §J + §F-REVISED (owner orders, 2026-11-30
        // 20:57 + 21:00 EST): the marketing tool is OUT
        // whole (RP-211-8) and the diff_files tool added by
        // §F is OUT as a duplication of her standing shell +
        // diff roads (RP-211-9) — the roster's tail returns
        // to bus_sync. 63 tools in all on this tree.
        ,
        // vc218 §ENGINE-WIRING (F1, owner word 2026-12-02
        // 07:30 EST): the engines door — appended at the END,
        // the shipped order of the existing 63 names untouched
        // (the standing append rule). 64 tools in all on this
        // tree (63 + 1).
        "engines"
    )

    /** The shell tool's call aliases (executeTool's dispatch spells them): they resolve to "shell" for sent-set membership, so an alias never false-fires the valve on a seat carrying shell. */
    val SHELL_TOOL_ALIASES: Set<String> = setOf("bash", "exec", "linuxRunCommand")

    /** A call name with its alias resolved: the shell aliases read as "shell"; every other name reads as itself. */
    fun resolveToolName(name: String): String = if (name in SHELL_TOOL_ALIASES) "shell" else name

    /**
     * The universal core every chat seat carries: web (search +
     * fetch — retrieval is seat-independent), files (device_files'
     * search action IS the retrieval door), shell (her workshop
     * door) and speak (under the amended voice boundary a
     * speak call latches nothing — vc111; it is core because
     * talk-back is a chat act, not for seat mechanics). phone_batch
     * is NOT core: it is the PHONE seat's defining evidence, and
     * carrying it everywhere would pay its schema on planning and
     * voice turns that have not started automating. vc128 adds
     * edit_chat_message to the core: changing what's inside the
     * chat is a chat act, seat-independent like speak — every
     * seat he can talk to must be able to obey the instruction
     * in-round (design §5.6).
     */
    // vc129 §6.2: "book" joins the core — the book is kept
    // from plain chat ("log that call" is a plain-chat
    // sentence), so it rides every core-carrying seat
    // (PLANNING and WORKING by construction below); the tool
    // NEVER leaves PLANNING.
    // SELF-VIEW (self-view lane, 2026-11-23): "self_view" joins
    // the core on the edit_chat_message rationale (vc128) —
    // looking at her own face and changing her own settings
    // are chat acts, seat-independent: every seat he can talk
    // to must be able to look at herself when he asks what she
    // looks like, in-round.
    // CLI-ANYTHING (build 61 freeze): "cli_hub" joins the
    // core — the hub is her workshop's second door (driving
    // real software by name instead of by hand), so it rides
    // exactly the seats the core rides (PLANNING and WORKING
    // by construction below) and no other seat pays for it;
    // the valve covers a reach from any other seat (design
    // §5.4 of the CLI-Anything lane).
    // SNAGA (build 63 freeze): "snaga_bridge" joins the
    // core on the same rationale — the bridge is her
    // workshop's third door (when no shipped tool fits she
    // writes the missing one), a work act that belongs to
    // the deciding and working rounds, so it rides exactly
    // the seats the core rides (PLANNING and WORKING by
    // construction below); the valve covers a reach from
    // any other seat (DESIGN-Q3's seam: the bridge is a
    // normal shipped tool living with her other tools).
    private val TOOL_CORE: Set<String> = setOf("sandbox_test", "web_search", "web_fetch", "shell", "device_files", "speak", "edit_chat_message", "book", "self_view", "cli_hub", "snaga_bridge", "rewrite_doc", "build_project", "self_maintain", "build_app", "verify_signed_app", "self_evolve")

    /**
     * The tool names a seat sends. [fullSet] is the valve latch:
     * with it open, every seat sends all 34 for the rest of the
     * turn. Per-seat rationale is the inspection's §2.3: PLANNING
     * is the deciding round (filing, skill lookup, both calendars'
     * read side, contacts, notifications — acting phone tools are
     * second-step tools, reached next round on WORKING or through
     * the valve); WORKING is the workshop + the work-entangled
     * communication pair; PHONE is automation (its core drops
     * shell and web_fetch, named exceptions — no workshop in an
     * automation round, fetch is a reading tool, the valve covers
     * both); VOICE is a spoken conversation's plausible hands (the
     * workshop is out — the valve is the voice seat's workshop
     * door, pinned as such); LOCAL is sized to the small window
     * beside the local system prompt (the two tools the LFM3 gate
     * proved callable on-device, plus speak, plus book under
     * vc129 §6.2's named caveat; phone_batch is
     * deliberately absent — automation does not run on that
     * brain); WORKER is exactly the read-only subset
     * executeWorkerTool may execute, so a worker is never
     * advertised a tool whose call is a guaranteed gate refusal.
     */
    fun toolNamesForSeat(seat: ToolSeat, fullSet: Boolean): Set<String> {
        if (fullSet) return ALL_TOOL_NAMES.toSet()
        return when (seat) {
            // vc118-B (Track C0): PLANNING and WORKING also
            // carry the connector tools — but only the ones
            // whose doors are CONNECTED on this call (the
            // union lands AFTER the static set;
            // NovaConnectorTools.connectedToolNames is the
            // fail-safe live read). No other seat changes.
            ToolSeat.PLANNING -> TOOL_CORE + setOf(
                "nova_tabs", "skill_shelf", "nova_calendar", "contacts", "device_calendar", "notifications",
                "email_list", "email_read", "email_search",
                // PHONE HANDS (2026-11-21): the seat cure — her
                // phone reach rides the chat seats from this
                // build. Before it, phone_settings sat only on
                // PHONE + VOICE, and a plain-chat "turn off
                // Bluetooth" was answered "I can't from this
                // chat" because the tool was never sent.
                "phone_settings", "phone_hands",
                // self-drive build: she can be asked to drive
                // her own app from a deciding round too.
                "self_drive",
                // SLOT 65 (2026-11-24): the browser job class
                // rides the deciding seats beside self_drive.
                "browser_job",
                // SISTER SET Lane A (2026-11-29): sub-agents +
                // workflows ride the deciding seat — putting a
                // worker on a part, defining a shape and
                // starting a workflow are deciding acts; the
                // workers themselves run on the WORKER seat's
                // sealed read-only set, never on this one.
                "invoke_subagent", "define_subagent", "manage_subagents", "swarm", "run_workflow",
                // SISTER SET Lane B (2026-11-29): her MCP
                // client and marketplace search ride the
                // deciding seats — reaching a server she was
                // given, or searching for a tool, is a
                // deciding-round act like the browser job's.
                "call_mcp_tool", "read_resource", "list_resources", "search_marketplace",
                // LEVEL 5 Lane F (build 107 freeze, 2026-11-30):
                // the gate and the bus ride the deciding seat —
                // verifying a swarm's work and crossing to the
                // PC are deciding acts; workers run on the
                // sealed read-only set, never on this one.
                "adversarial_verify", "bus_sync",
                // vc218 §ENGINE-WIRING (F1): the engines door rides the deciding seats, as on the other seat above.
                "engines"
            ) + NovaConnectorTools.connectedToolNames()
            ToolSeat.WORKING -> TOOL_CORE + setOf(
                "download_file", "nova_update", "nova_calendar", "nova_tabs", "skill_shelf", "contacts", "notifications", "sms", "generate_image",
                "email_list", "email_read", "email_search", "email_send", "email_reply", "email_draft",
                // PHONE HANDS (2026-11-21): the seat cure, as
                // on PLANNING above.
                "phone_settings", "phone_hands",
                "self_drive",
                // SLOT 65 (2026-11-24): as on PLANNING above.
                "browser_job",
                // SISTER SET Lane A (2026-11-29): as on
                // PLANNING above.
                "invoke_subagent", "define_subagent", "manage_subagents", "swarm", "run_workflow",
                // SISTER SET Lane B (2026-11-29): as on
                // PLANNING above — her MCP client and
                // marketplace search ride the working seat.
                "call_mcp_tool", "read_resource", "list_resources", "search_marketplace",
                // LEVEL 5 Lane F (build 107 freeze, 2026-11-30):
                // as on PLANNING above.
                "adversarial_verify", "bus_sync",
                // vc218 §ENGINE-WIRING (F1): the engines door rides the deciding seats, as on the other seat above.
                "engines"
            ) + NovaConnectorTools.connectedToolNames()
            // vc118 Track B §2.4 named first cut, applied on the
            // Phase 2 measurement (see workers/track-m/REPORT.md):
            // email_draft is OFF the PHONE seat — the valve covers
            // the reach. The other five mail tools ride.
            ToolSeat.PHONE -> setOf(
                "web_search", "device_files", "speak", "edit_chat_message",
                "phone_batch", "phone_settings", "phone_hands", "apps", "notifications", "contacts", "sms", "call_phone", "device_calendar",
                "email_list", "email_read", "email_search", "email_send", "email_reply",
                // vc129 §6.2: PHONE carries book explicitly —
                // an automation round that files or reads the
                // book obeys in-round.
                "book"
            )
            ToolSeat.VOICE -> setOf(
                "speak", "web_search", "web_fetch", "nova_calendar", "device_calendar", "contacts",
                "call_phone", "sms", "notifications", "phone_settings", "phone_hands", "nova_tabs", "edit_chat_message",
                // self-drive build: a spoken "open the video tab
                // and…" lands in-session.
                "self_drive",
                "email_list", "email_read", "email_search",
                // vc129 §6.2: VOICE carries book explicitly —
                // a spoken "log that call with Maria" lands in
                // a voice session.
                "book"
            )
            // vc212: the LOCAL seat's set leaves with the
            // local brain (see the ToolSeat note above).
            ToolSeat.WORKER -> setOf(
                "contacts", "device_files", "device_calendar", "notifications", "sms", "messenger", "nova_calendar",
                "email_list", "email_read", "email_search"
            )
        }
    }

    /** A seat's tool names in the shipped array order (selection never reorders the array). */
    fun orderedToolNamesForSeat(seat: ToolSeat, fullSet: Boolean): List<String> {
        val names = toolNamesForSeat(seat, fullSet)
        return ALL_TOOL_NAMES.filter { it in names }
    }

    /** One tool's OpenAI-form declaration by name, or null for a name outside the 34. */
    private fun oaToolFor(name: String): JSONObject? = when (name) {
        "download_file" -> toolOaDownload()
        "phone_batch" -> NovaChatDoors.toolOaBatch()
        "sandbox_test" -> toolOaSandbox()
        "shell" -> NovaChatDoors.toolOaShell()
        "nova_calendar" -> NovaChatDoors.toolOaCalendar()
        "nova_tabs" -> toolOaTabs()
        "engines" -> toolOaEngines()
        "skill_shelf" -> toolOaSkillShelf()
        "messenger" -> NovaMessenger.toolOaMessenger()
        "sms" -> NovaPhoneTools.toolOaSms()
        "call_phone" -> NovaPhoneTools.toolOaCallPhone()
        "contacts" -> NovaPhoneTools.toolOaContacts()
        "device_calendar" -> NovaPhoneTools.toolOaDeviceCalendar()
        "notifications" -> NovaPhoneTools.toolOaNotifications()
        "phone_settings" -> NovaPhoneTools.toolOaPhoneSettings()
        "phone_hands" -> NovaPhoneHands.toolOaPhoneHands()
        "apps" -> NovaPhoneTools.toolOaApps()
        "device_files" -> NovaPhoneTools.toolOaDeviceFiles()
        "web_fetch" -> NovaWeb.toolOaWebFetch()
        "web_search" -> NovaWeb.toolOaWebSearch()
        "speak" -> NovaVoiceStack.toolOaSpeak()
        "generate_image" -> NovaImage.toolOaGenerateImage()
        "email_list" -> NovaMail.toolOaEmailList()
        "email_read" -> NovaMail.toolOaEmailRead()
        "email_search" -> NovaMail.toolOaEmailSearch()
        "email_send" -> NovaMail.toolOaEmailSend()
        "email_reply" -> NovaMail.toolOaEmailReply()
        "email_draft" -> NovaMail.toolOaEmailDraft()
        "edit_chat_message" -> NovaChatEdit.toolOaEditChatMessage()
        // vc129 §6.1: the book tool's declaration lives in
        // NovaBook, beside its record seams.
        "book" -> NovaBook.oaBookTool()
        "github" -> NovaToolGithub.toolOaGithub()
        "plaid" -> NovaToolPlaid.toolOaPlaid()
        "spotify" -> NovaToolSpotify.toolOaSpotify()
        "dropbox" -> NovaToolDropbox.toolOaDropbox()
        "zoom" -> NovaToolZoom.toolOaZoom()
        "instagram" -> NovaInstagram.toolOaInstagram()
        "facebook" -> NovaFacebook.toolOaFacebook()
        // vc206 (Section C): the new connector tools (the
        // three Google tools removed by the vc210 amendment).
        "youtube" -> NovaToolYouTube.toolOaYouTube()
        "x" -> NovaToolX.toolOaX()
        "linkedin" -> NovaToolLinkedIn.toolOaLinkedIn()
        "slack" -> NovaToolSlack.toolOaSlack()
        "notion" -> NovaToolNotion.toolOaNotion()
        "self_view" -> NovaSelfView.toolOaSelfView()
        "cli_hub" -> NovaCliHub.oaCliHubTool()
        "snaga_bridge" -> NovaSnaga.oaSnagaTool()
        "rewrite_doc" -> NovaDocRewriteDoor.oaRewriteDocTool()
        "self_drive" -> NovaSelfDrive.oaSelfDriveTool()
        "browser_job" -> NovaBrowserJobTool.oaBrowserJobTool()
        // SISTER SET Lane A (2026-11-29): the sub-agent +
        // workflow declarations live in NovaSubAgents.
        "invoke_subagent" -> NovaSubAgents.oaInvokeTool()
        "define_subagent" -> NovaSubAgents.oaDefineTool()
        "manage_subagents" -> NovaSubAgents.oaManageTool()
        "swarm" -> NovaSubAgents.oaSwarmTool()
        "run_workflow" -> NovaSubAgents.oaWorkflowTool()
        "build_project" -> NovaChatDoors.toolOaBuildProject()
        "build_app" -> NovaChatDoors.toolOaBuildApp()
        "verify_signed_app" -> NovaChatDoors.toolOaVerifySignedApp()
        "self_maintain" -> NovaSelfMaintainDoor.oaSelfMaintainTool()
        "self_evolve" -> NovaSelfEvolveDoor.oaSelfEvolveTool()
        "nova_update" -> toolOaNovaUpdate()
        // SISTER SET Lane B (2026-11-29): the MCP client +
        // marketplace declarations live in their own files,
        // beside their runners (the book precedent, vc129 §6.1).
        "call_mcp_tool" -> NovaMcp.toolOaCallMcpTool()
        "read_resource" -> NovaMcp.toolOaReadResource()
        "list_resources" -> NovaMcp.toolOaListResources()
        "search_marketplace" -> NovaMarketplace.toolOaSearchMarketplace()
        // LEVEL 5 Lane F (build 107 freeze, 2026-11-30): the
        // gate + bus declarations live in NovaSwarmGate / NovaBus.
        "adversarial_verify" -> NovaSwarmGate.oaVerifyTool()
        "bus_sync" -> NovaBus.oaBusTool()
        // vc211 §J + §F-REVISED: the marketing + diff_files
        // declarations are OUT with their tools (RP-211-8/9).
        else -> null
    }

    /** One tool's Gemini-form declaration by name, or null for a name outside the 34. */
    private fun gToolFor(name: String): JSONObject? = when (name) {
        "download_file" -> toolGDownload()
        "phone_batch" -> NovaChatDoors.toolGBatch()
        "sandbox_test" -> toolGSandbox()
        "shell" -> NovaChatDoors.toolGShell()
        "nova_calendar" -> NovaChatDoors.toolGCalendar()
        "nova_tabs" -> toolGTabs()
        "engines" -> toolGEngines()
        "skill_shelf" -> toolGSkillShelf()
        "messenger" -> NovaMessenger.toolGMessenger()
        "sms" -> NovaPhoneTools.toolGSms()
        "call_phone" -> NovaPhoneTools.toolGCallPhone()
        "contacts" -> NovaPhoneTools.toolGContacts()
        "device_calendar" -> NovaPhoneTools.toolGDeviceCalendar()
        "notifications" -> NovaPhoneTools.toolGNotifications()
        "phone_settings" -> NovaPhoneTools.toolGPhoneSettings()
        "phone_hands" -> NovaPhoneHands.toolGPhoneHands()
        "apps" -> NovaPhoneTools.toolGApps()
        "device_files" -> NovaPhoneTools.toolGDeviceFiles()
        "web_fetch" -> NovaWeb.toolGWebFetch()
        "web_search" -> NovaWeb.toolGWebSearch()
        "speak" -> NovaVoiceStack.toolGSpeak()
        "generate_image" -> NovaImage.toolGGenerateImage()
        "email_list" -> NovaMail.toolGEmailList()
        "email_read" -> NovaMail.toolGEmailRead()
        "email_search" -> NovaMail.toolGEmailSearch()
        "email_send" -> NovaMail.toolGEmailSend()
        "email_reply" -> NovaMail.toolGEmailReply()
        "email_draft" -> NovaMail.toolGEmailDraft()
        "edit_chat_message" -> NovaChatEdit.toolGEditChatMessage()
        "book" -> NovaBook.gBookTool()
        "github" -> NovaToolGithub.toolGGithub()
        "plaid" -> NovaToolPlaid.toolGPlaid()
        "spotify" -> NovaToolSpotify.toolGSpotify()
        "dropbox" -> NovaToolDropbox.toolGDropbox()
        "zoom" -> NovaToolZoom.toolGZoom()
        "instagram" -> NovaInstagram.toolGInstagram()
        "facebook" -> NovaFacebook.toolGFacebook()
        // vc206 (Section C): the new connector tools (the
        // three Google tools removed by the vc210 amendment).
        "youtube" -> NovaToolYouTube.toolGYouTube()
        "x" -> NovaToolX.toolGX()
        "linkedin" -> NovaToolLinkedIn.toolGLinkedIn()
        "slack" -> NovaToolSlack.toolGSlack()
        "notion" -> NovaToolNotion.toolGNotion()
        "self_view" -> NovaSelfView.toolGSelfView()
        "cli_hub" -> NovaCliHub.gCliHubTool()
        "snaga_bridge" -> NovaSnaga.gSnagaTool()
        "rewrite_doc" -> NovaDocRewriteDoor.gRewriteDocTool()
        "self_drive" -> NovaSelfDrive.gSelfDriveTool()
        "browser_job" -> NovaBrowserJobTool.gBrowserJobTool()
        // SISTER SET Lane A (2026-11-29): as the OA form above.
        "invoke_subagent" -> NovaSubAgents.gInvokeTool()
        "define_subagent" -> NovaSubAgents.gDefineTool()
        "manage_subagents" -> NovaSubAgents.gManageTool()
        "swarm" -> NovaSubAgents.gSwarmTool()
        "run_workflow" -> NovaSubAgents.gWorkflowTool()
        "build_project" -> NovaChatDoors.toolGBuildProject()
        "build_app" -> NovaChatDoors.toolGBuildApp()
        "verify_signed_app" -> NovaChatDoors.toolGVerifySignedApp()
        "self_maintain" -> NovaSelfMaintainDoor.gSelfMaintainTool()
        "self_evolve" -> NovaSelfEvolveDoor.gSelfEvolveTool()
        "nova_update" -> toolGNovaUpdate()
        // SISTER SET Lane B (2026-11-29): as in oaToolFor above.
        "call_mcp_tool" -> NovaMcp.toolGCallMcpTool()
        "read_resource" -> NovaMcp.toolGReadResource()
        "list_resources" -> NovaMcp.toolGListResources()
        "search_marketplace" -> NovaMarketplace.toolGSearchMarketplace()
        // LEVEL 5 Lane F (build 107 freeze, 2026-11-30): as the OA form above.
        "adversarial_verify" -> NovaSwarmGate.gVerifyTool()
        "bus_sync" -> NovaBus.gBusTool()
        // vc211 §J + §F-REVISED: as the OA form above.
        else -> null
    }

    /** The full OpenAI-form tools array — all 34 in the shipped order. This is what the valve latch sends, and what every route sent on every call before this leg. */
    fun allOaTools(): JSONArray = JSONArray()
        .put(toolOaDownload())
        .put(NovaChatDoors.toolOaBatch())
        .put(NovaChatDoors.toolOaShell())
        .put(NovaChatDoors.toolOaCalendar())
        .put(toolOaTabs())
        .put(toolOaSkillShelf())
        .put(NovaMessenger.toolOaMessenger())
        .put(NovaPhoneTools.toolOaSms())
        .put(NovaPhoneTools.toolOaCallPhone())
        .put(NovaPhoneTools.toolOaContacts())
        .put(NovaPhoneTools.toolOaDeviceCalendar())
        .put(NovaPhoneTools.toolOaNotifications())
        .put(NovaPhoneTools.toolOaPhoneSettings())
        .put(NovaPhoneTools.toolOaApps())
        .put(NovaPhoneTools.toolOaDeviceFiles())
        .put(NovaWeb.toolOaWebFetch())
        .put(NovaWeb.toolOaWebSearch())
        .put(NovaVoiceStack.toolOaSpeak())
        .put(NovaImage.toolOaGenerateImage())
        .put(NovaMail.toolOaEmailList())
        .put(NovaMail.toolOaEmailRead())
        .put(NovaMail.toolOaEmailSearch())
        .put(NovaMail.toolOaEmailSend())
        .put(NovaMail.toolOaEmailReply())
        .put(NovaMail.toolOaEmailDraft())
        .put(NovaChatEdit.toolOaEditChatMessage())
        .put(NovaBook.oaBookTool())
        .put(NovaToolGithub.toolOaGithub())
        .put(NovaToolPlaid.toolOaPlaid())
        .put(NovaToolSpotify.toolOaSpotify())
        .put(NovaToolDropbox.toolOaDropbox())
        .put(NovaToolZoom.toolOaZoom())
        .put(NovaInstagram.toolOaInstagram())
        .put(NovaFacebook.toolOaFacebook())
        // vc206 (Section C): the new connector tools'
        // OA forms join the full array at the connector
        // block, in ALL_TOOL_NAMES order — the latch's full
        // set carries them like every other tool (their
        // per-name oaToolFor branches stood from the start;
        // this hardcoded full array is the seat the Vc108
        // census caught them missing from). vc210 amendment:
        // the three Google tools' forms are out with them.
        .put(NovaToolYouTube.toolOaYouTube())
        .put(NovaToolX.toolOaX())
        .put(NovaToolLinkedIn.toolOaLinkedIn())
        .put(NovaToolSlack.toolOaSlack())
        .put(NovaToolNotion.toolOaNotion())
        .put(NovaPhoneHands.toolOaPhoneHands())
        .put(NovaSelfView.toolOaSelfView())
        .put(NovaCliHub.oaCliHubTool())
        .put(NovaSnaga.oaSnagaTool())
        .put(NovaDocRewriteDoor.oaRewriteDocTool())
        .put(NovaSelfDrive.oaSelfDriveTool())
        .put(NovaChatDoors.toolOaBuildProject())
        .put(NovaSelfMaintainDoor.oaSelfMaintainTool())
        .put(toolOaNovaUpdate())
        .put(NovaBrowserJobTool.oaBrowserJobTool())
        .put(NovaChatDoors.toolOaBuildApp())
        .put(NovaChatDoors.toolOaVerifySignedApp())
        // SISTER SET Lane A (2026-11-29): appended at the END,
        // the shipped order untouched (the standing rule).
        .put(NovaSubAgents.oaInvokeTool())
        .put(NovaSubAgents.oaDefineTool())
        .put(NovaSubAgents.oaManageTool())
        .put(NovaSubAgents.oaSwarmTool())
        .put(NovaSubAgents.oaWorkflowTool())
        // SISTER SET Lane B (2026-11-29): appended at the END,
        // the shipped order untouched (the standing rule).
        .put(NovaMcp.toolOaCallMcpTool())
        .put(NovaMcp.toolOaReadResource())
        .put(NovaMcp.toolOaListResources())
        .put(NovaMarketplace.toolOaSearchMarketplace())
        // SELF-EVOLUTION Lane G (2026-11-29): appended at the END,
        // the shipped order untouched (the standing rule).
        .put(NovaSelfEvolveDoor.oaSelfEvolveTool())
        // LEVEL 5 Lane F (build 107 freeze, 2026-11-30): appended at the END,
        // the shipped order untouched (the standing rule).
        .put(NovaSwarmGate.oaVerifyTool())
        .put(NovaBus.oaBusTool())
        // MARKETING ENGINE (build 109 freeze, owner order
        // 2026-11-29): appended at the END, the shipped order
        // untouched (the standing rule).
        // vc211 §J + §F-REVISED: the marketing + diff tool
        // puts are OUT with their tools (RP-211-8/9); the
        // array's tail returns to the bus.
        // vc218 §ENGINE-WIRING (F1): the engines door —
        // appended at the END, the shipped order untouched
        // (the standing rule), as in ALL_TOOL_NAMES.
        .put(toolOaEngines())

    /** The full Gemini-form declarations array — all 43 in the shipped order (the functionDeclarations payload, before its wrapper object). */
    fun allGTools(): JSONArray = JSONArray()
        .put(toolGDownload())
        .put(NovaChatDoors.toolGBatch())
        .put(NovaChatDoors.toolGShell())
        .put(NovaChatDoors.toolGCalendar())
        .put(toolGTabs())
        .put(toolGSkillShelf())
        .put(NovaMessenger.toolGMessenger())
        .put(NovaPhoneTools.toolGSms())
        .put(NovaPhoneTools.toolGCallPhone())
        .put(NovaPhoneTools.toolGContacts())
        .put(NovaPhoneTools.toolGDeviceCalendar())
        .put(NovaPhoneTools.toolGNotifications())
        .put(NovaPhoneTools.toolGPhoneSettings())
        .put(NovaPhoneTools.toolGApps())
        .put(NovaPhoneTools.toolGDeviceFiles())
        .put(NovaWeb.toolGWebFetch())
        .put(NovaWeb.toolGWebSearch())
        .put(NovaVoiceStack.toolGSpeak())
        .put(NovaImage.toolGGenerateImage())
        .put(NovaMail.toolGEmailList())
        .put(NovaMail.toolGEmailRead())
        .put(NovaMail.toolGEmailSearch())
        .put(NovaMail.toolGEmailSend())
        .put(NovaMail.toolGEmailReply())
        .put(NovaMail.toolGEmailDraft())
        .put(NovaChatEdit.toolGEditChatMessage())
        .put(NovaBook.gBookTool())
        .put(NovaToolGithub.toolGGithub())
        .put(NovaToolPlaid.toolGPlaid())
        .put(NovaToolSpotify.toolGSpotify())
        .put(NovaToolDropbox.toolGDropbox())
        .put(NovaToolZoom.toolGZoom())
        .put(NovaInstagram.toolGInstagram())
        .put(NovaFacebook.toolGFacebook())
        // vc206 (Section C): the newcomers' Gemini forms join
        // the full array at the same seat as their OA forms
        // above (vc210 amendment: the Google three are out).
        .put(NovaToolYouTube.toolGYouTube())
        .put(NovaToolX.toolGX())
        .put(NovaToolLinkedIn.toolGLinkedIn())
        .put(NovaToolSlack.toolGSlack())
        .put(NovaToolNotion.toolGNotion())
        .put(NovaPhoneHands.toolGPhoneHands())
        .put(NovaSelfView.toolGSelfView())
        .put(NovaCliHub.gCliHubTool())
        .put(NovaSnaga.gSnagaTool())
        .put(NovaDocRewriteDoor.gRewriteDocTool())
        .put(NovaSelfDrive.gSelfDriveTool())
        .put(NovaChatDoors.toolGBuildProject())
        .put(NovaSelfMaintainDoor.gSelfMaintainTool())
        .put(toolGNovaUpdate())
        .put(NovaBrowserJobTool.gBrowserJobTool())
        .put(NovaChatDoors.toolGBuildApp())
        .put(NovaChatDoors.toolGVerifySignedApp())
        // SISTER SET Lane A (2026-11-29): as the OA form above.
        .put(NovaSubAgents.gInvokeTool())
        .put(NovaSubAgents.gDefineTool())
        .put(NovaSubAgents.gManageTool())
        .put(NovaSubAgents.gSwarmTool())
        .put(NovaSubAgents.gWorkflowTool())
        // SISTER SET Lane B (2026-11-29): appended at the END,
        // the shipped order untouched (the standing rule).
        .put(NovaMcp.toolGCallMcpTool())
        .put(NovaMcp.toolGReadResource())
        .put(NovaMcp.toolGListResources())
        .put(NovaMarketplace.toolGSearchMarketplace())
        // SELF-EVOLUTION Lane G (2026-11-29): appended at the END,
        // the shipped order untouched (the standing rule).
        .put(NovaSelfEvolveDoor.gSelfEvolveTool())
        // LEVEL 5 Lane F (build 107 freeze, 2026-11-30): as the OA form above.
        .put(NovaSwarmGate.gVerifyTool())
        .put(NovaBus.gBusTool())
        // MARKETING ENGINE (build 109 freeze, owner order
        // 2026-11-29): as the OA form above.
        // vc211 §J + §F-REVISED: as the OA form above.
        // vc218 §ENGINE-WIRING (F1): as the OA form above.
        .put(toolGEngines())

    /** The OpenAI-form tools array a seat sends: the seat's set, or all 35 with the valve latch open. */
    private val heldTools = ThreadLocal<Set<String>>()

    fun <T> withHeldTools(names: Set<String>, request: () -> T): T {
        val previous = heldTools.get()
        heldTools.set(names)
        try {
            return request()
        } finally {
            if (previous == null) heldTools.remove() else heldTools.set(previous)
        }
    }

    fun oaToolsForSeat(seat: ToolSeat, fullSet: Boolean): JSONArray {
        if (fullSet && heldTools.get().isNullOrEmpty()) return allOaTools()
        val out = JSONArray()
        for (name in orderedToolNamesForSeat(seat, fullSet)) {
            if (heldTools.get()?.contains(name) == true) continue
            oaToolFor(name)?.let { out.put(it) }
        }
        return out
    }

    /** The Gemini-form declarations array a seat sends: the seat's set, or all 34 with the valve latch open. */
    fun gToolsForSeat(seat: ToolSeat, fullSet: Boolean): JSONArray {
        if (fullSet && heldTools.get().isNullOrEmpty()) return allGTools()
        val out = JSONArray()
        for (name in orderedToolNamesForSeat(seat, fullSet)) {
            if (heldTools.get()?.contains(name) == true) continue
            gToolFor(name)?.let { out.put(it) }
        }
        return out
    }

    /**
     * A tool-seat stash for this thread's current call, in the
     * scopedCallShape pattern: NovaChat's roster worker loop
     * stashes WORKER around its sendSync (that loop never reaches
     * requestBrainReply, so no router kind is stashed for it).
     * Unstashed calls read the router kind's seat.
     */
    private val scopedToolSeat = ThreadLocal<ToolSeat?>()

    /** Run [block] with [seat] as this thread's stashed tool seat; the previous stash (if any) is restored after. */
    fun <T> withToolSeat(seat: ToolSeat, block: () -> T): T {
        val prev = scopedToolSeat.get()
        scopedToolSeat.set(seat)
        try {
            return block()
        } finally {
            if (prev == null) scopedToolSeat.remove() else scopedToolSeat.set(prev)
        }
    }

    /**
     * The valve latch for this thread's current call, stashed by
     * NovaChat.requestBrainReply beside the router kind (the
     * turn's toolValveOpen state). Unstashed calls — worker sends,
     * auxiliary calls — read closed: they are never mid-turn, so
     * no latch can be open for them.
     */
    private val scopedToolValve = ThreadLocal<Boolean?>()

    /** Run [block] with the valve latch stashed as [open] for this thread's call; the previous stash (if any) is restored after. */
    fun <T> withToolValve(open: Boolean, block: () -> T): T {
        val prev = scopedToolValve.get()
        scopedToolValve.set(open)
        try {
            return block()
        } finally {
            if (prev == null) scopedToolValve.remove() else scopedToolValve.set(prev)
        }
    }

    /** This call's tool seat: the worker stash when one is open, else the stashed call shape's seat (WORKING unstashed, as callShapeHere). */
    fun toolSeatHere(): ToolSeat = scopedToolSeat.get() ?: toolSeatFor(callShapeHere())

    /** This call's valve state: the stash, or closed when no door stashed one. */
    private fun toolValveHere(): Boolean = scopedToolValve.get() ?: false

    /** The OpenAI-form tools array for THIS call — its seat's set, or all 34 while the valve latch is open. Every OA construction site builds through here. */
    fun oaToolsHere(): JSONArray = oaToolsForSeat(toolSeatHere(), toolValveHere())

    /** The Gemini-form declarations array for THIS call — its seat's set, or all 34 while the valve latch is open. */
    fun gToolsHere(): JSONArray = gToolsForSeat(toolSeatHere(), toolValveHere())

    /** How a tool call's name stands against the set that was sent: SENT (it was advertised), KNOWN_UNSENT (a real tool of the 34 whose schema was not sent — the valve's case), or UNKNOWN (a hallucinated or removed name — the plain refusal's case). Aliases resolve first. */
    enum class ToolCallClass { SENT, KNOWN_UNSENT, UNKNOWN }

    /** Classify a call's name against the sent set of its round. Pure; the fixture drives this. */
    fun classifyToolCall(name: String, sentNames: Set<String>): ToolCallClass {
        val resolved = resolveToolName(name)
        return when {
            resolved in sentNames -> ToolCallClass.SENT
            resolved in ALL_TOOL_NAMES -> ToolCallClass.KNOWN_UNSENT
            else -> ToolCallClass.UNKNOWN
        }
    }

    /**
     * The safety valve's result text, returned INSTEAD of running
     * a known-but-unsent call: the call is never executed blind
     * (a gated action's arguments must never be guessed from a
     * missing schema), the turn does not fail — it spends one
     * round, and the full set rides the next round, where the
     * model calls again with the schema in hand.
     */
    fun valveResultText(name: String): String =
        "Valve: $name is a real tool but was not in this round's tool set, so it was not run. The full tool set rides the next round of this turn — call $name again there, with its schema."

    /* vc212 (owner order 2026-12-01): localToolDeclarations
       CUT with the local brain — the LOCAL tool seat's text
       declarations existed only for the local brain's system
       prompt (NovaFallback.localSystemWithTools, deleted)
       and the LFM3 gate drill (deleted). The real tools of
       the same names stand untouched in the tool layer. */

    /**
     * The seat a router call would run on, or null when the
     * router cannot run (no key saved): the refusal is part
     * of the seam, so the picker and the dispatch read the
     * same answer and can never disagree.
     */
    fun pickPlan(pick: Pick, keyPresent: Boolean): String? =
        if (keyPresent) pickSlot(pick, 0) else null

    /**
     * THE one "can the router run" predicate — the picker
     * entry's refused state and the dispatch's no-key refusal
     * both read this (beside [geminiCanChat], the Gemini
     * rule's single seam, as the model).
     */
    fun routerCanRun(): Boolean = NovaVault.keyUsable(ROUTER_PROVIDER)

    // ---------- vc110: the talk road's free ceiling ----------
    //
    // The talk seat is a :free listing: its road is capped
    // per-minute and per-day, and a capped call comes back
    // as an HTTP 429. The ceiling gets its own telling (the
    // leg wraps a TALK 429 in it instead of the generic seat
    // wrap) and a said-once day flag in the store, so the
    // full telling speaks once per capped day and later
    // capped turns the same day land quietly on the local
    // brain. A 429 on any other kind keeps the generic form
    // exactly — the ceiling is the talk road's alone.

    /** The marker [isTalkCeilingError] reads back out of a wrapped error: the ceiling telling's own opening words. */
    const val TALK_CEILING_MARKER = "ERNIE's free limit is used up"

    /**
     * vc110: the ceiling telling for a capped talk call —
     * the ceiling named in her voice first, the provider's
     * own text clipped after it. Pure, so the fixture
     * shares it.
     */
    fun talkCeilingTelling(providerError: String): String =
        "ERNIE slot failed: ERNIE's free limit is used up for now — the free ERNIE road is capped (per-minute and per-day), and that cap is hit. The walk continues to the next model in the pick. What came back was: " + providerError.take(300)

    /** True when [error] is a wrapped talk-ceiling telling (it carries [TALK_CEILING_MARKER]). Pure. */
    fun isTalkCeilingError(error: String?): Boolean = error?.contains(TALK_CEILING_MARKER) == true

    /** The day key the ceiling flag is keyed to: "yyyy-MM-dd" in the default timezone. Pure. */
    fun talkCeilingDayKey(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))

    /**
     * True when the ceiling telling has already been told
     * today (the persisted "talkCeiling" record in the
     * store root: {day, told}). Store access is guarded —
     * status truth only, never fatal.
     */
    fun talkCeilingToldToday(nowMs: Long): Boolean {
        return try {
            val rec = NovaStore.root().optJSONObject("talkCeiling") ?: return false
            rec.optBoolean("told", false) && rec.optString("day", "") == talkCeilingDayKey(nowMs)
        } catch (e: Exception) {
            false
        }
    }

    /** Record that the ceiling telling was told today (see [talkCeilingToldToday]). Guarded, never fatal. */
    fun markTalkCeilingTold(nowMs: Long) {
        try {
            val rec = JSONObject()
                .put("day", talkCeilingDayKey(nowMs))
                .put("told", true)
            NovaStore.root().put("talkCeiling", rec)
            NovaStore.saveSoon()
        } catch (e: Exception) {
            // Status truth only — never fatal to a turn.
        }
    }

    /** Clear the ceiling day-flag (the first successful talk call of a day does this). Guarded, never fatal. */
    fun clearTalkCeilingTold() {
        try {
            NovaStore.root().remove("talkCeiling")
            NovaStore.saveSoon()
        } catch (e: Exception) {
            // Status truth only — never fatal to a turn.
        }
    }

    // ---------- vc110: the visible switch (owner amendment) ----------
    //
    // When the pick is the router, the composer bar names the
    // model actually serving the turn — and changes as the
    // routing changes. The legs note the serving kind at
    // dispatch ([noteServing]); [barLabels] reads the state
    // under a router pick. The pick of record is untouched —
    // this is display of the road, not a control change.
    // (vc212: the local brain's serving note leaves with it.)

    /** The composer bar labels for a serving pick + model: full ("Provider · name") to short (name alone). */
    fun pickServingLabels(pick: Pick, model: String): Pair<String, String> {
        val friendly = pickSlotFriendly(model)
        return "Nova · $friendly (${pickDisplayLower(pick)})" to friendly
    }

    /** The router kind serving the current turn, as noted by the router legs at dispatch; null before any router call of the session (the bar then shows the shipped start face). */
    @Volatile var servingPick: Pick? = null
        private set

    /** The model actually serving, as noted by the picks legs at dispatch. */
    @Volatile var servingModel: String = ""
        private set

    /* vc212: servingLocal — the flag that the local brain
       was the road serving — leaves with the local brain;
       noteServingLocal (its only writer) is deleted with
       NovaChat's local legs, and no road can set it now. */

    /** Fired when the effective serving label changes, so the composer bar can re-read [barLabels] (the onPickChanged pattern). */
    var onServingChanged: (() -> Unit)? = null

    private fun fireServingChanged() {
        try {
            onServingChanged?.invoke()
        } catch (e: Exception) {
            // A broken listener never breaks the dispatch itself.
        }
    }

    /** Note that a router leg is dispatching on [kind]: the serving kind becomes [kind]. Fires [onServingChanged] when the effective label changed. */
    fun noteServing(pick: Pick, model: String) {
        val changed = servingPick != pick || servingModel != model
        servingPick = pick
        servingModel = model
        if (changed) fireServingChanged()
    }

    /** Clear the serving state (no road noted): both fields clear. Fires [onServingChanged] when the effective label changed. */
    fun clearServing() {
        val changed = servingPick != null
        servingPick = null
        servingModel = ""
        if (changed) fireServingChanged()    }

    // ---------- vc106 Rider 2: prompt caching on router calls ----------
    //
    // The router's request shape is UNIFORM: every seat sits
    // behind the one ROUTER_URL and the one OpenAI-shape wire
    // builder, and no seat gets a request of its own. So the
    // cache marker rides uniformly too — [buildOaWire] puts it
    // on the system entry ONLY when a router leg asks for it
    // (cacheStablePrefix), and the per-seat difference is
    // entirely downstream: a seat whose serving provider
    // honours the breakpoint reads the stable prefix from its
    // cache, a seat whose provider ignores it settles exactly
    // as an unmarked call does. The marker is never a branch,
    // never a retry, never a reason to swap seats, and the
    // fallback law below is untouched by it. The peer
    // OpenRouter / Abliteration / OpenAI legs never pass the
    // flag, so their wires stay byte-identical to before.

    /**
     * The ONE cache breakpoint OpenRouter honours, as a fresh
     * object per call: {"type": "ephemeral"} — the form the
     * Anthropic-style explicit breakpoint takes on a content
     * block, which OpenRouter passes through or translates to
     * the serving provider's native form.
     */
    fun routerCacheControl(): JSONObject = JSONObject().put("type", "ephemeral")

    /**
     * The cached-token count a response's usage reports, or 0
     * when it reports none. Pure (org.json only), so the
     * fixture shares it. The canonical OpenRouter shape is
     * usage.prompt_tokens_details.cached_tokens; a direct
     * usage.cached_tokens is read as the same fact when the
     * details object is absent. A missing usage object, a
     * missing field, a JSON null, or a zero all read 0 — the
     * caller records nothing for 0, so a no-cache response
     * settles byte-identically to before this rider.
     */
    fun cachedTokensIn(root: JSONObject): Int {
        val usage = root.optJSONObject("usage") ?: return 0
        val details = usage.optJSONObject("prompt_tokens_details")
        val n = when {
            details != null && !details.isNull("cached_tokens") -> details.optInt("cached_tokens", 0)
            !usage.isNull("cached_tokens") -> usage.optInt("cached_tokens", 0)
            else -> 0
        }
        return if (n > 0) n else 0
    }

    /**
     * The journal line for a router call whose usage reported
     * cached tokens — seat (kind + plain name + seat model)
     * and the cached count — or null when it reported none.
     * Pure, so the fixture shares it: null is the pin that a
     * no-cache response records nothing new.
     */
    fun routerCacheJournalLine(pick: Pick, model: String, cachedTokens: Int): String? =
        if (cachedTokens > 0) {
            "Router prompt cache: $model · ${pickDisplayLower(pick)} pick · cached tokens $cachedTokens"
        } else {
            null
        }

    /** Record [cachedTokens] for a router call in the dispatch journal, but only when the usage reported any (see [routerCacheJournalLine]). */
    private fun journalRouterCache(pick: Pick, model: String, cachedTokens: Int) {
        val line = routerCacheJournalLine(pick, model, cachedTokens) ?: return
        NovaJournal.write("brain", "dispatch", line)
    }

    // ---------- the six picks: the pick stash + the call-shape stash ----------

    private val scopedPick = ThreadLocal<Pick?>()

    /** Run [block] with [pick] as this thread's stashed pick; the previous stash (if any) is restored after. */
    fun <T> withPick(pick: Pick, block: () -> T): T {
        val prev = scopedPick.get()
        scopedPick.set(pick)
        try {
            return block()
        } finally {
            if (prev == null) scopedPick.remove() else scopedPick.set(prev)
        }
    }

    /** This thread's pick for a router call: the stash, or MAIN when no door stashed one. */
    fun pickHere(): Pick = scopedPick.get() ?: Pick.MAIN

    private val scopedCallShape = ThreadLocal<CallShape?>()

    /** Run [block] with [shape] as this thread's stashed call shape (tool derivation only); the previous stash (if any) is restored after. */
    fun <T> withCallShape(shape: CallShape, block: () -> T): T {
        val prev = scopedCallShape.get()
        scopedCallShape.set(shape)
        try {
            return block()
        } finally {
            if (prev == null) scopedCallShape.remove() else scopedCallShape.set(prev)
        }
    }

    /** This thread's call shape: the stash, or WORKING when no door stashed one. */
    fun callShapeHere(): CallShape = scopedCallShape.get() ?: CallShape.WORKING

    /**
     * vc118-A dead-key bookkeeping for one provider leg's
     * error text: the legs surface HTTP failures as
     * "... HTTP <code>: ...", so the code is read back out of
     * the error and handed to NovaVault.recordKeyFailure
     * (which records only 401/403/402, and only for a slot
     * with a baked key behind it). A success clears the
     * record at the call sites below.
     */
    private fun recordKeyOutcome(slot: String, error: String?) {
        if (error == null) return
        val m = Regex("""HTTP (\d{3})""").find(error) ?: return
        val code = m.groupValues[1].toIntOrNull() ?: return
        NovaVault.recordKeyFailure(slot, code)
    }

    // ---------- the six picks: the walk ----------

    /**
     * The pure walk seam (design §2.3): try [chain]'s slots in
     * order through [attempt]; a null attempt (a streaming
     * decline) or an error reply walks to the next slot;
     * "stopped" returns at once; the first success wins, its
     * Dispatch chainIndex re-stamped to the slot that answered.
     * When every slot fails, the walk returns the LAST slot's
     * error, wrapped in the all-fail form.
     */
    fun walkChain(chain: List<String>, attempt: (String) -> BrainReply?, pickLabel: String = "pick"): BrainReply {
        var last: BrainReply? = null
        for ((idx, model) in chain.withIndex()) {
            val r = attempt(model) ?: continue
            if (r.error == "stopped") return r
            if (r.error == null) {
                return if (r.dispatch != null) r.copy(dispatch = r.dispatch.copy(chainIndex = idx)) else r
            }
            last = r
        }
        val err = last?.error ?: "no model answered"
        return BrainReply("", emptyList(), "the $pickLabel chain failed on all ${chain.size} models; last: $err")
    }

    // ---------- the sections: the walk ----------

    
    
    
    
    /**
     * The picks' sync leg: a chain walk over the stashed
     * pick's chain through the one router door, per slot. The
     * first success answers and names the pick, the model and
     * the slot; a whole-chain failure returns the walk's
     * wrapped last error, which hands the turn to the local
     * landing in NovaChat.
     */
    private fun sendRouterSync(
        role: String, tier: String,
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        val pick = pickHere()
        if (!routerCanRun()) {
            return BrainReply(
                "", emptyList(),
                "the model picks can't run right now (the built-in key is recorded dead), so nothing was dispatched."
            )
        }
        val slots = pickWalkSlots(pick)
        if (slots.isEmpty()) {
            return BrainReply("", emptyList(), "the ${pickDisplayLower(pick)} pick has no usable model slot, so nothing was dispatched.")
        }
        noteServing(pick, slots.first().second)
        var attemptIdx = 0
        return walkChain(slots.map { it.second }, { model ->
            val slotIdx = slots[attemptIdx].first
            attemptIdx++
            sendRouterDoor(
                pick, slotIdx, model, pickSlotName(pick, slotIdx, model), role, tier,
                system, messages, withTools, onThinking, stopRequested
            )
        }, pickDisplayLower(pick))
    }

    /** The router door itself, on an EXPLICIT model: one URL, the router's key, dead-key bookkeeping per attempt. An ERNIE-slot 429 wraps in the talk-ceiling telling (the walk continues past it). */
    /**
     * The Gemini-door leg of a pick slot (owner's chooser riders,
     * 2026-11-21): the slot rides Google's own door with the baked
     * Gemini key, through the same sendGoogle the plain Google
     * provider uses. No Gemini key in this build is an honest
     * per-slot failure — the walk moves on to the next slot.
     */
    private fun sendGeminiDoor(
        pick: Pick, slotIndex: Int, model: String, seatLabel: String,
        role: String, tier: String,
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        val key = NovaVault.plainKey("google")
        if (key.isEmpty()) {
            return BrainReply(
                "", emptyList(),
                "$seatLabel rides the Gemini API door, and no Gemini key is built into this build, so that slot couldn't run"
            )
        }
        val r = try {
            sendGoogle(slotModelOf(model), key, system, messages, withTools, onThinking, stopRequested)
        } catch (e: Exception) {
            BrainReply("", emptyList(), "request failed: ${e.message}")
        }
        if (r.error == "stopped") return r
        if (r.error != null) {
            recordKeyOutcome("google", r.error)
            return BrainReply("", emptyList(), "$seatLabel failed: ${r.error}")
        }
        NovaVault.clearKeyFailure("google")
        NovaJournal.write("brain", "dispatch", "Answered by: ${pickDisplayLower(pick)} · $model · slot ${slotIndex + 1} of ${pickChain(pick).size} · Gemini API")
        noteServing(pick, model)
        return r.copy(dispatch = Dispatch(role, tier, "google", slotModelOf(model), slotIndex))
    }

    private fun sendRouterDoor(
        pick: Pick, slotIndex: Int, model: String, seatLabel: String,
        role: String, tier: String,
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        if (slotDoorOf(model) == "google") {
            return sendGeminiDoor(pick, slotIndex, model, seatLabel, role, tier, system, messages, withTools, onThinking, stopRequested)
        }
        val key = NovaVault.plainKey(ROUTER_PROVIDER)
        if (key.isEmpty()) {
            return BrainReply(
                "", emptyList(),
                "the model picks need their OpenRouter key first; mine is built in, and it isn't available in this build, so nothing was dispatched. There is no key for you to add — the fix is a new build carrying a working key."
            )
        }
        val r = try {
            sendOpenAiShape(ROUTER_URL, model, key, system, messages, withTools, onThinking, stopRequested, cacheStablePrefix = true)
        } catch (e: Exception) {
            BrainReply("", emptyList(), "request failed: ${e.message}")
        }
        if (r.error == "stopped") return r
        if (r.error != null) {
            recordKeyOutcome(ROUTER_PROVIDER, r.error)
            if (model == ERNIE_MODEL_ID && r.error.contains("HTTP 429")) {
                return BrainReply("", emptyList(), talkCeilingTelling(r.error))
            }
            return BrainReply("", emptyList(), "$seatLabel failed: ${r.error}")        }
        NovaVault.clearKeyFailure(ROUTER_PROVIDER)
        NovaJournal.write("brain", "dispatch", "Answered by: ${pickDisplayLower(pick)} · $model · slot ${slotIndex + 1} of ${pickChain(pick).size}")
        journalRouterCache(pick, model, r.cachedTokens)
        noteServing(pick, model)
        return r.copy(dispatch = Dispatch(role, tier, ROUTER_PROVIDER, model, slotIndex))
    }

    /**
     * The picks' streaming leg: the same walk over the streaming
     * door. A decline (null — the stream could not start) walks
     * on; an error before any text reaches the sink walks on;
     * an error after text has streamed is returned (text
     * already shown cannot be un-sent). When every slot
     * declines, the leg declines too — the caller falls back
     * to the sync walk, which surfaces the real error.
     */
    private fun sendRouterStreaming(
        role: String, tier: String,
        system: String, messages: JSONArray, withTools: Boolean,
        sink: NovaChat.StreamSink
    ): BrainReply? {
        val pick = pickHere()
        if (!routerCanRun()) return null
        val slots = pickWalkSlots(pick)
        if (slots.isEmpty()) return null
        noteServing(pick, slots.first().second)
        var last: BrainReply? = null
        var anyAttempt = false
        for ((slotIdx, model) in slots) {
            var r: BrainReply? = null
            if (slotDoorOf(model) == "google") {
                val gk = NovaVault.plainKey("google")
                if (gk.isEmpty()) {
                    last = BrainReply("", emptyList(), "${pickSlotName(pick, slotIdx, model)} rides the Gemini API door, and no Gemini key is built into this build, so that slot couldn't run")
                    anyAttempt = true
                } else {
                    r = streamGoogle(slotModelOf(model), gk, system, messages, withTools, sink)
                }
            } else {
                val key = NovaVault.plainKey(ROUTER_PROVIDER)
                r = streamOpenAiShape(ROUTER_URL, model, key, system, messages, withTools, sink, cacheStablePrefix = true)
            }
            if (r == null) continue
            anyAttempt = true
            if (r.error == "stopped") return r
            if (r.error != null) {
                recordKeyOutcome(if (slotDoorOf(model) == "google") "google" else ROUTER_PROVIDER, r.error)
                val wrapped = if (model == ERNIE_MODEL_ID && r.error.contains("HTTP 429")) {
                    BrainReply("", emptyList(), talkCeilingTelling(r.error))
                } else {
                    BrainReply("", emptyList(), "${pickSlotName(pick, slotIdx, model)} failed: ${r.error}")
                }
                if (r.text.isNotEmpty()) return wrapped
                last = wrapped
                continue
            }
            NovaVault.clearKeyFailure(if (slotDoorOf(model) == "google") "google" else ROUTER_PROVIDER)
            NovaJournal.write("brain", "dispatch", "Answered by: ${pickDisplayLower(pick)} · $model · slot ${slotIdx + 1} of ${slots.size}" + if (slotDoorOf(model) == "google") " · Gemini API" else "")
            journalRouterCache(pick, model, r.cachedTokens)
            noteServing(pick, model)
            return r.copy(dispatch = Dispatch(role, tier, if (slotDoorOf(model) == "google") "google" else ROUTER_PROVIDER, slotModelOf(model), slotIdx))
        }
        if (!anyAttempt) return null
        val err = last?.error ?: "no model answered"
        return BrainReply("", emptyList(), "the ${pickDisplayLower(pick)} chain failed on all ${slots.size} models; last: $err")
    }

    // vc73 Amendment 12 (owner order 2026-11-18, "everything remote out"): the
    // sendToPC tool declaration (SEND_TO_PC_DESC + toolOa/toolG) is REMOVED with
    // the PC road it dispatched on. The remaining tools are declared below.

    const val DOWNLOAD_DESC =
        "Download a file from a web URL into your own downloads folder (your Linux home/downloads — on YOUR side of the phone, not the owner's shared Downloads), with progress as a step and the saved file verified before it is reported. Use when the owner asks for a file on the phone itself. The downloads approval gate applies, and a refusal is final for that ask. All work runs on this phone in this build — there is no PC tool."

    fun toolOaDownload(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "download_file")
                .put("description", DOWNLOAD_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("url", JSONObject().put("type", "string").put("description", "The file's URL."))
                                .put("name", JSONObject().put("type", "string").put("description", "The file name to save it as."))
                                .put("sha256", JSONObject().put("type", "string").put("description", "Optional expected SHA-256; the download is verified against it when given."))
                        )
                        .put("required", JSONArray().put("url").put("name"))
                )
        )

    fun toolGDownload(): JSONObject = JSONObject()
        .put("name", "download_file")
        .put("description", DOWNLOAD_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("url", JSONObject().put("type", "STRING"))
                        .put("name", JSONObject().put("type", "STRING"))
                        .put("sha256", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("url").put("name"))
        )


    // vc90 Change 3b: SELF_DESC + toolOaSelf/toolGSelf stood here —
    // the consult_self tool is REMOVED with the self-knowledge
    // corpus entire (owner order 2026-11-18 20:45 EST, Change 3).
    // No route offers it; a stale call naming it gets the plain
    // unknown-tool refusal.

    // there, and cleans it up after the install is verified. This
    // replaces the Chrome-download road, whose files are sealed
    // inside Chrome where she cannot reach them.
    const val NOVA_UPDATE_DESC =
        "Your own update road: fetch, install and clean up YOUR app updates yourself — never through Chrome, whose downloads are sealed where you cannot reach them. Modes (mode per call): fetch (url; name and sha256 optional) downloads the update into your staging folder in Downloads, verifies its bytes and checksum by reading the staged file back, and confirms it is a newer Nova than the one running — the downloads approval gate applies; install opens the system installer for the staged update (the owner's tap confirms the install, as Android designs it); status reports what is staged and whether your road has proven itself; cancel deletes the staged update; cleanup_chrome drives Chrome's Downloads page to delete your stranded Nova update files — it stays locked until your own road has completed one full fetch-install-verify cycle on this phone; cleanup_storage reads Chrome's storage breakdown in Settings (cache may be cleared; app data is never touched). Report only what the mode's own result says."

    fun toolOaNovaUpdate(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "nova_update")
                .put("description", NOVA_UPDATE_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("mode", JSONObject().put("type", "string").put("description", "fetch, install, status, cancel, cleanup_chrome or cleanup_storage."))
                                .put("url", JSONObject().put("type", "string").put("description", "For fetch: the update file's URL."))
                                .put("name", JSONObject().put("type", "string").put("description", "For fetch: the file name to stage it as (defaults to the URL's file name)."))
                                .put("sha256", JSONObject().put("type", "string").put("description", "For fetch: optional expected SHA-256; the download is verified against it when given."))
                        )
                        .put("required", JSONArray().put("mode"))
                )
        )

    fun toolGNovaUpdate(): JSONObject = JSONObject()
        .put("name", "nova_update")
        .put("description", NOVA_UPDATE_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("mode", JSONObject().put("type", "STRING"))
                        .put("url", JSONObject().put("type", "STRING"))
                        .put("name", JSONObject().put("type", "STRING"))
                        .put("sha256", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("mode"))
        )

    // vc77: the skill shelf & blueprints door (marketplace build).
    const val SKILL_SHELF_DESC =
        "Your skill shelf and in-app skill library. A fetched skill is read end to end and reported BEFORE it goes in (the intake law); activate only on the owner's word. BLUEPRINTS: a skill whose SKILL.md carries a blueprint block (a schedule plus what to run) becomes a suggestion when activated and runs on its schedule only after the owner arms it — never silently. Modes (query per mode): browse (family name, or empty for all), search (search text), library (search text, or empty for the whole list), card (skill name), fetch (shelf skill name), fetch_url (a SKILL.md URL handed to you), activate (skill name), list, remove (skill name), arm / dismiss / disarm (blueprint name), share (skill name — out as an installable zip), due (blueprint runs that came due)."

    fun toolOaSkillShelf(): JSONObject = JSONObject()
        .put("type", "function")
        .put("function", JSONObject()
            .put("name", "skill_shelf")
            .put("description", SKILL_SHELF_DESC)
            .put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("mode", JSONObject().put("type", "string")
                        .put("description", "browse | search | library | card | fetch | fetch_url | activate | list | remove | arm | dismiss | disarm | share | due"))
                    .put("query", JSONObject().put("type", "string")
                        .put("description", "Skill name, search text, family, or URL, per mode.")))
                .put("required", JSONArray().put("mode"))))

    fun toolGSkillShelf(): JSONObject = JSONObject()
        .put("name", "skill_shelf")
        .put("description", SKILL_SHELF_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put("properties", JSONObject()
                    .put("mode", JSONObject().put("type", "STRING"))
                    .put("query", JSONObject().put("type", "STRING")))
                .put("required", JSONArray().put("mode")))


    // vc88 CHANGE 16 (owner ruling 2026-11-18 14:59 EST): the
    // Ideas / Goals filing door — she CAN save to his tabs, and
    // her own ideas live in the Ideas tab, not in his chat.
    const val TABS_DESC =
        "File an idea or a goal into the owner's Ideas or Goals tab, or a standing rule into his memory: \"add_idea\" files it into his Ideas tab, \"add_goal\" into his Goals tab, \"add_memory\" into his memory. A rule about how you talk or behave is a memory, never a goal. Your OWN ideas go in his Ideas tab too, never in his chat thread. Every save is confirmed from the saved record; when memory is off the tool says so honestly and nothing is saved."

    // vc218 §ENGINE-WIRING (F1): the engine registry's chat
    // door — she names, runs, stops and reads her engines in
    // chat; the registry and its ledger are the machinery of
    // record (NovaEngines), the door adds no second truth.
    const val ENGINES_DESC =
        "Her engine registry: 18 engines. Use action=list to inspect. Legacy action=start is refused because a job without a task would be a false RUNNING record. Use action=run with engine and operation. Planning, reasoning, creative, and debugger use their validated engine cores; creative design files and enables a manually invoked read-only bot. Debugger accepts a problem plus optional arguments.job_id (observed Linux status/log), source_paths (up to four carried-source-relative files), work_paths (up to four relative files from a current-build marker-verified source workshop), log_text (unverified excerpt), or session_id (review or linked follow-up). Reads are bounded and likely secrets redacted; conclusions are hypotheses. For an owner-requested source fix, open the source workshop, inspect and edit its writable copy using the standing file/Linux tools, file the diff with 'file my source diff', then run 'compile check my source workshop' for a compiler-only verdict. Never claim changes or checks until their tools confirm them; no signing or installation is part of this handoff. Other task engines use allowlisted operations: codegen inspect/prepare/build, execution shell, browser job/search/fetch, screen phone/drive/view, API call/read/list, memory save/files, learning skills, multi-agent invoke/swarm/workflow/define/manage, deployment project/app/verify, recovery maintain/evolve/fetch/install/status/cancel, tool-factory list/create/invoke, and plugin marketplace/api/resource. Include arguments as a JSON object encoded in a string. Scheduler and router are internal services and have no standalone run operation. For a structured registry adapter, use action=run, engine=registry, and operation=files.list, memory.search, calls.list, or live.capture; pass its arguments as JSON text. Capture asks for owner approval and requires an active live camera session. Existing tool permission and approval checks still apply. Use action=stop with job=<id>, engine=<name>, or job=all; action=ledger reads job states."

    fun toolOaEngines(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "engines")
                .put("description", ENGINES_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("action", JSONObject().put("type", "string").put("enum", JSONArray().put("list").put("start").put("run").put("stop").put("ledger")))
                                .put("engine", JSONObject().put("type", "string").put("description", "Engine for start/stop/run, e.g. planning, execution, browser, or registry."))
                                .put("task", JSONObject().put("type", "string").put("description", "Task, goal, problem, or brief. The debugger may omit it when arguments contain job_id, log_text, source_paths, work_paths, or session_id."))
                                .put("operation", JSONObject().put("type", "string").put("description", "Allowlisted operation for action=run; for action=registry use files.list, memory.search, calls.list, or live.capture."))
                                .put("arguments", JSONObject().put("type", "string").put("description", "JSON object encoded in a string. Debugger fields: job_id, source_paths, work_paths, log_text, session_id; other tools use their operation's arguments."))
                                .put("job", JSONObject().put("type", "string").put("description", "A job id for stop (e.g. \"eng-3\"), or \"all\" to stop every live job."))
                                .put("bot_id", JSONObject().put("type", "string").put("description", "The id returned by action=list_bots, for action=show_bot."))
                                .put("brief", JSONObject().put("type", "string").put("description", "A concrete bot brief for action=design."))
                        )
                        .put("required", JSONArray().put("action"))
                )
        )

    fun toolGEngines(): JSONObject = JSONObject()
        .put("name", "engines")
        .put("description", ENGINES_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("action", JSONObject().put("type", "STRING").put("enum", JSONArray().put("list").put("start").put("run").put("stop").put("ledger")))
                        .put("engine", JSONObject().put("type", "STRING"))
                        .put("task", JSONObject().put("type", "STRING").put("description", "Task, goal, problem, or brief; debugger may omit with evidence arguments."))
                        .put("operation", JSONObject().put("type", "STRING"))
                        .put("arguments", JSONObject().put("type", "STRING").put("description", "JSON string; debugger accepts job_id, source_paths, work_paths, log_text, session_id."))
                        .put("job", JSONObject().put("type", "STRING"))
                        .put("bot_id", JSONObject().put("type", "STRING"))
                        .put("brief", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("action"))
        )

    private fun sandboxParameters(google: Boolean): JSONObject {
        val string = if (google) "STRING" else "string"
        return JSONObject().put("type", if (google) "OBJECT" else "object")
            .put("properties", JSONObject()
                .put("content", JSONObject().put("type", string))
                .put("format", JSONObject().put("type", string).put("description", "text or json"))
                .put("contains", JSONObject().put("type", if (google) "ARRAY" else "array")
                    .put("items", JSONObject().put("type", string))))
            .put("required", JSONArray().put("content"))
    }
    private fun toolOaSandbox(): JSONObject = JSONObject().put("type", "function")
        .put("function", JSONObject().put("name", "sandbox_test")
            .put("description", NovaSandbox.DESCRIPTION).put("parameters", sandboxParameters(false)))
    private fun toolGSandbox(): JSONObject = JSONObject().put("name", "sandbox_test")
        .put("description", NovaSandbox.DESCRIPTION).put("parameters", sandboxParameters(true))

    fun toolOaTabs(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "nova_tabs")
                .put("description", TABS_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("action", JSONObject().put("type", "string").put("enum", JSONArray().put("add_idea").put("add_goal").put("add_memory")))
                                .put("text", JSONObject().put("type", "string").put("description", "The idea, goal or memory text to file."))
                        )
                        .put("required", JSONArray().put("action").put("text"))
                )
        )

    fun toolGTabs(): JSONObject = JSONObject()
        .put("name", "nova_tabs")
        .put("description", TABS_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("action", JSONObject().put("type", "STRING").put("enum", JSONArray().put("add_idea").put("add_goal").put("add_memory")))
                        .put("text", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("action").put("text"))
        )

    // ---------- picks ----------

    fun pick(): Pair<String, String> {
        migrateToSections()
        migrateToMainPicks()
        val s = NovaStore.settings()
        // The fallback literal matches the store's own default
        // ("nova-router", NovaStore ensureSettingsDefaults) —
        // the two must never disagree about a fresh install's
        // provider. A fresh install starts on the one system
        // and OPENS on Ember — the first-open seed (split
        // from Main's then-GLM head by the owner's order,
        // 2026-11-22 07:49 EST); NovaStore seeds the seed
        // chain, and this file's fill heads Ember too since
        // the owner's router ruling (2026-11-24 18:09 EST)
        // closed the split — seed and fill agree.
        // vc212: a stored "local" provider (the local brain's
        // pick, from before its removal) normalises HERE, at
        // the read seam, to the standing default system — the
        // local provider no longer exists, and no caller of
        // pick() may ever receive it again. Any other stored
        // value stands exactly as made.
        val storedProvider = s.optString("provider", "nova-router")
        val provider = if (storedProvider == "local") "nova-router" else storedProvider
        val model = when (provider) {
            "google" -> s.optString("googleModel", "gemini-3.8-flash")
            "openrouter" -> s.optString("orModel", "openrouter/auto")
            "opencode" -> s.optString("opencodeModel", "opencode/kimi-k3")
            // vc101: the system's model field holds the system
            // id itself — the section is chosen per call,
            // never stored as the pick's model.
            "nova-router" -> s.optString("routerModel", "nova-router")
            else -> s.optString("routerModel", "nova-router")
        }
        return provider to model
    }

    /**
     * INV-043 (current-model bar refresh): fired after EVERY pick
     * change on this phone — a composer-sheet pick (setPick) and a
     * brain-card adoption (adoptBrainCard) alike — with the new
     * (provider, model). The composer hook lives in NovaMainActivity
     * (recorded in work/impl-model.md): it sets NovaBrains.onPickChanged
     * to re-label the composer model button from barLabels(). A pick
     * made anywhere must show up on that button; a stale button is
     * the INV-043 defect.
     */
    @Volatile var onPickChanged: ((String, String) -> Unit)? = null

    private fun notifyPickChanged(provider: String, model: String) {
        try {
            onPickChanged?.invoke(provider, model)
        } catch (e: Exception) {
            // A broken listener never breaks the pick itself.
        }
    }

    /**
     * vc137 (fallback audit #13; rule sweep §6.3 — the
     * owner's 06:25 EST rule applied): the ERNIE start's
     * provenance migration. The provider pick carries a
     * provenance flag ("providerProvenance"): "owner" when
     * a pick was made (stamped by [setPick] and
     * [adoptBrainCard] on every write), "seed" once this
     * migration has moved an inherited value, and absent/
     * empty on every store written before the flag existed.
     * An un-provenanced value is an INHERITED default — a
     * seed an old build wrote and the owner never chose —
     * so it moves to the chartered start (the Nova router,
     * whose talk seat is ERNIE: the vc118-A first-open
     * start) and is stamped "seed". A provenanced value is
     * never touched: an owner's pick stands exactly as
     * made, and a once-migrated value is not re-migrated by
     * this charter. Pure over the settings object; returns
     * true when anything changed (the caller saves).
     */
    fun migrateInheritedProviderStart(s: JSONObject): Boolean {
        val provenance = s.optString("providerProvenance", "")
        if (provenance == "owner" || provenance == "seed") return false
        if (s.optString("provider", "") != "nova-router") {
            s.put("provider", "nova-router")
        }
        s.put("providerProvenance", "seed")
        return true
    }

    /** The modelSelect() write + the brain-card publish hook. */
    fun setPick(provider: String, model: String) {
        val s = NovaStore.settings()
        s.put("provider", provider)
        // vc137 (audit #13): a pick made is a provenanced
        // pick — the migration above never overwrites it.
        s.put("providerProvenance", "owner")
        when (provider) {
            "google" -> s.put("googleModel", model)
            "openrouter" -> s.put("orModel", model)
            "opencode" -> s.put("opencodeModel", model)
            "nova-router" -> s.put("routerModel", model)
        }
        NovaStore.saveNow()
        // vc73: the brain pick is no longer published to a PC
        // (NovaLinkOne.publishBrain rode the removed PC link).
        notifyPickChanged(provider, model)
    }

    // ---------- the six picks: the predicate + the effective pick ----------

    /** The ONE predicate the dispatch doors read: the model picks answer only when they are the pick. There is no off switch. */
    fun picksActive(): Boolean = pick().first == ROUTER_PROVIDER

    /**
     * The pick the dispatch actually honours — the pick itself.
     * (The picks have no off arm: the old switch is deleted,
     * and a stored single-provider pick stands exactly as made.)
     */
    fun effectivePick(): Pair<String, String> = pick()

    // ---------- brain cards (§3.5) ----------

    @Volatile var onBrainNote: ((String) -> Unit)? = null

    fun adoptBrainCard(card: JSONObject): Boolean {
        if (card.optString("from", "") == "phone") return false
        val provider = card.optString("provider", "")
        if (provider !in CLOUD_IDS) return false
        val model = card.optString("model", "")
        if (model.isEmpty()) return false
        // Key guard: never strand the phone on a provider whose
        // key it does not hold.
        if (!NovaVault.keyUsable(provider)) return false
        val s = NovaStore.settings()
        // Announce once per ACTUAL change (owner D9 refinement,
        // 2026-11-16 08:23 EST): the PC re-sends its brain card
        // on every sync, and the shipped code announced every
        // one — the same "Brain updated" line five-plus times
        // in his thread. The dedupe is on the state itself:
        // same provider + same model = no new line.
        val prevProvider = s.optString("provider", "")
        val prevModel = when (provider) {
            "google" -> s.optString("googleModel", "")
            "openrouter" -> s.optString("orModel", "")
            "opencode" -> s.optString("opencodeModel", "")
            "nova-router" -> s.optString("routerModel", "")
            else -> ""
        }
        s.put("provider", provider)
        // vc137 (audit #13): an adopted card is a made pick
        // too — provenanced, so the seed migration never
        // overwrites it.
        s.put("providerProvenance", "owner")
        when (provider) {
            "google" -> s.put("googleModel", model)
            "openrouter" -> s.put("orModel", model)
            "opencode" -> s.put("opencodeModel", model)
            "nova-router" -> s.put("routerModel", model)
        }
        NovaStore.saveNow()
        if (provider != prevProvider || model != prevModel) {
            onBrainNote?.invoke("Brain updated: $provider / $model")
        }
        notifyPickChanged(provider, model)
        return true
    }

    // ---------- HTTP ----------

    /** vc88 Change 22: the sync read loop's stopped code —
     *  never a real HTTP status; the provider legs map it to
     *  BrainReply error "stopped", the outcome the turn loop
     *  already understands. */
    private const val HTTP_STOPPED_CODE = -2

    /**
     * POST and read the whole response. vc88 Change 22 (owner
     * 2026-11-18 15:11 EST — Stop must stay live through the
     * WHOLE episode, thinking included): when [stopRequested]
     * is given, the read loop polls it BETWEEN reads — not
     * only per delivered chunk — so a stop lands even while
     * the provider sends nothing for a long stretch (a long
     * thinking phase on the sync leg previously had NO stop
     * check at all for the call's whole duration). On stop
     * the connection is disconnected at once and
     * [HTTP_STOPPED_CODE] is returned with an empty body.
     * With no predicate the read is the shipped whole-text
     * read, unchanged. [readTimeoutMs] is the read timeout
     * only (the connect timeout is unchanged): every shipped
     * caller keeps the 30 s default; vc109's image executor
     * (NovaImage) passes its generous picture-call timeout
     * through this widened seam, which is why it is internal.
     */
    internal fun httpPost(
        url: String, headers: Map<String, String>, body: String,
        stopRequested: (() -> Boolean)? = null,
        readTimeoutMs: Int = 30_000
    ): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 30_000
        conn.readTimeout = readTimeoutMs
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        if (stopRequested?.invoke() == true) {
            conn.disconnect()
            return HTTP_STOPPED_CODE to ""
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        if (stream == null) return code to ""
        val reader = stream.bufferedReader(Charsets.UTF_8)
        try {
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (true) {
                if (stopRequested?.invoke() == true) {
                    try { reader.close() } catch (e: Exception) { }
                    conn.disconnect()
                    return HTTP_STOPPED_CODE to ""
                }
                val n = reader.read(buf)
                if (n < 0) break
                sb.append(buf, 0, n)
            }
            return code to sb.toString()
        } finally {
            try { reader.close() } catch (e: Exception) { }
        }
    }

    /**
     * One brain round-trip (blocking; call from a worker thread).
     * [messages] are OpenAI-shaped {role, content} entries (the
     * loop's canonical form); each provider's wire shape is built
     * here. Tool results ride as role 'tool' entries with
     * name/content, assistant tool calls as role 'assistant' with
     * a 'toolCalls' JSONArray — translated per provider.
     */
    fun sendSync(
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        // A scoped role dispatch (see withRoleDispatch) reroutes
        // even this plain entry point — that is how the chat
        // loop's signature-locked streaming hook, which calls the
        // streaming twin of this function, carries a role.
        // vc88 Change 22: [stopRequested] rides the same route
        // into the HTTP read loop (see httpPost).
        // vc101: under a router pick this door is the router's
        // terminal leg — checked BEFORE the role scope, so a
        // scoped role dispatch can never walk the router into
        // a chain. Role/tier for the Dispatch record come from
        // the scope when one is open, else the plain seat.
        if (picksActive()) {
            val a = scopedAssignment.get()
            return sendRouterSync(a?.role ?: "chat", a?.tier ?: "plain", system, messages, withTools, onThinking, stopRequested)
        }
        scopedAssignment.get()?.let { return dispatchSync(it, system, messages, withTools, onThinking, stopRequested) }
        val (provider, model) = effectivePick()
        return sendSyncOn(provider, model, system, messages, withTools, onThinking, stopRequested)
    }

    /** One sync round-trip on an EXPLICIT provider · model. The pick() path and every chain step share this leg, so request shapes, key handling and error texts are identical wherever a call lands. [onThinking] (vc60 G9) receives extracted reasoning text where a sync parser finds it — reasoning is never answer text. */
    private fun sendSyncOn(
        provider: String, model: String,
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        // vc212: the local-provider early return leaves with
        // the local brain — no caller can hold "local" now
        // (pick() normalises it away; the registry dropped it).
        val key = NovaVault.plainKey(provider)
        if (key.isEmpty()) {
            return BrainReply("", emptyList(), "no built-in $provider key in this build, so nothing was dispatched")
        }
        val reply = try {
            when (provider) {
                "google" -> sendGoogle(model, key, system, messages, withTools, onThinking, stopRequested)
                "openrouter" -> sendOpenAiShape(
                    "https://openrouter.ai/api/v1/chat/completions",
                    model.ifEmpty { "openrouter/auto" }, key, system, messages, withTools, onThinking, stopRequested
                )
                "opencode" -> sendOpenAiShape(
                    NovaOpenCodeConsole.chatUrl(model), NovaOpenCodeConsole.requestModel(model), key, system, messages,
                    withTools, onThinking, stopRequested
                )
                else -> BrainReply("", emptyList(), "unknown provider: $provider")
            }
        } catch (e: Exception) {
            BrainReply("", emptyList(), "$provider request failed: ${e.message}")
        }
        // vc118-A: dead-key bookkeeping for every provider
        // leg that flows through here (sendGoogle and the
        // OpenAI-shape legs alike) — a
        // 401/403/402 records the slot's built-in key dead;
        // a success clears the record.
        if (reply.error == null) NovaVault.clearKeyFailure(provider) else recordKeyOutcome(provider, reply.error)
        return reply
    }

    // ---------- role dispatch (INV-070, wired) ----------
    //
    // The assignment (assignForRole) is resolved ONCE per call;
    // the call is sent on the assignment's provider · model, and
    // on a provider error it walks the assignment's fallback
    // chain (chainFrom — keyed providers only, in chain order)
    // before the error is surfaced. No provider outside that
    // chain is ever tried. Every answered dispatch is journalled
    // with the provider · model · role/tier that ACTUALLY
    // answered, and the reply carries it in BrainReply.dispatch.

    /**
     * The role assignment in force for this thread's current
     * brain call, if any. The chat loop's streaming hook
     * (NovaChat.streamCall) has a fixed (system, messages,
     * withTools, sink) signature — its only wiring lives in
     * NovaMainActivity and cannot carry a role — so NovaChat
     * opens a scope around the hook call instead, and
     * sendStreaming / sendSync honour the scope when they run
     * on that same thread (the hook is invoked synchronously).
     */
    private val scopedAssignment = ThreadLocal<RoleAssignment?>()

    /** Run [block] with [role]'s assignment as this thread's scoped dispatch; the previous scope (if any) is restored after. */
    fun <T> withRoleDispatch(ctx: Context, role: String, block: () -> T): T {
        val prev = scopedAssignment.get()
        scopedAssignment.set(assignForRole(ctx, role))
        try {
            return block()
        } finally {
            if (prev == null) scopedAssignment.remove() else scopedAssignment.set(prev)
        }
    }

    private fun journalAnswered(a: RoleAssignment, provider: String, model: String, chainIndex: Int, chainSize: Int) {
        NovaJournal.write(
            "brain", "dispatch",
            "Answered by: $provider · $model · role ${a.role} (${a.tier})" +
                (if (chainIndex > 0) " · fallback chain step ${chainIndex + 1} of $chainSize" else "")
        )
    }

    private fun journalChainStep(a: RoleAssignment, provider: String, model: String, why: String) {
        NovaJournal.write(
            "brain", "dispatch",
            "Role ${a.role} (${a.tier}): $provider · $model $why — trying the next in the chain."
        )
    }

    /** Role-aware sync send: resolve the role, send on its assignment, walk its chain on provider error. */
    fun sendSyncForRole(
        ctx: Context, role: String,
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        // vc101: under a router pick, the router's terminal
        // leg answers — assignForRole's cheap-model logic and
        // chainFrom never run for the router.
        // vc130: picksActive() is the predicate — picked AND
        // switched on; off, the role assignment below (which
        // reads the effective pick) governs, as for any
        // single-provider pick.
        if (picksActive()) {
            return withPick(pickForRole(role)) { sendRouterSync(role, tierForRole(role), system, messages, withTools, onThinking, stopRequested) }
        }
        return dispatchSync(assignForRole(ctx, role), system, messages, withTools, onThinking, stopRequested)
    }

    /**
     * The ANSWERING phase's sync send (vc60 G17): dispatched on
     * the owner's picked provider · model — never on a role
     * assignment — as the synthetic role "answerer" (tier
     * "answering"), so the dispatch leg journals it under that
     * name and walks the pick's own fallback chain (chainFrom
     * on the pick) only when the pick itself errors. No tools
     * are offered: an answering pass answers, it does not decide
     * further work. The local collapse matches dispatchSync's.
     */
    fun sendSyncForAnswering(
        ctx: Context,
        system: String, messages: JSONArray,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        val (prov, model) = effectivePick()
        // vc101: under a router pick the answering pass is a
        // router call on the working seat (no stash is open on
        // this door, so the kind defaults to WORKING) — the
        // pick's chain never applies to the router.
        if (prov == ROUTER_PROVIDER) {
            return withPick(Pick.MAIN) { sendRouterSync("answerer", "answering", system, messages, withTools = false, onThinking, stopRequested) }
        }
        val a = RoleAssignment(
            "answerer", "answering", prov, model,
            "Answering phase — your selected model answers.",
            if (prov in CLOUD_IDS) chainFrom(ctx, prov, model) else emptyList()
        )
        return dispatchSync(a, system, messages, withTools = false, onThinking, stopRequested)
    }

    private fun dispatchSync(
        a: RoleAssignment,
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        // vc212: the local-collapse branch leaves with the
        // local brain — assignments are built only from the
        // effective pick (google / openrouter, or the router,
        // which is intercepted before this door), so no
        // assignment can carry a non-cloud provider here.
        // An empty chain means no provider in it holds a key;
        // still try the assignment itself so the caller surfaces
        // the real "no key saved" error, exactly as pick() did.
        val chain = a.chain.ifEmpty { listOf(a.provider to a.model) }
        var last: BrainReply? = null
        for ((idx, pm) in chain.withIndex()) {
            val r = sendSyncOn(pm.first, pm.second, system, messages, withTools, onThinking, stopRequested)
            // vc88 Change 22: a STOP is terminal — it is not a
            // provider failure and must NOT walk the fallback
            // chain (a stopped call answered by another provider
            // would resurrect the turn he just halted).
            if (r.error == "stopped") {
                return r.copy(dispatch = Dispatch(a.role, a.tier, pm.first, pm.second, idx))
            }
            if (r.error == null) {
                journalAnswered(a, pm.first, pm.second, idx, chain.size)
                return r.copy(dispatch = Dispatch(a.role, a.tier, pm.first, pm.second, idx))
            }
            last = r
            if (idx < chain.size - 1) {
                journalChainStep(a, pm.first, pm.second, "failed (${(r.error ?: "error").take(160)})")
            }
        }
        return last?.copy(dispatch = Dispatch(a.role, a.tier, a.provider, a.model, -1))
            ?: BrainReply("", emptyList(), "no provider available for role ${a.role}")
    }

    private fun sendOpenAiShape(
        url: String, model: String, key: String,
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null,
        cacheStablePrefix: Boolean = false
    ): BrainReply {
        val wire = buildOaWire(system, messages, cacheStablePrefix)
        val body = JSONObject().put("model", model).put("messages", wire)
        // Model sizes (owner, 2026-11-22): the stored size
        // rides the wire where the door carries it — the
        // OpenRouter door's reasoning effort.
        if (url == ROUTER_URL || url == NovaOpenCodeConsole.CHAT_URL || url == NovaOpenCodeConsole.GO_CHAT_URL) {
            val sizeId = if (url != ROUTER_URL) NovaOpenCodeConsole.storedIdForRequest(model) else model
            val size = modelSize(sizeId)
            if (size.isNotEmpty()) body.put("reasoning", JSONObject().put("effort", size))
        }
        // vc108 Leg 4: the seat's selected set (oaToolsHere), not the whole 18.
        if (withTools) body.put("tools", oaToolsHere())
        val (code, text) = httpPost(url, mapOf("Authorization" to "Bearer $key"), body.toString(), stopRequested)
        // vc88 Change 22: a stopped sync read is the "stopped"
        // outcome, never a provider error.
        if (code == HTTP_STOPPED_CODE) return BrainReply("", emptyList(), "stopped")
        if (code !in 200..299) {
            return BrainReply("", emptyList(), "provider HTTP $code: ${text.take(300)}")
        }
        val root = JSONObject(text)
        val msg = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: return BrainReply("", emptyList(), "provider reply had no message")
        // vc60 G9 (sync likewise): reasoning fields are extracted
        // to the thinking sink — they are never answer content.
        if (onThinking != null) {
            val reasoning = optText(msg, "reasoning_content").ifEmpty { optText(msg, "reasoning") }
            if (reasoning.isNotEmpty()) {
                try { onThinking(reasoning) } catch (e: Exception) { }
            }
        }
        val sb = StringBuilder()
        when (val c = msg.opt("content")) {
            is String -> sb.append(c)
            is JSONArray -> for (j in 0 until c.length()) {
                val part = c.optJSONObject(j)
                if (part != null && part.optString("type") == "text") sb.append(optText(part, "text"))
            }
        }
        val calls = mutableListOf<ToolCall>()
        val tcs = msg.optJSONArray("tool_calls")
        if (tcs != null) {
            for (j in 0 until tcs.length()) {
                val tc = tcs.getJSONObject(j)
                val fn = tc.optJSONObject("function") ?: continue
                calls.add(
                    ToolCall(
                        tc.optString("id", "call-$j"),
                        fn.optString("name"),
                        fn.optString("arguments", "{}")
                    )
                )
            }
        }
        // vc106 Rider 2: the usage's cached-token count rides
        // the reply (0 when the usage reports none); only the
        // router legs read it.
        return BrainReply(sb.toString(), calls, null, cachedTokens = cachedTokensIn(root))
    }

    private fun sendGoogle(
        model: String, key: String,
        system: String, messages: JSONArray, withTools: Boolean,
        onThinking: ((String) -> Unit)? = null,
        stopRequested: (() -> Boolean)? = null
    ): BrainReply {
        val contents = buildGoogleContents(messages)
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
        if (withTools) {
            // vc108 Leg 4: the seat's selected set (gToolsHere), not the whole 18.
            body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", gToolsHere())))
        }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val (code, text) = httpPost(url, mapOf("x-goog-api-key" to key), body.toString(), stopRequested)
        // vc88 Change 22: a stopped sync read is the "stopped"
        // outcome, never a provider error.
        if (code == HTTP_STOPPED_CODE) return BrainReply("", emptyList(), "stopped")
        if (code !in 200..299) {
            return BrainReply("", emptyList(), "google HTTP $code: ${text.take(300)}")
        }
        val root = JSONObject(text)
        val parts = root.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")
            ?: return BrainReply("", emptyList(), "google reply had no content")
        val sb = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (j in 0 until parts.length()) {
            val p = parts.getJSONObject(j)
            if (p.has("text")) {
                // vc60 G9: a thought-flagged part is reasoning —
                // it goes to the thinking sink, never the answer.
                // vc92 Lane B2 (E-1): read through optText — a
                // JSON-null text part coerced to the literal
                // "null" here could append "null" to the ANSWER.
                val partText = optText(p, "text")
                if (p.optBoolean("thought", false)) {
                    if (onThinking != null && partText.isNotEmpty()) {
                        try { onThinking(partText) } catch (e: Exception) { }
                    }
                } else {
                    sb.append(partText)
                }
            }
            val fc = p.optJSONObject("functionCall")
            if (fc != null) {
                calls.add(
                    ToolCall(
                        "gcall-$j", fc.optString("name"),
                        fc.optJSONObject("args")?.toString() ?: "{}"
                    )
                )
            }
        }
        return BrainReply(sb.toString(), calls, null)
    }

    // ---------- streaming (INV-044) ----------
    //
    // The streaming leg of the chat contract (NovaChat.streamCall):
    // deltas reach the sink AS the provider delivers them — never
    // a whole reply re-chunked. Decline (return null) ONLY when
    // streaming cannot start for this provider/call (no key, local
    // provider, or a failure before the first delta) — the caller
    // then uses sendSync and does not claim streaming. A stream
    // that started and then failed returns an error BrainReply;
    // partial text is never returned as an answer.

    fun sendStreaming(
        system: String, messages: JSONArray, withTools: Boolean,
        sink: NovaChat.StreamSink
    ): BrainReply? {
        // Scoped role dispatch (withRoleDispatch): the chat
        // loop's hook calls this exact entry point, so a scope
        // opened around the hook call dispatches by role here
        // without the hook's signature carrying one.
        // vc101: the router's terminal streaming leg, before
        // the role scope — same rule as the sync door.
        if (picksActive()) {
            val a = scopedAssignment.get()
            return sendRouterStreaming(a?.role ?: "chat", a?.tier ?: "plain", system, messages, withTools, sink)
        }
        scopedAssignment.get()?.let { return dispatchStreaming(it, system, messages, withTools, sink) }
        val (provider, model) = effectivePick()
        return sendStreamingOn(provider, model, system, messages, withTools, sink)
    }

    /** Role-aware streaming send: same chain walk as dispatchSync, over the streaming legs. A leg that DECLINES (null — provider error before the first delta) walks to the next chain entry; a leg that returns an error reply either was stopped or had already streamed deltas into the sink, so it is surfaced as-is and never replayed into another provider. All-declined returns null, and the caller's sync fallback (dispatchSync) then walks the chain sync and surfaces the real error. */
    fun sendStreamingForRole(
        ctx: Context, role: String,
        system: String, messages: JSONArray, withTools: Boolean,
        sink: NovaChat.StreamSink
    ): BrainReply? {
        // vc101: the router's terminal streaming leg (see sendSyncForRole).
        // vc130: picksActive() — picked switched on.
        if (picksActive()) {
            return withPick(pickForRole(role)) { sendRouterStreaming(role, tierForRole(role), system, messages, withTools, sink) }
        }
        return dispatchStreaming(assignForRole(ctx, role), system, messages, withTools, sink)
    }

    private fun dispatchStreaming(
        a: RoleAssignment,
        system: String, messages: JSONArray, withTools: Boolean,
        sink: NovaChat.StreamSink
    ): BrainReply? {
        if (a.provider !in CLOUD_IDS) return null // non-cloud assignment: decline (vc212: the local-collapse case leaves with the local brain — no assignment can carry it now)
        val chain = a.chain.ifEmpty { listOf(a.provider to a.model) }
        for ((idx, pm) in chain.withIndex()) {
            val r = sendStreamingOn(pm.first, pm.second, system, messages, withTools, sink)
            if (r == null) {
                if (idx < chain.size - 1) {
                    journalChainStep(a, pm.first, pm.second, "could not start streaming")
                }
                continue
            }
            if (r.error == null) {
                journalAnswered(a, pm.first, pm.second, idx, chain.size)
                return r.copy(dispatch = Dispatch(a.role, a.tier, pm.first, pm.second, idx))
            }
            // An error reply is still THIS leg's answer — it
            // produced the reply the owner sees — so the answerer
            // is journalled exactly as on the clean path (panel
            // seat-4 m1; the INV-070 note's claim covers every
            // answered dispatch).
            journalAnswered(a, pm.first, pm.second, idx, chain.size)
            return r.copy(dispatch = Dispatch(a.role, a.tier, pm.first, pm.second, idx))
        }
        return null
    }

    /** One streaming round-trip on an EXPLICIT provider · model; the pick() path and every chain step share this leg. */
    private fun sendStreamingOn(
        provider: String, model: String,
        system: String, messages: JSONArray, withTools: Boolean,
        sink: NovaChat.StreamSink
    ): BrainReply? {
        // vc212: the local-provider decline leaves with the
        // local brain — an unknown provider declines at the
        // when() below, as it always did.
        val key = NovaVault.plainKey(provider)
        if (key.isEmpty()) return null
        return try {
            when (provider) {
                "google" -> streamGoogle(model, key, system, messages, withTools, sink)
                "openrouter" -> streamOpenAiShape(
                    "https://openrouter.ai/api/v1/chat/completions",
                    model.ifEmpty { "openrouter/auto" }, key, system, messages, withTools, sink
                )
                "opencode" -> streamOpenAiShape(
                    NovaOpenCodeConsole.chatUrl(model), NovaOpenCodeConsole.requestModel(model), key, system, messages, withTools, sink
                )
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * POST and read the response line by line; onLine returning
     * false aborts. Returns the HTTP code.
     *
     * vc88 Change 22: when [stopRequested] is given, the loop
     * polls it BETWEEN reads — before every readLine, not only
     * inside onLine per delivered line — so the stop is seen
     * at the first read boundary after it lands instead of
     * waiting for the provider's next SSE line (during a long
     * thinking phase there may be no line for a long stretch).
     * On stop the loop breaks and the finally below closes the
     * reader and disconnects the connection at once; the legs
     * re-check their sink after this returns and map the stop
     * to BrainReply error "stopped", as before.
     */
    private fun httpPostStreaming(
        url: String, headers: Map<String, String>, body: String,
        stopRequested: (() -> Boolean)? = null,
        onLine: (String) -> Boolean
    ): Int {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 30_000
        conn.readTimeout = 120_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", "text/event-stream")
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        if (code !in 200..299) {
            try { conn.errorStream?.bufferedReader(Charsets.UTF_8)?.readText() } catch (e: Exception) { }
            conn.disconnect()
            return code
        }
        val reader = conn.inputStream.bufferedReader(Charsets.UTF_8)
        try {
            while (true) {
                if (stopRequested?.invoke() == true) break
                val line = reader.readLine() ?: break
                if (!onLine(line)) break
            }
        } finally {
            try { reader.close() } catch (e: Exception) { }
            conn.disconnect()
        }
        return code
    }

    /**
     * The OpenAI-shape wire: [system] first, then [messages]
     * in canonical form. vc106 Rider 2: with
     * [cacheStablePrefix] (router legs only) the system entry
     * — the stable preamble that repeats verbatim every turn:
     * her law / personality / index / memory, assembled by the
     * caller into [system] — is sent as ONE text content block
     * carrying the cache breakpoint, instead of a plain string.
     * That entry is the ONLY marked one: every message after it
     * (the turn's own content included) is serialized exactly
     * as before, and with the flag off the whole wire is
     * byte-identical to before this rider. The fixture drives
     * this seam as [routerCachedWire] / [routerPlainWire].
     */
    private fun buildOaWire(system: String, messages: JSONArray, cacheStablePrefix: Boolean = false): JSONArray {
        val wire = JSONArray()
        if (cacheStablePrefix) {
            val prefix = JSONArray().put(
                JSONObject().put("type", "text").put("text", system).put("cache_control", routerCacheControl())
            )
            wire.put(JSONObject().put("role", "system").put("content", prefix))
        } else {
            wire.put(JSONObject().put("role", "system").put("content", system))
        }
        for (i in 0 until messages.length()) {
            val m = messages.getJSONObject(i)
            val role = m.optString("role")
            val w = JSONObject().put("role", role)
            if (m.has("toolCalls")) {
                // vc135 carry-forward (the turn-shape fix): prose
                // written beside tool calls is answer content —
                // it rides the wire as this message's content, so
                // the next round's model sees what was already
                // said (before this fix the prose was silently
                // dropped on this wire and on the Google wire's
                // text block). Blank prose keeps the NULL shape.
                val prose = m.optString("content")
                if (prose.isNotBlank()) w.put("content", prose) else w.put("content", JSONObject.NULL)
                val tcs = JSONArray()
                val src = m.getJSONArray("toolCalls")
                for (j in 0 until src.length()) {
                    val tc = src.getJSONObject(j)
                    tcs.put(
                        JSONObject()
                            .put("id", tc.optString("id"))
                            .put("type", "function")
                            .put(
                                "function", JSONObject()
                                    .put("name", tc.optString("name"))
                                    .put("arguments", tc.optString("argsJson", "{}"))
                            )
                    )
                }
                w.put("tool_calls", tcs)
            } else if (role == "tool") {
                w.put("tool_call_id", m.optString("toolCallId"))
                w.put("name", m.optString("name"))
                w.put("content", m.optString("content"))
            } else if (m.has("imageBase64")) {
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", m.optString("content")))
                    .put(
                        JSONObject().put("type", "image_url").put(
                            "image_url", JSONObject().put(
                                "url",
                                "data:${m.optString("imageMime", "image/png")};base64,${m.optString("imageBase64")}"
                            )
                        )
                    )
                w.put("content", content)
            } else {
                w.put("content", m.optString("content"))
            }
            wire.put(w)
        }
        return wire
    }

    /** vc106 Rider 2: the wire a router call sends — [buildOaWire] with the cache breakpoint on the stable prefix. Pure; the fixture drives this. */
    fun routerCachedWire(system: String, messages: JSONArray): JSONArray =
        buildOaWire(system, messages, cacheStablePrefix = true)

    /** vc106 Rider 2: the wire every non-router OpenAI-shape call sends — [buildOaWire] unmarked, byte-identical to before the rider. Pure; the fixture drives this. */
    fun routerPlainWire(system: String, messages: JSONArray): JSONArray =
        buildOaWire(system, messages, cacheStablePrefix = false)

    private fun streamOpenAiShape(
        url: String, model: String, key: String,
        system: String, messages: JSONArray, withTools: Boolean,
        sink: NovaChat.StreamSink,
        cacheStablePrefix: Boolean = false
    ): BrainReply? {
        val body = JSONObject().put("model", model).put("messages", buildOaWire(system, messages, cacheStablePrefix))
            .put("stream", true)
        // Model sizes (owner, 2026-11-22): the stored size
        // rides the wire where the door carries it — the
        // OpenRouter door's reasoning effort.
        if (url == ROUTER_URL || url == NovaOpenCodeConsole.CHAT_URL || url == NovaOpenCodeConsole.GO_CHAT_URL) {
            val sizeId = if (url != ROUTER_URL) NovaOpenCodeConsole.storedIdForRequest(model) else model
            val size = modelSize(sizeId)
            if (size.isNotEmpty()) body.put("reasoning", JSONObject().put("effort", size))
        }
        // vc108 Leg 4: the seat's selected set (oaToolsHere), not the whole 18.
        if (withTools) body.put("tools", oaToolsHere())
        val text = StringBuilder()
        var delivered = 0
        // vc106 Rider 2: the cached-token count a usage chunk
        // reports, if any chunk carries one (0 = none did).
        var streamedCachedTokens = 0
        val toolAcc = sortedMapOf<Int, Triple<StringBuilder, StringBuilder, StringBuilder>>() // args, name, id
        var stopped = false
        var failed: String? = null
        val code = try {
            httpPostStreaming(url, mapOf("Authorization" to "Bearer $key"), body.toString(), { sink.isStopRequested() }) { line ->
                if (sink.isStopRequested()) {
                    stopped = true
                    return@httpPostStreaming false
                }
                val t = line.trim()
                if (!t.startsWith("data:")) return@httpPostStreaming true
                val payload = t.substring(5).trim()
                if (payload == "[DONE]") return@httpPostStreaming false
                try {
                    val chunkRoot = JSONObject(payload)
                    // vc106 Rider 2: read usage BEFORE the delta
                    // extraction — a usage chunk may carry no
                    // delta at all, and would be skipped below.
                    val chunkCached = cachedTokensIn(chunkRoot)
                    if (chunkCached > streamedCachedTokens) streamedCachedTokens = chunkCached
                    val delta = chunkRoot.optJSONArray("choices")
                        ?.optJSONObject(0)?.optJSONObject("delta") ?: return@httpPostStreaming true
                    // vc60 G9: reasoning deltas go to the thinking
                    // sink — never onDelta, never the answer text.
                    val rc = optText(delta, "reasoning_content").ifEmpty { optText(delta, "reasoning") }
                    if (rc.isNotEmpty()) {
                        delivered++
                        sink.onThinkingDelta(rc)
                    }
                    val c = delta.opt("content")
                    if (c is String && c.isNotEmpty()) {
                        text.append(c)
                        delivered++
                        sink.onDelta(c)
                    }
                    val tcs = delta.optJSONArray("tool_calls")
                    if (tcs != null) {
                        for (j in 0 until tcs.length()) {
                            val tc = tcs.getJSONObject(j)
                            val idx = tc.optInt("index", j)
                            val acc = toolAcc.getOrPut(idx) { Triple(StringBuilder(), StringBuilder(), StringBuilder()) }
                            // id/name are SET, not appended: a
                            // spec-conformant provider sends them
                            // once, but a cumulative-chunk provider
                            // repeats the whole value per chunk —
                            // appending would concatenate it into
                            // a corrupt id/name. (Arguments ARE
                            // true fragments and keep appending.)
                            if (tc.has("id")) {
                                val v = tc.optString("id")
                                if (v.isNotEmpty()) {
                                    acc.third.setLength(0)
                                    acc.third.append(v)
                                }
                            }
                            val fn = tc.optJSONObject("function")
                            if (fn != null) {
                                if (fn.has("name")) {
                                    val v = fn.optString("name")
                                    if (v.isNotEmpty()) {
                                        acc.second.setLength(0)
                                        acc.second.append(v)
                                    }
                                }
                                if (fn.has("arguments")) acc.first.append(fn.optString("arguments"))
                            }
                        }
                    }
                } catch (e: Exception) {
                    // A malformed chunk is skipped, never fatal to the stream.
                }
                true
            }
        } catch (e: Exception) {
            failed = e.message ?: "stream error"
            -1
        }
        // vc88 Change 22: the helper may have broken its loop
        // on the between-reads poll before any line arrived —
        // honour the sink's stop here too, so that stop still
        // maps to the "stopped" outcome below.
        if (sink.isStopRequested()) stopped = true
        if (stopped) return BrainReply("", emptyList(), "stopped")
        if (failed != null) {
            return if (delivered > 0) BrainReply("", emptyList(), "stream failed: $failed") else null
        }
        if (code !in 200..299) return null // declined before any delta; sendSync surfaces the real error
        val calls = toolAcc.entries.map { (idx, acc) ->
            ToolCall(acc.third.toString().ifEmpty { "call-$idx" }, acc.second.toString(), acc.first.toString().ifEmpty { "{}" })
        }
        return BrainReply(text.toString(), calls, null, cachedTokens = streamedCachedTokens)
    }

    private fun buildGoogleContents(messages: JSONArray): JSONArray {
        val contents = JSONArray()
        for (i in 0 until messages.length()) {
            val m = messages.getJSONObject(i)
            when (m.optString("role")) {
                "user" -> {
                    val parts = JSONArray().put(JSONObject().put("text", m.optString("content")))
                    if (m.has("imageBase64")) {
                        parts.put(
                            JSONObject().put(
                                "inlineData", JSONObject()
                                    .put("mimeType", m.optString("imageMime", "image/png"))
                                    .put("data", m.optString("imageBase64"))
                            )
                        )
                    }
                    contents.put(JSONObject().put("role", "user").put("parts", parts))
                }
                "assistant" -> {
                    val parts = JSONArray()
                    if (m.has("toolCalls")) {
                        // vc135 carry-forward (the turn-shape
                        // fix): prose beside tool calls rides as
                        // a text part, first — before this fix
                        // only the functionCall parts crossed and
                        // the prose was silently dropped.
                        val prose = m.optString("content")
                        if (prose.isNotEmpty()) parts.put(JSONObject().put("text", prose))
                        val src = m.getJSONArray("toolCalls")
                        for (j in 0 until src.length()) {
                            val tc = src.getJSONObject(j)
                            val args = try {
                                JSONObject(tc.optString("argsJson", "{}"))
                            } catch (e: Exception) {
                                JSONObject()
                            }
                            parts.put(
                                JSONObject().put(
                                    "functionCall", JSONObject()
                                        .put("name", tc.optString("name")).put("args", args)
                                )
                            )
                        }
                    } else if (m.optString("content").isNotEmpty()) {
                        parts.put(JSONObject().put("text", m.optString("content")))
                    }
                    contents.put(JSONObject().put("role", "model").put("parts", parts))
                }
                "tool" -> contents.put(
                    JSONObject().put("role", "user")
                        .put(
                            "parts", JSONArray().put(
                                JSONObject().put(
                                    "functionResponse", JSONObject()
                                        .put("name", m.optString("name"))
                                        .put("response", JSONObject().put("result", m.optString("content")))
                                )
                            )
                        )
                )
            }
        }
        return contents
    }

    private fun streamGoogle(
        model: String, key: String,
        system: String, messages: JSONArray, withTools: Boolean,
        sink: NovaChat.StreamSink
    ): BrainReply? {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", buildGoogleContents(messages))
        if (withTools) {
            // vc108 Leg 4: the seat's selected set (gToolsHere), not the whole 18.
            body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", gToolsHere())))
        }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse"
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        var delivered = 0
        var stopped = false
        var failed: String? = null
        val code = try {
            httpPostStreaming(url, mapOf("x-goog-api-key" to key), body.toString(), { sink.isStopRequested() }) { line ->
                if (sink.isStopRequested()) {
                    stopped = true
                    return@httpPostStreaming false
                }
                val t = line.trim()
                if (!t.startsWith("data:")) return@httpPostStreaming true
                val payload = t.substring(5).trim()
                if (payload.isEmpty() || payload == "[DONE]") return@httpPostStreaming true
                try {
                    val parts = JSONObject(payload).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts") ?: return@httpPostStreaming true
                    for (j in 0 until parts.length()) {
                        val p = parts.getJSONObject(j)
                        if (p.has("text")) {
                            val chunk = optText(p, "text")
                            if (chunk.isNotEmpty()) {
                                // vc60 G9: thought-flagged parts are
                                // reasoning — thinking sink only,
                                // never onDelta, never answer text.
                                if (p.optBoolean("thought", false)) {
                                    delivered++
                                    sink.onThinkingDelta(chunk)
                                } else {
                                    text.append(chunk)
                                    delivered++
                                    sink.onDelta(chunk)
                                }
                            }
                        }
                        val fc = p.optJSONObject("functionCall")
                        if (fc != null) {
                            calls.add(
                                ToolCall(
                                    "gcall-${calls.size}", fc.optString("name"),
                                    fc.optJSONObject("args")?.toString() ?: "{}"
                                )
                            )
                        }
                    }
                } catch (e: Exception) {
                    // Malformed chunk skipped, as in the OpenAI-shape leg.
                }
                true
            }
        } catch (e: Exception) {
            failed = e.message ?: "stream error"
            -1
        }
        // vc88 Change 22: the helper may have broken its loop
        // on the between-reads poll before any line arrived —
        // honour the sink's stop here too, so that stop still
        // maps to the "stopped" outcome below.
        if (sink.isStopRequested()) stopped = true
        if (stopped) return BrainReply("", emptyList(), "stopped")
        if (failed != null) {
            return if (delivered > 0) BrainReply("", emptyList(), "stream failed: $failed") else null
        }
        if (code !in 200..299) return null
        return BrainReply(text.toString(), calls, null)
    }

    // ---------- model catalog (§3.3) ----------

    private fun cacheFile(ctx: Context, name: String) = File(ctx.filesDir, name)

    fun readJsonFile(f: File): JSONObject? = try {
        if (f.exists()) JSONObject(f.readText(Charsets.UTF_8)) else null
    } catch (e: Exception) {
        null
    }

    fun assetCatalog(ctx: Context): JSONObject? = try {
        val text = ctx.assets.open("model-catalogs.json").bufferedReader(Charsets.UTF_8).readText()
        JSONObject(text)
    } catch (e: Exception) {
        null
    }

    /** Per-half merge: the half with the later fetchedAt wins. */
    fun mergedCatalog(ctx: Context): JSONObject {
        val asset = assetCatalog(ctx) ?: JSONObject()
        val out = JSONObject(asset.toString())
        val live = readJsonFile(cacheFile(ctx, "nova_model_catalog_v1.json"))
        if (live != null) {
            val liveAt = live.optString("fetchedAt", "")
            if (liveAt > asset.optString("fetchedAt", "")) {
                if (live.has("google")) out.put("google", live.getJSONArray("google"))
                if (live.has("openrouter")) out.put("openrouter", live.opt("openrouter"))
                out.put("fetchedAt", liveAt)
                // vc244 §MERGE-FILLS-FLAGS (owner's order,
                // 2026-12-07): the winning cache's rich entries
                // were written by refreshCatalogs, whose entries
                // before vc244 carried no supported_parameters —
                // so the bundled asset's flags (build 151) never
                // reached the parser on a phone holding a cache.
                // Fill that ONE key per entry from the bundled
                // asset's entry with the same id, wherever the
                // cache entry lacks it and the asset entry
                // carries it. No cache field is overwritten, no
                // entry is added or removed, the google half is
                // untouched, and an id the asset does not flag
                // stays unflagged — levels are never invented.
                try {
                    val assetOr = asset.optJSONArray("openrouter")
                    val flagsById = HashMap<String, JSONArray>()
                    if (assetOr != null) {
                        for (i in 0 until assetOr.length()) {
                            val ae = assetOr.optJSONObject(i) ?: continue
                            val asp = ae.optJSONArray("supported_parameters") ?: continue
                            val aid = ae.optString("id", "")
                            if (aid.isNotEmpty()) flagsById[aid] = asp
                        }
                    }
                    fun fillFlags(arr: JSONArray?) {
                        if (arr == null) return
                        for (i in 0 until arr.length()) {
                            val ce = arr.optJSONObject(i) ?: continue
                            if (ce.has("supported_parameters")) continue
                            val csp = flagsById[ce.optString("id", "")] ?: continue
                            ce.put("supported_parameters", JSONArray(csp.toString()))
                        }
                    }
                    when (val half = out.opt("openrouter")) {
                        is JSONArray -> fillFlags(half)
                        is JSONObject -> fillFlags(half.optJSONArray("models"))
                    }
                } catch (e: Exception) {
                    // A flag fill failure never breaks the merge.
                }
            }
        }
        // vc130: the Abliteration / OpenAI / Anthropic halves
        // and their cache merges are REMOVED with the
        // providers — the merged catalogue carries the Google
        // and OpenRouter halves only. (An old cache file for
        // a removed half, if one sits on a phone, is simply
        // never read again.)
        // vc130: refresh the funnel's resolution cache from
        // the merged OpenRouter half (both shapes: the
        // bundled bare array, the live cache's object).
        try {
            val ids = HashSet<String>()
            fun harvest(arr: JSONArray?) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val id = arr.optJSONObject(i)?.optString("id", "") ?: ""
                    if (id.isNotEmpty()) ids.add(id)
                }
            }
            when (val half = out.opt("openrouter")) {
                is JSONArray -> harvest(half)
                is JSONObject -> harvest(half.optJSONArray("models"))
            }
            // The six picks (design §3, the provider-agnostic
            // rule): the resolution cache also harvests the
            // Google half, so a model listed under either
            // provider resolves by name in any slot.
            harvest(out.optJSONArray("google") ?: out.optJSONArray("gemini"))
            if (ids.isNotEmpty()) catalogueIdCache = ids
        } catch (e: Exception) {
            // A cache-refresh failure never breaks the merge.
        }
        return out
    }

    fun googleModels(ctx: Context): List<JSONObject> {
        // Dual shape: the live cache writes a "google" array; the
        // bundled asset (model-catalogs.json, §3.3) names the same
        // half "gemini". Reading only "google" returned an empty
        // list from the shipped asset — both keys are the one half.
        val merged = mergedCatalog(ctx)
        val arr = merged.optJSONArray("google") ?: merged.optJSONArray("gemini") ?: JSONArray()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }


    /* vc212 (owner order 2026-12-01): localEntries CUT with
       the local brain — the picker's Local group was built
       from NovaLocalModels' pins (deleted), and no surface
       may offer local models now. It had no live caller
       outside this file's catalogue comments. */

    /**
     * vc101: the Nova router's catalogue entries — its pinned
     * seat set, code-pinned in this file (no Context, no
     * catalogue file): one entry per seat, provider
     * "nova-router", the seat model as the id.
     * The picker's Nova group lists these under the router's
     * own row; picking any of them selects the router itself
     * (the seat is chosen per call by kind, never by row).
     */
    /**
     * vc130: the router's catalogue entries are DERIVED from
     * the funnel — the id each entry carries is a model its
     * route chain actually runs, so an owner's
     * changed seat shows itself here instead of the pinned
     * default. With no picks stored the entries are exactly
     * the shipped five; a changed seat's entry names the seat
     * and the owner's id, with the window and prices unstated
     * (the catalogue does not speak for the router's own rows).
     */
    fun routerEntries(): List<ModelEntry> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<ModelEntry>()
        for (pick in Pick.values()) {
            for ((idx, id) in pickChain(pick).withIndex()) {
                if (!seen.add(id)) continue
                val isDefault = id in pickDefaultChain(pick)
                out.add(
                    ModelEntry(
                        provider = "nova-router", id = id,
                        name = "${pickDisplayName(pick)} — ${if (isDefault) pickSlotFriendly(id) else id}",
                        ctx = when (id) {
                            "baidu/ernie-5.5-flash-preview:free" -> 1024000L
                            "openai/gpt-6-sol" -> 1050000L
                            else -> 1000000L
                        },
                        priceClass = if (id == "baidu/ernie-5.5-flash-preview:free") "free" else null,
                        promptPrice = if (id == "baidu/ernie-5.5-flash-preview:free") 0.0 else null,
                        completionPrice = if (id == "baidu/ernie-5.5-flash-preview:free") 0.0 else null,
                        family = "nova-router", category = "", status = "",
                        vision = null, deprecated = false, fromKey = false,
                        inputs = listOf("text"), outputs = listOf("text")
                    )
                )
            }
        }
        return out
    }

    // ---------- unified catalogue entries (composer picker, INV-061..069) ----------
    //
    // One normalised entry shape for the picker and the roles
    // logic, parsed from BOTH catalogue shapes in the wild: the
    // bundled asset (§3.3: "gemini" array + "openrouter" array of
    // rich entries) and the native live cache (nova_model_catalog_
    // v1.json: "google" array + "openrouter" {curated, models}).
    // Prices are carried ONLY where the catalogue itself carries
    // them: a missing price stays null and renders as absent —
    // never as a guessed class (the v14 JS classified a missing
    // price as "paid" through a NaN fall-through; that quirk is
    // deliberately NOT carried — absent data shows as absent).

    data class ModelEntry(
        val provider: String,
        val id: String,
        val name: String,
        val ctx: Long,
        val priceClass: String?, // "free" | "paid" | "dynamic" | null (catalogue carries no price)
        val promptPrice: Double?, // per-token, exactly as catalogued
        val completionPrice: Double?,
        val family: String,
        val category: String, // google: category ("chat_text" default); others ""
        val status: String, // google: "current" | "shutdown" | …; others ""
        val vision: Boolean?, // null = the catalogue does not say
        val deprecated: Boolean,
        val fromKey: Boolean, // google: derived from the owner's key check
        val inputs: List<String>,
        val outputs: List<String>,
        val tools: Boolean? = null, // openrouter: supported_parameters names tools; null = the catalogue does not say
        val reasoning: Boolean? = null // openrouter: supported_parameters names reasoning; null = the catalogue does not say
    )

    /** v14 modelPriceClassOf: free = both 0, dynamic = either -1 sentinel, else paid. Null when either price is absent. */
    fun priceClassOf(prompt: Double?, completion: Double?): String? {
        if (prompt == null || completion == null) return null
        if (prompt == -1.0 || completion == -1.0) return "dynamic"
        if (prompt == 0.0 && completion == 0.0) return "free"
        return "paid"
    }

    // ---------- model sizes (owner, 2026-11-22 04:55 EST) ----------
    // The tab-side data half of the size pop-up: per-model
    // size AVAILABILITY (from the catalogue's own report) +
    // the owner's stored per-model size + the wire where the
    // serving door carries a size control. The chat-side
    // pop-up itself (the card that appears in the chat the
    // first time a sized model serves) is named as this
    // freeze's joint in the freeze report — it is chat
    // machinery, built on this data half, not dropped.

    /** The sizes, in the owner's words: Low / Medium / High. */
    val MODEL_SIZES = listOf("low", "medium", "high")

    /** A size's display name. */
    fun modelSizeName(size: String): String = when (size) {
        "low" -> "Low"
        "medium" -> "Medium"
        "high" -> "High"
        else -> size.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
    }

    /**
     * Whether the catalogue reports sizes for this model:
     * its supported_parameters report names reasoning (the
     * enriched catalogue's own field — [ModelEntry.reasoning]),
     * and a reasoning model's sizes are its effort levels,
     * Low / Medium / High. No report → no sizes, ever —
     * never invented.
     */
    fun modelHasSizes(e: ModelEntry): Boolean = e.reasoning == true

    /** The owner's stored size for [modelId] ("" = none set). */
    fun modelSize(modelId: String): String {
        return try {
            NovaStore.settings().optJSONObject("modelSizes")?.optString(modelId, "") ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    /** Store a reported reasoning effort for [modelId]. OpenRouter
     *  keeps its three established levels; OpenCode Console can
     *  additionally report xhigh/max for a specific model. */
    fun setModelSize(modelId: String, size: String) {
        val v = size.trim().lowercase(Locale.US)
        val allowed = v in MODEL_SIZES ||
            (modelId.startsWith("opencode/") && v in NovaOpenCodeConsole.variants(modelId))
        if (!allowed || modelId.isBlank()) return
        try {
            val st = NovaStore.settings()
            val sizes = st.optJSONObject("modelSizes") ?: JSONObject()
            sizes.put(modelId, v)
            st.put("modelSizes", sizes)
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A size is a preference — never fatal to a call.
        }
    }

    /**
     * The pop-up's gate, for the chat side: a size card is
     * owed for this model when the catalogue reports sizes
     * for it AND no size stands stored yet — the first time
     * the model is recognized in the chat. Once he sets a
     * size it is remembered per model and the card does not
     * re-pop (unless he asks to change it).
     */
    fun modelSizeOwed(e: ModelEntry): Boolean =
        modelHasSizes(e) && modelSize(e.id).isEmpty()

    /**
     * vc238 §PICKER-LEVELS (owner's order, 2026-12-07): the
     * level suffix the chat-bar seat line carries for the
     * model it names — " · Medium" — formed from the model's
     * STORED size (modelSize), named by modelSizeName. A
     * model whose catalogue entry carries no sizes, or with
     * no size stored, gets "" — the seat line shows the model
     * name alone, exactly as before; a level is never
     * invented. The chat-bar picker only: the Settings
     * picker is untouched, and the standing first-serve size
     * card reads and writes this same stored size.
     */
    fun seatLevelSuffix(entry: ModelEntry?): String {
        if (entry == null || !modelHasSizes(entry)) return ""
        val size = modelSize(entry.id)
        return if (size.isEmpty()) "" else " · " + modelSizeName(size)
    }

    /**
     * vc238 §PICKER-LEVELS: the levels the chat-bar picker
     * drop's strip offers under the ON model's row —
     * MODEL_SIZES for a model whose catalogue entry carries
     * sizes, nothing otherwise, so an unsized model shows no
     * strip at all.
     */
    fun sizeStripSizes(entry: ModelEntry?): List<String> =
        if (entry != null && modelHasSizes(entry)) MODEL_SIZES else emptyList()

    /**
     * Whether the serving door carries a size control for
     * the wire: the OpenRouter door takes the reasoning
     * effort on the request (the senders below put the
     * stored size on the wire for it). The Gemini door and
     * the local brain carry no Low/Medium/High control —
     * for those the size card says so plainly instead of
     * pretending (the owner's rule); the stored size still
     * stands, remembered per model.
     */
    fun sizeEffortCarried(doorProvider: String): Boolean = doorProvider == "openrouter" || doorProvider == "opencode"

    private fun numOrNull(o: JSONObject, key: String): Double? {
        if (!o.has(key) || o.isNull(key)) return null
        return try {
            when (val v = o.get(key)) {
                is Number -> v.toDouble()
                is String -> v.toDoubleOrNull()
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun strList(o: JSONObject, vararg keys: String): List<String> {
        for (k in keys) {
            val a = o.optJSONArray(k) ?: continue
            val out = mutableListOf<String>()
            for (i in 0 until a.length()) a.optString(i, "").takeIf { it.isNotEmpty() }?.let { out.add(it) }
            return out
        }
        return emptyList()
    }

    private fun familyOf(id: String): String {
        val i = id.indexOf('/')
        return if (i > 0) id.substring(0, i) else id
    }

    fun providerLabel(provider: String): String = when (provider) {
        "google" -> "Google Gemini"
        "openrouter" -> "OpenRouter"
        "opencode" -> "OpenCode Console"
        // vc101: the router's label is her name — the router is hers.
        "nova-router" -> "Model picks"
        else -> "Local"
    }

    // ---------- provider account state (vc89, Change 3) ----------
    //
    // A provider whose ACCOUNT is known-bad — quota exhausted,
    // out of credit, key rejected — says so in plain words on
    // its picker group instead of its models pretending to run.
    // The seam is pure: it reads only the error state the tree
    // already records (the probe errors below and the two check
    // errors recorded by the catalogue refresh / credit legs).
    // A provider with no recorded bad state gets an empty note —
    // no state is ever invented here. Reachability failures
    // (network error, unreadable reply, no key saved) are NOT
    // account states: the picker's floor lines already state
    // those, so they map to an empty note here.

    /** The last Gemini key-check failure, recorded by [refreshCatalogs] ("" = no bad state recorded). */
    @Volatile var gemCheckError: String = ""

    /** The last OpenRouter catalogue-refresh failure, recorded by [refreshCatalogs] ("" = none). */
    @Volatile var orProbeError: String = ""

    /** The last OpenRouter credit-check failure, recorded by [fetchOpenRouterCredit] ("" = none). */
    @Volatile var orCreditError: String = ""

    /** The recorded check/probe error for [provider], or "" when the tree records none. */
    fun recordedProbeError(provider: String): String = when (provider) {
        "google" -> gemCheckError
        "openrouter" -> orCreditError.ifEmpty { orProbeError }
        // vc118-A: the router's account state is the
        // persisted dead-key record (NovaVault) — a recorded
        // death reads back as its HTTP class so the note
        // below can speak; no record, no note (nothing is
        // invented). (vc101's no-probe-state rule stands for
        // probes; this is the dead record, not a probe.)
        "nova-router" -> if (NovaVault.keyDead(ROUTER_PROVIDER)) "HTTP ${NovaVault.keyDeadCode(ROUTER_PROVIDER)}" else ""
        else -> ""
    }

    /**
     * The plain-words account-state note for [provider] given a
     * recorded [probeError] — quota exhausted / out of credit /
     * key rejected, or "" when the recorded state is not an
     * account state (including no recorded state at all).
     */
    fun providerStateNote(provider: String, probeError: String): String {
        val e = probeError.trim()
        if (e.isEmpty()) return ""
        val l = e.lowercase()
        return when {
            e.contains("402") || l.contains("out of credit") || l.contains("insufficient credit") || l.contains("insufficient funds") ->
                "${providerLabel(provider)} is out of credit — its models can't run until credit is added to the account."
            e.contains("429") || l.contains("resource_exhausted") || l.contains("quota") ||
                l.contains("limit 0") || l.contains("limit: 0") || l.contains("limit=0") ->
                if (provider == "google") {
                    "Gemini's quota is used up — the last check reported the quota at its limit, so Gemini models can't run until the quota resets or the account's plan changes."
                } else {
                    "${providerLabel(provider)}'s quota is used up for now — its models can't run until the quota resets."
                }
            provider == "nova-router" && (e.contains("401") || e.contains("403") || e.contains("402")) ->
                "Nova's built-in key was rejected — the router can't run until a new build carries a working key."
            e.contains("401") || e.contains("403") || l.contains("api key not valid") ||
                l.contains("invalid api key") || l.contains("invalid_api_key") ||
                l.contains("key rejected") || l.contains("unauthorized") || l.contains("authentication") ->
                "The built-in ${providerLabel(provider)} key was rejected — its models can't run until a new build carries a working key."
            else -> ""
        }
    }

    /** The account-state note from the state the tree has actually recorded for [provider]. */
    fun providerStateNote(provider: String): String =
        providerStateNote(provider, recordedProbeError(provider))

    // Google shutdown / deprecation tables (v14 page, verbatim ids).
    val GEMINI_SHUTDOWN = mapOf(
        "gemini-2.0-flash" to "gemini-3.8-flash",
        "gemini-2.0-flash-lite" to "gemini-3.5-flash-lite",
        "gemini-3-pro-preview" to "gemini-4-carbon",
        "imagen-4.0-generate" to "gemini-3.1-flash-image",
        "gemini-robotics-er-1.6-preview" to "gemini-robotics-er-2-preview",
        "gemini-2.5-computer-use-preview-10-2025" to "gemini-3.8-flash",
        "gemini-3.1-flash-lite-preview" to "gemini-3.1-flash-lite"
    )
    val GEMINI_DEPRECATED = mapOf(
        "gemini-2.5-pro" to "gemini-3.8-flash",
        "gemini-2.5-flash" to "gemini-3.5-flash-lite"
    )
    val GEMINI_CAT_LABEL = mapOf(
        "chat_text" to "Chat", "live_audio" to "Live", "image_generation" to "Image",
        "video_generation" to "Video", "tts_audio" to "Text to speech",
        "transcription" to "Transcription", "music_generation" to "Music",
        "agents_tools" to "Agents", "embeddings" to "Embeddings",
        "robotics_specialized" to "Robotics", "specialist" to "Specialist"
    )
    val GEMINI_CAT_ORDER = listOf(
        "chat_text", "live_audio", "image_generation", "video_generation", "tts_audio",
        "transcription", "music_generation", "agents_tools", "embeddings", "robotics_specialized",
        "specialist"
    )

    /** The last Gemini key check (in-memory; a check, never catalogue content).
     *  vc94 Defect 4: [methods] records each returned model's
     *  supportedGenerationMethods as the probe read them — the
     *  evidence the one "can chat" classification derives from. */
    data class GemKeyCheck(
        val ids: Set<String>,
        val chat: Set<String>,
        val total: Int,
        val atMs: Long,
        val methods: Map<String, Set<String>> = emptyMap()
    )

    /**
     * vc94 Defect 4 (owner order 2026-11-19 07:05 EST —
     * "Give all my models"): THE one "can chat"
     * classification for a Gemini model, driven by what the
     * owner's key actually returns whenever a key check
     * exists. Before this seam there were two: the refresh
     * probe counted a model as chat when its
     * supportedGenerationMethods carried generateContent
     * (his key: 65 returned, 50 can chat), while the picker
     * grouped by the bundled catalogue's stored category
     * (28 for chat) — so 22 models his key said could chat
     * rendered as unselectable specialists, and key-returned
     * models missing from the catalogue were listed only
     * when they could chat (the rest were dropped silently).
     *
     * The rule, for an id the key returned:
     *  - generateContent among its methods → "chat_text";
     *  - otherwise the catalogue's own category stands when
     *    it names a non-chat kind (the catalogue knows what
     *    the model is for); when the catalogue calls it a
     *    chat model (or lists it not at all) the methods
     *    decide: embedContent → embeddings, image prediction
     *    → image_generation, video generation →
     *    video_generation, anything else → "specialist" (a
     *    real group of its own — listed, counted, honestly
     *    unselectable, never dropped).
     * For an id the key did NOT return (or when no check
     * exists) the catalogue's category stands untouched —
     * the picker's "Not returned by your key" rule keeps
     * governing those rows exactly as shipped.
     */
    fun geminiCategoryFor(id: String, catalogueCategory: String, check: GemKeyCheck?): String {
        if (check == null || id !in check.ids) return catalogueCategory
        if (id in check.chat) return "chat_text"
        if (catalogueCategory != "chat_text" && GEMINI_CAT_LABEL.containsKey(catalogueCategory)) {
            return catalogueCategory
        }
        val m = check.methods[id] ?: emptySet()
        return when {
            "embedContent" in m || "batchEmbedContents" in m -> "embeddings"
            "generateImage" in m || "predict" in m -> "image_generation"
            "generateVideo" in m -> "video_generation"
            else -> "specialist"
        }
    }

    /** True when [id] can hold this chat under the one classification ([geminiCategoryFor]). */
    fun geminiCanChat(id: String, catalogueCategory: String, check: GemKeyCheck?): Boolean =
        geminiCategoryFor(id, catalogueCategory, check) == "chat_text"

    @Volatile var gemKeyCheck: GemKeyCheck? = null

    /** vc118-A (Track P, design §8.2): whether the persisted
     *  Gemini check has been loaded this process. */
    @Volatile private var gemCheckLoaded: Boolean = false

    /**
     * vc118-A (Track P, design §8.2): load the persisted
     * Gemini key check (nova_model_catalog_gemini_check_v1.json,
     * written by [refreshCatalogs] on every successful check)
     * into [gemKeyCheck] at first catalogue read, so the
     * key-returned extras in [googleEntries] survive process
     * death and the Gemini section's live list IS the live
     * list. One-shot per process; a missing or unreadable
     * file leaves the in-memory check as it stands (null
     * until a refresh runs) — the bundled list remains the
     * floor, exactly as before vc118.
     */
    fun ensureGemCheckLoaded(ctx: Context) {
        if (gemCheckLoaded) return
        gemCheckLoaded = true
        if (gemKeyCheck != null) return
        val root = readJsonFile(cacheFile(ctx, "nova_model_catalog_gemini_check_v1.json")) ?: return
        try {
            val idsArr = root.optJSONArray("ids") ?: return
            val ids = linkedSetOf<String>()
            for (i in 0 until idsArr.length()) idsArr.optString(i, "").takeIf { it.isNotEmpty() }?.let { ids.add(it) }
            if (ids.isEmpty()) return
            val chatArr = root.optJSONArray("chat")
            val chat = linkedSetOf<String>()
            if (chatArr != null) for (i in 0 until chatArr.length()) chatArr.optString(i, "").takeIf { it.isNotEmpty() }?.let { chat.add(it) }
            val methodsObj = root.optJSONObject("methods")
            val methods = linkedMapOf<String, Set<String>>()
            if (methodsObj != null) {
                val keys = methodsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val a = methodsObj.optJSONArray(k) ?: continue
                    val s = linkedSetOf<String>()
                    for (j in 0 until a.length()) a.optString(j, "").takeIf { it.isNotEmpty() }?.let { s.add(it) }
                    methods[k] = s
                }
            }
            gemKeyCheck = GemKeyCheck(ids, chat, ids.size, root.optLong("atMs", 0L), methods)
        } catch (e: Exception) {
            // An unreadable check file is no check — the
            // bundled list stands, exactly as before vc118.
        }
    }

    fun googleEntries(ctx: Context): List<ModelEntry> {
        ensureGemCheckLoaded(ctx)
        val out = mutableListOf<ModelEntry>()
        val seen = HashSet<String>()
        // vc94 Defect 4: the key check is read BEFORE the
        // catalogue loop — every entry's category is the ONE
        // classification (geminiCategoryFor) from the start,
        // so the list the picker groups is already the list
        // the probe counted.
        val check = gemKeyCheck
        for (m in googleModels(ctx)) {
            val id = m.optString("id", "")
            if (id.isEmpty() || !seen.add(id)) continue
            out.add(
                ModelEntry(
                    provider = "google", id = id,
                    name = m.optString("name", id),
                    ctx = 0, priceClass = null, promptPrice = null, completionPrice = null,
                    family = "google",
                    category = geminiCategoryFor(
                        id,
                        m.optString("category", m.optString("cat", "chat_text")),
                        check
                    ),
                    status = m.optString("status", "current"),
                    vision = null, deprecated = GEMINI_DEPRECATED.containsKey(id),
                    fromKey = false, inputs = emptyList(), outputs = emptyList()
                )
            )
        }
        // Key-derived extras: EVERY model the owner's own key
        // returned that the catalog does not list (v14
        // gemExtra carried only the chat ones; vc94 Defect 4 —
        // "Give all my models": a key-returned specialist is
        // listed under its derived category, never dropped).
        if (check != null) {
            for (id in check.ids.sorted()) {
                if (!seen.add(id)) continue
                out.add(
                    ModelEntry(
                        provider = "google", id = id, name = id,
                        ctx = 0, priceClass = null, promptPrice = null, completionPrice = null,
                        family = "google",
                        category = geminiCategoryFor(id, "", check),
                        status = "current",
                        vision = null, deprecated = false, fromKey = true,
                        inputs = emptyList(), outputs = emptyList()
                    )
                )
            }
        }
        return out
    }

    fun orEntries(ctx: Context): List<ModelEntry> {
        val out = mutableListOf<ModelEntry>()
        val seen = HashSet<String>()
        fun addRich(e: JSONObject) {
            val id = e.optString("id", "")
            if (id.isEmpty() || !seen.add(id)) return
            val pricing = e.optJSONObject("pricing")
            val prompt = if (pricing != null) numOrNull(pricing, "prompt") else numOrNull(e, "promptPrice")
            val completion = if (pricing != null) numOrNull(pricing, "completion") else numOrNull(e, "completionPrice")
            val pc = if (e.has("pc")) e.optString("pc", "").ifEmpty { null } else priceClassOf(prompt, completion)
            out.add(
                ModelEntry(
                    provider = "openrouter", id = id,
                    name = e.optString("name", id),
                    ctx = when {
                        e.has("ctx") -> e.optLong("ctx", 0)
                        e.has("context_length") -> e.optLong("context_length", 0)
                        else -> 0
                    },
                    priceClass = pc, promptPrice = prompt, completionPrice = completion,
                    family = e.optString("family", "").ifEmpty { familyOf(id) },
                    category = "", status = "",
                    vision = null, deprecated = false, fromKey = false,
                    inputs = strList(e, "input_modalities", "inputs"),
                    outputs = strList(e, "output_modalities", "outputs"),
                    tools = if (e.has("supported_parameters")) {
                        val sp = strList(e, "supported_parameters")
                        sp.contains("tools") || sp.contains("tool_choice")
                    } else null,
                    reasoning = if (e.has("supported_parameters")) {
                        val sp = strList(e, "supported_parameters")
                        sp.contains("reasoning") || sp.contains("include_reasoning")
                    } else null
                )
            )
        }
        when (val half = mergedCatalog(ctx).opt("openrouter")) {
            is JSONArray -> for (i in 0 until half.length()) half.optJSONObject(i)?.let { addRich(it) }
            is JSONObject -> {
                val models = half.optJSONArray("models") ?: JSONArray()
                for (i in 0 until models.length()) models.optJSONObject(i)?.let { addRich(it) }
                // Curated ids with no rich entry ride as bare rows:
                // id only, no price — absent shows as absent.
                val curated = half.optJSONArray("curated") ?: JSONArray()
                for (i in 0 until curated.length()) {
                    val e = curated.optJSONObject(i) ?: continue
                    val id = e.optString("id", "")
                    if (id.isEmpty() || !seen.add(id)) continue
                    out.add(
                        ModelEntry(
                            provider = "openrouter", id = id, name = id, ctx = 0,
                            priceClass = null, promptPrice = null, completionPrice = null,
                            family = familyOf(id), category = "", status = "",
                            vision = null, deprecated = false, fromKey = false,
                            inputs = emptyList(), outputs = emptyList()
                        )
                    )
                }
            }
        }
        return out
    }

    // ---------- catalogue refresh (INV-065/069) ----------

    @Volatile private var refreshing = false

    data class RefreshResult(val notes: List<String>, val orOk: Boolean, val gemChecked: Boolean, val alreadyRunning: Boolean = false)

    private fun httpGet(url: String, headers: Map<String, String>): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        return code to text
    }

    /**
     * Re-fetch the provider catalogues on demand (blocking; worker
     * thread). The v14 provenance law holds per half: the
     * OpenRouter leg is the only CONTENT refresh — it alone moves
     * the cache and its stamp; the Gemini leg is a KEY CHECK (it
     * records which models the owner's key returns; it never
     * replaces the Gemini content half). The cache is written
     * once, after both legs settle, and only when the OpenRouter
     * leg succeeded. A failed leg changes nothing but the note.
     */
    fun refreshCatalogs(ctx: Context): RefreshResult {
        if (refreshing) {
            return RefreshResult(listOf("A refresh is already running."), orOk = false, gemChecked = false, alreadyRunning = true)
        }
        refreshing = true
        try {
            val notes = mutableListOf<String>()
            var orOk = false
            var orRich: JSONArray? = null
            try {
                val (code, text) = httpGet("https://openrouter.ai/api/v1/models", emptyMap())
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                val data = JSONObject(text).optJSONArray("data") ?: JSONArray()
                if (data.length() == 0) throw IllegalStateException("empty reply")
                val rich = JSONArray()
                for (i in 0 until data.length()) {
                    val m = data.optJSONObject(i) ?: continue
                    val id = m.optString("id", "")
                    if (id.isEmpty()) continue
                    val arch = m.optJSONObject("architecture")
                    val o = JSONObject()
                        .put("id", id)
                        .put("name", m.optString("name", id))
                        .put("ctx", m.optLong("context_length", 0))
                        .put("context_length", m.optLong("context_length", 0))
                        .put("input_modalities", arch?.optJSONArray("input_modalities") ?: JSONArray())
                        .put("output_modalities", arch?.optJSONArray("output_modalities") ?: JSONArray())
                    val pricing = m.optJSONObject("pricing")
                    if (pricing != null) o.put("pricing", pricing)
                    // vc244 §REFRESH-CARRIES-FLAGS (owner's order,
                    // 2026-12-07): the API object's own
                    // supported_parameters array rides into the
                    // rich entry verbatim when the API carries
                    // one — the field the catalogue parser reads
                    // the model's reasoning report (and so its
                    // Low / Medium / High sizes) from. Before this
                    // build the refresh dropped it, so every
                    // refreshed cache entry read as a model the
                    // catalogue says nothing about.
                    val sp = m.optJSONArray("supported_parameters")
                    if (sp != null) o.put("supported_parameters", sp)
                    rich.put(o)
                }
                if (rich.length() == 0) throw IllegalStateException("empty reply")
                orRich = rich
                orOk = true
                orProbeError = ""
            } catch (e: Exception) {
                // vc89 (Change 3): record the failure as the
                // provider's check state — providerStateNote
                // reads it for the picker's account-state badge.
                orProbeError = e.message ?: ""
                notes.add("OpenRouter refresh failed (${e.message}) — keeping the previous list.")
            }
            var gemChecked = false
            val gKey = NovaVault.plainKey("google")
            if (gKey.isNotEmpty()) {
                try {
                    val ids = linkedSetOf<String>()
                    val chat = linkedSetOf<String>()
                    // vc94 Defect 4: the probe also records each
                    // model's methods — the classification
                    // evidence (geminiCategoryFor) — and the
                    // reported total is the SET count, so the
                    // probe line and the picker's counts are
                    // counting the same models by construction
                    // (a page overlap can no longer inflate the
                    // "returned" number past the listed one).
                    val methods = linkedMapOf<String, Set<String>>()
                    var token: String? = null
                    var pages = 0
                    do {
                        val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000" +
                            (if (token != null) "&pageToken=" + java.net.URLEncoder.encode(token, "UTF-8") else "")
                        val (code, text) = httpGet(url, mapOf("x-goog-api-key" to gKey))
                        if (code !in 200..299) throw IllegalStateException("HTTP $code")
                        val d = JSONObject(text)
                        val ms = d.optJSONArray("models") ?: JSONArray()
                        for (i in 0 until ms.length()) {
                            val mm = ms.optJSONObject(i) ?: continue
                            val id = mm.optString("name", "").removePrefix("models/")
                            if (id.isEmpty()) continue
                            ids.add(id)
                            val meth = mm.optJSONArray("supportedGenerationMethods")
                            val mset = linkedSetOf<String>()
                            if (meth != null) {
                                for (j in 0 until meth.length()) {
                                    val mv = meth.optString(j)
                                    if (mv.isNotEmpty()) mset.add(mv)
                                }
                            }
                            methods[id] = mset
                            if ("generateContent" in mset) chat.add(id)
                        }
                        token = d.optString("nextPageToken", "").ifEmpty { null }
                        pages++
                    } while (token != null && pages < 10)
                    gemKeyCheck = GemKeyCheck(ids, chat, ids.size, System.currentTimeMillis(), methods)
                    // vc118-A (Track P, design §8.2): persist
                    // the check — {fetchedAt, atMs, ids, chat,
                    // methods} — so the key-returned extras
                    // survive process death (the loader is
                    // ensureGemCheckLoaded). A write failure
                    // does not fail the check itself.
                    try {
                        val methodsJson = JSONObject()
                        for ((k, v) in methods) {
                            val a = JSONArray()
                            for (m in v) a.put(m)
                            methodsJson.put(k, a)
                        }
                        val payload = JSONObject()
                            .put("fetchedAt", java.time.Instant.now().toString())
                            .put("atMs", gemKeyCheck!!.atMs)
                            .put("ids", JSONArray(ids.toList()))
                            .put("chat", JSONArray(chat.toList()))
                            .put("methods", methodsJson)
                        cacheFile(ctx, "nova_model_catalog_gemini_check_v1.json")
                            .writeText(payload.toString(), Charsets.UTF_8)
                        gemCheckLoaded = true
                    } catch (e: Exception) {
                    }
                    gemChecked = true
                    gemCheckError = ""
                    NovaVault.clearKeyFailure("google")
                    notes.add("Gemini checked against your key: ${ids.size} returned, ${chat.size} can chat.")
                } catch (e: Exception) {
                    // vc89 (Change 3): record the failure as the
                    // provider's check state (a quota failure —
                    // HTTP 429 / RESOURCE_EXHAUSTED — is what
                    // providerStateNote badges on the group).
                    gemCheckError = e.message ?: ""
                    // vc118-A: a 401/403/402 from the check is
                    // the built-in Google key dying — record it.
                    recordKeyOutcome("google", gemCheckError)
                    notes.add("Gemini check failed (${e.message}) — snapshot kept.")
                }
            } else {
                notes.add("Gemini list is the bundled snapshot — no built-in Google key in this build to check it against.")
            }
            if (orOk) {
                try {
                    // The google half is carried through unchanged
                    // (the Gemini leg is a check, not content); the
                    // openrouter half is the fresh rich list.
                    val googleHalf = JSONArray()
                    for (m in googleModels(ctx)) {
                        googleHalf.put(
                            JSONObject()
                                .put("id", m.optString("id", ""))
                                .put("name", m.optString("name", ""))
                                .put("category", m.optString("category", m.optString("cat", "chat_text")))
                                .put("status", m.optString("status", "current"))
                        )
                    }
                    val payload = JSONObject()
                        .put("fetchedAt", java.time.Instant.now().toString())
                        .put("google", googleHalf)
                        .put("openrouter", JSONObject().put("models", orRich))
                    cacheFile(ctx, "nova_model_catalog_v1.json")
                        .writeText(payload.toString(), Charsets.UTF_8)
                    notes.add("OpenRouter list refreshed (${orRich?.length() ?: 0} models).")
                } catch (e: Exception) {
                    notes.add("The refreshed list could not be saved on this phone (${e.message}) — the previous list stays.")
                }
            }
            return RefreshResult(notes, orOk, gemChecked)
        } finally {
            refreshing = false
        }
    }

    /** Provenance line for the picker's meta row — per half, from the files themselves. */
    fun catalogSourceText(ctx: Context): String {
        val asset = assetCatalog(ctx)
        val generated = asset?.optString("generated", "") ?: ""
        val live = readJsonFile(cacheFile(ctx, "nova_model_catalog_v1.json"))
        val liveAt = live?.optString("fetchedAt", "") ?: ""
        return if (live != null && liveAt.isNotEmpty()) {
            "refreshed copy · $liveAt (bundled snapshot ${generated.ifEmpty { "undated" }})"
        } else {
            "bundled snapshot" + if (generated.isNotEmpty()) " · $generated" else ""
        }
    }

    /** One catalogue section's provenance facts for the
     *  Settings picker's per-section line (vc118-A Track P,
     *  design §8.3 — [catalogSourceText] extended per
     *  section; the global text above is unchanged). */
    data class CatalogSectionSource(
        val live: Boolean,
        val fetchedAt: String,
        val bundledDate: String,
        val failure: String
    )

    /**
     * The provenance of ONE provider's list: live when a
     * fresh cache backs it (with that cache's stamp), else
     * the bundled snapshot with the section's last recorded
     * refresh failure. Gemini's "live" is its persisted key
     * check (P-B1) — the check IS that section's live list.
     */
    fun catalogSectionSource(ctx: Context, provider: String): CatalogSectionSource {
        val bundled = assetCatalog(ctx)?.optString("generated", "") ?: ""
        return when (provider) {
            "google" -> {
                ensureGemCheckLoaded(ctx)
                val check = gemKeyCheck
                if (check != null) {
                    CatalogSectionSource(true, java.time.Instant.ofEpochMilli(check.atMs).toString(), bundled, "")
                } else {
                    CatalogSectionSource(false, "", bundled, gemCheckError)
                }
            }
            "openrouter" -> {
                val liveFile = readJsonFile(cacheFile(ctx, "nova_model_catalog_v1.json"))
                val at = liveFile?.optString("fetchedAt", "") ?: ""
                if (liveFile != null && at.isNotEmpty()) {
                    CatalogSectionSource(true, at, bundled, "")
                } else {
                    CatalogSectionSource(false, "", bundled, orProbeError)
                }
            }
            else -> CatalogSectionSource(false, "", bundled, "")
        }
    }

    /**
     * The newest fetchedAt across the catalogue caches the
     * picker refreshes (epoch ms; 0 when none) — the
     * Settings picker's 24-hour staleness clock reads this
     * at picker open (design §8.3).
     */
    fun newestCatalogFetchedAtMs(ctx: Context): Long {
        var newest = 0L
        fun stamp(name: String) {
            val f = readJsonFile(cacheFile(ctx, name)) ?: return
            val at = f.optString("fetchedAt", "")
            if (at.isEmpty()) return
            try {
                val ms = java.time.Instant.parse(at).toEpochMilli()
                if (ms > newest) newest = ms
            } catch (e: Exception) {
            }
        }
        stamp("nova_model_catalog_v1.json")
        stamp("nova_model_catalog_abl_v1.json")
        stamp("nova_model_catalog_openai_v1.json")
        stamp("nova_model_catalog_anth_v1.json")
        ensureGemCheckLoaded(ctx)
        val checkAt = gemKeyCheck?.atMs ?: 0L
        if (checkAt > newest) newest = checkAt
        return newest
    }

    // ---------- OpenRouter credit line (INV-071, in the sheet) ----------

    data class CreditResult(val ok: Boolean, val hasKey: Boolean, val line: String)

    /**
     * Fetch the OpenRouter key's usage/limit state (blocking;
     * worker thread). No key → an honest can't-read line, no call.
     * Any failure → "couldn't fetch it just now", never a number
     * the provider did not send. Fields the reply omits are
     * omitted from the line — nothing is filled in.
     */
    fun fetchOpenRouterCredit(): CreditResult {
        val key = NovaVault.plainKey("openrouter")
        if (key.isEmpty()) {
            return CreditResult(false, hasKey = false, line = "OpenRouter credit: can't read it — this build carries no built-in OpenRouter key.")
        }
        return try {
            val (code, text) = httpGet("https://openrouter.ai/api/v1/auth/key", mapOf("Authorization" to "Bearer $key"))
            if (code !in 200..299) {
                // vc89 (Change 3): record the credit check's
                // failure as check state — an HTTP 402 here is
                // the out-of-credit state providerStateNote
                // badges on the OpenRouter group.
                orCreditError = "HTTP $code"
                // vc118-A: the same failure is a dead-key
                // record when it is a 401/403/402.
                NovaVault.recordKeyFailure("openrouter", code)
                throw IllegalStateException("HTTP $code")
            }
            val d = JSONObject(text).optJSONObject("data")
                ?: return CreditResult(false, hasKey = true, line = "OpenRouter key usage: couldn't fetch it just now.")
            val parts = mutableListOf<String>()
            numOrNull(d, "usage")?.let { parts.add("$${"%.2f".format(java.util.Locale.US, it)} used") }
            if (!d.has("limit") || d.isNull("limit")) {
                parts.add("no set limit")
            } else {
                numOrNull(d, "limit")?.let { parts.add("of a $${"%.2f".format(java.util.Locale.US, it)} limit") }
            }
            numOrNull(d, "limit_remaining")?.let { parts.add("$${"%.2f".format(java.util.Locale.US, it)} remaining") }
            val reset = d.optString("limit_reset", "")
            if (reset.isNotEmpty()) parts.add("limit resets $reset")
            val line = "OpenRouter key: " +
                (if (parts.isEmpty()) "usage not reported by OpenRouter" else parts.joinToString(" • ")) +
                (if (d.optBoolean("is_free_tier", false)) " • free tier" else "")
            orCreditError = ""
            NovaVault.clearKeyFailure("openrouter")
            CreditResult(true, hasKey = true, line = line)
        } catch (e: Exception) {
            CreditResult(false, hasKey = true, line = "OpenRouter key usage: couldn't fetch it just now — check the connection and that the key is valid.")
        }
    }

    // ---------- roles & models (INV-070) ----------

    data class RoleAssignment(
        val role: String, val tier: String, // "deciding" | "executor"
        val provider: String, val model: String, val reason: String,
        val chain: List<Pair<String, String>>
    )

    private val DECIDING_RE = Regex("plan|review|synth|decid|judg|debug|architect", RegexOption.IGNORE_CASE)

    fun tierForRole(role: String): String = if (DECIDING_RE.containsMatchIn(role)) "deciding" else "executor"

    /** This phone's size class from its measured profile (v14 e3SizeClass). (vc212: read from NovaDeviceProfile direct — NovaFallback.profile, its old reader, is deleted with the local brain; the measured profile is the source.) */
    fun sizeClass(ctx: Context): String {
        val totalBytes = try {
            JSONObject(NovaDeviceProfile.profileJson(ctx)).optLong("totalRamBytes", 0)
        } catch (e: Exception) {
            0L
        }
        if (totalBytes <= 0) return "unknown"
        // Decimal GB — the same unit the tier ladder uses, so
        // the size class and the ladder can never disagree.
        val ramGB = totalBytes / 1_000_000_000.0
        return when {
            ramGB <= 4.5 -> "small"
            ramGB <= 8.5 -> "medium"
            else -> "large"
        }
    }

    private fun providerPickModel(provider: String): String {
        val s = NovaStore.settings()
        return when (provider) {
            "google" -> s.optString("googleModel", "gemini-3.8-flash")
            "openrouter" -> s.optString("orModel", "openrouter/auto")
            "opencode" -> s.optString("opencodeModel", "opencode/kimi-k3")
            "nova-router" -> s.optString("routerModel", "nova-router")
            else -> ""
        }
    }

    /** Role-catalogue entries with a computable cost (prompt+completion), v14 e3CatalogueEntries. */
    private fun roleEntries(ctx: Context, provider: String): List<Pair<ModelEntry, Double?>> =
        when (provider) {
            "google" -> googleEntries(ctx)
                .filter { it.category == "chat_text" && it.status != "shutdown" }
                .map { it to null }
            "openrouter" -> orEntries(ctx)
                .filter { it.outputs.isEmpty() || it.outputs.contains("text") }
                .map { e ->
                    val cost = if (e.promptPrice != null && e.completionPrice != null && e.promptPrice >= 0 && e.completionPrice >= 0) {
                        e.promptPrice + e.completionPrice
                    } else null
                    e to cost
                }
            "opencode" -> NovaOpenCodeConsole.entries(ctx)
                .filter { NovaOpenCodeConsole.isSelectable(it.id) }
                .map { e ->
                e to if (e.priceClass == "free") 0.0 else null
            }
            // vc101: the router's catalogue IS its pinned seat
            // set — never the peer provider's catalogue.
            "nova-router" -> routerEntries().map { e -> e to null }
            else -> emptyList()
        }

    /** The cheapest capable model in the provider's OWN catalogue (v14 e3CheapModelFor); null when the catalogue prices nothing. */
    fun cheapModelFor(ctx: Context, provider: String): String? {
        val priced = roleEntries(ctx, provider).filter { it.second != null && it.first.id != "openrouter/auto" }
        if (priced.isEmpty()) return null
        val sorted = if (sizeClass(ctx) == "small") {
            val capable = priced.filter { it.first.ctx >= 4096 }
            val pool = capable.ifEmpty { priced }
            pool.sortedWith(compareBy<Pair<ModelEntry, Double?>> { it.second }.thenBy { if (it.first.ctx == 0L) Long.MAX_VALUE else it.first.ctx })
        } else {
            priced.sortedWith(compareBy<Pair<ModelEntry, Double?>> { it.second }.thenByDescending { it.first.ctx })
        }
        return sorted.firstOrNull()?.first?.id
    }

    private fun chainFrom(ctx: Context, provider: String, model: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val seen = HashSet<String>()
        fun push(p: String, m: String) {
            if (m.isEmpty()) return // vc212: the "local" skip leaves with the local brain — chainFrom only ever pushes cloud providers now
            if (!NovaVault.keyUsable(p)) return
            if (!seen.add("$p|$m")) return
            out.add(p to m)
        }
        push(provider, model)
        push(provider, providerPickModel(provider))
        // vc80 (T5): the walk order is CLOUD_IDS order — the
        // incumbents' google → openrouter → abliteration order is
        // preserved, the new legs follow in registry order.
        for (p in CLOUD_IDS) {
            if (p != provider) push(p, providerPickModel(p))
        }
        return out
    }

    /**
     * The role assignment, exactly the v14 rule: deciding roles
     * (plan/review/synthesis/judgement/debug/architecture) run
     * the owner's selected model; executor (mechanical) roles run
     * the cheapest capable model in the SAME provider's catalogue,
     * or the selected model when the catalogue names none. Roles
     * never switch provider silently — the fallback chain holds
     * only providers whose key is saved on this phone, and the
     * dispatch legs (sendSyncForRole / sendStreamingForRole /
     * dispatchSync / dispatchStreaming) send on this assignment
     * and walk only this chain on a provider error.
     */
    fun assignForRole(ctx: Context, role: String): RoleAssignment {
        val tier = tierForRole(role)
        // vc130: the assignment reads the EFFECTIVE pick —
        // router picked but switched off assigns on the
        // single provider pick, never on a seat.
        val (prov, _) = effectivePick()
        // vc101: under a router pick the assignment NAMES the
        // router's seat for this role — deciding roles take
        // the planning seat, everything else the working seat
        // — with an EMPTY chain: the router dispatch is
        // terminal and never walks. (Auxiliary role calls
        // dispatch on the working seat itself; see the doors.)
        if (prov == ROUTER_PROVIDER) {
            val rolePick = pickForRole(role)
            return RoleAssignment(
                role, tier, ROUTER_PROVIDER, pickSlot(rolePick, 0),
                "the model picks are picked — its ${pickDisplayName(rolePick)} pick does this work.",
                emptyList()
            )
        }
        // vc212: the local-assignment branch leaves with the
        // local brain — the effective pick here is a cloud
        // provider (the router returned above), so this point
        // is only ever reached on a cloud provider.
        val selected = providerPickModel(prov)
        val (model, reason) = if (tier == "deciding") {
            selected to "Deciding role — your selected model does the planning, review and synthesis."
        } else {
            val cheap = cheapModelFor(ctx, prov)
            if (cheap != null && cheap != selected) {
                cheap to "Executor role — the cheapest capable model in ${providerLabel(prov)}'s own catalogue does the mechanical work."
            } else {
                selected to "Executor role — that provider's catalogue names no cheaper capable model, so your selected model does this work too. No silent switch to another provider."
            }
        }
        return RoleAssignment(role, tier, prov, model, reason, chainFrom(ctx, prov, model))
    }

    // ---------- turn dispatch decision (vc60 G17, INV-070 live) ----------
    //
    // A chat turn has TWO phases with two model seats:
    //  - DECIDING (planning / tool decisions): the role-assigned
    //    model — assignForRole(TURN_ROLE "planner") resolved
    //    against provider availability;
    //  - ANSWERING (the reply the owner reads): the owner's
    //    picked model, ALWAYS the first choice — role dispatch
    //    never silently overrides an explicit pick.
    // decideTurnDispatch is the PURE decision (no Context, no
    // vault, no store) the live wrapper and the host fixture
    // share: availability is an input set of provider ids that
    // hold a key. A phase whose first choice is unavailable
    // substitutes the first available entry of the role's
    // fallback chain and SAYS so in fallbackNote; when nothing
    // is available both seats keep their first choices (no
    // model is invented) and the note says the call will
    // surface its real error. Runtime provider failures (a
    // keyed provider answering with an error) are a second,
    // separate fallback: the dispatch legs walk the chain and
    // BrainReply.dispatch.chainIndex names the step that
    // actually answered — NovaChat turns that into the step's
    // fallback wording too.

    data class TurnDispatch(
        val decidingProvider: String, val decidingModel: String,
        val answeringProvider: String, val answeringModel: String,
        val fallbackNote: String?
    )

    fun decideTurnDispatch(
        pickedProvider: String, pickedModel: String,
        roleProvider: String, roleModel: String,
        chain: List<Pair<String, String>>,
        available: Set<String>,
        turnClass: TurnClass,
        deliberation: Boolean = false
    ): TurnDispatch {
        // vc101: the router's two-phase seats, pure and
        // additive — the deciding phase is the planning seat,
        // the answering phase the working seat, and
        // availability is the router's own key alone (the
        // live wrapper passes it as the available set). With
        // no router key both seats keep their first choices
        // and the note says the call surfaces its real error —
        // which is the router's exact no-key refusal.
        // vc110: a TALK turn's two phases are BOTH the talk
        // seat — deciding model == answering model, so
        // needsAnsweringPass is false for the talk turn's own
        // reply by its own inequality and ERNIE's text stands
        // as the answer in one call. A WORK turn keeps the
        // shipped planning/working pair, byte-identical.
        if (pickedProvider == ROUTER_PROVIDER) {
            val note = if (ROUTER_PROVIDER in available) null
                else "no provider with a saved key is available — the calls will surface their real error"
            // the six picks: both phases ride the Main pick —
            // deciding == answering == the pick's primary, so no
            // separate answering pass runs for a picks turn; the
            // walk itself is the pick's fallback mechanism.
            val primary = pickSlot(Pick.MAIN, 0)
            return TurnDispatch(ROUTER_PROVIDER, primary, ROUTER_PROVIDER, primary, note)
        }
        // vc212: the local-collapse arm leaves with the local
        // brain — neither the picked nor the role provider can
        // be "local" now (pick() normalises it; assignForRole
        // never returns it).
        val notes = mutableListOf<String>()
        fun seat(first: Pair<String, String>, phase: String, firstName: String): Pair<String, String> {
            if (first.first in available) return first
            val sub = chain.firstOrNull { it.first in available && it.second.isNotEmpty() }
            if (sub != null) {
                notes.add(
                    "$phase model $firstName (${first.first} · ${first.second}) is not available — " +
                        "$phase fell back to ${sub.first} · ${sub.second}"
                )
                return sub
            }
            return first
        }
        val deciding = seat(roleProvider to roleModel, "deciding", "the role-assigned model")
        val answering = seat(pickedProvider to pickedModel, "answering", "your picked model")
        if (notes.isEmpty() && (roleProvider !in available && pickedProvider !in available)) {
            notes.add("no provider with a saved key is available — the calls will surface their real error")
        }
        return TurnDispatch(
            deciding.first, deciding.second,
            answering.first, answering.second,
            if (notes.isEmpty()) null else notes.joinToString("; ")
        )
    }

    /** The live turn dispatch: pick + planner assignment + the providers that hold a key on this phone. [turnClass] is the turn's vc110 latch, passed through to the pure decision; [deliberation] is the per-turn deliberation latch, passed through the same way. */
    fun turnDispatch(ctx: Context, turnClass: TurnClass, deliberation: Boolean = false): TurnDispatch {
        // vc130: the live wrapper reads the EFFECTIVE pick,
        // so a switched-off router dispatches as the single
        // OpenRouter pick it falls back to.
        val (prov, model) = effectivePick()
        val a = assignForRole(ctx, "planner")
        // vc101: under a router pick, availability is the
        // router's own key alone — the cloud providers' keys
        // say nothing about whether the router can run.
        val available = if (prov == ROUTER_PROVIDER) {
            if (routerCanRun()) setOf(ROUTER_PROVIDER) else emptySet()
        } else if (prov == NOVA1_PROVIDER) {
            if (routerCanRun()) setOf(NOVA1_PROVIDER) else emptySet()
        } else {
            CLOUD_IDS.filter { NovaVault.keyUsable(it) }.toSet()
        }
        return decideTurnDispatch(prov, model, a.provider, a.model, a.chain, available, turnClass, deliberation)
    }

    /**
     * True when the model that ACTUALLY produced a turn's
     * terminal (tool-free) reply is not the dispatch's answering
     * seat — the one case where the deciding call's text may not
     * stand as the answer and NovaChat runs a separate answering
     * pass on the pick. Pure, so the fixture proves the trigger.
     */
    fun needsAnsweringPass(actualProvider: String, actualModel: String, dispatch: TurnDispatch): Boolean =
        actualProvider != dispatch.answeringProvider || actualModel != dispatch.answeringModel

    /**
     * The brain step's done line for a turn (vc60 G17): names
     * the model that did EACH phase — one seat named once when
     * the same model did both, both seats when they differ —
     * plus the fallback note when either phase fell back. Pure;
     * NovaChat feeds it the ACTUAL phase models (from each
     * call's Dispatch record), never the plan alone.
     */
    fun turnPhaseLine(
        decidingProvider: String, decidingModel: String,
        answeringProvider: String, answeringModel: String,
        fallbackNote: String?
    ): String {
        val base = if (decidingProvider == answeringProvider && decidingModel == answeringModel) {
            "deciding + answering: $decidingProvider / $decidingModel · role planner (deciding)"
        } else {
            "deciding: $decidingProvider / $decidingModel · role planner (deciding) — " +
                "answering: $answeringProvider / $answeringModel · your pick"
        }
        return if (fallbackNote.isNullOrEmpty()) base else "$base — $fallbackNote"
    }

    /** The roles & models text (v14 e3RolesText), for the sheet and any other surface. */
    fun rolesText(ctx: Context): String {
        // vc130: the text describes the EFFECTIVE pick; a
        // router picked but switched off is named as off
        // before the single-pick assignments it falls to.
        val (prov, selModel) = effectivePick()
        val offLine = ""
        // vc212: the local-pick roles text leaves with the
        // local brain — the effective pick is never "local".
        // vc101: the router's own roles text — its seats are
        // pinned by kind, there is no retry chain by design
        // (a failed seat is never substituted; the turn's
        // failure is surfaced plainly), and its key is
        // its own slot's.
        if (prov == ROUTER_PROVIDER) {
            return "The one model system is picked — Main does everything but video, image and audio, on the OpenRouter page of Settings › Providers API: Main's chain (a primary and as many fallbacks as I set there), plus the Video, Image and Audio picks standing with their own chains:\n" +
                "Main (everything but video, image and audio — chat, coding and debugging, driving this phone, her background jobs, research and scheduled work): ${pickChain(Pick.MAIN).joinToString(" → ")}.\n" +
                "Video (picture and sound together — the standing slot for the video pipeline): ${pickChain(Pick.VIDEO).joinToString(" → ")}.\n" +
                "Image (picture generation and edits): ${pickChain(Pick.IMAGE).joinToString(" → ")}.\n" +
                "Audio (sound for your videos — narration, music and sound): ${pickChain(Pick.AUDIO).let { if (it.isEmpty()) "not set yet" else it.joinToString(" → ") }}.\n" +
                "Dispatch: each call walks its section's chain in order, each slot through its own door; the first success answers and is named (section · model · slot). When every model in a section fails, the reply says so plainly, with the failure itself — nothing answers in its place. " +
                (if (routerCanRun()) "The system's built-in OpenRouter key is in this build, so the sections can run." else "The system's built-in OpenRouter key isn't being accepted right now, so the OpenRouter sections can't run — there's no key for you to add; a new build carrying a working key is the fix, and until then a turn that cannot be served says so plainly.")
        }
        val d = assignForRole(ctx, "planner")
        val x = assignForRole(ctx, "executor")
        val lines = mutableListOf<String>()
        lines.add("Assigned for deciding (planning, review, synthesis): ${providerLabel(d.provider)} · ${d.model.ifEmpty { "no model chosen yet" }}")
        lines.add(
            "Assigned as executor (fetching, running, mechanical steps): ${providerLabel(x.provider)} · ${x.model.ifEmpty { "no model chosen yet" }}" +
                if (x.model.isNotEmpty() && x.model != d.model) " — the cheapest capable model in that provider's live catalogue"
                else " — the catalogue names no cheaper capable model, so your selected model does this work too"
        )
        val chain = d.chain.map { "${providerLabel(it.first)} · ${it.second}" }
        lines.add(
            "Retry chain: " +
                (if (chain.isEmpty()) "no chain — no provider's built-in key is usable right now" else chain.joinToString(" → ")) +
                ". Only providers whose built-in key is usable are ever in a chain."
        )
        // The truth about this build, stated where the roles are
        // shown: dispatch is wired — a call dispatched as a role
        // is sent on that role's assignment above, and on a
        // provider error it walks this chain in order before the
        // error is surfaced. No provider outside the chain is tried.
        lines.add("Dispatch: wired live in the chat loop (vc60 G17). Each turn's deciding phase — planning and tool decisions, role planner — runs on the deciding assignment above; the answering phase runs on your selected model (${providerLabel(prov)} · $selModel), and your pick is never silently overridden: when the deciding call was actually answered by a different model (its fallback chain walked), a separate answering pass runs on your pick before the reply stands, and when that pass cannot answer the step and journal say so and the deciding answer stands, named as such. The EGM review panel's passes dispatch as reviewer (also deciding); a call dispatched as an executor/mechanical role uses the executor assignment. On a provider error a call walks the retry chain above in order and the first success answers. The models that actually did each phase — including when a chain step answered instead — are the ones named in my steps and journal (provider · model · role).")
        lines.add("This phone's size class: ${sizeClass(ctx)} (from its device profile).")
        return offLine + lines.joinToString("\n")
    }

    // ---------- current-model bar (INV-042/043) ----------

    /** The catalogue display name for a model id, or the id itself when the catalogue does not name it. */
    fun displayName(ctx: Context, provider: String, id: String): String {
        // vc212: the "local" display arm leaves with the local brain.
        // vc101: the router's bar name is the router itself —
        // its model field holds the router id, never a seat.
        if (provider == ROUTER_PROVIDER) return "Model picks"
        if (provider == NOVA1_PROVIDER) return "nova1"
        if (id.isEmpty()) return id
        val entries = when (provider) {
            "google" -> googleEntries(ctx)
            "openrouter" -> orEntries(ctx)
            "opencode" -> NovaOpenCodeConsole.entries(ctx)
            else -> emptyList()
        }
        return entries.firstOrNull { it.id == id }?.name ?: id
    }

    /**
     * The composer's model button labels (v14 modelBarRefresh):
     * full = "Provider · display name" (the button's title),
     * short = the display name alone (what the button shows), or
     * "Local". NovaMainActivity's hook re-reads this pair on every
     * onPickChanged — see work/impl-model.md.
     */
    fun barLabels(ctx: Context): Pair<String, String> {
        val (provider, model) = effectivePick()
        // vc212: the "local" bar face leaves with the local brain.
        // The six picks: the bar reads as the picks themselves.
        // The START face of a picks pick is the Main primary —
        // the model her first turns walk to first. Once a pick
        // has served, the bar names the model actually serving
        // — the serving pick's model — and changes as the walk
        // changes it. The pick of record is untouched.
        if (provider == ROUTER_PROVIDER) {
            val serving = servingPick
            if (serving != null && servingModel.isNotEmpty()) return pickServingLabels(serving, servingModel)
            val primary = pickSlot(Pick.MAIN, 0)
            return "Nova · ${pickSlotFriendly(primary)} (main)" to pickSlotFriendly(primary)
        }
        val name = displayName(ctx, provider, model)
        return "${providerLabel(provider)} · $name" to name
    }
}
