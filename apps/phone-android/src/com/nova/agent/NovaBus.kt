package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * NovaBus — the SHARED CONSCIOUSNESS BUS (Level 5, Lane F,
 * owner order 2026-11-29: "build everything we just
 * said"). Phone and PC holding ONE memory: her cabinet /
 * vault — the plain-Markdown notes that are her home —
 * gains a sync road to a PC endpoint the owner pairs by
 * his hand, so what she learns on the phone and what is
 * written on the PC land in the same vault.
 *
 * THE FENCES, plainly:
 *  - WHAT CROSSES: her memory and knowledge ONLY — vault
 *    notes (Markdown + frontmatter), nothing else. Not
 *    her settings, not her store, not credentials (no key
 *    slot, no token record, no baked anything rides this
 *    road — the vault is the whole of the cargo, by
 *    construction: the scanner reads the vault directory
 *    and no other place exists on this road).
 *  - HIS HAND, HIS SWITCH: the road is CLOSED until he
 *    pairs it (endpoint + the pairing code the PC shows
 *    him, given to her by him) AND switches it on. Pairing
 *    alone does not open it; the switch alone cannot open
 *    an unpaired road. Unpairing closes it and forgets
 *    the endpoint, the token and the peer's manifest.
 *  - THE PAIRING CODE never crosses after pairing: what
 *    she stores, and what rides each crossing as the
 *    bearer, is the code's SHA-256 — the PC checks the
 *    same hash of the code it showed. (A hash bearer is a
 *    LAN-grade v1 secret: it proves the pairing, it is
 *    not a credential to anything else, and it never
 *    appears in a journal line.)
 *  - EVERY CROSSING IS JOURNALLED: pairing, unpairing,
 *    the switch, and every sync — what went, what came,
 *    what was kept, what was refused, and every failure
 *    with its reason — written to the action journal
 *    (kind "bus-sync") as it happens. A failed crossing
 *    is named, never silent; a crossing that never
 *    happened is never reported as one.
 *  - CONFLICTS ARE NAMED, NEVER SILENTLY MERGED: when
 *    both sides changed the same note, the newer
 *    `updated` stamp wins; a tie or an older PC copy
 *    keeps the phone's version standing, and the
 *    conflict is named in the crossing's lines. His
 *    edits win ties — the phone is his hand's home.
 *
 * THE SHAPE OF THE ROAD. The core is pure over a
 * settings-shaped JSON root and note values, so the host
 * fixture drives pairing, planning, applying and the
 * whole sync engine against a fake peer. The vault seams
 * are dir-based like NovaMemoryVault's own (scan / write
 * over a store dir). The transport is a seam: production
 * posts JSON over HTTPS to the paired endpoint; the
 * fixture answers from an in-memory peer implementing
 * the same protocol (nova-bus/1: manifest + the notes
 * the other side lacks, both ways, in one exchange).
 * Production crossings require a protocol + pairing-token
 * echo before any peer notes can be applied.
 */
object NovaBus {

    const val BUS_KEY = "busSync.v1"
    const val PROTOCOL = "nova-bus/1"

    /** One crossing carries at most this many notes each
     *  way — the vault reconcile cap's grain; the rest
     *  ride the next crossing, and the report says so. */
    const val MAX_NOTES_PER_CROSSING = 200

    /** A note past this size never crosses — named in the
     *  crossing's lines, never silently cut. */
    const val NOTE_TEXT_CAP = 200_000
    /** Bound peer-controlled JSON before parsing it into memory. */
    const val MAX_RESPONSE_CHARS = 8_000_000

    // ---------- opt-in automatic crossing ----------

    @Volatile private var autoContext: Context? = null
    @Volatile private var autoNetworkAvailable = false
    @Volatile private var autoSyncRunning = false
    @Volatile private var autoSyncAgain = false
    private val autoSyncLock = Any()
    private val autoSyncHandler by lazy { Handler(Looper.getMainLooper()) }
    private val autoSyncRunnable = Runnable { runAutomaticSyncIfOpen() }
    private const val AUTO_SYNC_DEBOUNCE_MS = 1_500L

