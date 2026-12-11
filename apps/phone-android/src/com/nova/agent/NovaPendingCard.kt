package com.nova.agent

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * NovaPendingCard — the pull-up card that sits ON TOP OF the
 * chat bar (vc102 Scope C, owner order 2026-11-19 16:26 EST).
 *
 * When a pending owner-action item is stored (NovaPending),
 * this card is visible on arrival in the chat face — app
 * reopened, chat face shown — without him re-asking
 * anything. Collapsed it is a slim strip (~44dp) wearing the
 * ask's title and a "Pull up" affordance; a tap on the strip
 * expands the full card (title, body, ONE action button);
 * tapping the header again folds it back WITHOUT clearing
 * the item. The card removes itself only when a refresh
 * finds no pending item — resolving is the tenant's
 * business, never the card's.
 *
 * PLACEMENT LAW (vc67 STRUCTURAL LOCK): the composer strip's
 * rect is gate-pinned (Vc67ChatBarFixture) and the chat bar
 * never moves. So the card is an OVERLAY SIBLING: it is added
 * to the activity's root FrameLayout — through the public
 * faceRoot() door, the same mount NovaChatExport's open menu
 * uses — NEVER as a child of the face column, and nothing
 * here writes the strip's layout params, margins or padding.
 * Its bottom margin is computed at refresh time from the
 * strip's own measured heights (see [stripOffsetPx]), so it
 * floats just above the strip wherever the strip stands.
 * As a FrameLayout child with WRAP_CONTENT height it only
 * ever receives touches inside its own bounds — the thread
 * and the bar around it stay fully touchable.
 *
 * [refresh] is the ONLY entry point: the activity hooks call
 * it on app open, on chat-face show, and after a pending
 * action runs. [cardModel] is the pure seam a host fixture
 * pins; refresh renders from it and nothing else decides
 * visibility or labels.
 *
 * DEVIATION (flagged per charter): expansion is TAP-only.
 * The charter allowed tap at minimum with a swipe-up gesture
 * "if the tree's idiom makes it easy" — the tree has no
 * gesture idiom at all (no GestureDetector / fling usage
 * anywhere in the source), so no gesture handler is
 * invented here.
 */
object NovaPendingCard {

    /** What the card shows, decided purely: [visible] iff a
     *  pending item exists; [actionLabel] is "Open" for
     *  every kind — the one tenant-specific label this card
     *  ever carried retired in vc107 with its tenant. */
    data class CardModel(
        val visible: Boolean,
        val title: String,
        val body: String,
        val actionLabel: String
    )

    fun cardModel(pending: NovaPending.Pending?): CardModel {
        if (pending == null) return CardModel(false, "", "", "")
        return CardModel(true, pending.title, pending.body, "Open")
    }

    // ── View state (one card, rebuilt never, updated in
    //    place; the activity is the only context) ─────────

    private var cardView: LinearLayout? = null
    private var headerView: LinearLayout? = null
    private var titleView: TextView? = null
    private var pullLabelView: TextView? = null
    private var chevronView: ImageView? = null
    private var bodyBoxView: LinearLayout? = null
    private var bodyView: TextView? = null
    private var actionView: android.widget.Button? = null

    /** The item currently on screen, "kind@sinceMs": a NEW
     *  item (different key) always arrives COLLAPSED, even
     *  if the previous one was left expanded. */
    private var shownKey: String? = null
    private var expanded: Boolean = false

    /** The kind the action button currently fires. */
    private var currentKind: String = ""

    /** Guards the one deferred re-refresh posted when the
     *  face has not been laid out yet (strip heights read 0),
     *  so refresh never posts a loop of retries. */
    private var relayoutPosted: Boolean = false

