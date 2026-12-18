package com.nova.agent

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Build 33, leg C — EVERY CARD: one registry + one
 * renderer for the in-chat cards system, data-driven on
 * (kind + payload). A card exists ONLY where the machinery
 * behind it is real — every kind below rides machinery
 * that already exists in this tree; a kind whose tap could
 * do nothing real renders read-only (or not at all) rather
 * than faking a live tap.
 *
 * The 11 kinds and the machinery each rides:
 *  1. decision — NovaChat.chooseOption (the [[options:]]
 *     road: the tap IS his answer, posted as his next
 *     message) or NovaChat.sendUser when the card carries
 *     no host message id.
 *  2. day — NovaCalendar.cardPayload's agenda events +
 *     NovaChat.openReminders + NovaCron.jobs, composed by
 *     [dayPayload] into the payload this renderer reads.
 *  3. list — NovaCards.linksCard's picture+link rows.
 *  4. preview — NovaHtmlCard.htmlCardView (the sandboxed
 *     WebView engine, derived card included).
 *  5. live — NovaScreens.switchRow over a REAL setting:
 *     NovaPhoneHands "showWorkLive" today; an unknown
 *     setting renders read-only, never a fake toggle.
 *  6. schedule — the live reminder/job record
 *     (NovaChat.openReminders / NovaCron.jobById); the
 *     payload snapshot is shown only when the record is
 *     gone, and says so. Confirm writes the acknowledgement
 *     onto that record (NovaChat.confirmReminderById /
 *     NovaCron.confirmJob) — never a note-only claim.
 *  7. secure — the masked field + NovaVault.storeKey road
 *     (NovaChatDoors.secureTabCard when a live capture is
 *     open, else the payload-driven field below). The
 *     secret goes ONLY to the vault slot — never to the
 *     transcript, never to any log ([submitSecure]).
 *     Dismiss closes the card for good: the secure tab's
 *     own road plus the persisted payload dismissal
 *     (NovaChat.dismissSecureCard).
 *  8. approval — NovaGate.pending + NovaCards.askCard
 *     (NovaGate.answer on tap); a closed ask renders
 *     read-only.
 *  9. map — place rows whose tap opens the real place in
 *     the maps app via a geo: ACTION_VIEW intent. NARROW,
 *     honestly: this tree draws no tiles of its own — the
 *     card opens the place, it does not draw a map.
 * 10. product — the linksCard row idiom (remote image,
 *     title, snippet, host) plus price/store lines, but
 *     ONLY where the payload's source actually returned a
 *     price/store; tap opens the real listing.
 * 11. flight-hotel — trip rows from a real search payload;
 *     tap opens the real booking URL where one exists.
 *     NARROW, honestly: this tree has no flight/hotel
 *     booking engine — a row without a URL is display-only
 *     and says so; no trip, price or link is ever invented.
 *
 * Motion lives in [NovaCardMotion]: every card root takes
 * the spring entrance; all card-motion constants sit there
 * so the MotionSites leg can unify them into the shared
 * tokens. Presses use the house idiom (NovaUi.button /
 * NovaUi.pressClean).
 *
 * BUILD 33, leg D — MOTIONSITES: the constants delegate
 * to [NovaMotion], the one shared token module, with the
 * SAME values (300 / 0.96 / 220 / 180 — CardsFixture pins
 * the values, not the location). The two appliers stay
 * local, as Leg C wrote them: CardsFixture also pins the
 * spring's use in THIS file ("OvershootInterpolator()"),
 * so a full delegation would break its pin — the values
 * have one home, the card spring keeps its own.
 */
object NovaCardMotion {
    /** Spring entrance: 300 ms, from 0.96 scale / transparent. */
    const val ENTER_DURATION_MS = NovaMotion.ENTER_DURATION_MS
    const val ENTER_SCALE_FROM = NovaMotion.ENTER_SCALE_FROM

    /** Content glides / fades on change. */
    const val GLIDE_DURATION_MS = NovaMotion.GLIDE_DURATION_MS
    const val FADE_DURATION_MS = NovaMotion.FADE_DURATION_MS

    data class Skin(val label: String, val accent: Int)

    /** Distinct MotionSites-inspired visual identity for each
     *  real card family. The palette changes presentation only;
     *  card payloads and their action doors stay untouched. */
    fun skinFor(kind: String): Skin = when (kind) {
        "decision" -> Skin("CHOICE", NovaTheme.cardAccent("decision"))
        "day", "calendar" -> Skin("TODAY", NovaTheme.cardAccent("day"))
        "list", "research" -> Skin("SOURCES", NovaTheme.cardAccent("list"))
        "preview", "artifact" -> Skin("PREVIEW", NovaTheme.cardAccent("preview"))
        "live" -> Skin("LIVE CONTROL", NovaTheme.cardAccent("live"))
        "schedule", "job" -> Skin("SCHEDULE", NovaTheme.cardAccent("schedule"))
        "secure", "security" -> Skin("PRIVATE", NovaTheme.cardAccent("secure"))
        "approval", "device-proof" -> Skin("REVIEW", NovaTheme.cardAccent("approval"))
        "map" -> Skin("PLACES", NovaTheme.cardAccent("map"))
        "product" -> Skin("SHOPPING", NovaTheme.cardAccent("product"))
        "flight-hotel" -> Skin("TRAVEL", NovaTheme.cardAccent("flight-hotel"))
        "mail" -> Skin("MAIL", NovaTheme.cardAccent("mail"))
        "book" -> Skin("CONTACT", NovaTheme.cardAccent("book"))
        "book-flow" -> Skin("WORKFLOW", NovaTheme.cardAccent("book-flow"))
        "connector" -> Skin("CONNECTION", NovaTheme.cardAccent("connector"))
        "install" -> Skin("INSTALL", NovaTheme.cardAccent("install"))
        "preference" -> Skin("PREFERENCE", NovaTheme.cardAccent("preference"))
        "size" -> Skin("MODEL", NovaTheme.cardAccent("size"))
        else -> Skin("NOVA CARD", NovaTheme.cardAccent("unknown"))
    }

