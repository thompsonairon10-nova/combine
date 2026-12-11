package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * NovaStore — the native store.
 *
 * It reads and writes THE SAME FILE the shipped app uses:
 * files/nova_store/nova_state_v1.json (the NovaBridge saveData
 * channel; NovaReminderReceiver also writes this file directly and
 * that contract is preserved untouched). Same package + same
 * lineage signer means an update install keeps files/ intact —
 * the store carries over by construction, no copy step.
 *
 * Shape: the shipped `nova_state_v1` JSON (§1.2 of the lane spec).
 * Load fills the freshStore top-level defaults and the
 * SETTINGS_DEFAULTS, then overlays the saved values. Deliberate
 * superset vs the shipped loadStore enumeration: fields the page's
 * enumeration would drop on reopen (notably store.fallback — the
 * local-brain pick/queue, whose cold-restore the shipped code
 * never enumerates) are KEPT here. Named in the build report.
 *
 * Writes are atomic: tmp file, fsync, rename — the shipped
 * discipline (NovaBridge L1011–1033).
 */
object NovaStore {
    const val STORE_DIR = "nova_store"
    const val STORE_FILE = "nova_state_v1.json"

    private var root: JSONObject = JSONObject()
    private var file: File? = null
    @Volatile private var loaded = false

    /**
     * ACCOUNT PARTITION (F-M seal, 2026-11-16, W-LOGIN): the
     * account whose store is currently loaded, or "" for the
     * legacy (pre-account) store. Each account's store is its
     * OWN file — see [accountFile] — and every consumer in the
     * tree reads through root()/settings(), so loading a
     * different account's file is the whole seal: no consumer
     * can name another account's file, and the in-memory root
     * only ever holds the signed-in account's bytes.
     */
    @Volatile var accountScope: String = ""
        private set

    /**
     * Post-save seam (vc94, Defect 3): invoked at the end of
     * every successful [saveNow] with the file written and the
     * exact body that landed, so the recovery-manifest keeper
     * can record this write as verified-good AT WRITE TIME
     * instead of at the next periodic check — until this seam
     * existed, every normal save left the recorded manifest
     * stale, and her own writes read back as out-of-band
     * damage. Installed by the recovery engine when it starts
     * (and at its update guard, which runs earlier); null
     * before that, when no manifest exists to update either.
     * A hook failure never fails a save: the save has already
     * landed when the hook runs, and the hook is best-effort.
     */
    @Volatile var onAfterSave: ((File, String) -> Unit)? = null

    /** The per-account store file: nova_store/accounts/<id>/nova_state_v1.json. */
    fun accountFile(filesDir: File, accountId: String): File {
        val safe = accountId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return File(File(File(filesDir, STORE_DIR), "accounts"), "$safe/$STORE_FILE")
    }

    /** The currently loaded store file (legacy path when no
     *  account scope is active). */
    fun currentFile(): File? = file

    @Synchronized
    fun init(ctx: android.content.Context) {
        init(ctx.filesDir)
    }

    fun init(filesDir: File) {
        if (loaded) return
        val dir = File(filesDir, STORE_DIR)
        if (!dir.exists()) dir.mkdirs()
        file = File(dir, STORE_FILE)
        NovaLog.init(File(dir, "archive"))
        accountScope = ""
        root = readFile(file!!) ?: JSONObject()
        lastKnownMtime = file!!.lastModified()
        ensureTopLevelDefaults()
        ensureSettingsDefaults()
        loaded = true
        val logsTrimmed = trimLogRings()
        // Enforce the current retention limits on snapshots
        // left by older builds as soon as this account loads.
        try { pruneSnapshots(File(dir, "snapshots")) } catch (ignored: Exception) { }
        try { NovaAudit.pruneSegments(dir) } catch (ignored: Exception) { }
        if (logsTrimmed) saveSoon()
        // Memory build 52: the one-time dead-weight prune
        // (duplicate step records, duplicate attachment text)
        // runs at load, flag-guarded, never throwing.
        try { NovaMemoryPrune.runOnce(root) } catch (ignored: Exception) { }
        // Message-delete fix lane (2026-11-26): every stored
        // message leaves the load with an id the delete road
        // can name (NovaMessageIds) — stamped once, saved
        // once, never throwing.
        try { if (NovaMessageIds.repair(root) > 0) saveNow() } catch (ignored: Exception) { }
    }

    /**
     * Load ONE account's partitioned store (the signed-in
     * account only). A missing file starts from defaults — a
     * fresh account genuinely has nothing, including none of
     * any other account's data.
     */
    @Synchronized
    fun initForAccount(filesDir: File, accountId: String) {
        if (loaded && accountScope == accountId) return
        val f = accountFile(filesDir, accountId)
        f.parentFile?.mkdirs()
        file = f
        f.parentFile?.let { NovaLog.init(File(it, "archive")) }
        accountScope = accountId
        root = readFile(f) ?: JSONObject()
        lastKnownMtime = f.lastModified()
        lastSnapshotBody = ""
        lastSnapshotAt = 0
        ensureTopLevelDefaults()
        ensureSettingsDefaults()
        loaded = true
        val logsTrimmed = trimLogRings()
        try { pruneSnapshots(File(f.parentFile, "snapshots")) } catch (ignored: Exception) { }
        try { NovaAudit.pruneSegments(f.parentFile) } catch (ignored: Exception) { }
        if (logsTrimmed) saveSoon()
        // Memory build 52: the one-time prune, as in init.
        try { NovaMemoryPrune.runOnce(root) } catch (ignored: Exception) { }
        // Message-delete fix lane (2026-11-26): the identity
        // repair, as in init.
        try { if (NovaMessageIds.repair(root) > 0) saveNow() } catch (ignored: Exception) { }
    }

