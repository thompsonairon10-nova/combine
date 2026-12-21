package com.nova.agent

/**
 * NovaConnectorTools — vc118-B Track C0: the connector
 * tool family's shared home (track-d §2.3). The seven
 * connector tools (one per connector, operation-enum
 * shaped; Messenger gains NO tool — it is driving-only and
 * the shipped `messenger` tool is its surface) are declared
 * and dispatched through NovaBrains like every other tool;
 * what lives HERE is the family's shared truth:
 *
 *  - [connectedToolNames] — which connector tools a seat's
 *    array may carry on this call. A connector tool enters
 *    a seat's array ONLY while its door is CONNECTED (the
 *    discovery refinement: "she can do X" and "X's schema
 *    is present" are the same fact, and a disconnected
 *    service costs zero budget). NovaBrains.toolNamesForSeat
 *    unions this set into PLANNING and WORKING after their
 *    static sets; ALL_TOOL_NAMES membership stays static,
 *    so a call to a known-but-unsent connector tool still
 *    classifies KNOWN_UNSENT and the valve opens the full
 *    set for the rest of the turn.
 *  - [notConnectedRefusal] — the one refusal wording every
 *    connector run function returns when its door is not
 *    connected: plain, and naming the connect path. A
 *    connector tool NEVER attempts a call with no
 *    credential.
 *  - [connectedSummaryLines] — the per-turn standing
 *    context block's lines ("Connected services:"), one
 *    per connected connector, present only when at least
 *    one is connected (zero cost when none is).
 *
 * Every door read here is fail-safe: any exception reads
 * as not connected / no line, never as a crash in tool
 * selection or context assembly.
 */
object NovaConnectorTools {

    /** The seven connector tool names, in the shipped
     *  array order (the order NovaBrains appends them to
     *  ALL_TOOL_NAMES). */
    val CONNECTOR_TOOLS: List<String> = listOf(
        "github", "plaid", "spotify", "dropbox", "zoom", "instagram", "facebook",
        // vc206 (Section C): the tooled newcomers, at the
        // tail in ALL_TOOL_NAMES order (tiktok/whatsapp are
        // driving doors — no tool, like messenger).
        // vc210 AMENDMENT (2026-11-30, owner's order): the
        // three Google tools (gmail, gcal, gdrive) are OUT
        // with their doors — five newcomers stand.
        "youtube", "x", "linkedin", "slack", "notion"
    )

    /** Display names by connector/tool id, for refusal and
     *  summary wording (messenger included — its refusal is
     *  used by card/door copy, though it has no tool). */
    val NAMES: Map<String, String> = mapOf(
        "github" to "GitHub",
        "plaid" to "Plaid",
        "spotify" to "Spotify",
        "dropbox" to "Dropbox",
        "zoom" to "Zoom",
        "instagram" to "Instagram",
        "facebook" to "Facebook",
        "messenger" to "Messenger",
        "youtube" to "YouTube",
        "x" to "X",
        "tiktok" to "TikTok",
        "whatsapp" to "WhatsApp",
        "linkedin" to "LinkedIn",
        "slack" to "Slack",
        "notion" to "Notion"
    )

    fun displayName(connectorId: String): String =
        NAMES[connectorId] ?: connectorId.replaceFirstChar { it.uppercase() }

    /**
     * Fixture seam (host tests only), in NovaBakedKeys'
     * fixture-hook idiom: when set,
     * [connectedToolNames] answers from this hook instead
     * of the doors — Vc108ToolLoadingFixture's all-connected
     * re-pin drives the seat arrays through it. Production
     * code NEVER sets this.
     */
    @Volatile
    var connectedOverrideForTests: (() -> Set<String>)? = null

    private fun doorConnected(read: () -> String): Boolean = try {
        read() == "CONNECTED"
    } catch (e: Exception) {
        false
    }

    /** The connector tools whose doors are CONNECTED right
     *  now. API doors read their doorState() seam; the Meta
     *  doors (Instagram / Facebook) read theirs the same
     *  way — CONNECTED is the one word every door's seam
     *  answers. Each read is fail-safe. */
    fun connectedToolNames(): Set<String> {
        // OWNER ORDER (Phase 2 final): connectors unwired — Nova never looks
        // up connector doors at runtime; ADB/phone-hands is the only path.
        return emptySet()
    }

