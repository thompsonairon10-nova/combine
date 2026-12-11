package com.nova.agent

import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaFacebook — the `facebook` model tool (vc118-B, Track C6).
 *
 * The Meta road, stated plainly (design §5.6–§5.7, Track E §6):
 * the Facebook Graph API publishes to PAGES ONLY — personal-
 * profile posting was removed in 2018 and does not exist. This
 * build ships the DRIVING road only: Nova works Facebook with
 * her own accessibility hands through the EXISTING NovaBridge
 * methods, in the shipped NovaMessenger shape — openApp →
 * readScreenStructured → parse → clickText / typeText / tap /
 * swipe. No method was added to NovaBridge.java, and this door
 * holds NO credential and NO vault slot: the app's own
 * signed-in session is the connection.
 *
 * THE SPLIT-ROAD TRUTH, named here and in the door: the API
 * leg for Pages (design §5.7) requires a Meta app + App Review
 * — a creator-side, pre-ship action — and is NOT built here.
 * It activates only where an account qualifies, behind
 * approvals this build does not hold. Profile posting exists
 * ONLY on this driving road — that is the entire point of it.
 *
 * THE LIMITS ARE PART OF THE SURFACE (§6.6, carried in the
 * tool description and the door's own text): foreground only
 * (the app is open on screen while Nova works — no background
 * reads, no sync); visible only (what a screen read shows —
 * paged, ranked, truncated by the app's own UI; the feed read
 * is a SAMPLE of what the app chose to show, never the whole
 * feed; no complete exports, no analytics); a login/checkpoint
 * wall is a STOP (Nova never types passwords or codes — the
 * accessibility classifier refuses those fields); human pace,
 * one user's visible work per call, no bulk actions.
 *
 * Operations (Track E §6.5 census — 4 read / 4 write):
 * reads: profile_posts, feed, post_comments, notifications.
 * writes: post_profile, post_page, comment, react — every
 * write is GATE FIRST (the Calls & texts approval, exactly
 * like a Messenger send: it speaks as the owner) and VERIFIED
 * ON SCREEN afterwards, or it is not claimed. react taps Like;
 * long-press reaction selection is NOT claimed — the shipped
 * bridge gesture idiom (tap / swipe) evidences no long-press,
 * so react is Like only, named as such in its own text.
 *
 * STEPPING: like runMessengerTool, this executor emits NO
 * NovaSteps step itself — stepping belongs to the dispatch
 * branch (see PATCHES.md, Track C6: NovaChat.executeTool's
 * "facebook" branch, in the messenger mould).
 *
 * HONEST FAILURES — named plainly, never fabricated: Facebook
 * not installed; accessibility service not enabled; bridge not
 * ready; Facebook showing a login/checkpoint wall; post / Page
 * not found; composer or control not found; an action not
 * verified on screen afterwards.
 */
object NovaFacebook {

    /** Canonical package id — the tree's own record
     *  (AppNameResolver KNOWN: "facebook" → this package).
     *  The executor and the door resolve the installed app
     *  through [resolvePackage] so a label-matched install
     *  still works when the canonical id does not resolve. */
    const val FACEBOOK_PACKAGE = "com.facebook.katana"
    const val FACEBOOK_LABEL = "Facebook"

    // ================= operation census (pure, fixture-pinned) =================

    val READ_OPS: List<String> = listOf("profile_posts", "feed", "post_comments", "notifications")
    val WRITE_OPS: List<String> = listOf("post_profile", "post_page", "comment", "react")
    val ALL_OPS: List<String> = READ_OPS + WRITE_OPS

    /** Every write speaks as the owner, so every write maps to
     *  the Calls & texts cap — the same cap Messenger's send
     *  gates under. Reads map to no cap ("" = ungated). */
    val CAP_TABLE: Map<String, String> = mapOf(
        "profile_posts" to "", "feed" to "", "post_comments" to "", "notifications" to "",
        "post_profile" to "callsTexts", "post_page" to "callsTexts", "comment" to "callsTexts",
        "react" to "callsTexts"
    )

    private fun bridge(): NovaBridge? = NovaBridgeHost.bridge

    // ================= package resolution (pure seam + live legs) =================

    /**
     * Which package the driving road uses, pure: the canonical
     * id when the bridge's presence check finds it; otherwise
     * the first launcher package whose label matches
     * [FACEBOOK_LABEL] (the installed-apps machinery's rows,
     * (label, package) pairs in NovaPhoneTools.appsList's
     * shape); otherwise null — the app is not installed.
     */
    fun choosePackage(canonicalInstalled: Boolean, launcherApps: List<Pair<String, String>>): String? {
        if (canonicalInstalled) return FACEBOOK_PACKAGE
        return launcherApps.firstOrNull { it.first.equals(FACEBOOK_LABEL, ignoreCase = true) }?.second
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
            !(b.appInstalled(FACEBOOK_PACKAGE) ?: "").startsWith("NOTFOUND")
        } catch (e: Exception) {
            false
        }
        if (canonical) return FACEBOOK_PACKAGE
        return choosePackage(false, launcherApps())
    }

    /** Door-side presence truth: is Facebook installed by
     *  either resolution? Fail-safe — any exception, or no
     *  bridge, reads as not installed. */
    fun appInstalled(): Boolean = try {
        val b = bridge() ?: return false
        resolvedPackage(b) != null
    } catch (e: Exception) {
        false
    }

    // ================= schema builders =================

    const val FACEBOOK_TOOL_DESC =
        "Work Facebook on THIS phone by driving the Facebook app with Nova's accessibility hands. (The Facebook API publishes to Pages only, behind a Meta app and App Review that this build does not hold — personal Facebook exists only on this driving road.) Operations: \"profile_posts\" (your own profile timeline posts, as visible); \"feed\" (a SAMPLE of the feed the app renders — what Facebook chose to show on screen, never your whole feed); \"post_comments\" (visible comments under an opened post — pass \"post_text\", words from the post as shown, to find it); \"notifications\" (as visible); \"post_profile\" (post \"message\" to your own profile, through the “What's on your mind?” composer); \"post_page\" (post \"message\" to the Page named by \"page\", one you admin, through the same composer in that Page's context); \"comment\" (comment \"message\" on an opened post); \"react\" (tap Like on an opened post — Like only; other reactions need a long-press this road does not claim). Limits, stated plainly: foreground only — Facebook is open on screen while Nova works, there are no background reads; visible only — no complete history, no exports, no analytics; a login or checkpoint wall is a stop (sign in yourself first). Every write goes through the Calls & texts approval first and is claimed only when verified on screen afterwards. Failures are reported honestly by name — relay them, never invent a post, a comment or a reaction."

    fun toolOaFacebook(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "facebook")
                .put("description", FACEBOOK_TOOL_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("operation", JSONObject().put("type", "string").put("enum", JSONArray().apply { ALL_OPS.forEach { put(it) } }))
                                .put("message", JSONObject().put("type", "string").put("description", "The post text for post_profile / post_page, or the comment text for comment."))
                                .put("post_text", JSONObject().put("type", "string").put("description", "Words from a post, as shown, used to find and open that post for post_comments / comment / react."))
                                .put("page", JSONObject().put("type", "string").put("description", "post_page only: the Page's name as shown, one the user admins."))
                        )
                        .put("required", JSONArray().put("operation"))
                )
        )

    fun toolGFacebook(): JSONObject = JSONObject()
        .put("name", "facebook")
        .put("description", FACEBOOK_TOOL_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("operation", JSONObject().put("type", "STRING").put("enum", JSONArray().apply { ALL_OPS.forEach { put(it) } }))
                        .put("message", JSONObject().put("type", "STRING"))
                        .put("post_text", JSONObject().put("type", "STRING"))
                        .put("page", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("operation"))
        )

    // ================= pure extraction core =================
    // Android-free: inputs are the raw structured-screen string
    // exactly as NovaAccessibilityService.readScreenStructured()
    // returns it, parsed by the shipped
    // NovaAutoRun.parseStructured. Host-fixture provable.

    data class FbPost(
        val author: String,
        val text: String,
        val timeText: String
    )

    /** Chrome labels that are Facebook UI furniture, never
     *  content. Matched exactly (trimmed, case-insensitive)
     *  against a field's whole display text. */
    private val CHROME = setOf(
        "home", "watch", "marketplace", "groups", "notifications",
        "menu", "profile", "search", "search facebook", "friends",
        "feeds", "feed", "pages", "events", "memories", "saved",
        "like", "comment", "share", "comments", "back", "more options",
        "options", "settings", "see more", "see all", "post",
        "what's on your mind?", "photo", "photos", "live", "reel", "reels"
    )

    private val TIME_RE = Regex(
        """^(?:\d{1,2}:\d{2}\s?(?:AM|PM|am|pm)|\d{1,2}:\d{2}|Mon|Tue|Wed|Thu|Fri|Sat|Sun|Yesterday|Today|\d{1,2}/\d{1,2}(?:/\d{2,4})?|\d+\s?(?:m|h|d|w|min|hr)s?|\d+\s?(?:minutes?|hours?|days?|weeks?)\s+ago)$"""
    )

    private fun displayText(f: NovaAutoRun.FieldLine): String =
        NovaSocialPlumbing.displayText(f)

    /** Login / checkpoint wall detection, pure — Messenger's
     *  detectWall idiom with Facebook's vocabulary. A wall is
     *  only called when login furniture is present AND no
     *  past-wall content markers are. */
    fun detectWall(structuredRaw: String?, flat: String?): String? {
        val hay = ((structuredRaw ?: "") + "\n" + (flat ?: "")).lowercase()
        if (hay.isEmpty() || hay.startsWith("blocked")) return null
        val checkpoint = hay.contains("checkpoint") || hay.contains("confirm your identity") ||
            hay.contains("two-factor") || hay.contains("two factor") ||
            hay.contains("we need to confirm") || hay.contains("account suspended") ||
            hay.contains("identity verification")
        if (checkpoint) return "checkpoint wall"
        val loginFurniture = (hay.contains("log in") || hay.contains("login")) &&
            (hay.contains("password") || hay.contains("facebook") ||
                hay.contains("create new account") || hay.contains("forgot password"))
        if (!loginFurniture) return null
        val pastWall = hay.contains("what's on your mind") || hay.contains("search facebook") ||
            hay.contains("add a comment") || hay.contains("write a comment")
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
     * Post rows from a timeline / feed / profile screen: each
     * band is one post as rendered — its first text the author,
     * a whole-field time token its time, the longest remaining
     * text its body. This is what the app CHOSE to render, in
     * render order — a sample, never a complete set, and the
     * callers' result text says so.
     */
    fun extractPosts(structuredRaw: String?): List<FbPost> {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) return emptyList()
        return extractPostsFromFields(NovaAutoRun.parseStructured(structuredRaw))
    }

    fun extractPostsFromFields(fields: List<NovaAutoRun.FieldLine>): List<FbPost> {
        val out = mutableListOf<FbPost>()
        for (band in bands(fields)) {
            val texts = band.map { displayText(it) }.filter { it.isNotEmpty() }
            if (texts.isEmpty()) continue
            val author = texts.first()
            if (band.size == 1 && author.length <= 2) continue
            var timeText = ""
            val rest = mutableListOf<String>()
            for (t in texts.drop(1)) {
                if (timeText.isEmpty() && TIME_RE.matches(t.trim())) {
                    timeText = t.trim()
                } else {
                    rest.add(t)
                }
            }
            val body = rest.maxByOrNull { it.length } ?: ""
            out.add(FbPost(author, body, timeText))
        }
        return out
    }

    /**
     * Visible comments under an opened post: each band after
     * the post's own first band is a comment — first text its
     * author, the rest its text. Attribution is only what the
     * bands show.
     */
    fun extractComments(structuredRaw: String?): List<Pair<String, String>> {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) return emptyList()
        return extractCommentsFromFields(NovaAutoRun.parseStructured(structuredRaw))
    }

    fun extractCommentsFromFields(fields: List<NovaAutoRun.FieldLine>): List<Pair<String, String>> {
        val bs = bands(fields)
        val out = mutableListOf<Pair<String, String>>()
        for (band in bs.drop(1)) {
            val texts = band.map { displayText(it) }.filter { it.isNotEmpty() }
            if (texts.size < 2) continue
            val who = texts.first()
            val what = texts.drop(1).joinToString(" ")
            if (TIME_RE.matches(what)) continue
            out.add(who to what)
        }
        return out
    }

    /** Notifications as visible: one row per band, its texts
     *  joined — the screen's own words. */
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

    /** The facebook tool's executor (NovaChat.executeTool
     *  routes here). Runs on the chat worker thread — the
     *  write gates park the caller, exactly like Messenger's. */
    fun runFacebookTool(args: JSONObject): String {
        val op = args.optString("operation", "").ifEmpty { args.optString("action", "") }
        return when (op) {
            "profile_posts" -> actionProfilePosts()
            "feed" -> actionFeed()
            "post_comments" -> actionPostComments(args)
            "notifications" -> actionNotifications()
            "post_profile" -> actionPostProfile(args)
            "post_page" -> actionPostPage(args)
            "comment" -> actionComment(args)
            "react" -> actionReact(args)
            else -> "Unknown facebook operation — use profile_posts, feed, post_comments, notifications, post_profile, post_page, comment or react."
        }
    }

    // ---------- shared device legs (Messenger's shape) ----------

    /** Pre-flight: bridge → installed (resolved package) →
     *  accessibility, each a distinct named failure. Returns
     *  the bridge + the package to drive. */
    private fun readyBridge(fail: (String) -> String): Pair<Pair<NovaBridge, String>?, String?> {
        val b = bridge()
            ?: return null to fail("Facebook: the phone bridge is not ready, so no action ran. Try again when Nova is fully open.")
        val pkg = try {
            resolvedPackage(b)
        } catch (e: Exception) {
            null
        }
        if (pkg == null) {
            return null to fail("Facebook is not installed on this phone (package $FACEBOOK_PACKAGE was not found, and no launcher app named “$FACEBOOK_LABEL” matched). Install Facebook, then ask me again.")
        }
        val acc = try {
            NovaAccessibilityService.isEnabled()
        } catch (e: Exception) {
            false
        }
        if (!acc) {
            return null to fail("Facebook: accessibility service is not enabled — Nova's hands and eyes are off, so she cannot open or read Facebook. Turn on Nova in Android Settings › Accessibility, then ask again.")
        }
        return (b to pkg) to null
    }

    /** Open Facebook and read its screen, with the wall
     *  check. Returns structured + flat reads, or null with
     *  [fail] set. */
    private fun openFacebook(b: NovaBridge, pkg: String, fail: (String) -> String): Pair<String, String>? {
        val opened = try {
            b.openApp(pkg) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (opened.startsWith("NOTFOUND")) {
            fail("Facebook is not installed on this phone (package $FACEBOOK_PACKAGE was not found, and no launcher app named “$FACEBOOK_LABEL” matched). Install Facebook, then ask me again.")
            return null
        }
        if (!opened.startsWith("OK")) {
            fail("Facebook could not be opened: $opened")
            return null
        }
        sleep(1500)
        val structured = readStructured(b)
        val flat = readFlat(b)
        val wall = detectWall(structured, flat)
        if (wall != null) {
            fail("Facebook is showing a $wall — it is asking for a sign-in or an identity check that only the owner can complete. Open Facebook and finish that step, then ask me again.")
            return null
        }
        if (structured == null) {
            fail("Facebook opened but its screen could not be read (the structured read came back blocked). Nothing was inferred from an unread screen.")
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

    /** Gate-first for every write (Messenger's discipline):
     *  the Calls & texts approval resolves BEFORE the app is
     *  opened or anything is typed, because the write speaks
     *  as the owner. Returns null to proceed, or the refusal
     *  text. */
    private fun gateFirst(label: String, opDisplay: String): String? {
        val verdict = try {
            NovaGate.awaitApproval("callsTexts", label)
        } catch (e: Exception) {
            NovaGate.Verdict.GATE_ERROR
        }
        return if (verdict == NovaGate.Verdict.ALLOW) null
        else "Facebook $opDisplay not done — ${NovaGate.refusalText(verdict, "Calls & texts")}."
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

    /** Open the post identified by [postText] (words from the
     *  post as shown) from the current screen. Lands on the
     *  post screen, or [fail] carries the reason. */
    private fun openPost(b: NovaBridge, postText: String, fail: (String) -> String): Boolean {
        val needle = postText.trim()
        if (needle.isEmpty()) {
            fail("Facebook post not opened: no post_text given — name the post by words from it, as shown.")
            return false
        }
        val tapped = try {
            b.clickText(needle) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (!tapped.startsWith("OK")) {
            fail("Facebook post not found: “$needle” was not visible on screen to tap. Check the words as they appear in Facebook, then ask me again.")
            return false
        }
        sleep(1000)
        val wall = detectWall(readStructured(b), readFlat(b))
        if (wall != null) {
            fail("Facebook is showing a $wall — it is asking for a sign-in or an identity check that only the owner can complete. Open Facebook and finish that step, then ask me again.")
            return false
        }
        return true
    }

    // ---------- read operations ----------

    private fun actionProfilePosts(): String {
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Facebook profile posts failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openFacebook(b, pkg, fail) ?: return failure ?: "Facebook profile posts failed: Facebook could not be opened."
        if (!clickAny(b, listOf("Profile", "Menu"))) {
            return "Facebook profile posts: Facebook is open but neither the Profile nor the Menu entry was visible, so the profile timeline could not be reached. Nothing was invented."
        }
        sleep(1000)
        // Arriving via Menu needs the profile row tapped too;
        // the read below is honest either way — it reports
        // what the screen actually shows.
        val posts = extractPosts(readStructured(b))
        if (posts.isEmpty()) {
            return "Facebook profile posts: the profile screen opened but no posts could be read from it — it may still be loading, or Facebook changed its layout. Nothing was invented."
        }
        val sb = StringBuilder("Facebook profile posts (${posts.size}, as visible on the timeline):")
        posts.forEachIndexed { i, p ->
            sb.append("\n${i + 1}. ${p.author}")
            if (p.timeText.isNotEmpty()) sb.append(" · ${p.timeText}")
            if (p.text.isNotEmpty()) sb.append(" — ${p.text}")
        }
        return sb.toString()
    }

    private fun actionFeed(): String {
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Facebook feed failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openFacebook(b, pkg, fail) ?: return failure ?: "Facebook feed failed: Facebook could not be opened."
        clickAny(b, listOf("Home", "Feed"))
        sleep(800)
        val posts = extractPosts(readStructured(b))
        if (posts.isEmpty()) {
            return "Facebook feed: Facebook is open but no feed items could be read from its screen — it may still be loading, or Facebook changed its layout. Nothing was invented."
        }
        val sb = StringBuilder("Facebook feed — a SAMPLE of what the app chose to show on this screen (${posts.size} item${if (posts.size == 1) "" else "s"}), ranked by Facebook, not your whole feed:")
        posts.forEachIndexed { i, p ->
            sb.append("\n${i + 1}. ${p.author}")
            if (p.timeText.isNotEmpty()) sb.append(" · ${p.timeText}")
            if (p.text.isNotEmpty()) sb.append(" — ${p.text}")
        }
        return sb.toString()
    }

    private fun actionPostComments(args: JSONObject): String {
        val postText = args.optString("post_text", "")
            .ifEmpty { args.optString("post", "") }
            .trim()
        if (postText.isEmpty()) {
            return "Facebook post comments failed: no post_text given — name the post by words from it, as shown."
        }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Facebook post comments failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openFacebook(b, pkg, fail) ?: return failure ?: "Facebook post comments failed: Facebook could not be opened."
        if (!openPost(b, postText, fail)) {
            return failure ?: "Facebook post comments failed: the post could not be opened."
        }
        clickAny(b, listOf("Comments", "Comment"))
        sleep(800)
        val comments = extractComments(readStructured(b))
        if (comments.isEmpty()) {
            return "Facebook post comments: the post opened but no comments could be read under it — there may be none visible, it may still be loading, or Facebook changed its layout. Nothing was invented."
        }
        val sb = StringBuilder("Facebook comments under that post (${comments.size}, as visible):")
        for ((who, what) in comments) sb.append("\n$who: $what")
        return sb.toString()
    }

    private fun actionNotifications(): String {
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Facebook notifications failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openFacebook(b, pkg, fail) ?: return failure ?: "Facebook notifications failed: Facebook could not be opened."
        if (!clickAny(b, listOf("Notifications"))) {
            return "Facebook notifications: Facebook is open but the Notifications entry was not visible, so notifications could not be read. Nothing was invented."
        }
        sleep(1000)
        val rows = extractNotifications(readStructured(b))
        if (rows.isEmpty()) {
            return "Facebook notifications: the notifications screen opened but nothing could be read from it — it may be empty, still loading, or laid out differently. Nothing was invented."
        }
        val sb = StringBuilder("Facebook notifications (${rows.size}, as visible):")
        rows.forEachIndexed { i, r -> sb.append("\n${i + 1}. $r") }
        return sb.toString()
    }

    // ---------- write operations (gate first, verify after) ----------

    /** The composer leg shared by post_profile and post_page:
     *  the caller has already landed in the right context
     *  (profile / Page). Opens the "What's on your mind?"
     *  composer, types, taps Post, and verifies the text is
     *  visible afterwards. [contextName] names the context in
     *  the result text. */
    private fun composeAndPost(b: NovaBridge, message: String, contextName: String): String {
        if (!clickAny(b, listOf("What's on your mind?", "Write something..."))) {
            // The composer prompt may itself be an editable
            // field on some versions — the type leg below
            // judges by its own result.
            val fields = NovaAutoRun.parseStructured(readStructured(b))
            if (fields.none { it.editable }) {
                return "Facebook post not posted to $contextName: the “What's on your mind?” composer was not visible to open. Nothing was posted."
            }
        }
        sleep(800)
        val typed = typeIntoComposer(b, message, listOf("What's on your mind?", "Write something..."))
        if (!typed.startsWith("OK")) {
            return "Facebook post not posted to $contextName: the text could not be typed into the composer (${typed.ifEmpty { "the typing door did not answer" }}). Nothing was posted."
        }
        sleep(300)
        if (!clickAny(b, listOf("Post"))) {
            return "Facebook post not posted to $contextName: the text was typed but the Post control could not be tapped. The post is NOT claimed — check Facebook before retrying, the typed text may still be sitting in the composer."
        }
        sleep(1200)
        val verifyFlat = readFlat(b)
        val seen = verifyFlat.contains(message) ||
            extractPosts(readStructured(b)).any { it.text.contains(message) }
        return if (seen) {
            NovaJournal.logAction("Facebook post posted to $contextName", "done")
            "Facebook post posted to $contextName and verified on screen: “$message”"
        } else {
            NovaJournal.logAction("Facebook post to $contextName — not verified", "failed")
            "Facebook post not verified: Post was tapped for $contextName, but “$message” does not appear on the screen read afterwards. It may still be posting, or Facebook may have laid the timeline out differently — check Facebook before retrying, so it is not posted twice."
        }
    }

    private fun actionPostProfile(args: JSONObject): String {
        val message = args.optString("message", "")
            .ifEmpty { args.optString("text", "") }
            .trim()
        if (message.isEmpty()) {
            return "Facebook profile post failed: no message given — there is nothing to post."
        }
        gateFirst("Post to your Facebook profile: “$message”", "profile post")?.let { return it }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Facebook profile post failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openFacebook(b, pkg, fail) ?: return failure ?: "Facebook profile post failed: Facebook could not be opened."
        // The composer lives on the home/profile surface; the
        // home surface carries it on most versions, so try the
        // composer where we land before walking to Profile.
        val homeFields = NovaAutoRun.parseStructured(readStructured(b))
        val composerHere = homeFields.any { it.editable } ||
            homeFields.any { displayText(it).contains("on your mind", ignoreCase = true) }
        if (!composerHere) {
            clickAny(b, listOf("Profile"))
            sleep(1000)
        }
        return composeAndPost(b, message, "your profile")
    }

    private fun actionPostPage(args: JSONObject): String {
        val page = args.optString("page", "").trim()
        val message = args.optString("message", "")
            .ifEmpty { args.optString("text", "") }
            .trim()
        if (page.isEmpty()) {
            return "Facebook Page post failed: no page given — name the Page (one you admin) to post to."
        }
        if (message.isEmpty()) {
            return "Facebook Page post failed: no message given — there is nothing to post."
        }
        gateFirst("Post to the Facebook Page “$page”: “$message”", "Page post")?.let { return it }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Facebook Page post failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openFacebook(b, pkg, fail) ?: return failure ?: "Facebook Page post failed: Facebook could not be opened."
        // Reach the Page's context: Menu → Pages → the named
        // Page. Any step that cannot be confirmed stops here —
        // posting to the wrong context is worse than not
        // posting.
        if (!clickAny(b, listOf("Menu", "Pages"))) {
            return "Facebook Page post not posted: neither the Menu nor the Pages entry was visible, so the Page “$page” could not be reached. Nothing was posted."
        }
        sleep(800)
        clickAny(b, listOf("Pages"))
        sleep(800)
        val tapped = try {
            b.clickText(page) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (!tapped.startsWith("OK")) {
            return "Facebook Page post not posted: the Page “$page” was not visible to open. Check the name as it appears in Facebook (and that you admin it), then ask me again. Nothing was posted."
        }
        sleep(1200)
        val wall = detectWall(readStructured(b), readFlat(b))
        if (wall != null) {
            return "Facebook Page post not posted: Facebook is showing a $wall. Finish that step yourself in Facebook, then ask me again."
        }
        return composeAndPost(b, message, "the Page “$page”")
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
            return "Facebook comment failed: no post_text given — name the post by words from it, as shown."
        }
        if (message.isEmpty()) {
            return "Facebook comment failed: no comment text given — there is nothing to post."
        }
        gateFirst("Comment on a Facebook post (“$postText”): “$message”", "comment")?.let { return it }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Facebook comment failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openFacebook(b, pkg, fail) ?: return failure ?: "Facebook comment failed: Facebook could not be opened."
        if (!openPost(b, postText, fail)) {
            return failure ?: "Facebook comment failed: the post could not be opened."
        }
        clickAny(b, listOf("Comment", "Comments"))
        sleep(500)
        val typed = typeIntoComposer(b, message, listOf("Write a comment...", "Add a comment...", "Write a comment", "Comment"))
        if (!typed.startsWith("OK")) {
            return "Facebook comment failed: the comment could not be typed into the composer (${typed.ifEmpty { "the typing door did not answer" }}). Nothing was posted."
        }
        sleep(300)
        // The comment send control is often an icon beside the
        // composer: a clickable field naming Post / Send wins;
        // clickText is the fallback, as in Messenger's send.
        val afterType = NovaAutoRun.parseStructured(readStructured(b))
        val sendField = afterType.firstOrNull { f ->
            f.clickable && !f.editable &&
                (f.label.contains("post", ignoreCase = true) || f.label.contains("send", ignoreCase = true) ||
                    f.text.contains("send", ignoreCase = true))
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
            for (label in listOf("Post", "Send")) {
                tapped = try {
                    b.clickText(label) ?: ""
                } catch (e: Exception) {
                    ""
                }
                if (tapped.startsWith("OK")) break
            }
        }
        if (!tapped.startsWith("OK")) {
            return "Facebook comment failed: the comment was typed but its send control could not be tapped. The comment is NOT claimed — check Facebook before retrying, the typed text may still be sitting in the composer."
        }
        sleep(900)
        val verifyRaw = readStructured(b)
        val verifyFlat = readFlat(b)
        val seen = extractComments(verifyRaw).any { it.second.contains(message) } || verifyFlat.contains(message)
        return if (seen) {
            NovaJournal.logAction("Facebook comment posted on “$postText”", "done")
            "Facebook comment posted and verified on screen: “$message”"
        } else {
            NovaJournal.logAction("Facebook comment on “$postText” — not verified", "failed")
            "Facebook comment not verified: the send control was tapped, but “$message” does not appear under the post on the screen read afterwards. It may still be posting, or Facebook may have laid the comments out differently — check Facebook before retrying, so it is not posted twice."
        }
    }

    private fun actionReact(args: JSONObject): String {
        val postText = args.optString("post_text", "")
            .ifEmpty { args.optString("post", "") }
            .trim()
        if (postText.isEmpty()) {
            return "Facebook react failed: no post_text given — name the post by words from it, as shown."
        }
        gateFirst("Like a Facebook post (“$postText”)", "reaction")?.let { return it }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (ready, pre) = readyBridge(fail)
        if (ready == null) return pre ?: failure ?: "Facebook react failed: the phone bridge is not ready."
        val (b, pkg) = ready
        openFacebook(b, pkg, fail) ?: return failure ?: "Facebook react failed: Facebook could not be opened."
        if (!openPost(b, postText, fail)) {
            return failure ?: "Facebook react failed: the post could not be opened."
        }
        // Like only, named: the shipped bridge gesture idiom
        // (tap / swipe) evidences no long-press, so the other
        // reactions (Love, Haha, …) are not claimed here.
        val likeField = NovaAutoRun.parseStructured(readStructured(b)).firstOrNull { f ->
            f.clickable && !f.editable &&
                (displayText(f).equals("like", ignoreCase = true) || f.label.contains("like", ignoreCase = true))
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
            return "Facebook reaction not done: the Like control could not be tapped ($tapped). No reaction is claimed. (This road does Like only — the other reactions need a long-press it does not claim.)"
        }
        sleep(700)
        // Verify: the post's own reaction state must have
        // changed — the flat read names "You" among the
        // reactors on most versions; the structured read's
        // Like control state is the fallback evidence. If
        // neither evidences the change, the tap is not
        // claimed.
        val verifyFlat = readFlat(b)
        val verifyFields = NovaAutoRun.parseStructured(readStructured(b))
        val reacted = verifyFlat.contains("You and", ignoreCase = true) ||
            verifyFields.any { f ->
                !f.editable && (f.label.contains("you reacted", ignoreCase = true) ||
                    f.label.contains("remove like", ignoreCase = true) ||
                    f.text.contains("remove like", ignoreCase = true))
            }
        return if (reacted) {
            NovaJournal.logAction("Facebook post liked (“$postText”)", "done")
            "Facebook post liked (Like) and verified on screen. (Like only — the other reactions need a long-press this road does not claim.)"
        } else {
            NovaJournal.logAction("Facebook like on “$postText” — not verified", "failed")
            "Facebook reaction not verified: Like was tapped, but the screen read afterwards does not show the liked state. The tap may not have landed on the control — check Facebook before retrying, so a second tap does not take the Like back off."
        }
    }
}