    /**
     * The one door the activity hooks call. No pending item
     * → the card (if present) is removed and the state is
     * reset. A pending item → the overlay is built or updated
     * in place and re-anchored above the composer strip.
     */
    fun refresh(act: NovaMainActivity) {
        val pending = NovaPending.current()
        val model = cardModel(pending)
        val root = try {
            act.faceRoot()
        } catch (e: Exception) {
            // Face not built yet — the next hook (chat-face
            // show) lands after buildFace, so standing down
            // here loses nothing.
            return
        }
        // vc104 Scope A stood this card down while the
        // bottom dock (the terminal panel) was open, because
        // it overlays the band the panel's input row sits
        // in. vc107 removes the terminal panel and its dock
        // entire (owner amendment 2026-11-19 20:01 EST), so
        // that stand-down has no referent left and is
        // removed with it; vc102 Scope C behaviour is
        // otherwise unchanged — the card shows exactly when
        // a pending item exists.
        if (!model.visible || pending == null) {
            cardView?.let { (it.parent as? ViewGroup)?.removeView(it) }
            cardView = null
            headerView = null
            titleView = null
            pullLabelView = null
            chevronView = null
            bodyBoxView = null
            bodyView = null
            actionView = null
            shownKey = null
            expanded = false
            currentKind = ""
            return
        }
        val key = pending.kind + "@" + pending.sinceMs
        if (key != shownKey) {
            shownKey = key
            expanded = false
        }
        currentKind = pending.kind

        val offset = stripOffsetPx(act)
        if (offset < 0 && cardView == null) {
            // The face exists but has not been laid out (the
            // strip still measures 0): retry once, on the next
            // frame, rather than anchoring the card wrong.
            if (!relayoutPosted) {
                relayoutPosted = true
                root.post {
                    relayoutPosted = false
                    refresh(act)
                }
            }
            return
        }
        val card = cardView ?: buildCard(act, root)
        if (offset >= 0) {
            val lp = card.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                val target = offset + NovaUi.dp(act, 8)
                if (lp.bottomMargin != target) {
                    lp.bottomMargin = target
                    card.layoutParams = lp
                }
            }
        }
        render(act, model)
    }

    /** Build the overlay card and mount it on the root
     *  FrameLayout, above everything the face already holds.
     *  Structure: header strip (always) + body box (expanded
     *  only). All colours and surfaces come from NovaTheme
     *  tokens through NovaUi helpers — both themes, no
     *  hardcoded colours. */
    private fun buildCard(act: NovaMainActivity, root: FrameLayout): LinearLayout {
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.flatCard(act, 18)
        card.setPadding(NovaUi.dp(act, 14), 0, NovaUi.dp(act, 14), 0)
        // The card consumes its own taps (the openPanel /
        // open-menu idiom) — nothing falls through its bounds
        // to the thread beneath.
        card.isClickable = true

        // Header strip: the collapsed face of the card, and
        // the pull-up / fold-back handle in both states.
        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.minimumHeight = NovaUi.dp(act, 44)
        header.isClickable = true
        header.setOnClickListener {
            expanded = !expanded
            render(act, cardModel(NovaPending.current()))
        }
        val title = NovaUi.text(act, "", 14.5f, NovaTheme.text(), bold = true)
        title.maxLines = 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        header.addView(
            title,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val pull = NovaUi.text(act, "Pull up", 12.5f, NovaTheme.muted())
        val pullLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        pullLp.leftMargin = NovaUi.dp(act, 8)
        header.addView(pull, pullLp)
        card.addView(header)

        // Body box: body text + the ONE action button, shown
        // only while expanded.
        val bodyBox = LinearLayout(act)
        bodyBox.orientation = LinearLayout.VERTICAL
        bodyBox.setPadding(0, NovaUi.dp(act, 2), 0, NovaUi.dp(act, 12))
        bodyBox.visibility = View.GONE
        val body = NovaUi.text(act, "", 13.5f, NovaTheme.muted())
        bodyBox.addView(body)
        val action = NovaUi.button(act, "", primary = true) {
            // The tenant's own door — the SAME one the chat
            // flow fires (no second path). Resolving (and
            // clearing the stored item) is the tenant's
            // business; the re-refresh below simply reflects
            // whatever the store says afterwards.
            act.runPendingAction(currentKind)
            refresh(act)
        }
        val actionLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        actionLp.topMargin = NovaUi.dp(act, 10)
        bodyBox.addView(action, actionLp)
        card.addView(bodyBox)

        // Mount: root FrameLayout, gravity BOTTOM, the
        // composer's own 12dp side margins; the bottom margin
        // is written by refresh() from the strip measurement.
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.gravity = Gravity.BOTTOM
        lp.leftMargin = NovaUi.dp(act, 12)
        lp.rightMargin = NovaUi.dp(act, 12)
        root.addView(card, lp)
        card.bringToFront()

        cardView = card
        headerView = header
        titleView = title
        pullLabelView = pull
        bodyBoxView = bodyBox
        bodyView = body
        actionView = action
        return card
    }

    /** Paint the card from the model + the expanded flag.
     *  The chevron is rebuilt on a state flip (NovaUi.lineIcon
     *  mints a fresh view per call — the tree's idiom), swapped
     *  in as the header's last child. */
    private fun render(act: NovaMainActivity, model: CardModel) {
        val card = cardView ?: return
        titleView?.text = model.title
        bodyView?.text = model.body
        actionView?.text = model.actionLabel
        bodyBoxView?.visibility = if (expanded) View.VISIBLE else View.GONE
        pullLabelView?.text = if (expanded) "Close" else "Pull up"
        card.contentDescription =
            "Pending action: " + model.title +
                if (expanded) ". Tap the header to fold it back." else ". Tap to pull it up."
        val header = headerView ?: return
        val resName = if (expanded) "ic_line_chevron_down" else "ic_line_chevron_up"
        val fresh = NovaUi.lineIcon(act, resName, 14, NovaTheme.muted())
        chevronView?.let { header.removeView(it) }
        chevronView = fresh
        if (fresh != null) {
            val chevLp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            chevLp.leftMargin = NovaUi.dp(act, 4)
            header.addView(fresh, chevLp)
        }
    }

    /**
     * The card's bottom offset from the root's bottom edge:
     * the face column's bottom clearance (its live padding —
     * the system-bar / IME clearance the chrome applies) +
     * the composer strip's own measured heights and layout
     * margins — the same sum the activity's private
     * composerStackHeight() makes for the new-message pill,
     * recomputed here from the view tree because that helper
     * and the strip fields are activity-private.
     *
     * The strip is identified structurally, per the vc67
     * lock's own statement of the form: the composer strip
     * (files pill + model bar + composer bar) is the face
     * column's last three children, in that order, and the
     * face column is the root's one LinearLayout child. Only
     * VISIBLE members count (the files pill stands GONE
     * unless files changed this session). READ-ONLY: nothing
     * here writes a layout param, margin or padding anywhere.
     *
     * Returns -1 when the strip cannot be measured yet (face
     * column missing, or a visible strip member still
     * measures 0 before the first layout pass).
     */
    private fun stripOffsetPx(act: NovaMainActivity): Int {
        val root = act.faceRoot()
        var column: LinearLayout? = null
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is LinearLayout) {
                column = child
                break
            }
        }
        val col = column ?: return -1
        val n = col.childCount
        if (n < 2) return -1
        var h = col.paddingBottom
        var seen = 0
        var i = n - 1
        while (i >= 0 && seen < 3) {
            val child = col.getChildAt(i)
            if (child.visibility == View.VISIBLE) {
                if (child.height <= 0) return -1
                h += child.height
                val lp = child.layoutParams as? LinearLayout.LayoutParams
                if (lp != null) h += lp.topMargin + lp.bottomMargin
            }
            seen++
            i--
        }
        return h
    }
}