    @Suppress("unused")
    private fun liveConnectedToolNames(): Set<String> {
        connectedOverrideForTests?.let {
            return try {
                it().intersect(CONNECTOR_TOOLS.toSet())
            } catch (e: Exception) {
                emptySet()
            }
        }
        val out = mutableSetOf<String>()
        if (doorConnected { NovaSettingsGithub.doorState() }) out.add("github")
        if (doorConnected { NovaSettingsPlaid.doorState() }) out.add("plaid")
        if (doorConnected { NovaSettingsSpotify.doorState() }) out.add("spotify")
        if (doorConnected { NovaSettingsDropbox.doorState() }) out.add("dropbox")
        if (doorConnected { NovaSettingsZoom.doorState() }) out.add("zoom")
        if (doorConnected { NovaSettingsInstagram.doorState() }) out.add("instagram")
        if (doorConnected { NovaSettingsFacebook.doorState() }) out.add("facebook")
        // vc206 (Section C): the tooled newcomers join the
        // seats only while their doors read CONNECTED.
        if (doorConnected { NovaSettingsYouTube.doorState() }) out.add("youtube")
        if (doorConnected { NovaSettingsX.doorState() }) out.add("x")
        if (doorConnected { NovaSettingsLinkedIn.doorState() }) out.add("linkedin")
        if (doorConnected { NovaSettingsSlack.doorState() }) out.add("slack")
        if (doorConnected { NovaSettingsNotion.doorState() }) out.add("notion")
        return out
    }

    /** The one not-connected refusal, naming the connect
     *  path — every connector run function's first check. */
    fun notConnectedRefusal(connectorId: String): String {
        val name = displayName(connectorId)
        // BUILD 95: the refusal records its hit on the
        // connectors' own blocker through the program seam —
        // this refusal is every connector run's first check,
        // so the one site covers the whole family.
        NovaBlockerLog.programHit(
            "connector-down", "connector · $connectorId", "$name is not connected",
            "run the connector", "the connector is not connected"
        )
        return "$name is not connected — say \"connect ${name.lowercase()}\" and I'll drive the setup on a card."
    }

    /**
     * The standing-context lines for connected connectors:
     * "<Name> — connected as <identity>" per connected API
     * door (the identity is the one the door's verify
     * response itself named, read through the door's
     * identity() seam; a door that names none reads plain
     * "connected"), plus the Meta doors' road lines (their
     * statusText, which names the app-driving road). Empty
     * when nothing is connected.
     */
    fun connectedSummaryLines(): List<String> {
        val connected = connectedToolNames()
        if (connected.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        fun apiLine(id: String, identity: () -> String) {
            if (id !in connected) return
            val who = try {
                identity()
            } catch (e: Exception) {
                ""
            }
            val name = displayName(id)
            out.add(if (who.isNotEmpty()) "$name — connected as $who" else "$name — connected")
        }
        fun roadLine(id: String, status: () -> String) {
            if (id !in connected) return
            val line = try {
                status()
            } catch (e: Exception) {
                ""
            }
            val name = displayName(id)
            out.add(if (line.isNotEmpty()) "$name — $line" else "$name — connected (driven in its app on this phone)")
        }
        apiLine("github") { NovaSettingsGithub.verifiedIdentity() }
        apiLine("plaid") { NovaSettingsPlaid.verifiedIdentity() }
        apiLine("spotify") { NovaSettingsSpotify.verifiedIdentity() }
        apiLine("dropbox") { NovaSettingsDropbox.identity() }
        apiLine("zoom") { NovaSettingsZoom.verifiedIdentity() }
        roadLine("instagram") { NovaSettingsInstagram.statusText() }
        roadLine("facebook") { NovaSettingsFacebook.statusText() }
        // vc206 (Section C): the newcomers' summary lines —
        // API doors by identity, driving doors by their road.
        apiLine("youtube") { NovaOAuthDoorEngine.verifiedIdentity(NovaSettingsYouTube.SPEC) }
        apiLine("x") { NovaOAuthDoorEngine.verifiedIdentity(NovaSettingsX.SPEC) }
        apiLine("linkedin") { NovaOAuthDoorEngine.verifiedIdentity(NovaSettingsLinkedIn.SPEC) }
        apiLine("slack") { NovaSettingsSlack.verifiedIdentity() }
        apiLine("notion") { NovaSettingsNotion.verifiedIdentity() }
        // TikTok/WhatsApp carry no tool (driving doors, the
        // messenger precedent), so they never enter the
        // connected-tool set this summary walks; their state
        // shows on the Connectors page, like Messenger's.
        return out
    }
}
