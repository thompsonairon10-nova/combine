package com.nova.agent

import android.content.Context
import org.json.JSONArray
import java.util.Locale

/**
 * NovaRoster — the agent library (vc73 Track 3; build 144
 * replaces the library whole and rewires the road).
 *
 * Attribution: the agent documents are the repo's own files
 * from msitarzewski/agency-agents (MIT License, clone HEAD
 * dca2ec4dfad654e7e0b355786aa79566ecdeb7d1), carried UNADAPTED
 * — the document is the agent's instructions, exactly as its
 * author wrote it. The MIT licence text ships with the library
 * (assets/roster/LICENSE.txt). The library is every agent the
 * repo carries: 283 agent documents across the 18 divisions of
 * the repo's own divisions.json. The repo's strategy/ folder
 * is NOT a division and carries no agents — its 16 files are
 * the NEXUS framework's briefs, playbooks and runbooks, and
 * they do not ship as agents.
 *
 * What this is: AGENTS for jobs. When a job lands, Nova matches
 * it against the library index (assets/roster/index.json),
 * takes the deterministic shortlist from [candidates], the live
 * brain makes the final pick from that shortlist, and the
 * chosen agent is staffed with its own document
 * (assets/roster/<slug>.md, via [instructionsFor]) as its
 * instructions — the FULL document, never trimmed — and runs
 * inside Nova's own loop machinery on her brain chain with her
 * full tool road (build 144, the agency-agents wiring: the
 * document becomes the agent's instructions inside the main
 * loop, not a fenced side loop reporting back). Her standing
 * locks govern an agent exactly as they govern her. This is
 * never a review panel — there is no verdict machinery here.
 *
 * Shape: a pure, host-testable core (index parsing, scoring,
 * instruction lookup over a caller-supplied text loader) plus a
 * thin Android glue class ([NovaRosterAssets]) that reads the
 * APK assets. The core never touches android.* so fixtures run
 * it on the host JVM exactly as shipped.
 *
 * Spawn hook (vc92 Lane I, P-14): NovaChat.runTurn's staffing
 * path (NovaChat.rosterStaffingBlock) calls
 * [RosterSpawn.request] at the head of the deciding phase with
 * the user's job text, and — only when [staffingNeed] finds a
 * need the job itself states (agent-use rule, owner order
 * 2026-11-25) — staffs the needed candidates as subtasks and
 * EXECUTES those workers concurrently through
 * [RosterExecutor] — each worker's [instructionsFor] payload
 * is its own system text, and the folded worker results (not
 * a persona ride) reach the deciding prompt. A qualifying
 * shortlist alone staffs nobody: direct work is the default.
 * See the Lane I report (workers/laneI/LANE-REPORT.md) for the
 * full design.
 */
object NovaRoster {

    data class Entry(
        val rank: Int,
        val name: String,
        val slug: String,
        val division: String,
        val description: String
    )

    data class Candidate(val entry: Entry, val score: Int)

    /** The shipped library size — the census law: exactly 283
     *  (every agent in msitarzewski/agency-agents at HEAD
     *  dca2ec4; the 16 NEXUS framework documents under the
     *  repo's strategy/ folder are not agents and do not ship). */
    const val ROSTER_SIZE = 283

    const val INDEX_ASSET = "roster/index.json"
    const val FILE_PREFIX = "roster/"

