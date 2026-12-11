package com.nova.agent

/**
 * NovaSelfViewCore — the pure half of the self-view piece
 * (self-view lane, 2026-11-23; owner order 2026-11-23 07:39 EST
 * "make that an urgent build"). Android-free: everything here
 * works on the LOOK TEXT her accessibility service emits for her
 * own window, so the fixture proves it on the host and the
 * Android glue (NovaSelfView + NovaAccessibilityService) stays
 * thin.
 *
 * THE LOOK FORMAT (emitted by
 * NovaAccessibilityService.readOwnWindowStructured — the two
 * files are pinned to each other by the fixture's census legs):
 *
 *   OK: my own window — title="Chat" package=com.nova.agent size=1080x2400 nodes=87
 *   NODE d=0 class=FrameLayout text="" desc="" bounds=0,0,1080,2400
 *   NODE d=5 class=Switch text="Live" desc="" bounds=850,300,1030,390 checkable=1 checked=1
 *   TRUNCATED: my window has more than this look shows.
 *
 * One NODE line per visible node, traversal order: class
 * (simple name), the node's own text / content description
 * (backslash-escaped, quoted), its RENDERED bounds in screen
 * pixels, and the state flags that are true (clickable /
 * editable / checkable / checked). Bounds are the point of the
 * piece: they are what the screen actually rendered, never what
 * the source intended.
 */
object NovaSelfViewCore {

    // ---------- the look's parsed shape ----------

    data class Node(
        val depth: Int,
        val cls: String,
        val text: String,
        val desc: String,
        val bounds: List<Int>,
        val clickable: Boolean,
        val editable: Boolean,
        val checkable: Boolean,
        val checked: Boolean,
        val line: String
    ) {
        val width: Int get() = if (bounds.size == 4) bounds[2] - bounds[0] else 0
        val height: Int get() = if (bounds.size == 4) bounds[3] - bounds[1] else 0
    }

    private val NODE_RE = Regex(
        """^NODE d=(\d+) class=(\S+) text="((?:\\.|[^"\\])*)" desc="((?:\\.|[^"\\])*)" bounds=(-?\d+),(-?\d+),(-?\d+),(-?\d+)(.*)$"""
    )

    private fun unesc(s: String): String =
        s.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\")

    /** Parse one NODE line, or null when the line is not one. */
    fun parseNodeLine(line: String): Node? {
        val m = NODE_RE.matchEntire(line.trim()) ?: return null
        val g = m.groupValues
        // Groups: 1 depth, 2 class, 3 text, 4 desc, 5-8 bounds,
        // 9 the flags tail. (An earlier draft read group 10 and
        // died on the first real line — the fixture's A4/A5
        // legs caught it; the count is pinned here so the two
        // sides cannot drift again unnoticed.)
        val flags = g[9]
        return Node(
            depth = g[1].toIntOrNull() ?: 0,
            cls = g[2],
            text = unesc(g[3]),
            desc = unesc(g[4]),
            bounds = listOf(g[5], g[6], g[7], g[8]).map { it.toIntOrNull() ?: 0 },
            clickable = flags.contains("clickable=1"),
            editable = flags.contains("editable=1"),
            checkable = flags.contains("checkable=1"),
            checked = flags.contains("checked=1"),
            line = line.trim()
        )
    }

    /** Every NODE line of a look, in order. */
    fun parseLook(lookText: String): List<Node> =
        lookText.lines().mapNotNull { parseNodeLine(it) }

    /** The window size the look's header carries (w to h). */
    fun windowSize(lookText: String): Pair<Int, Int>? {
        val m = Regex("""size=(\d+)x(\d+)""").find(lookText) ?: return null
        return (m.groupValues[1].toIntOrNull() ?: 0) to (m.groupValues[2].toIntOrNull() ?: 0)
    }

    /** True when the text is a look at all (its header stands). */
    fun isLook(lookText: String): Boolean = lookText.startsWith("OK: my own window")

    // ---------- landmarks: the chat face as rendered ----------

