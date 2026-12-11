package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaStudyRoads — her study roads, the machinery of the
 * always-learn standard for build, debug and rebuild-self
 * work (owner's charter, 2026-11-24 06:47 EST, with his
 * amendment: "i need something that she can see the whole
 * video" — YouTube is eyes and ears, never transcript
 * only).
 *
 * ONE LOOP, and this file is its spine — the owner's
 * SEARCH ORDER (2026-12-01: "search files then websites,
 * all google, openai, github, YouTube and take then know
 * then proceed the next step"), built in vc214:
 *   name the exact problem → HER FILES FIRST (cabinet /
 *   vault — if the answer stands there, the search ends)
 *   → THE SWEEP, all of the websites in his order:
 *   Google → OpenAI → GitHub → YouTube → the cross-check
 *   → distill into the cabinet in her own words, source
 *   named, tiered → use the know, proceed to the next
 *   step → the lesson filed.
 * One ordered sweep, never one-road-at-a-time: [planFor]
 * returns the sweep whatever door the problem came by.
 *
 * The stops:
 *  - GOOGLE (her general web road, web_search): the
 *    exact error text / failing step is the query, never
 *    the topic. Primary sources first (official docs,
 *    the project's own pages), summaries last. Date and
 *    version are checked against her own tree before a
 *    fix is trusted — a right answer for the wrong
 *    version is a wrong answer.
 *  - OPENAI: [OPENAI_SEAT_MODEL] — GPT-6 Sol, the OpenAI
 *    seat in her router chain (NovaBrains Pick.MAIN) —
 *    asked the exact problem as a knowledge source
 *    through the standing router road. What comes back
 *    is a MODEL ANSWER: the model speaking from what it
 *    knows, labelled as one wherever it is used or
 *    filed, never dressed as a web result, and never a
 *    source that counts at the cross-check — a lead to
 *    check, nothing more. (The direct OpenAI provider
 *    door was removed at vc130; the seat in her chain is
 *    the OpenAI road she truly has.)
 *  - GITHUB: she hunts for herself — repos, issues, code
 *    for the exact failure. The REPO LAW governs every
 *    step unchanged: clone read-only into intake, verdict
 *    use it / take the know / reject it, one clone per
 *    repo, NOTHING run from a clone. A fix in an issue
 *    thread is take-the-know.
 *  - YOUTUBE: the transcript read like a document PLUS
 *    frames across the WHOLE video, start to end —
 *    [framePlan]'s seek-don't-play sampling (exact frames
 *    by timestamp, denser where the screen changes).
 *    Screen content is read as content — code, terminals,
 *    error dialogs are often the whole point. Words and
 *    frames align by timestamp; the distilled note keeps
 *    the timestamp pointers. Frames ride the brain's own
 *    image-message road (the shipped wire forms that
 *    already carry her image attachments), answered by
 *    the main seat chain, with the local fallback's
 *    vision component as the on-device stand-in.
 *
 * THE OWNER'S THREE ADDITIONS (2026-12-01 13:24 EST,
 * "Do it ur way" — his accepted tightenings):
 *  - THE STOP RULE: if her files answer the question
 *    whole, the search ends there — the sweep does not
 *    run out of habit.
 *  - THE SCALE RULE: the full sweep is for REAL
 *    searches. A quick look (one fact, one error) may
 *    close after her files + one website stop when that
 *    stop answers it ([quickLookPlan]); the remaining
 *    stops are owed only when the earlier stops come up
 *    empty or fight each other.
 *  - MODEL ANSWERS LABELLED: what the OpenAI stop
 *    returns files in the distill as a MODEL ANSWER —
 *    its own source kind — and the cross-check never
 *    counts a model answer as a primary source.
 *
 * THE CROSS-CHECK, before a learned fix rides a build or
 * a debug job: two sources agreeing, or one primary
 * source. Sources that fight are BOTH filed and she says
 * so — she never silently picks one. ([crossCheck].)
 *
 * THE GAPS LIST: every wall she cannot yet climb becomes
 * a to-learn node in the cabinet (the store's studyGaps
 * array, a cabinet section of its own). Her quiet time
 * studies the list oldest-first, so her mind grows
 * between jobs too, aimed at build, debugging and
 * rebuilding herself.
 *
 * The three levels stand inside every step: learn —
 * automatic; use the know — automatic; RUN anything off
 * these roads — only on his separate word. Nothing in
 * this file runs anything.
 */
object NovaStudyRoads {

    const val GAPS_KEY: String = "studyGaps"

    /** The OpenAI stop's seat of record: the OpenAI model
     *  in her router chain (NovaBrains Pick.MAIN), friendly
     *  name GPT-6 Sol. The stop asks this seat the problem
     *  as a knowledge source, through the standing router
     *  road; its answer is a model answer, labelled as one. */
    const val OPENAI_SEAT_MODEL: String = "openai/gpt-6-sol"
    const val OPENAI_SEAT_NAME: String = "GPT-6 Sol"

    /** The door a problem arrived by. Since vc214 the
     *  plan is the one sweep whatever the door — the enum
     *  stays as the record of where she entered, and the
     *  gaps list keeps naming roads by it. */
    enum class Road { WEB, GITHUB, YOUTUBE }

    /** One step of a study plan: [kind] is the machinery
     *  family (cabinet / web / version-check / openai /
     *  github / repo-law / transcript / frames / align /
     *  crosscheck / distill / use / file), [text] the step
     *  in her own words — the plan is a surface she can
     *  show him. */
    data class Step(val kind: String, val text: String)

    /**
     * The plan for one problem: THE SWEEP, in the owner's
     * order (vc214). The cabinet step is ALWAYS first —
     * her own filed know is checked before any website is
     * walked (the pinpoint rule) — then all of the
     * websites in his order (Google → OpenAI → GitHub →
     * YouTube), then the cross-check, and the distill +
     * use + file steps close every plan. [road] names the
     * door the problem arrived by; it no longer narrows
     * the plan — one ordered sweep, never
     * one-road-at-a-time.
     */
    fun planFor(problem: String, road: Road): List<Step> {
        val steps = mutableListOf<Step>()
        steps.add(Step("cabinet", "Cabinet first: scan the one index for \"$problem\" — a lesson, a law or a note she already holds ends the search here; the sweep does not run out of habit."))
        steps.add(Step("web", "Google, her general web road (web_search): search the exact error text / failing step — not the topic. Primary sources first (official docs, the project's own pages); summaries last."))
        steps.add(Step("version-check", "Check the source's date and version against her own tree before trusting a fix: a right answer for the wrong version is a wrong answer."))
        steps.add(Step("openai", "OpenAI: ask $OPENAI_SEAT_NAME — the OpenAI seat in her router chain — the exact problem, as a knowledge source. Its answer is a MODEL ANSWER, labelled as one wherever it is used or filed — never dressed as a web result, and never a source that counts at the cross-check; it is a lead to check."))
        steps.add(Step("github", "GitHub: hunt the exact failure herself — issues, then code, then repos."))
        steps.add(Step("repo-law", "The repo law governs: clone read-only into intake, one clone per repo, verdict use it / take the know / reject it. Nothing from a clone is run — running stands on his separate word."))
        steps.add(Step("transcript", "Read the whole transcript like a document — the words."))
        steps.add(Step("frames", "See the whole video: frames by exact timestamp across its full length (seek-don't-play), denser where the screen changes; screen content — code, terminals, error dialogs — read as content."))
        steps.add(Step("align", "Align words and frames by timestamp; the distilled note keeps the timestamp pointers so the exact moment can be re-checked."))
        steps.add(Step("crosscheck", "Cross-check before the fix rides any build or debug job: two sources agreeing, or one primary source. Sources that fight are both filed, and she says so."))
        steps.add(Step("distill", "Distill into the cabinet in her own words — source named, tiered at birth — never a hoarded copy. What the OpenAI stop returned files as a MODEL ANSWER — its own source kind, never as a web source."))
        steps.add(Step("use", "Use the know on the job that raised the problem — then proceed to the next step of the work with the know in hand."))
        steps.add(Step("file", "File the lesson: what the wall was, what climbed it, what to reach for first next time."))
        return steps
    }

    /**
     * THE QUICK LOOK (the scale rule, owner's addition
     * 2026-12-01): one fact, one error — her files, then
     * ONE website stop (Google, her general web road).
     * When that stop answers it, the look closes here;
     * the full sweep ([planFor]) is owed only when the
     * files and the one stop come up empty or fight each
     * other. The cabinet step is the sweep's own — the
     * stop rule rides it unchanged.
     */
    fun quickLookPlan(problem: String): List<Step> {
        val steps = mutableListOf<Step>()
        steps.add(Step("cabinet", "Cabinet first: scan the one index for \"$problem\" — a lesson, a law or a note she already holds ends the search here; the sweep does not run out of habit."))
        steps.add(Step("web", "Google, her general web road (web_search): search the exact error text / failing step — not the topic. Primary sources first (official docs, the project's own pages); summaries last. If this stop answers the look, it closes here — the full sweep is owed only when the files and this stop come up empty or fight each other."))
        return steps
    }

    /** Base frame grid spacing for a video study, seconds. */
    const val FRAME_GRID_SEC: Int = 30

    /** How far either side of a screen change the sampling
     *  densifies, seconds. */
    const val FRAME_CHANGE_HALO_SEC: Int = 1

    /**
     * The seek-don't-play frame plan: exact timestamps to
     * ask the composition for — a base grid over the whole
     * video (start to end, never a skim), densified around
     * every screen change (the change second and its halo),
     * sorted, de-duplicated, inside the video's length.
     * Same input, same plan — the determinism the pattern
     * is kept for.
     */
    fun framePlan(durationSec: Int, changePointsSec: List<Int>): List<Int> {
        if (durationSec <= 0) return emptyList()
        val out = sortedSetOf<Int>()
        out.add(0)
        var t = FRAME_GRID_SEC
        while (t < durationSec) {
            out.add(t)
            t += FRAME_GRID_SEC
        }
        out.add(durationSec - 1)
        for (c in changePointsSec) {
            for (d in -FRAME_CHANGE_HALO_SEC..FRAME_CHANGE_HALO_SEC) {
                val ts = c + d
                if (ts in 0 until durationSec) out.add(ts)
            }
        }
        return out.toList()
    }

    /** The transcript window belonging to one frame: the
     *  seconds of speech that frame stands inside, clamped
     *  to the video — words and frames aligned by
     *  timestamp. */
    fun transcriptWindow(frameTs: Int, durationSec: Int): IntRange {
        val start = maxOf(0, frameTs - 5)
        val end = minOf(durationSec, frameTs + 10)
        return start..end
    }

    // ---------- the cross-check ----------

    /** One source's testimony: whether it is a primary
     *  source, and the fix it supports (sources supporting
     *  the same fix carry the same stance line).
     *  [modelAnswer] marks the OpenAI stop's return: a
     *  MODEL ANSWER is its own source kind — a lead to
     *  check, never a source at the cross-check (owner's
     *  addition, 2026-12-01). */
    data class Source(val primary: Boolean, val stance: String, val modelAnswer: Boolean = false)

    enum class CrossVerdict { RIDES, BLOCKED_FIGHT, INSUFFICIENT }

    /**
     * The cross-check of record: RIDES when two sources
     * agree on a fix, or when a single primary source
     * stands behind one. BLOCKED_FIGHT when sources
     * support different fixes with no agreement and no
     * lone primary — both are filed, and she says so.
     * Anything else has not earned a build.
     *
     * A MODEL ANSWER never counts here (owner's addition,
     * 2026-12-01): not as the lone primary, and not
     * toward the two agreeing — it is filtered out before
     * the verdict is computed, so a model answer alone,
     * or model answers agreeing with each other, can
     * never earn a build.
     */
    fun crossCheck(sources: List<Source>): CrossVerdict {
        val real = sources.filter { !it.modelAnswer }
        if (real.isEmpty()) return CrossVerdict.INSUFFICIENT
        val stances = real.groupBy { it.stance }
        val agreed = stances.values.any { it.size >= 2 }
        if (agreed) return CrossVerdict.RIDES
        if (real.size == 1 && real[0].primary) return CrossVerdict.RIDES
        if (stances.size >= 2) return CrossVerdict.BLOCKED_FIGHT
        return CrossVerdict.INSUFFICIENT
    }

    // ---------- the gaps list ----------

    fun gaps(root: JSONObject): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val arr = root.optJSONArray(GAPS_KEY) ?: return out
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    /** A wall she cannot yet climb becomes a to-learn
     *  node. An already-open gap for the same problem is
     *  not duplicated — the standing node is returned. */
    fun addGap(root: JSONObject, problem: String, road: String, now: Long, hand: String = "hers"): String? {
        if (problem.isEmpty()) return null
        val arr = root.optJSONArray(GAPS_KEY) ?: JSONArray().also { root.put(GAPS_KEY, it) }
        for (g in gaps(root)) {
            if (g.optString("problem", "") == problem && g.optString("status", "") == "open") {
                return g.optString("id", "")
            }
        }
        val id = novaNewId()
        arr.put(
            JSONObject()
                .put("id", id)
                .put("problem", problem)
                .put("road", road)
                .put("status", "open")
                .put("ts", now)
                .put("changed", now)
                .put("hand", hand)
                .put("lessonRef", "")
        )
        return id
    }

    /** The next gap her quiet time studies: the oldest
     *  open one. Null when the list stands clear. */
    fun nextGap(root: JSONObject): JSONObject? =
        gaps(root)
            .filter { it.optString("status", "") == "open" }
            .minByOrNull { it.optLong("ts", 0L) }

    /** A gap studied: closed with the lesson it produced,
     *  the lesson's cabinet address standing on the node. */
    fun closeGap(root: JSONObject, id: String, lessonRef: String, now: Long): Boolean {
        for (g in gaps(root)) {
            if (g.optString("id", "") == id) {
                g.put("status", "studied")
                g.put("lessonRef", lessonRef)
                g.put("changed", now)
                return true
            }
        }
        return false
    }

    fun editGap(root: JSONObject, id: String, newProblem: String, now: Long): Boolean {
        for (g in gaps(root)) {
            if (g.optString("id", "") == id) {
                g.put("problem", newProblem)
                g.put("changed", now)
                return true
            }
        }
        return false
    }

    fun removeGap(root: JSONObject, id: String): Boolean {
        val arr = root.optJSONArray(GAPS_KEY) ?: return false
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            if (rec.optString("id", "") == id) {
                arr.remove(i)
                return true
            }
        }
        return false
    }
}