    /** Parse assets/roster/index.json (a bare JSON array). */
    fun parseIndex(jsonText: String): List<Entry> {
        val arr = JSONArray(jsonText)
        val out = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                Entry(
                    rank = o.optInt("rank"),
                    name = o.optString("name"),
                    slug = o.optString("slug"),
                    division = o.optString("division"),
                    description = o.optString("description")
                )
            )
        }
        return out.sortedBy { it.rank }
    }

    private val STOPWORDS = setOf(
        "a", "an", "the", "me", "my", "this", "that", "for", "to", "of",
        "in", "on", "and", "or", "with", "please", "can", "you", "i"
    )

    /**
     * Job-word synonyms: lay wording the owner actually uses,
     * mapped onto the vocabulary roster descriptions are written
     * in. Synonym hits score at half the weight of a direct hit.
     */
    private val SYNONYMS: Map<String, List<String>> = mapOf(
        "tweet" to listOf("twitter", "social"),
        "thread" to listOf("social", "content"),
        "launch" to listOf("campaign", "marketing", "content"),
        "android" to listOf("mobile"),
        "iphone" to listOf("mobile", "ios"),
        "app" to listOf("application", "mobile"),
        "check" to listOf("review", "audit"),
        "fix" to listOf("debug", "review"),
        "write" to listOf("content", "copy"),
        "money" to listOf("finance", "financial"),
        "bill" to listOf("finance", "financial")
    )

    /** Lowercase word tokens, light-stemmed (trailing plural s). */
    fun tokens(text: String): List<String> =
        text.lowercase(Locale.US)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() && it !in STOPWORDS }
            .map { w -> if (w.length > 3 && w.endsWith("s")) w.dropLast(1) else w }
            .distinct()

    private fun stem(w: String): String =
        if (w.length > 3 && w.endsWith("s")) w.dropLast(1) else w

    /** A job token hits a field word on equality or prefix (build ~ builder). */
    private fun hits(token: String, fieldWords: List<String>): Boolean =
        fieldWords.any { it == token || (token.length >= 4 && it.startsWith(token)) }

    /**
     * The deterministic selection floor: score the job text
     * against each entry's name + description + division and
     * return the top [limit] candidates, best first, ties broken
     * by roster rank so the result is stable. The live brain
     * makes the final pick from this shortlist — this function
     * never claims to be the pick, only the floor under it.
     *
     * Weights: name word 6, division word 3, description word 2,
     * synonym hits at half weight; a job containing an entry's
     * full name earns a 12-point phrase bonus.
     */
    fun candidates(jobText: String, entries: List<Entry>, limit: Int = 5): List<Candidate> {
        val jobTokens = tokens(jobText)
        if (jobTokens.isEmpty() || entries.isEmpty()) return emptyList()
        val jobLow = jobText.lowercase(Locale.US)
        val scored = entries.map { e ->
            val nameWords = tokens(e.name)
            val divWords = tokens(e.division)
            val descWords = tokens(e.description)
            var score = 0
            for (t in jobTokens) {
                if (hits(t, nameWords)) score += 6
                if (hits(t, divWords)) score += 3
                if (hits(t, descWords)) score += 2
                for (syn in SYNONYMS[t].orEmpty()) {
                    val s = stem(syn)
                    if (hits(s, nameWords)) score += 3
                    if (hits(s, divWords)) score += 1
                    if (hits(s, descWords)) score += 1
                }
            }
            if (jobLow.contains(e.name.lowercase(Locale.US))) score += 12
            Candidate(e, score)
        }.filter { it.score > 0 }
        return scored.sortedWith(
            compareByDescending<Candidate> { it.score }.thenBy { it.entry.rank }
        ).take(limit)
    }

    /**
     * The need verdict for one job (agent-use rule, owner order
     * 2026-11-25, monitor Episode 21): whether roster workers may
     * be staffed on this job at all, which ones, and WHY — in
     * plain words, for the job's record.
     *
     * Direct work is the default: Nova does the job herself, on
     * her own loop, end to end. A cleared shortlist is NOT on its
     * own a need — the scoring floor above is a keyword match,
     * and roster name-words are everyday words, so nearly any
     * work-shaped sentence clears it. Workers are staffed only
     * on a need the job itself states, in one of two shapes:
     *
     *  1. THE JOB NAMES THE SPECIALIST — the job text carries a
     *     floor-clearing entry's full name ("have the AppSec
     *     Engineer check…"): the job calls for that specialist,
     *     so exactly the named specialists staff.
     *  2. THE JOB CARRIES SEPARATE TRACKS — the job text splits
     *     on a stated track separator (a newline, ";", "and
     *     also", "as well as", "at the same time", "while you")
     *     into two or more parts, and the parts' own
     *     floor-clearing winners span two or more DIFFERENT
     *     divisions: genuinely separate workstreams that can
     *     run at once. Each part's winner staffs for its part.
     *
     * Anything else — one job, however strongly it matches a
     * specialist's vocabulary — is Nova's own work and staffs
     * nobody. A plain "and" joins parts of one job; it does not
     * state parallel tracks.
     */
    data class StaffingNeed(
        val staff: Boolean,
        val reason: String,
        val staffed: List<Candidate>
    )

    /** Stated track separators: the wording that splits one
     *  ask into parts meant to run as separate tracks. */
    private val TRACK_SPLIT = Regex(
        "\\n|;|\\s+and\\s+also\\s+|\\s+as\\s+well\\s+as\\s+|\\s+at\\s+the\\s+same\\s+time\\b|\\s+while\\s+you\\s+"
    )

    fun staffingNeed(jobText: String, entries: List<Entry>, minScore: Int): StaffingNeed {
        val none = StaffingNeed(false, "", emptyList())
        if (entries.isEmpty()) return none
        val qualified = candidates(jobText, entries).filter { it.score >= minScore }
        if (qualified.isEmpty()) return none
        val jobLow = jobText.lowercase(Locale.US)
        // (1) The job names the specialist.
        val named = qualified.filter { jobLow.contains(it.entry.name.lowercase(Locale.US)) }
        if (named.isNotEmpty()) {
            return StaffingNeed(
                true,
                "the job names ${named.joinToString(" and ") { it.entry.name }} — " +
                    "a specialist this job calls for by name",
                named
            )
        }
        // (2) The job carries separate tracks.
        val segments = jobText.split(TRACK_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.size >= 2) {
            val winners = ArrayList<Candidate>()
            for (seg in segments) {
                val head = candidates(seg, entries).firstOrNull { it.score >= minScore } ?: continue
                if (winners.none { it.entry.slug == head.entry.slug }) winners.add(head)
            }
            if (winners.size >= 2 && winners.map { it.entry.division }.distinct().size >= 2) {
                return StaffingNeed(
                    true,
                    "the job carries separate tracks that can run at once — " +
                        winners.joinToString(" and ") { "${it.entry.name} (${it.entry.division})" },
                    winners
                )
            }
        }
        return none
    }

    /**
     * The agent-instruction payload for [slug]: the agent
     * document's full text, unadapted and untrimmed, or null
     * when the slug is not in the library / the loader cannot
     * read it. [loadText] maps an
     * asset-relative path ("roster/<slug>.md") to its text — the
     * Android glue supplies the AssetManager version, fixtures
     * supply the filesystem version, so both run this same code.
     */
    fun instructionsFor(slug: String, entries: List<Entry>, loadText: (String) -> String?): String? {
        if (entries.none { it.slug == slug }) return null
        val text = loadText(FILE_PREFIX + slug + ".md") ?: return null
        return text.ifBlank { null }
    }

    fun entryFor(slug: String, entries: List<Entry>): Entry? = entries.firstOrNull { it.slug == slug }
}

