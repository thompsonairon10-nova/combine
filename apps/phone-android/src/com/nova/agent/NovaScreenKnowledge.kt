// SCREEN KNOWLEDGE (sharp-hands lane, 2026-11-22) — she remembers
// the apps she has driven: the screens she has seen, their stable
// elements, and the roads between them. Learned on the job, from
// her own drives only (the AutoDroid know, taken in her own code —
// see the lane's INSPECTION-AND-DESIGN.md §4): AutoDroid's
// content-free screen signature and its roads-as-observed-
// transitions, rebuilt for a standalone phone app with the bounds
// and staleness discipline the shelf systems never had.
//
// THE DISCIPLINE, in one breath: knowledge is a HINT, never a
// coordinate source. Nothing in this file holds a bound, a pixel or
// a traversal index — a screen is keyed by the hash of its classes
// and labels, an element by its class and label, a road by the
// words that were tapped and the screen they landed on. Every touch
// still resolves and proves itself against a fresh read
// (NovaPhoneHands.resolveTarget / proveTarget never consult this
// store). Stale knowledge that disagrees with the live screen loses
// silently and is corrected from that same live read.
//
// Bounds, enforced on every write: MAX_APPS apps, MAX_SCREENS_PER_APP
// screens per app, MAX_ELEMENTS_PER_SCREEN elements per screen,
// MAX_ROADS_PER_SCREEN roads per screen; eviction is
// least-recently-seen first. Screens carry the cabinet's label
// discipline: an L0 line at NovaCabinet.L0_CAP and an L1 summary at
// NovaCabinet.L1_CAP. When an app's version changes, its roads are
// dropped (screens stay, demoted to unverified — roads are the
// perishable part).
//
// The core is pure functions over a JSONObject store; the glue at
// the foot loads and saves one plain file in her own store dir
// (screen-knowledge.json under NovaStore.STORE_DIR) around drive
// runs. A load or save failure never breaks a run.