    // ---------- build 155: the gallery card look ----------
    // Owner order 2026-12-09 ("Build this card look into
    // Nova's app"): the approved gallery chrome — dark
    // liquid-glass body, family accent rim + lit left edge,
    // icon tile, family state pill, and the card's own
    // content seated in ONE inner block — carried into the
    // app's real cards through this one shared skin.
    // PRESENTATION ONLY: payloads, texts, options, taps and
    // wiring are exactly as they were; the entrance spring
    // and its pinned constants stand untouched below.
    //
    // ---------- build 156: the Harlem skin ----------
    // Owner order 2026-12-09 ("Ok do that with the Harlem
    // card look with knew keys"): THE SKIN AT THIS SAME
    // SEAT changes from the 155 gallery treatment to the
    // Harlem treatment of record (the nova-cards-premium-aaa
    // Harlem edit): deep-green subway-tile body, gold deco
    // frame, brownstone base strip, marquee top stripe in
    // the family accent and gold, a vinyl-disc icon token,
    // the family label as a green 125th St sign tag, and
    // the inner block as a cream flyer (light theme) or a
    // deep-tile panel (dark theme, where the card's own
    // light ink must stay readable — the flyer's dark ink
    // belongs to content this skin does not touch).
    // Family signals survive on the lit left edge, the
    // marquee stripe, the vinyl ring and the body breath:
    // needs-you violet, work teal-green, live red, gold
    // where the palette names it (NovaTheme.cardAccent).
    // Same seat, same structure, PRESENTATION ONLY.

    /** Harlem palette of record (the artifact's values). */
    private val harlemGold: Int = Color.rgb(240, 199, 94)
    private val harlemCream: Int = Color.rgb(255, 248, 231)
    private val harlemSignGreen: Int = Color.rgb(20, 83, 45)
    private val harlemTileTop: Int = Color.rgb(23, 61, 42)
    private val harlemTileBottom: Int = Color.rgb(7, 20, 14)

    /** Channel-wise colour mix: [f] of the way from [a] to [b]. */
    private fun mix(a: Int, b: Int, f: Float): Int {
        fun ch(x: Int, y: Int): Int = (x + (y - x) * f).toInt().coerceIn(0, 255)
        return Color.rgb(
            ch(Color.red(a), Color.red(b)),
            ch(Color.green(a), Color.green(b)),
            ch(Color.blue(a), Color.blue(b))
        )
    }

