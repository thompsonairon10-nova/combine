package com.nova.agent

import android.graphics.Color

/**
 * NovaTheme — the two skins of the native face, one layout.
 *
 * CURRENT LAW (vc99 / v15.5.12, owner spec 2026-11-19
 * 13:59 EST — NOVA-PREMIUM-THEMES-SPEC.md, superseding the
 * vc73 Standard Look and the vc88 White Professional light
 * values for every token below): the PREMIUM THEMES.
 * The finish stays FLAT: solid fills, surfaces separated
 * by plain 1px borders in the line token, cards/bubbles at
 * ~10dp radius, chips pill with a 1px border, no shadows,
 * no blur, nothing translucent — every fill fully opaque.
 *  - LIGHT: bg #FFFFFF, surface #FFFFFF, surfaceAlt
 *    #F7F7F8, surfaceElevated #FFFFFF (menus/dialogs are
 *    white), hairline #E5E5E5, borderStrong #D5D5D5 (one
 *    step darker than the hairline, in the neutral
 *    family), text #171B22, muted #667085, faint #687287
 *    (adjusted — see the contrast note), inputBg #F7F7F8,
 *    secondaryFill #F7F7F8, primary #252B35 charcoal
 *    (pressed #111827), onPrimary #FFFFFF, accent #252B35,
 *    accentDeep #171B22, his/user bubble #F7F7F8 worn with
 *    the text ink, her bubble #FFFFFF, tabGlow #E5E5E5.
 *  - DARK: bg #212121, surface #212121, surfaceAlt
 *    #2F2F2F, surfaceElevated #303030, hairline #424242,
 *    borderStrong #525252 (one step lighter than the
 *    hairline), text #ECEEF0, muted #9AA3AB, faint
 *    #8F98A0 (adjusted — see the contrast note), inputBg
 *    #2F2F2F, secondaryFill #2F2F2F, primary #ECEEF0
 *    (pressed #FFFFFF), onPrimary #171B22, accent
 *    #ECEEF0, accentDeep #FFFFFF, his/user bubble #2F2F2F
 *    worn with white ink, her bubble #212121, tabGlow
 *    #424242.
 *  - CARD: [card] re-points to the NEW [surfaceElevated]
 *    token (light #FFFFFF / dark #303030) — the distinct
 *    elevated step the token set did not have before vc99.
 *  - TAB GLOW disposition (vc99): the glow mechanism
 *    (NovaUi.tabGlowHalo — the halo is the selected tab
 *    row's ONLY difference) STAYS; its teal colour is
 *    superseded by the spec's grey selected-state
 *    language. [tabGlow] is #E5E5E5 in light and #424242
 *    in dark, and is mode-following from vc99 (before, it
 *    was one unconditional value in both themes).
 *  - CHAT ACCENT disposition (vc99): the preset override
 *    is RETIRED. [primary] / [accent] / [userBubble] /
 *    [hisBubble] return the spec values unconditionally
 *    and no longer consult [chatAccentOr]. The preset
 *    machinery ([chatAccentPick], [chatAccentOr],
 *    [chatAccentSwatch]) stays in place for store
 *    compatibility — [applyFromStore] still reads the
 *    stored key — but no token obeys it. Removing the
 *    Appearance UI for it is a separate lane's work.
 *  - STAY-DARK EXCEPTION (standing rule): the Terminal
 *    and Monitor surfaces stay dark under BOTH themes,
 *    RE-BASED in vc99 onto the new dark family: termBg
 *    #212121, termText #ECEEF0, termAccent #7FA8E0 (the
 *    dark info step, held constant in both modes),
 *    monFill #2F2F2F, monStroke #424242, winBg #303030,
 *    winLine #424242, monPillBg #212121, monPillLine
 *    #424242, monBtnBg #303030, termChipBg #424242,
 *    termChipAltBg #2F2F2F. They never follow the mode.
 *    The steps editor set ([VsCode] below) is the same
 *    class of exception: a real-editor palette, values
 *    UNCHANGED by vc99 (standing exception), with one
 *    addition — STATUS_INK, the steps status bar's second
 *    ink, tokenised here from the literal NovaStepsView
 *    carried before. Only the three FLAT step inks that
 *    sit directly on the chat ground follow the mode
 *    ([vsTell] / [vsTool] / [vsLink] beside the set);
 *    vsTool's light leg is a deep green #156534 from vc99
 *    (the teal leg is retired; the ink stays distinct
 *    from the tell/link blues).
 *  - APPEARANCE (vc80, owner order 2026-11-18 08:27 EST;
 *    three-way form vc88 CHANGE 9): BOTH themes ship, and
 *    the pick is THREE-WAY — Dark / Light / System. The
 *    pick is stored under the settings key "theme"
 *    ("dark" | "light" | "system", default "dark"; the
 *    legacy value "white" still reads as Light) and
 *    applied at the single point [applyFromStore]:
 *    "dark" and "light"/"white" set the mode directly,
 *    and "system" resolves through [deviceNight] (the
 *    device's night mode, via the [systemDark] seam; an
 *    unreadable device mode falls back to Dark).
 *    Settings > Appearance (NovaSettingsLook) is its home.
 *  - TOKEN NAMES (vc93 A4-3, doc-only — no value change):
 *    the older records' "secondary text" is carried by
 *    [muted]; their "muted" is carried by [faint]. A
 *    reader mapping an older record onto tokens must use
 *    that mapping, not the bare names.
 *  - Radius scale 10/16/22/28/pill and spacing scale
 *    4/8/12/16/24/32 ride as the Radius / Spacing objects.
 *
 * CONTRAST (vc99 — recomputed this build against the NEW
 * grounds; WCAG ratios, text-bearing pairs, 4.5:1 floor):
 *  - LIGHT grounds #FFFFFF / #F7F7F8: text 17.27 / 16.13;
 *    muted 4.97 / 4.65; faint ADJUSTED #98A2B3 -> #687287
 *    (was 2.58 / 2.41; now 4.83 / 4.51 — the smallest step
 *    toward muted that clears both grounds; faint is
 *    text-bearing: the composer hint and the steps
 *    chevron glyphs wear it); ok ADJUSTED #16845B ->
 *    #157D56 (was 4.68 / 4.37 and 4.23 on its badge
 *    ground #E8F7EF; now 5.12 / 4.78 / 4.63); warn
 *    ADJUSTED #A96709 -> #9F6108 (was 4.53 / 4.24 and
 *    4.18 on #FFF5DF; now 5.01 / 4.68 / 4.63); danger
 *    6.57 / 6.14, 5.76 on #FEECEB (kept); info 6.61 /
 *    6.18, 5.87 on #EAF2FF (kept); syntax Kw/Str/Fn/Num
 *    7.10 / 5.02 / 5.93 / 6.29 on white (kept); vsTell
 *    7.77, vsTool 7.14, vsLink 6.39 on white; onPrimary
 *    on primary 14.23; hisInk on hisBubble 16.13; accent
 *    as ink 14.23 on white / 13.29 on #F7F7F8.
 *    The ok/warn adjustments land exactly on the steps
 *    the vc80 header recorded but the code never carried
 *    (the prose named #157D56 / #9F6108 while the
 *    functions still returned #16845B / #A96709) — vc99
 *    closes that drift; the hues are unchanged.
 *  - DARK grounds #212121 / #2F2F2F / #303030: text
 *    13.84 / 11.51 / 11.35; muted 6.29 / 5.23 / 5.15;
 *    faint ADJUSTED #868E96 -> #8F98A0 (was 4.85 / 4.03 /
 *    3.97; now 5.50 / 4.57 / 4.50 — the smallest step
 *    toward muted that clears all three grounds); ok
 *    6.56 / 5.45 / 5.37; warn 8.60 / 7.15 / 7.05; danger
 *    6.32 / 5.26 / 5.18; info 6.58 / 5.47 / 5.39 (all
 *    kept); badge-ground pairs 5.64 / 7.11 / 5.58 / 5.66
 *    (kept); syntax set 8.52–11.17 on #212121 (kept);
 *    onPrimary on primary 14.84; hisInk on hisBubble
 *    13.39; termText on termBg 13.84; termAccent on
 *    termBg 6.58; driveInk on driveBg 7.71 (unchanged
 *    pair, recomputed). Every semantic hue is kept; only
 *    the two light inks and the two faint steps moved,
 *    and only where a text-bearing pair fell below 4.5:1
 *    on the new grounds.
 *
 * HISTORY (kept for the record; superseded as CURRENT law
 * by the vc99 spec above): the vc67 Professional pair,
 * the vc70 lightened blue, the vc71 glossy finish, the
 * vc73 Standard Look (deep-teal accent family, #121417
 * dark family, teal bubble-me in both themes) and the
 * vc88 White Professional light values (#F4F6F8 page
 * ground, #EEF1F5 secondary fill) are all superseded; the
 * vc73 fixed-dark pin is superseded by the vc80 Appearance
 * restore above.
 */