/**
 * RosterSpawn — the spawn entry point (vc92 Lane I, audit
 * P-14 root fix, owner orders 2026-11-19 00:27/00:30 EST).
 * [request] still PREPARES everything a spawn needs — the
 * deterministic shortlist, the default pick and the chosen
 * specialist's instruction payload — and that preparation
 * contract is kept for its callers (NovaChat's staffing path
 * and the fixtures). Preparation alone is no longer the end
 * of the road: [RosterExecutor] below EXECUTES, and NovaChat's
 * staffing path runs it for every staffed job (see
 * NovaChat.rosterStaffingBlock). Before vc92 this object
 * spawned nothing and the turn merely rode the floor-head
 * persona in its own system prompt; that ride is replaced for
 * staffed jobs by real worker results (see the Lane I report
 * for the boundary).
 */
object RosterSpawn {

    data class Request(
        val jobText: String,
        val shortlist: List<NovaRoster.Candidate>,
        val chosen: NovaRoster.Entry?,
        val instructions: String?,
        val assetPath: String?
    )

    /**
     * Prepare a roster spawn for [jobText]. [chosenSlug] is the
     * live brain's final pick from the shortlist; pass null to
     * take the deterministic floor's head as the chosen worker.
     * A pick outside the roster resolves to no chosen worker
     * (honest empty), never a silent substitution.
     */
    fun request(
        jobText: String,
        entries: List<NovaRoster.Entry>,
        loadText: (String) -> String?,
        chosenSlug: String? = null,
        limit: Int = 5
    ): Request {
        val shortlist = NovaRoster.candidates(jobText, entries, limit)
        val chosen = when {
            chosenSlug != null -> NovaRoster.entryFor(chosenSlug, entries)
            shortlist.isNotEmpty() -> shortlist.first().entry
            else -> null
        }
        val instructions = chosen?.let { NovaRoster.instructionsFor(it.slug, entries, loadText) }
        return Request(
            jobText = jobText,
            shortlist = shortlist,
            chosen = chosen,
            instructions = instructions,
            assetPath = chosen?.let { NovaRoster.FILE_PREFIX + it.slug + ".md" }
        )
    }
}