    /** The deep-green subway-tile body: a rounded vertical
     *  gradient breathed toward the family accent at the
     *  top, with cream grout lines laid as offset tile
     *  courses (15dp rows, 30dp tiles, alternate rows
     *  shifted half a tile — the subway pattern). */
    private class SubwayTileDrawable(
        private val radiusPx: Float,
        private val rowPx: Float,
        private val colPx: Float,
        private val top: Int,
        private val topLit: Int,
        private val bottom: Int
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        override fun draw(canvas: Canvas) {
            val b = bounds
            val rect = RectF(b)
            path.reset()
            path.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(path)
            paint.shader = LinearGradient(
                0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
                intArrayOf(topLit, top, bottom),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
            paint.style = Paint.Style.FILL
            canvas.drawRect(rect, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f
            paint.color = Color.argb(18, 255, 243, 214)
            var y = b.top + rowPx
            var row = 0
            while (y < b.bottom) {
                canvas.drawLine(b.left.toFloat(), y, b.right.toFloat(), y, paint)
                val off = if (row % 2 == 0) 0f else colPx / 2f
                var x = b.left + off
                while (x < b.right) {
                    canvas.drawLine(x, y - rowPx, x, y, paint)
                    x += colPx
                }
                y += rowPx
                row++
            }
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(filter: android.graphics.ColorFilter?) {
            paint.colorFilter = filter
        }
        @Deprecated("Drawable opacity contract")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    /** The Harlem card body: subway-tile ground, a gold
     *  deco frame inset inside the rim, the marquee top
     *  stripe (family accent — gold — family accent), the
     *  brownstone base strip, and the family's lit left
     *  edge over it all. */
    fun galleryCard(act: NovaMainActivity, accent: Int): Drawable {
        fun dp(v: Int): Int = NovaUi.dp(act, v)
        val body = SubwayTileDrawable(
            dp(20).toFloat(), dp(15).toFloat(), dp(30).toFloat(),
            harlemTileTop, mix(harlemTileTop, accent, 0.14f), harlemTileBottom
        )
        val frame = GradientDrawable()
        frame.setColor(Color.TRANSPARENT)
        frame.cornerRadius = dp(14).toFloat()
        frame.setStroke(dp(1), Color.argb(160, 240, 199, 94))
        val stripe = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accent, harlemGold, accent)
        )
        stripe.cornerRadius = dp(2).toFloat()
        val baseStrip = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(138, 74, 54), Color.rgb(95, 47, 34))
        )
        baseStrip.cornerRadius = dp(2).toFloat()
        val edge = GradientDrawable()
        edge.setColor(accent)
        edge.cornerRadius = dp(2).toFloat()
        val layers = LayerDrawable(arrayOf(body, frame, stripe, baseStrip, edge))
        layers.setLayerInset(1, dp(9), dp(9), dp(9), dp(9))
        layers.setLayerGravity(2, Gravity.TOP or Gravity.FILL_HORIZONTAL)
        layers.setLayerHeight(2, dp(5))
        layers.setLayerInsetLeft(2, dp(22))
        layers.setLayerInsetRight(2, dp(22))
        layers.setLayerInsetTop(2, dp(3))
        layers.setLayerGravity(3, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
        layers.setLayerHeight(3, dp(12))
        layers.setLayerInsetLeft(3, dp(22))
        layers.setLayerInsetRight(3, dp(22))
        layers.setLayerInsetBottom(3, dp(3))
        layers.setLayerGravity(4, Gravity.LEFT or Gravity.FILL_VERTICAL)
        layers.setLayerWidth(4, dp(4))
        layers.setLayerInsetTop(4, dp(14))
        layers.setLayerInsetBottom(4, dp(14))
        return layers
    }

    /** The vinyl-disc icon token: a black grooved disc
     *  ringed in the family accent with a gold groove ring
     *  inside — the artifact's round tile, as a drawable. */
    private fun vinylToken(act: NovaMainActivity, accent: Int): Drawable {
        val disc = GradientDrawable()
        disc.shape = GradientDrawable.OVAL
        disc.setColor(Color.rgb(16, 16, 16))
        disc.setStroke(NovaUi.dp(act, 2), accent)
        val groove = GradientDrawable()
        groove.shape = GradientDrawable.OVAL
        groove.setColor(Color.TRANSPARENT)
        groove.setStroke(NovaUi.dp(act, 1), Color.argb(170, 240, 199, 94))
        val layers = LayerDrawable(arrayOf(disc, groove))
        val inset = NovaUi.dp(act, 5)
        layers.setLayerInset(1, inset, inset, inset, inset)
        return layers
    }

    /** The inner content block's ground: the cream flyer
     *  in light theme (the card's dark ink reads on it);
     *  in dark theme a deep-tile panel one step below the
     *  body with a gold hairline, so the card's own light
     *  ink stays readable — see the build-156 note above. */
    private fun innerGround(act: NovaMainActivity): Drawable {
        val ground = if (NovaTheme.dark) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(10, 31, 22), Color.rgb(6, 18, 13))
            ).apply {
                setStroke(
                    NovaUi.dp(act, 1),
                    Color.argb(90, 240, 199, 94)
                )
            }
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(255, 247, 223), Color.rgb(241, 220, 171))
            ).apply {
                setStroke(
                    NovaUi.dp(act, 1),
                    Color.argb(120, 122, 59, 46)
                )
            }
        }
        ground.cornerRadius = NovaUi.dp(act, 12).toFloat()
        return ground
    }

    /** Apply the card's gallery skin — glass body, icon tile,
     *  family state pill, inner content block and the standing
     *  entrance motion — to any existing card view without
     *  changing its payload, texts, or click handlers. The
     *  card's own children move, in order and with their
     *  layout params, into the inner block; nothing is added
     *  to or removed from the card's content. */


    private val brandBlue = Color.rgb(59, 130, 246)
    private val brandBlueLight = Color.rgb(96, 165, 250)
    private val brandInk = Color.rgb(242, 246, 255)

    private fun brandToken(act: NovaMainActivity): Drawable {
        val disc = GradientDrawable()
        disc.shape = GradientDrawable.OVAL
        disc.setColors(intArrayOf(Color.rgb(30, 64, 175), Color.rgb(5, 10, 25)))
        disc.setStroke(NovaUi.dp(act, 2), brandBlueLight)
        val groove = GradientDrawable()
        groove.shape = GradientDrawable.OVAL
        groove.setColor(Color.TRANSPARENT)
        groove.setStroke(NovaUi.dp(act, 1), Color.argb(170, 196, 181, 253))
        val layers = LayerDrawable(arrayOf(disc, groove))
        val inset = NovaUi.dp(act, 5)
        layers.setLayerInset(1, inset, inset, inset, inset)
        return layers
    }

    private fun brandInner(act: NovaMainActivity): Drawable {
        val ground = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(7, 12, 26), Color.rgb(4, 7, 15))
        )
        ground.cornerRadius = NovaUi.dp(act, 12).toFloat()
        ground.setStroke(NovaUi.dp(act, 1), Color.argb(130, 96, 165, 250))
        return ground
    }

    private fun novaBrandCard(act: NovaMainActivity): Drawable {
        fun dp(v: Int): Int = NovaUi.dp(act, v)
        val body = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(17, 24, 48), Color.rgb(6, 10, 22), Color.rgb(2, 4, 10))
        ).apply { cornerRadius = dp(20).toFloat() }
        val frame = GradientDrawable()
        frame.setColor(Color.TRANSPARENT)
        frame.cornerRadius = dp(14).toFloat()
        frame.setStroke(dp(1), Color.argb(180, 96, 165, 250))
        val stripe = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(brandBlue, Color.rgb(245, 248, 255), Color.rgb(196, 181, 253))
        )
        stripe.cornerRadius = dp(2).toFloat()
        val baseStrip = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(37, 99, 235), Color.rgb(30, 58, 138))
        )
        baseStrip.cornerRadius = dp(2).toFloat()
        val edge = GradientDrawable()
        edge.setColors(intArrayOf(brandBlueLight, brandBlue))
        edge.cornerRadius = dp(2).toFloat()
        val layers = LayerDrawable(arrayOf(body, frame, stripe, baseStrip, edge))
        layers.setLayerInset(1, dp(9), dp(9), dp(9), dp(9))
        layers.setLayerGravity(2, Gravity.TOP or Gravity.FILL_HORIZONTAL)
        layers.setLayerHeight(2, dp(5))
        layers.setLayerInsetLeft(2, dp(22)); layers.setLayerInsetRight(2, dp(22)); layers.setLayerInsetTop(2, dp(3))
        layers.setLayerGravity(3, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
        layers.setLayerHeight(3, dp(12))
        layers.setLayerInsetLeft(3, dp(22)); layers.setLayerInsetRight(3, dp(22)); layers.setLayerInsetBottom(3, dp(3))
        layers.setLayerGravity(4, Gravity.LEFT or Gravity.FILL_VERTICAL)
        layers.setLayerWidth(4, dp(4))
        layers.setLayerInsetTop(4, dp(14)); layers.setLayerInsetBottom(4, dp(14))
        return layers
    }

    private var markCache: android.graphics.Bitmap? = null
    private var markTried: Boolean = false
    private fun novaMarkBitmap(act: NovaMainActivity): android.graphics.Bitmap? {
        if (markTried) return markCache
        markTried = true
        markCache = try {
            act.assets.open("nova-header-mark.png").use { android.graphics.BitmapFactory.decodeStream(it) }
        } catch (_: Exception) { null }
        return markCache
    }

    fun applySkin(act: NovaMainActivity, kind: String, view: View): View {
        val skin = skinFor(kind)
        val root = view as? LinearLayout ?: LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(view, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val brand = kind == "decision"
        root.background = if (brand) novaBrandCard(act) else galleryCard(act, skin.accent)
        root.setPadding(
            NovaUi.dp(act, 12), NovaUi.dp(act, 12),
            NovaUi.dp(act, 12), NovaUi.dp(act, 12)
        )
        // Header (build 156, the Harlem form): the vinyl
        // token (the family's monogram in cream poster type
        // on a black grooved disc ringed in the family
        // accent) left, and the family label as a 125th St
        // sign tag right — street-sign green, cream letters,
        // cream border, the poster's condensed type. The
        // label text itself is unchanged; the family signal
        // rides the token ring, the lit edge and the stripe.
        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val poster = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        val brandBmp = if (brand) novaMarkBitmap(act) else null
        val tileView: View
        if (brandBmp != null) {
            val mark = android.widget.ImageView(act)
            mark.setImageBitmap(brandBmp)
            mark.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            mark.setPadding(NovaUi.dp(act, 2), NovaUi.dp(act, 2), NovaUi.dp(act, 2), NovaUi.dp(act, 2))
            mark.background = brandToken(act)
            tileView = mark
        } else {
            val tile = NovaUi.text(act, skin.label.substring(0, 1), 13f, harlemCream, bold = true)
            tile.gravity = Gravity.CENTER
            tile.typeface = poster
            tile.background = vinylToken(act, skin.accent)
            tileView = tile
        }
        val tileLp = LinearLayout.LayoutParams(NovaUi.dp(act, 30), NovaUi.dp(act, 30))
        tileLp.rightMargin = NovaUi.dp(act, 9)
        header.addView(tileView, tileLp)
        header.addView(
            View(act),
            LinearLayout.LayoutParams(0, NovaUi.dp(act, 1), 1f)
        )
        val pill = NovaUi.text(act, skin.label, 9.5f, harlemCream, bold = true)
        pill.letterSpacing = 0.12f
        pill.typeface = poster
        pill.setPadding(
            NovaUi.dp(act, 10), NovaUi.dp(act, 4),
            NovaUi.dp(act, 10), NovaUi.dp(act, 4)
        )
        pill.background = if (brand) NovaUi.rounded(
            Color.rgb(15, 37, 82), 6, act, Color.argb(220, 96, 165, 250)
        ) else NovaUi.rounded(
            harlemSignGreen, 6, act,
            Color.argb(220, 255, 248, 231)
        )
        if (brand) pill.setTextColor(brandInk)
        header.addView(pill)
        val headerLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        headerLp.bottomMargin = NovaUi.dp(act, 8)
        // The card's own content, seated in the inner block.
        if (root.childCount > 0) {
            val inner = LinearLayout(act)
            inner.orientation = LinearLayout.VERTICAL
            inner.background = if (brand) brandInner(act) else innerGround(act)
            inner.setPadding(
                NovaUi.dp(act, 10), NovaUi.dp(act, 10),
                NovaUi.dp(act, 10), NovaUi.dp(act, 10)
            )
            while (root.childCount > 0) {
                val child = root.getChildAt(0)
                root.removeViewAt(0)
                inner.addView(child)
            }
            root.addView(header, headerLp)
            root.addView(
                inner,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            root.addView(header, headerLp)
        }
        (root.layoutParams as? LinearLayout.LayoutParams)?.height = LinearLayout.LayoutParams.WRAP_CONTENT
        applyEntrance(root)
        return root
    }

    /** The spring entrance every card root takes. */
    fun applyEntrance(v: View) {
        v.scaleX = ENTER_SCALE_FROM
        v.scaleY = ENTER_SCALE_FROM
        v.alpha = 0f
        v.animate()
            .scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(ENTER_DURATION_MS)
            .setInterpolator(OvershootInterpolator())
            .start()
    }

    /** A content change glides + fades in place. */
    fun applyChange(v: View) {
        v.alpha = 0f
        v.translationY = 8f
        v.animate()
            .alpha(1f).translationY(0f)
            .setDuration(GLIDE_DURATION_MS)
            .start()
    }
}

object NovaCardRegistry {

    /** The 11 kinds, in the leg's order. */
    val KINDS = listOf(
        "decision", "day", "list", "preview", "live",
        "schedule", "secure", "approval", "map", "product",
        "flight-hotel"
    )

    fun isKnown(kind: String): Boolean = KINDS.contains(kind)

    // ---------- pure seams (fixture-pinned, no Android) ----------

    /** The decision card's options, in payload order. */
    fun decisionOptions(payload: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val arr = payload.optJSONArray("options") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.opt(i)
            val label = when (o) {
                is JSONObject -> o.optString("label", o.optString("value", ""))
                else -> o.toString()
            }
            if (label.isNotEmpty()) out.add(label)
        }
        return out
    }

    /** Build the unified decision-card rider from options
     *  already parsed out of a real assistant message. The
     *  caller stores it beside the message's stable id so the
     *  renderer's tap answers that same message. */
    fun decisionRider(question: String, options: List<String>): JSONObject? {
        val clean = options.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.size < 2) return null
        return JSONObject()
            .put("kind", "decision")
            .put(
                "payload",
                JSONObject()
                    .put("question", question.trim().ifEmpty { "Your call" })
                    .put("options", JSONArray(clean))
            )
    }

    /** True when this message's options are rendered by the
     *  unified decision card; older stored messages continue
     *  through the legacy options row. */
    fun ownsDecisionRider(message: JSONObject): Boolean =
        message.optJSONObject("card")?.optString("kind", "") == "decision"

    /** Which answer road a decision tap takes: the
     *  [[options:]] road when the card rides a host message,
     *  else a plain user message. */
    fun decisionAnswerRoad(messageId: String): String =
        if (messageId.isNotEmpty()) "chooseOption" else "sendUser"

    /** The day card's sections, with their row counts. */
    fun daySections(payload: JSONObject): List<Pair<String, Int>> = listOf(
        "Events" to (payload.optJSONArray("events")?.length() ?: 0),
        "Reminders" to (payload.optJSONArray("reminders")?.length() ?: 0),
        "Jobs" to (payload.optJSONArray("jobs")?.length() ?: 0)
    )

    /** The day card's plain lines, section by section. */
    fun dayLines(payload: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val events = payload.optJSONArray("events")
        if (events != null) for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            out.add("Events: ${e.optString("title")} — ${e.optString("when")}")
        }
        val rems = payload.optJSONArray("reminders")
        if (rems != null) for (i in 0 until rems.length()) {
            val r = rems.optJSONObject(i) ?: continue
            out.add("Reminders: ${r.optString("text")} — ${r.optString("whenText", "")}")
        }
        val jobs = payload.optJSONArray("jobs")
        if (jobs != null) for (i in 0 until jobs.length()) {
            val j = jobs.optJSONObject(i) ?: continue
            out.add("Jobs: ${j.optString("name")} — ${j.optString("scheduleText", "")}")
        }
        return out
    }

    /**
     * Compose a day payload from the real sources: the
     * agenda events of a NovaCalendar.cardPayload ("agenda"
     * view), the open reminders (NovaChat.openReminders
     * records), and the cron jobs (NovaCron.jobs records).
     * The card renders only what these hold — an empty day
     * says "Nothing on.", never an invented plan.
     */
    fun dayPayload(
        calendarCard: JSONObject?,
        reminders: List<JSONObject>,
        jobs: JSONArray?
    ): JSONObject {
        val out = JSONObject()
        out.put("title", calendarCard?.optString("title", "Today") ?: "Today")
        val evs = JSONArray()
        val lines = calendarCard?.optJSONArray("events")
        if (lines != null) for (i in 0 until lines.length()) {
            val e = lines.optJSONObject(i) ?: continue
            evs.put(JSONObject().put("title", e.optString("title")).put("when", e.optString("when")))
        }
        out.put("events", evs)
        val rems = JSONArray()
        for (r in reminders) {
            rems.put(
                JSONObject()
                    .put("text", r.optString("text"))
                    .put("whenText", NovaCronMath.formatTime(r.optLong("fireAt", 0L)))
            )
        }
        out.put("reminders", rems)
        val jb = JSONArray()
        if (jobs != null) for (i in 0 until jobs.length()) {
            val j = jobs.optJSONObject(i) ?: continue
            jb.put(
                JSONObject()
                    .put("name", j.optString("name"))
                    .put("scheduleText", j.optString("scheduleText", ""))
            )
        }
        out.put("jobs", jb)
        return out
    }

    /** The list card's rows, in payload order. */
    fun listItems(payload: JSONObject): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val arr = payload.optJSONArray("items") ?: return out
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    /** The preview card's page, when the payload carries one. */
    fun previewHtml(payload: JSONObject): String? {
        val html = payload.optString("html", "")
        return if (html.isNotEmpty()) html else null
    }

    /** The live card's real setting value, or null when the
     *  setting names nothing real — a null means read-only. */
    fun liveSettingValue(setting: String): Boolean? = when (setting) {
        NovaPhoneHands.LIVE_KEY -> NovaPhoneHands.savedLive()
        else -> null
    }

    /** Flip a real live setting. False when the setting names
     *  nothing real — nothing is written. */
    fun liveApply(setting: String, on: Boolean): Boolean = when (setting) {
        NovaPhoneHands.LIVE_KEY -> {
            NovaPhoneHands.setSavedLive(on)
            true
        }
        else -> false
    }

    /** The schedule card's live record: the open reminder, or
     *  the cron job, named by the payload — null when the
     *  record is gone (the payload snapshot is all there is). */
    fun scheduleRecord(payload: JSONObject): JSONObject? {
        val remId = payload.optString("reminderId", "")
        if (remId.isNotEmpty()) {
            val found = try {
                NovaChat.openReminders().firstOrNull { it.optString("id") == remId }
            } catch (e: Exception) {
                null
            }
            if (found != null) return found
        }
        val jobId = payload.optString("jobId", "")
        if (jobId.isNotEmpty()) {
            try {
                NovaCron.jobById(jobId)?.let { return it }
            } catch (e: Exception) {
            }
        }
        return null
    }

    /** The schedule card's lines for a record (live) or a
     *  snapshot (record gone — the line says so). */
    fun scheduleLines(payload: JSONObject, record: JSONObject?): List<String> {
        val name = record?.optString("name", "")?.ifEmpty { null }
            ?: record?.optString("text", "")?.ifEmpty { null }
            ?: payload.optString("name", payload.optString("text", ""))
        val whenText = when {
            record != null && record.has("fireAt") -> NovaCronMath.formatTime(record.optLong("fireAt", 0L))
            record != null -> record.optString("scheduleText", "")
            else -> payload.optString("scheduleText", payload.optString("whenText", ""))
        }
        val lines = mutableListOf<String>()
        if (name.isNotEmpty()) lines.add(name)
        if (whenText.isNotEmpty()) lines.add(whenText)
        if (record == null) lines.add("The live record is gone — this is the time it was set for.")
        return lines
    }

    /** A secure-submit outcome: the slot, whether the vault
     *  took it, and the masked tail ONLY. The value itself is
     *  never carried past this call — the result, the note it
     *  produces, and every log line name the slot + tail. */
    data class SecureResult(val slot: String, val saved: Boolean, val maskedTail: String)

    /**
     * The secure entry's submit: masked value in, vault slot
     * out. An unknown slot refuses and writes nothing; an
     * empty value saves nothing. NOTHING here appends to the
     * transcript, the journal, or any log — the caller
     * surfaces only [SecureResult.maskedTail].
     */
    fun submitSecure(slot: String, value: String): SecureResult {
        val tail = if (value.length >= 4) value.substring(value.length - 4) else value
        val masked = "••••$tail"
        if (slot.isEmpty() || NovaVault.fieldFor(slot) == null) {
            return SecureResult(slot, false, masked)
        }
        val v = value.trim()
        if (v.isEmpty()) return SecureResult(slot, false, masked)
        val saved = try {
            NovaVault.storeKey(slot, v)
        } catch (e: Exception) {
            false
        }
        return SecureResult(slot, saved, masked)
    }

    /** The maps-app URI for a place: geo: + lat/lng, the
     *  place name as the query. No tiles, no invented place —
     *  the coordinates come from the payload's source. */
    fun mapUri(name: String, lat: Double, lng: Double): String {
        val q = URLEncoder.encode("$lat,$lng($name)", "UTF-8")
        return "geo:$lat,$lng?q=$q"
    }

    /** A map row is tappable only when it names a real
     *  destination: coordinates, or a link. */
    fun mapPlaceHasAction(place: JSONObject): Boolean {
        if (place.has("lat") && place.has("lng")) return true
        return place.optString("url", "").startsWith("http")
    }

    /** A product row's price/store lines — only the fields
     *  the source actually returned. */
    fun productLines(item: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val price = item.optString("price", "")
        val store = item.optString("store", "")
        if (price.isNotEmpty() && store.isNotEmpty()) out.add("$price · $store")
        else if (price.isNotEmpty()) out.add(price)
        else if (store.isNotEmpty()) out.add(store)
        return out
    }

    /** A trip row is tappable only when it carries a real
     *  booking URL. */
    fun tripHasAction(item: JSONObject): Boolean =
        item.optString("url", "").startsWith("http")

    /** A trip row's detail lines: kind, detail, price/store —
     *  only what the payload carries. */
    fun tripLines(item: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val kind = item.optString("kind", "")
        if (kind.isNotEmpty()) out.add(kind.replaceFirstChar { it.uppercaseChar() })
        val detail = item.optString("detail", "")
        if (detail.isNotEmpty()) out.add(detail)
        out.addAll(productLines(item))
        return out
    }

    // ---------- the renderer: (kind + payload) -> View ----------

    /**
     * One entry point. Unknown kinds return null — never a
     * silent wrong card. [message] is the host message (its
     * id drives the decision road; its riders drive the
     * preview road).
     */
    fun render(
        act: NovaMainActivity,
        kind: String,
        payload: JSONObject,
        message: JSONObject
    ): View? {
        val view: View = when (kind) {
            "decision" -> decisionCard(act, payload, message.optString("id", ""))
            "day" -> dayCard(act, payload)
            "list" -> listCard(act, payload)
            "preview" -> previewCard(act, payload, message)
            "live" -> liveCard(act, payload)
            "schedule" -> scheduleCard(act, payload)
            // A dismissed secure card stands down for good:
            // the dismissal is persisted on the payload
            // (NovaChat.dismissSecureCard), so no re-render
            // resurrects the entry face.
            "secure" -> if (payload.optBoolean("dismissed", false)) return null
                else secureCard(act, payload, message.optString("id", ""))
            "approval" -> approvalCard(act, payload)
            "map" -> mapCard(act, payload)
            "product" -> productCard(act, payload)
            "flight-hotel" -> flightCard(act, payload)
            else -> return null
        }
        return NovaCardMotion.applySkin(act, kind, view)
    }

    private fun sheetSummary(kind: String, payload: JSONObject, message: JSONObject): String {
        val lines = mutableListOf("Nova card · " + kind)
        val q = payload.optString("question", "")
        if (q.isNotEmpty()) lines.add(q)
        val opts = decisionOptions(payload)
        if (opts.isNotEmpty()) opts.forEachIndexed { i, o -> lines.add("${i + 1}. " + o) }
        val body = NovaCodeDisplayPolicy.visibleText(message.optString("text", ""))
        if (body.isNotBlank()) lines.add(body.take(1000))
        return lines.joinToString("\n")
    }

    private fun descendantTexts(v: View, out: MutableList<String>) {
        if (v is TextView && v.text.isNotEmpty()) out.add(v.text.toString())
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) descendantTexts(v.getChildAt(i), out)
    }

    /**
     * The card source's sheet entry point: the normal registry card,
     * with download/copy/close controls in its own header row and a
     * guaranteed title + option body, seated in ONE bottom sheet
     * surface (no extra strip or frame layer around it).
     */
    fun renderSheet(
        act: NovaMainActivity,
        kind: String,
        payload: JSONObject,
        message: JSONObject,
        onDismiss: () -> Unit
    ): View? {
        val card = render(act, kind, payload, message) ?: return null
        val root = card as? LinearLayout ?: return card
        // Guaranteed body: if the skinned card somehow carries no
        // option labels, seat a direct title + options body in its
        // inner block (last child) or the root itself.
        if (kind == "decision") {
            val opts = decisionOptions(payload)
            val texts = mutableListOf<String>()
            descendantTexts(root, texts)
            if (opts.isNotEmpty() && texts.none { it in opts }) {
                val hostBody = (root.getChildAt(root.childCount - 1) as? LinearLayout) ?: root
                val title = NovaUi.text(act, payload.optString("question", "").trim().ifEmpty { "Your call" }, 15f, act.theme.text, bold = true)
                title.maxLines = 10
                title.ellipsize = android.text.TextUtils.TruncateAt.END
                hostBody.addView(title)
                val row = LinearLayout(act)
                row.orientation = LinearLayout.HORIZONTAL
                row.setPadding(0, NovaUi.dp(act, 8), 0, 0)
                val messageId = message.optString("id", "")
                for ((i, label) in opts.withIndex()) {
                    val b = NovaUi.button(act, label, primary = i == 0) {
                        if (decisionAnswerRoad(messageId) == "chooseOption") {
                            NovaChat.chooseOption(messageId, label)
                        } else {
                            NovaChat.sendUser(label)
                        }
                    }
                    val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    if (i > 0) lp.leftMargin = NovaUi.dp(act, 8)
                    row.addView(b, lp)
                }
                hostBody.addView(row)
            }
        }
        // Controls in the card's own header row (first child).
        val header = root.getChildAt(0) as? LinearLayout
        if (header != null) {
            val summary = sheetSummary(kind, payload, message)
            fun iconButton(iconName: String, glyph: String, desc: String, actBtn: () -> Unit) {
                val hit = FrameLayout(act)
                hit.contentDescription = desc
                hit.isClickable = true
                hit.isFocusable = true
                val icon = NovaUi.lineIcon(act, iconName, 16, act.theme.muted)
                val visual: View = icon ?: NovaUi.text(act, glyph, 16f, act.theme.muted)
                if (visual is TextView) visual.gravity = Gravity.CENTER
                hit.addView(visual, FrameLayout.LayoutParams(NovaUi.dp(act, 20), NovaUi.dp(act, 20), Gravity.CENTER))
                hit.setOnClickListener { actBtn() }
                NovaUi.pressClean(hit)
                val lp = LinearLayout.LayoutParams(NovaUi.dp(act, 32), NovaUi.dp(act, 32))
                lp.leftMargin = NovaUi.dp(act, 6)
                header.addView(hit, lp)
            }
            iconButton("ic_line_download", "⤓", "Download card") {
                NovaCards.downloadCardText(act, "nova-card-" + System.currentTimeMillis() + ".txt", summary)
            }
            iconButton("ic_step_copy", "⧉", "Copy card") {
                NovaCards.copyCardText(act, "Nova card", summary)
            }
            iconButton("ic_line_close", "✕", "Close card") { onDismiss() }
        }
        (root.layoutParams as? LinearLayout.LayoutParams)?.height = LinearLayout.LayoutParams.WRAP_CONTENT
        return card
    }

    // ---------- shared card furniture (the NovaCards idiom) ----------

    private fun cardShell(act: NovaMainActivity): LinearLayout {
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.flatCard(act, 16)
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = lp
        return card
    }

    private fun titleRow(act: NovaMainActivity, card: LinearLayout, title: String) {
        if (title.isNotEmpty()) card.addView(NovaUi.text(act, title, 14f, act.theme.text, bold = true))
    }

    private fun noteRow(act: NovaMainActivity, card: LinearLayout, text: String) {
        if (text.isEmpty()) return
        val tv = NovaUi.text(act, text, 12.5f, act.theme.muted)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = NovaUi.dp(act, 5)
        card.addView(tv, lp)
    }

    private fun openUrl(act: NovaMainActivity, url: String) {
        if (!url.startsWith("http") && !url.startsWith("geo:")) return
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
        }
    }

    // ---------- the 11 builders ----------

    private fun decisionCard(act: NovaMainActivity, payload: JSONObject, messageId: String): View {
        val card = cardShell(act)
        titleRow(act, card, payload.optString("question", "Your call"))
        val options = decisionOptions(payload)
        if (options.isEmpty()) {
            noteRow(act, card, "No options were offered with this question.")
            return card
        }
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        for ((i, label) in options.withIndex()) {
            val b = NovaUi.button(act, label, primary = i == 0) {
                // The tap IS his answer: the [[options:]] road
                // posts it as his next message in the turn.
                if (decisionAnswerRoad(messageId) == "chooseOption") {
                    NovaChat.chooseOption(messageId, label)
                } else {
                    NovaChat.sendUser(label)
                }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (i > 0) lp.leftMargin = NovaUi.dp(act, 8)
            row.addView(b, lp)
        }
        card.addView(row)
        return card
    }

    private fun dayCard(act: NovaMainActivity, payload: JSONObject): View {
        val card = cardShell(act)
        titleRow(act, card, payload.optString("title", "Today"))
        val lines = dayLines(payload)
        if (lines.isEmpty()) {
            noteRow(act, card, "Nothing on.")
        } else {
            for (line in lines) noteRow(act, card, line)
        }
        return card
    }

    private fun listCard(act: NovaMainActivity, payload: JSONObject): View {
        // The linksCard rows, verbatim road: picture+link
        // rows, whole-row tap to ACTION_VIEW on the URL.
        val rider = JSONObject().put("items", payload.optJSONArray("items") ?: JSONArray())
        return NovaCards.linksCard(act, rider)
    }

    private fun previewCard(act: NovaMainActivity, payload: JSONObject, message: JSONObject): View {
        val html = previewHtml(payload)
        if (html != null) {
            // The derived road: the page she wrote IS the
            // preview — a fenced html block in the host
            // message's text raises NovaHtmlCard's card.
            val msg = JSONObject(message.toString())
            msg.put("text", "```html\n$html\n```")
            return NovaHtmlCard.htmlCardView(act, msg)
        }
        // No payload page: the host message's own rider (or
        // its derived card) is the preview, if it has one.
        return NovaHtmlCard.htmlCardView(act, message)
    }

    private fun liveCard(act: NovaMainActivity, payload: JSONObject): View {
        val card = cardShell(act)
        val setting = payload.optString("setting", "")
        val label = payload.optString("label", "Live control")
        val sub = payload.optString("sub", "")
        titleRow(act, card, label)
        val current = liveSettingValue(setting)
        if (current == null) {
            noteRow(act, card, "No live control for “$setting” on this phone — nothing to flip here.")
            return card
        }
        // The real switch, the real setting: the tap flips
        // the standing value and re-renders the thread so the
        // row shows the new state.
        NovaScreens.switchRow(act, card, label, sub, current) { on ->
            if (liveApply(setting, on)) NovaChat.onTranscriptChanged?.invoke()
        }
        return card
    }

    private fun scheduleCard(act: NovaMainActivity, payload: JSONObject): View {
        val card = cardShell(act)
        titleRow(act, card, "Set — confirm it")
        val record = scheduleRecord(payload)
        for (line in scheduleLines(payload, record)) noteRow(act, card, line)
        if (record != null && record.optBoolean("confirmed", false)) {
            // The acknowledgement already stands on the live
            // record (NovaChat.confirmReminderById /
            // NovaCron.confirmJob) — the card says so and
            // offers no second tap.
            noteRow(act, card, "Confirmed.")
        } else if (record != null) {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, NovaUi.dp(act, 8), 0, 0)
            row.addView(
                NovaUi.button(act, "Confirm", primary = true) {
                    // The tap writes the acknowledgement onto
                    // the owning store's record first — the
                    // reminder (NovaChat) or the job
                    // (NovaCron), resolved in scheduleRecord's
                    // own order — and the note tells only what
                    // the write did. A record that vanished
                    // since the render confirms nothing and
                    // the card says so.
                    val reminderId = payload.optString("reminderId", "")
                    val jobId = payload.optString("jobId", "")
                    val confirmed = (reminderId.isNotEmpty() && NovaChat.confirmReminderById(reminderId)) ||
                        (jobId.isNotEmpty() && NovaCron.confirmJob(jobId))
                    if (confirmed) {
                        val name = record.optString("name", record.optString("text", ""))
                        val whenText = if (record.has("fireAt")) {
                            NovaCronMath.formatTime(record.optLong("fireAt", 0L))
                        } else {
                            record.optString("scheduleText", "")
                        }
                        NovaChat.surfaceNote("Confirmed — “$name” at $whenText.")
                    } else {
                        NovaChat.surfaceNote("That record is gone — nothing was confirmed.")
                    }
                    NovaChat.onTranscriptChanged?.invoke()
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            card.addView(row)
        }
        return card
    }

    private fun secureCard(act: NovaMainActivity, payload: JSONObject, messageId: String): View {
        // The live capture's own card is the first road —
        // the standing secure-tab machinery, unchanged.
        val tab = try {
            NovaChatDoors.secureTab()
        } catch (e: Exception) {
            null
        }
        if (tab != null) return NovaCards.secureTabCard(act, tab)
        // The payload-driven form: a masked field for a named
        // vault slot. The field is masked (password input
        // type); Save hands the value to [submitSecure] and
        // the note it surfaces names only the masked tail.
        val slot = payload.optString("slot", "")
        val label = payload.optString("label", NovaVault.slotLabel(slot))
        val card = cardShell(act)
        titleRow(act, card, "Secure entry — $label")
        noteRow(act, card, "This field is masked and is not a chat message — what you enter goes straight to the encrypted vault and never enters the transcript.")
        val field = EditText(act)
        field.hint = "Enter the $label key"
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        field.setSingleLine(true)
        val fieldLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        fieldLp.topMargin = NovaUi.dp(act, 8)
        card.addView(field, fieldLp)
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        val save = NovaUi.button(act, "Save", primary = true) {
            val result = submitSecure(slot, field.text.toString())
            field.setText("")
            if (result.saved) {
                NovaChat.surfaceNote("Saved $label (${result.maskedTail}).")
            } else {
                NovaChat.surfaceNote("Could not save $label — the vault refused it.")
            }
        }
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(save, lp)
        val dismissLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        dismissLp.leftMargin = NovaUi.dp(act, 8)
        row.addView(
            NovaUi.button(act, "Dismiss", primary = false) {
                // Dismiss dismisses: the field clears, any
                // live capture dies unsaved by the secure
                // tab's own road (NovaChatDoors
                // .secureTabDismiss, the NovaCards Dismiss),
                // and the dismissal persists on this card's
                // payload (NovaChat.dismissSecureCard) so
                // the card itself goes and no re-render
                // brings the entry face back. The note is
                // the tab road's own when a capture stood;
                // otherwise the same words post here.
                field.setText("")
                val hadCapture = try {
                    NovaChatDoors.secureTab() != null
                } catch (e: Exception) {
                    false
                }
                NovaChatDoors.secureTabDismiss()
                NovaChat.dismissSecureCard(messageId)
                card.visibility = View.GONE
                if (!hadCapture) {
                    NovaChat.surfaceNote("Secure entry closed — nothing was saved.")
                }
                NovaChat.onTranscriptChanged?.invoke()
            },
            dismissLp
        )
        card.addView(row)
        return card
    }

    private fun approvalCard(act: NovaMainActivity, payload: JSONObject): View {
        val askId = payload.optString("askId", "")
        val ask = NovaGate.pending.firstOrNull { it.id == askId }
        if (ask != null) return NovaCards.askCard(act, ask)
        // The ask is already answered or withdrawn: the card
        // says so instead of offering a dead Yes/No.
        val card = cardShell(act)
        titleRow(act, card, payload.optString("label", "Approval"))
        noteRow(act, card, "That ask is already answered — nothing is waiting on you here.")
        return card
    }

    private fun mapCard(act: NovaMainActivity, payload: JSONObject): View {
        val card = cardShell(act)
        titleRow(act, card, payload.optString("title", "Places"))
        noteRow(act, card, "Tap a place to open it in the maps app — this card draws no map of its own.")
        val places = payload.optJSONArray("places") ?: JSONArray()
        if (places.length() == 0) {
            noteRow(act, card, "No places in this card.")
            return card
        }
        for (i in 0 until places.length()) {
            val p = places.optJSONObject(i) ?: continue
            val name = p.optString("name", "")
            if (name.isEmpty()) continue
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, NovaUi.dp(act, 6), 0, NovaUi.dp(act, 6))
            val col = LinearLayout(act)
            col.orientation = LinearLayout.VERTICAL
            col.addView(NovaUi.text(act, name, 14f, act.theme.text, bold = true))
            val addr = p.optString("address", "")
            if (addr.isNotEmpty()) col.addView(NovaUi.text(act, addr, 12.5f, act.theme.muted))
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (mapPlaceHasAction(p)) {
                val url = p.optString("url", "")
                val dest = if (url.startsWith("http")) url
                else mapUri(name, p.optDouble("lat", 0.0), p.optDouble("lng", 0.0))
                row.background = NovaUi.rowPress(act, NovaTheme.Radius.SMALL, act.theme.surfaceAlt)
                NovaUi.pressClean(row)
                row.setOnClickListener { openUrl(act, dest) }
            }
            card.addView(row)
        }
        return card
    }

    private fun productCard(act: NovaMainActivity, payload: JSONObject): View {
        val card = cardShell(act)
        titleRow(act, card, payload.optString("title", "Products"))
        val items = listItems(payload)
        if (items.isEmpty()) {
            noteRow(act, card, "No products in this card.")
            return card
        }
        for (item in items) {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 4))
            val image = item.optString("image", "")
            if (image.startsWith("http")) {
                val bmp = act.cachedThreadImage("url:$image")
                if (bmp != null) {
                    val iv = android.widget.ImageView(act)
                    iv.setImageBitmap(bmp)
                    iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    val ivLp = LinearLayout.LayoutParams(NovaUi.dp(act, 56), NovaUi.dp(act, 56))
                    ivLp.rightMargin = NovaUi.dp(act, 10)
                    row.addView(iv, ivLp)
                } else {
                    act.warmThreadImageUrl(image)
                }
            }
            val col = LinearLayout(act)
            col.orientation = LinearLayout.VERTICAL
            col.addView(NovaUi.text(act, item.optString("title", ""), 14f, act.theme.text, bold = true))
            for (line in productLines(item)) {
                col.addView(NovaUi.text(act, line, 12.5f, act.theme.muted))
            }
            val snippet = item.optString("snippet", "")
            if (snippet.isNotEmpty()) {
                val sn = NovaUi.text(act, snippet, 12.5f, act.theme.muted)
                sn.maxLines = 2
                col.addView(sn)
            }
            val url = item.optString("url", "")
            val host = if (url.isNotEmpty()) NovaWeb.hostOf(url) else item.optString("store", "")
            if (host.isNotEmpty()) col.addView(NovaUi.text(act, host, 11.5f, act.theme.muted))
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (url.startsWith("http")) {
                row.background = NovaUi.rowPress(act, NovaTheme.Radius.SMALL, act.theme.surfaceAlt)
                NovaUi.pressClean(row)
                row.setOnClickListener { openUrl(act, url) }
            }
            card.addView(row)
        }
        return card
    }

    private fun flightCard(act: NovaMainActivity, payload: JSONObject): View {
        val card = cardShell(act)
        titleRow(act, card, payload.optString("title", "Trip"))
        noteRow(act, card, "Rows from the search — tap one to open its booking page where a link exists.")
        val trips = payload.optJSONArray("trips") ?: payload.optJSONArray("items") ?: JSONArray()
        if (trips.length() == 0) {
            noteRow(act, card, "No trip rows in this card.")
            return card
        }
        for (i in 0 until trips.length()) {
            val item = trips.optJSONObject(i) ?: continue
            val row = LinearLayout(act)
            row.orientation = LinearLayout.VERTICAL
            row.setPadding(0, NovaUi.dp(act, 6), 0, NovaUi.dp(act, 6))
            val lines = tripLines(item)
            val head = item.optString("title", lines.firstOrNull() ?: "")
            row.addView(NovaUi.text(act, head, 14f, act.theme.text, bold = true))
            for (line in lines.drop(if (lines.isNotEmpty() && lines.first() == head) 1 else 0)) {
                row.addView(NovaUi.text(act, line, 12.5f, act.theme.muted))
            }
            val url = item.optString("url", "")
            if (tripHasAction(item)) {
                row.background = NovaUi.rowPress(act, NovaTheme.Radius.SMALL, act.theme.surfaceAlt)
                NovaUi.pressClean(row)
                row.setOnClickListener { openUrl(act, url) }
            } else {
                row.addView(NovaUi.text(act, "No booking link — search result only.", 11.5f, act.theme.muted))
            }
            card.addView(row)
        }
        return card
    }
}