object NovaTheme {
    /** The appearance state word: true = Dark, false =
     *  Light. Default Dark (the settings default for the
     *  "theme" key); [applyFromStore] is the single point
     *  where the stored pick is applied. */
    @Volatile var dark: Boolean = true

    /** The stored chat-accent preset (settings key
     *  "chatAccent"): "" = the standard deep teal, "pine",
     *  "lagoon". Read by [applyFromStore] alongside the
     *  theme pick. vc99 DISPOSITION: the preset override
     *  was RETIRED by the premium-themes spec — the value
     *  is still read and held for store compatibility,
     *  but NO token consults it any more (see
     *  [chatAccentOr]). */
    @Volatile var chatAccentPick: String = ""

    /**
     * The chat-accent seam — RETIRED as a token input by
     * vc99 (the premium-themes spec): [primary], [accent],
     * [userBubble] and [hisBubble] return their spec
     * values unconditionally and never call this. The
     * function (and [chatAccentSwatch]) stays in place
     * for store compatibility only: it returns the picked
     * preset's colour, or [default] when no preset is
     * picked, exactly as before, for any reader outside
     * the token set.
     */
    fun chatAccentOr(default: Int): Int = when (chatAccentPick) {
        "pine" -> Color.rgb(8, 76, 67)
        "lagoon" -> Color.rgb(11, 85, 99)
        else -> default
    }

    /** The swatch colour for a preset key (the Appearance
     *  page's colour dots; "" = the deep teal of record). */
    fun chatAccentSwatch(pick: String): Int = when (pick) {
        "pine" -> Color.rgb(8, 76, 67)
        "lagoon" -> Color.rgb(11, 85, 99)
        else -> Color.rgb(11, 110, 99)
    }

    // ---------- geometry scales (owner values, dp) ----------
    object Radius {
        const val SMALL: Int = 10
        const val MEDIUM: Int = 16
        const val LARGE: Int = 22
        const val XLARGE: Int = 28
        const val PILL: Int = 999
    }

    object Spacing {
        const val XS: Int = 4
        const val SM: Int = 8
        const val MD: Int = 12
        const val LG: Int = 16
        const val XL: Int = 24
        const val XXL: Int = 32
    }

