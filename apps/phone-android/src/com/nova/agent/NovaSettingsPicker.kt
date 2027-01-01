package com.nova.agent

import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import java.util.Locale

/**
 * NovaSettingsPicker — the Settings › Providers API page.
 *
 * vc118-A built this page as the ONLY choice surface (keys
 * are baked into the build; no key is seen, typed, or
 * managed here), in the two-fold SHAPE 2. vc130 (the router
 * law build, owner orders 2026-11-20 15:54 + 16:13 EST)
 * rebuilds it in the approved EASY form (the walkthrough's
 * API-keys easy version, superseded as design of record by
 * the router-in-tab preview) and builds the router law
 * whole inside it:
 *
 *  1. a header line in Nova's voice ("Keys are built in —
 *     just pick. She starts on ERNIE 5.5 Flash.") plus a
 *     Refresh control;
 *  2. the HERO card — "Now running — nova1 · <Planning & Code
 *     primary friendly name>" while nova1 is the pick; when
 *     the pick is not nova1, the pick's own line plus a
 *     "Use nova1" button that sets the pick to nova1;
 *  3. the TWO ROUTE CARDS — Planning & Code ("Planning, chat
 *     and building — one model, five nets under it") and
 *     Automation ("Her background jobs, research and
 *     scheduled work"): a Primary row (ON pill) plus Fallback
 *     1–5 rows, each showing the friendly name AND the real
 *     model id, with a Change fold — the provider-refreshed
 *     catalogue chooser (visibleEntries / rowMatches over
 *     the merged catalogue) plus "Or add your own — by its
 *     real model id". A pick writes via
 *     NovaBrains.setNova1Slot and stays changed;
 *  4. the ON THIS PHONE card — the final landing under both
 *     routes: the resolved local line plus the local ladder
 *     chooser (NovaFallback.setPick); (vc212: this card and
 *     the Local tab below are REMOVED with the local brain —
 *     the passage stands as the surface's history;)
 *  5. the IMAGES card, below the routes — image generation
 *     keeps its own route and its writer here;
 *  6. at the foot, the Roles & models status
 *     (NovaBrains.rolesText — status, not a key surface).
 *     The removed providers (OpenAI, Anthropic, Abliteration)
 *     have no section, row, or door here at all.
 *
 * nova-tab-build (owner orders 2026-11-21 21:47–22:00 +
 * 22:24 EST) restructures the page into the TABBED form,
 * keeping every piece above inside the tab that owns it:
 * the tab bar is the page's FIRST element — THREE tabs
 * from the owner's redesign at this freeze (2026-11-22:
 * OpenRouter · Local · nova1; the Gemini tab and the
 * picks tab are removed from the surface, their machinery
 * standing; the running tab says " · ON"). The OpenRouter
 * tab is its own page with its search bar at its top and
 * its models grouped by what they do (Chat & code / Image
 * / Video); the nova1 tab keeps the form above (its routes
 * now carry a primary + two fallbacks); the Local tab is
 * the local brain's page. (vc212: the Local tab is removed
 * with the local brain — OpenRouter is the one tab left.)
 * (Rider 1 at this freeze: the
 * Phone pick removed entire — owner's order, 2026-11-22.)
 * Every model named anywhere on the surface carries its
 * price and what it can do — no bare-name rows.
 *
 * TAB BUILD FREEZE BINDING (2026-11-22, 138/15.5.46): this
 * surface is the surface of record, bound at this freeze
 * onto the six-pick frozen tree (137/15.5.45). The lane-
 * local seam file that backed the prepared build is
 * DELETED entire — the surface consumes the machinery
 * through NovaBrains' Pick family directly (activeSystem
 * / pickChain / pickSlot / setPickSlot / pickDefaultChain,
 * the slotDoorOf family, setPick as the one write door
 * for a page's set control), and the picks RUN on this
 * base: the prepared build's not-runnable flag and its
 * "start running with the picks build" line are gone
 * with the seam.
 *
 * 
 * onPickChanged (which re-labels the chat chip); seat,
 * switch, fallback and image-road writes go through the
 * NovaBrains writer family beside it. The list-building
 * stays shaped as PURE functions over (bakedSlots,
 * catalogues, deadSet, query) — offeredProviders /
 * deadProviders / visibleEntries / modelRows /
 * provenanceLine / the staleness clock — so the host
 * fixture (Vc118PickerFixture) drives them without
 * Android. Catalogue accessors stay in NovaBrains.
 */
object NovaSettingsPicker {

    // ---------- vc94 reachability: the row window ----------

    /**
     * The first-window row count — NOT a cap on what exists
     * (carried verbatim from the removed sheet, vc94 Defect
     * 4): when more rows match, the fold ends with a "Show
     * all" row that expands the list in place, so every
     * model is reachable by tapping, never only by guessing
     * its name in search.
     */
    const val MAX_ROWS = 1000 // owner order (2026-12-23): first window covers the FULL catalogue (all ~600 models), never a selective subset

    /** The window predicate: a row is held back only while
     *  the window is unexpanded AND full. One seam for every
     *  list loop (through the page's single emit door), so
     *  no list can grow its own silent cap again. */
    fun windowCaps(shown: Int, expanded: Boolean): Boolean = !expanded && shown >= MAX_ROWS

    // ---------- offerability (pure) ----------

    /** The vault/baked slot behind a provider id, or null
     *  for Local (no key behind it, ever). vc130: the three
     *  removed providers have no slot — they are not
     *  providers in this build at all. */
    fun slotForProvider(provider: String): String? = when (provider) {
        "nova-router" -> "nova-router"
        "google" -> "google"
        "openrouter" -> "openrouter"
        else -> null
    }

    /** The pick list's label for a provider id (the
     *  preview's names). */
    fun foldLabel(provider: String): String = when (provider) {
        "nova-router" -> "Nova"
        "google" -> "Gemini"
        "openrouter" -> "OpenRouter"
        else -> "On this phone"
    }

    /** The pick row's sub-label stem (the live count is
     *  appended at render). */
    fun foldSub(provider: String): String = when (provider) {
        "nova-router" -> "Her router — seats below"
        "google" -> "Google"
        "openrouter" -> "all providers"
        else -> "offline"
    }

    /**
     * The offered provider ids, in pick order, from the
     * baked manifest (NovaBakedKeys.bakedSlots at render):
     * Nova rides the router slot — the one OpenRouter key
     * backs both logical slots (nova-router + openrouter),
     * so either slot's presence offers the Nova section;
     * each direct renders only when its own slot is baked;
     * A provider with no baked key
     * does not render at all — there is no third state and
     * no "add a key" affordance anywhere. vc130: OpenAI,
     * Anthropic and Abliteration are never offered — their
     * slots no longer exist.
     */
    fun offeredProviders(bakedSlots: Set<String>): List<String> {
        val out = mutableListOf<String>()
        if ("nova-router" in bakedSlots || "openrouter" in bakedSlots) out.add("nova-router")
        if ("google" in bakedSlots) out.add("google")
        if ("openrouter" in bakedSlots) out.add("openrouter")
        return out
    }

    /**
     * The dead set, as provider ids: offered providers whose
     * slot is baked but NOT usable (NovaVault.keyUsable
     * false at render — a revoked / capped / rejected baked
     * key). [usableSlots] is the set of slots keyUsable
     * answered true for. A provider with no slot is never
     * dead (it is skipped below).
     */
    fun deadProviders(bakedSlots: Set<String>, usableSlots: Set<String>): Set<String> {
        val dead = mutableSetOf<String>()
        for (p in offeredProviders(bakedSlots)) {
            val slot = slotForProvider(p) ?: continue
            if (slot in bakedSlots && slot !in usableSlots) dead.add(p)
        }
        return dead
    }

    // ---------- provenance (pure) ----------