    /** Switch the loaded store to another account: the current
     *  account is saved first, then the target's file — and
     *  ONLY the target's file — is loaded. */
    @Synchronized
    fun switchToAccount(filesDir: File, accountId: String) {
        if (loaded && accountScope == accountId) return
        if (loaded) saveNow()
        loaded = false
        initForAccount(filesDir, accountId)
    }

    fun isLoaded(): Boolean = loaded
    fun storeFile(ctx: android.content.Context): File = File(File(ctx.filesDir, STORE_DIR), STORE_FILE)

    /**
     * Read the store file. A file that exists but does not parse
     * is QUARANTINED — copied aside verbatim under a corrupt-
     * backup name — before any fresh start, so one bad byte can
     * never silently take the whole store with it (the shipped
     * discipline; panel finding, re-roll). Returns null only
     * when there is nothing readable to start from.
     */
    private fun readFile(f: File): JSONObject? {
        if (!f.exists()) return null
        val body = try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        return try {
            JSONObject(body)
        } catch (e: Exception) {
            try {
                val backup = File(f.parentFile, "$STORE_FILE.corrupt-${System.currentTimeMillis()}.json")
                backup.writeText(body, Charsets.UTF_8)
            } catch (ignored: Exception) {
            }
            null
        }
    }

    @Synchronized
    fun root(): JSONObject = root

    /** The store root — the spec's name for the same object. */
    fun store(): JSONObject = root

    /** vc111 E1: compound edits of the shared root serialise on this lock.
     *  The file write itself was already serialised (saveNow); this covers
     *  the in-memory graph. Hold it across a read-modify-write, never
     *  across a brain call or a wait. It serialises a mutation and its
     *  serialisation only for callers that route through [mutate] — the
     *  vc111 sites are the ones this build routes through it. */
    val mutationLock = Any()
    fun <T> mutate(block: () -> T): T = synchronized(mutationLock) { block() }

    private fun ensureTopLevelDefaults() {
        val arrays = listOf(
            "transcript", "memories", "actions", "goals", "egm", "ideas",
            "projects", "sites", "reports", "sideChats", "monitorSessions",
            "people", "reminders", "workshopQueue", "logins", "journal", "mcpServers", "mdDocs",
            // vc87 union of the lanes' top-level array seeds
            // (the removed Spaces array is OUT per vc78 — see
            // the migration below):
            // vc77: the skill shelf's records (installed skills,
            // blueprints, due blueprint runs).
            "shelfSkills", "blueprints", "blueprintDue",
            // vc83 item 2: her OWN built-in calendar (a store
            // array in her knowledge — not a tab). Seeded here
            // so it inherits the account seal, the snapshot /
            // rollback net and the export like every array
            // above; a pre-vc83 store simply gains it empty.
            "novaCalendar",
            // vc84: the learning loop's skill index (NovaSkillsStore).
            "skills",
            // vc129: the Book's store arrays (NovaBook) — the
            // customer records, the unknown-sender suggestions
            // and the inbound-filing idempotency index. Seeded
            // here, on the vc83 novaCalendar precedent, so they
            // inherit the account seal, the snapshot / rollback
            // net and the export like every array above. The
            // bookProfile object is NOT seeded here: NovaBook
            // .profile() creates it lazily beside these arrays
            // (the NovaChat.chats() lazy pattern).
            "bookCustomers", "bookSuggestions", "bookFiledMail",
            // vc225 (build 34, bundle RUNTIME.md §Persistent
            // tasks and memory): the live/call legs' durable
            // arrays — jobs (persistent jobs with the
            // contract's durable states + idempotency keys),
            // events (the transactional event sequence) and
            // callRecords (one record per handled call carrying
            // BOTH its audio recording and its full transcript).
            // Seeded here on the vc83/vc129 precedent so they
            // inherit the account seal, the snapshot / rollback
            // net and the export like every array above; a
            // pre-vc225 store simply gains them empty. No Room
            // is introduced: the store IS the database of
            // record on the device, per the module map.
            "jobs", "events", "callRecords"
        )
        for (k in arrays) if (!root.has(k) || root.isNull(k)) root.put(k, JSONArray())
        // vc69 (T2, owner order 2026-11-14 — Feed removed: tab +
        // surface + machinery): the removed Feed's top-level
        // store field is DROPPED on load. A leftover key in an
        // older saved store is removed here and never read, so
        // old state migrates harmlessly (no crash, no revival).
        root.remove("feed")
        // vc74 (charter item 2, owner order 2026-11-18 — Spaces
        // removed: tab + surface + store): the removed Spaces'
        // top-level store field is DROPPED on load, same vc69
        // Feed precedent — a leftover key in an older saved
        // store is removed here and never read.
        root.remove("spaces")
        // vc88 CHANGE 6 (owner, 2026-11-18 13:53 EST: "delete
        // the task knowledge and i just keep cron job"): the
        // tasks / tracked-items layer is REMOVED — surface,
        // store and knowledge category. Its one living
        // passenger, the reminder system, is severed onto
        // its own reminders[] array (seeded above, same ids):
        // reminder-shaped rows still sitting in a legacy
        // "tracked" array (type "reminder", a cal- calendar
        // ping id, or a fireAt time) are copied into
        // reminders[] when not already there, then both
        // legacy keys are DROPPED on load — the vc69 Feed /
        // vc74 Spaces precedent. Cron is untouched: jobs
        // live under their own keys (cronJobs / cronHooks /
        // cronMissed / cronPending).
        val legacyTracked = root.optJSONArray("tracked")
        if (legacyTracked != null) {
            val rems = root.optJSONArray("reminders")
                ?: JSONArray().also { root.put("reminders", it) }
            val byId = HashMap<String, JSONObject>()
            for (i in 0 until rems.length()) {
                val row = rems.optJSONObject(i) ?: continue
                val id = row.optString("id", "")
                if (id.isNotEmpty()) byId[id] = row
            }
            for (i in 0 until legacyTracked.length()) {
                val o = legacyTracked.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val reminderShaped = o.optString("type", "") == "reminder" ||
                    id.startsWith("cal-") || o.has("fireAt")
                if (!reminderShaped || id.isEmpty()) continue
                val existing = byId[id]
                if (existing == null) {
                    rems.put(o); byId[id] = o
                } else {
                    // The reminders[] row predates the merge and
                    // lacks the receiver fields its tracked twin
                    // carried — fold them in so the one record
                    // is whole (the receiver and boot path read
                    // status / fireAt / type from it now).
                    for (k in listOf("type", "status", "fireAt", "ts", "recurrence", "alarm", "wake", "firedAt", "followedUp")) {
                        if (!existing.has(k) && o.has(k)) existing.put(k, o.get(k))
                    }
                    if (!existing.has("type")) existing.put("type", "reminder")
                }
            }
        }
        root.remove("tracked")
        root.remove("tasks")
        if (!root.has("activeChat")) root.put("activeChat", "main")
        if (!root.has("mainTitle")) root.put("mainTitle", "")
        if (!root.has("sandbox") || root.isNull("sandbox")) {
            root.put("sandbox", JSONObject().put("projects", JSONArray()).put("sites", JSONArray()).put("nextId", 1))
        }
        if (!root.has("linuxUi") || root.isNull("linuxUi")) root.put("linuxUi", JSONObject())
        if (!root.has("selfsrcUi") || root.isNull("selfsrcUi")) root.put("selfsrcUi", JSONObject())
        if (!root.has("greeted") || root.isNull("greeted")) root.put("greeted", JSONObject())
        if (!root.has("settings") || root.isNull("settings")) root.put("settings", JSONObject())
    }

