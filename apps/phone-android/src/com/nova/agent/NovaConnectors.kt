package com.nova.agent

import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * NovaConnectors — the Connectors page, native: a search box,
 * Available / Connected tabs, and the connector list.
 *
 * vc94 Order 12 (owner, 2026-11-19): ALL connectors are
 * REMOVED except AgentMail — her one connection. The Gmail
 * bridge, the Google sign-in and its services (Calendar,
 * Drive, Sheets, Docs), Plaid, the GitHub token door, the
 * brain-provider key tiles (the brain keys themselves live
 * in Brain & keys and are untouched), the device-permission
 * tiles (the phone capabilities themselves are untouched),
 * and the whole no-door catalogue are gone from this file,
 * from the registry, and from their docs. What remains is
 * the page machinery and the single AgentMail tile, whose
 * door is the same NovaSettingsEmail page Settings › Email
 * dispatches to — one state, every surface.
 *
 * Statuses are computed from what is actually saved or
 * granted on this phone — never dressed up.
 */
object NovaConnectors {

    fun scrollBox(act: NovaMainActivity, box: LinearLayout): LinearLayout {
        val scroll = ScrollView(act)
        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        inner.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 12), NovaUi.dp(act, 16), NovaUi.dp(act, 16))
        scroll.addView(inner)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return inner
    }

    data class Tile(
        val id: String,
        val name: String,
        val group: String,
        val doc: String,
        val connected: (NovaMainActivity) -> Boolean,
        val status: (NovaMainActivity) -> String,
        // vc118-B (Track C0, track-d §2.1 ruling): the door's
        // ONE disconnect function, carried on the tile so the
        // registry stays the single census — the detail
        // page's Revoke section, the door page and the chat
        // card all call this same lambda, and no second
        // dispatch can drift from it. Null where the
        // connector holds no credential to revoke (the Meta
        // three: app-driving, nothing stored).
        val disconnect: ((NovaMainActivity) -> Unit)? = null
    )

    val TILES: List<Tile> = listOf(
        // vc80 (charter 11g): AgentMail — the connect door lives
        // on Settings › Email (NovaSettingsEmail); this tile's
        // state is that door's live state (key saved AND
        // verified against AgentMail), never a constant.
        // vc88: the tile reads the ONE state seam
        // (NovaSettingsEmail.doorState) like the chat card and
        // the Settings page — one state, three surfaces.
        // vc94 Order 12 held this the ONLY tile until vc118-B;
        // the eight below are NEW doors in the AgentMail
        // pattern (design §4.2), not resurrections of the
        // removed code. Group order is render order: Featured
        // (AgentMail alone), Accounts, Social. Every tile's
        // lambdas delegate to its door's seam — the tile
        // holds no truth of its own.
        Tile("agentmail", "AgentMail", "Featured", "agentmail.md", { NovaSettingsEmail.doorState() == "CONNECTED" }, { NovaSettingsEmail.statusText() }, { NovaSettingsEmail.disconnect() }),
        Tile("github", "GitHub", "Accounts", "github.md", { NovaSettingsGithub.doorState() == "CONNECTED" }, { NovaSettingsGithub.statusText() }, { NovaSettingsGithub.disconnect() }),
        Tile("plaid", "Plaid", "Accounts", "plaid.md", { NovaSettingsPlaid.doorState() == "CONNECTED" }, { NovaSettingsPlaid.statusText() }, { NovaSettingsPlaid.disconnect() }),
        Tile("spotify", "Spotify", "Accounts", "spotify.md", { NovaSettingsSpotify.doorState() == "CONNECTED" }, { NovaSettingsSpotify.statusText() }, { NovaSettingsSpotify.disconnect() }),
        Tile("dropbox", "Dropbox", "Accounts", "dropbox.md", { NovaSettingsDropbox.doorState() == "CONNECTED" }, { NovaSettingsDropbox.statusText() }, { NovaSettingsDropbox.disconnect() }),
        Tile("zoom", "Zoom", "Accounts", "zoom.md", { NovaSettingsZoom.doorState() == "CONNECTED" }, { NovaSettingsZoom.statusText() }, { NovaSettingsZoom.disconnect() }),
        Tile("instagram", "Instagram", "Social", "instagram.md", { NovaSettingsInstagram.doorState() == "CONNECTED" }, { NovaSettingsInstagram.statusText() }),
        Tile("facebook", "Facebook", "Social", "facebook.md", { NovaSettingsFacebook.doorState() == "CONNECTED" }, { NovaSettingsFacebook.statusText() }),
        Tile("messenger", "Messenger", "Social", "messenger.md", { NovaSettingsMessenger.doorState() == "CONNECTED" }, { NovaSettingsMessenger.statusText() }),
        // vc206 (Section C): ten more doors. TikTok and
        // WhatsApp are driving-first like the Meta three (no
        // credential held, disconnect null). doc = "" for
        // all ten: the asset set is frozen at the vc205
        // freeze, so no new contract docs ride; the doors'
        // own page copy carries the words instead.
        // vc210 AMENDMENT (2026-11-30, owner's order — Google
        // doors out): the Gmail / Google Calendar / Google
        // Drive tiles are REMOVED whole — door, tool,
        // commands and client surface with them. Seven of
        // the ten stand.
        Tile("youtube", "YouTube", "Social", "", { NovaSettingsYouTube.doorState() == "CONNECTED" }, { NovaSettingsYouTube.statusText() }, { NovaSettingsYouTube.disconnect() }),
        Tile("x", "X", "Social", "", { NovaSettingsX.doorState() == "CONNECTED" }, { NovaSettingsX.statusText() }, { NovaSettingsX.disconnect() }),
        Tile("tiktok", "TikTok", "Social", "", { NovaSettingsTikTok.doorState() == "CONNECTED" }, { NovaSettingsTikTok.statusText() }),
        Tile("whatsapp", "WhatsApp", "Social", "", { NovaSettingsWhatsApp.doorState() == "CONNECTED" }, { NovaSettingsWhatsApp.statusText() }),
        Tile("linkedin", "LinkedIn", "Business", "", { NovaSettingsLinkedIn.doorState() == "CONNECTED" }, { NovaSettingsLinkedIn.statusText() }, { NovaSettingsLinkedIn.disconnect() }),
        Tile("slack", "Slack", "Business", "", { NovaSettingsSlack.doorState() == "CONNECTED" }, { NovaSettingsSlack.statusText() }, { NovaSettingsSlack.disconnect() }),
        Tile("notion", "Notion", "Business", "", { NovaSettingsNotion.doorState() == "CONNECTED" }, { NovaSettingsNotion.statusText() }, { NovaSettingsNotion.disconnect() })
    )

    fun tile(id: String): Tile? = TILES.firstOrNull { it.id == id }

    // ---------- catalogue face data (F-P: the Muse-look page) ----------

    /** Plain-words descriptions — what connecting lets Nova
     *  do, worded as capability. */
    val DESCRIPTIONS: Map<String, String> = mapOf(
        "agentmail" to "Nova's own AgentMail mailbox — one key, verified live",
        "github" to "Your GitHub — repositories, issues, pull requests, gists and files, read and written as you",
        "plaid" to "Your bank accounts through your own Plaid developer account — balances and transactions; Plaid moves no money here",
        "spotify" to "Your Spotify — playback, playlists, your library and search",
        "dropbox" to "Your Dropbox — files and folders: read, written, moved and shared",
        "zoom" to "Your Zoom — meetings and cloud recordings",
        "instagram" to "Your Instagram, driven in its own app on this phone — what is visible on screen is what she can read and do",
        "facebook" to "Your Facebook — your Pages through the API where they qualify, everything personal driven in its own app",
        "messenger" to "Your Messenger, driven in its own app — conversations read, sends verified on screen",
        "youtube" to "Your YouTube — your channel and videos read, comments and ratings written as you",
        "x" to "Your X account — timeline and posts read, posts, replies, likes and follows written as you",
        "tiktok" to "TikTok driver is not shipped in this build — no live connection is available",
        "whatsapp" to "WhatsApp driver is not shipped in this build — no live connection is available",
        "linkedin" to "Your LinkedIn — your profile read and posts written to your feed as you, through your own LinkedIn app",
        "slack" to "Your Slack workspace — channels and history read, messages, replies and reactions written as you",
        "notion" to "Your Notion — the pages and databases you share with the integration, read and written as you"
    )

    /** Brand-tile colours: simple coloured tiles with the
     *  service's initial — Nova's icon language for this page.
     *  No real brand logos are fetched or embedded (F-P). */
    val TILE_COLORS: Map<String, Int> = mapOf(
        "agentmail" to android.graphics.Color.rgb(11, 110, 99),
        "github" to android.graphics.Color.rgb(36, 41, 47),
        "plaid" to android.graphics.Color.rgb(31, 41, 55),
        "spotify" to android.graphics.Color.rgb(29, 185, 84),
        "dropbox" to android.graphics.Color.rgb(0, 97, 254),
        "zoom" to android.graphics.Color.rgb(45, 140, 255),
        "instagram" to android.graphics.Color.rgb(193, 53, 132),
        "facebook" to android.graphics.Color.rgb(24, 119, 242),
        "messenger" to android.graphics.Color.rgb(0, 132, 255),
        "youtube" to android.graphics.Color.rgb(255, 0, 0),
        "x" to android.graphics.Color.rgb(0, 0, 0),
        "tiktok" to android.graphics.Color.rgb(37, 37, 37),
        "whatsapp" to android.graphics.Color.rgb(37, 211, 102),
        "linkedin" to android.graphics.Color.rgb(10, 102, 194),
        "slack" to android.graphics.Color.rgb(74, 21, 75),
        "notion" to android.graphics.Color.rgb(55, 53, 47)
    )
    // UI build (W-TABS): the old fallback for tiles with no
    // brand colour was NovaTheme.tile() — the logo family's
    // deep blue (#0A1B3D / #162E63) used as a FILL, which is
    // struck logo-family ground. Unbranded tiles wear the
    // Muse-language neutral (surfaceAlt + hairline, ink
    // initials) in brandTile below; tile() keeps its definition
    // in NovaTheme (C5 precedent) with no call site here.

    /** A coloured brand tile with the service's initials. */
    fun brandTile(act: NovaMainActivity, t: Tile, sizeDp: Int): android.widget.TextView {
        val initials = t.name.split(" ", "(", ")").filter { it.isNotEmpty() }
            .take(2).map { it.first().uppercaseChar() }.joinToString("")
        val tv = android.widget.TextView(act)
        tv.text = initials.ifEmpty { "?" }
        // Listed brand colours are identity fills (P-11 family:
        // flat, identity function — kept, white initials). A
        // tile with NO brand colour gets the neutral treatment.
        val brand = TILE_COLORS[t.id]
        tv.setTextColor(if (brand != null) 0xFFFFFFFF.toInt() else act.theme.text)
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (sizeDp >= 48) 19f else 15f)
        tv.typeface = android.graphics.Typeface.DEFAULT_BOLD
        tv.gravity = android.view.Gravity.CENTER
        tv.background = if (brand != null) NovaUi.rounded(brand, 10, act, act.theme.hairline)
            else NovaUi.rounded(act.theme.surfaceAlt, 10, act, act.theme.hairline)
        tv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, sizeDp), NovaUi.dp(act, sizeDp))
        return tv
    }

    // ---------- home (search + tabs + grouped tiles) ----------

    @Volatile private var tabConnected = false
    @Volatile private var query = ""
    private val expandedGroups = mutableSetOf<String>()

    // Nova's own link/action blue is the theme accent in BOTH
    // themes (theme phase 2, inventory T-4/C-3 option (a)).
    private val LINK_BLUE: Int get() = NovaTheme.accent()

    /** One list row inside a category card: brand tile + name +
     *  the blue action — "Connect" / "View". */
    private fun connectorRow(act: NovaMainActivity, card: LinearLayout, t: Tile, first: Boolean) {
        if (!first) {
            val h = NovaUi.hairline(act)
            val hlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(act, 1))
            hlp.leftMargin = NovaUi.dp(act, 64)
            card.addView(h, hlp)
        }
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = android.view.Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 11), NovaUi.dp(act, 12), NovaUi.dp(act, 11))
        // A3-12: pressed-state feedback (NovaUi.rowPress); the
        // row has no background of its own, so it takes it as one.
        r.background = NovaUi.rowPress(act, NovaTheme.Radius.SMALL, act.theme.surfaceAlt)
        // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean — no phantom pressed/focus visual on an untouched row.
        NovaUi.pressClean(r)
        r.addView(brandTile(act, t, 40))
        val name = NovaUi.text(act, t.name, 15.5f, act.theme.text)
        name.maxLines = 1
        name.ellipsize = android.text.TextUtils.TruncateAt.END
        val nlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        nlp.leftMargin = NovaUi.dp(act, 12)
        r.addView(name, nlp)
        val action = NovaUi.text(
            act, if (t.connected(act)) "View" else "Connect", 15f, LINK_BLUE, bold = true
        )
        r.addView(action)
        r.setOnClickListener { act.show("connector", t.id) }
        card.addView(r)
    }

    /** A Featured row: name + plain-words description on the
     *  left, the big brand tile on the right (screenshot 3800). */
    private fun featuredRow(act: NovaMainActivity, card: LinearLayout, t: Tile, first: Boolean) {
        if (!first) {
            val h = NovaUi.hairline(act)
            val hlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(act, 1))
            hlp.leftMargin = NovaUi.dp(act, 14)
            card.addView(h, hlp)
        }
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = android.view.Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 14), NovaUi.dp(act, 12), NovaUi.dp(act, 14), NovaUi.dp(act, 12))
        // A3-12: pressed-state feedback (NovaUi.rowPress); the
        // row has no background of its own, so it takes it as one.
        r.background = NovaUi.rowPress(act, NovaTheme.Radius.SMALL, act.theme.surfaceAlt)
        // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean — no phantom pressed/focus visual on an untouched row.
        NovaUi.pressClean(r)
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(NovaUi.text(act, t.name, 16.5f, act.theme.text, bold = true))
        val desc = DESCRIPTIONS[t.id] ?: t.status(act)
        texts.addView(NovaUi.text(act, desc, 13f, act.theme.muted))
        // vc58 (D8, his picture): a Featured row is name +
        // description ONLY — the extra state lines ("No
        // phone-side connection…", "Connected") are gone;
        // state reads on the tile's own page and the Connected
        // tab, as his picture's page carries it.
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tile = brandTile(act, t, 52)
        val tlp = LinearLayout.LayoutParams(NovaUi.dp(act, 52), NovaUi.dp(act, 52))
        tlp.leftMargin = NovaUi.dp(act, 12)
        r.addView(tile, tlp)
        r.setOnClickListener { act.show("connector", t.id) }
        card.addView(r)
    }

    private fun connectorsCard(act: NovaMainActivity, parent: LinearLayout): LinearLayout {
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        // UI build (W-TABS): hairline stroke added — without it
        // the light-theme card is white on the white ground with
        // no edge (the same defect the old Settings card had;
        // that card is deleted with Settings, vc73 Amendment 13).
        card.background = NovaUi.flatCard(act, NovaTheme.Radius.MEDIUM)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = NovaUi.dp(act, 14)
        parent.addView(card, lp)
        return card
    }

    fun home(act: NovaMainActivity, box: LinearLayout) {
        // A3-30: a fresh entry (arriving from any screen other
        // than the catalogue itself or a connector detail)
        // starts with no search filter; the Available/Connected
        // tab is a mode and may persist across visits. The
        // fresh-entry test reads navFromScreen (the screen
        // show() navigated away from): by the time this route
        // branch runs, act.screen already holds "connectors",
        // so testing it could never fire (vc93 merge ruling).
        if (act.navFromScreen != "connectors" && act.navFromScreen != "connector") {
            query = ""
        }
        val inner = scrollBox(act, box)
        // Search pill — filters the list LIVE as he types.
        // vc58 (D8, his picture): the pill carries the
        // magnifier at its left, as his does.
        val searchRow = LinearLayout(act)
        searchRow.orientation = LinearLayout.HORIZONTAL
        searchRow.gravity = android.view.Gravity.CENTER_VERTICAL
        // UI build (W-TABS, P-6 family): the search field wears
        // the same Muse search-pill language as the Search
        // page — composerFill ground, radius 999 (hairline kept
        // for the dark-theme edge).
        searchRow.background = NovaUi.flatInput(act, 999)
        searchRow.setPadding(NovaUi.dp(act, 14), 0, NovaUi.dp(act, 6), 0)
        NovaUi.lineIcon(act, "ic_step_search", 18, act.theme.muted)?.let { searchRow.addView(it) }
        val search = EditText(act)
        search.hint = "Search"
        search.setSingleLine(true)
        search.setText(query)
        search.setTextColor(act.theme.text)
        search.setHintTextColor(act.theme.muted)
        search.background = null
        val spad = NovaUi.dp(act, 8)
        search.setPadding(spad, NovaUi.dp(act, 10), spad, NovaUi.dp(act, 10))
        searchRow.addView(search, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inner.addView(searchRow)
        // Available / Connected segmented toggle — really
        // switches the list below.
        // vc67: the segmented control reads the theme tokens
        // (the literals this block used to carry are retired).
        val segOnInk = NovaTheme.onPrimary()
        val segOffInk = NovaTheme.muted()
        val seg = LinearLayout(act)
        seg.orientation = LinearLayout.HORIZONTAL
        seg.background = NovaUi.flatPanel(act, 999)
        seg.setPadding(NovaUi.dp(act, 3), NovaUi.dp(act, 3), NovaUi.dp(act, 3), NovaUi.dp(act, 3))
        val segLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        segLp.topMargin = NovaUi.dp(act, 12)
        inner.addView(seg, segLp)
        for ((conn, label) in listOf(false to "Available", true to "Connected")) {
            val on = tabConnected == conn
            val b = NovaUi.text(act, label, 14.5f, if (on) segOnInk else segOffInk, bold = true)
            b.gravity = android.view.Gravity.CENTER
            b.setPadding(0, NovaUi.dp(act, 12), 0, NovaUi.dp(act, 12))
            if (on) b.background = NovaUi.flatPrimary(act, 999)
            b.setOnClickListener {
                if (tabConnected != conn) {
                    tabConnected = conn
                    query = search.text.toString()
                    act.show("connectors")
                }
            }
            seg.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val results = LinearLayout(act)
        results.orientation = LinearLayout.VERTICAL
        inner.addView(results)
        fun renderResults() {
            results.removeAllViews()
            val q = query.trim().lowercase()
            var shown = 0
            val groups = TILES.map { it.group }.distinct()
            for (g in groups) {
                val inGroup = TILES.filter { t ->
                    t.group == g &&
                        (if (tabConnected) t.connected(act) else true) &&
                        (q.isEmpty() || t.name.lowercase().contains(q) ||
                            (DESCRIPTIONS[t.id]?.lowercase()?.contains(q) == true))
                }
                if (inGroup.isEmpty()) continue
                // Group header (+ "See all ›" when collapsed).
                val searching = q.isNotEmpty()
                val expanded = searching || tabConnected || g in expandedGroups
                val head = LinearLayout(act)
                head.orientation = LinearLayout.HORIZONTAL
                head.gravity = android.view.Gravity.CENTER_VERTICAL
                head.setPadding(0, NovaUi.dp(act, 10), 0, NovaUi.dp(act, 6))
                head.addView(NovaUi.text(act, g, 20f, act.theme.text, bold = true),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (!expanded && inGroup.size > 3) {
                    val seeAll = NovaUi.text(act, "See all ›", 14f, act.theme.muted)
                    seeAll.setPadding(NovaUi.dp(act, 8), NovaUi.dp(act, 14), NovaUi.dp(act, 8), NovaUi.dp(act, 14))
                    seeAll.setOnClickListener {
                        expandedGroups.add(g)
                        renderResults()
                    }
                    head.addView(seeAll)
                } else if (!searching && !tabConnected && g in expandedGroups && inGroup.size > 3) {
                    val less = NovaUi.text(act, "Show less ›", 14f, act.theme.muted)
                    less.setPadding(NovaUi.dp(act, 8), NovaUi.dp(act, 14), NovaUi.dp(act, 8), NovaUi.dp(act, 14))
                    less.setOnClickListener {
                        expandedGroups.remove(g)
                        renderResults()
                    }
                    head.addView(less)
                }
                results.addView(head)
                val card = connectorsCard(act, results)
                val visible = if (expanded) inGroup else inGroup.take(3)
                visible.forEachIndexed { i, t ->
                    shown++
                    if (g == "Featured") featuredRow(act, card, t, i == 0)
                    else connectorRow(act, card, t, i == 0)
                }
            }
            if (shown == 0) {
                NovaScreens.mutedText(
                    act, results,
                    if (tabConnected) "Nothing connected yet under that search." else "No connectors match that search."
                )
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                query = s?.toString() ?: ""
                renderResults()
            }
        })
        renderResults()
    }

    // ---------- detail ----------

    fun detail(act: NovaMainActivity, box: LinearLayout, id: String) {
        val inner = scrollBox(act, box)
        val t = tile(id)
        if (t == null) {
            NovaScreens.mutedText(act, inner, "That connector is not here.")
            return
        }
        // Header: brand tile + name + plain-words description.
        val head = LinearLayout(act)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = android.view.Gravity.CENTER_VERTICAL
        head.addView(brandTile(act, t, 52))
        val headTexts = LinearLayout(act)
        headTexts.orientation = LinearLayout.VERTICAL
        headTexts.addView(NovaUi.text(act, t.name, 17f, act.theme.text, bold = true))
        DESCRIPTIONS[t.id]?.let { headTexts.addView(NovaUi.text(act, it, 13f, act.theme.muted)) }
        val hlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        hlp.leftMargin = NovaUi.dp(act, 12)
        head.addView(headTexts, hlp)
        inner.addView(head)
        NovaScreens.section(act, inner, "Status")
        NovaScreens.bodyText(act, inner, t.status(act))
        when (t.id) {
            "agentmail" -> {
                // vc80 (charter 11g): the AgentMail door itself,
                // rendered inline — the same NovaSettingsEmail
                // page Settings › Email dispatches to, so the
                // tile and the settings page can never disagree
                // about the state or the flow. Refresh re-shows
                // this detail page.
                NovaSettingsEmail.emailPage(act, inner) { act.show("connector", t.id) }
            }
            // vc118-B (Track C0): the eight doors render inline
            // the same way — each door's own page, the one
            // standing-switch render for its state.
            "github" -> { NovaSettingsGithub.page(act, inner) { act.show("connector", t.id) } }
            "plaid" -> { NovaSettingsPlaid.page(act, inner) { act.show("connector", t.id) } }
            "spotify" -> { NovaSettingsSpotify.page(act, inner) { act.show("connector", t.id) } }
            "dropbox" -> { NovaSettingsDropbox.page(act, inner) { act.show("connector", t.id) } }
            "zoom" -> { NovaSettingsZoom.page(act, inner) { act.show("connector", t.id) } }
            "instagram" -> { NovaSettingsInstagram.page(act, inner) { act.show("connector", t.id) } }
            "facebook" -> { NovaSettingsFacebook.page(act, inner) { act.show("connector", t.id) } }
            "messenger" -> { NovaSettingsMessenger.page(act, inner) { act.show("connector", t.id) } }
            // vc206 (Section C): the ten new doors render inline
            // the same way — each door's own page.
            "youtube" -> { NovaSettingsYouTube.page(act, inner) { act.show("connector", t.id) } }
            "x" -> { NovaSettingsX.page(act, inner) { act.show("connector", t.id) } }
            "tiktok" -> { NovaSettingsTikTok.page(act, inner) { act.show("connector", t.id) } }
            "whatsapp" -> { NovaSettingsWhatsApp.page(act, inner) { act.show("connector", t.id) } }
            "linkedin" -> { NovaSettingsLinkedIn.page(act, inner) { act.show("connector", t.id) } }
            "slack" -> { NovaSettingsSlack.page(act, inner) { act.show("connector", t.id) } }
            "notion" -> { NovaSettingsNotion.page(act, inner) { act.show("connector", t.id) } }
        }
        if (t.doc.isNotEmpty()) {
            NovaScreens.section(act, inner, "What connecting enables · how it works")
            val doc = NovaContext.assetText(act, "docs/contracts/connectors/${t.doc}")
            NovaScreens.docText(act, inner, doc.ifEmpty { "The connector note could not be read." })
        }
        // vc118-B (Track C0): Revoke is general — it shows for
        // every CONNECTED tile that carries a disconnect
        // lambda (AgentMail + the five API doors), and calls
        // the tile's ONE disconnect function. The journal line
        // that fired for AgentMail fires for all six from
        // here, unchanged.
        if (t.connected(act) && t.disconnect != null) {
            NovaScreens.section(act, inner, "Revoke")
            NovaScreens.dangerButton(act, inner, "Revoke (remove the saved credential)") {
                t.disconnect!!(act)
                NovaJournal.logAction("Connector revoked: ${t.name}", "done")
                act.show("connector", t.id)
            }
        }
    }
}