    /** One section's provenance facts, as NovaBrains'
     *  per-section source accessor reports them (live cache
     *  present + its stamp, the bundled snapshot's date, and
     *  the last refresh failure for the section, "" when
     *  none). The line below is the ONLY wording a section
     *  head may carry — a snapshot is never labelled live. */
    data class SectionSource(
        val live: Boolean,
        val fetchedAt: String,
        val bundledDate: String,
        val failure: String = ""
    )

    fun provenanceLine(provider: String, s: SectionSource): String = when (provider) {
        "nova-router" -> "Pinned seats — built into Nova; there is no list to refresh."
        else -> if (s.live) {
            "Live · refreshed ${s.fetchedAt}"
        } else {
            "Bundled snapshot · ${s.bundledDate.ifEmpty { "undated" }}" +
                if (s.failure.isNotEmpty()) " — refresh failed (${s.failure}), showing the shipped list" else ""
        }
    }

    // ---------- the staleness clock (pure) ----------

    /** Refresh discipline (design §8.3): at picker open, a
     *  newest relevant cache older than 24 hours counts as
     *  stale and auto-refreshes even if this process already
     *  refreshed. No cache at all is stale by the same rule. */
    const val STALE_MS: Long = 24L * 60L * 60L * 1000L

    fun isStale(newestFetchedAtMs: Long, nowMs: Long): Boolean =
        newestFetchedAtMs <= 0L || nowMs - newestFetchedAtMs > STALE_MS

    /** Whether opening the page fires the background legs:
     *  the first open per process always does; a later open
     *  does when the caches are stale. Never at app start,
     *  never during first run — this page is the only caller. */
    fun shouldAutoRefresh(refreshedThisProcess: Boolean, newestFetchedAtMs: Long, nowMs: Long): Boolean =
        !refreshedThisProcess || isStale(newestFetchedAtMs, nowMs)

    // ---------- search (the sheet's token rule, carried) ----------

