package com.nova.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * NovaUi — small programmatic-view toolkit for the native face.
 * Everything here is drawn by Android's own view system (the whole
 * point of the rebuild: no browser engine between the owner and
 * the pixels). Shapes mirror the shipped page: rounded cards,
 * hairline separators, pill buttons.
 */
object NovaUi {
    /** Step/activity icons: the glyph for what a step actually
     *  used (owner rule 2026-11-13 — no checkmarks). Unknown
     *  names fall back to EMPTY (vc60 G4: the old "✦" default
     *  could resurrect a star beside any unmapped step). */
    fun iconGlyph(name: String): String = when (name) {
        "folder" -> "🗂"
        "file", "code" -> "📄"
        "terminal", "shell" -> "⌨"
        "package", "build" -> "📦"
        "photo", "image" -> "🖼"
        "mail" -> "✉"
        "download" -> "⬇"
        "upload" -> "⬆"
        "monitor", "screen" -> "🖥"
        "brain", "model" -> "🧠"
        "shield", "gate", "lock" -> "🛡"
        "link", "pc" -> "🔗"
        "phone" -> "📱"
        "search", "web" -> "🔍"
        "clock", "wait" -> "⏳"
        "wrench", "tool" -> "🔧"
        // Automation + door icons: a step wears the icon of the
        // tool it actually used — these names are what the
        // automation engine and the chat doors emit.
        "tap", "clickText" -> "👆"
        "swipe" -> "↔"
        "keyboard", "typeText" -> "⌨"
        "eye", "readScreen" -> "👁"
        "apps", "openApp" -> "▦"
        "automation" -> "🤖"
        "call" -> "📞"
        "flash", "flashlight" -> "🔦"
        "calendar" -> "📅"
        "location", "pin" -> "📍"
        "video" -> "🎬"
        else -> ""
    }

    fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun sp(ctx: Context, v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, ctx.resources.displayMetrics)