/**
 * RosterExecutor — the pure, host-testable execution seam
 * (vc92 Lane I, P-14). Given at least one [Subtask] (a roster
 * slug + the task text for that specialist), a [WorkerRunner]
 * and a pool size, it runs the workers CONCURRENTLY on a
 * bounded pool, collects the results in SUBTASK ORDER (never
 * completion order), and lands a worker's failure in that
 * worker's own result slot, named — a failure is never
 * swallowed and never fails the whole fold silently. An
 * unknown slug and a missing persona document are likewise
 * named failure slots, never silent substitutions.
 *
 * The seam knows nothing about brains, tools or Android: the
 * device runner (NovaChat's bounded brain loop) and the
 * fixtures' fake runners both plug into [WorkerRunner].
 * [onSpawn] fires on the CALLING thread, once per subtask, in
 * subtask order, before any worker starts — NovaChat emits
 * each worker's named step from it (the standing law: every
 * spawn is named in her steps/journal), and fixtures collect
 * the spawn names from it.
 */
object RosterExecutor {

    data class Subtask(val slug: String, val task: String)

    data class WorkerResult(
        val slug: String,
        val name: String,
        val task: String,
        val ok: Boolean,
        val text: String
    )

    fun interface WorkerRunner {
        /** Run one worker; return its result text. Throwing
         *  lands the failure, named, in this worker's slot. */
        fun run(subtask: Subtask, entry: NovaRoster.Entry, instructions: String): String
    }

    /** The step title a spawn wears — the specialist is named. */
    fun stepTitle(entry: NovaRoster.Entry): String = "Worker: ${entry.name}"