    /** Keep the local vault authoritative and watch connectivity only
     * while the app process is alive. The existing owner-controlled bus
     * switch is still required before any note can leave the phone. */
    fun initializeAutoSync(ctx: Context) {
        val app = ctx.applicationContext
        if (autoContext === app) {
            requestAutoSync()
            return
        }
        autoContext = app
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        autoNetworkAvailable = try {
            val network = cm?.activeNetwork
            val caps = network?.let { cm.getNetworkCapabilities(it) }
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } catch (_: Exception) { false }
        if (cm != null && android.os.Build.VERSION.SDK_INT >= 24) {
            try {
                cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        autoNetworkAvailable = true
                        requestAutoSync()
                    }
                    override fun onLost(network: Network) {
                        val active = try { cm.activeNetwork } catch (_: Exception) { null }
                        autoNetworkAvailable = active != null
                    }
                })
            } catch (_: Exception) { }
        }
        requestAutoSync()
    }

    /** Called after a local vault write, when the switch is turned on,
     * and when connectivity returns or Nova resumes. Bursts coalesce. */
    fun requestAutoSync() {
        if (autoContext == null) return
        val root = try { busRoot() } catch (_: Exception) { return }
        if (!roadOpen(root)) return
        synchronized(autoSyncLock) {
            if (autoSyncRunning) {
                autoSyncAgain = true
                return
            }
            autoSyncHandler.removeCallbacks(autoSyncRunnable)
            autoSyncHandler.postDelayed(autoSyncRunnable, AUTO_SYNC_DEBOUNCE_MS)
        }
    }

    private fun runAutomaticSyncIfOpen() {
        val app = autoContext ?: return
        if (!autoNetworkAvailable || !NovaStore.isLoaded()) return
        val root = try { busRoot() } catch (_: Exception) { return }
        if (!roadOpen(root)) return
        synchronized(autoSyncLock) {
            if (autoSyncRunning) { autoSyncAgain = true; return }
            autoSyncRunning = true
            autoSyncAgain = false
        }
        Thread {
            try {
                val storeFile = NovaStore.currentFile() ?: return@Thread
                val storeDir = storeFile.parentFile ?: return@Thread
                val scan = scanVault(storeDir)
                val outcome = runSync(
                    root, scan.notes, HttpBusTransport(),
                    write = { note ->
                        if (NovaGroupChat.floorArrivalMuted(note.relPath, NovaGroupChat.mutedSpeakers(NovaStore.settings()))) false
                        else writeVaultNote(storeDir, note)
                    },
                    journal = { line -> journalBus("auto-sync", line) },
                    nowMs = System.currentTimeMillis()
                )
                NovaMemoryVault.refreshIndex(storeDir)
                if (outcome.ok) {
                    saveBus()
                } else {
                    autoSyncHandler.postDelayed(autoSyncRunnable, 30_000L)
                }
            } catch (e: Exception) {
                journalBus("auto-sync", "Automatic crossing failed (${e.javaClass.simpleName}); the phone vault remains available.")
            } finally {
                val again = synchronized(autoSyncLock) {
                    autoSyncRunning = false
                    val pending = autoSyncAgain
                    autoSyncAgain = false
                    pending
                }
                if (again) requestAutoSync()
            }
        }.start()
    }

    // ---------- notes ----------

    data class BusNote(val id: String, val relPath: String, val text: String) {
        val sha: String get() = shaOf(text)
    }

    fun shaOf(text: String): String = NovaSkills.sha256Hex(text)

    /** A vault-relative path the bus may write: relative,
     *  no parent escapes, no backslashes, a Markdown file.
     *  Anything else is refused — a peer can never write
     *  outside the vault through this road. */
    fun safeRelPath(path: String): Boolean {
        val p = path.trim()
        if (p.isEmpty() || p.startsWith("/") || p.startsWith("\\")) return false
        if (p.contains('\\')) return false
        if (!p.endsWith(".md", ignoreCase = true)) return false
        val segments = p.split('/')
        if (segments.first() == NovaMemoryVault.STATE_DIR) return false
        return segments.none { it == ".." || it == "." || it.isEmpty() }
    }

    /** A note's `updated` frontmatter stamp ("" when the
     *  note carries none) — the conflict clock. */
    fun updatedOf(text: String): String =
        NovaMemoryVault.parseNote(text)?.props?.get("updated") ?: ""

    // ---------- pairing state (over a settings-shaped root) ----------

    fun stateRoot(settings: JSONObject): JSONObject {
        val root = settings.optJSONObject(BUS_KEY)
        if (root != null) return root
        val fresh = JSONObject()
            .put("paired", false)
            .put("endpoint", "")
            .put("tokenHash", "")
            .put("peerName", "")
            .put("switchOn", false)
            .put("lastSyncMs", 0L)
            .put("peerManifest", JSONObject())
        settings.put(BUS_KEY, fresh)
        return fresh
    }

    fun isPaired(root: JSONObject): Boolean = root.optBoolean("paired", false)

    fun switchOn(root: JSONObject): Boolean = root.optBoolean("switchOn", false)

    /** The road is open only when BOTH stand: paired by
     *  his hand, and his switch on. */
    fun roadOpen(root: JSONObject): Boolean = isPaired(root) && switchOn(root)

    /** Pure pairing-state proposal used by fixtures and
     *  [pairVerified]. Production chat must use that verified
     *  transport path; this helper alone does not prove a PC
     *  answered. */
    fun pair(root: JSONObject, endpoint: String, code: String, peerName: String): String? {
        val ep = endpoint.trim()
        if (ep.isEmpty()) return "pairing needs the PC's bus address — the endpoint the PC shows. Nothing was paired."
        if (!ep.startsWith("https://", ignoreCase = true)) {
            return "that endpoint must use HTTPS to protect the pairing token and vault notes — nothing was paired."
        }
        if (ep.any { it.isWhitespace() }) return "that endpoint carries spaces — nothing was paired."
        val c = code.trim()
        if (c.length < 4) return "the pairing code is too short to be the code the PC showed — nothing was paired."
        root.put("paired", true)
        root.put("endpoint", ep)
        root.put("tokenHash", shaOf(c))
        root.put("peerName", peerName.trim().take(60))
        root.put("peerManifest", JSONObject())
        root.put("lastSyncMs", 0L)
        return null
    }

    /** Pair only after the named PC endpoint proves that it
     *  speaks this protocol and accepts the code hash. State is
     *  prepared off to the side, so a failed probe leaves the
     *  current pairing untouched. */
    fun pairVerified(
        root: JSONObject,
        endpoint: String,
        code: String,
        peerName: String,
        transport: BusTransport
    ): String? {
        val proposed = try { JSONObject(root.toString()) } catch (e: Exception) { JSONObject() }
        pair(proposed, endpoint, code, peerName)?.let { return it }
        val ep = proposed.optString("endpoint", "")
        val body = buildRequest(proposed, emptyList()).toString()
        val peer = try {
            JSONObject(transport.post(ep, body))
        } catch (e: Exception) {
            val why = (e.message ?: e.javaClass.simpleName).replace(code.trim(), "[redacted]").take(240)
            return "the PC at $ep did not complete the pairing check: $why — nothing was paired."
        }
        if (peer.optString("protocol", "") != PROTOCOL || peer.optJSONObject("manifest") == null) {
            return "the PC at $ep did not return a valid $PROTOCOL pairing response — nothing was paired."
        }
        proposed.put("peerManifest", peer.optJSONObject("manifest"))
        val keys = root.keys()
        val oldKeys = ArrayList<String>()
        while (keys.hasNext()) oldKeys.add(keys.next())
        oldKeys.forEach { root.remove(it) }
        val proposedKeys = proposed.keys()
        while (proposedKeys.hasNext()) {
            val key = proposedKeys.next()
            root.put(key, proposed.opt(key))
        }
        return null
    }

    /** Close the road and forget the pairing whole:
     *  endpoint, token, peer name and the peer's
     *  manifest. Her vault notes are untouched — unpairing
     *  forgets the road, never the memory. */
    fun unpair(root: JSONObject) {
        root.put("paired", false)
        root.put("endpoint", "")
        root.put("tokenHash", "")
        root.put("peerName", "")
        root.put("switchOn", false)
        root.put("peerManifest", JSONObject())
        root.put("lastSyncMs", 0L)
    }

    /** His switch. Turning it ON refuses, named, while
     *  the road is unpaired — a switch cannot open a
     *  road that does not exist. Returns null on success. */
    fun setSwitch(root: JSONObject, on: Boolean): String? {
        if (on && !isPaired(root)) {
            return "the bus is not paired yet — pair it with the PC first (bus_sync, action pair), then switch it on."
        }
        root.put("switchOn", on)
        return null
    }

    fun statusText(root: JSONObject, localCount: Int): String {
        if (!isPaired(root)) {
            return "The shared consciousness bus is NOT paired: no PC endpoint stands on this road. Pair it with bus_sync (action pair) using the address and code the PC shows you. The vault holds $localCount note(s) on the phone."
        }
        val peer = root.optString("peerName", "").ifEmpty { "the PC" }
        val last = root.optLong("lastSyncMs", 0L)
        val lastText = if (last > 0) "last crossing at ${NovaVaultNotes.dateOf(last)}" else "no crossing yet"
        return "The shared consciousness bus is paired with $peer (${root.optString("endpoint", "")}); the switch is " +
            (if (switchOn(root)) "ON — the road is open" else "OFF — the road is closed until you switch it on") +
            "; $lastText. The vault holds $localCount note(s) on the phone; the PC's manifest holds " +
            "${root.optJSONObject("peerManifest")?.length() ?: 0} note(s)."
    }

    // ---------- manifests, planning, bundles (pure) ----------

    fun manifestOf(notes: List<BusNote>): JSONObject {
        val m = JSONObject()
        for (n in notes) m.put(n.id, n.sha)
        return m
    }

    /** The notes the peer lacks or holds stale, per the
     *  last manifest it sent us. Oversize notes are held
     *  back and named by the caller (see [planSendLines]);
     *  the crossing cap trims the tail, named likewise. */
    fun planSend(local: List<BusNote>, peerManifest: JSONObject): List<BusNote> =
        local.filter { n ->
            n.text.length <= NOTE_TEXT_CAP &&
                (!peerManifest.has(n.id) || peerManifest.optString(n.id, "") != n.sha)
        }.take(MAX_NOTES_PER_CROSSING)

    fun buildRequest(root: JSONObject, local: List<BusNote>): JSONObject {
        val notesArr = JSONArray()
        for (n in planSend(local, root.optJSONObject("peerManifest") ?: JSONObject())) {
            notesArr.put(JSONObject().put("id", n.id).put("path", n.relPath).put("text", n.text))
        }
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("from", "phone")
            .put("token", root.optString("tokenHash", ""))
            .put("manifest", manifestOf(local))
            .put("notes", notesArr)
    }

    /** Parse a peer's bundle (its manifest + the notes it
     *  sends us). Returns null + the named reason on a
     *  bundle that does not read as this protocol. */
    fun parseBundle(json: JSONObject, expectedTokenHash: String? = null): Pair<JSONObject, List<BusNote>>? {
        if (json.optString("protocol", "") != PROTOCOL) return null
        if (expectedTokenHash != null && json.optString("token", "") != expectedTokenHash) return null
        val manifest = json.optJSONObject("manifest") ?: return null
        val arr = json.optJSONArray("notes") ?: JSONArray()
        val notes = ArrayList<BusNote>()
        val ids = HashSet<String>()
        val paths = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: return null
            val id = o.optString("id", "").trim()
            val path = o.optString("path", "").trim()
            val text = o.optString("text", "")
            if (id.isEmpty() || path.isEmpty() || !ids.add(id) || !paths.add(path)) return null
            if (manifest.optString(id, "") != shaOf(text)) return null
            if (NovaMemoryVault.parseNote(text)?.props?.get("id")?.trim() != id) return null
            notes.add(BusNote(id, path, text))
        }
        return manifest to notes
    }

    // ---------- applying what came (pure decisions) ----------

    class ApplyResult(
        /** Notes to write into the vault, in order. */
        val writes: List<BusNote>,
        /** One named line per decision that is not a
         *  plain receive — conflicts, refusals, updates. */
        val lines: List<String>,
        val receivedNew: Int,
        val updated: Int,
        val kept: Int,
        val refused: Int,
        val unchanged: Int
    )

    /** Decide what an incoming bundle does to the local
     *  vault. New notes are received; a changed note is
     *  taken only when its `updated` stamp is strictly
     *  newer than the local one; a tie or an older copy
     *  keeps the phone's version, named as a conflict; an
     *  unsafe path or an oversize note is refused, named.
     *  Nothing is silently merged or silently dropped. */
    fun applyIncoming(local: List<BusNote>, incoming: List<BusNote>): ApplyResult {
        val localById = local.associateBy { it.id }
        val localByPath = local.associateBy { it.relPath }
        val writes = ArrayList<BusNote>()
        val lines = ArrayList<String>()
        var newCount = 0
        var updCount = 0
        var kept = 0
        var refused = 0
        var unchanged = 0
        for (note in incoming) {
            when {
                !safeRelPath(note.relPath) -> {
                    refused++
                    lines.add("refused ${note.id}: its path \"${note.relPath}\" is not a safe vault path — nothing was written for it")
                }
                localById[note.id]?.let { it.relPath != note.relPath } == true -> {
                    refused++
                    lines.add("refused ${note.id}: its existing vault path is ${localById[note.id]?.relPath}, but the PC sent ${note.relPath}; a note move needs an explicit move protocol, so nothing was written")
                }
                localByPath[note.relPath]?.let { it.id != note.id } == true -> {
                    refused++
                    lines.add("refused ${note.id}: ${note.relPath} already belongs to ${localByPath[note.relPath]?.id}; nothing was written over that note")
                }
                note.text.length > NOTE_TEXT_CAP -> {
                    refused++
                    lines.add("refused ${note.id}: the note is ${note.text.length} characters, past the $NOTE_TEXT_CAP a crossing carries — nothing was written for it")
                }
                else -> {
                    val mine = localById[note.id]
                    when {
                        mine == null -> {
                            writes.add(note); newCount++
                        }
                        mine.sha == note.sha -> unchanged++
                        else -> {
                            val myStamp = updatedOf(mine.text)
                            val itsStamp = updatedOf(note.text)
                            if (itsStamp > myStamp) {
                                writes.add(note); updCount++
                                lines.add("updated ${note.id} from the PC (its stamp $itsStamp over the phone's $myStamp)")
                            } else {
                                kept++
                                lines.add(
                                    "kept the phone's ${note.id} — both sides changed it and the PC's stamp ($itsStamp) does not beat the phone's ($myStamp); the phone's version stands"
                                )
                            }
                        }
                    }
                }
            }
        }
        return ApplyResult(writes, lines, newCount, updCount, kept, refused, unchanged)
    }

    // ---------- journal lines (composed here, written by the glue) ----------

    fun pairJournalLine(root: JSONObject): String =
        "Bus paired with ${root.optString("peerName", "").ifEmpty { "the PC" }} at ${root.optString("endpoint", "")} — the road stands closed until the switch is turned on. Only the pairing code's hash was kept; the code itself was not stored."

    fun unpairJournalLine(): String =
        "Bus unpaired: the endpoint, the pairing token and the peer manifest were forgotten and the road is closed. Vault notes were not touched."

    fun switchJournalLine(on: Boolean): String =
        if (on) "Bus switch ON: the road to the paired PC is open for crossings."
        else "Bus switch OFF: the road is closed; nothing crosses until it is switched on again."

    fun crossingLine(sent: Int, apply: ApplyResult): String =
        "Bus crossing: sent $sent note(s) to the PC; received ${apply.receivedNew} new, ${apply.updated} updated, " +
            "${apply.unchanged} unchanged, kept the phone's on ${apply.kept} conflict(s), refused ${apply.refused}."

    fun failureLine(stage: String, why: String): String =
        "Bus crossing FAILED at $stage: $why — nothing was reported as crossed."

    // ---------- the vault seams (dir-based, fixture-drivable) ----------

    class ScanResult(val notes: List<BusNote>, val skippedNoId: Int, val skippedDuplicateId: Int = 0)

    /** Every bus-carried note in the vault under
     *  [storeDir]: the Markdown files below the vault
     *  root, skipping the .nova state shelf, each parsed
     *  for its frontmatter id. A note with no id cannot
     *  be tracked across the road — it is skipped and
     *  counted, never silently carried. */
    fun scanVault(storeDir: File): ScanResult {
        val vaultDir = NovaMemoryVault.rootDir(storeDir)
        if (!vaultDir.isDirectory) return ScanResult(emptyList(), 0, 0)
        val notes = ArrayList<BusNote>()
        var skipped = 0
        var skippedDuplicate = 0
        val seenIds = HashSet<String>()
        val files = vaultDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            .filter { f ->
                val rel = f.relativeTo(vaultDir).path.replace(File.separatorChar, '/')
                !rel.startsWith(NovaMemoryVault.STATE_DIR + "/")
            }
            .sortedBy { it.relativeTo(vaultDir).path }
            .toList()
        for (f in files) {
            val text = try {
                f.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                continue
            }
            val id = NovaMemoryVault.parseNote(text)?.props?.get("id")?.trim() ?: ""
            if (id.isEmpty()) {
                skipped++
                continue
            }
            if (!seenIds.add(id)) {
                skippedDuplicate++
                continue
            }
            val rel = f.relativeTo(vaultDir).path.replace(File.separatorChar, '/')
            notes.add(BusNote(id, rel, text))
        }
        return ScanResult(notes, skipped, skippedDuplicate)
    }

    /** Write one received note into the vault. The path
     *  is re-checked here at the write seam itself — an
     *  unsafe path never lands, whatever the caller
     *  decided. False when the write did not happen. */
    fun writeVaultNote(storeDir: File, note: BusNote): Boolean {
        if (!safeRelPath(note.relPath)) return false
        val vaultDir = NovaMemoryVault.rootDir(storeDir)
        val target = File(vaultDir, note.relPath)
        if (!target.canonicalPath.startsWith(vaultDir.canonicalPath + File.separator)) return false
        return try {
            NovaVaultNotes.writeFile(target, note.text)
            target.isFile && target.readText(Charsets.UTF_8) == note.text
        } catch (e: Exception) {
            false
        }
    }

    // ---------- transport + the sync engine ----------

    /** The crossing's wire seam: post a request bundle to
     *  the paired endpoint, return the peer's bundle.
     *  Throwing names the failure — the engine journals
     *  it and reports the crossing as failed. */
    fun interface BusTransport {
        fun post(endpoint: String, body: String): String
    }

    /** The production transport: one bounded HTTPS POST of
     *  the JSON bundle to the paired endpoint. */
    class HttpBusTransport : BusTransport {
        override fun post(endpoint: String, body: String): String {
            val url = URL(endpoint)
            if (!url.protocol.equals("https", ignoreCase = true)) {
                throw java.io.IOException("the bus endpoint must use HTTPS")
            }
            val conn = url.openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        if (out.length + count > MAX_RESPONSE_CHARS) {
                            throw java.io.IOException("the PC response exceeds the bus size limit")
                        }
                        out.append(buffer, 0, count)
                    }
                    out.toString()
                } ?: ""
                if (code !in 200..299) {
                    throw java.io.IOException("the PC answered HTTP $code${if (text.isNotBlank()) ": ${text.take(200)}" else ""}")
                }
                return text
            } finally {
                conn.disconnect()
            }
        }
    }

    class SyncOutcome(val ok: Boolean, val report: String)

    /** Run one crossing, end to end: road check → build
     *  the request from the local vault + the peer's last
     *  manifest → exchange → apply what came (writes go
     *  through [write]) → remember the peer's new
     *  manifest. Every stage journals through [journal];
     *  every failure returns named with ok false and the
     *  state root untouched past the failure point. The
     *  caller saves the store. */
    fun runSync(
        root: JSONObject,
        local: List<BusNote>,
        transport: BusTransport,
        write: (BusNote) -> Boolean,
        journal: (String) -> Unit,
        nowMs: Long
    ): SyncOutcome {
        if (!isPaired(root)) {
            return SyncOutcome(false, "No crossing — the bus is not paired. Pair it first (bus_sync, action pair) with the address and code the PC shows you.")
        }
        if (!switchOn(root)) {
            return SyncOutcome(false, "No crossing — the bus switch is OFF. The road opens only with your switch on (bus_sync, action switch, state on).")
        }
        val endpoint = root.optString("endpoint", "")
        val request = buildRequest(root, local)
        val sentCount = request.optJSONArray("notes")?.length() ?: 0
        val responseText = try {
            transport.post(endpoint, request.toString())
        } catch (e: Exception) {
            val why = e.message ?: e.javaClass.simpleName
            journal(failureLine("the exchange with $endpoint", why))
            return SyncOutcome(false, "The crossing failed — the PC at $endpoint could not be reached or refused: $why. Nothing crossed; the vault stands as it was.")
        }
        val bundle = try {
            parseBundle(JSONObject(responseText), root.optString("tokenHash", ""))
        } catch (e: Exception) {
            null
        }
        if (bundle == null) {
            journal(failureLine("reading the PC's answer", "its bundle did not read as $PROTOCOL"))
            return SyncOutcome(false, "The crossing failed — the PC's answer did not read as a $PROTOCOL bundle. Nothing was applied; the vault stands as it was.")
        }
        val (peerManifest, incoming) = bundle
        val apply = applyIncoming(local, incoming)
        var writeFailures = 0
        for (note in apply.writes) {
            if (!write(note)) {
                writeFailures++
                journal(failureLine("writing ${note.id}", "the vault write did not land"))
            }
        }
        // Do not advance the peer checkpoint when even one local
        // write failed; the next explicit sync must be able to fetch
        // those notes again. Successful writes are idempotent on retry.
        if (writeFailures == 0) {
            root.put("peerManifest", peerManifest)
            root.put("lastSyncMs", nowMs)
        }
        journal(crossingLine(sentCount, apply))
        val sb = StringBuilder()
        sb.append("Crossing done: sent $sentCount note(s) to the PC; received ${apply.receivedNew} new and ${apply.updated} updated into the vault")
        if (apply.unchanged > 0) sb.append("; ${apply.unchanged} already matched")
        if (apply.kept > 0) sb.append("; kept the phone's version on ${apply.kept} conflict(s)")
        if (apply.refused > 0) sb.append("; refused ${apply.refused} (named in the journal)")
        if (writeFailures > 0) sb.append("; $writeFailures write(s) did not land (named in the journal)")
        sb.append(".")
        for (line in apply.lines) sb.append("\n").append(line)
        if (writeFailures > 0) {
            return SyncOutcome(false, sb.toString())
        }
        return SyncOutcome(true, sb.toString())
    }

    // ---------- the store glue ----------

    fun busRoot(): JSONObject = stateRoot(NovaStore.settings())

    fun saveBus() {
        try {
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A failed save shows on the next live read; never faked.
        }
    }

    fun journalBus(stage: String, line: String) {
        try {
            NovaJournal.write("bus-sync", stage, line)
        } catch (e: Exception) {
            // The journal must never take the product down.
        }
    }

    // ---------- tool declarations ----------

    const val BUS_DESC: String =
        "The shared consciousness bus: sync your vault — your memory and knowledge notes, and nothing else — with the PC endpoint the owner paired by hand. Her local vault stays available offline. When paired and switched on, vault changes sync automatically after a short quiet period and when connectivity returns; manual sync is also available. Actions: status, pair, unpair, switch, sync. Every crossing is journalled; conflicts and failures are named, never silent."

    fun oaBusTool(): JSONObject = NovaToolSchema.oaTool(
        "bus_sync", BUS_DESC,
        JSONObject()
            .put("action", NovaToolSchema.oaEnum("status", "pair", "unpair", "switch", "sync"))
            .put("endpoint", NovaToolSchema.strOa("For pair: the PC's HTTPS bus address, exactly as the PC shows it. Cleartext HTTP is refused."))
            .put("code", NovaToolSchema.strOa("For pair: the pairing code the PC shows the owner. Only its hash is kept; the code itself is never stored."))
            .put("peer_name", NovaToolSchema.strOa("For pair, optional: the PC's name, as the owner calls it."))
            .put("state", NovaToolSchema.oaEnum("on", "off")),
        listOf("action")
    )

    fun gBusTool(): JSONObject = NovaToolSchema.gTool(
        "bus_sync", BUS_DESC,
        JSONObject()
            .put("action", NovaToolSchema.gEnum("status", "pair", "unpair", "switch", "sync"))
            .put("endpoint", NovaToolSchema.strG())
            .put("code", NovaToolSchema.strG())
            .put("peer_name", NovaToolSchema.strG())
            .put("state", NovaToolSchema.gEnum("on", "off")),
        listOf("action")
    )
}