    /**
     * The named landmarks of her chat screen, read from a look:
     * the chat list (the largest scrolling container), the chat
     * bar (the editable composer field) and the header band
     * (the topmost labelled node). Each line names the rendered
     * bounds AND the size they make — a size read live, which
     * is the whole point: source answers carry intentions, the
     * look carries pixels. Absent landmarks are not invented:
     * the line simply does not stand.
     */
    fun landmarks(lookText: String): List<String> {
        val nodes = parseLook(lookText)
        if (nodes.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val list = nodes.filter { it.cls.contains("RecyclerView") || it.cls.contains("ListView") || it.cls.contains("ScrollView") }
            .maxByOrNull { it.width * it.height }
        if (list != null) out.add("chat list: ${list.cls} bounds=${list.bounds.joinToString(",")} (${list.width}x${list.height} px)")
        val bar = nodes.firstOrNull { it.editable }
        if (bar != null) out.add("chat bar: ${bar.cls} bounds=${bar.bounds.joinToString(",")} (${bar.width}x${bar.height} px)")
        val head = nodes.filter { (it.text.isNotEmpty() || it.desc.isNotEmpty()) && it.bounds.size == 4 }
            .minByOrNull { it.bounds[1] }
        if (head != null) out.add("top of the window: ${head.cls} \"${head.text.ifEmpty { head.desc }}\" bounds=${head.bounds.joinToString(",")}")
        return out
    }

    // ---------- control state, read from a look ----------

    /** The first node whose own text is exactly [label]. */
    fun controlNode(lookText: String, label: String): Node? =
        parseLook(lookText).firstOrNull { it.text == label }

    /** A switch's state as rendered: the checkable node wearing
     *  [label], read by its checked flag. Null when no such
     *  switch stands in the look. */
    fun switchChecked(lookText: String, label: String): Boolean? =
        parseLook(lookText).firstOrNull { it.checkable && it.text == label }?.checked

    /**
     * A switch row's state as rendered, in BOTH of her forms.
     * A real Switch widget reads by [switchChecked]. Her own
     * Settings rows (NovaScreens.switchRow) are NOT Switch
     * widgets: the row is a title text, an explaining sub, and
     * a drawn track with a knob — nothing checkable, and the
     * on/off fact lives in the knob's rendered POSITION (knob
     * gravity END when on, START when off). The look carries
     * bounds, so the position is readable fact: the knob is
     * the first plain View after the label, small and squarish
     * (the drawn 21dp knob); its parent in the walk (the
     * nearest earlier node one depth up) is the track; the
     * knob's centre right of the track's centre is ON, left
     * is OFF. Null when neither form stands in the look — the
     * caller then falls back to a labelled store read, never
     * to a guess dressed as a sighting.
     */
    fun switchState(lookText: String, label: String): Boolean? {
        switchChecked(lookText, label)?.let { return it }
        val nodes = parseLook(lookText)
        val idx = nodes.indexOfFirst { it.text == label }
        if (idx < 0) return null
        for (i in idx + 1 until minOf(idx + 8, nodes.size)) {
            val n = nodes[i]
            val knobLike = n.cls == "View" && n.bounds.size == 4 &&
                n.width in 24..160 && kotlin.math.abs(n.width - n.height) <= 6
            if (!knobLike) continue
            for (j in i - 1 downTo 0) {
                if (nodes[j].depth == n.depth - 1) {
                    val track = nodes[j]
                    if (track.bounds.size != 4 || track.width <= n.width) return null
                    val knobCenter = (n.bounds[0] + n.bounds[2]) / 2
                    val trackCenter = (track.bounds[0] + track.bounds[2]) / 2
                    return knobCenter > trackCenter
                }
            }
            return null
        }
        return null
    }

    /** An option row's selected state: the row wearing
     *  [rowLabel] counts as selected when an "On now" text
     *  stands within the next [within] NODE lines. The
     *  Appearance page's row form (NovaSettingsLook.optionRow)
     *  carries the pick as the row's sub-text, the node
     *  immediately after the name — so the window is 2 (the
     *  sub, plus the row's "ON" pill slot), deliberately too
     *  narrow to reach the NEXT row's sub: a wider window
     *  reads a compressed tree as the previous row selected
     *  (the fixture's B9 leg pins exactly that leak). Null
     *  when the row is absent. */
    fun rowSelected(lookText: String, rowLabel: String, within: Int = 2): Boolean? {
        val nodes = parseLook(lookText)
        val idx = nodes.indexOfFirst { it.text == rowLabel }
        if (idx < 0) return null
        for (i in idx + 1..minOf(idx + within, nodes.size - 1)) {
            if (nodes[i].text.startsWith("On now")) return true
        }
        return false
    }

    /** Which of [rowLabels] currently wears the selection, or
     *  null when none reads as selected. */
    fun selectedRow(lookText: String, rowLabels: List<String>): String? {
        for (label in rowLabels) if (rowSelected(lookText, label) == true) return label
        return null
    }

    /** A Permissions card's state pill: the pill word (FREE /
     *  ASK FIRST / NEVER / LOCKED) standing within the next
     *  [within] NODE lines after the card's label. Null when
     *  the card or its pill is absent from the look. */
    fun pillFor(lookText: String, capLabel: String, within: Int = 5): String? {
        val pills = setOf("FREE", "ASK FIRST", "NEVER", "LOCKED")
        val nodes = parseLook(lookText)
        val idx = nodes.indexOfFirst { it.text == capLabel }
        if (idx < 0) return null
        for (i in idx + 1..minOf(idx + within, nodes.size - 1)) {
            if (nodes[i].text in pills) return nodes[i].text
        }
        return null
    }

    /**
     * The seen-change report — the piece's honesty in one
     * composition. [beforeState] / [afterState] are the
     * control's state as READ FROM THE LOOKS (null when the
     * control does not stand in that look). When both stand,
     * the change is reported as seen, with the states named.
     * When the after-look does not show the control, the
     * report says exactly that — the caller may still name a
     * store re-read, labelled as a store read, never dressed
     * as a sighting.
     */
    fun seenReport(what: String, beforeState: String?, afterState: String?): String = when {
        beforeState != null && afterState != null ->
            "Seen in my own window: $what read \"$beforeState\" before and \"$afterState\" after."
        afterState != null ->
            "Seen in my own window: $what reads \"$afterState\" now (it did not stand in the look before)."
        else ->
            "I could not see $what in my own window after the change, so I am not claiming I saw it move."
    }

    // ---------- the open table ----------

    /** Screens the open action may navigate her face to:
     *  friendly name -> (show() name, show() arg). The setpage
     *  keys are NovaSettings' category keys of record. */
    val OPEN_SCREENS: Map<String, Pair<String, String>> = linkedMapOf(
        "chat" to ("chat" to ""),
        "settings" to ("settings" to ""),
        "permissions" to ("setpage" to "permissions"),
        // vc208 (audit fix 4): the "assistant" entry stood
        // here — its target page was removed with the
        // "Set as default assistant" category in vc206, so
        // the entry opened a dead page. Out, with the two
        // NovaSettings arms that served only that target.
        "appearance" to ("setpage" to "appearance"),
        "memory" to ("setpage" to "memory"),
        // BUILD 31 §TABS-OUT: the "voice" entry stood here —
        // its target page was removed with the Voice and
        // Avatar category, so the entry comes out with it,
        // on the vc208 precedent directly above (a dead-page
        // route is worse than no route).
        "keys" to ("setpage" to "keys"),
        "notifications" to ("setpage" to "notifications"),
        "wallet" to ("setpage" to "wallet"),
        "account" to ("setpage" to "account")
    )

    // ---------- the set table (her OWN state only) ----------

    enum class ControlKind { SWITCH, ROWS, PILL }

    /**
     * One settable piece of her own state: the Settings page
     * that owns it, the values it takes, and the control the
     * looks must show. The writers themselves live with the
     * state (NovaPhoneHands.setSavedLive, NovaSelfDrive's
     * setSavedLive, NovaSettingsLook's state legs,
     * NovaGate.setMode) — this table only names
     * what the self-view flow may touch, so the flow can never
     * wander into state that is not hers to set from chat.
     * The manner stands here as TWO specs (live-switches
     * build, 2026-11-26, corrected build v2): "manner" is the
     * phone-hands road's switch and "driveManner" the
     * self-drive road's — the owner's two-switch design of
     * record (his correction, 2026-11-26 20:01 EST) keeps
     * them separate, so her self-view answers and sets them
     * separately, each through its own road's writer; no
     * spec collapses the two into one answer.
     */
    data class SetSpec(
        val key: String,
        val page: String,
        val values: List<String>,
        val kind: ControlKind,
        val controlLabel: String
    )

    val SET_SPECS: Map<String, SetSpec> = linkedMapOf(
        "manner" to SetSpec("manner", "permissions", listOf("quiet", "live"), ControlKind.SWITCH, "Show her work live"),
        "driveManner" to SetSpec("driveManner", "permissions", listOf("live", "headless"), ControlKind.SWITCH, "Drive her app live"),
        "theme" to SetSpec("theme", "appearance", listOf("dark", "light", "system"), ControlKind.ROWS, ""),
        "avatarSize" to SetSpec("avatarSize", "appearance", listOf("36", "44", "56"), ControlKind.ROWS, ""),
        "approvals" to SetSpec("approvals", "permissions", listOf("free", "ask", "never"), ControlKind.PILL, "")
    )

    /** The Appearance rows a value-keyed spec selects among:
     *  theme values wear their capitalised names; avatarSize
     *  values wear Small / Standard / Large. */
    fun rowLabelFor(key: String, value: String): String = when (key) {
        "theme" -> value.replaceFirstChar { it.uppercase() }
        "avatarSize" -> when (value) {
            "36" -> "Small"
            "44" -> "Standard"
            "56" -> "Large"
            else -> value
        }
        else -> value
    }

    /** All row labels a ROWS spec can select among. */
    fun rowLabelsFor(key: String): List<String> =
        SET_SPECS[key]?.values?.map { rowLabelFor(key, it) } ?: emptyList()

    /**
     * Validate a set ask against the table. Returns the honest
     * refusal text, or null when the ask is in the table. (The
     * approvals cap itself is validated by the executor
     * against NovaGate.CAPS — the cap list has one home, and
     * it is not here.)
     */
    fun validateSet(key: String, value: String): String? {
        val spec = SET_SPECS[key]
            ?: return "That is not a setting of mine I can change from chat. I can change: ${SET_SPECS.keys.joinToString(", ")}."
        if (value.trim().lowercase() !in spec.values) {
            return "For ${spec.key} the choices are: ${spec.values.joinToString(", ")} — \"$value\" is not one of them."
        }
        return null
    }

    // ---------- the trigger's shape ----------

    /**
     * The self-UI question predicate — the fixture-pinned shape
     * of the turn discipline's trigger (the discipline itself
     * stands as prompt text, SELF_VIEW_BLOCK, like the rest of
     * the gate family; this predicate exists so the shape is
     * provable, and so no other surface has to guess it).
     * Fires only on asks about HER OWN face — never on his
     * things (the turn gate's country) and never on general
     * questions.
     */
    fun isSelfUiQuestion(text: String): Boolean {
        // Apostrophes fold away ("what's" -> "whats", matching
        // the needle's form); other punctuation becomes space.
        // Needles match as whole phrases — the text is padded
        // and every needle must stand between spaces, so
        // "your facebook" never trips "your face".
        val t = " " + text.lowercase().replace("'", "")
            .replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ") + " "
        val needles = listOf(
            "your layout", "your ui", "your interface", "your screen",
            "your own screen", "your chat screen", "your settings screen",
            "what do you look like", "show me your screen", "show me yourself",
            "how does your screen", "how does your chat", "how does your settings",
            "what is on your screen", "whats on your screen",
            "your face", "look at yourself", "see yourself", "see your own"
        )
        return needles.any { t.contains(" $it ") }
    }

    // ---------- the shot's pure half ----------

    /** A real JPEG's frame: SOI at the head, EOI at the tail.
     *  The shot leg refuses anything else before it is filed
     *  as a picture of her face. */
    fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size > 100 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() &&
            bytes[bytes.size - 2] == 0xFF.toByte() && bytes[bytes.size - 1] == 0xD9.toByte()
}