    fun rounded(color: Int, radiusDp: Int, ctx: Context, strokeColor: Int? = null): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = dp(ctx, radiusDp).toFloat()
        d.setColor(color)
        if (strokeColor != null) d.setStroke(dp(ctx, 1), strokeColor)
        return d
    }

    /** A stroked circle (the Muse composer's circled + button).
     *  vc62 J5: [strokeWidthDp] defaults to the historical 1dp so
     *  every existing caller is unchanged; the flat face's hairline
     *  circles (menu button, + button) pass the spec's 1.5dp. */
    fun circle(ctx: Context, fillColor: Int, strokeColor: Int? = null, strokeWidthDp: Float = 1f): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.OVAL
        d.setColor(fillColor)
        if (strokeColor != null) d.setStroke((dp(ctx, 1) * strokeWidthDp).toInt().coerceAtLeast(1), strokeColor)
        return d
    }

    // ---------- vc73 AMENDMENT 8: the STANDARD LOOK builders ----------
    // The flat finish (owner order 2026-11-18 04:44 EST; the
    // Standard Look of record): every surface below is ONE
    // solid fill with a plain 1px border in the line token
    // (or the surface's own named border token). No layered
    // painters, no inset highlights, no glow, no shadow, no
    // translucency — the retired glossy builders and their
    // helpers are deleted, not wrapped.

    /** The thread ground: the single flat mode bg. */
    fun groundDrawable(ctx: Context): GradientDrawable = rounded(NovaTheme.bg(), 0, ctx)

    /** Card: solid surface fill, 1px line border. */
    fun flatCard(ctx: Context, radiusDp: Int, borderColor: Int = NovaTheme.hairline()): GradientDrawable =
        rounded(NovaTheme.card(), radiusDp, ctx, borderColor)

    /** Premium card (owner order 2026-12-13, AAA pass): subtle
     *  vertical sheen card -> surfaceAlt, generous 18dp radius,
     *  hairline rim. Theme-aware in both modes; elevation 0. */
    fun premiumCard(ctx: Context): GradientDrawable {
        // Muse-style premium (owner order 2026-12-13): big soft
        // corners, clean sheen fill (surfaceAlt -> card), rim
        // faded to a whisper. Elevation stays 0 (flat law).
        val d = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(NovaTheme.surfaceAlt(), NovaTheme.card()))
        d.cornerRadius = dp(ctx, 16).toFloat() // skill: cards 12-16dp radius
        // Rim tinted from the logo scheme (owner order
        // 2026-12-13): azure #2E7CF6 at a whisper alpha.
        d.setStroke(dp(ctx, 1), android.graphics.Color.argb(110, 46, 124, 246))
        return d
    }

    /** Panel: solid surface-2 fill, 1px line border (drawer
     *  rows, tiles, pills, panel surfaces). */
    fun flatPanel(ctx: Context, radiusDp: Int, borderColor: Int = NovaTheme.hairline()): GradientDrawable =
        rounded(NovaTheme.surfaceAlt(), radiusDp, ctx, borderColor)

    /** Secondary button: solid secondary fill, 1px line border. */
    fun flatSecondary(ctx: Context, radiusDp: Int, borderColor: Int = NovaTheme.hairline()): GradientDrawable =
        rounded(NovaTheme.secondaryFill(), radiusDp, ctx, borderColor)

    /** Input: solid input ground, 1px line border. */
    fun flatInput(ctx: Context, radiusDp: Int, borderColor: Int = NovaTheme.hairline()): GradientDrawable =
        rounded(NovaTheme.inputBg(), radiusDp, ctx, borderColor)

    /** Primary button: solid deep-teal fill, border in the
     *  same teal (the preview's primary button form). */
    fun flatPrimary(ctx: Context, radiusDp: Int, borderColor: Int = NovaTheme.primary()): GradientDrawable =
        rounded(NovaTheme.primary(), radiusDp, ctx, borderColor)

    /** Danger button: solid danger ground, danger border. */
    fun flatDanger(ctx: Context, radiusDp: Int): GradientDrawable =
        rounded(NovaTheme.dangerBg(), radiusDp, ctx, NovaTheme.danger())

    /** Option chip: solid chip-bg fill, chip border. */
    fun flatChip(ctx: Context, radiusDp: Int): GradientDrawable =
        rounded(NovaTheme.optChipBg(), radiusDp, ctx, NovaTheme.optChipBorder())

    /** A flat disc: one solid fill, optional 1px border. */
    fun flatCircle(ctx: Context, fill: Int, borderColor: Int? = null): GradientDrawable =
        circle(ctx, fill, borderColor)

    /** Panel disc (header buttons, close discs): surface-2. */
    fun flatCirclePanel(ctx: Context): GradientDrawable =
        circle(ctx, NovaTheme.surfaceAlt(), NovaTheme.hairline())

    /** Card disc: surface fill. */
    fun flatCircleCard(ctx: Context): GradientDrawable =
        circle(ctx, NovaTheme.card(), NovaTheme.hairline())

    /** The send disc (the file's .send): deep teal, white ink
     *  at the site (NovaTheme.sendInk). */
    fun flatCircleSend(ctx: Context): GradientDrawable =
        circle(ctx, NovaTheme.primary(), null)

    /** vc82 (owner order 2026-11-18): the TAB GLOW — a pale,
     *  soft radial halo, worn until vc205 by the current tab
     *  row (NovaScreens.panelTabRow, deleted with the panel's
     *  TABS section by owner order, 2026-11-30 06:09 EST);
     *  the primitive stands uncalled now, kept as the theme's
     *  halo paint of record. The one ordered exception
     *  to this section's no-glow rule, for this one surface:
     *  the gradient is built from the theme-independent
     *  NovaTheme.tabGlow colour, so the glow is identical in
     *  both themes — bright teal at 35% in the centre, easing
     *  through 10% to transparent at the rim, inside the
     *  row's 16dp rounded form. No border, no elevation:
     *  light, not a surface. (API 26–28 has no code-set
     *  radial gradient on GradientDrawable; those levels
     *  wear the same wash at a flat 18% — the devices of
     *  record run API 36+ and take the graded halo.) */
    fun tabGlowHalo(ctx: Context): GradientDrawable {
        val c = NovaTheme.tabGlow()
        val r = android.graphics.Color.red(c)
        val g = android.graphics.Color.green(c)
        val b = android.graphics.Color.blue(c)
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = dp(ctx, 16).toFloat()
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            d.gradientType = GradientDrawable.RADIAL_GRADIENT
            d.setGradientRadius(dp(ctx, 120).toFloat())
            d.colors = intArrayOf(
                android.graphics.Color.argb(0x59, r, g, b),
                android.graphics.Color.argb(0x1A, r, g, b),
                android.graphics.Color.argb(0x00, r, g, b)
            )
        } else {
            d.setColor(android.graphics.Color.argb(0x2E, r, g, b))
        }
        return d
    }

    /** Monitor window tile (stay-dark): solid winBg fill,
     *  winLine border, on the new dark token set. */
    fun flatWin(ctx: Context, radiusDp: Int): GradientDrawable =
        rounded(NovaTheme.winBg(), radiusDp, ctx, NovaTheme.winLine())

    /** Monitor pill (stay-dark): solid monPillBg fill,
     *  monPillLine border. */
    fun flatMonPill(ctx: Context, radiusDp: Int = 999): GradientDrawable =
        rounded(NovaTheme.monPillBg(), radiusDp, ctx, NovaTheme.monPillLine())

    /** Idle Monitor button (stay-dark): solid monBtnBg fill,
     *  monPillLine border. */
    fun flatMonBtn(ctx: Context, radiusDp: Int): GradientDrawable =
        rounded(NovaTheme.monBtnBg(), radiusDp, ctx, NovaTheme.monPillLine())

    /** Driving button (stay-dark, constant): solid driveBg
     *  fill, border in the same green. */
    fun flatDrive(ctx: Context, radiusDp: Int): GradientDrawable =
        rounded(NovaTheme.driveBg(), radiusDp, ctx, NovaTheme.driveBg())

    /** The stay-dark terminal ground: the solid dark bg. */
    fun termGround(ctx: Context, radiusDp: Int = 0, strokeColor: Int? = null): GradientDrawable =
        rounded(NovaTheme.termBg(), radiusDp, ctx, strokeColor)

    /** Terminal-family chip (stay-dark): the on/off chip fills,
     *  caller's stroke kept. */
    fun flatTermChip(ctx: Context, radiusDp: Int, on: Boolean, strokeColor: Int): GradientDrawable =
        rounded(if (on) NovaTheme.termChipBg() else NovaTheme.termChipAltBg(), radiusDp, ctx, strokeColor)

    /** Drawer / panel ground: the solid ELEVATED surface
     *  (a ground, not a surface — no border). vc99: this
     *  factory grounds the surfaces that sit OVER the page —
     *  the slide-over drawer/panel and every dialog sheet
     *  column built on it (step detail, job-card editors,
     *  diff index, systems door) — so it reads the elevated
     *  token, not card(): in Dark the elevated step is what
     *  separates an overlay's ground from the page ground
     *  beneath it. */
    fun panelGround(ctx: Context): GradientDrawable = rounded(NovaTheme.surfaceElevated(), 0, ctx)

    /** Her page ground: the solid mode bg. */
    fun herGround(ctx: Context): GradientDrawable = rounded(NovaTheme.bg(), 0, ctx)

    /** Bottom sheet (model picker): solid ELEVATED surface
     *  fill (vc99 — a sheet sits over the page, so it wears
     *  the elevated token, not card()), 1px line border, the
     *  sheet's own corner shape — 18dp top corners, square
     *  bottom corners. */
    fun flatSheet(ctx: Context): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadii = floatArrayOf(18f, 18f, 18f, 18f, 0f, 0f, 0f, 0f)
            .map { dp(ctx, it.toInt()).toFloat() }.toFloatArray()
        d.setColor(NovaTheme.surfaceElevated())
        d.setStroke(dp(ctx, 1), NovaTheme.hairline())
        return d
    }

    // ---------- chat bubbles (Amendment 8, the file's form) ----------
    // Radius ~10dp with ONE 3dp corner, no tail. His: filled
    // deep teal, no border, the 3dp corner at bottom-right.
    // Nova's: bubble-nova fill with a 1px line border, the
    // 3dp corner at bottom-left. Alignment lives at the
    // render site (his END, hers START).

    /** His bubble: solid bubble-me teal, 10dp corners with a
     *  3dp bottom-right corner, no border. */
    fun bubbleMe(ctx: Context): GradientDrawable = bubbleMe(ctx, NovaTheme.hisBubble())

    /** His bubble in a named fill — the Appearance build's
     *  form: his messages wear HIS colour (the account
     *  record's pick; NovaUserIconLogic carries the wire).
     *  Same shape, same corners; only the fill differs. */
    fun bubbleMe(ctx: Context, fill: Int): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        // cornerRadii order: TL, TR, BR, BL (x,y pairs).
        // vc206 (Section D): the radii ride his bubble-roundness
        // scale (NovaSettingsLook.roundScale; 1.0 = today's exact
        // corners, the default).
        val rs = NovaSettingsLook.roundScale()
        d.cornerRadii = floatArrayOf(10f, 10f, 10f, 10f, 3f, 3f, 10f, 10f)
            .map { dp(ctx, (it * rs).toInt()).toFloat() }.toFloatArray()
        d.setColor(fill)
        return d
    }

    /** Nova's bubble: solid bubble-nova fill, 1px line
     *  border, 10dp corners with a 3dp bottom-left corner. */
    fun bubbleNova(ctx: Context): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadii = floatArrayOf(10f, 10f, 10f, 10f, 10f, 10f, 3f, 3f)
            .map { dp(ctx, (it * NovaSettingsLook.roundScale()).toInt()).toFloat() }.toFloatArray()
        d.setColor(NovaTheme.herBubble())
        d.setStroke(dp(ctx, 1), NovaTheme.hairline())
        return d
    }

    /** Nova's bubble in a named fill — the message-colours
     *  form (owner order 2026-11-26): her messages wear
     *  HIS pick for her side when one stands (the fill is
     *  resolved by NovaBubbleColourLogic off his account
     *  record). Same shape, same corners, same 1px line
     *  border; only the fill differs. */
    fun bubbleNova(ctx: Context, fill: Int): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadii = floatArrayOf(10f, 10f, 10f, 10f, 10f, 10f, 3f, 3f)
            .map { dp(ctx, (it * NovaSettingsLook.roundScale()).toInt()).toFloat() }.toFloatArray()
        d.setColor(fill)
        d.setStroke(dp(ctx, 1), NovaTheme.hairline())
        return d
    }


    // vc90 Change 2 (owner order 2026-11-18 20:44 EST): the
    // logo halo renderer (haloBitmap + its cache) is REMOVED
    // with the floating logo's working glow entire — nothing
    // renders a halo for the mark in any state.

    // ---------- the mode ground (vc73 Amendment 8) ----------
    // The ground is ONE flat solid — the mode bg — in both
    // modes and at both strengths. The pre-rendered bitmap
    // painter and its caches are deleted with the retired
    // finish; [panel] stays in the signature for the call
    // sites' sake (panel and chat grounds coincide).

    /**
     * The mode ground as a Drawable (contract name): a solid
     * fill of the mode bg, nothing else drawn.
     */
    fun spaceGround(ctx: Context, panel: Boolean): android.graphics.drawable.Drawable =
        rounded(NovaTheme.bg(), 0, ctx)

    /** Serif display text — the Muse title treatment (the
     *  preview's Georgia "Nova"), via the platform serif face. */
    fun serifText(ctx: Context, s: String, sizeSp: Float = 19f, color: Int = NovaTheme.text(), bold: Boolean = true): TextView {
        val tv = TextView(ctx)
        tv.text = s
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.setTextColor(color)
        tv.typeface = Typeface.create(Typeface.SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        return tv
    }

    /**
     * A Feather-style line icon from res/drawable, resolved by
     * name (this build route generates no app R class — the same
     * route the shipped GitHub mark takes), tinted at the use
     * site. Returns null when the resource is absent so callers
     * can fall back to a glyph.
     */
    fun lineIcon(ctx: Context, resName: String, sizeDp: Int, tint: Int): android.widget.ImageView? {
        val id = iconResId(ctx, resName)
        if (id == 0) return null
        val iv = android.widget.ImageView(ctx)
        iv.setImageResource(id)
        iv.setColorFilter(tint)
        iv.layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        return iv
    }

    /**
     * A two-pass line icon for the face track (vc60): the same
     * drawable drawn twice in a FrameLayout stack — a shade pass
     * tinted [shadeTint] offset (0, +1dp) under a light pass
     * tinted [lightTint] at (0, 0) — giving the raised/3D read.
     * Returns null on a missing resource exactly like [lineIcon],
     * so callers keep their glyph fallback.
     */
    fun lineIconPair(ctx: Context, resName: String, sizeDp: Int, lightTint: Int, shadeTint: Int): View? {
        val id = iconResId(ctx, resName)
        if (id == 0) return null
        val size = dp(ctx, sizeDp)
        val frame = android.widget.FrameLayout(ctx)
        frame.layoutParams = LinearLayout.LayoutParams(size, size)
        val shade = android.widget.ImageView(ctx)
        shade.setImageResource(id)
        shade.setColorFilter(shadeTint)
        val shadeLp = android.widget.FrameLayout.LayoutParams(size, size)
        shadeLp.topMargin = dp(ctx, 1)
        frame.addView(shade, shadeLp)
        val light = android.widget.ImageView(ctx)
        light.setImageResource(id)
        light.setColorFilter(lightTint)
        frame.addView(light, android.widget.FrameLayout.LayoutParams(size, size))
        return frame
    }

    // ---------- her mark (owner orders F-W + F-X, 2026-11-16) ----------
    // Nova has NO character face: wherever she shows an image it
    // is the owner's logo — assets/nova-logo.png, the
    // BACKGROUND-REMOVED mark of record (true PNG/RGBA, the black
    // knocked out to transparency, glow preserved; SHA-256
    // 7da94205c460ddc25d78e3885791ab6cbab7ad67e11f1691e8349077e74224eb).
    // The mark is NEVER redrawn, recoloured, cropped or set on a
    // tile/disc — F-X supersedes F-W's black-tile handling: every
    // surface shows the cleared logo directly.
    // vc66 F7 re-verified EVERY render site against the owner's
    // transparent-background law: logoBitmap/logoTile add no
    // background; the floating N's light-mode black chip (the
    // last background at any site) is removed in
    // NovaMainActivity; the working halo is a GLOW shown only
    // while she works (its view is GONE at rest — at rest the
    // mark carries at most a soft drop-shadow), never a
    // background. (Historical: a melted space logo form was
    // RETIRED by the flat-dark ruling, 2026-11-17 — on a flat
    // ground the melted disc would read as a nebula disc; the
    // mark is THIS transparent artwork (logoBitmap). The work
    // panel that carried the old form is itself deleted,
    // vc73 Amendment 9.) The
    // launcher icon's black adaptive-icon background layer is
    // the icon's own OS canvas (F-X ruling), not an in-app
    // surface.

    @Volatile private var logoCache: Bitmap? = null
    @Volatile private var logoTried = false

    /** vc93 A2-3(1): drawable resource ids resolved by
     *  [lineIcon] / [lineIconPair], cached by name beside
     *  [logoCache] — getIdentifier is a string lookup and
     *  the chat renderer re-resolves every icon on every
     *  rebuild; the cache makes a hit a map read. Behaviour
     *  is identical on miss and hit (0 stays 0 = absent). */
    private val lineIconCache = HashMap<String, Int>()

    private fun iconResId(ctx: Context, resName: String): Int {
        synchronized(lineIconCache) {
            lineIconCache[resName]?.let { return it }
        }
        val id = ctx.resources.getIdentifier(resName, "drawable", ctx.packageName)
        synchronized(lineIconCache) { lineIconCache[resName] = id }
        return id
    }

    /**
     * vc93 A3-12 (shared contract): a row's press feedback —
     * a [StateListDrawable] whose default state is a
     * transparent rounded fill (corner radius [radiusDp])
     * and whose pressed state (android.R.attr.state_pressed)
     * is a [pressedColor] rounded fill at the same radius.
     * Worn as a row's foreground where the row already has a
     * background, and as its background where it has none.
     */
    fun rowPress(ctx: Context, radiusDp: Int, pressedColor: Int): StateListDrawable {
        val normal = GradientDrawable()
        normal.shape = GradientDrawable.RECTANGLE
        normal.cornerRadius = dp(ctx, radiusDp).toFloat()
        normal.setColor(android.graphics.Color.TRANSPARENT)
        val pressed = GradientDrawable()
        pressed.shape = GradientDrawable.RECTANGLE
        pressed.cornerRadius = dp(ctx, radiusDp).toFloat()
        pressed.setColor(pressedColor)
        val out = StateListDrawable()
        out.addState(intArrayOf(android.R.attr.state_pressed), pressed)
        out.addState(intArrayOf(), normal)
        return out
    }

    /** The owner's cleared logo, decoded once from assets and
     *  cached. Null only when the asset cannot be decoded at all. */
    fun logoBitmap(ctx: Context): Bitmap? {
        logoCache?.let { return it }
        if (logoTried) return null
        logoTried = true
        val bmp = try {
            ctx.assets.open("nova-logo.png").use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            null
        }
        logoCache = bmp
        return bmp
    }

    /**
     * The cleared logo as a plain transparent holder, sized
     * [sizeDp] square: fit-centre, no crop, no background, no
     * padding — the whole artwork is always visible, unaltered,
     * floating on whatever surface hosts it. [radiusDp] is kept
     * in the signature from the helper's first (F-W) shape so
     * consumers written against it still compile; under F-X it
     * draws nothing (there is no tile to round). Returns an empty
     * transparent view of the same size only if the asset failed
     * to decode — a surface never shows a substitute mark.
     */
    fun logoTile(ctx: Context, sizeDp: Int, radiusDp: Int): View {
        val iv = android.widget.ImageView(ctx)
        iv.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        logoBitmap(ctx)?.let { iv.setImageBitmap(it) }
        iv.layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        return iv
    }

    // vc90 Change 2: hueCycleFilter is REMOVED with the logo's
    // working colour cycle entire — no caller remains (the
    // floating logo's cycle and the voice call's centre-mark
    // cycle were its only two), and the mark is never filtered.

    fun text(ctx: Context, s: String, sizeSp: Float = 15f, color: Int = NovaTheme.text(), bold: Boolean = false): TextView {
        val tv = TextView(ctx)
        tv.text = s
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.setTextColor(color)
        if (bold) tv.typeface = Typeface.DEFAULT_BOLD
        return tv
    }

    fun column(ctx: Context): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    fun row(ctx: Context): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    fun scroll(ctx: Context, child: View): ScrollView {
        val s = ScrollView(ctx)
        s.addView(child, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return s
    }

    fun hairline(ctx: Context): View {
        val v = View(ctx)
        v.setBackgroundColor(NovaTheme.hairline())
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1))
        return v
    }

    fun spacer(ctx: Context, hDp: Int): View {
        val v = View(ctx)
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, hDp))
        return v
    }

    /**
     * Defect-fix lane, Track 5 §3 (2026-11-22): an untouched
     * icon must have NO visual channel by which it can look
     * pressed. pressClean closes the two phantom channels at
     * the shared builders so every present and future icon
     * site inherits the fix:
     *  - the platform DEFAULT FOCUS HIGHLIGHT is disabled
     *    (RC-1: a clickable view is focusable by default, and
     *    under the Material theme a focused icon draws a
     *    filled/ring highlight that reads exactly like a
     *    press — with no click and no action). Focus itself
     *    is NOT removed: TalkBack / keyboard / switch focus
     *    still works; only the highlight is the defect.
     *  - a PRESSED state can never stick (RC-2): on detach —
     *    the exact moment a rebuild, overlay or re-layout
     *    could swallow the ACTION_CANCEL that would have
     *    cleared it — the view's pressed state is cleared
     *    and its drawables jumped to their current state.
     *    A detached view is by definition not being touched,
     *    so any pressed state it carries there is leaked.
     * Real press feedback is untouched: state_pressed
     * drawables (rowPress) and click handling are separate
     * from both channels. Returns [v] for chaining.
     */
    fun pressClean(v: View): View {
        v.defaultFocusHighlightEnabled = false
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {}
            override fun onViewDetachedFromWindow(view: View) {
                view.isPressed = false
                view.jumpDrawablesToCurrentState()
            }
        })
        return v
    }

    fun button(ctx: Context, label: String, primary: Boolean = false, onClick: () -> Unit): Button {
        val b = Button(ctx)
        b.text = label
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        b.isAllCaps = false
        // vc73 (Standard Look): primary = the solid deep-teal
        // fill with onPrimary ink; secondary = the outlined
        // treatment (surface fill, 1px line border, mode ink).
        // Radius from the theme scale.
        if (primary) {
            b.setTextColor(NovaTheme.onPrimary())
            b.background = flatPrimary(ctx, NovaTheme.Radius.MEDIUM)
        } else {
            b.setTextColor(NovaTheme.secondaryText())
            b.background = flatSecondary(ctx, NovaTheme.Radius.MEDIUM)
        }
        b.setOnClickListener { onClick() }
        // Defect-fix lane, Track 5 §3.3 (2026-11-22): the
        // platform Button's own press lift is stripped — the
        // exact treatment the composer Send button received
        // at vc82 (NovaMainActivity: background/elevation/
        // stateListAnimator cleared) — so a Button's only
        // press visual is the one its background defines;
        // NovaUi.button backgrounds are stateless flat fills,
        // so no persistent press visual remains to stick.
        // pressClean adds the focus-highlight + detach
        // treatment (Track 5 §3.1/§3.2).
        b.stateListAnimator = null
        b.elevation = 0f
        pressClean(b)
        return b
    }

    fun input(ctx: Context, hint: String, singleLine: Boolean = true): EditText {
        val e = EditText(ctx)
        e.hint = hint
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        e.setTextColor(NovaTheme.text())
        e.setHintTextColor(NovaTheme.muted())
        e.isSingleLine = singleLine
        if (!singleLine) {
            e.gravity = Gravity.TOP
            e.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        // vc73: inputs wear the flat input ground (surface-2)
        // with a 1px line border + scale geometry.
        e.background = flatInput(ctx, NovaTheme.Radius.MEDIUM)
        val pad = dp(ctx, NovaTheme.Spacing.MD)
        e.setPadding(pad, pad, pad, pad)
        return e
    }

    fun lp(w: Int, h: Int, marginDp: Int = 0, ctx: Context? = null): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h)
        if (marginDp > 0 && ctx != null) {
            val m = dp(ctx, marginDp)
            p.setMargins(m, m, m, m)
        }
        return p
    }


}