    // ---------- page tokens (follow the appearance pick) ----------
    // vc99 (owner spec 2026-11-19 13:59 EST): the Light
    // values below are the premium-themes spec — page
    // ground #FFFFFF, secondary surfaces #F7F7F8, dividers
    // #E5E5E5, primary charcoal #252B35 (pressed #111827),
    // secondary ink #273142 (kept), text #171B22, muted
    // #667085, faint #687287 (adjusted for the new
    // grounds), success #157D56, warning #9F6108, danger
    // #B42318, info #315D9C. The Dark values are the
    // spec's charcoal family — #212121 / #2F2F2F /
    // #303030 / #424242. The teal accent family and the
    // chat-accent preset override are retired (header).
    /** Page ground: Dark #212121 / Light #FFFFFF. */
    fun bg(): Int = if (dark) Color.rgb(33, 33, 33) else Color.rgb(255, 255, 255)
    /** Primary content surface: Dark #212121 / Light #FFFFFF. */
    fun surface(): Int = if (dark) Color.rgb(33, 33, 33) else Color.rgb(255, 255, 255)
    /** Secondary surface step: Dark #2F2F2F / Light #F7F7F8. */
    fun surfaceAlt(): Int = if (dark) Color.rgb(47, 47, 47) else Color.rgb(247, 247, 248)
    /** Elevated panel step (NEW in vc99 — menus/dialogs):
     *  Dark #303030 / Light #FFFFFF. */
    fun surfaceElevated(): Int = if (dark) Color.rgb(48, 48, 48) else Color.rgb(255, 255, 255)
    /** Card = the elevated step (re-pointed in vc99;
     *  before, card aliased the plain surface). */
    fun card(): Int = surfaceElevated()
    /** Primary ink: Dark #ECEEF0 / Light #171B22. */
    fun text(): Int = if (dark) Color.rgb(236, 238, 240) else Color.rgb(23, 27, 34)
    /** Secondary ink: Dark #9AA3AB / Light #667085. */
    fun muted(): Int = if (dark) Color.rgb(154, 163, 171) else Color.rgb(102, 112, 133)
    /** Faint ink (the step past muted; vc99 ADJUSTED in
     *  both modes — the old steps fell below 4.5:1 on the
     *  new grounds, and faint is text-bearing: the
     *  composer hint and the steps chevron glyphs wear it.
     *  Each new value is the smallest step toward muted
     *  that clears 4.5:1 on every ground of its mode —
     *  see the header table): Dark #8F98A0 / Light #687287. */
    fun faint(): Int = if (dark) Color.rgb(143, 152, 160) else Color.rgb(104, 114, 135)
    /** Input field ground: Dark #2F2F2F / Light #F7F7F8
     *  (the secondary surface step in both modes). */
    fun inputBg(): Int = if (dark) Color.rgb(47, 47, 47) else Color.rgb(247, 247, 248)
    /** The one primary-action fill: Dark the spec's light
     *  primary #ECEEF0 / Light the charcoal #252B35. The
     *  chat-accent preset no longer overrides it (vc99
     *  retirement — see the header disposition). */
    fun primary(): Int = if (dark) Color.rgb(236, 238, 240) else Color.rgb(37, 43, 53)
    /** Pressed step: Dark #FFFFFF (one step past the dark
     *  primary) / Light the charcoal pressed step #111827
     *  (kept — already one step darker than the primary). */
    fun primaryPressed(): Int = if (dark) Color.rgb(255, 255, 255) else Color.rgb(17, 24, 39)
    /** Ink on a primary fill — MODE-FOLLOWING from vc99:
     *  Dark #171B22 on the light primary (14.84:1) / Light
     *  white on the charcoal (14.23:1). Before vc99 this
     *  was white in both modes, which only worked while
     *  the dark primary was a dark fill. */
    fun onPrimary(): Int = if (dark) Color.rgb(23, 27, 34) else Color.WHITE
    /** Secondary (outlined) button fill: the secondary
     *  surface step in both modes (Dark #2F2F2F / Light
     *  #F7F7F8), with a line border. */
    fun secondaryFill(): Int = if (dark) Color.rgb(47, 47, 47) else Color.rgb(247, 247, 248)
    /** Secondary button ink: Dark the mode text / Light
     *  the kept secondary ink #273142 (12.23:1 on the
     *  #F7F7F8 fill). */
    fun secondaryText(): Int = if (dark) text() else Color.rgb(39, 49, 66)
    /** Accent: Dark #ECEEF0 / Light the charcoal #252B35
     *  (the spec's accent role is the charcoal in light;
     *  the teal family and the chat-accent preset override
     *  are retired — header disposition). */
    fun accent(): Int = if (dark) Color.rgb(236, 238, 240) else Color.rgb(37, 43, 53)
    /** Accent deep step: Dark #FFFFFF / Light #171B22. */
    fun accentDeep(): Int = if (dark) Color.rgb(255, 255, 255) else Color.rgb(23, 27, 34)