package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object NovaScreenKnowledge {

    const val MAX_APPS = 20
    const val MAX_SCREENS_PER_APP = 30
    const val MAX_ELEMENTS_PER_SCREEN = 40
    const val MAX_ROADS_PER_SCREEN = 24
    const val HINT_CAP = 1200
    const val STORE_FILE = "screen-knowledge.json"

    /** Overlap recognition: a new signature is the same screen as a
     *  stored one when their element sets share at least this many
     *  elements and at least this fraction of their union. */
    const val OVERLAP_MIN_SHARED = 3
    const val OVERLAP_MIN_FRACTION = 0.6

    // ---------- identity (labels and classes only — never
    // ---------- values, bounds or indices) ----------

    fun normText(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim().replace(Regex(" +"), " ")

    fun clsSimple(cls: String): String = cls.substringAfterLast('.')

    /** A field's own words, with the protected-field rule the
     *  summary keeps: a reserved field contributes its LABEL only —
     *  its value never enters knowledge, as it never enters a
     *  summary. Any other field falls back to its text when its
     *  label is blank. */
    fun ownWords(f: NovaAutoRun.FieldLine): String =
        if (f.reserved != "none") f.label else f.label.ifBlank { f.text }

    /** An element's stable key: its class and its own words. */
    fun elementKey(f: NovaAutoRun.FieldLine): String =
        clsSimple(f.cls) + "|" + normText(ownWords(f))

    fun roleOf(f: NovaAutoRun.FieldLine): String = when {
        f.editable -> "field"
        clsSimple(f.cls) in setOf("Switch", "CheckBox", "RadioButton", "ToggleButton", "CompoundButton") -> "toggle"
        f.clickable -> "tappable"
        else -> "text"
    }

    /** The screen's signature: the package plus the sorted multiset
     *  of its elements' keys, hashed. Same layout, different data
     *  (a chat with different messages) is the same screen; a
     *  changed layout is a new one. */
    fun signature(pkg: String, fields: List<NovaAutoRun.FieldLine>): String {
        val lines = fields.map { elementKey(it) }.sorted()
        val raw = pkg + "\n" + lines.joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    // ---------- labels (the cabinet discipline: L0 / L1) ----------

    private fun displayLabels(fields: List<NovaAutoRun.FieldLine>): List<String> =
        fields.map { ownWords(it).trim() }.filter { it.isNotBlank() }.distinct()

    fun l0For(pkg: String, fields: List<NovaAutoRun.FieldLine>): String {
        val short = pkg.substringAfterLast('.').ifBlank { pkg }
        val labels = displayLabels(fields).take(3)
        val body = if (labels.isEmpty()) short else short + ": " + labels.joinToString(" · ")
        return body.take(NovaCabinet.L0_CAP)
    }

    fun l1For(fields: List<NovaAutoRun.FieldLine>): String {
        val labels = displayLabels(fields).take(10)
        val body = if (labels.isEmpty()) "A screen with no labelled elements."
        else "A screen with: " + labels.joinToString(", ") + "."
        return body.take(NovaCabinet.L1_CAP)
    }

    // ---------- the store's shape ----------
    // { "apps": { "<pkg>": { "firstSeen": n, "lastSeen": n,
    //     "versionCode": n,
    //     "screens": { "<sig>": { "l0": "", "l1": "", "visits": n,
    //         "lastSeen": n, "elements": [ {"key","cls","label","role"} ],
    //         "roads": [ {"on","to","via","hits"} ] } } } } }

    fun appsRoot(store: JSONObject): JSONObject {
        val apps = store.optJSONObject("apps")
        if (apps != null) return apps
        val fresh = JSONObject()
        store.put("apps", fresh)
        return fresh
    }

    private fun appRecord(store: JSONObject, pkg: String, nowMs: Long): JSONObject {
        val apps = appsRoot(store)
        val existing = apps.optJSONObject(pkg)
        if (existing != null) return existing
        val app = JSONObject()
            .put("firstSeen", nowMs)
            .put("lastSeen", nowMs)
            .put("screens", JSONObject())
        apps.put(pkg, app)
        // The app bound: evict the least-recently-seen other app.
        while (apps.length() > MAX_APPS) {
            var victim: String? = null
            var victimSeen = Long.MAX_VALUE
            val keys = apps.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k == pkg) continue
                val seen = apps.optJSONObject(k)?.optLong("lastSeen", 0L) ?: 0L
                if (seen < victimSeen) { victimSeen = seen; victim = k }
            }
            if (victim == null) break
            apps.remove(victim)
        }
        return app
    }

    private fun screensRoot(app: JSONObject): JSONObject {
        val screens = app.optJSONObject("screens")
        if (screens != null) return screens
        val fresh = JSONObject()
        app.put("screens", fresh)
        return fresh
    }

    private fun elementsArray(fields: List<NovaAutoRun.FieldLine>): JSONArray {
        val out = JSONArray()
        val seen = mutableSetOf<String>()
        for (f in fields) {
            val key = elementKey(f)
            if (!seen.add(key)) continue
            out.put(
                JSONObject()
                    .put("key", key)
                    .put("cls", clsSimple(f.cls))
                    .put("label", ownWords(f).trim().take(60))
                    .put("role", roleOf(f))
            )
            if (out.length() >= MAX_ELEMENTS_PER_SCREEN) break
        }
        return out
    }

    /** Write one screen from a live read: created on first sight,
     *  and on every later sight its element set is REPLACED from
     *  the live read — the correction is the design, not an error
     *  path. The screen bound evicts the least-recently-seen other
     *  screen. */
    private fun writeScreen(app: JSONObject, pkg: String, sig: String, fields: List<NovaAutoRun.FieldLine>, nowMs: Long): JSONObject {
        val screens = screensRoot(app)
        val screen = screens.optJSONObject(sig) ?: JSONObject()
            .put("visits", 0)
            .put("roads", JSONArray())
        screen.put("l0", l0For(pkg, fields))
        screen.put("l1", l1For(fields))
        screen.put("elements", elementsArray(fields))
        screen.put("visits", screen.optInt("visits", 0) + 1)
        screen.put("lastSeen", nowMs)
        screens.put(sig, screen)
        while (screens.length() > MAX_SCREENS_PER_APP) {
            var victim: String? = null
            var victimSeen = Long.MAX_VALUE
            val keys = screens.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k == sig) continue
                val seen = screens.optJSONObject(k)?.optLong("lastSeen", 0L) ?: 0L
                if (seen < victimSeen) { victimSeen = seen; victim = k }
            }
            if (victim == null) break
            screens.remove(victim)
        }
        return screen
    }

    private fun elementKeysOf(screen: JSONObject): Set<String> {
        val out = mutableSetOf<String>()
        val elements = screen.optJSONArray("elements") ?: return out
        for (i in 0 until elements.length()) {
            val key = elements.optJSONObject(i)?.optString("key", "") ?: ""
            if (key.isNotBlank()) out += key
        }
        return out
    }

    // ---------- recording + consultation (one call per step) ----------

    /**
     * Note one step's fresh read and answer with (the screen's
     * signature, the hint for the brain — "" when nothing is known).
     *
     * Recognition: an exact signature hit speaks first. A new
     * signature whose element set overlaps a stored screen of the
     * same app above the threshold IS that screen — its stored
     * elements are corrected from this live read and the hint is
     * given under the stored signature, so roads stay attached.
     * Anything else is a first sight: recorded, no hint yet.
     */
    fun noteStep(store: JSONObject, pkg: String, fields: List<NovaAutoRun.FieldLine>, nowMs: Long): Pair<String, String> {
        if (pkg.isBlank() || fields.isEmpty()) return "" to ""
        val app = appRecord(store, pkg, nowMs)
        app.put("lastSeen", nowMs)
        val sig = signature(pkg, fields)
        val screens = screensRoot(app)
        if (screens.has(sig)) {
            writeScreen(app, pkg, sig, fields, nowMs)
            return sig to hintFor(app, sig)
        }
        val liveKeys = fields.map { elementKey(it) }.toSet()
        var bestSig: String? = null
        var bestScore = -1.0
        var bestSeen = -1L
        val keys = screens.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val screen = screens.optJSONObject(k) ?: continue
            val storedKeys = elementKeysOf(screen)
            if (storedKeys.isEmpty()) continue
            val shared = liveKeys.intersect(storedKeys).size
            val union = liveKeys.union(storedKeys).size
            if (shared < OVERLAP_MIN_SHARED || union == 0) continue
            val score = shared.toDouble() / union.toDouble()
            if (score < OVERLAP_MIN_FRACTION) continue
            val seen = screen.optLong("lastSeen", 0L)
            if (score > bestScore || (score == bestScore && seen > bestSeen)) {
                bestScore = score; bestSeen = seen; bestSig = k
            }
        }
        if (bestSig != null) {
            writeScreen(app, pkg, bestSig, fields, nowMs)
            return bestSig to hintFor(app, bestSig)
        }
        writeScreen(app, pkg, sig, fields, nowMs)
        return sig to ""
    }

    /** The hint text for one recognised screen: its L1, then its
     *  roads in the brain's words — the words that were tapped and
     *  the screen they landed on. Bounded at HINT_CAP. */
    fun hintFor(app: JSONObject, sig: String): String {
        val screens = screensRoot(app)
        val screen = screens.optJSONObject(sig) ?: return ""
        val out = StringBuilder()
        out.append(screen.optString("l1", ""))
        val roads = screen.optJSONArray("roads")
        if (roads != null && roads.length() > 0) {
            val lines = mutableListOf<String>()
            for (i in 0 until roads.length()) {
                val road = roads.optJSONObject(i) ?: continue
                val dest = screens.optJSONObject(road.optString("to", ""))?.optString("l0", "") ?: ""
                if (dest.isBlank()) continue
                val hits = road.optInt("hits", 1)
                lines += "tap \"${road.optString("on", "")}\" → $dest${if (hits > 1) " (seen $hits times)" else ""}"
            }
            if (lines.isNotEmpty()) {
                out.append("\nRoads learned from here: ").append(lines.joinToString("; "))
            }
        }
        return out.toString().take(HINT_CAP)
    }

    /** Record one observed road: on [fromSig]'s screen, tapping
     *  [on] (by [via]) landed on [toSig]. Called only when a landed
     *  touch actually changed the signature at the next read — a
     *  touch that changed nothing teaches no road. */
    fun recordRoad(store: JSONObject, pkg: String, fromSig: String, on: String, via: String, toSig: String, nowMs: Long) {
        if (pkg.isBlank() || fromSig.isBlank() || toSig.isBlank() || fromSig == toSig || on.isBlank()) return
        val app = appsRoot(store).optJSONObject(pkg) ?: return
        val screen = screensRoot(app).optJSONObject(fromSig) ?: return
        val roads = screen.optJSONArray("roads") ?: JSONArray().also { screen.put("roads", it) }
        var found: JSONObject? = null
        for (i in 0 until roads.length()) {
            val road = roads.optJSONObject(i) ?: continue
            if (road.optString("on") == on && road.optString("to") == toSig) { found = road; break }
        }
        if (found != null) {
            found.put("hits", found.optInt("hits", 1) + 1)
        } else {
            roads.put(JSONObject().put("on", on).put("to", toSig).put("via", via).put("hits", 1))
            while (roads.length() > MAX_ROADS_PER_SCREEN) {
                var victimIdx = -1
                var victimHits = Int.MAX_VALUE
                for (i in 0 until roads.length()) {
                    val hits = roads.optJSONObject(i)?.optInt("hits", 1) ?: 1
                    if (hits < victimHits) { victimHits = hits; victimIdx = i }
                }
                if (victimIdx < 0) break
                roads.remove(victimIdx)
            }
        }
        screen.put("lastSeen", nowMs)
    }

    /** The version signal, used: when the app's versionCode changes,
     *  its roads are dropped — screens stay as unverified memory,
     *  roads are the perishable part. A first sighting just stamps
     *  the version. */
    fun noteAppVersion(store: JSONObject, pkg: String, versionCode: Long) {
        if (pkg.isBlank() || versionCode <= 0L) return
        val app = appsRoot(store).optJSONObject(pkg) ?: return
        val stored = app.optLong("versionCode", -1L)
        if (stored == versionCode) return
        if (stored != -1L) {
            val screens = screensRoot(app)
            val keys = screens.keys()
            while (keys.hasNext()) {
                screens.optJSONObject(keys.next())?.put("roads", JSONArray())
            }
        }
        app.put("versionCode", versionCode)
    }

    /** The app's versionCode as the glue can read it, or -1. */
    fun versionCodeOf(ctx: Context, pkg: String): Long = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(pkg, 0).versionCode.toLong()
    } catch (t: Throwable) {
        -1L
    }

    // ---------- glue (the only store-touching code) ----------

    fun load(ctx: Context): JSONObject = try {
        val f = File(File(ctx.filesDir, NovaStore.STORE_DIR), STORE_FILE)
        if (f.exists()) JSONObject(f.readText()) else JSONObject()
    } catch (t: Throwable) {
        JSONObject()
    }

    fun save(ctx: Context, store: JSONObject) {
        try {
            val dir = File(ctx.filesDir, NovaStore.STORE_DIR)
            dir.mkdirs()
            File(dir, STORE_FILE).writeText(store.toString())
        } catch (t: Throwable) {
            // A failed save never breaks a run; the knowledge is a
            // hint, and a lost hint costs nothing but relearning.
        }
    }
}