    private fun norm(s: String): String = s.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "")

    /**
     * The price filter a query asks for, or null: the words
     * free / paid / dynamic in the query act as a price
     * filter on the OpenRouter section ONLY (its rows carry
     * price classes); every other section's rows carry no
     * price badge, so the filter is inert there — exactly
     * the removed sheet's rule.
     */
    fun priceWanted(provider: String, query: String): String? {
        if (provider != "openrouter") return null
        for (tok in query.lowercase(Locale.US).split(Regex("\\s+"))) {
            if (tok == "free" || tok == "paid" || tok == "dynamic") return tok
        }
        return null
    }

    /**
     * One row's visibility under [query]: the price filter
     * first (OpenRouter only), then the text tokens — the
     * query's words minus the price words — every one of
     * which must match name + id + extra (family / category
     * / provider words), compared normalised (the sheet's
     * v14 mpVisible rule, carried verbatim in shape).
     */
    fun rowMatches(name: String, id: String, extra: String, priceClass: String?, provider: String, query: String): Boolean {
        val pw = priceWanted(provider, query)
        if (pw != null && priceClass != pw) return false
        val toks = query.lowercase(Locale.US).split(Regex("\\s+"))
            .filter { it.isNotEmpty() && it != "free" && it != "paid" && it != "dynamic" }
        if (toks.isEmpty()) return true
        val hay = norm("$name $id $extra")
        return toks.all { hay.contains(norm(it)) }
    }

    /** The entries of one provider's list that a query
     *  leaves visible, in catalogue order. */
    fun visibleEntries(provider: String, entries: List<NovaBrains.ModelEntry>, query: String): List<NovaBrains.ModelEntry> =
        entries.filter { e ->
            val extra = when (provider) {
                "openrouter" -> e.family
                "google" -> NovaBrains.GEMINI_CAT_LABEL[e.category] ?: e.category
                else -> NovaBrains.providerLabel(provider)
            }
            rowMatches(e.name, e.id, extra, e.priceClass, provider, query)
        }

    // ---------- row shaping (pure) ----------

    /** Why a Gemini model cannot hold this chat (carried
     *  verbatim from the removed sheet — the catalogue's own
     *  words for its non-chat kinds). */
    val SPEC_NOTE = mapOf(
        "live_audio" to "a live voice and video model — it talks in real time through the Live API, not in this text chat",
        "image_generation" to "an image model — it creates and edits pictures rather than holding a chat",
        "video_generation" to "a video model — it generates video clips rather than chat replies",
        "tts_audio" to "a text-to-speech model — it reads text aloud rather than replying",
        "transcription" to "a transcription model — it turns speech into text rather than replying",
        "music_generation" to "a music model — it composes music rather than chatting",
        "agents_tools" to "a managed agent — it runs its own jobs through a separate API, not this chat",
        "specialist" to "a specialist model — your key returns it, but it does not answer through generateContent, so it can't hold this text chat",
        "embeddings" to "an embeddings model — it turns text into vectors rather than replying",
        "robotics_specialized" to "a robotics model — it drives robot control rather than holding a chat"
    )

    fun ctxText(ctx: Long): String = when {
        ctx <= 0 -> ""
        ctx >= 1_000_000 -> {
            val v = Math.round(ctx / 100_000.0) / 10.0
            (if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()) + "M ctx"
        }
        ctx >= 1000 -> "${Math.round(ctx / 1000.0)}K ctx"
        else -> "$ctx ctx"
    }

    private fun per1M(price: Double): String {
        val v = price * 1_000_000.0
        val s = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
        return "$" + if (s.isEmpty() || s == "-") "0" else s
    }

    /** The price badge for one entry, ONLY where the
     *  catalogue itself carries prices; absent price = no
     *  badge, never a guessed class. */
    fun priceChip(e: NovaBrains.ModelEntry): String? = when (e.priceClass) {
        "free" -> "Free"
        "dynamic" -> "Price varies"
        "paid" -> if (e.promptPrice != null && e.completionPrice != null) {
            "In ${per1M(e.promptPrice)} · Out ${per1M(e.completionPrice)} per 1M"
        } else "Paid"
        else -> null
    }

    // ---------- the tabbed page (nova-tab-build, owner 2026-11-21 21:47–22:00 + 22:24 EST) ----------

    /** The Providers API page's tabs — THREE, from the
     *  owner's redesign at this freeze (2026-11-22
     *  04:50–04:52 EST, his simplification drive): OpenRouter,
     *  Local, nova1. The Gemini TAB is removed (the Gemini
     *  key stays baked in and the Gemini door machinery
     *  stands — a gemini:-qualified slot value still rides
     *  the Gemini door; only the page goes), and the picks
     *  TAB is removed from the surface (the pick machinery
     *  itself stands — its retirement is a separate
     *  question, held open at this freeze, not settled
     *  here). The tab bar is the page's first element; a tab
     *  tap writes nothing; and the tab she runs on SAYS so —
     *  the ON mark (see pickerPage): exactly one tab marked
     *  at a time, and the marked tab is the system/provider
     *  she runs on. A running system with no tab on this
     *  surface (the picks, or the Gemini door as the single
     *  pick, on a store carried from an earlier build) maps
     *  to "" — no tab claims it, honestly. */
    const val TAB_OPENROUTER = "openrouter"
    const val TAB_GOOGLE = "google"

    /** The tab a running system opens on: the one system (and every cloud door) lives on the OpenRouter page — the only tab now. (vc212: the Local tab leaves with the local brain; before it there were two tabs only, owner 2026-11-22. A stored "local" system normalises to the cloud pick in NovaBrains.pick, so no running system maps anywhere else.) */
    fun tabForSystem(system: String): String = when (system) {
        "google", "gemini" -> TAB_GOOGLE
        else -> TAB_OPENROUTER
    }

    /** A row's price line: the catalogue's own price
     *  (priceChip), or the plain note where the catalogue
     *  carries none — never an invented price. */
    fun priceLine(e: NovaBrains.ModelEntry): String = priceChip(e) ?: "No price listed"

    /** What a model can do, in plain words, as the provider
     *  reports it: OpenRouter rows from their modality lists
     *  and their supported_parameters report (tools /
     *  reasoning — the enriched catalogue the six-pick
     *  machinery harvests at refresh, bound at this freeze);
     *  Gemini rows from their catalogue category. A row in
     *  the chat catalogue with no modality data still stands
     *  as a text model in it. */
    fun capabilityMarks(e: NovaBrains.ModelEntry): List<String> {
        if (e.provider == "google") {
            return when (e.category) {
                "chat_text" -> listOf("Chat")
                "image_generation" -> listOf("Makes images")
                "video_generation" -> listOf("Makes video")
                "tts_audio" -> listOf("Text to speech")
                "transcription" -> listOf("Hears audio")
                "live_audio" -> listOf("Live audio", "Hears audio")
                "music_generation" -> listOf("Makes music")
                "embeddings" -> listOf("Embeddings")
                "agents_tools" -> listOf("Tools")
                "specialist" -> listOf("Specialist")
                "robotics_specialized" -> listOf("Robotics")
                "shutdown" -> listOf("Shut down")
                else -> listOf(NovaBrains.GEMINI_CAT_LABEL[e.category] ?: "Chat")
            }
        }
        val out = mutableListOf<String>()
        val ins = e.inputs.map { it.lowercase(Locale.US) }
        val outs = e.outputs.map { it.lowercase(Locale.US) }
        // The COMPLETE set the catalogue reports (owner,
        // 2026-11-22 04:53 EST: "everything they can do" —
        // never a trimmed pair): each mark stands only where
        // a reporting field carries it; where the catalogue
        // reports nothing for a kind, the mark is absent,
        // never invented. Two kinds have no reporting field
        // in the catalogue and stay unwired, stated plainly
        // in the documents: Code (no field reports it) and
        // Fast (no latency/speed field exists).
        if (outs.contains("text")) out.add("Chat")
        if (ins.contains("image") || e.vision == true) out.add("Sees images")
        if (ins.contains("audio")) out.add("Hears audio")
        if (outs.contains("image")) out.add("Makes images")
        if (ins.contains("image") && outs.contains("image")) out.add("Edits images")
        if (outs.contains("video")) out.add("Makes video")
        if (outs.contains("audio")) out.add("Makes audio")
        if (e.tools == true) out.add("Tools")
        if (e.reasoning == true) out.add("Deep thinking")
        if (out.isEmpty()) out.add("Chat")
        return out
    }

    /** A slot row's marks: the entry's marks when the
     *  catalogue names the slot's model; else the floor mark
     *  — the slot stands in a text chain, which is the
     *  chain's own contract, and nothing more is claimed.
     *  Every row carries marks: no bare-name rows anywhere
     *  in the tab (the all-of-them rule, owner 2026-11-21
     *  22:00 EST; this lane's census fixture proves it). */
    fun slotMarks(entry: NovaBrains.ModelEntry?): List<String> =
        if (entry != null) capabilityMarks(entry) else listOf("Chat")

    /**
     * BUILD 94 (owner order 2026-11-28 05:57 EST): the FULL
     * capabilities of one model for its picker row —
     * "capabilities meaning the tools they use and know",
     * shown in full, every last one, NO truncation. Derived
     * ONLY from what the model record truly carries
     * (NovaBrains.ModelEntry: the modality lists, the
     * supported_parameters report behind tools / reasoning,
     * the vision flag, the Gemini category): a kind the
     * record does not carry is never invented. The TOOLS
     * line stands on EVERY OpenRouter row, in the record's
     * own three states: the report names tools (can call
     * tools), the report stands and does not name them (no
     * tools — said plainly), or the record carries no
     * report at all (not reported — said plainly). Gemini
     * rows derive from their catalogue category, whose
     * agents_tools kind IS the tools report.
     */
    fun fullCapabilities(e: NovaBrains.ModelEntry): List<String> {
        if (e.provider == "google") {
            return when (e.category) {
                "agents_tools" -> listOf("Tools — function calling")
                else -> capabilityMarks(e)
            }
        }
        val out = mutableListOf<String>()
        val ins = e.inputs.map { it.lowercase(Locale.US) }
        val outs = e.outputs.map { it.lowercase(Locale.US) }
        if (outs.contains("text") || (ins.isEmpty() && outs.isEmpty())) out.add("Chat")
        when (e.tools) {
            true -> out.add("Tools — function calling")
            false -> out.add("No tools — answers only")
            null -> out.add("Tools not reported")
        }
        if (ins.contains("image") || e.vision == true) out.add("Sees images")
        if (ins.contains("audio")) out.add("Hears audio")
        if (ins.contains("file")) out.add("Reads files")
        if (outs.contains("image")) out.add("Makes images")
        if (ins.contains("image") && outs.contains("image")) out.add("Edits images")
        if (outs.contains("video")) out.add("Makes video")
        if (outs.contains("audio")) out.add("Makes audio")
        if (outs.contains("embeddings")) out.add("Embeddings")
        if (e.reasoning == true) out.add("Deep thinking")
        return out
    }

    /** One picker row's full capability line: every
     *  capability [fullCapabilities] derives, joined — the
     *  row renders this whole line wrapped, never cut. */
    fun capabilityLine(e: NovaBrains.ModelEntry): String =
        fullCapabilities(e).joinToString(" · ")

    /**
     * BUILD 94 (owner order 2026-11-28 05:57 EST): the
     * FIVE-WORD NOTE on every picker row — exactly five
     * words on what the model fits in Nova (her work: chat,
     * coding, debugging, video making, image making, audio
     * for videos, assistance). A deterministic rule over the
     * model's own record (its category + the capabilities
     * above), NOT hand-written per model: the first matching
     * class names the fit, and every class's note is exactly
     * five words by construction — media makers first (a
     * video maker in any picker is a video fit), then the
     * special kinds, then chat fits by tools / sight, and a
     * plain-chat fallback so even a bare catalogue row with
     * no data at all still carries its five words.
     */
    fun fiveWordNote(e: NovaBrains.ModelEntry): String {
        val ins = e.inputs.map { it.lowercase(Locale.US) }
        val outs = e.outputs.map { it.lowercase(Locale.US) }
        val makesVideo = outs.contains("video") || e.category == "video_generation"
        val makesImage = outs.contains("image") || e.category == "image_generation"
        val makesAudio = outs.contains("audio") || e.category == "tts_audio" || e.category == "music_generation"
        val seesImages = ins.contains("image") || e.vision == true
        return when {
            makesVideo -> "Makes videos picture sound together"
            makesImage -> "Makes pictures edits images artwork"
            e.category == "transcription" -> "Turns speech into written text"
            outs.contains("embeddings") || e.category == "embeddings" -> "Turns text into searchable numbers"
            e.category == "live_audio" -> "Talks live voice and video"
            makesAudio -> "Voices narration music for videos"
            e.category == "specialist" || e.category == "robotics_specialized" ||
                e.category == "shutdown" || e.category == "agents_tools" -> "Special job outside everyday chat"
            e.tools == true && seesImages -> "Chat coding debugging sees images"
            e.tools == true -> "Chat coding debugging drives tools"
            seesImages -> "Chat sees images answers questions"
            else -> "Chat answers questions everyday help"
        }
    }

    
    
    
    /** A slot value's catalogue entry, read on its own door
     *  (null when the catalogue does not name it). */
    fun slotEntry(act: NovaMainActivity, value: String): NovaBrains.ModelEntry? =
        if (NovaBrains.slotDoorOf(value) == "google") {
            NovaBrains.googleEntries(act).firstOrNull { it.id == NovaBrains.slotModelOf(value) }
        } else {
            NovaBrains.orEntries(act).firstOrNull { it.id == value }
        }

    /** A slot row's price, from its catalogue entry: the
     *  provider's own per-million in/out figures (priceLine),
     *  on media slots as on text slots — the shipped
     *  catalogue carries token pricing for its image and
     *  video models too, and no per-image / per-video unit
     *  price exists in it to show; inventing one is refused.
     *  No entry, or no price on it, is the plain note. [pick]
     *  names the slot's pick (the six-pick form of this
     *  function's signature, carried at the freeze binding —
     *  the reading is the entry's own price on every pick). */
    fun slotPriceLineFor(entry: NovaBrains.ModelEntry?, pick: NovaBrains.Pick? = null): String {
        if (entry == null) return "No price listed"
        val ctx = ctxLine(entry)
        return if (ctx.isEmpty()) priceLine(entry) else "${priceLine(entry)} · $ctx"
    }

    /** A row's context line, where the catalogue gives a
     *  context size: "Context 128,000". Absent where the
     *  catalogue carries none — never invented (owner's
     *  model-list form, 2026-11-22 04:53 EST). */
    fun ctxLine(e: NovaBrains.ModelEntry): String =
        if (e.ctx > 0) "Context " + String.format(Locale.US, "%,d", e.ctx) else ""

    /** The model-list section a model belongs to, by what
     *  it does (owner's grouped form, 2026-11-22 04:53
     *  EST): a video maker stands under Video, an image
     *  maker under Image, everything else under Chat & code
     *  — from the catalogue's own modality/category report. */
    fun modelSection(e: NovaBrains.ModelEntry): String = when {
        e.outputs.any { it.equals("video", ignoreCase = true) } || e.category == "video_generation" -> "Video"
        e.outputs.any { it.equals("image", ignoreCase = true) } || e.category == "image_generation" -> "Image"
        e.outputs.any { it.equals("audio", ignoreCase = true) } || e.category.contains("audio", ignoreCase = true) -> "Audio"
        else -> "Chat & code"
    }

    /** A slot's price line by its stored value: the entry is
     *  read on the slot's own door. */
    fun slotPriceLine(act: NovaMainActivity, value: String): String =
        slotPriceLineFor(slotEntry(act, value))

    /** A slot value's display name: the friendly name while
     *  a default fill serves (the sections' fills), else
     *  the catalogue's name on the slot's own door, else the
     *  bare id. */
    fun slotDisplay(act: NovaMainActivity, value: String): String {
        val bare = NovaBrains.slotModelOf(value)
        val fills = NovaBrains.Pick.values().flatMap { NovaBrains.pickDefaultChain(it) }
        if (bare in fills) return NovaBrains.pickSlotFriendly(value)
        val entry = slotEntry(act, value)
        if (entry != null && entry.name.isNotEmpty()) return entry.name
        return NovaBrains.pickSlotFriendly(value)
    }

    /** One rendered model row's full state, pure: what the
     *  fold paints and what a tap may do. [pickable] false
     *  renders the row muted and unpickable, with [note]
     *  carrying the reason a tap surfaces. */
    data class RowState(
        val provider: String,
        val id: String,
        val name: String,
        val idLine: String,
        val badges: List<String>,
        val selected: Boolean,
        val pickable: Boolean,
        val note: String
    )

    /** The ERNIE starting seat's id on the router (the
     *  catalogue id of record; the row is a seat row — it
     *  picks the router, never a model field). */
    const val ERNIE_ID = "baidu/ernie-5.5-flash-preview:free"

    
    
    // ---------- the sections' slot state (pure) ----------

    /** One slot of a section's chain, as the surface and the
     *  fixtures read it. */
    data class PickSlotState(
        val pick: NovaBrains.Pick,
        val index: Int,
        val id: String,
        val friendly: String,
        val isDefaultFill: Boolean
    )

    
    /** A section's slot states, in walk order (owner-variable length). */
    fun pickSlots(pick: NovaBrains.Pick): List<PickSlotState> =
        NovaBrains.pickChain(pick).mapIndexed { idx, id ->
            PickSlotState(
                pick = pick, index = idx, id = id,
                friendly = NovaBrains.pickSlotFriendly(id),
                isDefaultFill = id == NovaBrains.pickDefaultChain(pick).getOrElse(idx) { "" }
            )
        }

    /** A slot row's label: Primary, then Fallback 1–5. */
    fun slotLabel(index: Int): String = if (index == 0) "Primary" else "Fallback $index"

    /** The section slot being changed, when one is armed:
     *  tapping a chain model (or its Edit, or "+ Add a
     *  fallback") arms its slot and brings the search bar
     *  out (owner, 2026-11-22 05:14 EST); the next model
     *  tapped in the list — or an id typed in the search —
     *  takes the slot. armedSlot == the chain's size is the
     *  append arm. Null pick = nothing armed. */
    private var armedPick: NovaBrains.Pick? = null
    private var armedSlot: Int = -1
    private var searchFocusArmed: Boolean = false

    // ElevenLabs lane (2026-11-26): the Voice card's
    // speaking-voice edit state — armed while he is typing
    // a replacement voice id; the draft survives the
    // re-render the arming itself triggers.
    private var speakVoiceArmed: Boolean = false
    private var speakVoiceDraft: String = ""

    /** The Manage fold's search text. */
    private var query: String = ""

    /** The Providers API page's open tab (owner's form,
     *  2026-11-21 21:58 EST): a TAB_* key; "" derives it from
     *  the running system. A tab tap writes nothing else. */
    private var pageTab: String = ""

    /** The Gemini page's search text (its own list only). */

    /** BUILD 94 (owner order 2026-11-28 05:53–05:55 EST):
     *  EACH category's picker carries its OWN search text —
     *  arming Main's change flow shows Main's search bar with
     *  Main's text; Video, Audio and Images each keep theirs.
     *  One shared text for all four is exactly what the
     *  owner replaced. */
    private val pickerQueries = mutableMapOf<NovaBrains.Pick, String>()

    /** One category picker's search text ("" until typed). */
    fun pickerQuery(pick: NovaBrains.Pick): String = pickerQueries[pick] ?: ""

    /** Write one category picker's search text — its own
     *  slot only; the other categories' texts stand. */
    fun setPickerQuery(pick: NovaBrains.Pick, q: String) {
        pickerQueries[pick] = q
    }

    /** The vc94 window's expansion state for the current list. */
    private var rowsExpanded: Boolean = false

    /** A background refresh is running (the Refresh control's state). */
    @Volatile private var refreshBusy: Boolean = false

    /** The last refresh's per-leg notes, shown under the header. */
    private var statusNote: String = ""

    /** The OpenRouter credit line, when a fetch has read it. */
    private var creditLine: String? = null

    /** One automatic refresh per process, on first picker open. */
    @Volatile private var autoRefreshed: Boolean = false

    /** The last auto-refresh attempt (a failed refresh leaves
     *  the caches stale; this stamp keeps a stale re-render
     *  from re-firing the legs in a loop — a manual Refresh
     *  is never gated by it). */
    @Volatile private var lastAutoAttemptMs: Long = 0L

    // ---------- rows ----------

    /**
     * The catalogue list row (the Manage fold's model list):
     * a RadioButton tinted with NovaScreens.inkToggleTint
     * beside a title + sub column, the catalogue's badges as
     * pills under the title, a ✓ on the selected row, 48dp
     * touch floor. A disabled row renders muted and its tap
     * still fires [onPick] — the caller surfaces the reason.
     * (The radio/fold idioms for CHOOSER rows are the shared
     * NovaScreens builders; this row is the catalogue list's
     * own component — badge pills + radio + check — and
     * stays with the list.)
     */
    private fun modelRow(
        act: NovaMainActivity,
        parent: LinearLayout,
        title: String,
        sub: String,
        badges: List<String>,
        checked: Boolean,
        enabled: Boolean,
        onPick: () -> Unit
    ) {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 6), NovaUi.dp(act, 4), NovaUi.dp(act, 6))
        r.minimumHeight = NovaUi.dp(act, 48)
        val rb = RadioButton(act)
        rb.isChecked = checked
        rb.isEnabled = enabled
        rb.buttonTintList = NovaScreens.inkToggleTint(act)
        rb.setOnClickListener { onPick() }
        r.addView(rb)
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        val ink = if (enabled) act.theme.text else act.theme.muted
        val t = NovaUi.text(act, title, 14.5f, ink, bold = checked)
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        texts.addView(t)
        if (sub.isNotEmpty()) {
            val s = NovaUi.text(act, sub, 12.5f, act.theme.muted)
            s.maxLines = 2
            s.ellipsize = android.text.TextUtils.TruncateAt.END
            texts.addView(s)
        }
        if (badges.isNotEmpty()) {
            val brow = LinearLayout(act)
            brow.orientation = LinearLayout.HORIZONTAL
            brow.setPadding(0, NovaUi.dp(act, 4), 0, 0)
            for (b in badges) {
                val pill = NovaUi.text(act, b, 10f, ink, bold = true)
                pill.background = NovaUi.flatPanel(act, 6)
                pill.setPadding(NovaUi.dp(act, 6), NovaUi.dp(act, 2), NovaUi.dp(act, 6), NovaUi.dp(act, 2))
                val plp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                plp.rightMargin = NovaUi.dp(act, 6)
                brow.addView(pill, plp)
            }
            texts.addView(brow)
        }
        val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        tlp.leftMargin = NovaUi.dp(act, 8)
        r.addView(texts, tlp)
        if (checked) {
            val ck = NovaUi.text(act, "✓", 15f, NovaTheme.ok())
            r.addView(ck)
        }
        r.setOnClickListener { onPick() }
        parent.addView(r)
    }

    /**
     * The pick list's row: a radio dot, the provider's name +
     * state line, and its state pill at the right (the
     * approved easy form). The whole row is the tap.
     */
    private fun pickRow(
        act: NovaMainActivity,
        parent: LinearLayout,
        label: String,
        sub: String,
        checked: Boolean,
        pillText: String,
        pillTone: NovaScreens.PillTone,
        onTap: () -> Unit
    ) {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 8), NovaUi.dp(act, 4), NovaUi.dp(act, 8))
        r.minimumHeight = NovaUi.dp(act, 48)
        r.background = NovaUi.rowPress(act, NovaTheme.Radius.SMALL, act.theme.surfaceAlt)
        // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean — no phantom pressed/focus visual on an untouched row.
        NovaUi.pressClean(r)
        val dot = NovaUi.text(act, if (checked) "◉" else "○", 15f, act.theme.text)
        dot.setPadding(0, 0, NovaUi.dp(act, 10), 0)
        r.addView(dot)
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(NovaUi.text(act, label, 14.5f, act.theme.text, bold = checked))
        if (sub.isNotEmpty()) texts.addView(NovaUi.text(act, sub, 12f, act.theme.muted))
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (pillText.isNotEmpty()) r.addView(NovaScreens.pillView(act, pillText, pillTone))
        r.setOnClickListener { onTap() }
        parent.addView(r)
    }

    // ---------- the page ----------

    fun pickerPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val baked = try {
            NovaBakedKeys.bakedSlots()
        } catch (e: Exception) {
            emptySet()
        }
        val usable = baked.filter { slot ->
            try {
                NovaVault.keyUsable(slot)
            } catch (e: Exception) {
                false
            }
        }.toSet()
        val dead = deadProviders(baked, usable)

        // ---------- the tabs (the page's first element; owner's redesign, 2026-11-22) ----------
        // TWO tabs: OpenRouter / Local. Tapping a
        // tab only opens its page — it writes nothing; the
        // system she runs on is set on each page itself, and
        // every other system's picks stay saved untouched.
        // THE ON MARK (owner, 2026-11-22): the tab she runs
        // on says "ON" — exactly one tab marked at a time,
        // and the marked tab is the system/provider she runs
        // on. A running system with no tab here (tabForSystem
        // == "") marks none — no tab claims a system it is
        // not.
        if (pageTab !in listOf(TAB_OPENROUTER, TAB_GOOGLE)) {
            pageTab = tabForSystem(NovaBrains.activeSystem()).ifEmpty { TAB_OPENROUTER }
        }
        val runningTab = tabForSystem(NovaBrains.activeSystem())
        val tabRow = LinearLayout(act)
        tabRow.orientation = LinearLayout.HORIZONTAL
        for ((key, label) in listOf(
            TAB_OPENROUTER to "OpenRouter",
            TAB_GOOGLE to "Google"
        )) {
            val mark = when {
                key == runningTab -> " · ON"
                else -> ""
            }
            val chip = NovaUi.text(
                act, label + mark,
                12.5f, if (key == pageTab) act.theme.text else act.theme.muted,
                bold = key == pageTab
            )
            chip.background = NovaUi.flatPanel(act, 999)
            chip.setPadding(NovaUi.dp(act, 11), NovaUi.dp(act, 6), NovaUi.dp(act, 11), NovaUi.dp(act, 6))
            val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clp.rightMargin = NovaUi.dp(act, 6)
            chip.setOnClickListener {
                pageTab = key
                armedPick = null
                armedSlot = -1
                refresh()
            }
            tabRow.addView(chip, clp)
        }
        val tabScroll = HorizontalScrollView(act)
        tabScroll.isHorizontalScrollBarEnabled = false
        tabScroll.addView(tabRow)
        inner.addView(tabScroll)

        // ---------- header ----------
        NovaScreens.bodyText(
            act, inner,
            "Choose a provider and model for this phone."
        )
        NovaScreens.secondaryButton(act, inner, if (refreshBusy) "Refreshing…" else "Refresh") {
            if (!refreshBusy) refreshAll(act, refresh)
        }
        if (statusNote.isNotEmpty()) {
            NovaScreens.mutedText(act, inner, statusNote)
        }

        // ---------- the open tab's page ----------
        // vc212: the Local tab's page (localPage) is removed
        // with the local brain — the OpenRouter page is the
        // picker's one page now.
        when (pageTab) {
            TAB_GOOGLE -> directProviderPage(act, inner, "google", refresh)
            else -> providerPage(act, inner, refresh)
        }

        // ---------- refresh discipline (design §8.3) ----------
        // First picker open per process, and any open whose
        // newest relevant cache is older than 24 hours, fire
        // the legs on a background thread; the page
        // re-renders per leg as they land. Never at app
        // start, never during first run — this page opening
        // is the only trigger.
        val nowMs = System.currentTimeMillis()
        val newest = try {
            NovaBrains.newestCatalogFetchedAtMs(act)
        } catch (e: Exception) {
            0L
        }
        if (!refreshBusy && shouldAutoRefresh(autoRefreshed, newest, nowMs) &&
            nowMs - lastAutoAttemptMs > 5 * 60 * 1000L
        ) {
            autoRefreshed = true
            lastAutoAttemptMs = nowMs
            refreshAll(act, refresh)
        }
    }

    
    /** The Roles & models foot, shared by the two system pages. */
    private fun rolesFoot(act: NovaMainActivity, inner: LinearLayout) {
        NovaScreens.section(act, inner, "Roles & models")
        NovaScreens.bodyText(act, inner, NovaBrains.rolesText(act))
        NovaScreens.mutedText(
            act, inner,
            "Assigned automatically per provider from the catalogues above — deciding runs on the role assignment, answering on your pick, and the models that actually did each phase are the ones named in my steps and journal."
        )
    }

    // ---------- the nova1 tab (the shipped form, kept) ----------


    // ---------- the picks tab: REMOVED from the surface ----------

    /** (Owner's redesign, 2026-11-22 04:50–04:52 EST: the
     *  picks TAB is removed from the Providers API
     *  surface — the tab bar carries OpenRouter / Local /
     *  nova1 only. The page that stood here (the five pick
     *  cards, their hero, pickDisplayName / pickSub) is
     *  gone with the tab. The pick MACHINERY stands whole
     *  in NovaBrains — chains, migration, the walk, the
     *  retirement — and the slot machinery below (the
     *  chooser, slotDisplay, pickSlots) stands with it:
     *  whether the pick system itself retires is a
     *  separate question, held open at this freeze, not
     *  settled by the tab's removal.) */

    // ---------- the provider pages (each its own page) ----------

        // ---------- the OpenRouter page: the ONE system ----------

    /** A section's title on its card, in plain words.
     *  Main's card carries its scope in the owner's own
     *  words (the router's final shape, owner 2026-11-27:
     *  "Main does everything but video, image and audio" —
     *  never an unqualified "does everything"); the Video,
     *  Image and Audio cards keep their display names. */
    fun sectionTitle(pick: NovaBrains.Pick): String = when (pick) {
        NovaBrains.Pick.MAIN -> "Main — everything but video, image and audio"
        else -> NovaBrains.pickDisplayName(pick)
    }

    /** A section's job line, in the owner's words for the area. */
    fun sectionSub(pick: NovaBrains.Pick): String = when (pick) {
        // (The router's final shape, owner 2026-11-27:
        // Main's line is the owner's own list for everything
        // but video, image and audio — picture making stands
        // on the Image card, not here. The Video line
        // carries his clarification of the same night
        // (02:54 EST): a video job is picture + sound
        // together. The Audio line carries his word minutes
        // later (02:57 EST — "Thats for my videos"): Audio
        // stands as its own pick, and the sound a video
        // needs is made by the model in its seat.)
        NovaBrains.Pick.MAIN -> "Chat, coding and debugging, driving this phone — taps, typing, toggles — her background jobs, research and scheduled work"
        NovaBrains.Pick.VIDEO -> "Video making — picture and sound together, the standing road for the video pipeline"
        NovaBrains.Pick.IMAGE -> "Picture making and edits"
        NovaBrains.Pick.AUDIO -> "Sound for your videos — narration, music and sound"
    }

    /**
     * One chain row of a section card: the slot's label, the
     * model's name, its price + context line and its
     * capability marks — with EDIT and DELETE right beside
     * the model (owner, 2026-11-22 05:07 EST). Tapping the
     * row or Edit arms the slot and brings the search bar
     * out (05:14 EST); Delete removes the row (a chain's
     * last row cannot be deleted — the chain never empties).
     */
    private fun sectionSlotRow(
        act: NovaMainActivity, card: LinearLayout,
        pick: NovaBrains.Pick, index: Int, value: String,
        refresh: () -> Unit
    ) {
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 6), NovaUi.dp(act, 4), NovaUi.dp(act, 6))
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        val onMark = if (pick == NovaBrains.Pick.MAIN && index == 0) " · ON" else ""
        texts.addView(NovaUi.text(act, "${slotLabel(index)} · ${slotDisplay(act, value)}$onMark", 14.5f, act.theme.text, bold = index == 0))
        val price = slotPriceLine(act, value)
        if (price.isNotEmpty()) texts.addView(NovaUi.text(act, price, 12.5f, act.theme.muted))
        val marks = slotMarks(slotEntry(act, value))
        if (marks.isNotEmpty()) {
            val brow = LinearLayout(act)
            brow.orientation = LinearLayout.HORIZONTAL
            brow.setPadding(0, NovaUi.dp(act, 4), 0, 0)
            for (b in marks) {
                val pill = NovaUi.text(act, b, 10f, act.theme.text, bold = true)
                pill.background = NovaUi.flatPanel(act, 6)
                pill.setPadding(NovaUi.dp(act, 6), NovaUi.dp(act, 2), NovaUi.dp(act, 6), NovaUi.dp(act, 2))
                val plp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                plp.rightMargin = NovaUi.dp(act, 6)
                brow.addView(pill, plp)
            }
            texts.addView(brow)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun arm() {
            armedPick = pick
            armedSlot = index
            searchFocusArmed = true
            refresh()
        }
        val edit = NovaUi.text(act, "Edit", 13f, NovaTheme.primary(), bold = true)
        edit.setPadding(NovaUi.dp(act, 8), NovaUi.dp(act, 6), NovaUi.dp(act, 8), NovaUi.dp(act, 6))
        edit.setOnClickListener { arm() }
        row.addView(edit)
        if (NovaBrains.pickChain(pick).size > 1) {
            val del = NovaUi.text(act, "Delete", 13f, act.theme.muted, bold = true)
            del.setPadding(NovaUi.dp(act, 8), NovaUi.dp(act, 6), NovaUi.dp(act, 4), NovaUi.dp(act, 6))
            del.setOnClickListener {
                NovaBrains.removePickSlot(pick, index)
                refresh()
            }
            row.addView(del)
        }
        row.setOnClickListener { arm() }
        card.addView(row)
    }

    /**
     * The Voice card's speaking-voice block (build 93):
     * under the Voice chain stands the voice she SPEAKS
     * with — ElevenLabs, served from her Linux, her ONLY
     * voice (no engine seat remains: the ElevenLabs / Linux
     * voice / phone's-engine pick row is cut). The serving
     * line names it as what it is, and the voice id is
     * typed-edit like every other pick on this page.
     */
    private fun speakVoiceBlock(act: NovaMainActivity, card: LinearLayout, refresh: () -> Unit) {
        val s = NovaStore.settings()
        val keyBaked = NovaElevenLabs.keyBaked()
        val linuxSetUp = try {
            NovaVoiceStack.record(act.applicationContext).installed
        } catch (e: Exception) {
            false
        }
        val voiceId = NovaElevenLabs.voiceId()
        card.addView(NovaUi.hairline(act))
        NovaScreens.mutedText(act, card, "Speaking voice — her only voice, ElevenLabs served from her Linux")
        NovaScreens.bodyText(act, card, NovaElevenLabs.servingLine(keyBaked, linuxSetUp, voiceId))
        // The voice id row (ElevenLabs): shown for real, typed-edit.
        val idRow = LinearLayout(act)
        idRow.orientation = LinearLayout.HORIZONTAL
        idRow.gravity = Gravity.CENTER_VERTICAL
        idRow.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 2), NovaUi.dp(act, 4), NovaUi.dp(act, 6))
        val idText = NovaUi.text(act, "Voice id \u00b7 $voiceId", 13.5f, act.theme.text)
        idRow.addView(idText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val edit = NovaUi.text(act, "Edit", 13f, NovaTheme.primary(), bold = true)
        edit.setPadding(NovaUi.dp(act, 8), NovaUi.dp(act, 6), NovaUi.dp(act, 8), NovaUi.dp(act, 6))
        edit.setOnClickListener {
            speakVoiceArmed = true
            speakVoiceDraft = voiceId
            refresh()
        }
        idRow.addView(edit)
        card.addView(idRow)
        if (speakVoiceArmed) {
            val input = NovaScreens.styledInput(act)
            input.hint = "Type the ElevenLabs voice id"
            input.setSingleLine(true)
            input.setText(speakVoiceDraft)
            input.setSelection(speakVoiceDraft.length)
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(ed: android.text.Editable?) {
                    speakVoiceDraft = ed?.toString() ?: ""
                }
                override fun beforeTextChanged(cs: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(cs: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            card.addView(input)
            NovaScreens.secondaryButton(act, card, "Use this voice id") {
                val v = speakVoiceDraft.trim()
                if (v.isNotEmpty()) {
                    try {
                        s.put(NovaElevenLabs.VOICE_ID_KEY, v)
                        NovaStore.saveNow()
                        NovaJournal.logAction("ElevenLabs voice id set in Settings (Providers, Voice)", "done")
                    } catch (e: Exception) {
                        // The re-render still shows the stored value.
                    }
                }
                speakVoiceArmed = false
                refresh()
            }
            NovaScreens.secondaryButton(act, card, "Cancel the change") {
                speakVoiceArmed = false
                refresh()
            }
        }
    }

    /**
     * The OpenRouter page — the ONE model system (owner,
     * 2026-11-22; the router's final shape, owner
     * 2026-11-27): the section cards at the top — Main
     * first ("Main — everything but video, image and
     * audio": chat, coding and debugging, driving this
     * phone and background work on a single chain), then
     * Video · Image · Audio standing with their own
     * chains — each a
     * chain of the owner-variable form with Edit + Delete
     * beside every model and "+ Add a fallback" at its foot,
     * the local brain announced as the landing under every
     * section; under the cards, the search bar and the
     * grouped model list (Chat & code / Image / Video), every
     * row carrying its price + context + the full capability
     * set. Changing a model: tap it in its chain and the
     * search bar comes out — type to filter, tap the new
     * model, it takes the slot (05:14 EST). Tapping a model
     * in the list with nothing armed makes it the ON model
     * (Main's primary, marked · ON). A Gemini-door model is
     * set by typing its id in the search while a slot is
     * armed (the Gemini key is baked in; its door stands,
     * and it fails honestly with no key in the build).
     */
    private fun directProviderPage(
        act: NovaMainActivity, inner: LinearLayout, provider: String, refresh: () -> Unit
    ) {
        NovaScreens.mutedText(act, inner, "Google Gemini models available to Nova. Models that support chat are shown here.")
        val entries = NovaBrains.googleEntries(act).filter { it.category == "chat_text" && it.status != "shutdown" }
        val keyPresent = NovaVault.plainKey(provider).isNotBlank()
        if (!keyPresent) NovaScreens.mutedText(act, inner,
            "Google's API key isn't baked into this build; its models can't answer yet.")
        else if (!NovaVault.keyUsable(provider)) NovaScreens.mutedText(act, inner,
            "This provider's key recently failed. You can choose a model; requests resume after the retry window.")
        if (entries.isEmpty()) {
            NovaScreens.mutedText(act, inner, "No Google chat models are in the current catalog.")
        }
        val (pickedProvider, pickedModel) = NovaBrains.pick()
        for (entry in entries) {
            val checked = pickedProvider == provider && pickedModel == entry.id
            modelRow(act, inner, entry.name + if (checked) " · ON" else "",
                "Google Gemini",
                if (entry.priceClass != null) listOf(priceChip(entry) ?: "") else emptyList(),
                checked = checked, enabled = keyPresent) {
                if (keyPresent) {
                    NovaBrains.setPick(provider, entry.id)
                    refresh()
                }
            }
        }
    }

    private fun phoneRouterKeys(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val card = NovaScreens.v14Card(act, inner)
        val overrideSet = NovaVault.storedKey("nova-router").isNotEmpty()
        NovaScreens.mutedText(act, card, if (overrideSet)
            "Chat uses the separate Nova Router key. Remove it to use the phone's OpenRouter key."
            else "Chat and the credit check use this phone's OpenRouter key. Powers keeps its own key.")
        fun changed(slot: String) {
            NovaVault.clearKeyFailure(slot)
            if (slot == "openrouter" && !overrideSet) NovaVault.clearKeyFailure("nova-router")
            statusNote = ""
            creditLine = null
            refresh()
        }
        fun control(slot: String, label: String) {
            val saved = NovaVault.storedKey(slot).isNotEmpty()
            val action = if (saved) "Replace" else "Add"
            NovaScreens.secondaryButton(act, card, "$action $label key") {
                val input = EditText(act).apply {
                    hint = "API key"
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                    isSaveEnabled = false
                    importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
                val dialog = android.app.AlertDialog.Builder(act)
                    .setTitle("$label key for this phone")
                    .setView(input)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save", null)
                    .create()
                dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                dialog.setOnDismissListener { input.text.clear() }
                dialog.show()
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text.toString().trim()
                    if (value.isEmpty() || value.any { it.isWhitespace() || it.isISOControl() }) {
                        input.error = "Enter one API key without spaces."
                    } else if (runCatching { NovaVault.storeKey(slot, value) }.getOrDefault(false)) {
                        dialog.dismiss()
                        changed(slot)
                    } else {
                        input.error = "Could not save securely. Unlock your phone and try again."
                    }
                }
            }
            if (saved) NovaScreens.secondaryButton(act, card, "Remove $label key") {
                android.app.AlertDialog.Builder(act).setMessage("Remove the $label key from this phone?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove") { _, _ ->
                        NovaVault.removeKey(slot)
                        changed(slot)
                    }.show()
            }
        }
        control("openrouter", "OpenRouter")
        if (overrideSet) control("nova-router", "Nova Router")
    }

    private fun providerPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        phoneRouterKeys(act, inner, refresh)
        val keyMissing = !NovaBrains.routerCanRun()
        val entries = NovaBrains.orEntries(act)
        rowsExpanded = false
        NovaScreens.mutedText(act, inner, "A model you change stays changed until you change it back.")

        // ---------- the four section cards ----------
        for (pick in listOf(NovaBrains.Pick.MAIN, NovaBrains.Pick.VIDEO, NovaBrains.Pick.IMAGE, NovaBrains.Pick.AUDIO)) {
            NovaScreens.section(act, inner, sectionTitle(pick))
            val card = NovaScreens.v14Card(act, inner)
            NovaScreens.mutedText(act, card, sectionSub(pick))
            val chain = NovaBrains.pickChain(pick)
            if (chain.isEmpty()) {
                NovaScreens.mutedText(act, card, "Not set yet — add a model below and it stands here.")
            }
            for ((index, value) in chain.withIndex()) {
                sectionSlotRow(act, card, pick, index, value, refresh)
                card.addView(NovaUi.hairline(act))
            }
            val add = NovaUi.text(act, "+ Add a fallback", 13.5f, NovaTheme.primary(), bold = true)
            add.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 8), NovaUi.dp(act, 4), NovaUi.dp(act, 4))
            add.setOnClickListener {
                armedPick = pick
                armedSlot = NovaBrains.pickChain(pick).size
                searchFocusArmed = true
                refresh()
            }
            card.addView(add)
            NovaScreens.mutedText(act, card, "Then the local brain on this phone — she lands here and tells you.")
            // vc177 freeze reconciliation (2026-11-27): the
            // speaking-voice block stood under the Voice card;
            // the Voice pick is deleted in the router's final
            // shape and voice conversations ride Main, so the
            // block renders under the Main card; the block, its
            // state and its behaviour are unchanged.
            if (pick == NovaBrains.Pick.MAIN) {
                speakVoiceBlock(act, card, refresh)
            }
        }
        // ---------- the change flow (only while a slot is armed) ----------
        // The page ENDS at the Audio section (owner,
        // 2026-11-22 05:22 EST): there is NO standing model
        // list under the sections — the sections themselves
        // are the page. The search bar and the list come out
        // only here, while a change is armed (a chain model
        // tapped, or + Add): type to filter the grouped list
        // live, tap the new model, it takes the slot.
        // BUILD 94 (owner, 2026-11-28): the search bar is
        // THIS category's own (pickerQueries — Main, Video,
        // Audio and Images each keep their own text), it
        // stands at the TOP of the armed picker, and every
        // row under it carries its price (as before), its
        // FULL capabilities and its five-word fit note.
        val ap = armedPick
        if (ap != null) {
            val chainNow = NovaBrains.pickChain(ap)
            val what = when {
                chainNow.isEmpty() -> "the primary"
                armedSlot >= chainNow.size -> "a new fallback"
                else -> slotLabel(armedSlot)
            }
            // BUILD 94: THIS category's own search bar, at the
            // TOP of its picker — created here, inside the
            // armed block, seeded with this category's own
            // search text (pickerQuery(ap)); typing writes
            // this category's slot only and filters the list
            // live from the first letter.
            val search = NovaScreens.styledInput(act)
            search.hint = "Search ${NovaBrains.pickDisplayName(ap)} models — name, provider or id"
            search.setSingleLine(true)
            search.setText(pickerQuery(ap))
            search.setSelection(pickerQuery(ap).length)
            inner.addView(search)
            if (searchFocusArmed) {
                searchFocusArmed = false
                search.requestFocus()
            }
            NovaScreens.bodyText(act, inner, "Changing: ${NovaBrains.pickDisplayName(ap)} · $what — type to search, then tap the model. Or type its real id and use it as-is.")
            if (pickerQuery(ap).isNotEmpty()) {
                NovaScreens.secondaryButton(act, inner, "Use \u201C${pickerQuery(ap).trim()}\u201D as the id") {
                    val v = pickerQuery(ap).trim()
                    if (armedSlot >= NovaBrains.pickChain(ap).size) NovaBrains.addPickSlot(ap, v) else NovaBrains.setPickSlot(ap, armedSlot, v)
                    armedPick = null
                    armedSlot = -1
                    refresh()
                }
            }
            NovaScreens.secondaryButton(act, inner, "Cancel the change") {
                armedPick = null
                armedSlot = -1
                refresh()
            }

        // ---------- the grouped list under this category's search bar ----------
        if (keyMissing) {
            NovaScreens.mutedText(act, inner, NovaBrains.OPENROUTER_SETUP)
        }
        val listBox = LinearLayout(act)
        listBox.orientation = LinearLayout.VERTICAL
        inner.addView(listBox)
        fun emit() {
            listBox.removeAllViews()
            val vis = visibleEntries("openrouter", entries, pickerQuery(ap))
            var shown = 0
            var capped = 0
            val grouped = vis.groupBy { modelSection(it) }
            val mainHead = NovaBrains.pickSlot(NovaBrains.Pick.MAIN, 0)
            for (section in listOf("Chat & code", "Image", "Video", "Audio")) {
                val inSection = grouped[section] ?: continue
                var headerShown = false
                for (e in inSection) {
                    if (windowCaps(shown, rowsExpanded)) {
                        capped++
                        continue
                    }
                    if (!headerShown) {
                        NovaScreens.section(act, listBox, section)
                        headerShown = true
                    }
                    shown++
                    val pricePart = slotPriceLineFor(e)
                    val sub = listOf(if (e.id != e.name) e.id else "", pricePart)
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    val isON = NovaBrains.slotDoorOf(mainHead) == "openrouter" && NovaBrains.slotModelOf(mainHead) == e.id
                    modelRow(
                        act, listBox, e.name + if (isON) " · ON" else "", sub,
                        emptyList(),
                        checked = isON, enabled = !keyMissing
                    ) {
                        val ap2 = armedPick
                        if (ap2 != null) {
                            if (armedSlot >= NovaBrains.pickChain(ap2).size) NovaBrains.addPickSlot(ap2, e.id) else NovaBrains.setPickSlot(ap2, armedSlot, e.id)
                            armedPick = null
                            armedSlot = -1
                        } else {
                            NovaBrains.setPickSlot(NovaBrains.Pick.MAIN, 0, e.id)
                        }
                        refresh()
                    }
                    // BUILD 94: under every picker row, its
                    // FULL capabilities (the tools it can use
                    // and knows — capabilityLine, wrapped,
                    // never cut) and its five-word fit note.
                    // The price + context stand in the row's
                    // sub above, exactly as before.
                    val capLine = NovaUi.text(act, capabilityLine(e), 12f, act.theme.muted)
                    capLine.setPadding(NovaUi.dp(act, 40), 0, NovaUi.dp(act, 4), 0)
                    listBox.addView(capLine)
                    val noteLine = NovaUi.text(act, fiveWordNote(e), 12f, act.theme.text)
                    noteLine.setPadding(NovaUi.dp(act, 40), NovaUi.dp(act, 2), NovaUi.dp(act, 4), NovaUi.dp(act, 4))
                    listBox.addView(noteLine)
                    listBox.addView(NovaUi.hairline(act))
                }
            }
            if (capped > 0) {
                val more = NovaUi.text(act, "Show all — $capped more matching models", 13.5f, NovaTheme.primary(), bold = true)
                more.gravity = Gravity.CENTER
                more.background = NovaUi.flatInput(act, 999)
                more.setPadding(NovaUi.dp(act, 8), NovaUi.dp(act, 10), NovaUi.dp(act, 8), NovaUi.dp(act, 10))
                more.setOnClickListener {
                    rowsExpanded = true
                    emit()
                }
                val mlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                mlp.topMargin = NovaUi.dp(act, 8)
                listBox.addView(more, mlp)
            }
            if (shown == 0) {
                NovaScreens.mutedText(act, listBox, "No models match — try a shorter search.")
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                if (q != pickerQuery(ap)) {
                    setPickerQuery(ap, q)
                    rowsExpanded = false
                    emit()
                }
            }
        })
        emit()
        }
    }


    /**
     * The refresh legs (the removed sheet's refreshAll,
     * moved): NovaBrains.refreshCatalogs (the OpenRouter
     * content leg — public, so it runs even when the
     * OpenRouter key is dead — plus the Gemini key check on
     * the built-in key), then the OpenRouter credit line.
     * vc130: the removed providers' probes are gone with
     * their sections — no baked key, no section, no probe.
     * Runs on a background thread; the page re-renders per
     * leg. A failed leg changes nothing but its note —
     * previous cache stands, then the bundled catalogue,
     * then the floor; a list is never emptied.
     */
    private fun refreshAll(act: NovaMainActivity, refresh: () -> Unit) {
        if (refreshBusy) return
        refreshBusy = true
        statusNote = "Refreshing…"
        refresh()
        Thread {
            val notes = mutableListOf<String>()
            val baked = try {
                NovaBakedKeys.bakedSlots()
            } catch (e: Exception) {
                emptySet()
            }
            val offeredNow = offeredProviders(baked)
            try {
                val r = NovaBrains.refreshCatalogs(act)
                // The Gemini no-key note names a section this
                // page does not offer when no Google key is
                // baked — it is not surfaced then.
                notes.addAll(
                    if ("google" in offeredNow) r.notes
                    else r.notes.filter { !it.startsWith("Gemini list is the bundled snapshot") }
                )
            } catch (e: Exception) {
                notes.add("Catalogue refresh failed (${e.message}) — keeping the previous lists.")
            }
            act.runOnUiThread { refresh() }
            val creditResult = try {
                NovaBrains.fetchOpenRouterCredit()
            } catch (e: Exception) {
                null
            }
            act.runOnUiThread {
                refreshBusy = false
                if (creditResult != null) creditLine = creditResult.line
                statusNote = notes.joinToString(" ")
                refresh()
            }
        }.start()
    }

    /** A row of capability-mark pills for [entry] (the
     *  modelRow badge idiom). ALWAYS renders: a slot whose
     *  model the catalogue does not name still carries the
     *  floor mark (slotMarks) — no bare-name rows in the tab. */
    private fun marksLine(act: NovaMainActivity, card: LinearLayout, entry: NovaBrains.ModelEntry?) {
        val marks = slotMarks(entry)
        val brow = LinearLayout(act)
        brow.orientation = LinearLayout.HORIZONTAL
        brow.setPadding(0, NovaUi.dp(act, 4), 0, 0)
        for (m in marks) {
            val pill = NovaUi.text(act, m, 10f, act.theme.text, bold = true)
            pill.background = NovaUi.flatPanel(act, 6)
            pill.setPadding(NovaUi.dp(act, 6), NovaUi.dp(act, 2), NovaUi.dp(act, 6), NovaUi.dp(act, 2))
            val plp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            plp.rightMargin = NovaUi.dp(act, 6)
            brow.addView(pill, plp)
        }
        card.addView(brow)
    }

    /** Whether the surface can resolve a slot value: a default
     *  fill of a section, or named in either door's
     *  catalogue (read on the value's own door). Rendering
     *  only — the walk's own resolution is the machinery's. */
    fun slotResolvesSurface(value: String): Boolean {
        val bare = NovaBrains.slotModelOf(value)
        if (NovaBrains.Pick.values().any { bare in NovaBrains.pickDefaultChain(it) }) return true
        return NovaBrains.slotResolves(bare)
    }

    /* vc212: localPage + resolvedLocalLine CUT with the local
       brain — the Local tab's whole page (the standing local
       model, its state line, and the ladder of local-model
       radio rows over NovaLocalModels.PINS / NovaFallback)
       has no models left to offer. */


    }