    /** Shared semantic colors and conversions used by UI components. */
    fun iconOnAccent(): Int = Color.WHITE
    fun fromRgb24(rgb: Int): Int = (0xFF000000.toInt() or (rgb and 0x00FFFFFF))
    fun parseHexColor(value: String): Int = Color.parseColor(value)
    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))

    /** MotionSites-inspired card-family accents, kept in one palette. */
    fun cardAccent(kind: String): Int = when (kind) {
        // Build 155 (owner order 2026-12-09): the gallery
        // families land on the kinds they name — needs-you
        // violet #9D6BFF on the cards that wait on him,
        // work cyan #25E8F2 on the work cards, live red
        // #FF5D6C on the live card. Every other kind keeps
        // its standing hue (the per-kind identity of record).
        // Build 156 (owner order 2026-12-09, the Harlem
        // skin): the families re-land in the Harlem palette
        // of record — needs-you violet #B388FF, work
        // teal-green #2EE6C8, live red #FF6B5E, and gold
        // #F0C75E on the day kind (its standing hue was
        // already the gold-orange; the registry still has
        // no law kind for gold to name). Secure takes the
        // Harlem green #35D99A. Every other kind keeps its
        // standing hue, exactly as 155 left it.
        "decision" -> Color.rgb(179, 136, 255)
        "day", "calendar" -> Color.rgb(240, 199, 94)
        "list", "research" -> Color.rgb(46, 230, 200)
        "preview", "artifact" -> Color.rgb(154, 119, 239)
        "live" -> Color.rgb(255, 107, 94)
        "schedule", "job" -> Color.rgb(46, 230, 200)
        "secure", "security" -> Color.rgb(53, 217, 154)
        "approval", "device-proof" -> Color.rgb(179, 136, 255)
        "map" -> Color.rgb(75, 174, 137)
        "product" -> Color.rgb(211, 136, 92)
        "flight-hotel" -> Color.rgb(103, 137, 230)
        "mail" -> Color.rgb(83, 145, 221)
        "book" -> Color.rgb(203, 111, 140)
        "book-flow" -> Color.rgb(157, 116, 218)
        "connector" -> Color.rgb(77, 157, 165)
        "install" -> Color.rgb(46, 230, 200)
        "preference" -> Color.rgb(126, 145, 176)
        "size" -> Color.rgb(135, 125, 219)
        else -> Color.rgb(118, 145, 174)
    }

    fun checkpointRestoreFill(dark: Boolean): Int =
        if (dark) Color.rgb(62, 66, 72) else Color.rgb(178, 183, 190)
    fun checkpointRestoreInk(dark: Boolean): Int =
        if (dark) Color.rgb(226, 229, 233) else Color.rgb(38, 42, 48)
    /** Status inks — semantic hues KEPT; the light ok and
     *  warn inks are adjusted in vc99 to the steps the
     *  vc80 header recorded (#157D56 / #9F6108) because
     *  their pairs fell below 4.5:1 on the new grounds
     *  (header table). */
    fun ok(): Int = if (dark) Color.rgb(67, 185, 139) else Color.rgb(21, 125, 86)
    fun danger(): Int = if (dark) Color.rgb(255, 122, 107) else Color.rgb(180, 35, 24)
    fun warn(): Int = if (dark) Color.rgb(230, 182, 95) else Color.rgb(159, 97, 8)
    fun info(): Int = if (dark) Color.rgb(127, 168, 224) else Color.rgb(49, 93, 156)
    /** Status badge grounds — solid in both modes: the dark
     *  grounds are the solid composites of record, the light
     *  grounds the named pastel grounds. */
    fun okBg(): Int = if (dark) Color.rgb(27, 48, 50) else Color.rgb(232, 247, 239)
    fun warnBg(): Int = if (dark) Color.rgb(50, 47, 43) else Color.rgb(255, 245, 223)
    fun dangerBg(): Int = if (dark) Color.rgb(53, 39, 45) else Color.rgb(254, 236, 235)
    fun infoBg(): Int = if (dark) Color.rgb(35, 45, 62) else Color.rgb(234, 242, 255)
    /** Borders: the spec's dividers — Dark #424242 /
     *  Light #E5E5E5. The strong step is one step past it
     *  in the same neutral family (16 per channel, vc99):
     *  Dark #525252 (one step lighter) / Light #D5D5D5
     *  (one step darker — the old blue-grey #C8CFD8
     *  clashed with the spec's neutral family). */
    fun hairline(): Int = if (dark) Color.rgb(66, 66, 66) else Color.rgb(229, 229, 229)
    fun borderStrong(): Int = if (dark) Color.rgb(82, 82, 82) else Color.rgb(213, 213, 213)
    /** Scrims (NEW in vc99): black at fixed alpha, the
     *  same in both modes — tokenised from the literals
     *  the drawer and sheet sites carried before (the
     *  drawer scrim at 120, the softer wash at 70). */
    fun scrimStrong(): Int = Color.argb(120, 0, 0, 0)
    fun scrimSoft(): Int = Color.argb(70, 0, 0, 0)
    /**
     * Identity tile ground = the raised surface-2 step in
     * both modes. tile() has no remaining call site;
     * tileText() is still read by NovaConnectors as its
     * link ink and stays re-homed on accent() (T-6 choice,
     * kept) — from vc99 that makes it the mode accent
     * (charcoal in light / #ECEEF0 in dark), no longer a
     * blue; the pairing on tile() clears 13.29 / 11.51.
     */
    fun tile(): Int = surfaceAlt()
    fun tileText(): Int = accent()
    /**
     * Bubble fills (vc99 — the spec's chat rule):
     * hisBubble/userBubble = the subtle grey secondary
     * surface in both modes (Dark #2F2F2F / Light #F7F7F8;
     * the teal bubble-me and the chat-accent preset
     * override are retired); herBubble = the assistant
     * surface (Dark #212121 / Light #FFFFFF), worn with a
     * 1px line border at the render site (NovaUi.bubbleNova).
     */
    fun userBubble(): Int = if (dark) Color.rgb(47, 47, 47) else Color.rgb(247, 247, 248)
    fun hisBubble(): Int = if (dark) Color.rgb(47, 47, 47) else Color.rgb(247, 247, 248)
    fun herBubble(): Int = if (dark) Color.rgb(33, 33, 33) else Color.rgb(255, 255, 255)
    /** The composer field ground = the input ground. */
    fun composerFill(): Int = inputBg()
    /** Tab active state = the mode accent (Dark #ECEEF0 /
     *  Light charcoal #252B35). Inactive tabs wear muted
     *  (clears 4.5:1 on the tab bar surface in both modes:
     *  6.29 dark / 4.97 light). */
    fun tabActive(): Int = accent()
    fun tabInactive(): Int = muted()
    /** vc99 DISPOSITION OF RECORD: the tab-glow MECHANISM
     *  stays (NovaUi.tabGlowHalo paints this colour as a
     *  soft radial halo; the halo remains the selected tab
     *  row's only difference), but its vc82/vc87 bright-teal
     *  colour is SUPERSEDED by the premium-themes spec's
     *  grey selected-state language, and the token is
     *  mode-following from vc99: Dark #424242 (the dark
     *  divider step) / Light #E5E5E5 (the light divider
     *  step).
     *  vc205 (build 113): the selected tab row itself is
     *  REMOVED with the panel's TABS section (owner order,
     *  2026-11-30 06:09 EST) — the mechanism and this token
     *  stand defined with no call site, in the standing
     *  kept-defined form (see the tab 3D tokens below). */
    fun tabGlow(): Int = if (dark) Color.rgb(66, 66, 66) else Color.rgb(229, 229, 229)
    /** Terminal tokens alias the constant stay-dark set. */
    fun terminalBg(): Int = termBg()
    fun terminalText(): Int = termText()
    // vc60 G15 tab 3D tokens — kept DEFINED (ThemeFixture G15a
    // pins the names); the tab-key rendering that read them was
    // struck earlier. vc73: the steps re-base on the surface /
    // surface-2 / line steps of each mode. vc99 finding: still
    // NO call sites anywhere in src (names pinned only), so the
    // definitions are left as they stand — they already
    // delegate to the mode's surface / surfaceAlt / hairline,
    // which are the new spec family.
    fun tabCellTop(): Int = surface()
    fun tabCellBottom(): Int = surfaceAlt()
    fun tabCellHighlight(): Int = hairline()
    fun tabCellShadow(): Int = hairline()
    fun tabIconLight(): Int = text()
    fun tabIconShade(): Int = accent()

    // ---------- grounds (FLAT in both modes, Amendment 8) ----------
    // The ground is the single flat bg in both modes: no
    // gradient stops, no tint washes. The names are kept so
    // every call site compiles; all three stops ARE bg().
    fun groundTop(): Int = bg()
    fun groundBottom(): Int = bg()
    /* The logo's own spectrum (haloBlue/haloViolet) is NOT an
     * app surface: it is the pre-rendered glow of the owner's
     * logo artwork (DP-18 charter), kept as before. It paints
     * no surface, card or control. */
    fun haloBlue(): Int = Color.rgb(41, 121, 255)
    fun haloViolet(): Int = Color.rgb(138, 63, 252)

    // ---------- chat / panel tokens — FOLLOW THE MODE ----------
    fun spaceTop(): Int = bg()
    fun spaceMid(): Int = bg()
    fun spaceBottom(): Int = bg()
    /** Her message ink = the mode text (read on bubble-nova). */
    fun chatInk(): Int = text()
    /** His message ink — MODE-FOLLOWING from vc99 (his
     *  bubble is a subtle grey now, not the teal): Dark
     *  #FFFFFF on the #2F2F2F bubble (13.39:1) / Light the
     *  mode text #171B22 on the #F7F7F8 bubble (16.13:1).
     *  Before vc99 this was white in both modes, worn on
     *  the teal bubble. */
    fun hisInk(): Int = if (dark) Color.WHITE else text()
    /** Ice accent = the mode accent. */
    fun ice(): Int = accent()
    /** Panel step-icon tile = surface-2, both modes. */
    fun panelTile(): Int = surfaceAlt()
    /** Panel card (diff/terminal host) = the surface, both modes. */
    fun panelCard(): Int = surface()
    /** Monitor chrome fill — CONSTANT both modes (stay-dark
     *  exception): this chrome floats on the PC's streamed
     *  screen, never on interface ground. vc99: re-based on
     *  the new dark family — the dark secondary surface
     *  #2F2F2F. */
    fun monFill(): Int = Color.rgb(47, 47, 47)
    /** Monitor chrome stroke — constant, same reason: the
     *  new dark divider #424242. */
    fun monStroke(): Int = Color.rgb(66, 66, 66)
    /** ACCESS WITH CARE amber = the mode warning. */
    fun careAmber(): Int = warn()
    /** Terminal set — CONSTANT both modes (stay-dark
     *  exception), RE-BASED in vc99 on the new dark family:
     *  ground = the dark bg #212121, text = the dark ink
     *  #ECEEF0 (13.84:1 on the ground), accent = the dark
     *  info step #7FA8E0 held constant (6.58:1 on the
     *  ground; the bright teal it carried before is
     *  retired with the teal family). */
    fun termBg(): Int = Color.rgb(33, 33, 33)
    fun termText(): Int = Color.rgb(236, 238, 240)
    fun termAccent(): Int = Color.rgb(127, 168, 224)
    /** Live status dot = the mode success. */
    fun statusDot(): Int = ok()
    /** Diff semantics = the mode success / danger. */
    fun diffAdd(): Int = ok()
    fun diffDel(): Int = danger()
    /** The diff line grounds: the add/del ink at alpha 36
     *  over the bubble ground, composed here so no other
     *  file builds a colour (vc99 census; chat-render
     *  freeze root fix — NovaMainActivity's two argb
     *  composites tokenised into these). Composed by
     *  alpha replacement, not a new Color.argb site: the
     *  token source's only argb sites stay the two scrim
     *  tokens (vc73 L2). */
    fun diffAddBg(): Int = (36 shl 24) or (diffAdd() and 0x00FFFFFF)
    fun diffDelBg(): Int = (36 shl 24) or (diffDel() and 0x00FFFFFF)
    /** Syntax colours inside diff pills: the dark set as
     *  shipped; the light set is the earlier pair's darker
     *  syntax steps — every step clears 5.0:1 on its mode's
     *  surfaces (verified in the track-T2 report). */
    /** The step-line law's two inks (owner, 2026-11-22
     *  09:24–09:35 EST, "Law"): the under-logo doing-line's
     *  words in LIGHT SILVER #C9C9C9 (his final pick, 09:33
     *  EST) and its kind icon in her blue #8AB6FF. The vals
     *  below are those values of record — the DARK face's,
     *  byte-for-byte as he approved them. They live here, in
     *  the token source (the vc99 tokenisation law);
     *  NovaUnderLogo's seam reads them from here and carries
     *  no literals of its own.
     *
     *  FADE AMENDMENT (owner's phone report, 2026-11-25 —
     *  monitor Episode 31; his white theme): the two inks
     *  stood ABSOLUTE, the same in both themes — and on the
     *  light face the silver measures 1.55:1 on the bubble
     *  ground and the blue 1.92:1: the whole top zone washed
     *  out unreadable, the very failure the law's dress was
     *  picked to end on the dark face. The inks therefore
     *  FOLLOW THE MODE from this build, like every other
     *  text-bearing token since vc99: [stepText] / [stepIcon]
     *  are the one door, and their dark branches ARE the
     *  vals above — the dark face's dress stands exactly as
     *  approved, byte-for-byte. The light branches are the
     *  same roles read off the light face: the words take
     *  the silver's light step, rgb(69, 79, 99) — 8.23:1 on
     *  white, 7.69:1 on the bubble ground, the dark silver's
     *  own standing (8.09:1) on its ground — and the icon
     *  takes the light face's blue of record, [info] (the
     *  link ink's light step, #315D9C — 6.61:1 on white,
     *  6.18:1 on the bubble ground; the dark blue stands at
     *  6.51:1 on its ground). The FORM the law names — the
     *  bubble, the whole sentence, the icon beside the
     *  words — is untouched; only the ink adapts. */
    val stepTextArgb: Int = 0xFFC9C9C9.toInt()
    val stepIconArgb: Int = 0xFF8AB6FF.toInt()
    /** The doing-line's word ink, mode-following (fade
     *  amendment above): dark = the law's light silver
     *  itself; light = the silver's light step. */
    fun stepText(): Int = if (dark) stepTextArgb else Color.rgb(69, 79, 99)
    /** The doing-line's kind-icon ink, mode-following
     *  (fade amendment above): dark = the law's blue
     *  itself; light = the light face's blue of record. */
    fun stepIcon(): Int = if (dark) stepIconArgb else info()
    /** HIS ICON INKS (the appearance build): the two
     *  candidate inks NovaUserIconLogic.inkOn picks between
     *  for text standing on his picked colour — the letter
     *  in his icon circle and his message words on his
     *  bubble. They live here, in the token source (the
     *  vc99 tokenisation law), so NovaUserIcon carries no
     *  literals of its own. The dark candidate is PURE
     *  BLACK, not the face's #171B22 ink: measured over
     *  the eight identity colours, #171B22 tops out at
     *  4.16:1 on the amber pick (#A97114) — under the
     *  4.5:1 text floor with EITHER candidate — while
     *  black reads 5.06:1 there and changes no other
     *  pick's chosen ink (white still wins the other
     *  seven, at the same or better ratios). */
    val iconInkLight: Int = 0xFFFFFFFF.toInt()
    val iconInkDark: Int = 0xFF000000.toInt()
    /** The full-screen picture viewer's ground (the
     *  appearance build's tap-to-enlarge): pure black,
     *  tokenised here under the same law. */
    val imageViewerGround: Int = 0xFF000000.toInt()
    fun syntaxKw(): Int = if (dark) Color.rgb(196, 181, 253) else Color.rgb(109, 40, 217)
    fun syntaxStr(): Int = if (dark) Color.rgb(252, 211, 77) else Color.rgb(180, 83, 9)
    fun syntaxFn(): Int = if (dark) Color.rgb(125, 211, 252) else Color.rgb(3, 105, 161)
    fun syntaxNum(): Int = if (dark) Color.rgb(253, 164, 175) else Color.rgb(190, 18, 60)
    /** CHAT RENDER (2026-11-22): syntax Type rides the theme's
     *  gold step — [warn] itself, no new value (Dark #E6B65F /
     *  Light #9F6108, both proven inks) — the owner's approved
     *  preview showed types in gold. */
    fun syntaxType(): Int = warn()
    /** CHAT RENDER (2026-11-22): syntax Comment rides the
     *  theme's grey step — [muted] itself, no new value — the
     *  owner's approved preview showed comments in grey. */
    fun syntaxComment(): Int = muted()
    /** CHAT RENDER (2026-11-22): the one syntax-colour door —
     *  NovaSyntax's kinds onto the theme's set above. PLAIN
     *  code keeps the chat ink. */
    fun syntaxColor(kind: NovaSyntax.Kind): Int = when (kind) {
        NovaSyntax.Kind.KEYWORD -> syntaxKw()
        NovaSyntax.Kind.STRING -> syntaxStr()
        NovaSyntax.Kind.FUNCTION -> syntaxFn()
        NovaSyntax.Kind.NUMBER -> syntaxNum()
        NovaSyntax.Kind.TYPE -> syntaxType()
        NovaSyntax.Kind.COMMENT -> syntaxComment()
        NovaSyntax.Kind.PLAIN -> chatInk()
    }
    /** CHAT RENDER (2026-11-22): the link ink of record —
     *  a colour CLEARLY different from the words around it
     *  (owner order 2026-11-22 09:55 EST; before this, links
     *  wore accent(), which since vc99 is the mode's
     *  charcoal/white — body ink, not a link colour). Dark
     *  #8AB6FF is the exact blue of the owner's approved
     *  preview (7.9:1 on the dark bg); Light is the theme's
     *  existing info step #315D9C (6.9:1 on white). Every
     *  link path — hers, his, notes, streaming — reads this
     *  one token. */
    fun linkInk(): Int = if (dark) Color.rgb(138, 182, 255) else info()
    /** Option chips: the file's chip form — chip-bg fill
     *  (Dark #1C1F24 / Light #FFFFFF, the surface in both
     *  modes) with a 1px border; border = the mode accent;
     *  ink = the mode text; chosen = the accent. */
    fun optChipBg(): Int = surface()
    fun optChipBorder(): Int = accent()
    fun optChipInk(): Int = text()
    fun optChipOn(): Int = accent()
    /** Segmented control: track = surface-2; ON segment =
     *  the mode primary (Dark #ECEEF0 / Light charcoal),
     *  worn with the mode onPrimary ink. */
    fun segTrack(): Int = surfaceAlt()
    fun segOn(): Int = primary()
    /** Tab bar ground: the file's tab bar = the surface in
     *  both modes, separated by a 1px line border. */
    fun tabBarBg(): Int = surface()
    /** Send-glyph ink: white in both modes. Since vc82 the
     *  glyph renders BARE on the composer card (no disc),
     *  so this ink sits on the composerFill ground: 13.39:1
     *  on the dark #2F2F2F, but 1.07:1 on the light
     *  #F7F7F8. vc99 coordinator disposition (on W5's
     *  flag): the spec's light input carries a DARK send
     *  icon and its dark input a white one, so the light
     *  leg follows text() — the glyph is visible in both
     *  themes. (Renamed from the retired finish's mic
     *  token.) */
    fun sendInk(): Int = if (dark) Color.WHITE else text()

    // ---------- stay-dark Monitor / Terminal constants ----------
    // CONSTANT both modes (the standing stay-dark exception),
    // re-based in vc99 on the new dark family:
    /** Monitor window tile fill = the dark elevated step #303030. */
    fun winBg(): Int = Color.rgb(48, 48, 48)
    /** Monitor window tile border = the dark divider #424242. */
    fun winLine(): Int = Color.rgb(66, 66, 66)
    /** Monitor pill ground = the dark bg #212121. */
    fun monPillBg(): Int = Color.rgb(33, 33, 33)
    /** Monitor pill border = the dark divider #424242. */
    fun monPillLine(): Int = Color.rgb(66, 66, 66)
    /** Idle Monitor button fill = the dark elevated step #303030. */
    fun monBtnBg(): Int = Color.rgb(48, 48, 48)
    /** Driving button (constant): the green family, flat —
     *  fill = the dark success #43B98B, ink #04140A
     *  (7.71:1, verified in the track5 report). */
    fun driveBg(): Int = Color.rgb(67, 185, 139)
    fun driveInk(): Int = Color.rgb(4, 20, 10)
    /** Terminal chip family (stay-dark): on = the dark
     *  divider step #424242, off = the dark secondary
     *  surface #2F2F2F. */
    fun termChipBg(): Int = Color.rgb(66, 66, 66)
    fun termChipAltBg(): Int = Color.rgb(47, 47, 47)

    // ---------- steps editor set (stay-dark, vc93 A4-4) ----------
    // The vc91 steps surface's boxed VS Code palette, moved
    // here from NovaStepsView (vc93): a named CONSTANT set,
    // byte-identical values, dark in BOTH themes per the
    // steps law's VS Code / real-editor look (see the
    // stay-dark exception note in this file's header, beside
    // the termBg family). These colours are worn only
    // inside the steps surface's own dark boxes (editor
    // block, terminal block, status bar, badges, spinner) —
    // never flat on the chat ground. The file-badge colours
    // and the ring spinner's paints live here with the set
    // for the same reason.
    object VsCode {
        val BORDER: Int = 0xFF3C3C3C.toInt()
        val SQUARE_BG: Int = 0xFF252526.toInt()
        val TERM_BG: Int = 0xFF0C0C0C.toInt()
        val EDITOR_BG: Int = 0xFF1E1E1E.toInt()
        val TAB_BG: Int = 0xFF252526.toInt()
        val INK: Int = 0xFFCCCCCC.toInt()
        val MUTED: Int = 0xFF8B8B8B.toInt()
        val ACCENT: Int = 0xFF007ACC.toInt()
        val GUTTER: Int = 0xFF6E7681.toInt()
        val ADD_BG: Int = 0xFF1C3323.toInt()
        val ADD_INK: Int = 0xFFA9E5B8.toInt()
        val DEL_BG: Int = 0xFF3A1F22.toInt()
        val DEL_INK: Int = 0xFFF0A9A4.toInt()
        val DEP_NAME: Int = 0xFF9D9D9D.toInt()
        val TRACK_BG: Int = 0xFF2A2A2A.toInt()
        val PULSE: Int = 0xFF6E97E8.toInt()
        /** File-badge fills (the step badge / editor tab). */
        val BADGE_KOTLIN: Int = 0xFF7F52FF.toInt()
        val BADGE_MD: Int = 0xFF1B4B8F.toInt()
        val BADGE_APK: Int = 0xFF2EA043.toInt()
        /** The status bar's second ink (vc99: tokenised from
         *  the literal NovaStepsView carried — white at
         *  alpha 217, worn on the ACCENT status bar beside
         *  the solid-white primary ink). */
        val STATUS_INK: Int = 0xD9FFFFFF.toInt()
    }

    // The three FLAT step inks (vc93 A2-5): the tell line,
    // the tool-name tag and site links sit directly on the
    // chat ground, NOT inside a VsCode box, so they follow
    // the mode. Dark mode keeps the exact vc91 VS values;
    // light mode deepens each within its own family until
    // it reads on the White Professional ground at its worn
    // size (tell 13sp, tag 10sp, link 11.5sp).
    /** Step tell ink: dark #A9C6E8 / light deepened blue #1E4FA3. */
    fun vsTell(): Int = if (dark) 0xFFA9C6E8.toInt() else 0xFF1E4FA3.toInt()
    /** Step tool-tag ink: dark #4EC9B0 / light deep green
     *  #156534 (vc99: the teal light leg is retired with the
     *  teal family; the green keeps the tool ink distinct
     *  from the tell/link blues — 7.14:1 on white). */
    fun vsTool(): Int = if (dark) 0xFF4EC9B0.toInt() else 0xFF156534.toInt()
    /** Step site-link ink: dark #3794FF / light deepened accent blue #0B57D0. */
    fun vsLink(): Int = if (dark) 0xFF3794FF.toInt() else 0xFF0B57D0.toInt()
    // ---------- vc215 §ICON + §STEPS-VSCODE: her logo colour family ----------
    // The braille spinner's cycle and the rail/seat label ink
    // (owner picks, settled 2026-12-01; preview of record
    // ~/workspace/your_files/Nova-Everything-Preview.html):
    // the violet family of her logo mark, in the preview's
    // own order. The cycle is a CONSTANT set (the spinner
    // turns through it in both themes, as her logo keeps its
    // own colours in both themes); the LABEL door follows
    // the mode — the mid violet on the dark ground, the deep
    // violet on the light ground — so a label reads at its
    // worn size on either ground.
    /** Her logo colours, the spinner's cycle of record. */
    val LOGO_CYCLE_HEX: List<String> =
        listOf("#8B7CF6", "#A78BFA", "#C4B5FD", "#E8EAF2", "#6D5DF0")
    /** Her logo colours parsed for the spinner's paints. */
    val LOGO_CYCLE: List<Int> = LOGO_CYCLE_HEX.map { hex ->
        (0xFF000000L or hex.removePrefix("#").toLong(16)).toInt()
    }
    /** Step/seat label ink in her logo family: dark #A78BFA / light deepened violet #6D5DF0. */
    fun logoLabel(): Int = if (dark) 0xFFA78BFA.toInt() else 0xFF6D5DF0.toInt()
    /** VS Code count green (the pics' +N): dark #89D185 / light deepened #177245. */
    fun vsAddCount(): Int = if (dark) 0xFF89D185.toInt() else 0xFF177245.toInt()
    /** VS Code count red (the pics' −N): dark #F48771 / light deepened #C42B1C. */
    fun vsDelCount(): Int = if (dark) 0xFFF48771.toInt() else 0xFFC42B1C.toInt()
    /**
     * The chat screen's strip ground — the zone behind the
     * composer / model bar / files pill. It is the mode ground
     * itself in both modes (flat), so the strip continues the
     * thread's ground with no seam. Chat-screen chrome sites
     * in NovaMainActivity read this; page screens never do.
     */
    fun chatStripGround(): Int = bg()
    /**
     * Her page is a mode sheet: the surface in both modes,
     * and its muted ink is the mode muted.
     */
    fun herSheetGround(): Int = surface()
    /** Muted ink ON her sheet = the mode muted. */
    fun herSheetMuted(): Int = muted()

    /** Apply the appearance — the stored pick is applied
     *  here, the single point where it ever has been. Reads
     *  the settings key "theme" ("dark" | "light" |
     *  "system", default "dark"; the legacy value "white"
     *  reads as Light). vc88 CHANGE 9: the three-way
     *  Appearance of record (Dark / White / System) is real
     *  — "system" follows the device's night mode through
     *  [deviceNight]; an unreadable device mode falls back
     *  to Dark, and any other unknown value falls back to
     *  the Dark default, exactly as before. The
     *  "chatAccent" preset key is read alongside. */
    fun applyFromStore() {
        val s = NovaStore.settings()
        val pick = s.optString("theme", "dark")
        dark = when (pick) {
            "light", "white" -> false
            // System mode was removed from Appearance; migrate
            // an older saved value to the explicit Dark choice.
            "system" -> {
                s.put("theme", "dark")
                NovaStore.saveSoon()
                true
            }
            else -> true
        }
        chatAccentPick = s.optString("chatAccent", "")
    }

    /** The device-night seam for the System pick: true when
     *  the device is in night mode. Pure over the raw
     *  uiMode night bits so fixtures pin it without a
     *  Context: UI_MODE_NIGHT_YES = 0x20, MASK = 0x30. */
    fun systemDark(uiMode: Int): Boolean =
        (uiMode and 0x30) == 0x20

    /** The live device read for [systemDark]; Dark when the
     *  app context or its configuration is unreadable (the
     *  named fallback — System never guesses Light). */
    fun deviceNight(): Boolean {
        // appCtx is lateinit: reading it before initialisation throws
        // (an elvis cannot guard a lateinit) — the vc60 G11 idiom applies:
        // unreachable context reads as the named fallback, Dark.
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return true
        }
        return systemDark(ctx.resources.configuration.uiMode)
    }

    /** Public live read of the device's night mode, for
     *  callers that must compare the applied [dark] state
     *  against the system (vc99: NovaMainActivity's System
     *  pick re-check). Same semantics as [deviceNight]:
     *  an unreadable context reads as Dark (true). */
    fun systemDarkNow(): Boolean = deviceNight()

    /** A property-style view of the same tokens, for screens that
     *  hold a theme handle (t.text, t.surface, ...). Delegates to
     *  the functions above so both dialects always agree. */
    class Tokens {
        val bg: Int get() = bg()
        val surface: Int get() = surface()
        val surfaceAlt: Int get() = surfaceAlt()
        val surfaceElevated: Int get() = NovaTheme.surfaceElevated()
        val scrimStrong: Int get() = NovaTheme.scrimStrong()
        val scrimSoft: Int get() = NovaTheme.scrimSoft()
        val card: Int get() = card()
        val text: Int get() = text()
        val muted: Int get() = muted()
        val faint: Int get() = faint()
        val accent: Int get() = accent()
        val accentDeep: Int get() = accentDeep()
        val ok: Int get() = ok()
        val danger: Int get() = danger()
        val warn: Int get() = warn()
        val hairline: Int get() = hairline()
        val tile: Int get() = tile()
        val tileText: Int get() = tileText()
        val userBubble: Int get() = userBubble()
        val terminalBg: Int get() = terminalBg()
        val tabCellTop: Int get() = NovaTheme.tabCellTop()
        val tabCellBottom: Int get() = NovaTheme.tabCellBottom()
        val tabCellHighlight: Int get() = NovaTheme.tabCellHighlight()
        val tabCellShadow: Int get() = NovaTheme.tabCellShadow()
        val tabIconLight: Int get() = NovaTheme.tabIconLight()
        val tabIconShade: Int get() = NovaTheme.tabIconShade()
        val tabGlow: Int get() = NovaTheme.tabGlow()
        val terminalText: Int get() = terminalText()
        val groundTop: Int get() = NovaTheme.groundTop()
        val groundBottom: Int get() = NovaTheme.groundBottom()
        val hisBubble: Int get() = NovaTheme.hisBubble()
        val herBubble: Int get() = NovaTheme.herBubble()
        val composerFill: Int get() = NovaTheme.composerFill()
        val tabActive: Int get() = NovaTheme.tabActive()
        val tabInactive: Int get() = NovaTheme.tabInactive()
        val inputBg: Int get() = NovaTheme.inputBg()
        val primary: Int get() = NovaTheme.primary()
        val primaryPressed: Int get() = NovaTheme.primaryPressed()
        val onPrimary: Int get() = NovaTheme.onPrimary()
        val secondaryFill: Int get() = NovaTheme.secondaryFill()
        val secondaryText: Int get() = NovaTheme.secondaryText()
        val borderStrong: Int get() = NovaTheme.borderStrong()
        val okBg: Int get() = NovaTheme.okBg()
        val warnBg: Int get() = NovaTheme.warnBg()
        val dangerBg: Int get() = NovaTheme.dangerBg()
        val info: Int get() = NovaTheme.info()
        val infoBg: Int get() = NovaTheme.infoBg()
        // Constant-space names — same names, mode-following values.
        val spaceTop: Int get() = NovaTheme.spaceTop()
        val spaceMid: Int get() = NovaTheme.spaceMid()
        val spaceBottom: Int get() = NovaTheme.spaceBottom()
        val chatInk: Int get() = NovaTheme.chatInk()
        val hisInk: Int get() = NovaTheme.hisInk()
        val ice: Int get() = NovaTheme.ice()
        val panelTile: Int get() = NovaTheme.panelTile()
        val panelCard: Int get() = NovaTheme.panelCard()
        val monFill: Int get() = NovaTheme.monFill()
        val monStroke: Int get() = NovaTheme.monStroke()
        val careAmber: Int get() = NovaTheme.careAmber()
        val termBg: Int get() = NovaTheme.termBg()
        val termText: Int get() = NovaTheme.termText()
        val termAccent: Int get() = NovaTheme.termAccent()
        val statusDot: Int get() = NovaTheme.statusDot()
        val diffAdd: Int get() = NovaTheme.diffAdd()
        val diffDel: Int get() = NovaTheme.diffDel()
        val syntaxKw: Int get() = NovaTheme.syntaxKw()
        val syntaxStr: Int get() = NovaTheme.syntaxStr()
        val syntaxFn: Int get() = NovaTheme.syntaxFn()
        val syntaxNum: Int get() = NovaTheme.syntaxNum()
        val optChipBg: Int get() = NovaTheme.optChipBg()
        val optChipBorder: Int get() = NovaTheme.optChipBorder()
        val optChipInk: Int get() = NovaTheme.optChipInk()
        val optChipOn: Int get() = NovaTheme.optChipOn()
        val segTrack: Int get() = NovaTheme.segTrack()
        val segOn: Int get() = NovaTheme.segOn()
        val tabBarBg: Int get() = NovaTheme.tabBarBg()
        val sendInk: Int get() = NovaTheme.sendInk()
        val winBg: Int get() = NovaTheme.winBg()
        val winLine: Int get() = NovaTheme.winLine()
        val monPillBg: Int get() = NovaTheme.monPillBg()
        val monPillLine: Int get() = NovaTheme.monPillLine()
        val monBtnBg: Int get() = NovaTheme.monBtnBg()
        val driveBg: Int get() = NovaTheme.driveBg()
        val driveInk: Int get() = NovaTheme.driveInk()
        val termChipBg: Int get() = NovaTheme.termChipBg()
        val termChipAltBg: Int get() = NovaTheme.termChipAltBg()
        val chatStripGround: Int get() = NovaTheme.chatStripGround()
        val herSheetGround: Int get() = NovaTheme.herSheetGround()
        val herSheetMuted: Int get() = NovaTheme.herSheetMuted()
    }

    fun of(ctx: android.content.Context): Tokens = Tokens()
}