    fun execute(
        subtasks: List<Subtask>,
        entries: List<NovaRoster.Entry>,
        loadText: (String) -> String?,
        runner: WorkerRunner,
        poolSize: Int = 3,
        onSpawn: ((Subtask, NovaRoster.Entry?) -> Unit)? = null
    ): List<WorkerResult> {
        if (subtasks.isEmpty()) return emptyList()
        for (st in subtasks) onSpawn?.invoke(st, NovaRoster.entryFor(st.slug, entries))
        val pool = java.util.concurrent.Executors.newFixedThreadPool(poolSize.coerceIn(1, subtasks.size))
        try {
            val futures = subtasks.map { st ->
                pool.submit<WorkerResult> {
                    val entry = NovaRoster.entryFor(st.slug, entries)
                    when {
                        entry == null -> WorkerResult(
                            st.slug, st.slug, st.task, false,
                            "Worker failed — ${st.slug}: that slug is not in the roster, so no worker could run for it."
                        )
                        else -> {
                            val instructions = NovaRoster.instructionsFor(st.slug, entries, loadText)
                            if (instructions == null) {
                                WorkerResult(
                                    st.slug, entry.name, st.task, false,
                                    "Worker failed — ${entry.name} (${st.slug}): its roster document could not be read, so no worker could run for it."
                                )
                            } else {
                                try {
                                    val out = runner.run(st, entry, instructions)
                                    if (out.isBlank()) {
                                        WorkerResult(st.slug, entry.name, st.task, false,
                                            "Worker failed — ${entry.name} (${st.slug}): the worker returned nothing.")
                                    } else {
                                        WorkerResult(st.slug, entry.name, st.task, true, out)
                                    }
                                } catch (e: Exception) {
                                    WorkerResult(
                                        st.slug, entry.name, st.task, false,
                                        "Worker failed — ${entry.name} (${st.slug}): ${e.message ?: e.javaClass.simpleName}"
                                    )
                                }
                            }
                        }
                    }
                }
            }
            return futures.map { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    /** The fold text the deciding turn reads: every worker's
     *  result, in subtask order, each under its specialist's
     *  name — failures included, named, never dropped. */
    fun foldText(results: List<WorkerResult>): String =
        results.joinToString("\n\n") { r ->
            if (r.ok) "Worker result — ${r.name} (${r.slug}):\n${r.text}"
            else "Worker result — ${r.name} (${r.slug}):\n${r.text}"
        }
}

/**
 * NovaRosterAssets — the thin Android glue: loads the index and
 * persona files from the APK assets. Everything testable lives
 * in the pure core above; this class only reads assets.
 */
class NovaRosterAssets(private val ctx: Context) {

    private var entriesCache: List<NovaRoster.Entry>? = null

    fun entries(): List<NovaRoster.Entry> {
        entriesCache?.let { return it }
        // vc92 hook H5b (Lane D report §3, audit E-4): cache
        // only a non-blank index that parses to a non-empty
        // list; a blank/unreadable index is journalled (kind
        // "asset-load", stage "roster") and returned WITHOUT
        // caching, so the next call retries.
        val text = assetText(NovaRoster.INDEX_ASSET)
        val parsed = if (text.isBlank()) emptyList() else NovaRoster.parseIndex(text)
        if (parsed.isNotEmpty()) { entriesCache = parsed; return parsed }
        try { NovaJournal.write("asset-load", "roster", "roster/index.json loaded blank or unreadable, or parsed to no entries; not cached — the next call retries, and the heal pass's asset check reports it.") } catch (e: Exception) { }
        return parsed
    }

    fun candidates(jobText: String, limit: Int = 5): List<NovaRoster.Candidate> =
        NovaRoster.candidates(jobText, entries(), limit)

    fun instructionsFor(slug: String): String? =
        NovaRoster.instructionsFor(slug, entries()) { path -> assetTextOrNull(path) }

    fun request(jobText: String, chosenSlug: String? = null): RosterSpawn.Request =
        RosterSpawn.request(jobText, entries(), { path -> assetTextOrNull(path) }, chosenSlug)

    /** Execute subtasks against the shipped roster documents
     *  through [runner] — the assets-backed door onto
     *  [RosterExecutor] NovaChat's staffing path uses. */
    fun execute(
        subtasks: List<RosterExecutor.Subtask>,
        runner: RosterExecutor.WorkerRunner,
        poolSize: Int = 3,
        onSpawn: ((RosterExecutor.Subtask, NovaRoster.Entry?) -> Unit)? = null
    ): List<RosterExecutor.WorkerResult> =
        RosterExecutor.execute(subtasks, entries(), { path -> assetTextOrNull(path) }, runner, poolSize, onSpawn)

    private fun assetText(name: String): String = try {
        ctx.assets.open(name).bufferedReader(Charsets.UTF_8).readText()
    } catch (e: Exception) {
        ""
    }

    private fun assetTextOrNull(name: String): String? = try {
        ctx.assets.open(name).bufferedReader(Charsets.UTF_8).readText()
    } catch (e: Exception) {
        null
    }
}
