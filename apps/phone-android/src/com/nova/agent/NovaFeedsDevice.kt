package com.nova.agent

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * NovaFeedsDevice — the thin device glue for the Feeds tab
 * (vc74 charter item 4; the pure core is NovaFeeds.kt). It
 * binds the core to the device, after NovaWeatherDevice's
 * proven shape:
 *
 *  - CACHE: NovaStore settings under [CACHE_KEY] ("feedsCache"
 *    — components only, via NovaFeeds.cacheToJson). The legacy
 *    root key "feed" is NEVER used: NovaStore drops that key on
 *    every load (the removed pre-vc69 Feed's grave), so a cache
 *    stored there would vanish.
 *  - REFRESH: a single-flight daemon thread ("nova-feeds-
 *    refresh") that fetches every source in NovaFeeds.SOURCES,
 *    parses, dedupes, and — only when the deduped set's hash
 *    changed — re-curates. The UI path never touches the
 *    network: the page serves the cache and nudges this thread.
 *  - CURATION: NovaBrains.sendSyncForRole on the "synthesiser"
 *    role (the deciding tier — the owner's selected model).
 *    (vc212: the offline leg, NovaFallback.engineAnswer,
 *    leaves with the local brain.) Any
 *    failure leaves the digest null and the cache's
 *    curationState "down": the page then renders the labelled
 *    unranked list. Summaries are never invented here.
 *  - REFRESH MODEL (v1): on page open when stale, opportuni-
 *    stically at chat head via [prefetch] (wired beside the
 *    weather prefetch in NovaContext.wirePrefetchCaches),
 *    and manually from the page's Refresh button. Never more
 *    often than NovaFeeds.FRESH_MS; single-flight always. No
 *    closed-app pre-fetch: Feeds does not ride NovaWorkService
 *    (charter item 10 confines notifications; the census names
 *    this limit plainly).
 */
object NovaFeedsDevice {

    /** Settings key for the feeds cache object. */
    const val CACHE_KEY: String = "feedsCache"

    /** vc94 Order 15: settings keys for the owner's story
     *  feedback — per-guid votes ("feedsVotes": guid -> +1/-1)
     *  and per-source tallies ("feedsSourceVotes": sourceId
     *  -> net score). Recorded by the card's thumbs, read by
     *  the curation leg ([NovaFeeds.feedbackNote]). */
    const val VOTES_KEY: String = "feedsVotes"
    const val SOURCE_VOTES_KEY: String = "feedsSourceVotes"

    /** Single-flight guard: one refresh thread at a time, ever. */
    private val refreshing = AtomicBoolean(false)

    /** A3-22: true when the in-flight (or next) refresh was
     *  asked for by the user from the Feeds page's Refresh
     *  button, as opposed to a prefetch / page-open nudge.
     *  Set by NovaFeedsPage's Refresh door; consumed (reset
     *  to false) when that refresh completes. A user-requested
     *  refresh that completes with no new cache surfaces a
     *  chat note instead of failing silently. */
    @Volatile var userRequested: Boolean = false

    /** The stored cache, or null when none was ever saved (or
     *  the stored shape no longer parses). */
    fun loadCache(): NovaFeeds.Cache? {
        return try {
            NovaFeeds.cacheFromJson(NovaStore.settings().optJSONObject(CACHE_KEY))
        } catch (e: Exception) {
            null
        }
    }

    /** The recorded per-guid votes (guid -> +1/-1). */
    fun loadVotes(): Map<String, Int> = readIntMap(VOTES_KEY)

    /** The recorded per-source tallies (sourceId -> net). */
    fun loadSourceTallies(): Map<String, Int> = readIntMap(SOURCE_VOTES_KEY)

    private fun readIntMap(key: String): Map<String, Int> {
        return try {
            val o = NovaStore.settings().optJSONObject(key) ?: return emptyMap()
            val out = LinkedHashMap<String, Int>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = o.optInt(k, 0)
                if (v != 0) out[k] = v
            }
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun writeIntMap(key: String, map: Map<String, Int>) {
        try {
            val o = JSONObject()
            for ((k, v) in map) o.put(k, v)
            NovaStore.settings().put(key, o)
            NovaStore.saveSoon()
        } catch (e: Exception) {
            // Best-effort: a dropped vote only means the
            // tally forgets one tap.
        }
    }

    /**
     * Record one thumbs tap on [item] (vc94 Order 15):
     * the pure toggle decides the guid's new state; the
     * source tally moves by the same delta, so withdrawing
     * a vote unwinds its tally too. Returns the guid's new
     * vote (0 when withdrawn) for the page's re-render.
     */
    fun recordVote(item: NovaFeeds.Item, dir: Int): Int {
        val votes = loadVotes()
        val before = votes[item.guid] ?: 0
        val next = NovaFeeds.toggledVote(votes, item.guid, dir)
        val after = next[item.guid] ?: 0
        writeIntMap(VOTES_KEY, next)
        val delta = after - before
        if (delta != 0) {
            val tallies = LinkedHashMap(loadSourceTallies())
            val t = (tallies[item.sourceId] ?: 0) + delta
            if (t == 0) tallies.remove(item.sourceId) else tallies[item.sourceId] = t
            writeIntMap(SOURCE_VOTES_KEY, tallies)
        }
        return after
    }

    private fun saveCache(cache: NovaFeeds.Cache) {
        try {
            NovaStore.settings().put(CACHE_KEY, NovaFeeds.cacheToJson(cache))
            NovaStore.saveSoon()
        } catch (e: Exception) {
            // Best-effort: a dropped save only means the next
            // showing refreshes again.
        }
    }

    /**
     * Warm the cache when it cannot serve fresh — called from
     * the chat-head wiring beside the weather prefetch, so the
     * digest is usually warm before the tab opens. Costs
     * nothing when the cache is fresh.
     */
    fun prefetch(ctx: Context) {
        try {
            if (NovaFeeds.serve(loadCache(), System.currentTimeMillis()).needsRefresh) {
                requestRefresh(ctx)
            }
        } catch (e: Exception) {
            // Prefetch is an optimisation; its failure is silence.
        }
    }

    /** Ask for a refresh (single-flight; a second ask while one
     *  runs is a no-op). Cheap and non-blocking — safe on the
     *  UI path. */
    fun requestRefresh(ctx: Context) {
        val appCtx = ctx.applicationContext ?: ctx
        if (!refreshing.compareAndSet(false, true)) return
        val t = Thread {
            try {
                refreshOnce(appCtx)
            } catch (e: Exception) {
                // A failed refresh leaves the cache untouched —
                // the honest state, retried at the next trigger.
                onUserRefreshNoNewCache()
            } finally {
                refreshing.set(false)
            }
        }
        t.isDaemon = true
        t.name = "nova-feeds-refresh"
        t.start()
    }

    /**
     * One refresh pass, on the refresh thread: fetch every
     * source, parse, dedupe, curate if the set changed, save.
     * Returns true when a new cache was saved. When NO source
     * answered, the old cache is left untouched and false is
     * returned — a failed pass never poisons a good earlier
     * cache. When the pass completes and the Feeds page is the
     * current screen, the page is re-shown with the new cache.
     */
    fun refreshOnce(ctx: Context): Boolean {
        val collected = mutableListOf<NovaFeeds.Item>()
        var answered = 0
        for (source in NovaFeeds.SOURCES) {
            val items = fetchSource(source)
            if (items != null) {
                answered++
                collected.addAll(items)
            }
        }
        if (answered == 0 || collected.isEmpty()) {
            onUserRefreshNoNewCache()
            return false
        }
        val deduped = NovaFeeds.dedupe(collected)
        val pool = NovaFeeds.rankFallback(deduped)
        val now = System.currentTimeMillis()
        val old = loadCache()
        val hash = NovaFeeds.itemsHash(pool)
        var digest = old?.digest?.takeIf { it.itemsHash == hash }
        var curationState = old?.curationState ?: "none"
        if (digest == null) {
            digest = curate(ctx, pool, now)
            curationState = if (digest != null) "curated" else "down"
        }
        saveCache(NovaFeeds.Cache(now, pool, digest, curationState))
        // A3-22: a completed refresh consumes the user-requested
        // flag (the re-show below clears the page's Refreshing… line).
        userRequested = false
        NovaFeedsPage.refreshing = false
        reshowIfVisible()
        return true
    }

    /** A3-22 failure counterpart to [reshowIfVisible]: when a
     *  USER-requested refresh completes with no new cache, say
     *  so in chat instead of leaving the tap looking dead, and
     *  clear the page's Refreshing… flag via a re-show. Prefetch
     *  / page-open failures stay silent, as before. */
    private fun onUserRefreshNoNewCache() {
        if (!userRequested) return
        userRequested = false
        Handler(Looper.getMainLooper()).post {
            NovaFeedsPage.refreshing = false
            try {
                NovaChat.surfaceNote("Feeds refresh didn't reach any source — showing the last good picture.")
            } catch (e: Exception) {
                // No live chat surface — the note has nowhere to
                // land; the cleared flag above still un-sticks the page.
            }
            val act = NovaMainActivity.current ?: return@post
            if (act.screen == "feeds") act.show("feeds")
        }
    }

    /** Fetch + parse one source; null when the source did not
     *  answer at all (its items simply do not exist this cycle).
     *  vc134: every source is an RSS/Atom feed read by the one
     *  parser — the JSON-API kinds and their fan-out branches
     *  were removed with the social sources. */
    private fun fetchSource(source: NovaFeeds.Source): List<NovaFeeds.Item>? {
        return try {
            val body = NovaFeeds.httpFetch(source.url) ?: return null
            NovaFeeds.parseFeed(body, source)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * The curation leg: the cloud brain on the synthesiser
     * role. Null when it does not answer with a parseable
     * digest. (vc212: the on-device fallback leg leaves with
     * the local brain.)
     */
    private fun curate(ctx: Context, pool: List<NovaFeeds.Item>, nowMs: Long): NovaFeeds.Digest? {
        // vc94 Order 15: the owner's recorded feedback rides
        // the prompt (labels resolved from the source list);
        // with nothing recorded the note is "" and the
        // prompt is the pre-Order-15 form byte for byte.
        val talliesByLabel = LinkedHashMap<String, Int>()
        for ((id, v) in loadSourceTallies()) {
            talliesByLabel[NovaFeeds.sourceById(id)?.label ?: id] = v
        }
        val prompt = NovaFeeds.curationPrompt(
            pool, nowMs, NovaFeeds.feedbackNote(loadVotes(), talliesByLabel)
        )
        try {
            val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
            val reply = NovaBrains.sendSyncForRole(ctx, "synthesiser", NovaFeeds.CURATION_SYSTEM, msgs, withTools = false)
            if (reply.error == null) {
                NovaFeeds.parseCuration(reply.text, pool, nowMs)?.let { return it }
            }
        } catch (e: Exception) {
            // The cloud leg threw: no curation this round.
        }
        return null
    }

    /** Re-show the Feeds page after a refresh lands, when it is
     *  the screen currently up (the weather D9 re-show
     *  precedent, applied to a page instead of a briefing). */
    private fun reshowIfVisible() {
        val act = NovaMainActivity.current ?: return
        if (act.screen != "feeds") return
        // A3-22: the re-show clears the page's Refreshing… flag.
        NovaFeedsPage.refreshing = false
        Handler(Looper.getMainLooper()).post {
            NovaFeedsPage.refreshing = false
            val a = NovaMainActivity.current ?: return@post
            if (a.screen == "feeds") a.show("feeds")
        }
    }
}
