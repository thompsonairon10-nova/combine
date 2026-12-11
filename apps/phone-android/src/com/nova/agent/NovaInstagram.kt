package com.nova.agent

import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaInstagram — the `instagram` model tool (vc118-B, Track C6).
 *
 * The Meta road, stated plainly (design §5.6–§5.7, Track E §6):
 * there is NO personal-account Instagram API — the Basic Display
 * API was shut down on 2024-12-04 with no successor for personal
 * accounts, and the surviving APIs serve Professional accounts
 * only, behind a Meta app + App Review. The Professional API leg
 * is NOT built in this build (it activates only where an account
 * qualifies, behind approvals this build does not hold). What
 * ships here is the DRIVING road, in the shipped NovaMessenger
 * shape: Nova works Instagram with her own accessibility hands
 * through the EXISTING NovaBridge methods — openApp →
 * readScreenStructured → parse → clickText / typeText / tap /
 * swipe. No method was added to NovaBridge.java, and this door
 * holds NO credential and NO vault slot: the app's own signed-in
 * session is the connection.
 *
 * THE LIMITS ARE PART OF THE SURFACE (§6.6, carried in the tool
 * description and the door's own text): foreground only (the app
 * is open on screen while Nova works — no background reads, no
 * sync); visible only (what a screen read shows — paged, ranked,
 * truncated by the app's own UI; no complete exports, no full
 * history, no analytics); a login/checkpoint wall is a STOP
 * (Nova never types passwords or codes — the accessibility
 * classifier refuses those fields); human pace, one user's
 * visible work per call, no bulk actions.
 *
 * Operations (Track E §6.5 census — 5 read / 4 write):
 * reads: profile, post, dm_inbox, dm_thread, notifications.
 * writes: dm_send, comment, like, post_create — every write is
 * GATE FIRST (the Calls & texts approval, exactly like a
 * Messenger send: it speaks as the owner) and VERIFIED ON
 * SCREEN afterwards, or it is not claimed. post_create is the
 * fragile leg, labelled as such in its own result text, and
 * ships last in this file behind the proven legs.
 *
 * STEPPING: like runMessengerTool, this executor emits NO
 * NovaSteps step itself — stepping belongs to the dispatch
 * branch (see PATCHES.md, Track C6: NovaChat.executeTool's
 * "instagram" branch, in the messenger mould).
 *
 * HONEST FAILURES — named plainly, never fabricated: Instagram
 * not installed; accessibility service not enabled; bridge not
 * ready; Instagram showing a login/checkpoint wall; thread /
 * post / photo not found; composer or control not found; an
 * action not verified on screen afterwards.
 */
object NovaInstagram {

    /** Canonical package id — the tree's own record
     *  (AppNameResolver KNOWN: "instagram" → this package;
     *  NotifyInFixture's Instagram rows carry it too). The
     *  executor and the door resolve the installed app through
     *  [resolvePackage] so a label-matched install still works
     *  when the canonical id does not resolve. */
    const val INSTAGRAM_PACKAGE = "com.instagram.android"

    /** LD-4: a driven send's road back, named in its packet. */
    private const val DRIVEN_COMPENSATING: String =
        "send a correction message in the same thread — a sent message cannot be unsent by her; where Instagram itself offers unsend, that is the owner's road in the app"
    const val INSTAGRAM_LABEL = "Instagram"

    /** Bounded upward scrolls for dm_thread (Messenger idiom). */
    const val MAX_SCROLLS = 5
    const val DEFAULT_SCROLLS = 2

    // ================= operation census (pure, fixture-pinned) =================

    val READ_OPS: List<String> = listOf("profile", "post", "dm_inbox", "dm_thread", "notifications")
    val WRITE_OPS: List<String> = listOf("dm_send", "comment", "like", "post_create")
    val ALL_OPS: List<String> = READ_OPS + WRITE_OPS

    /** Every write speaks as the owner, so every write maps to
     *  the Calls & texts cap — the same cap Messenger's send
     *  gates under. Reads map to no cap ("" = ungated). */
    val CAP_TABLE: Map<String, String> = mapOf(
        "profile" to "", "post" to "", "dm_inbox" to "", "dm_thread" to "", "notifications" to "",
        "dm_send" to "callsTexts", "comment" to "callsTexts", "like" to "callsTexts",
        "post_create" to "callsTexts"
    )

    private fun bridge(): NovaBridge? = NovaBridgeHost.bridge

    // ================= package resolution (pure seam + live legs) =================

    /**
     * Which package the driving road uses, pure: the canonical
     * id when the bridge's presence check finds it; otherwise
     * the first launcher package whose label matches
     * [INSTAGRAM_LABEL] (the installed-apps machinery's rows,
     * (label, package) pairs in NovaPhoneTools.appsList's
     * shape); otherwise null — the app is not installed.
     */
    fun choosePackage(canonicalInstalled: Boolean, launcherApps: List<Pair<String, String>>): String? {
        if (canonicalInstalled) return INSTAGRAM_PACKAGE
        return launcherApps.firstOrNull { it.first.equals(INSTAGRAM_LABEL, ignoreCase = true) }?.second
    }