    /** The shipped SETTINGS_DEFAULTS (page L1847), verbatim values.
     *  vc88 comment correction (Change 4c audit): an earlier
     *  note here claimed the "theme" key is never read — that
     *  has not been true since the Appearance setting landed:
     *  NovaSettingsLook writes settings "theme" and NovaTheme
     *  reads it on every render. The defaults below carry no
     *  theme seed because the pick is written by the
     *  Appearance page itself, not because the key is dead. */
    fun settingsDefaults(): JSONObject {
        val d = JSONObject()
        d.put("userName", ""); d.put("novaName", "Nova")
        d.put("voice", false); d.put("notifications", true); d.put("memoryOn", true)
        // vc118-A (owner order 2026-11-20 — baked keys + the
        // ERNIE Level-A start, Track A §9.1): a fresh install's
        // default pick is the ONE model system (the tab
        // build's freeze, 2026-11-22: nova1 removed entire,
        // the areas standing as sections of the one system
        // on the OpenRouter page): she arrives connected on
        // the built-in key and OPENS on Ember — the
        // first-open seed, split from Main's head (GLM 5.3
        // Flash) by the owner's order (2026-11-22 07:49
        // EST); the seed chain stands below at sixPicks.
        // (The router ruling, owner 2026-11-24 18:09 EST,
        // has since headed Main's fill with Ember too —
        // the split is closed; seed and fill agree.)
        // NovaBrains.pick()'s fallback literal changes in
        // step; the two must never disagree. (An existing
        // install's saved "provider" value is untouched —
        // this seed only fills an absent key, as every
        // default here does; a saved nova1 provider id is
        // rewritten by NovaBrains.migrateToSections, not
        // here.)
        d.put("provider", "nova-router")
        // vc137 (fallback audit #13): the provider pick's
        // provenance — "" while the value is an inherited
        // seed no one picked; NovaBrains.setPick /
        // adoptBrainCard stamp "owner" on a made pick, and
        // NovaBrains.migrateInheritedProviderStart stamps
        // "seed" when it moves an inherited value to the
        // chartered ERNIE start. Seeded empty here; stores
        // written before vc137 carry no key at all, which
        // reads the same "".
        d.put("providerProvenance", "")
        d.put("googleModel", "gemini-3.8-flash")
        d.put("orModel", "openrouter/auto")
        // The six picks (2026-11-21): no switch seed — the
        // picks have no off state. The told-record
        // (sixPickTold) and the migration flag
        // (sixPicksMigrated) are deliberately NOT seeded:
        // their absence IS their default (nothing told, the
        // migration still to run), and NovaBrains reads them
        // that way. ONE chain IS seeded, by the owner's
        // first-open order (2026-11-22 07:49 EST): the SEED
        // for sixPicks.MAIN — Ember heads it, so a fresh
        // install (or a reset) OPENS on Ember, while Main's
        // chain of record (NovaBrains' fill, and the
        // migration carry for existing stores) headed GLM
        // 5.3 Flash. The seed was the fill re-headed: Ember,
        // then GLM, then the fill's remaining order. (The
        // router ruling, owner 2026-11-24 18:09 EST, headed
        // the fill with Ember as well — seed and fill are
        // the one chain now; existing stores are re-headed
        // by NovaBrains.migrateRouterSeats.) Every other
        // section's absence remains its default (the fills;
        // Audio unset; Code — the router fix's new section —
        // unset by the same rule, its absence here IS its
        // empty start). Since the router's final shape
        // (owner, 2026-11-27) the MAIN seed is the seed of
        // the Main pick — the chain for everything but
        // video, image and audio.
        d.put("sixPicks", org.json.JSONObject().put("MAIN", org.json.JSONArray(listOf(
            "meta/muse-ember", "z-ai/glm-5.3-flash", "minimax/minimax-m3.1-flash",
            "openai/gpt-6-sol", "baidu/ernie-5.5-flash-preview:free"
        ))))
        // vc94 Order 12: the removed connectors' backing
        // fields are no longer seeded (ghKey, googleClientId,
        // googleClientSecret, googleTokens,
        // googleAndroidClientId, gmailApp, gmailaddr,
        // googleMailAddr, googlePass, the gmail* counters,
        // the plaid* fields). Values already saved under those
        // names in an existing store are left exactly as they
        // are — a removal never wipes the owner's data; the
        // fields are simply never read or seeded again.
        // vc118-A (Track A §6.1): the same removal now takes
        // the brain-provider key backing fields — googleKey,
        // orKey, ablKey, parasailKey, bailianKey,
        // customEndpointKey, openaiKey, anthropicKey,
        // novaRouterKey are no longer seeded (provider keys are
        // built into the build; there is no key for the user to
        // hold). Their MODEL fields above/below stay seeded —
        // a pick is still the user's. Values already saved
        // under the removed names stay in an existing store
        // exactly as they are, unread — never wiped.
        // vc80 (Settings & Setup): the restored pages' keys —
        // OpenAI/Anthropic provider keys + models, the vault
        // backing fields for the vc80 slots (agentmail, stripe,
        // link, shoppay), the Appearance picks (Light/Dark only),
        // the AgentMail door's verified state, and the first-run
        // setup machine's state.
        // vc101: the one system's pick field (the system id
        // itself; the section serving a call is chosen per
        // call, never stored as the pick's model). vc118-A:
        // its vault backing field (novaRouterKey) is no
        // longer seeded — see the provider-key removal note
        // above.
        d.put("routerModel", "nova-router")
        // vc102 (v15.5.15): the PC link's state record — the
        // vault backing field for the "pc-link" slot, the
        // pairing (host/port learned from the pairing code,
        // never typed), the verified flag (set only by a live
        // greeted connection; any failed check clears it), and
        // the last check's stamp + plain-words outcome. The
        // pending-ask fields ride the same build (Scope C):
        // the one stored pending owner-action ask (kind /
        // title / body / when it was stored) that the pull-up
        // card above the chat bar renders on reopen.
        // vc107: the Termux permission ask count
        // ("termuxPermAskCount", seeded here in vc102) is NO
        // LONGER SEEDED — the Termux bridge and its
        // permission door are removed entire; the one-shot
        // vc107 migration (NovaVc107Migration) clears the
        // dead key from existing stores. In its place, the
        // migration's own done-marker seed: false until the
        // first vc107 run has preserved the terminal
        // panel's record into the archive and cleaned the
        // dead terminal/Termux state (see NovaFirstRun.kt).
        d.put("pcLinkSecret", "")
        d.put("linkPaired", false); d.put("linkHost", ""); d.put("linkPort", 0)
        d.put("linkVerified", false); d.put("linkLastCheckMs", 0L); d.put("linkLastResult", "")
        d.put("linuxPanelMigrationDone", false)
        // vc107: the terminal session's working directory,
        // re-rooted by that migration from the dead Termux
        // path into the inside-Linux home (files/linux/home)
        // — the inside engine's first session starts here;
        // empty until a stored cwd has been re-rooted.
        d.put("linuxTermCwd", "")
        d.put("pendingAskKind", ""); d.put("pendingAskTitle", ""); d.put("pendingAskBody", ""); d.put("pendingAskMs", 0L)
        // vc206 (owner order 2026-11-30 06:27 EST): the direct
        // route's bookkeeping seeds (directArmed / directPaired
        // / directLastState) are REMOVED with the helper whole.
        // Values already saved under those names in an existing
        // store stay exactly as they are (a removal never wipes
        // the owner's data); the fields are simply never seeded
        // or read again.
        // vc130: the removed providers' model fields
        // (openaiModel / anthropicModel, and ablModel above)
        // are no longer seeded. Values already saved under
        // those names in an existing store stay exactly as
        // they are — a removal never wipes the owner's data;
        // the fields are simply never read or seeded again.
        d.put("agentMailKey", ""); d.put("stripeKey", ""); d.put("linkKey", ""); d.put("shopPayKey", ""); d.put("payPalKey", "")
        // vc118-B (Track C0): the connector doors' fields —
        // the five vault backing fields, each door's verified
        // flag (set ONLY by its live verify) and the identity
        // its verify response named, plus the one shared
        // OAuth pending-flow record (NovaOAuth.KEY_PENDING;
        // holds no credential).
        d.put("githubKey", ""); d.put("plaidKey", ""); d.put("spotifyKey", ""); d.put("dropboxKey", ""); d.put("zoomKey", "")
        d.put("githubVerified", false); d.put("plaidVerified", false); d.put("spotifyVerified", false); d.put("dropboxVerified", false); d.put("zoomVerified", false)
        d.put("githubIdentity", ""); d.put("plaidIdentity", ""); d.put("spotifyIdentity", ""); d.put("dropboxIdentity", ""); d.put("zoomIdentity", "")
        // vc206 (Section C): the new doors' verified flags +
        // identities, same shape (slot + "Verified"/"Identity").
        d.put("youtubeVerified", false); d.put("xVerified", false); d.put("linkedinVerified", false); d.put("slackVerified", false); d.put("notionVerified", false)
        d.put("youtubeIdentity", ""); d.put("xIdentity", ""); d.put("linkedinIdentity", ""); d.put("slackIdentity", ""); d.put("notionIdentity", "")
        d.put("oauthPending", "")
        d.put("theme", "dark"); d.put("chatAccent", ""); d.put("avatarSize", 44)
        d.put("agentmailVerified", false); d.put("agentmailAddr", ""); d.put("agentmailSetupDone", false)
        d.put("firstRunDone", false); d.put("firstRunState", "")
        d.put("tz", ""); d.put("character", ""); d.put("vibe", ""); d.put("avatarColor", "")
        // vc90 CHANGE 7 (owner order, 2026-11-18 20:57 EST):
        // NO personality-mode default is seeded — the vc88
        // Change 28 "personaMode" settings key is REMOVED
        // with the whole modes layer. Her personality is
        // the one blend in NovaPersona.PERSONA_TEXT, always
        // on; there is no mode state to remember. (A stale
        // "personaMode" key in an older store is inert:
        // nothing reads it.)
        d.put("voiceURI", ""); d.put("voiceName", "")
        // vc88 CHANGE 29 (owner order 2026-11-18 15:52 EST):
        // her speaking rate — a float under NovaVoice.SPEED_KEY,
        // default 1.0 (normal pace), clamped 0.5–2.0 wherever
        // it is read or stepped (NovaVoice.clampRate /
        // speedStep); written by the chat speed door and the
        // Voice settings page; the rate a speech engine
        // applies at speak time (vc90 ships no speech engine
        // — Change 3a). Remembered here across sessions.
        d.put("voiceSpeed", 1.0)
        d.put("pinHash", ""); d.put("lockEnabled", false)
        d.put("recoverySavedOn", 0L); d.put("recoveryNudgedFor", "")
        d.put("liveAvatar", true); d.put("connectorDefault", "some"); d.put("apiDefault", "some")
        d.put("linuxAutoUpdate", false)
        val appr = JSONObject()
        appr.put("automation", "ask"); appr.put("callsTexts", "ask"); appr.put("messages", "ask")
        appr.put("installs", "ask"); appr.put("downloads", "ask"); appr.put("pcjobs", "ask")
        appr.put("purchases", "always"); appr.put("sharing", "ask")
        d.put("approvals", appr)
        return d
    }