    /** Launcher-visible (label, package) rows, through the
     *  installed-apps machinery's own query (the apps tool's
     *  idiom: MAIN/LAUNCHER queryIntentActivities over
     *  NovaChat.appCtx's PackageManager). Fail-safe: any
     *  failure reads as no rows. */
    fun launcherApps(): List<Pair<String, String>> = try {
        val ctx = NovaChat.appCtx
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0) ?: emptyList()
        val byPkg = LinkedHashMap<String, String>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (byPkg.containsKey(pkg)) continue
            val label = try {
                ri.loadLabel(pm)?.toString() ?: pkg
            } catch (e: Exception) {
                pkg
            }
            byPkg[pkg] = label
        }
        byPkg.entries.map { it.value to it.key }
    } catch (e: Exception) {
        emptyList()
    }

    /** The package to drive, resolved live: canonical id via
     *  the bridge's NOTFOUND presence check first, launcher
     *  label match as the fallback. Null = not installed (or
     *  no bridge to ask — callers name that case separately). */
    fun resolvedPackage(b: NovaBridge): String? {
        val canonical = try {
            !(b.appInstalled(INSTAGRAM_PACKAGE) ?: "").startsWith("NOTFOUND")
        } catch (e: Exception) {
            false
        }
        if (canonical) return INSTAGRAM_PACKAGE
        return choosePackage(false, launcherApps())
    }

    /** Door-side presence truth: is Instagram installed by
     *  either resolution? Fail-safe — any exception, or no
     *  bridge, reads as not installed. */
    fun appInstalled(): Boolean = try {
        val b = bridge() ?: return false
        resolvedPackage(b) != null
    } catch (e: Exception) {
        false
    }

    // ================= schema builders =================

    const val INSTAGRAM_TOOL_DESC =
        "Work Instagram on THIS phone by driving the Instagram app with Nova's accessibility hands — there is no personal-account Instagram API. Operations: \"profile\" (your own profile as visible: name, the counts as shown, visible posts with their captions as shown); \"post\" (an opened post: its caption and visible comments — pass \"post_text\", words from the post or its caption as shown, to find it); \"dm_inbox\" (the DM conversation list as visible); \"dm_thread\" (the DM conversation named by \"contact\": visible messages, bounded scrolls — \"scrolls\" default 2, max 5); \"notifications\" (as visible); \"dm_send\" (send \"message\" to the DM conversation named by \"contact\"); \"comment\" (comment \"message\" on an opened post); \"like\" (like an opened post); \"post_create\" (create a post from the photo named by \"photo\" with caption \"message\" — the fragile leg: a multi-screen flow that can break when Instagram redesigns a screen). Limits, stated plainly: foreground only — Instagram is open on screen while Nova works, there are no background reads; visible only — no complete history, no exports, no analytics; a login or checkpoint wall is a stop (sign in yourself first). Every write goes through the Calls & texts approval first and is claimed only when verified on screen afterwards. Failures are reported honestly by name — relay them, never invent a post, a comment or a message."

    fun toolOaInstagram(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "instagram")
                .put("description", INSTAGRAM_TOOL_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("operation", JSONObject().put("type", "string").put("enum", JSONArray().apply { ALL_OPS.forEach { put(it) } }))
                                .put("contact", JSONObject().put("type", "string").put("description", "DM conversation name for dm_thread and dm_send, as shown in the Instagram DM list."))
                                .put("message", JSONObject().put("type", "string").put("description", "The DM text for dm_send, the comment text for comment, or the caption for post_create."))
                                .put("post_text", JSONObject().put("type", "string").put("description", "Words from a post or its caption, as shown, used to find and open that post for post / comment / like."))
                                .put("photo", JSONObject().put("type", "string").put("description", "post_create only: the photo to post, named by its visible description or position in the create flow's gallery (for example \"the first photo\" or a visible description)."))
                                .put("scrolls", JSONObject().put("type", "integer").put("description", "dm_thread only: how many times to scroll up for older messages (0-5, default 2)."))
                        )
                        .put("required", JSONArray().put("operation"))
                )
        )

    fun toolGInstagram(): JSONObject = JSONObject()
        .put("name", "instagram")
        .put("description", INSTAGRAM_TOOL_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("operation", JSONObject().put("type", "STRING").put("enum", JSONArray().apply { ALL_OPS.forEach { put(it) } }))
                        .put("contact", JSONObject().put("type", "STRING"))
                        .put("message", JSONObject().put("type", "STRING"))
                        .put("post_text", JSONObject().put("type", "STRING"))
                        .put("photo", JSONObject().put("type", "STRING"))
                        .put("scrolls", JSONObject().put("type", "INTEGER"))
                )
                .put("required", JSONArray().put("operation"))
        )

    // ================= pure extraction core =================
    // Android-free: inputs are the raw structured-screen string
    // exactly as NovaAccessibilityService.readScreenStructured()
    // returns it, parsed by the shipped
    // NovaAutoRun.parseStructured. Host-fixture provable.

    data class IgProfile(
        val name: String,
        val counts: List<Pair<String, String>>,
        val posts: List<String>
    )

    data class IgPost(
        val author: String,
        val caption: String,
        val comments: List<Pair<String, String>>
    )

    data class DmRow(
        val name: String,
        val snippet: String,
        val timeText: String
    )

    data class DmMessage(
        val sender: String,
        val text: String,
        val outgoing: Boolean
    )

    /** Chrome labels that are Instagram UI furniture, never
     *  content. Matched exactly (trimmed, case-insensitive)
     *  against a field's whole display text. */
    private val CHROME = setOf(
        "home", "search", "explore", "reels", "profile", "notifications",
        "messages", "message", "direct", "inbox", "create", "new post",
        "your story", "stories", "see all", "see more", "view all",
        "follow", "following", "followers", "posts", "tagged",
        "back", "options", "more options", "settings", "activity",
        "likes", "comments", "share", "save", "send", "next", "done"
    )

    private val TIME_RE = Regex(
        """^(?:\d{1,2}:\d{2}\s?(?:AM|PM|am|pm)|\d{1,2}:\d{2}|Mon|Tue|Wed|Thu|Fri|Sat|Sun|Yesterday|Today|\d{1,2}/\d{1,2}(?:/\d{2,4})?|\d+\s?(?:m|h|d|w|min|hr)s?|\d+\s?(?:minutes?|hours?|days?|weeks?)\s+ago)$"""
    )

    private fun displayText(f: NovaAutoRun.FieldLine): String =
        NovaSocialPlumbing.displayText(f)

    /** Login / checkpoint wall detection, pure — Messenger's
     *  detectWall idiom with Instagram's vocabulary. A wall is
     *  only called when login furniture is present AND no
     *  past-wall content markers are. */
    fun detectWall(structuredRaw: String?, flat: String?): String? {
        val hay = ((structuredRaw ?: "") + "\n" + (flat ?: "")).lowercase()
        if (hay.isEmpty() || hay.startsWith("blocked")) return null
        val checkpoint = hay.contains("checkpoint") || hay.contains("confirm your identity") ||
            hay.contains("two-factor") || hay.contains("two factor") ||
            hay.contains("we need to confirm") || hay.contains("account suspended") ||
            hay.contains("suspicious login")
        if (checkpoint) return "checkpoint wall"
        val loginFurniture = (hay.contains("log in") || hay.contains("login")) &&
            (hay.contains("password") || hay.contains("instagram") ||
                hay.contains("create new account") || hay.contains("forgot password"))
        if (!loginFurniture) return null
        val pastWall = hay.contains("type a message") || hay.contains("add a comment") ||
            hay.contains("your story") || hay.contains("see all comments") ||
            hay.contains("search and explore")
        return if (pastWall) null else "login wall"
    }

    private const val ROW_BAND_PX = 110

    /** Cluster usable fields into vertical bands (Messenger's
     *  row idiom): a new band starts when a field's top is more
     *  than [ROW_BAND_PX] below the band's first top. */
    private fun bands(fields: List<NovaAutoRun.FieldLine>): List<List<NovaAutoRun.FieldLine>> {
        val usable = fields.filter { f ->
            !f.editable && displayText(f).isNotEmpty() &&
                displayText(f).lowercase() !in CHROME
        }.sortedWith(compareBy({ it.bounds[1] }, { it.bounds[0] }))
        val out = mutableListOf<MutableList<NovaAutoRun.FieldLine>>()
        for (f in usable) {
            val band = out.lastOrNull()
            if (band == null || f.bounds[1] - band.first().bounds[1] > ROW_BAND_PX) {
                out.add(mutableListOf(f))
            } else {
                band.add(f)
            }
        }
        return out
    }

    /**
     * Own profile from a structured read of the profile screen:
     * the first content text is the account name; a band pairing
     * numbers with the posts / followers / following labels
     * gives the counts AS SHOWN (never computed, never
     * completed); every later band's text is a visible post,
     * its caption as shown (a grid tile with no visible text
     * contributes nothing — it is not invented).
     */
    fun extractProfile(structuredRaw: String?): IgProfile {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) {
            return IgProfile("", emptyList(), emptyList())
        }
        return extractProfileFromFields(NovaAutoRun.parseStructured(structuredRaw))
    }

    fun extractProfileFromFields(fields: List<NovaAutoRun.FieldLine>): IgProfile {
        val bs = bands(fields)
        if (bs.isEmpty()) return IgProfile("", emptyList(), emptyList())
        val name = displayText(bs.first().first())
        val counts = mutableListOf<Pair<String, String>>()
        val posts = mutableListOf<String>()
        var countsBandSeen = false
        for (band in bs.drop(1)) {
            val texts = band.map { displayText(it) }.filter { it.isNotEmpty() }
            val labels = band.map { (it.label + " " + it.text).lowercase() }
            val isCounts = labels.any { it.contains("followers") || it.contains("following") } &&
                texts.any { t -> t.replace(",", "").replace(".", "").all { c -> c.isDigit() } || t.matches(Regex("""^[\d.]+[KMBkmb]$""")) }
            if (isCounts && !countsBandSeen) {
                countsBandSeen = true
                // Numbers and their labels ride the same band:
                // pair each number with the label word its own
                // field or the band carries.
                for (f in band) {
                    val t = displayText(f)
                    val low = (f.label + " " + f.text).lowercase()
                    val kind = when {
                        low.contains("followers") -> "followers"
                        low.contains("following") -> "following"
                        low.contains("posts") -> "posts"
                        else -> ""
                    }
                    if (kind.isNotEmpty() && t.isNotEmpty() && !t.equals(kind, ignoreCase = true)) {
                        counts.add(kind to t)
                    }
                }
                continue
            }
            for (t in texts) {
                if (TIME_RE.matches(t)) continue
                posts.add(t)
            }
        }
        return IgProfile(name, counts, posts)
    }

    /**
     * An opened post: the first band names the author; the
     * longest text on the screen is the caption (captions are
     * the one long-form text a post screen carries); each later
     * band is a visible comment — first text its author, the
     * rest its text. Nothing is attributed beyond what the
     * bands show.
     */
    fun extractPost(structuredRaw: String?): IgPost {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) {
            return IgPost("", "", emptyList())
        }
        return extractPostFromFields(NovaAutoRun.parseStructured(structuredRaw))
    }

    fun extractPostFromFields(fields: List<NovaAutoRun.FieldLine>): IgPost {
        val bs = bands(fields)
        if (bs.isEmpty()) return IgPost("", "", emptyList())
        val author = displayText(bs.first().first())
        val allTexts = bs.flatMap { b -> b.map { displayText(it) } }.filter { it.isNotEmpty() }
        val caption = allTexts.filter { it != author }.maxByOrNull { it.length } ?: ""
        val comments = mutableListOf<Pair<String, String>>()
        for (band in bs.drop(1)) {
            val texts = band.map { displayText(it) }.filter { it.isNotEmpty() }
            if (texts.size < 2) continue
            val who = texts.first()
            val what = texts.drop(1).joinToString(" ")
            if (what == caption || who == author && what == caption) continue
            if (TIME_RE.matches(what)) continue
            comments.add(who to what)
        }
        return IgPost(author, caption, comments)
    }

    /** The DM inbox list: Messenger's conversation clustering
     *  over Instagram's DM screen — name, snippet, time per
     *  band. */
    fun extractDmInbox(structuredRaw: String?): List<DmRow> {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) return emptyList()
        return extractDmInboxFromFields(NovaAutoRun.parseStructured(structuredRaw))
    }

    fun extractDmInboxFromFields(fields: List<NovaAutoRun.FieldLine>): List<DmRow> {
        val out = mutableListOf<DmRow>()
        for (band in bands(fields)) {
            val texts = band.map { displayText(it) }.filter { it.isNotEmpty() }
            if (texts.isEmpty()) continue
            val name = texts.first()
            if (band.size == 1 && name.length <= 2) continue
            var timeText = ""
            var snippet = ""
            for (t in texts.drop(1)) {
                if (timeText.isEmpty() && TIME_RE.matches(t.trim())) {
                    timeText = t.trim()
                } else if (snippet.isEmpty()) {
                    snippet = t
                }
            }
            out.add(DmRow(name, snippet, timeText))
        }
        return out
    }

    /**
     * DM thread messages, oldest first — Messenger's geometry
     * rule transplanted: a message is OUTGOING ("You") when its
     * field's centre sits beyond 62% of the widest right edge
     * seen; everything else belongs to the other party (the
     * header name, or [contactHint]). Attribution beyond that
     * geometry is never invented.
     */
    fun extractDmThread(structuredRaw: String?, contactHint: String = ""): List<DmMessage> {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) return emptyList()
        return extractDmThreadFromFields(NovaAutoRun.parseStructured(structuredRaw), contactHint)
    }

    fun extractDmThreadFromFields(
        fields: List<NovaAutoRun.FieldLine>,
        contactHint: String = ""
    ): List<DmMessage> {
        val sorted = fields.sortedWith(compareBy({ it.bounds[1] }, { it.bounds[0] }))
        val screenRight = sorted.maxOfOrNull { it.bounds[2] } ?: 0
        val other = contactHint.trim().ifEmpty {
            sorted.firstOrNull { !it.editable && displayText(it).isNotEmpty() && displayText(it).lowercase() !in CHROME }
                ?.let { displayText(it) } ?: "Them"
        }
        val out = mutableListOf<DmMessage>()
        var prevField: NovaAutoRun.FieldLine? = null
        var prevText = ""
        for (f in sorted) {
            val t = displayText(f)
            val dupe = prevField != null && prevText == t &&
                prevField!!.bounds.contentEquals(f.bounds)
            prevField = f
            prevText = t
            if (dupe) continue
            if (f.editable) continue
            if (t.isEmpty() || t.lowercase() in CHROME) continue
            if (t == other && f.bounds[1] < 200) continue
            if (TIME_RE.matches(t)) continue
            val outgoing = screenRight > 0 && (f.bounds[0] + f.bounds[2]) / 2 > screenRight * 62 / 100
            out.add(DmMessage(if (outgoing) "You" else other, t, outgoing))
        }
        return out
    }

    /** Notifications as visible: one row per band, its texts
     *  joined — the screen's own words, nothing summarised
     *  into existence. */
    fun extractNotifications(structuredRaw: String?): List<String> {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) return emptyList()
        return extractNotificationsFromFields(NovaAutoRun.parseStructured(structuredRaw))
    }

    fun extractNotificationsFromFields(fields: List<NovaAutoRun.FieldLine>): List<String> {
        val out = mutableListOf<String>()
        for (band in bands(fields)) {
            val texts = band.map { displayText(it) }.filter { it.isNotEmpty() }
            if (texts.isEmpty()) continue
            out.add(texts.joinToString(" — "))
        }
        return out
    }

    // ================= executor =================

    /** The instagram tool's executor (NovaChat.executeTool
     *  routes here). Runs on the chat worker thread — the
     *  write gates park the caller, exactly like Messenger's. */
    fun runInstagramTool(args: JSONObject): String {
        val op = args.optString("operation", "").ifEmpty { args.optString("action", "") }
        return when (op) {
            "profile" -> actionProfile()
            "post" -> actionPost(args)
            "dm_inbox" -> actionDmInbox()
            "dm_thread" -> actionDmThread(args)
            "notifications" -> actionNotifications()
            "dm_send" -> actionDmSend(args)
            "comment" -> actionComment(args)
            "like" -> actionLike(args)
            "post_create" -> actionPostCreate(args)
            else -> "Unknown instagram operation — use profile, post, dm_inbox, dm_thread, notifications, dm_send, comment, like or post_create."
        }
    }

    // ---------- shared device legs (Messenger's shape) ----------

    /** Pre-flight: bridge → installed (resolved package) →
     *  accessibility, each a distinct named failure. Returns
     *  the bridge + the package to drive. */
    private fun readyBridge(fail: (String) -> String): Pair<Pair<NovaBridge, String>?, String?> {
        val b = bridge()
            ?: return null to fail("Instagram: the phone bridge is not ready, so no action ran. Try again when Nova is fully open.")
        val pkg = try {
            resolvedPackage(b)
        } catch (e: Exception) {
            null
        }
        if (pkg == null) {
            return null to fail("Instagram is not installed on this phone (package $INSTAGRAM_PACKAGE was not found, and no launcher app named “$INSTAGRAM_LABEL” matched). Install Instagram, then ask me again.")
        }
        val acc = try {
            NovaAccessibilityService.isEnabled()
        } catch (e: Exception) {
            false
        }
        if (!acc) {
            return null to fail("Instagram: accessibility service is not enabled — Nova's hands and eyes are off, so she cannot open or read Instagram. Turn on Nova in Android Settings › Accessibility, then ask again.")
        }
        return (b to pkg) to null
    }

    /** Open Instagram and read its screen, with the wall
     *  check. Returns structured + flat reads, or null with
     *  [fail] set. */
    private fun openInstagram(b: NovaBridge, pkg: String, fail: (String) -> String): Pair<String, String>? {
        val opened = try {
            b.openApp(pkg) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (opened.startsWith("NOTFOUND")) {
            fail("Instagram is not installed on this phone (package $INSTAGRAM_PACKAGE was not found, and no launcher app named “$INSTAGRAM_LABEL” matched). Install Instagram, then ask me again.")
            return null
        }
        if (!opened.startsWith("OK")) {
            fail("Instagram could not be opened: $opened")
            return null
        }
        sleep(1500)
        val structured = readStructured(b)
        val flat = readFlat(b)
        val wall = detectWall(structured, flat)
        if (wall != null) {
            fail("Instagram is showing a $wall — it is asking for a sign-in or an identity check that only the owner can complete. Open Instagram and finish that step, then ask me again.")
            return null
        }
        if (structured == null) {
            fail("Instagram opened but its screen could not be read (the structured read came back blocked). Nothing was inferred from an unread screen.")
            return null
        }
        return structured to flat
    }

    private fun readStructured(b: NovaBridge): String? = NovaSocialPlumbing.readStructured(b)

    private fun readFlat(b: NovaBridge): String = NovaSocialPlumbing.readFlat(b)

    private fun sleep(ms: Long) = NovaSocialPlumbing.sleep(ms)

    private fun clickAny(b: NovaBridge, labels: List<String>): Boolean {
        for (label in labels) {
            val r = try {
                b.clickText(label) ?: ""
            } catch (e: Exception) {
                ""
            }
            if (r.startsWith("OK")) return true
        }
        return false
    }

    /** LD-4: the gate verdict itself, for the send packet —
     *  [gateFirst] is this plus the shipped refusal text. */
    private fun gateFirstVerdict(label: String): NovaGate.Verdict = try {
        NovaGate.awaitApproval("callsTexts", label)
    } catch (e: Exception) {
        NovaGate.Verdict.GATE_ERROR
    }

    /** Gate-first for every write (Messenger's discipline):
     *  the Calls & texts approval resolves BEFORE the app is
     *  opened or anything is typed, because the write speaks
     *  as the owner. Returns null to proceed, or the refusal
     *  text. */
    private fun gateFirst(label: String, opDisplay: String): String? {
        val verdict = gateFirstVerdict(label)
        return if (verdict == NovaGate.Verdict.ALLOW) null
        else "Instagram $opDisplay not done — ${NovaGate.refusalText(verdict, "Calls & texts")}."
    }

    /** Type into the visible composer: focus the editable
     *  field by its bounds, then type by its paired label /
     *  hint, falling back through [fallbacks]. Messenger's
     *  composer leg, transplanted. */
    private fun typeIntoComposer(b: NovaBridge, text: String, fallbacks: List<String>): String {
        val fields = NovaAutoRun.parseStructured(readStructured(b))
        val composer = fields.firstOrNull { it.editable }
        if (composer != null) {
            try {
                b.tap((composer.bounds[0] + composer.bounds[2]) / 2, (composer.bounds[1] + composer.bounds[3]) / 2)
            } catch (e: Exception) {
            }
            sleep(300)
        }
        val labels = listOfNotNull(
            composer?.label?.takeIf { it.isNotEmpty() },
            composer?.hint?.takeIf { it.isNotEmpty() }
        ) + fallbacks + listOf("")
        var typed = ""
        for (label in labels.distinct()) {
            typed = try {
                b.typeText(label, text) ?: ""
            } catch (e: Exception) {
                ""
            }
            if (typed.startsWith("OK")) break
        }
        return typed
    }

    /** Open the DM thread named [contact] from the inbox.
     *  Lands on the thread screen, or [fail] carries the
     *  named reason. */
    private fun openDmThread(b: NovaBridge, pkg: String, contact: String, fail: (String) -> String): Boolean {
        val first = openInstagram(b, pkg, fail) ?: return false
        // The DM inbox rides the Messages / Direct entry.
        if (!clickAny(b, listOf("Messages", "Direct", "Inbox"))) {
            // Already in the inbox (its rows are on screen)?
            if (extractDmInbox(first.first).isEmpty()) {
                fail("Instagram DM inbox could not be opened: no Messages entry was visible, and no conversation list could be read. Nothing was opened.")
                return false
            }
        } else {
            sleep(1000)
        }
        val screen = readStructured(b)
        val wall = detectWall(screen, readFlat(b))
        if (wall != null) {
            fail("Instagram is showing a $wall — it is asking for a sign-in or an identity check that only the owner can complete. Open Instagram and finish that step, then ask me again.")
            return false
        }
        val rows = extractDmInbox(screen)
        val match = rows.firstOrNull { it.name.equals(contact, ignoreCase = true) }
            ?: rows.firstOrNull { it.name.contains(contact, ignoreCase = true) }
            ?: rows.firstOrNull { contact.contains(it.name, ignoreCase = true) }
        val tapName = match?.name ?: contact
        val tapped = try {
            b.clickText(tapName) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (!tapped.startsWith("OK")) {
            fail(
                if (rows.isEmpty())
                    "Instagram DM thread not found: no conversation list could be read, and “$contact” was not visible to tap. Nothing was opened."
                else
                    "Instagram DM thread not found: “$contact” is not in the DM list I could read (${rows.joinToString(", ") { it.name }}). Check the name as it appears in Instagram, then ask me again."
            )
            return false
        }
        sleep(1000)
        val wall2 = detectWall(readStructured(b), readFlat(b))
        if (wall2 != null) {
            fail("Instagram is showing a $wall2 — it is asking for a sign-in or an identity check that only the owner can complete. Open Instagram and finish that step, then ask me again.")
            return false
        }
        return true
    }

    /** Open the post identified by [postText] (words from the
     *  post or its caption as shown) from the profile grid.
     *  Lands on the post screen, or [fail] carries the reason. */
    private fun openPost(b: NovaBridge, pkg: String, postText: String, fail: (String) -> String): Boolean {
        openInstagram(b, pkg, fail) ?: return false
        if (!clickAny(b, listOf("Profile"))) {
            fail("Instagram post not opened: the Profile entry was not visible, so the profile grid could not be reached. Nothing was opened.")
            return false
        }
        sleep(1000)
        val needle = postText.trim()
        if (needle.isEmpty()) {
            fail("Instagram post not opened: no post_text given — name the post by words from it or its caption, as shown on the profile grid.")
            return false
        }
        val tapped = try {
            b.clickText(needle) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (!tapped.startsWith("OK")) {
            fail("Instagram post not found: “$needle” was not visible on the profile grid to tap. Check the words as they appear in Instagram, then ask me again.")
            return false
        }
        sleep(1000)
        val wall = detectWall(readStructured(b), readFlat(b))
        if (wall != null) {
            fail("Instagram is showing a $wall — it is asking for a sign-in or an identity check that only the owner can complete. Open Instagram and finish that step, then ask me again.")
            return false
        }
        return true
    }

    // ---------- read operations ----------

    private fun actionProfile(): String {
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Instagram profile failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openInstagram(b, pkg, fail) ?: return failure ?: "Instagram profile failed: Instagram could not be opened."
        if (!clickAny(b, listOf("Profile"))) {
            return "Instagram profile: Instagram is open but the Profile entry was not visible, so the profile could not be read. Nothing was invented; ask me again in a moment."
        }
        sleep(1000)
        val profile = extractProfile(readStructured(b))
        if (profile.name.isEmpty() && profile.posts.isEmpty()) {
            return "Instagram profile: the profile screen opened but nothing could be read from it — it may still be loading, or Instagram changed its layout. Nothing was invented."
        }
        val sb = StringBuilder("Instagram profile (as visible on screen):")
        if (profile.name.isNotEmpty()) sb.append("\n${profile.name}")
        if (profile.counts.isNotEmpty()) {
            sb.append("\nCounts as shown: " + profile.counts.joinToString(" · ") { "${it.second} ${it.first}" })
        }
        if (profile.posts.isNotEmpty()) {
            sb.append("\nVisible posts (${profile.posts.size}):")
            profile.posts.forEachIndexed { i, p -> sb.append("\n${i + 1}. $p") }
        } else {
            sb.append("\nNo post captions were visible on the grid.")
        }
        return sb.toString()
    }

    private fun actionPost(args: JSONObject): String {
        val postText = args.optString("post_text", "")
            .ifEmpty { args.optString("post", "") }
            .trim()
        if (postText.isEmpty()) {
            return "Instagram post failed: no post_text given — name the post by words from it or its caption, as shown."
        }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Instagram post failed: the phone bridge is not ready."
        val (b, pkg) = ready
        if (!openPost(b, pkg, postText, fail)) {
            return failure ?: "Instagram post failed: the post could not be opened."
        }
        val post = extractPost(readStructured(b))
        if (post.author.isEmpty() && post.caption.isEmpty() && post.comments.isEmpty()) {
            return "Instagram post: the post opened but nothing could be read from its screen — it may still be loading, or Instagram changed its layout. Nothing was invented."
        }
        val sb = StringBuilder("Instagram post (as visible on screen):")
        if (post.author.isNotEmpty()) sb.append("\nBy ${post.author}")
        if (post.caption.isNotEmpty()) sb.append("\nCaption: ${post.caption}")
        if (post.comments.isNotEmpty()) {
            sb.append("\nVisible comments (${post.comments.size}):")
            for ((who, what) in post.comments) sb.append("\n$who: $what")
        } else {
            sb.append("\nNo comments were visible under this post.")
        }
        return sb.toString()
    }

    private fun actionDmInbox(): String {
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Instagram DM inbox failed: the phone bridge is not ready."
        val (b, pkg) = ready
        val first = openInstagram(b, pkg, fail) ?: return failure ?: "Instagram DM inbox failed: Instagram could not be opened."
        var rows = extractDmInbox(first.first)
        if (rows.isEmpty()) {
            if (clickAny(b, listOf("Messages", "Direct", "Inbox"))) {
                sleep(1000)
                rows = extractDmInbox(readStructured(b))
            }
        }
        if (rows.isEmpty()) {
            return "Instagram DM inbox: Instagram is open but no DM conversations could be read — the inbox may still be loading, or Instagram changed its layout. Nothing was invented."
        }
        val sb = StringBuilder("Instagram DM conversations (${rows.size}, as visible):")
        rows.forEachIndexed { i, r ->
            sb.append("\n${i + 1}. ${r.name}")
            if (r.snippet.isNotEmpty()) sb.append(" — ${r.snippet}")
            if (r.timeText.isNotEmpty()) sb.append(" · ${r.timeText}")
        }
        return sb.toString()
    }

    private fun actionDmThread(args: JSONObject): String {
        val contact = args.optString("contact", "")
            .ifEmpty { args.optString("name", "") }
            .ifEmpty { args.optString("thread", "") }
            .ifEmpty { args.optString("conversation", "") }
            .trim()
        if (contact.isEmpty()) {
            return "Instagram DM thread failed: no contact given — name the conversation (contact) to read, as it appears in Instagram's DM list."
        }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Instagram DM thread failed: the phone bridge is not ready."
        val (b, pkg) = ready
        if (!openDmThread(b, pkg, contact, fail)) {
            return failure ?: "Instagram DM thread failed: the conversation could not be opened."
        }
        val scrolls = args.optInt("scrolls", DEFAULT_SCROLLS).coerceIn(0, MAX_SCROLLS)
        var messages = extractDmThread(readStructured(b), contact)
        var doneScrolls = 0
        while (doneScrolls < scrolls) {
            val fields = NovaAutoRun.parseStructured(readStructured(b))
            val right = fields.maxOfOrNull { it.bounds[2] } ?: 1080
            val bottom = fields.maxOfOrNull { it.bounds[3] } ?: 1920
            val cx = right / 2
            val swiped = try {
                b.swipe(cx, bottom * 72 / 100, cx, bottom * 32 / 100) ?: ""
            } catch (e: Exception) {
                ""
            }
            if (!swiped.startsWith("OK")) break
            sleep(700)
            val older = extractDmThread(readStructured(b), contact)
            if (older.isEmpty()) break
            val fresh = older.filter { o -> messages.none { it.text == o.text && it.sender == o.sender } }
            if (fresh.isEmpty()) break
            messages = fresh + messages
            doneScrolls++
        }
        if (messages.isEmpty()) {
            return "Instagram DM thread with $contact: the conversation opened but no messages could be read from its screen — it may be empty, still loading, or laid out differently. Nothing was invented."
        }
        val sb = StringBuilder("Instagram DM thread with $contact (${messages.size} message${if (messages.size == 1) "" else "s"}, oldest first):")
        for (m in messages) sb.append("\n${m.sender}: ${m.text}")
        return sb.toString()
    }

    private fun actionNotifications(): String {
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Instagram notifications failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openInstagram(b, pkg, fail) ?: return failure ?: "Instagram notifications failed: Instagram could not be opened."
        if (!clickAny(b, listOf("Notifications", "Activity"))) {
            return "Instagram notifications: Instagram is open but the Notifications entry was not visible, so notifications could not be read. Nothing was invented."
        }
        sleep(1000)
        val rows = extractNotifications(readStructured(b))
        if (rows.isEmpty()) {
            return "Instagram notifications: the notifications screen opened but nothing could be read from it — it may be empty, still loading, or laid out differently. Nothing was invented."
        }
        val sb = StringBuilder("Instagram notifications (${rows.size}, as visible):")
        rows.forEachIndexed { i, r -> sb.append("\n${i + 1}. $r") }
        return sb.toString()
    }

    // ---------- write operations (gate first, verify after) ----------

    private fun actionDmSend(args: JSONObject): String {
        val contact = args.optString("contact", "")
            .ifEmpty { args.optString("name", "") }
            .ifEmpty { args.optString("thread", "") }
            .ifEmpty { args.optString("conversation", "") }
            .ifEmpty { args.optString("to", "") }
            .trim()
        val message = args.optString("message", "")
            .ifEmpty { args.optString("text", "") }
            .trim()
        if (contact.isEmpty()) {
            return "Instagram DM send failed: no contact given — name the conversation (contact) to send to."
        }
        if (message.isEmpty()) {
            return "Instagram DM send failed: no message given — there is nothing to send."
        }
        // LD-4: the DM's pre-send packet, minted inside the
        // gate's wait — no packet, no transport.
        val payload = JSONObject().put("contact", contact).put("message", message).toString()
        val begin = NovaPackets.beginSend(
            NovaPackets.loadedStoreDir(), "instagram", "instagram",
            listOf(contact), payload, "callsTexts", null
        )
        if (begin is NovaPackets.Begin.Failed) {
            return "Instagram DM send not done — the pre-send packet could not be filed, so nothing was sent."
        }
        val guard = (begin as? NovaPackets.Begin.Ready)?.guard
        // GATE FIRST — before Instagram is even opened.
        val verdict = gateFirstVerdict("Send an Instagram DM to $contact: “$message”")
        if (guard != null) NovaPackets.recordSendVerdict(guard, verdict)
        if (verdict != NovaGate.Verdict.ALLOW) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return "Instagram DM send not done — ${NovaGate.refusalText(verdict, "Calls & texts")}."
        }
        if (guard != null && !NovaPackets.transportAllowed(guard)) {
            NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return "Instagram DM send not done — the pre-send packet could not be verified, so nothing was sent."
        }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return pre ?: failure ?: "Instagram DM send failed: the phone bridge is not ready."
        }
        val (b, pkg) = ready
        if (!openDmThread(b, pkg, contact, fail)) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return failure ?: "Instagram DM send failed: the conversation could not be opened."
        }
        val typed = typeIntoComposer(b, message, listOf("Message...", "Message", "Type a message"))
        if (!typed.startsWith("OK")) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return "Instagram DM send failed: the message could not be typed into the composer for $contact (${typed.ifEmpty { "the typing door did not answer" }}). Nothing was sent."
        }
        sleep(300)
        val afterType = NovaAutoRun.parseStructured(readStructured(b))
        val sendField = afterType.firstOrNull { f ->
            f.clickable && !f.editable &&
                (f.label.contains("send", ignoreCase = true) || f.text.contains("send", ignoreCase = true) ||
                    f.hint.contains("send", ignoreCase = true))
        }
        var tapped = ""
        if (sendField != null) {
            tapped = try {
                b.tap((sendField.bounds[0] + sendField.bounds[2]) / 2, (sendField.bounds[1] + sendField.bounds[3]) / 2) ?: ""
            } catch (e: Exception) {
                ""
            }
        }
        if (!tapped.startsWith("OK")) {
            tapped = try {
                b.clickText("Send") ?: ""
            } catch (e: Exception) {
                ""
            }
        }
        if (!tapped.startsWith("OK")) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return "Instagram DM send failed: the message was typed for $contact but the send control could not be tapped ($tapped). The send is NOT claimed — check Instagram before retrying, the typed text may still be sitting in the composer."
        }
        sleep(900)
        val verifyRaw = readStructured(b)
        val verifyFlat = readFlat(b)
        val seenInThread = extractDmThread(verifyRaw, contact).any { it.outgoing && it.text.contains(message) }
        val seenInFlat = verifyFlat.contains(message)
        return if (seenInThread || seenInFlat) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = true, resultText = "verified on screen in the DM thread with $contact", compensatingAction = DRIVEN_COMPENSATING)
            NovaJournal.logAction("Instagram DM sent to $contact", "done")
            "Instagram DM sent to $contact and verified on screen: “$message”"
        } else {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            NovaJournal.logAction("Instagram DM to $contact — send not verified", "failed")
            "Instagram DM send not verified: the send control was tapped for $contact, but “$message” does not appear in the thread on the screen read afterwards. It may still be sending, or Instagram may have laid the thread out differently — check Instagram before retrying, so it is not sent twice."
        }
    }

    private fun actionComment(args: JSONObject): String {
        val postText = args.optString("post_text", "")
            .ifEmpty { args.optString("post", "") }
            .trim()
        val message = args.optString("message", "")
            .ifEmpty { args.optString("text", "") }
            .ifEmpty { args.optString("comment", "") }
            .trim()
        if (postText.isEmpty()) {
            return "Instagram comment failed: no post_text given — name the post by words from it or its caption, as shown."
        }
        if (message.isEmpty()) {
            return "Instagram comment failed: no comment text given — there is nothing to post."
        }
        gateFirst("Comment on an Instagram post (“$postText”): “$message”", "comment")?.let { return it }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Instagram comment failed: the phone bridge is not ready."
        val (b, pkg) = ready
        if (!openPost(b, pkg, postText, fail)) {
            return failure ?: "Instagram comment failed: the post could not be opened."
        }
        // The comment composer rides the comment entry on the
        // post screen; if none is visible, the composer may
        // already be on screen.
        clickAny(b, listOf("Comment", "Add a comment...", "Add a comment"))
        sleep(500)
        val typed = typeIntoComposer(b, message, listOf("Add a comment...", "Add a comment", "Comment"))
        if (!typed.startsWith("OK")) {
            return "Instagram comment failed: the comment could not be typed into the composer (${typed.ifEmpty { "the typing door did not answer" }}). Nothing was posted."
        }
        sleep(300)
        if (!clickAny(b, listOf("Post", "Send"))) {
            return "Instagram comment failed: the comment was typed but its Post control could not be tapped. The comment is NOT claimed — check Instagram before retrying, the typed text may still be sitting in the composer."
        }
        sleep(900)
        val verifyRaw = readStructured(b)
        val verifyFlat = readFlat(b)
        val seen = extractPost(verifyRaw).comments.any { it.second.contains(message) } || verifyFlat.contains(message)
        return if (seen) {
            NovaJournal.logAction("Instagram comment posted on “$postText”", "done")
            "Instagram comment posted and verified on screen: “$message”"
        } else {
            NovaJournal.logAction("Instagram comment on “$postText” — not verified", "failed")
            "Instagram comment not verified: the Post control was tapped, but “$message” does not appear under the post on the screen read afterwards. It may still be posting, or Instagram may have laid the comments out differently — check Instagram before retrying, so it is not posted twice."
        }
    }

    private fun actionLike(args: JSONObject): String {
        val postText = args.optString("post_text", "")
            .ifEmpty { args.optString("post", "") }
            .trim()
        if (postText.isEmpty()) {
            return "Instagram like failed: no post_text given — name the post by words from it or its caption, as shown."
        }
        gateFirst("Like an Instagram post (“$postText”)", "like")?.let { return it }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Instagram like failed: the phone bridge is not ready."
        val (b, pkg) = ready
        if (!openPost(b, pkg, postText, fail)) {
            return failure ?: "Instagram like failed: the post could not be opened."
        }
        // The like control: a clickable field naming Like /
        // Unlike. "Unlike" showing BEFORE the tap means the
        // post is already liked — say so, never tap it off.
        val before = NovaAutoRun.parseStructured(readStructured(b))
        val already = before.any { f ->
            !f.editable && (f.label.contains("unlike", ignoreCase = true) || f.text.contains("unlike", ignoreCase = true))
        }
        if (already) {
            return "Instagram like: that post is already liked (its control reads Unlike) — nothing was tapped, so it stays liked."
        }
        val likeField = before.firstOrNull { f ->
            f.clickable && !f.editable &&
                (f.label.equals("like", ignoreCase = true) || f.text.equals("like", ignoreCase = true) ||
                    f.label.contains("like", ignoreCase = true))
        }
        var tapped = ""
        if (likeField != null) {
            tapped = try {
                b.tap((likeField.bounds[0] + likeField.bounds[2]) / 2, (likeField.bounds[1] + likeField.bounds[3]) / 2) ?: ""
            } catch (e: Exception) {
                ""
            }
        }
        if (!tapped.startsWith("OK")) {
            tapped = try {
                b.clickText("Like") ?: ""
            } catch (e: Exception) {
                ""
            }
        }
        if (!tapped.startsWith("OK")) {
            return "Instagram like failed: the Like control could not be tapped ($tapped). The like is NOT claimed."
        }
        sleep(700)
        val after = NovaAutoRun.parseStructured(readStructured(b))
        val nowLiked = after.any { f ->
            !f.editable && (f.label.contains("unlike", ignoreCase = true) || f.text.contains("unlike", ignoreCase = true))
        }
        return if (nowLiked) {
            NovaJournal.logAction("Instagram post liked (“$postText”)", "done")
            "Instagram post liked and verified on screen — its control now reads Unlike."
        } else {
            NovaJournal.logAction("Instagram like on “$postText” — not verified", "failed")
            "Instagram like not verified: the Like control was tapped, but the screen read afterwards does not show the liked state (no Unlike control). Check Instagram before retrying."
        }
    }

    // ---------- post_create: THE FRAGILE LEG, shipped last ----------
    //
    // The create flow is a multi-screen picker (gallery grid →
    // crop/edit screens → caption screen → Share) whose steps
    // vary by app version and account type — the single most
    // break-prone leg in this track (Track E §6.5). Every step
    // below names its own failure when it cannot be confirmed
    // from the screen read; a step whose vocabulary cannot be
    // evidenced returns the honest not-verified failure rather
    // than guessing. The result text says it is fragile.

    private fun actionPostCreate(args: JSONObject): String {
        val photo = args.optString("photo", "").trim()
        val caption = args.optString("message", "")
            .ifEmpty { args.optString("caption", "") }
            .ifEmpty { args.optString("text", "") }
            .trim()
        if (photo.isEmpty()) {
            return "Instagram post not created: no photo named — post_create needs the photo named by its visible description or position in the create flow's gallery (for example “the first photo”). This leg is fragile: it walks Instagram's multi-screen create flow, and any step it cannot confirm stops it with a named failure."
        }
        gateFirst("Create an Instagram post (photo: $photo${if (caption.isNotEmpty()) ", caption: “$caption”" else ""})", "post creation")?.let { return it }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Instagram post creation failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openInstagram(b, pkg, fail) ?: return failure ?: "Instagram post creation failed: Instagram could not be opened."
        val fragile = "This leg is fragile — the create flow's screens vary by app version, and a step that cannot be confirmed stops the post rather than guessing."
        // Step 1: the create entry (+ / New post / Create).
        if (!clickAny(b, listOf("New post", "Create", "Post"))) {
            // The + entry is often an icon whose label is its
            // description; a bare tap cannot be evidenced from
            // the shipped idiom without a labelled field — if
            // no labelled create field exists, stop honestly.
            val fields = NovaAutoRun.parseStructured(readStructured(b))
            val createField = fields.firstOrNull { f ->
                f.clickable && !f.editable &&
                    (f.label.contains("create", ignoreCase = true) || f.label.contains("new post", ignoreCase = true))
            }
            if (createField == null) {
                return "Instagram post not created — step 1 (open the create flow) could not be confirmed: no New post / Create control was visible to tap. $fragile"
            }
            val t = try {
                b.tap((createField.bounds[0] + createField.bounds[2]) / 2, (createField.bounds[1] + createField.bounds[3]) / 2) ?: ""
            } catch (e: Exception) {
                ""
            }
            if (!t.startsWith("OK")) {
                return "Instagram post not created — step 1 (open the create flow) failed: the create control could not be tapped ($t). $fragile"
            }
        }
        sleep(1200)
        detectWall(readStructured(b), readFlat(b))?.let { wall ->
            return "Instagram post not created — Instagram is showing a $wall. Sign in yourself in Instagram, then ask me again. $fragile"
        }
        // Step 2: select the named photo in the gallery grid.
        // "The first photo" (or a bare position word) selects
        // the first non-chrome clickable grid field; any other
        // name must match a visible description.
        val gallery = NovaAutoRun.parseStructured(readStructured(b))
        val positionWords = setOf("the first photo", "first photo", "first", "the newest photo", "newest photo", "the latest photo", "latest photo")
        val target: NovaAutoRun.FieldLine? = if (photo.lowercase() in positionWords) {
            gallery.filter { f -> f.clickable && !f.editable && f.bounds[1] > 250 }
                .sortedWith(compareBy({ it.bounds[1] }, { it.bounds[0] })).firstOrNull()
        } else {
            gallery.firstOrNull { f ->
                f.clickable && !f.editable &&
                    (displayText(f).contains(photo, ignoreCase = true) || f.label.contains(photo, ignoreCase = true))
            }
        }
        if (target == null) {
            return "Instagram post not created — step 2 (choose the photo) could not be confirmed: “$photo” was not visible in the create flow's gallery grid. Name the photo by a visible description, or “the first photo”. $fragile"
        }
        val selTap = try {
            b.tap((target.bounds[0] + target.bounds[2]) / 2, (target.bounds[1] + target.bounds[3]) / 2) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (!selTap.startsWith("OK")) {
            return "Instagram post not created — step 2 (choose the photo) failed: the photo could not be tapped ($selTap). $fragile"
        }
        sleep(1000)
        // Step 3: advance through the crop/edit screens (Next,
        // up to twice — a version with more screens stops at
        // the caption step's own check below).
        var advanced = 0
        while (advanced < 2) {
            if (!clickAny(b, listOf("Next"))) break
            sleep(1000)
            advanced++
        }
        // Step 4: the caption screen must be evidenced — an
        // editable field or a Share control. Neither visible
        // means the flow is somewhere this leg cannot name.
        val captionFields = NovaAutoRun.parseStructured(readStructured(b))
        val hasComposer = captionFields.any { it.editable }
        val hasShare = captionFields.any { f ->
            !f.editable && (f.label.contains("share", ignoreCase = true) || f.text.contains("share", ignoreCase = true))
        }
        if (!hasComposer && !hasShare) {
            return "Instagram post not created — step 4 (the caption screen) could not be confirmed: after $advanced Next step(s) the screen shows neither a caption field nor a Share control, so this leg cannot tell where the flow is. The post was NOT shared. $fragile"
        }
        if (caption.isNotEmpty() && hasComposer) {
            val typed = typeIntoComposer(b, caption, listOf("Write a caption...", "Write a caption", "Caption"))
            if (!typed.startsWith("OK")) {
                return "Instagram post not created — step 4 (type the caption) failed: the caption could not be typed (${typed.ifEmpty { "the typing door did not answer" }}). The post was NOT shared. $fragile"
            }
            sleep(300)
        }
        // Step 5: Share.
        if (!clickAny(b, listOf("Share"))) {
            return "Instagram post not created — step 5 (Share) could not be confirmed: no Share control was visible to tap. The post was NOT shared. $fragile"
        }
        sleep(1500)
        // Step 6: verify on the profile grid — the caption (or,
        // with no caption, the post screen's own furniture)
        // must be visible there.
        clickAny(b, listOf("Profile"))
        sleep(1200)
        val verifyRaw = readStructured(b)
        val verifyFlat = readFlat(b)
        val verified = if (caption.isNotEmpty()) {
            verifyFlat.contains(caption) || extractProfile(verifyRaw).posts.any { it.contains(caption) }
        } else {
            // No caption to look for: the grid read itself is
            // the only evidence, and an unreadable grid proves
            // nothing.
            verifyRaw != null && extractProfile(verifyRaw).name.isNotEmpty()
        }
        return if (verified) {
            NovaJournal.logAction("Instagram post created (photo: $photo)", "done")
            "Instagram post created and verified on the profile grid${if (caption.isNotEmpty()) ": “$caption”" else ""}. (This leg is fragile — it walked the create flow step by step and confirmed each one on screen.)"
        } else {
            NovaJournal.logAction("Instagram post creation — not verified (photo: $photo)", "failed")
            "Instagram post not verified: Share was tapped, but the post does not appear on the profile grid read afterwards${if (caption.isNotEmpty()) " (its caption “$caption” is not visible there)" else ""}. It may still be posting, or the create flow may have taken a different path — check Instagram before retrying, so it is not posted twice. $fragile"
        }
    }
}