    private fun ensureSettingsDefaults() {
        val s = root.optJSONObject("settings") ?: JSONObject().also { root.put("settings", it) }
        val d = settingsDefaults()
        val keys = d.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!s.has(k) || s.isNull(k)) s.put(k, d.get(k))
        }
        val appr = s.optJSONObject("approvals")
        if (appr == null) {
            s.put("approvals", d.getJSONObject("approvals"))
        } else {
            val da = d.getJSONObject("approvals")
            val ak = da.keys()
            while (ak.hasNext()) {
                val k = ak.next()
                if (!appr.has(k) || appr.isNull(k)) appr.put(k, da.get(k))
            }
        }
    }

    /** Existing store rings are normalized to the same newest-20
     *  retention rule used by their writers. */
    private fun trimLogRings(): Boolean {
        var changed = false
        for (key in listOf("journal", "actions", "watchdogLog", "blockerLog", "agentPermLog", "lawLog")) {
            val arr = root.optJSONArray(key) ?: continue
            while (arr.length() > 20) {
                arr.remove(0)
                changed = true
            }
        }
        return changed
    }

    @Synchronized
    fun settings(): JSONObject {
        val s = root.optJSONObject("settings")
        if (s == null) {
            val n = JSONObject()
            root.put("settings", n)
            ensureSettingsDefaults()
            return root.getJSONObject("settings")
        }
        return s
    }

    /** Approvals matrix value for a cap ('ask'|'always'|'never'), shipped keys. */
    fun approval(cap: String): String {
        val a = settings().optJSONObject("approvals") ?: return "ask"
        return a.optString(cap, "ask")
    }

    /** The full store JSON, for the recovery export (§1.8). */
    @Synchronized
    fun exportStateJson(): String = root.toString()

    @Synchronized
    fun installMigratedState(state: JSONObject) {
        root = state
        ensureTopLevelDefaults()
        ensureSettingsDefaults()
        // Message-delete fix lane (2026-11-26): a migrated /
        // imported state gets the identity repair before its
        // first save, as a loaded file does.
        try { NovaMessageIds.repair(root) } catch (ignored: Exception) { }
        saveNow()
    }

    @Synchronized
    fun saveNow() {
        saveNowInternal()
    }

    /** The verified sibling for callers that must report whether
     *  the current store actually reached disk. The ordinary
     *  [saveNow] API remains best-effort for existing callers. */
    @Synchronized
    fun saveNowVerified(): Boolean = saveNowInternal()

    private fun saveNowInternal(): Boolean {
        val f = file ?: return false
        try {
            mergeReceiverStatuses(f)
            val body = root.toString()
            val tmp = File(f.parentFile, "$STORE_FILE.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(body.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            try {
                java.nio.file.Files.move(
                    tmp.toPath(), f.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(
                    tmp.toPath(), f.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            }
            lastKnownMtime = f.lastModified()
            try { maybeSnapshot(f.parentFile, body) } catch (ignored: Exception) { }
            // vc94 (Defect 3): the write has landed — tell the
            // manifest keeper NOW, not at the next periodic
            // check, so a verified write is recorded as one.
            try {
                onAfterSave?.invoke(f, body)
            } catch (ignored: Exception) {
            }
            return true
        } catch (e: Exception) {
            // Never crash the face on a save failure; in-memory root
            // is intact and the next save retries. vc66 (cleanup
            // E5): the failure is no longer SILENT — it is recorded
            // on the root itself, readable from memory immediately
            // and persisted by the next successful save, so a
            // failing save is diagnosable instead of invisible.
            try {
                root.put("lastSaveError", e.javaClass.simpleName + ": " + (e.message ?: "") + " @" + System.currentTimeMillis())
            } catch (ignored: Exception) { }
            return false
        }
    }

    private var lastKnownMtime: Long = 0

    /**
     * Two-writer guard: the carried NovaReminderReceiver rewrites
     * reminder statuses directly in this file (its own process,
     * no shared memory). If the file changed on disk since our
     * last load/save, fold the receiver's per-id reminder status
     * writes into the in-memory root before we overwrite, so a
     * save never clobbers a status the receiver just recorded
     * (panel finding, re-roll). Our own fields win for everything
     * except those statuses. (vc88 Change 6: the merge re-keyed
     * from the removed "tracked" array to reminders[] — the
     * reminder system's own array since the severance.)
     */
    private fun mergeReceiverStatuses(f: File) {
        try {
            if (!f.exists()) return
            val mtime = f.lastModified()
            if (lastKnownMtime != 0L && mtime <= lastKnownMtime) return
            val disk = JSONObject(f.readText(Charsets.UTF_8))
            val diskTracked = disk.optJSONArray("reminders") ?: return
            val myTracked = root.optJSONArray("reminders") ?: return
            val statusById = HashMap<String, String>()
            for (i in 0 until diskTracked.length()) {
                val o = diskTracked.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isNotEmpty() && o.has("status")) statusById[id] = o.optString("status")
            }
            for (i in 0 until myTracked.length()) {
                val o = myTracked.optJSONObject(i) ?: continue
                val st = statusById[o.optString("id", "")]
                if (st != null) o.put("status", st)
            }
        } catch (e: Exception) {
            // A merge failure never blocks the save.
        }
    }

    // ---------- snapshots (the Rollback safety net) ----------
    // The shipped discipline: a snapshot on save, minute-bucketed,
    // newest 20 kept. A snapshot is taken only when the store
    // actually changed and at most one per minute.

    private var lastSnapshotBody: String = ""
    private var lastSnapshotAt: Long = 0

    private fun maybeSnapshot(dir: File, body: String) {
        val now = System.currentTimeMillis()
        if (body == lastSnapshotBody) return
        if (now - lastSnapshotAt < 60_000) return
        lastSnapshotBody = body
        lastSnapshotAt = now
        try {
            val snaps = File(dir, "snapshots")
            snaps.mkdirs()
            File(snaps, "$now.json").writeText(body, Charsets.UTF_8)
            recordSaveMetaIn(
                dir, now,
                "automatic save — taken when my store changed and was saved",
                boundBelongs()
            )
            pruneSnapshots(snaps)
        } catch (e: Exception) {
            // vc66 (cleanup E5): a snapshot failure is recorded,
            // not swallowed — same root record as saveNow.
            try {
                root.put("lastSnapshotError", e.javaClass.simpleName + ": " + (e.message ?: "") + " @" + System.currentTimeMillis())
            } catch (ignored: Exception) { }
        }
    }

    /** Rollback retention limits: keep at most 20 snapshots
     *  and at most 64 MB total. The byte cap bounds large
     *  snapshots; the count cap bounds many small ones. */
    const val SNAPSHOT_CAP_BYTES: Long = 64L * 1024 * 1024
    const val SNAPSHOT_CAP_COUNT: Int = 20

    /** Keep the newest [SNAPSHOT_CAP_COUNT] snapshots in
     *  [snaps] AND at most [SNAPSHOT_CAP_BYTES] of them in
     *  total (names are epoch-ms, so name order is time
     *  order). Oldest-first deletion while either cap is
     *  exceeded — with a hard floor of the newest ONE: a
     *  single snapshot larger than the cap is kept, because
     *  the rollback net must never prune itself to zero.
     *  Any pruning is journalled — a silent shrink of the
     *  rollback net is how a missing snapshot becomes a
     *  mystery later. Every snapshot writer funnels through
     *  this one prune (maybeSnapshot, forceSnapshot), so this
     *  one edit caps the whole family. */
    // ---------- BUILD 69: Rollback PIN (owner order
    // 2026-11-24 01:54 EST) ----------
    // A pinned save stands at the top of the Rollback list.
    // It is preferred over unpinned saves, but the hard caps
    // still apply so a pin cannot leave an extra file behind.
    // set lives in a sidecar BESIDE the snapshots folder
    // (snapshot-pins.json in the store dir) — never inside
    // it, where the family's enumerators would read it as a
    // save. His hand alone pins, unpins, moves and deletes;
    // a pin protects a save while the hard retention limits
    // allow it, never from his own delete.

    private fun pinsFile(dir: File): File = File(dir, "snapshot-pins.json")

    /** The pinned snapshot timestamps of store dir [dir].
     *  Dir-based, like the rest of this family (the host
     *  fixture drives it). Absent/broken sidecar = no pins. */
    internal fun pinnedTsIn(dir: File): Set<Long> {
        val f = pinsFile(dir)
        if (!f.isFile) return emptySet()
        return try {
            val arr = org.json.JSONArray(f.readText(Charsets.UTF_8))
            val out = mutableSetOf<Long>()
            for (i in 0 until arr.length()) {
                val v = arr.optLong(i, 0L)
                if (v > 0L) out.add(v)
            }
            out
        } catch (e: Exception) {
            emptySet()
        }
    }

    /** Pin or unpin one snapshot in store dir [dir]. */
    internal fun setPinnedIn(dir: File, ts: Long, pinned: Boolean): Boolean {
        return try {
            val set = pinnedTsIn(dir).toMutableSet()
            if (pinned) set.add(ts) else set.remove(ts)
            val arr = org.json.JSONArray()
            for (v in set.sorted()) arr.put(v)
            pinsFile(dir).writeText(arr.toString(), Charsets.UTF_8)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Pin or unpin one Rollback save (the page's door). */
    fun setSnapshotPinned(ctx: android.content.Context, ts: Long, pinned: Boolean): Boolean =
        setPinnedIn(storeDir(ctx), ts, pinned)

    // ---------- save details meta (owner order 2026-11-26) ----------
    // The full-details form (NovaSaveDetails) shows WHY a
    // save was taken and what it BELONGS TO. A rollback save
    // is a bare store body — those two facts exist only if
    // recorded at save time, so they ride a sidecar BESIDE
    // the snapshots folder (snapshot-meta.json in the store
    // dir), on the pins discipline above: never inside the
    // folder, where the family's enumerators would read it
    // as a save. Saves taken before this build have no entry
    // and their form says "not recorded" — never invented.
    // Entries die with their save (delete + prune drop them).

    private fun metaFile(dir: File): File = File(dir, "snapshot-meta.json")

    /** The whole save-meta sidecar for store dir [dir]
     *  (ts-string → {why, belongs}). Absent/broken = empty. */
    internal fun saveMetaIn(dir: File): JSONObject {
        val f = metaFile(dir)
        if (!f.isFile) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            JSONObject()
        }
    }

    /** Record why one save was taken + what it belongs to,
     *  at save time. Either field may be null (unrecorded). */
    internal fun recordSaveMetaIn(dir: File, ts: Long, why: String?, belongs: String?) {
        if (why == null && belongs == null) return
        try {
            val meta = saveMetaIn(dir)
            val e = JSONObject()
            if (why != null) e.put("why", why)
            if (belongs != null) e.put("belongs", belongs)
            meta.put(ts.toString(), e)
            metaFile(dir).writeText(meta.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
            // Meta is decoration on the save; it never blocks one.
        }
    }

    /** Drop one save's meta (its save is gone). */
    internal fun dropSaveMetaIn(dir: File, ts: Long) {
        try {
            val meta = saveMetaIn(dir)
            if (meta.has(ts.toString())) {
                meta.remove(ts.toString())
                metaFile(dir).writeText(meta.toString(), Charsets.UTF_8)
            }
        } catch (e: Exception) {
        }
    }

    /** What a save taken right now belongs to: the audit run
     *  bound for the guarded call in flight, when one is —
     *  the save rides with that call. Null when no call is
     *  bound (the form then says "not recorded"). */
    private fun boundBelongs(): String? {
        val run = try {
            NovaAudit.currentBoundRun()
        } catch (e: Exception) {
            null
        } ?: return null
        return "the ${run.toolName} call (audit run ${run.runId})"
    }

    private fun pruneSnapshots(snaps: File) {
        val dir = snaps.parentFile
        val pins = try { dir?.let { pinnedTsIn(it) } ?: emptySet() }
        catch (e: Exception) { emptySet() }
        val files = snaps.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedBy { it.name }?.toMutableList() ?: return
        var totalBytes = files.sumOf { it.length() }
        var removed = 0
        var removedPinned = 0
        while (files.size > 1 &&
            (files.size > SNAPSHOT_CAP_COUNT || totalBytes > SNAPSHOT_CAP_BYTES)
        ) {
            // Delete the oldest unpinned file first. If every
            // remaining save is pinned, the hard cap wins and
            // the oldest pinned save is removed too.
            val candidate = files.firstOrNull {
                (it.name.removeSuffix(".json").toLongOrNull() ?: 0L) !in pins
            } ?: files.first()
            val ts = candidate.name.removeSuffix(".json").toLongOrNull()
            val len = candidate.length()
            if (!candidate.delete()) {
                try {
                    NovaJournal.write("store", "snapshot-prune-failed", "Could not delete excess rollback save ${candidate.name}; cleanup stopped.")
                } catch (ignored: Exception) { }
                break
            }
            totalBytes -= len
            files.remove(candidate)
            removed++
            if (ts != null) {
                if (ts in pins) removedPinned++
                try {
                    if (dir != null) {
                        dropSaveMetaIn(dir, ts)
                        if (ts in pins) setPinnedIn(dir, ts, false)
                    }
                } catch (e: Exception) { }
            }
        }
        if (removed > 0) {
            try {
                NovaJournal.write(
                    "store", "snapshot-prune",
                    "Pruned $removed old rollback save(s)${if (removedPinned > 0) ", including $removedPinned pinned" else ""}; kept at most $SNAPSHOT_CAP_COUNT saves and ${SNAPSHOT_CAP_BYTES / (1024 * 1024)} MB."
                )
            } catch (ignored: Exception) { }
        }
    }

    /** Force-write [body] as a snapshot under the store dir
     *  [dir], bypassing the minute/dedup gates of the automatic
     *  path. The filename is collision-safe: if this millisecond
     *  is already taken, the timestamp advances until free.
     *  Prunes to the newest 20 and updates the snapshot
     *  bookkeeping to the written body. Returns the timestamp
     *  used, or -1 if the write failed. */
    private fun forceSnapshot(dir: File, body: String, why: String? = null): Long {
        return try {
            val snaps = File(dir, "snapshots")
            snaps.mkdirs()
            var ts = System.currentTimeMillis()
            while (File(snaps, "$ts.json").exists()) ts++
            File(snaps, "$ts.json").writeText(body, Charsets.UTF_8)
            if (why != null) recordSaveMetaIn(dir, ts, why, boundBelongs())
            pruneSnapshots(snaps)
            lastSnapshotBody = body
            lastSnapshotAt = ts
            ts
        } catch (e: Exception) {
            -1L
        }
    }

    /** Force a snapshot of the CURRENT in-memory body right now:
     *  the minute gate is bypassed and the prune applied, so an
     *  explicit snapshot lands even seconds after the last one.
     *  A body identical to the last snapshot's is not written
     *  twice (that dedup is what keeps an explicit snapshot
     *  right after a saveNow — which already auto-snapshotted
     *  the same body — at exactly one file). The on-demand door
     *  the automatic path never offered — used by the host
     *  fixture to drive the real snapshot machinery, and
     *  available to any future explicit "save now" surface.
     *  (The pre-rollback write in [restoreSnapshotFrom] uses
     *  [forceSnapshot] directly and bypasses dedup as well.) */
    @Synchronized
    internal fun snapshotNow() {
        val dir = file?.parentFile ?: return
        val body = root.toString()
        if (body == lastSnapshotBody) return
        forceSnapshot(dir, body, "taken at an explicit save point")
    }

    /** vc88 (owner order 2026-11-18 14:01 EST — the memory
     *  snapshot backup case): the explicit backup door's write.
     *  Always writes a fresh timestamped snapshot of the whole
     *  store (no dedup — a backup he asked for by name is never
     *  silently skipped), into the same snapshots folder the
     *  Rollback page reads. Returns true when it landed. */
    @Synchronized
    fun snapshotBackupNow(
        why: String = "explicit backup — taken through the backup door"
    ): Boolean {
        val dir = file?.parentFile ?: return false
        return forceSnapshot(dir, root.toString(), why) >= 0
    }

    /** The directory holding the CURRENTLY LOADED store file
     *  (snapshots live in its "snapshots" subdir). */
    private fun storeDir(ctx: android.content.Context): File =
        file?.parentFile ?: File(ctx.filesDir, STORE_DIR)

    /** Snapshot list for the Rollback page: newest first. */
    fun snapshots(ctx: android.content.Context): List<JSONObject> = snapshotsIn(storeDir(ctx))

    /** Dir-based core of [snapshots]: [dir] is a store directory
     *  (the parent of a store file); its snapshots live in
     *  dir/snapshots. Newest first. Host-fixture seam — the
     *  fixture has no Android Context to hand the public API. */
    internal fun snapshotsIn(dir: File): List<JSONObject> {
        val snaps = File(dir, "snapshots")
        val pins = pinnedTsIn(dir)
        val meta = saveMetaIn(dir)
        val files = snaps.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedByDescending { it.name } ?: return emptyList()
        return files.map { f ->
            val ts = f.name.removeSuffix(".json").toLongOrNull() ?: 0L
            val o = JSONObject()
                .put("ts", ts)
                .put("bytes", f.length())
                .put("pinned", ts in pins)
            // The details form's recorded fields, when the
            // save carries them (saves since the 2026-11-26
            // build); absent keys render "not recorded".
            val m = meta.optJSONObject(ts.toString())
            if (m != null) {
                if (m.has("why")) o.put("why", m.optString("why"))
                if (m.has("belongs")) o.put("belongs", m.optString("belongs"))
            }
            o
        }
    }

    /** The stored body of ONE snapshot, or null when it is
     *  absent/unreadable. The move-to-vault door's read —
     *  the save's bytes leave through it verbatim. */
    internal fun snapshotBodyIn(dir: File, ts: Long): String? {
        val f = File(File(dir, "snapshots"), "$ts.json")
        if (!f.isFile) return null
        return try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /** Context form of [snapshotBodyIn]. */
    fun snapshotBody(ctx: android.content.Context, ts: Long): String? =
        snapshotBodyIn(storeDir(ctx), ts)

    /** Delete ONE snapshot (Rollback page). False if absent. */
    fun deleteSnapshot(ctx: android.content.Context, ts: Long): Boolean =
        deleteSnapshotIn(storeDir(ctx), ts)

    /** Dir-based core of [deleteSnapshot]. A deleted save's
     *  pin goes with it (the sidecar never names a save that
     *  no longer stands). */
    internal fun deleteSnapshotIn(dir: File, ts: Long): Boolean {
        val f = File(File(dir, "snapshots"), "$ts.json")
        if (!f.exists()) return false
        val gone = f.delete()
        if (gone) try {
            setPinnedIn(dir, ts, false)
            dropSaveMetaIn(dir, ts)
        } catch (e: Exception) { }
        return gone
    }

    /** Roll back to a snapshot body (Rollback page, confirmed). */
    @Synchronized
    fun restoreSnapshot(ctx: android.content.Context, ts: Long): Boolean =
        restoreSnapshotFrom(storeDir(ctx), ts)

    /** Dir-based core of [restoreSnapshot]: [dir] is the store
     *  directory holding snapshots/<ts>.json. BEFORE the root is
     *  swapped, the current body is force-snapshotted (minute /
     *  dedup gates bypassed, collision-safe name) so a rollback
     *  is itself reversible. After a successful restore the
     *  snapshot bookkeeping is set to the restored body / now,
     *  so the next save's snapshot decision is made against the
     *  restored state, not the pre-restore one. */
    @Synchronized
    internal fun restoreSnapshotFrom(dir: File, ts: Long): Boolean {
        val f = File(File(dir, "snapshots"), "$ts.json")
        if (!f.exists()) return false
        return try {
            val state = JSONObject(f.readText(Charsets.UTF_8))
            // Pre-rollback snapshot of the current body — written
            // BEFORE the swap, gates bypassed.
            forceSnapshot(
                dir, root.toString(),
                "taken so a rollback could be undone — the state just before a rollback landed"
            )
            root = state
            ensureTopLevelDefaults()
            ensureSettingsDefaults()
            // Bookkeeping first, so the saveNow below does not
            // take a duplicate automatic snapshot of the very
            // body just restored (dedup sees it as already
            // snapshotted), then again after, per spec.
            lastSnapshotBody = root.toString()
            lastSnapshotAt = System.currentTimeMillis()
            saveNow()
            lastSnapshotBody = root.toString()
            lastSnapshotAt = System.currentTimeMillis()
            true
        } catch (e: Exception) {
            false
        }
    }

    @Volatile private var dirty = false
    private val saveThread = object : Thread("nova-store-save") {
        override fun run() {
            while (true) {
                try {
                    sleep(400)
                    if (dirty) {
                        dirty = false
                        saveNow()
                    }
                } catch (e: InterruptedException) {
                    return
                }
            }
        }
    }

    fun saveSoon() {
        dirty = true
        synchronized(saveThread) {
            if (!saveThread.isAlive) {
                try {
                    saveThread.isDaemon = true
                    saveThread.start()
                } catch (e: IllegalThreadStateException) {
                }
            }
        }
    }
}

/**
 * Job/message id: YYYYMMDDHHmmss-xxxx (local time, [a-z0-9] x4).
 *
 * vc73: this top-level utility lived in NovaLink.kt until the
 * link layer's removal (owner orders 2026-11-18) orphaned it —
 * it is used across the app (store records, steps, gates,
 * connectors) and has no link semantics, so it is re-homed here
 * unchanged rather than deleted with its old file.
 */
fun novaNewId(): String {
    val f = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US)
    val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
    val sb = StringBuilder(f.format(java.util.Date()))
    sb.append('-')
    val rnd = java.security.SecureRandom()
    repeat(4) { sb.append(chars[rnd.nextInt(chars.length)]) }
    return sb.toString()
}
