package com.nova.agent

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/** Typed native-event fan-out for screens (dictation, OAuth, health…). */
object NovaEvents {
    val listeners = CopyOnWriteArrayList<(String, Array<out Any?>) -> Unit>()
    fun dispatch(event: String, args: Array<out Any?>) {
        for (l in listeners) {
            try {
                l(event, args)
            } catch (e: Exception) {
            }
        }
    }
}

/**
 * NovaMainActivity owns Nova's account, phone, chat, and feature
 * lifecycles. The app UI is rendered with native Android views.
 */
open class NovaMainActivity : Activity() {
    companion object {
        const val HEALTH_PERMISSIONS_REQUEST = 7742
        /** vc69 T1: Android VPN consent for Nova's own tunnel
         *  (7741 assistant role, 7742 Health Connect taken). */
        const val ASSISTANT_ROLE_REQUEST = 7741
        const val FILE_PICK_REQUEST = 3001
        // vc73 Amendment 13: IMPORT_PICK_REQUEST (3002) is
        // retired — its only door was the Settings Data page's
        // recovery-restore button, deleted with Settings.
        const val CAMERA_REQUEST = 3004
        // vc235 (build 143) §LIVE-DISPLAY: the MediaProjection
        // consent request — fired ONLY from the live display
        // card's Start sharing tap (startLiveDisplayConsent),
        // answered in onActivityResult below.
        const val LIVE_DISPLAY_CONSENT_REQUEST = 9317
        // vc92 Lane H (P-24): the Memory page's import file pick.
        const val IMPORT_PICK_REQUEST = 3005
        // Appearance build: the Settings › Appearance
        // "Your icon" photo pick (the photos door's spec,
        // its own request code — the result leg copies the
        // pick into his account's store as his icon).
        const val AVATAR_PICK_REQUEST = 3006

        // vc212 §RESTORE: the Data controls page's Upload /
        // restore-everything pick (the chartered Files spec,
        // its own request code — the result leg hands the
        // picked zip to NovaRestoreAll for validation).
        const val RESTORE_PICK_REQUEST = 3007

        // vc213 §UPLOAD: the Data controls page's Upload to
        // Nova pick (the chartered Files spec, multiple
        // picks — the result leg hands every picked URI to
        // NovaUpload, which files each piece to its home).
        const val UPLOAD_PICK_REQUEST = 3008
        const val HTML_ATTACH_PICK_REQUEST = 3009

        // vc92 Lane H (App lock): process state — the face was backgrounded.
        @Volatile
        var appLockBackgrounded: Boolean = false

        // Self-drive build: the live face, held weakly — the
        // self-drive executor's one door to the tab machinery
        // (showTabDoor). Set in onCreate, cleared in onDestroy;
        // a null face means no live driving (the executor
        // reports it plainly, never fakes a tab switch).
        @Volatile
        private var faceRef: java.lang.ref.WeakReference<NovaMainActivity>? = null

        /** The live face, or null when none stands. */
        fun faceActivity(): NovaMainActivity? = faceRef?.get()
        /** vc60 G15: tab-cell elevations (dp) — resting / active. */
        const val TAB_CELL_ELEVATION_DP = 3
        const val TAB_CELL_ACTIVE_ELEVATION_DP = 5

        /** UI SCROLL-1 (owner order 2026-11-16 20:40 EST):
         *  "at or near the bottom" — the distance from the
         *  thread's end within which the view counts as
         *  FOLLOWING, in dp. The value is vc60 G6's shipped
         *  48dp: both pre-SCROLL-1 at-bottom checks (renderChat's
         *  sampling, the D10 scroll listener) used it inline;
         *  SCROLL-1 keeps the number and gives it ONE named
         *  definition, consumed through chatFollowAtBottom. */
        const val CHAT_NEAR_BOTTOM_DP = 48

        /** vc217 §FACE-PACKAGE item 5b: the jump-to-bottom
         *  arrow's FAR distance, in dp — when the last item
         *  is the last visible one but its remaining tail
         *  runs past this, he counts as too far up and the
         *  arrow stands (NovaChatListModel.jumpArrowShows;
         *  a whole message below the fold always counts). */
        const val CHAT_ARROW_FAR_DP = 160

        /** UI SCROLL-1 pure seam: is the thread at/near its
         *  bottom? True when scrollY + viewHeight reaches
         *  within [thresholdPx] of childHeight. Pure (pixels
         *  in, boolean out) so the fixture and BOTH call sites
         *  — renderChat's pre-rebuild sampling and the live
         *  OnScrollChanged listener — share one truth. */
        fun chatFollowAtBottom(scrollY: Int, viewHeight: Int, childHeight: Int, thresholdPx: Int): Boolean =
            scrollY + viewHeight >= childHeight - thresholdPx

        /** UI SCROLL-1 pure seam: the follow ACTION for one
         *  render, from NovaChat.scrollDecision's base decision
         *  plus the follow state:
         *   - chatChanged -> "none" (the seam's own answer,
         *     unchanged; renderChat's vc88 entry anchor —
         *     Changes 19+20, 2026-11-18 — overrides the
         *     APPLIED action to "bottom" on entry, superseding
         *     G6's opens-at-its-own-position at the applied
         *     layer only);
         *   - NOT following -> "restore" (new content never
         *     yanks a mid-read user in either direction — his
         *     exact Y is put back on the rebuilt list; the
         *     jump-to-latest pill is his door down);
         *   - following + count growth (base "bottom") or
         *     IN-PLACE growth (streamed characters, thinking
         *     text, a step's growing detail — no count moves)
         *     -> "bottom";
         *   - following + no growth -> "restore" (his saved Y
         *     IS the bottom offset when nothing grew). */
        fun chatFollowAction(baseDecision: String, following: Boolean, contentGrewInPlace: Boolean, chatChanged: Boolean): String {
            if (chatChanged) return "none"
            if (!following) return "restore"
            return if (baseDecision == "bottom" || contentGrewInPlace) "bottom" else "restore"
        }

        /** vc96 Defect A pure seam: should a layout change
         *  re-pin the thread to the bottom? Following is a
         *  STATE, not an event: while the follow state is on,
         *  ANY change to the child's height or the viewport's
         *  height re-pins — whenever it happens, however it
         *  was caused (a render, the reveal's in-place growth,
         *  a dock animation frame, the IME). The pin ends only
         *  when the follow state ends (he scrolls away) or the
         *  view is destroyed. This replaces vc94's settle
         *  predicate (two consecutive equal heights, capped
         *  at 12 passes), which died on the first plateau of
         *  the up-to-5s in-place reveal and left the thread
         *  short of the bottom on device — the owner's
         *  v15.5.7 verdict: messages do not stay at the
         *  bottom. No cap, no settle predicate, no timing
         *  assumption. (The retired seam's name and truth
         *  table live in the vc96 fence record and in
         *  Vc94ScrollFixture's correction note; the battery
         *  pins the old mechanism's absence by that name, so
         *  it is not repeated here.) */
        fun chatPinOnLayout(following: Boolean, heightChanged: Boolean): Boolean =
            following && heightChanged

        /** ROLLBACK FIX (owner report 2026-11-23 12:47 EST:
         *  "the roll backs is still counting up"): the bottom
         *  pin's PLAN, pure. The pin this serves replaces
         *  scrollToPosition(last) as the follow primitive —
         *  on the vendored LinearLayoutManager (1.3.2), a
         *  plain scrollToPosition whose target view exists
         *  and is TALLER than the viewport anchors the item's
         *  TOP to the viewport top (updateAnchorFromPendingData:
         *  child measurement > total space ->
         *  assignCoordinateFromPadding -> start padding), so
         *  every follow pin during a long stream teleported
         *  the view to the first line of her answer. The plan:
         *   - last item not laid out -> "seek" (bring it into
         *     existence; with no existing child the pending-
         *     data path end-anchors, and the settle below
         *     corrects any residue);
         *   - laid out, bottom edge flush -> "none";
         *   - laid out, any other offset -> "delta": scroll
         *     by chatBottomPinDelta — a relative, extent-
         *     clamped scroll that lands flush at the bottom
         *     for ANY item height and converges to no
         *     movement once flush. */
        fun chatBottomPinPlan(lastItemLaidOut: Boolean, lastItemRemainingPx: Int): String {
            if (!lastItemLaidOut) return "seek"
            return if (lastItemRemainingPx == 0) "none" else "delta"
        }

        /** The pin's scroll delta for the "delta" plan: the
         *  last item's own overshoot past the viewport's
         *  content bottom (negative closes a gap below it).
         *  Pure so the fixture drives the exact arithmetic
         *  the helper applies to the live views. */
        fun chatBottomPinDelta(lastItemRemainingPx: Int): Int = lastItemRemainingPx

        /** The live activity, for chat doors that must touch the UI (panel, pickers). */
        @Volatile var current: NovaMainActivity? = null

        /** Durable jobs are reconciled once after this process loads
         *  each account's store. Activity recreation must not mark jobs
         *  interrupted while their background workers are still alive. */
        private val reconciledJobAccounts = HashSet<String>()

        @Synchronized
        fun reconcileJobsOnceForProcess(accountId: String) {
            if (accountId.isEmpty() || !reconciledJobAccounts.add(accountId)) return
            try {
                NovaJobs.reconcileOnStart()
            } catch (e: Exception) {
                reconciledJobAccounts.remove(accountId)
                NovaLog.w("NovaJobs:startup", e)
            }
            // TASK-CONTEXT REPAIR (owner instruction
            // 2026-12-05): the same once-per-account start
            // sweeps the auto-resume chains — a chain the
            // process died inside parks preserved instead of
            // standing mislabelled "active" (NovaChat's
            // reconcile; it never re-enqueues anything).
            try {
                NovaChat.reconcileTaskChainsOnStart()
            } catch (e: Exception) {
                NovaLog.w("NovaChat:task-chain-reconcile", e)
            }
        }
    }

    lateinit var theme: NovaTheme.Tokens
    private lateinit var root: FrameLayout
    private lateinit var screenBox: LinearLayout
    private lateinit var topBar: LinearLayout
    // vc216 amendment 3 §OVERLAY: the spacer that stands in
    // the face column at the top bar's old slot — the bar
    // floats on root now; applyChatHostBound drives this
    // spacer's height (0 on chat, the bar's measured height
    // elsewhere) so off-chat faces keep their shipped
    // geometry while the chat thread rises to the screen top.
    private var headerSpacer: View? = null
    // vc213 §MENU: the menuButton field is gone with the
    // button itself (the three-line panel opener, removed
    // on the owner's word — his side pull is the one way
    // into the panel now).
    /** vc66 F9: the CALL pill field that lived here (vc59
     *  F2) is DELETED with the pill itself. (vc90 Change 3a:
     *  the in-chat voice call is REMOVED entire — startCall()
     *  and its last door, the panel's Call row, are deleted
     *  with NovaCall itself.) */
    // vc73 Amendment 9: the header's right-panel summon field
    // is DELETED with the panel it summoned (see buildFace).
    private lateinit var topTitle: TextView
    /** vc60 G5: the top bar's back control (chevron disc,
     *  menu-button geometry); show() drives its visibility
     *  through NovaFaceLogic.backVisible. */
    private var backBtn: LinearLayout? = null
    /** vc88 Change 12 (owner order 2026-11-18 14:33 EST):
     *  the header-right "Open" button on the chat page (beside
     *  where the call affordance lives — the panel's Call row
     *  keeps its own door); show() drives its visibility with
     *  the same chat-only rule as the two-lines button
     *  (NovaFaceLogic.twoLinesVisible). Its tap opens
     *  NovaChatExport's Share / Download / SOUL.md menu. */
    private var openBtn: LinearLayout? = null
    /** vc88 Change 21 (owner orders 2026-11-18 15:07–15:11
     *  EST): the header REVIEW icon — sits beside the Open
     *  button on the chat page while ANY card waits in
     *  NovaPendingCards (approval, setup, secure, job); GONE
     *  when nothing is pending. Its tap lands on the chat
     *  thread at its live end, where the waiting cards render.
     *  Chat-screen only, like openBtn (show() stands it down
     *  off chat; renderChat/refreshReviewBtn derive its
     *  visibility from NovaPendingCards.count()). */
    private var reviewBtn: LinearLayout? = null
    /** vc60 G7: the chat host — root index 0, behind the
     *  column; renderChat homes the thread's ScrollView here
     *  so messages run under the floating header. show()
     *  drives its visibility. vc62 J1: the host is NO LONGER
     *  full-screen — applyChatHostBound() ends its height
     *  exactly at the dock's top edge (root height −
     *  composerStackHeight()), so the thread can never
     *  render behind the dock; the top stays unbounded
     *  (messages still slide under the floating header). */
    private lateinit var chatHost: FrameLayout
    /** vc60 G5: navigation history — (screen, arg) pairs,
     *  pushed by show() via NovaFaceLogic.nextStack. */
    private val screenStack = ArrayDeque<Pair<String, String>>()
    private var navigatingBack = false
    /** vc60 G13: the live typing-dots view — RETIRED by UI
     *  DOTS-1 (owner order 2026-11-16 20:40 EST): the animated
     *  typing dots are removed wherever the Thinking display
     *  is present; the Thinking box is the working signal.
     *  The field stays declared (null forever) so onDestroy's
     *  guarded cancel below remains a no-op. */
    private var typingDotsView: View? = null
    /** The header name line's field, RETIRED as a view in
     *  vc59 (F1): the capsule that carried it is gone and no
     *  name is composed on the chat face anymore. The
     *  declaration stays — never initialised — so the screen
     *  switch's guarded refresh (it checks initialisation
     *  first) remains a no-op; the bar title carries the name
     *  on the other screens, unchanged. */
    private lateinit var capName: TextView
    /** vc131: the header mark in the top bar's centre zone
     *  (nova-header-mark.png), set by headerMarkBitmap(). */
    private var headerMarkImg: android.widget.ImageView? = null
    private var headerMarkCache: android.graphics.Bitmap? = null
    private var headerMarkTried = false
    /** The Cabinet build (Episode 14 correction, owner
     *  ruling 2026-11-24): the context readout is FLAT —
     *  a token count at the right end of the model bar's
     *  own line, opposite the picker. The BUILD 69 bubble
     *  strip (the rounded card above the chat bar carrying
     *  a message count and a Clear pill) is REMOVED entire:
     *  the count he asked for is TOKENS — what the model
     *  actually uses — and deletion already lives on the
     *  per-message road (Copy / Share / Reply / Delete).
     *  Set only by refreshContextToken(). */
    private var contextTokenView: TextView? = null
    /** System-bar insets (vc59, F3, 2026-11-16): captured by
     *  the window-insets listener installed in buildFace and
     *  applied by applyWindowInsetsToChrome(). Zero until the
     *  listener first fires (and genuinely zero where the
     *  system reports none, e.g. some split-screen shapes). */
    private var sysTopInset = 0
    private var sysBottomInset = 0
    /** vc61 H5: the IME (keyboard) bottom inset, captured by
     *  the same insets listener (SDK >= 30 branch only; the
     *  pre-30 legacy path leaves it 0 and is unchanged).
     *  applyWindowInsetsToChrome() turns it into the face
     *  column's bottom padding, so the whole dock rides
     *  above the keyboard under targetSdk 35 edge-to-edge. */
    private var imeBottom = 0
    /** vc61 H5: the face column itself (a buildFace local
     *  until now) — held so applyWindowInsetsToChrome() can
     *  pad its bottom by the IME inset. */
    private var faceColumn: LinearLayout? = null
    // vc62 J5: the vc61 H2 halo + aurora are STRUCK (owner law
    // 2026-11-16 17:29 EST — flat face, no halo, no glow wash).
    // (vc90 Change 2: the logo's working hue-cycle is REMOVED —
    // the mark now sits in its own colours in every state.)
    // vc62 J6: the overlay host for the
    // drawer overlay — a full-size frame on
    // root above the column. (The Her sheet that shared
    // this host is DELETED with her page — owner rider
    // 2026-11-21.) Overlays never touch the back stack.
    private var overlayHost: FrameLayout? = null
    private var panelScrim: View? = null
    private var panelDrawer: LinearLayout? = null
    // Owner rider (2026-11-21): herOverlay is DELETED with
    // her page — the logo page/panel and its overlay door
    // are removed entire (see the removal note at the
    // openHer site).
    // ---------- V14 docked shell (W2) ----------
    // vc66 THEME R2/R4 RE-POINTING RECORD: the V14_* colour
    // literals that used to be defined here are DELETED —
    // every site now calls the NovaTheme mode token directly,
    // so the flat-dark / light theme law lives in exactly one
    // place (NovaTheme, THEME track):
    //   V14_PANEL_FILL_* (header chips)  → NovaTheme.composerFill()
    //   V14_PANEL_FILL_DARK (strokes)    → NovaTheme.hairline()
    //   V14_CHAT_INK                     → NovaTheme.chatInk()
    //   V14_HIS_INK                      → NovaTheme.hisInk()
    //   V14_SPACE_TOP/MID/BOTTOM         → NovaUi.spaceGround(panel=false)
    //                                      + NovaTheme.spaceTop() (header scrim)
    //   V14_DIFF_ADD / V14_DIFF_DEL      → NovaTheme.diffAdd() / diffDel()
    //   V14_DOTS_INK                     → NovaTheme.muted()
    //   V14_MINE_BG                      → NovaTheme.hisBubble()
    //   V14_RXN_DARK / V14_RXN_LIGHT     → NovaTheme.surfaceAlt()
    //   V14_OPT_BG/BORDER/INK            → NovaTheme.optChipBg() /
    //                                      optChipBorder() / optChipInk()
    //   (chosen chip fill)               → NovaTheme.optChipOn()
    //   V14_CHIP_STROKE                  → NovaTheme.hairline()

    /** The dock containers (V14 layout): leftDockOuter wraps
     *  the leftDock content (its vc66 drag handle is removed
     *  by vc94 Order 10). (vc73
     *  Amendment 9: the right dock is removed with the
     *  right-side panel. vc107: the bottom dock is removed
     *  with the terminal panel — the left dock is the only
     *  dock, and the bottomDock field is deleted with it.) */
    private var dockRow: LinearLayout? = null
    private var chatColumn: LinearLayout? = null

    // ---------- Appearance build: the regular opening face ----------
    // (owner order 2026-11-24 13:56 EST): while the chat on
    // screen is EMPTY, the face is the opening face — the
    // Nova AI banner stands at the top of the chat column and
    // the composer strip sits in the MIDDLE of the page (the
    // openingSpacer takes an equal share of the face column's
    // free space below the dock row, so the strip lands at
    // the vertical middle). The first message retires both:
    // banner GONE, spacer weight 0, the strip drops to the
    // bottom and the conversation runs the regular way.
    // refreshOpeningFace is driven from renderChat's
    // reconcile (the model's item list empty ⇔ opening) and
    // from show() (leaving the chat retires the state).
    // BUILD 29 LEG 3 (owner, 2026-12-02 14:29 EST) settles
    // the opening face's logos + bar on top of that form:
    // the FIRST logo (the top bar's centre mark) stood
    // only till the first message till build 31
    // §LOGO-OVER-FLOW, which keeps it floating over the
    // flow at all times in the chat; the SECOND logo (the
    // banner's hero tile) is removed whole; the bar's
    // middle seat till the first message is the spacer
    // drive below. The decision is NovaOpeningFace's.
    private var openingBanner: LinearLayout? = null
    private var openingSpacer: View? = null
    private var openingFaceOn: Boolean = false
    private var openingGreeting: android.widget.TextView? = null
    private var openingIconHost: android.widget.FrameLayout? = null

    private fun refreshOpeningFace(opening: Boolean) {
        // BUILD 29 LEG 3 (owner, 2026-12-02 14:29 EST): the
        // opening decision is NovaOpeningFace's pure rule —
        // the second logo is removed whole, the bar centred
        // till the first message. BUILD 31 §LOGO-OVER-FLOW
        // (owner's 👍, 2026-12-02 20:49 EST) amends the
        // first logo's part: the mark floats over the flow
        // at ALL times in the chat and no longer retires at
        // the first message. This function renders it.
        val face = NovaOpeningFace.state(onChat = screen == "chat", chatEmpty = opening)
        val on = face.opening
        openingFaceOn = on
        // BUILD 33 §MOTIONSITES (leg D): her face/logo page
        // — the opening banner — rises in on the one
        // transition that opens it (GONE -> VISIBLE). A
        // renderChat reconcile that finds it already
        // standing never replays the rise; the thread, the
        // composer, the top bar and the steps form are
        // untouched by this line.
        val bannerWasShown = openingBanner?.visibility == View.VISIBLE
        openingBanner?.visibility = if (face.bannerShown) View.VISIBLE else View.GONE
        if (face.bannerShown && !bannerWasShown) openingBanner?.let { NovaMotion.riseIn(it) }
        applyOpeningMark(face)
        if (on) {
            // The greeting + the top-right icon are re-derived
            // from his account record every time the opening
            // face stands: the name he put in at the
            // beginning, and the icon his messages wear.
            val acct = NovaAccounts.sessionAccount()
            openingGreeting?.text = NovaUserIconLogic.greetingFor(acct?.optString("name", "") ?: "")
            val host = openingIconHost
            if (host != null) {
                host.removeAllViews()
                if (acct != null) {
                    val iv = NovaUserIcon.iconView(this, acct, 36)
                    iv.setOnClickListener { show("setpage", "appearance") }
                    host.addView(iv)
                }
            }
        }
        openingSpacer?.let { sp ->
            val lp = sp.layoutParams as? LinearLayout.LayoutParams
            val w = if (face.barCentered) 1f else 0f
            if (lp != null && lp.weight != w) {
                lp.weight = w
                sp.layoutParams = lp
            }
        }
        // BUILD 149 §GREETING-CENTERED: the thread host
        // yields its weight while the banner stands, so
        // the banner (and the greeting centred in it)
        // takes the chat column's full height on the
        // opening; the banner's retirement at the first
        // message restores the thread's standing weight
        // on the same render. The thread is empty for
        // exactly the opening's life, so nothing rendered
        // moves.
        threadHost?.let { th ->
            val lp = th.layoutParams as? LinearLayout.LayoutParams
            val w = if (face.bannerShown) 0f else 1f
            if (lp != null && lp.weight != w) {
                lp.weight = w
                th.layoutParams = lp
            }
        }
    }

    /** BUILD 29 LEG 3: the one seam that renders the top
     *  bar's mark from the opening-face state — VISIBLE at
     *  ALL times on the chat screen since build 31
     *  §LOGO-OVER-FLOW (the mark floats fixed over the
     *  steps and messages, behind the fade scrim's top; it
     *  no longer retires at the first message), INVISIBLE
     *  never on chat (logoSeatHeld is pinned false — the
     *  branch stands for the state's shape), GONE off the
     *  chat screen. Its seat and the bar's 84dp height
     *  stand exact either way, so every seat derived from
     *  the bar stands. show() renders through the same
     *  seam. */
    private fun applyOpeningMark(face: NovaOpeningFace.State) {
        headerMarkImg?.visibility = when {
            face.logoShown -> View.VISIBLE
            face.logoSeatHeld -> View.INVISIBLE
            else -> View.GONE
        }
    }
    private var threadHost: FrameLayout? = null
    private var leftDockOuter: LinearLayout? = null
    private var leftDock: LinearLayout? = null
    // vc90 Change 2 (owner order 2026-11-18 20:44 EST): the
    // floating logo's glow halo (DP-18) is REMOVED with the
    // working animation entire — no halo view is built, and
    // the logoGlow field is deleted with it. The mark alone
    // stands, in its own colours, working or at rest.
    /** The under-logo step line (owner's STEPS + HEADER DISPLAY
     *  law, 2026-11-21; lane nova-underlogo): the row that pops
     *  up directly underneath the floating logo while she
     *  performs — the step-kind icon and the doing-line inside
     *  the soft pill bubble of the owner's STEP-LINE LAW
     *  (2026-11-22): silver words, her blue on the icon, the
     *  whole sentence always shown. Built beside the
     *  floating-logo site in buildFace, driven from tickChrome
     *  through NovaUnderLogo's pure seam; GONE entire at rest. */
    private var underLogoZone: LinearLayout? = null
    private var underLogoIconHost: FrameLayout? = null
    private var underLogoLine: TextView? = null
    /** vc233 §STEPS-ATTACHED (owner, 2026-12-06 — build
     *  141): the logo's GLOW — a soft light field behind
     *  the joined assembly (bubble pulled up to the
     *  word's baseline; no connector piece), spilling
     *  across the join onto the bubble. A root child
     *  beside the zone, standing exactly while it stands
     *  and going with it. Only the steps attach; nothing
     *  else wears it. */
    private var underLogoGlow: View? = null
    private var underLogoShownText: String = ""
    // BUILD 149 §UPTOP-SPECIFIC: whether the standing
    // up-top line is a step's OWN line (stepLineText of
    // its record) as opposed to the thinking feeder's
    // phase line — the swap's due rule (NovaUnderLogo
    // .swapDue) reads it: a step's line never waits out
    // a feeder line's hold.
    private var underLogoShownStepLine: Boolean = false
    private var underLogoShownIcon: String = ""
    /** When the standing under-logo pair was shown — the
     *  minimum-hold stamp (NovaUnderLogo.MIN_HOLD_MS). */
    private var underLogoShownSince: Long = 0L
    /** Sharpening freeze (2026-11-22): the id of her newest
     *  message when the current turn's zone first showed —
     *  the anchor NovaUnderLogo.answerRendered reads to tell
     *  whether the turn's answer has rendered yet, so the
     *  final step line stands until it has. */
    private var underLogoTurnAnchor: String = ""
    /** vc214 amendment §STEPS: the rail lines' open-breakdown
     *  set — the lines of NovaStepsView.railView (the live
     *  tail's and the settled messages' alike) whose breakdown
     *  the owner has tapped open, keyed by line id.
     *  Activity-instance UI state like the record doors beside
     *  it. */
    private val railExpanded = HashSet<String>()
    /** vc214 amendment §STEPS (restored in vc341 from the vc332
     *  wiring, at the owner's word): the "Show her work live"
     *  toggle row underneath the chat bar (the face-column row
     *  built in buildFace below the composer bar), and the value
     *  it currently shows — the chrome tick keeps the row true
     *  when the same setting is flipped at its Settings home.
     *  The row writes the ONE standing setting
     *  (NovaPhoneHands.LIVE_KEY) through its standing door; the
     *  self-drive manner switch is a different key and is never
     *  merged with it. */
    private var workLiveRow: LinearLayout? = null
    private var workLiveShown: Boolean? = null
    /** vc215 §STEPS-VSCODE: the seat line's dropdown list
     *  (her router chain), built in the face column directly
     *  above the model bar; GONE unless the seat was tapped. */
    private var seatDrop: LinearLayout? = null
    private var modelDropProvider: String = "openrouter"
    private var openCodeCatalogRefreshInFlight = false
    private var openCodeCatalogAutoAttempted = false
    /** vc214 amendment §STEPS: the reveal instant a delayed
     *  render is currently scheduled for (0 = none) — the
     *  rail's pace scheduler's stamp, so a burst of renders
     *  schedules one landing, not a queue of them. */
    private var railRevealStamp: Long = 0L
    /** STEP LIST (step-list lane, 2026-11-29): the pill's
     *  expansion — the dark card that opens beneath the pill
     *  with the turn's whole step record (NovaStepEngine).
     *  [stepListSig] is the last-rendered record's signature;
     *  the chrome tick rebuilds the card only when it moves. */
    private var stepListPanel: ScrollView? = null
    private var stepListRowsBox: LinearLayout? = null
    private var stepListOpen = false
    private var stepListSig: String = ""
    /** vc224 §STEPS-STAY: how many record rows the step
     *  list last rendered — the drive's freeze read
     *  (NovaUnderLogo.stepListFreezes): once a turn's rows
     *  stand in the list, the settle's drain of the live
     *  ledger must not empty them. */
    private var stepListRowCount: Int = 0
    // vc206 (Section E): the group chat sheet — its own composer + thread.
    private var groupPanel: LinearLayout? = null
    private var groupPanelScroll: android.widget.ScrollView? = null
    private var groupPanelBody: LinearLayout? = null
    private var groupPanelOpen: Boolean = false
    private var groupInput: android.widget.EditText? = null
    private var groupShownVersion: Long = -1L
    private var groupShownChat = ""
    // BUILD 31 §GROUP-DM: the group sheet's DM view — the
    // member whose direct thread stands (null = the room
    // floor), its thread-version bookkeeping, the sheet
    // composer's send button (the OpenCode DM reads Stop
    // while its turn runs), and the OpenCode DM's probe
    // standing (its state line names the link from the
    // probe's answer — dead named, never dressed).
    private var groupPanelDm: String? = null
    private var dmShownVersion: Long = -1L
    private var dmLive: Boolean? = null
    // BUILD 33 §GROUP-BUBBLE: the room rides as a bubble
    // on the ROOT FrameLayout (above the chat column) —
    // its scrim, its running motion, the pop watch's
    // bookkeeping (per-thread versions primed on the
    // first tick, the seen watermark, the unread count
    // the top-bar badge reads), and the top-bar Group
    // button + badge it drives.
    private var groupScrim: View? = null
    private var groupPanelAnim: Animator? = null

    // vc225 §PANEL-PHONE-ICON — the call pill: a vertical
    // pill over the flow carrying EXACTLY TWO controls
    // (hang up + mute), nothing else. It opens only while
    // a live session is actually running; the tick closes
    // it the moment the session is gone, so it can never
    // pose as live.
    private var callPill: LinearLayout? = null
    private var callPillOpen: Boolean = false
    private var callPillMuteIcon: android.widget.ImageView? = null
    private var groupPopPrimed: Boolean = false
    private var groupWatchGroupVersion: Long = -1L
    private var groupWatchDmVersion: Long = -1L
    private var groupWatchOcVersion: Long = -1L
    private var groupSeenWatermark: Long = 0L
    private var groupUnread: Int = 0
    private var groupBtn: FrameLayout? = null
    private var groupBtnBadge: TextView? = null
    private var groupBtnLabel: TextView? = null
    private var groupChatModeOn = false
    // BUILD 31 (room additions): the job board's shown
    // version, the room asks' shown signature (either
    // door's answer re-reads the same standing record),
    // and the OpenCode DM's board job (settled by the
    // tick when its turn's running flag falls).
    private var boardShownVersion: Long = -1L
    private var roomAsksSig: String = ""
    private var dmBoardJob: String? = null
    private var groupSendBtn: TextView? = null
    private var groupTab: View? = null
    /** vc73 Amendment 10 (owner order 2026-11-18 04:53 EST):
     *  the DP-10 working dim — the 45% black veil over the chat
     *  column while a turn was live — is REMOVED, field and all.
     *  While she works the chat surface keeps its normal
     *  appearance; the working state is shown only by the
     *  non-dim signals (the three dots below, her status
     *  line). Nothing replaces it. (vc73 Amendment 9 corrects
     *  this comment's one panel reference: the work panel it
     *  named is removed by that amendment.) */
    /** (The DP-10 three-dots row that stood here is removed
     *  by OWNER RIDER 2, 2026-11-22 — the "Nova is working"
     *  line is the chat's one working signal now.) */
    /** vc93 A2-4: the secure-entry card's stable host (built in
     *  buildFace in the chat column, above the composer strip),
     *  the card currently hosted in it, and the capture-state
     *  key that card was built for — a re-render with the same
     *  key keeps the very same card view, so the masked field
     *  keeps focus, cursor and IME across renders. */
    private var secureCardHost: LinearLayout? = null
    private var secureCardView: View? = null
    private var secureCardKey: String = ""
    /** vc93 A2-3: the reveal target's body TextView from the
     *  render that created it (messageView registers it while
     *  the message is NovaChat's reveal target), plus the id /
     *  full text it reveals — the reveal ticker updates this
     *  view's text in place instead of rebuilding the thread. */
    private var revealTargetView: TextView? = null
    private var revealTargetId: String = ""
    private var revealTargetText: String = ""
    /** The "…" chat menu's scrim + card (DP-16), while open. */
    private var chatMenuScrim: View? = null
    private var chatMenuCard: View? = null

    private lateinit var composerBar: LinearLayout

    // ---------- defect-fix lane (defect 4, 2026-11-22): composer drafts ----------
    // The draft lives in the STORE (NovaChat.saveComposerDraft,
    // keyed per chat), never only in the field — so it survives
    // navigation, recreation and process death. The activity
    // keeps only the in-memory binding: which chat the field's
    // current text belongs to, and the throttled flush.
    private var draftChatId: String = ""
    private val draftFlush = object : Runnable {
        override fun run() { captureComposerDraft(flushNow = true) }
    }

    /** Capture the field's current text as [draftChatId]'s
     *  draft. Typing captures are throttled (750 ms); exit
     *  paths call with flushNow = true. An empty field with no
     *  reply armed CLEARS the stored draft (never resurrects). */
    private fun captureComposerDraft(flushNow: Boolean) {
        if (!::composerInput.isInitialized) return
        val chatId = draftChatId.ifEmpty { NovaChat.activeChat().optString("id") }
        if (chatId.isEmpty()) return
        val text = composerInput.text?.toString() ?: ""
        if (text.isEmpty() && NovaChat.pendingReplyQuote.isNullOrEmpty()) {
            renderHandler.removeCallbacks(draftFlush)
            NovaChat.clearComposerDraft(chatId)
            return
        }
        if (!flushNow) {
            renderHandler.removeCallbacks(draftFlush)
            renderHandler.postDelayed(draftFlush, 750)
            return
        }
        val sel = try { composerInput.selectionStart } catch (e: Exception) { -1 }
        NovaChat.saveComposerDraft(
            chatId,
            NovaComposerDraft.Entry(text, sel, NovaChat.pendingReplyQuote ?: "", System.currentTimeMillis())
        )
    }

    /** Restore the ACTIVE chat's stored draft into the field
     *  (text + selection + the reply quote), behind the pure
     *  shouldRestore gate. A chat switch flushes the outgoing
     *  chat's pending text first — under ITS id. */
    private fun restoreComposerDraft() {
        if (!::composerInput.isInitialized) return
        val activeId = NovaChat.activeChat().optString("id")
        if (activeId.isEmpty()) return
        if (draftChatId.isNotEmpty() && draftChatId != activeId) {
            captureComposerDraft(flushNow = true)
        }
        // The pure restore gate: the saved draft's chat must
        // BE the now-active chat (keyed equality — a draft
        // captured under one chat can never land in another).
        if (!NovaComposerDraft.shouldRestore(activeId, NovaChat.activeChat().optString("id"))) return
        draftChatId = activeId
        val e = NovaChat.composerDraft(activeId) ?: return
        // Never stomp different text he has already typed into
        // this field in this session.
        val current = composerInput.text?.toString() ?: ""
        if (current.isNotEmpty() && current != e.text) return
        if (e.text.isNotEmpty() && current != e.text) {
            composerInput.setText(e.text)
            val sel = NovaComposerDraft.clampSelection(e.sel, e.text.length)
            try { composerInput.setSelection(sel) } catch (ex: Exception) { }
        }
        if (e.reply.isNotEmpty() && NovaChat.pendingReplyQuote.isNullOrEmpty()) {
            NovaChat.pendingReplyQuote = e.reply
            replyChip?.text = "↩ ${e.reply}  (tap to clear)"
            replyChip?.visibility = View.VISIBLE
        }
        refreshComposerActions()
    }

    /** The bar-as-focus-door (defect 4): a tap anywhere on the
     *  composer card/bar that is not a control lands in the
     *  field — focus + keyboard — instead of falling through
     *  to whatever sits behind the bar. */
    private fun focusComposer() {
        if (!::composerInput.isInitialized) return
        // vc206 (Section E): the group sheet shares the
        // dock space on the same terms — the chat bar's tap
        // is the keyboard's alone.
        closeGroupPanel()
        composerInput.requestFocus()
        try {
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(composerInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        } catch (e: Exception) { }
    }

    /** GROUP SHEET — open (vc206, Section E): the Group
     *  tab's tap. The sheet docks at the foot of the chat
     *  column; the thread stands at its last message. */
    /** vc206 (Section G3): the /group command's face door —
     *  the same landing as the Group tab's tap. */
    fun openGroupPanelDoor() {
        if (screen != "chat") show("chat")
        groupChatModeOn = true
        refreshGroupBtn()
    }

    /** vc213 §ICONS: the share menu's Group row — the
     *  removed Group tab's own toggle (open when closed,
     *  close when open), reached from inside the share
     *  icon's menu. The sheet's machinery is unchanged. */
    fun toggleGroupPanelDoor() {
        if (screen != "chat") show("chat")
        groupChatModeOn = !groupChatModeOn
        refreshGroupBtn()
    }

    // ---- vc225 §PANEL-PHONE-ICON: the call pill ----
    //
    // The phone icon's tap (NovaScreens.panelPhoneRow)
    // lands here. The pill is a vertical pill over the
    // flow carrying EXACTLY TWO controls and nothing else:
    // HANG UP (end call) and MUTE (microphone
    // mute/unmute) — no expand button, no extra controls,
    // in his screenshot's form (vertical pill, hang-up
    // red at top, mic below). Both controls act on the
    // REAL live session: hang-up ends it + releases the
    // microphone; mute toggles the owner's microphone.
    // LIVE CHAT MAKES NO NEW SCREEN: the pill is an
    // overlay on the root FrameLayout, never a navigation
    // — show() is never called, the thread, composer and
    // top bar stand exactly as they were, and everything
    // said lands in that thread as ordinary chat messages
    // (NovaLiveService.landLiveLine). The pill opens only
    // while a session is actually live; tickChrome closes
    // it the moment the session is gone.
    /** The phone icon's tap: toggle the pill. A tap with
     *  no session starts one (mic permission first); a tap
     *  with a live session opens/closes the pill without
     *  touching the session — hang-up is the only way the
     *  pill ends a session. */
    fun toggleCallPill() {
        if (callPillOpen) {
            closeCallPill()
            return
        }
        if (NovaLiveService.isLive()) {
            openCallPill()
            return
        }
        val granted = checkSelfPermission(NovaMicRoad.PERMISSION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestPermissions(arrayOf(NovaMicRoad.PERMISSION), 9102)
            return
        }
        startLiveSessionAndPill()
    }

    /** Start the service, then open the pill only once
     *  the session is actually live — a refused start
     *  (no engine, no backend, no token) never opens a
     *  pill that poses as live; the refusal is named in
     *  the thread instead. */
    private fun startLiveSessionAndPill() {
        NovaLiveService.start(this)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (NovaLiveService.isLive()) {
                openCallPill()
            } else {
                val why = NovaRealtimeClient.lastError()
                    ?: "no WebRTC engine is bundled in this build yet"
                NovaChat.surfaceNote("Live voice did not start: $why")
            }
        }, 800)
    }

    private fun openCallPill() {
        val host = overlayHost ?: return
        var pill = callPill
        if (pill == null) {
            pill = buildCallPill()
            callPill = pill
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            lp.leftMargin = NovaUi.dp(this, 16)
            host.addView(pill, lp)
        }
        refreshCallPillMute()
        pill.visibility = View.VISIBLE
        callPillOpen = true
    }

    private fun closeCallPill() {
        callPillOpen = false
        callPill?.visibility = View.GONE
    }

    /** The pill itself: a vertical pill, rounded dark,
     *  with EXACTLY TWO controls — hang up (red handset,
     *  top) and mute (mic, below). No expand button, no
     *  extra controls, no labels drawn (the names live in
     *  the contentDescriptions, as on the panel rows). */
    private fun buildCallPill(): LinearLayout {
        val pill = LinearLayout(this)
        pill.orientation = LinearLayout.VERTICAL
        pill.gravity = Gravity.CENTER
        pill.background = NovaUi.rounded(NovaTheme.surfaceElevated(), 32, this, NovaTheme.hairline())
        pill.clipToOutline = true
        pill.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 16), NovaUi.dp(this, 12), NovaUi.dp(this, 16))
        // HANG UP — ends the call (the session + the mic).
        val hang = LinearLayout(this)
        hang.orientation = LinearLayout.HORIZONTAL
        hang.gravity = Gravity.CENTER
        NovaUi.pressClean(hang)
        hang.contentDescription = "Hang up"
        NovaUi.lineIcon(this, "ic_line_phone", 28, NovaTheme.danger())?.let { iv ->
            iv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(this, 28), NovaUi.dp(this, 28))
            hang.addView(iv)
        }
        hang.setOnClickListener {
            NovaLiveService.stop(this)
            closeCallPill()
        }
        pill.addView(hang)
        pill.addView(NovaUi.spacer(this, 14))
        // MUTE — the owner's microphone, mute/unmute.
        val mute = LinearLayout(this)
        mute.orientation = LinearLayout.HORIZONTAL
        mute.gravity = Gravity.CENTER
        NovaUi.pressClean(mute)
        mute.contentDescription = "Mute"
        val mic = NovaUi.lineIcon(this, "ic_line_mic", 28, NovaTheme.text())
        if (mic != null) {
            mic.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(this, 28), NovaUi.dp(this, 28))
            mute.addView(mic)
            callPillMuteIcon = mic
        }
        mute.setOnClickListener {
            if (NovaLiveService.toggleMute()) refreshCallPillMute()
        }
        pill.addView(mute)
        return pill
    }

    /** The mute control's state, from the real session:
     *  muted wears the danger tint + "Unmute"; live wears
     *  the plain ink + "Mute". */
    private fun refreshCallPillMute() {
        val icon = callPillMuteIcon ?: return
        val muted = NovaLiveService.isMuted()
        try {
            icon.setColorFilter(if (muted) NovaTheme.danger() else NovaTheme.text())
        } catch (e: Exception) { }
        icon.contentDescription = if (muted) "Unmute" else "Mute"
    }

    /** BUILD 33 §GROUP-BUBBLE — the bubble's open: the
     *  scrim fades in (300 ms) while the panel rises from
     *  26dp / .94 / transparent to identity in 540 ms on
     *  an OvershootInterpolator, pivoting on its
     *  bottom-centre; its height at open is 66% of the
     *  display. A running motion is cancelled first.
     *  The watermark + unread clear on open. */
    private fun openGroupPanel() {
        if (screen != "chat") return
        groupPanelOpen = true
        groupUnread = 0
        groupSeenWatermark = System.currentTimeMillis()
        refreshGroupBtn()
        val panel = groupPanel ?: return
        val dispH = resources.displayMetrics.heightPixels
        val lp = panel.layoutParams as? FrameLayout.LayoutParams
        if (lp != null) {
            lp.height = (dispH * 0.66).toInt()
            panel.layoutParams = lp
        }
        cancelGroupPanelAnim()
        panel.visibility = View.VISIBLE
        val scrim = groupScrim
        scrim?.visibility = View.VISIBLE
        refreshGroupPanel(scrollToEnd = true)
        // BUILD 33 §MOTIONSITES (leg D): the room's interior
        // staggers on open — the tab row, the board cards,
        // the roster, the DM chips, the quiet switches, the
        // thread — from this open call site only, so a new
        // message landing (refreshGroupPanel on its own)
        // never re-staggers the floor. The bubble's own
        // open/close motion below (540 / 26dp / .94 / 300,
        // close 380 / 18dp / .97) is untouched.
        groupPanelBody?.let { NovaMotion.staggerChildren(it) }
        panel.pivotX = if (panel.width > 0) panel.width / 2f else resources.displayMetrics.widthPixels / 2f
        panel.pivotY = panel.height.toFloat()
        panel.translationY = NovaUi.dp(this, 26).toFloat()
        panel.scaleX = 0.94f
        panel.scaleY = 0.94f
        panel.alpha = 0f
        scrim?.alpha = 0f
        val set = AnimatorSet()
        val anims = ArrayList<Animator>()
        anims.add(ObjectAnimator.ofFloat(panel, "translationY", 0f).setDuration(540))
        anims.add(ObjectAnimator.ofFloat(panel, "scaleX", 1f).setDuration(540))
        anims.add(ObjectAnimator.ofFloat(panel, "scaleY", 1f).setDuration(540))
        anims.add(ObjectAnimator.ofFloat(panel, "alpha", 1f).setDuration(540))
        if (scrim != null) anims.add(ObjectAnimator.ofFloat(scrim, "alpha", 1f).setDuration(300))
        set.playTogether(anims)
        set.interpolator = OvershootInterpolator()
        groupPanelAnim = set
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                // A cancelled open is owned by whoever
                // cancelled it (its own start values stand);
                // a finished open lands exactly on identity.
                if (groupPanelAnim !== set) return
                groupPanelAnim = null
                resetGroupPanelTransforms(panel)
            }
        })
        set.start()
    }

    /** GROUP SHEET — hide: the tab's second tap, a swipe
     *  down on the sheet, a drag down on its header, a
     *  tap on its scrim, or leaving the chat screen.
     *  BUILD 33 §GROUP-BUBBLE: the hide is a motion now —
     *  380 ms down to 18dp / .97 / transparent, then
     *  GONE with the transforms reset — but a panel that
     *  is already hidden (or never built) hides at once,
     *  so every shipped close caller (the composer bar's
     *  tap included) keeps working exactly as before. */
    private fun closeGroupPanel() {
        groupPanelOpen = false
        // BUILD 31 §GROUP-DM: the sheet always reopens on
        // the room floor; a DM is entered by its member's
        // tap, per open.
        groupPanelDm = null
        cancelGroupPanelAnim()
        val panel = groupPanel
        val scrim = groupScrim
        if (panel == null || panel.visibility != View.VISIBLE) {
            panel?.visibility = View.GONE
            if (panel != null) resetGroupPanelTransforms(panel)
            scrim?.visibility = View.GONE
            return
        }
        panel.pivotX = if (panel.width > 0) panel.width / 2f else resources.displayMetrics.widthPixels / 2f
        panel.pivotY = panel.height.toFloat()
        val set = AnimatorSet()
        val anims = ArrayList<Animator>()
        anims.add(ObjectAnimator.ofFloat(panel, "translationY", NovaUi.dp(this, 18).toFloat()).setDuration(380))
        anims.add(ObjectAnimator.ofFloat(panel, "scaleX", 0.97f).setDuration(380))
        anims.add(ObjectAnimator.ofFloat(panel, "scaleY", 0.97f).setDuration(380))
        anims.add(ObjectAnimator.ofFloat(panel, "alpha", 0f).setDuration(380))
        if (scrim != null) anims.add(ObjectAnimator.ofFloat(scrim, "alpha", 0f).setDuration(380))
        set.playTogether(anims)
        var cancelled = false
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                // A cancelled close is owned by whoever
                // cancelled it (the open's start values
                // stand); a finished close hides the panel
                // and resets its transforms for the next open.
                if (cancelled) return
                if (groupPanelAnim !== set) return
                groupPanelAnim = null
                panel.visibility = View.GONE
                scrim?.visibility = View.GONE
                resetGroupPanelTransforms(panel)
                if (scrim != null) scrim.alpha = 1f
            }
        })
        groupPanelAnim = set
        set.start()
    }

    /** BUILD 33 §GROUP-BUBBLE: cancel the bubble's
     *  running motion, if any. The field is cleared
     *  BEFORE the cancel lands, so a listener firing
     *  synchronously inside cancel() sees a stale set
     *  and stands down — the canceller owns the end. */
    private fun cancelGroupPanelAnim() {
        val anim = groupPanelAnim
        groupPanelAnim = null
        try {
            anim?.cancel()
        } catch (e: Exception) {
        }
    }

    /** BUILD 33 §GROUP-BUBBLE: the panel's resting
     *  transforms — identity, so the next open starts
     *  from its own start values and no close ever
     *  leaves a shrunk or faded panel behind. */
    private fun resetGroupPanelTransforms(panel: LinearLayout) {
        panel.translationY = 0f
        panel.scaleX = 1f
        panel.scaleY = 1f
        panel.alpha = 1f
    }

    /** BUILD 33 §GROUP-ICON: the top-bar Group button's
     *  one refresh — chat-only (the same stand-down
     *  openBtn gets in show()), and the badge, a 16dp
     *  primary circle count at the glyph's top-right,
     *  GONE at zero. Called from show(), from open, and
     *  from the pop watch. */
    private fun refreshGroupBtn() {
        val btn = groupBtn ?: return
        val badge = groupBtnBadge ?: return
        btn.visibility = if (screen == "chat") View.VISIBLE else View.GONE
        badge.visibility = if (groupUnread > 0) View.VISIBLE else View.GONE
        if (groupUnread > 0) badge.text = if (groupUnread > 99) "99+" else groupUnread.toString()
        val working = if (groupChatModeOn) NovaRoomJobs.liveJobs(System.currentTimeMillis()).count {
            it.chatId == NovaChat.activeChat().optString("id")
        } else 0
        groupBtnLabel?.text = when {
            working > 0 -> "Group · $working working"
            groupChatModeOn -> "Group ON"
            else -> "Group"
        }
        btn.contentDescription = if (groupChatModeOn) "Group chat mode on; address participants with at-mentions" else "Turn on group chat mode"
    }

    /** BUILD 33 §GROUP-BUBBLE — the pop watch's read:
     *  the newest arrival across the room floor, the
     *  OpenCode direct thread, and every DM thread (the
     *  DM-able roster's threads), via
     *  NovaGroupChat.newestArrival. Null when no thread
     *  holds a line. */
    private fun newestGroupArrival(): NovaGroupChat.Arrival? {
        val dir = NovaStore.storeFile(applicationContext).parentFile
            ?: java.io.File(filesDir, NovaStore.STORE_DIR)
        val room = try {
            NovaChat.groupRows(dir)
        } catch (e: Exception) {
            emptyList()
        }
        val oc = try {
            NovaOpenCodeDirect.thread(dir)
        } catch (e: Exception) {
            emptyList()
        }
        val shapes = try {
            NovaSubAgents.listShapes(NovaSubAgents.shapesStoreRoot())
        } catch (e: Exception) {
            emptyList()
        }
        val botNames = NovaChat.groupBotNames()
        val members = NovaGroupChat.dmMembers(
            shapes, NovaOpenCodeLink.isPaired(NovaOpenCodeLink.ocRoot()), botNames
        )
        val dmByMember = HashMap<String, List<NovaGroupChat.Msg>>()
        for (p in members) {
            if (p.id == NovaGroupChat.SPEAKER_OPENCODE) continue
            dmByMember[p.id] = try {
                NovaGroupDm.thread(dir, p.id)
            } catch (e: Exception) {
                emptyList()
            }
        }
        return NovaGroupChat.newestArrival(room, oc, dmByMember)
    }

    /** BUILD 33 §GROUP-BUBBLE: the pop watch's priming
     *  read — the newest arrival's stamp, or now when no
     *  thread holds a line (history never pops). */
    private fun newestGroupArrivalTs(): Long =
        try {
            newestGroupArrival()?.ts ?: System.currentTimeMillis()
        } catch (e: Exception) {
            System.currentTimeMillis()
        }

    /** BUILD 33 §GROUP-BUBBLE — the bubble's tab row:
     *  "Group" (the room floor, selected when no DM
     *  stands) + one tab per DM-able member, in the
     *  roster's order. A tap opens the member's DM view,
     *  or walks back to the floor. The row stands at the
     *  head of the panel body in BOTH the floor and the
     *  DM views; the §GROUP-DM machinery underneath is
     *  unchanged. */
    private fun buildGroupTabRow(): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, 0, 0, NovaUi.dp(this, 6))
        val shapes = try {
            NovaSubAgents.listShapes(NovaSubAgents.shapesStoreRoot())
        } catch (e: Exception) {
            emptyList()
        }
        val botNames = NovaChat.groupBotNames()
        val members = NovaGroupChat.dmMembers(
            shapes, NovaOpenCodeLink.isPaired(NovaOpenCodeLink.ocRoot()), botNames
        )
        val tabs = ArrayList<Pair<String?, String>>()
        tabs.add(null to "Group")
        for (p in members) tabs.add(p.id to p.name)
        for ((memberId, label) in tabs) {
            val selected = if (memberId == null) groupPanelDm == null else groupPanelDm == memberId
            val tab = NovaUi.text(this, label, 13f, if (selected) theme.accent else theme.muted, bold = selected)
            tab.setPadding(NovaUi.dp(this, 4), NovaUi.dp(this, 4), NovaUi.dp(this, 16), NovaUi.dp(this, 6))
            NovaUi.pressClean(tab)
            tab.setOnClickListener {
                if (memberId == null) {
                    groupPanelDm = null
                    refreshGroupPanel(scrollToEnd = true)
                } else {
                    openDmView(memberId)
                }
            }
            row.addView(tab)
        }
        return row
    }

    /** Rebuild the group sheet: the participant line
     *  (every seat named, the PC seat's state stated
     *  plainly), then the thread — EVERY line labelled
     *  with its speaker's coloured initial avatar + name
     *  in the speaker's fixed colour, Nova included (this
     *  surface's form by his direct word; the main chat
     *  keep their standing forms). */
    private fun refreshGroupPanel(scrollToEnd: Boolean) {
        val body = groupPanelBody ?: return
        val scroll = groupPanelScroll ?: return
        val dir = NovaStore.storeFile(applicationContext).parentFile
            ?: java.io.File(filesDir, NovaStore.STORE_DIR)
        // BUILD 31 §GROUP-DM: while a member's DM thread
        // stands, this sheet renders it instead of the
        // room floor.
        if (groupPanelDm != null) {
            refreshDmPanel(body, scroll, dir)
            return
        }
        groupInput?.hint = "Mention @Nova, @Powers or an assistant…"
        groupSendBtn?.text = "Send"
        val shapes = try { NovaSubAgents.listShapes(NovaSubAgents.shapesStoreRoot()) } catch (e: Exception) { emptyList() }
        val botNames = NovaChat.groupBotNames()
        val participants = NovaGroupChat.participants(shapes, NovaOpenCodeLink.seatLive(), botNames)
        val renderingVersion = NovaGroupChat.threadVersion
        groupShownChat = NovaChat.activeChat().optString("id")
        val msgs = NovaChat.groupRows(dir)
        body.removeAllViews()
        // BUILD 33 §GROUP-BUBBLE: the tab row stands at
        // the head of the panel body.
        body.addView(buildGroupTabRow())
        // vc220 (build 29): while the OpenCode seat stands
        // live, opening or refreshing the room kicks the
        // seat's follow — the designated session's event
        // stream, whose events trigger re-reads that land
        // the session's work here (the follow guards itself
        // to one stream per session; when no stream holds,
        // the kick's re-read is the bounded watch).
        if (NovaOpenCodeLink.seatLive()) {
            NovaOpenCodeSeat.followAsync(this)
        }
        // BUILD 31 §ROOM-JOBBOARD: the board pins at the
        // TOP of the room — one card per live job, naming
        // the member and the job, standing until the job
        // settles (its outcome then stands in the thread
        // below). Simultaneous jobs stand side by side.
        val boardJobs = NovaRoomJobs.liveJobs(System.currentTimeMillis()).filter {
            it.chatId.isEmpty() || it.chatId == groupShownChat
        }
        boardShownVersion = NovaRoomJobs.version
        if (boardJobs.isNotEmpty()) {
            val boardHead = NovaUi.text(this, "On the board", 12f, theme.muted, bold = true)
            boardHead.setPadding(0, 0, 0, NovaUi.dp(this, 2))
            body.addView(boardHead)
            for (job in boardJobs) {
                val jColor = NovaTheme.fromRgb24(NovaGroupChat.colorFor(job.member))
                val card = NovaUi.text(
                    this,
                    NovaGroupChat.nameFor(job.member, shapes, botNames) + " — " + job.title + " · working",
                    13f, jColor, bold = true
                )
                card.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 4), 0, NovaUi.dp(this, 4))
                body.addView(card)
            }
        }
        val rosterLine = participants.joinToString(" · ") { it.name } +
            "\n" + NovaGroupChat.pcStateLine(NovaStore.settings()) +
            "\n" + NovaGroupChat.opencodeStateLine(NovaStore.settings())
        val roster = NovaUi.text(this, rosterLine, 12f, theme.muted)
        roster.setPadding(0, 0, 0, NovaUi.dp(this, 8))
        body.addView(roster)
        // BUILD 31 §GROUP-DM: the DM roster — the members
        // he can open a direct thread with, each a tappable
        // name in the member's own colour: Nova, her
        // agents, enabled read-only bots, and OpenCode while a pairing stands (its
        // DM is pairing-gated — the seat switch does not
        // govern the DM road; the DM view's state line
        // names the link's standing from the probe). "You"
        // takes no DM, and the PC stands in the room but
        // takes none here — its lines arrive over the bus
        // and no DM road is authored for it. A tap opens
        // the member's DM thread inside this sheet; the
        // thread belongs to this room and lives nowhere
        // else (no menu door, no separate list).
        val dmRoster = NovaGroupChat.dmMembers(
            shapes, NovaOpenCodeLink.isPaired(NovaOpenCodeLink.ocRoot()), botNames
        )
        val dmRow = LinearLayout(this)
        dmRow.orientation = LinearLayout.HORIZONTAL
        for (p in dmRoster) {
            val pColor = NovaTheme.fromRgb24(p.color)
            val chip = NovaUi.text(this, p.name + " ›", 13f, pColor, bold = true)
            chip.setPadding(0, NovaUi.dp(this, 2), NovaUi.dp(this, 18), NovaUi.dp(this, 10))
            NovaUi.pressClean(chip)
            val memberId = p.id
            chip.setOnClickListener { openDmView(memberId) }
            dmRow.addView(chip)
        }
        if (dmRow.childCount > 0) body.addView(dmRow)
        // BUILD 31 §ROOM-MUTE: the quiet switches — one per
        // member (the room's full roster, the PC included;
        // "You" takes none). A muted member's lines stop
        // landing on this floor; its work continues and
        // its DM thread still lands. The record is the
        // room's own (settings "groupRoom.v1"), persistent
        // across chats; one tap restores.
        val mutedNow = NovaGroupChat.mutedSpeakers(NovaStore.settings())
        val muteRow = LinearLayout(this)
        muteRow.orientation = LinearLayout.HORIZONTAL
        for (p in participants) {
            if (p.id == NovaGroupChat.SPEAKER_YOU) continue
            val isMuted = p.id in mutedNow
            val toggle = NovaUi.text(
                this,
                p.name + if (isMuted) " · quiet: ON" else " · quiet: off",
                12f, if (isMuted) theme.accent else theme.muted, bold = isMuted
            )
            toggle.setPadding(0, 0, NovaUi.dp(this, 16), NovaUi.dp(this, 10))
            NovaUi.pressClean(toggle)
            val memberId = p.id
            toggle.setOnClickListener {
                try {
                    NovaStore.mutate {
                        val settings = NovaStore.settings()
                        val roomRoot = settings.optJSONObject("groupRoom.v1")
                            ?: JSONObject().also { settings.put("groupRoom.v1", it) }
                        val current = NovaGroupChat.mutedSpeakers(settings).toMutableSet()
                        if (memberId in current) current.remove(memberId) else current.add(memberId)
                        val arr = org.json.JSONArray()
                        for (m in current) arr.put(m)
                        roomRoot.put("muted", arr)
                    }
                    NovaStore.saveSoon()
                } catch (e: Exception) {
                }
                refreshGroupPanel(scrollToEnd = false)
            }
            muteRow.addView(toggle)
        }
        if (muteRow.childCount > 0) body.addView(muteRow)
        // BUILD 31 §ROOM-APPROVALS: standing asks from a
        // member land IN THE ROOM, answered in place —
        // OpenCode's permission and question asks above
        // all, read from the same standing record the
        // Settings › Connection › OpenCode door reads
        // (one ask, two doors: an answer at either settles
        // it everywhere, because both doors answer the
        // same server-side ask and the record clears).
        renderRoomAsks(body, shapes)
        if (msgs.isEmpty()) {
            body.addView(NovaUi.text(this, "Mention @Nova, @Powers, @OpenCode, @Codex, @Hermes or @Antigravity to start.", 13f, theme.muted))
        }
        for (m in msgs) {
            val name = NovaGroupChat.nameFor(m.speaker, shapes, botNames)
            val color = NovaTheme.fromRgb24(NovaGroupChat.colorFor(m.speaker))
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, NovaUi.dp(this, 5), 0, NovaUi.dp(this, 5))
            val avatar = NovaUi.text(this, name.take(1).uppercase(), 12f, NovaTheme.iconOnAccent(), bold = true)
            avatar.gravity = Gravity.CENTER
            avatar.background = NovaUi.flatCircle(this, color)
            row.addView(avatar, LinearLayout.LayoutParams(NovaUi.dp(this, 26), NovaUi.dp(this, 26)))
            val texts = LinearLayout(this)
            texts.orientation = LinearLayout.VERTICAL
            texts.addView(NovaUi.text(this, name, 12f, color, bold = true))
            texts.addView(NovaUi.text(this, m.text, 14f, theme.text))
            val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            tlp.leftMargin = NovaUi.dp(this, 10)
            row.addView(texts, tlp)
            body.addView(row)
        }
        groupShownVersion = renderingVersion
        if (scrollToEnd) {
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    /** BUILD 31 §ROOM-APPROVALS: the standing asks'
     *  signature — the tick compares it to rebuild an
     *  open room when an ask lands or settles (at either
     *  door). Pure over the link's root record. */
    private fun roomAsksSignature(): String {
        val root = NovaOpenCodeLink.ocRoot()
        val sb = StringBuilder()
        for (a in NovaOpenCodeLink.permsOf(root)) sb.append("p:").append(a.id).append(";")
        for (a in NovaOpenCodeLink.questionsOf(root)) sb.append("q:").append(a.id).append(";")
        return sb.toString()
    }

    /** BUILD 31 §ROOM-APPROVALS: render the standing
     *  OpenCode asks as cards in the room — the ask in the
     *  server's own fields, answered IN PLACE: a
     *  permission ask takes the standing surface's three
     *  answers (Allow once / Always allow / Reject); a
     *  single-question ask with options takes a tap on an
     *  option (the answer core accepts the option label he
     *  picked, exactly as the standing surface's typed
     *  form); a multi-question ask names the second door
     *  (its typed answers stand there). Every answer
     *  crosses through NovaOpenCodeSeat's shells — the
     *  same cores the Settings door calls — so an answer
     *  here settles the ask everywhere, and an ask already
     *  settled at the other door simply fails its tap
     *  named in the core's own words and the card leaves
     *  on the re-read. Nothing is answered by anyone but
     *  him: there is no auto-answer path. */
    private fun renderRoomAsks(body: LinearLayout, shapes: List<NovaSubAgents.Shape>) {
        val root = NovaOpenCodeLink.ocRoot()
        roomAsksSig = roomAsksSignature()
        if (!NovaOpenCodeLink.isPaired(root)) return
        val perms = NovaOpenCodeLink.permsOf(root)
        val questions = NovaOpenCodeLink.questionsOf(root)
        if (perms.isEmpty() && questions.isEmpty()) return
        val head = NovaUi.text(this, "OpenCode is asking — your call", 12f, theme.muted, bold = true)
        head.setPadding(0, NovaUi.dp(this, 4), 0, NovaUi.dp(this, 2))
        body.addView(head)
        for (a in perms) {
            val what = if (a.patterns.isEmpty()) a.permission
            else "${a.permission} — ${a.patterns.joinToString(", ")}"
            val line = NovaUi.text(this, "May it $what?", 14f, theme.text)
            line.setPadding(0, NovaUi.dp(this, 2), 0, NovaUi.dp(this, 2))
            body.addView(line)
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for ((label, reply) in listOf("Allow once" to "once", "Always allow" to "always", "Reject" to "reject")) {
                val btn = NovaUi.text(this, label, 13f, theme.accent, bold = true)
                btn.setPadding(0, NovaUi.dp(this, 4), NovaUi.dp(this, 18), NovaUi.dp(this, 8))
                NovaUi.pressClean(btn)
                val askId = a.id
                btn.setOnClickListener {
                    Thread {
                        try {
                            NovaOpenCodeSeat.answerPermission(this, askId, reply)
                        } catch (e: Exception) {
                        }
                        runOnUiThread {
                            if (groupPanelOpen && groupPanelDm == null) refreshGroupPanel(scrollToEnd = false)
                        }
                    }.start()
                }
                row.addView(btn)
            }
            body.addView(row)
        }
        for (a in questions) {
            for (q in a.questions) {
                val qHead = if (q.header.isNotEmpty()) "${q.header}: " else ""
                val line = NovaUi.text(this, qHead + q.question, 14f, theme.text)
                line.setPadding(0, NovaUi.dp(this, 2), 0, NovaUi.dp(this, 2))
                body.addView(line)
            }
            val single = a.questions.singleOrNull()
            if (single != null && single.options.isNotEmpty()) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                for (opt in single.options) {
                    val chip = NovaUi.text(this, opt, 13f, theme.accent, bold = true)
                    chip.setPadding(0, NovaUi.dp(this, 4), NovaUi.dp(this, 18), NovaUi.dp(this, 8))
                    NovaUi.pressClean(chip)
                    val askId = a.id
                    chip.setOnClickListener {
                        Thread {
                            try {
                                NovaOpenCodeSeat.answerQuestion(this, askId, listOf(opt))
                            } catch (e: Exception) {
                            }
                            runOnUiThread {
                                if (groupPanelOpen && groupPanelDm == null) refreshGroupPanel(scrollToEnd = false)
                            }
                        }.start()
                    }
                    row.addView(chip)
                }
                body.addView(row)
            } else {
                val door = NovaUi.text(this, "Answer at Settings › Connection › OpenCode ›", 13f, theme.accent, bold = true)
                door.setPadding(0, NovaUi.dp(this, 2), 0, NovaUi.dp(this, 8))
                NovaUi.pressClean(door)
                door.setOnClickListener {
                    try {
                        show("setpage", "link")
                    } catch (e: Exception) {
                    }
                }
                body.addView(door)
            }
        }
    }

    /** BUILD 31 §GROUP-DM: enter a member's DM thread —
     *  the roster chip's tap. The view stands in this
     *  sheet, over the room floor; for the OpenCode member
     *  the entry kicks its liveness probe (the provider
     *  leg's one presence rule), whose answer the view's
     *  state line names. */
    private fun openDmView(member: String) {
        groupPanelDm = member
        dmLive = null
        if (member == NovaGroupChat.SPEAKER_OPENCODE) {
            NovaOpenCodeProvider.probeLiveAsync { live ->
                runOnUiThread {
                    dmLive = live
                    if (groupPanelOpen && groupPanelDm == member) refreshGroupPanel(scrollToEnd = false)
                }
            }
        }
        refreshGroupPanel(scrollToEnd = true)
    }

    /** BUILD 31 §GROUP-DM: the DM view of the group sheet
     *  — one member's direct thread, rendered in the
     *  room's own labelled-row form narrowed to its two
     *  speakers, with a back row to the room floor. The
     *  OpenCode member's thread is NovaOpenCodeDirect's
     *  (its session machinery; its state line names the
     *  link from the probe — dead named, never dressed);
     *  Nova's, agents', and enabled bots' threads are
     *  NovaGroupDm's, their lines landed from their own
     *  bounded read-only runs. The
     *  composer below routes to the open member's direct
     *  line while this view stands, and reads Stop while
     *  the OpenCode member's turn runs. */
    private fun refreshDmPanel(body: LinearLayout, scroll: android.widget.ScrollView, dir: java.io.File) {
        val member = groupPanelDm ?: return
        val shapes = try { NovaSubAgents.listShapes(NovaSubAgents.shapesStoreRoot()) } catch (e: Exception) { emptyList() }
        val botNames = NovaChat.groupBotNames()
        val memberName = NovaGroupChat.nameFor(member, shapes, botNames)
        body.removeAllViews()
        // BUILD 33 §GROUP-BUBBLE: the tab row stands at
        // the head of the panel body in the DM view too.
        body.addView(buildGroupTabRow())
        val back = NovaUi.text(this, "‹ Group room", 13f, theme.accent, bold = true)
        back.setPadding(0, 0, 0, NovaUi.dp(this, 6))
        NovaUi.pressClean(back)
        back.setOnClickListener {
            groupPanelDm = null
            refreshGroupPanel(scrollToEnd = true)
        }
        body.addView(back)
        val isOpenCode = member == NovaGroupChat.SPEAKER_OPENCODE
        val msgs = try {
            if (isOpenCode) NovaOpenCodeDirect.thread(dir) else NovaGroupDm.thread(dir, member)
        } catch (e: Exception) {
            emptyList()
        }
        val stateText = if (isOpenCode) {
            NovaOpenCodeDirect.stateLine(NovaOpenCodeLink.ocRoot(), dmLive)
        } else {
            "$memberName — direct thread inside the room. Its lines land from its own runs; yours land as you send them."
        }
        val state = NovaUi.text(this, stateText, 12f, theme.muted)
        state.setPadding(0, 0, 0, NovaUi.dp(this, 8))
        body.addView(state)
        if (msgs.isEmpty()) {
            body.addView(NovaUi.text(this, "No direct conversation yet — your lines go to $memberName alone here, and its answers land under its own name.", 13f, theme.muted))
        }
        for (m in msgs) {
            val name = NovaGroupChat.nameFor(m.speaker, shapes, botNames)
            val color = NovaTheme.fromRgb24(NovaGroupChat.colorFor(m.speaker))
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, NovaUi.dp(this, 5), 0, NovaUi.dp(this, 5))
            val avatar = NovaUi.text(this, name.take(1).uppercase(), 12f, NovaTheme.iconOnAccent(), bold = true)
            avatar.gravity = Gravity.CENTER
            avatar.background = NovaUi.flatCircle(this, color)
            row.addView(avatar, LinearLayout.LayoutParams(NovaUi.dp(this, 26), NovaUi.dp(this, 26)))
            val texts = LinearLayout(this)
            texts.orientation = LinearLayout.VERTICAL
            texts.addView(NovaUi.text(this, name, 12f, color, bold = true))
            texts.addView(NovaUi.text(this, m.text, 14f, theme.text))
            val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            tlp.leftMargin = NovaUi.dp(this, 10)
            row.addView(texts, tlp)
            body.addView(row)
        }
        groupInput?.hint = "Message $memberName directly…"
        groupSendBtn?.text = if (isOpenCode && NovaOpenCodeDirect.running) "Stop" else "Send"
        dmShownVersion = if (isOpenCode) NovaOpenCodeDirect.threadVersion else NovaGroupDm.threadVersion
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private lateinit var filesPillBar: LinearLayout
    private lateinit var filesPillText: TextView
    private lateinit var filesPillAdds: TextView
    private lateinit var filesPillDels: TextView
    private lateinit var composerInput: EditText
    /** SLASH-COMMANDS (prep lane): the composer picker card —
     *  the command list that shows above the chat bar while a
     *  "/" command is being typed (NovaSlashTrigger.pickerFragment
     *  is the grammar; NovaSlashRegistry.filter the list). Built
     *  in buildFace directly above the model bar; GONE whenever
     *  the composer text is not a command fragment. */
    private var slashPickerCard: LinearLayout? = null
    private lateinit var attachChip: TextView
    /** Attach-fix lane (2026-11-26): the staging row the chip
     *  stands in — [attachThumb] shows the staged upload itself
     *  when it is a picture, [attachRemove] is the un-attach
     *  door (the owner's word: "I cant delete the attachment
     *  out the chat bar"). The row's visibility is the chip's
     *  old visibility, whole. */
    private lateinit var attachRow: LinearLayout
    private lateinit var attachThumb: android.widget.ImageView
    private lateinit var attachRemove: TextView
    /** UI K-1: the top bar's centre container (a weight-1
     *  frame holding the bar title and, on chat, the 68dp
     *  logo) — the logo's home IN the header flow since the
     *  UI build; before it, the logo was a root-level overlay
     *  added after the column and drew over the thread. */
    private var headerCentre: FrameLayout? = null

    // vc90 Change 3a (owner order 2026-11-18 20:45 EST): the
    // in-chat voice call is REMOVED entire — the call field,
    // startCall() and NovaCall itself are deleted. The root
    // accessor below survives under a neutral name: the
    // chat-export Open menu (NovaChatExport) hosts its
    // full-screen scrim in this same root frame, and that
    // door is not the call.
    /** This face's root frame — the host for full-screen
     *  overlays the face itself owns (the Open menu's scrim).
     *  Hosting adds/removes the overlay only. */
    fun faceRoot(): FrameLayout = root

    private lateinit var sendBtn: Button
    private lateinit var modelBtn: TextView
    /** vc59 F10: the model picker's own slim bar, sitting
     *  immediately above the composer bar (owner order
     *  2026-11-16 10:17 EST) — modelBtn's row lives here now,
     *  no longer inside the composer. */
    private lateinit var modelBar: LinearLayout
    private lateinit var voiceNoteBtn: TextView
    private var voiceWave: LinearLayout? = null
    private val voiceWaveBars = mutableListOf<View>()
    /** The ONE composer mic (vc58, D2): container + its line
     *  icon; voiceNoteBtn above is its state label. */
    private lateinit var micControl: LinearLayout
    // Slide-up Powers terminal (owner 2026-12-12): the small >_ icon in
    // modelBar (on top of the chat bar) toggles this panel in place — it
    // slides up from above the chat bar instead of opening the full-page
    // Powers pane activity. Same bundled face + bridge as the pane.
    private var pcTermPanel: LinearLayout? = null
    private var pcTermOut: android.widget.TextView? = null
    private var pcTermScroll: android.widget.ScrollView? = null
    private var pcTermInputField: android.widget.EditText? = null
    private var pcTermPill: android.widget.TextView? = null
    private var pcTermStepBubble: android.widget.TextView? = null
    private var pcTermBubbleState = NovaTerminalBubble.State()
    private val pcTermBubbleSwap = Runnable { updatePcTermStepBubble() }
    // Terminal thoughts cap (owner 2026-12-15): inside the phone
    // terminal, the view holds only the LATEST 2 thought lines
    // total (kind-4 entries below); messages and tool/navigation
    // groups are exempt and unlimited by this cap.
    private var pcTermTabsRow: LinearLayout? = null
    private var pcTermConfirmBar: LinearLayout? = null
    private var pcTermConfirmText: android.widget.TextView? = null
    private var pcTermPendingDelete: String? = null
    private var pcTermSessionId = "powers"
    @Volatile private var pcTermGen = 0
    private var leftPanelIcon: android.widget.TextView? = null
    private var pcTermOpen = false
    @Volatile private var pcTermPolling = false
    @Volatile private var pcTermSince = 0
    // Terminal message model (owner 2026-12-14): her lines render
    // plain; tool/command lines stand flat (owner 2026-12-15: no tap-to-show).
    private class PcTermGroup(val id: Int) {
        val lines = mutableListOf<String>()
        var open = false
    }
    private val pcTermModel = mutableListOf<Any>()
    // Structured step details are expanded on demand. The pill remains a
    // one-line headline; the inspector lives in the terminal stream.
    private val pcTermExpandedSteps = mutableSetOf<String>()
    // Only public action summaries and conversation messages appear in Powers.
    private val pcTermProgressIds = mutableMapOf<String, MutableSet<String>>()
    // Collective/chat frame dedupe across restarts: terminal poll cursor is
    // in-memory and resets to 0 on fresh launch (last-80 replay), so frame
    // ids are persisted (bounded, filesDir) and checked before a
    // [chat:message] row is appended again. Returns true when already seen.
    private var pcTermSeenChatIds = mutableSetOf<String>()
    private var pcTermSeenChatIdsLoaded = false
    private fun pcTermChatIdSeen(id: String): Boolean {
        if (id.isEmpty()) return false
        try {
            if (!pcTermSeenChatIdsLoaded) {
                pcTermSeenChatIdsLoaded = true
                val f = java.io.File(filesDir, "pc-term-seen-chat-ids.txt")
                if (f.exists()) pcTermSeenChatIds = f.readLines().filter { it.isNotBlank() }.toMutableSet()
            }
            if (!pcTermSeenChatIds.add(id)) return true
            while (pcTermSeenChatIds.size > 500) pcTermSeenChatIds.remove(pcTermSeenChatIds.first())
            try {
                java.io.File(filesDir, "pc-term-seen-chat-ids.txt")
                    .writeText(pcTermSeenChatIds.joinToString("\n"))
            } catch (_: Exception) {}
        } catch (_: Exception) {}
        return false
    }
    private val pcTermLastFrame = mutableMapOf<String, String>()
    private val pcTermAssistantEchoes = NovaTerminalAssistantEchoSuppressor()
    // A phone-sent message is painted locally before the Mac mirror echoes it.
    // Keep a short, bounded per-session fingerprint window so duplicate mirror
    // lines stay hidden even when the server replays the same echo more than once.
    private val pcTermLocalEchoes = NovaTerminalEchoSuppressor()
    private fun clearPcTermEchoState(session: String) {
        pcTermLastFrame.remove(session)
        pcTermLocalEchoes.clear(session)
        pcTermAssistantEchoes.clear(session)
    }

    private fun pcTermIsConversation() = pcTermSessionId == "powers" || pcTermSessionId.startsWith("ps-")


    private var pcTermGroupSeq = 0
    private var pcTermStatusShown = false

    // Per-tab terminal state (owner 2026-12-15, wipe fix): each
    // tab's model + poll cursor are stashed when the tab is left
    // (tab switch or panel close) and restored when it is shown
    // again — switching away and back no longer wipes the tab.
    // Stashed models are deep copies (groups copied), so the
    // inactive tab is never mutated by the active one.
    private val pcTermStash = mutableMapOf<String, Pair<Int, List<Any>>>()

    private fun pcTermSnapshot(): List<Any> =
        pcTermModel.map { item ->
            if (item is PcTermGroup) {
                val g = PcTermGroup(item.id)
                g.lines.addAll(item.lines)
                g.open = item.open
                g
            } else item
        }

    private fun pcTermStashCurrent() {
        val cur = pcTermSessionId
        pcTermStash[cur] = Pair(pcTermSince, pcTermSnapshot())
    }

    private fun pcTermRestore(id: String) {
        val saved = pcTermStash[id]
        pcTermSince = saved?.first ?: 0
        pcTermModel.clear()
        if (saved != null) {
            for (item in saved.second) {
                if (item is PcTermGroup) {
                    val g = PcTermGroup(item.id)
                    g.lines.addAll(item.lines)
                    g.open = item.open
                    pcTermModel.add(g)
                } else {
                    pcTermModel.add(item)
                }
            }
            val maxId = saved.second.filterIsInstance<PcTermGroup>().maxOfOrNull { it.id } ?: 0
            if (maxId > pcTermGroupSeq) pcTermGroupSeq = maxId
        }
        renderPcTerm()
    }
    private var micIcon: android.widget.ImageView? = null

    /** Build the slide-up Powers terminal panel (created once, lazily):
     *  header row + a NEW native terminal view (owner order
     *  2026-12-13: created for the app, not taken from any repo
     *  face): scrolling output over an input row, polled from
     *  the Mac term-sync session (:17656) via NovaPcTerminal. */
    private fun buildPcTermPanel(): LinearLayout {
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(NovaTheme.chatStripGround())
        panel.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 6), NovaUi.dp(this, 8), NovaUi.dp(this, 6))
        // Premium from-scratch header (owner order 2026-12-13):
        // gradient orb + stacked title/sub, live pill, × close.
        fun orbBg(): android.graphics.drawable.GradientDrawable {
            val d = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(android.graphics.Color.rgb(0, 190, 240), android.graphics.Color.rgb(25, 80, 220)))
            d.shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            d.cornerRadius = NovaUi.dp(this, 15).toFloat()
            return d
        }
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(NovaUi.dp(this, 6), NovaUi.dp(this, 8), NovaUi.dp(this, 6), NovaUi.dp(this, 4))
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        val titleLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        titleLp.leftMargin = NovaUi.dp(this, 10)
        val title = NovaUi.text(this, "POWERS TERMINAL", 13f, android.graphics.Color.WHITE, bold = true)
        title.letterSpacing = 0.14f
        titles.addView(title)
        head.addView(titles, titleLp)
        val pill = NovaUi.text(this, "○ NOT CONNECTED", 10.5f, android.graphics.Color.rgb(148, 163, 184), bold = true)
        pill.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 4), NovaUi.dp(this, 8), NovaUi.dp(this, 4))
        head.addView(pill)
        pcTermPill = pill
        val clearBtn = NovaUi.text(this, "Clear", 12f, android.graphics.Color.rgb(148, 163, 184), bold = true)
        clearBtn.contentDescription = "Clear terminal messages"
        clearBtn.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 4), NovaUi.dp(this, 6), NovaUi.dp(this, 4))
        NovaUi.pressClean(clearBtn)
        clearBtn.setOnClickListener {
            pcTermModel.clear()
            pcTermProgressIds.remove(pcTermSessionId)
            clearPcTermEchoState(pcTermSessionId)
            pcTermOut?.text = ""
            pcTermBubbleState = NovaTerminalBubble.finish()
            updatePcTermStepBubble()
            Thread {
                NovaPcTerminal.termClear(this, pcTermSessionId)
            }.apply { isDaemon = true }.start()
        }
        head.addView(clearBtn)
        val cmdsBtn = NovaUi.text(this, "/ commands", 12f, android.graphics.Color.rgb(148, 163, 184), bold = true)
        cmdsBtn.contentDescription = "All slash commands"
        cmdsBtn.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 4), NovaUi.dp(this, 6), NovaUi.dp(this, 4))
        NovaUi.pressClean(cmdsBtn)
        cmdsBtn.setOnClickListener { showPcTermCommands() }
        head.addView(cmdsBtn)
        val modelBtn = NovaUi.text(this, "Model ▾", 12f, android.graphics.Color.rgb(148, 163, 184), bold = true)
        modelBtn.contentDescription = "Change model"
        modelBtn.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 4), NovaUi.dp(this, 6), NovaUi.dp(this, 4))
        NovaUi.pressClean(modelBtn)
        modelBtn.setOnClickListener { showPcTermModels() }
        head.addView(modelBtn)
        val closeBtn = NovaUi.text(this, "×", 20f, android.graphics.Color.rgb(148, 163, 184))
        closeBtn.contentDescription = "Close terminal"
        closeBtn.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 2), NovaUi.dp(this, 6), NovaUi.dp(this, 2))
        NovaUi.pressClean(closeBtn)
        closeBtn.setOnClickListener { togglePcTermPanel() }
        head.addView(closeBtn)
        panel.addView(head)
        // Owner banner inside the terminal (2026-12-13): their
        // picture (Pictures/Nova banner, compressed to
        // assets/nova-banner.jpg) — static while messages scroll
        // and fade beneath it.
        val termBanner = LinearLayout(this)
        termBanner.orientation = LinearLayout.VERTICAL
        termBanner.gravity = Gravity.CENTER_HORIZONTAL
        termBanner.setPadding(0, NovaUi.dp(this, 14), 0, NovaUi.dp(this, 6))
        val bannerImg = android.widget.ImageView(this)
        bannerImg.scaleType = android.widget.ImageView.ScaleType.FIT_XY
        var bannerBmp: android.graphics.Bitmap? = null
        try { assets.open("nova-banner.jpg").use { bannerBmp = android.graphics.BitmapFactory.decodeStream(it) } } catch (e: Exception) { }
        if (bannerBmp != null) bannerImg.setImageBitmap(bannerBmp)
        bannerImg.contentDescription = "Nova banner"
        // Owner order 2026-12-13: banner fills the whole top
        // width, aspect-exact height (no stretch, no crop).
        val bannerH = bannerBmp?.let { bmp ->
            (resources.displayMetrics.widthPixels.toFloat() * bmp.height.toFloat() / bmp.width.toFloat()).toInt().coerceAtLeast(1)
        } ?: NovaUi.dp(this, 72)
        termBanner.addView(bannerImg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bannerH))
        val bannerTitle = NovaUi.text(this, "NOVA POWERS", 15f, android.graphics.Color.WHITE, bold = true)
        bannerTitle.letterSpacing = 0.18f
        bannerTitle.gravity = Gravity.CENTER
        termBanner.addView(bannerTitle)
        val bannerSub = NovaUi.text(this, "Sister · Mac terminal", 11.5f, android.graphics.Color.rgb(139, 147, 158))
        bannerSub.gravity = Gravity.CENTER
        termBanner.addView(bannerSub)
        // Steps bubble (owner 2026-12-15): the banner above stands
        // UNTOUCHED — image, NOVA POWERS and Sister · Mac terminal
        // exactly as shipped. The bubble sits right underneath the
        // Sister · Mac terminal words, words alone in the pill
        // (NovaUnderLogo dress: surfaceAlt, radius, pads, silver
        // ink, single line). It carries the Mac terminal's live
        // step line while she works; tap expands the latest tools
        // group below. Built GONE; updatePcTermStepBubble drives it.
        val stepBubble = NovaUi.text(this, "", 13f, NovaUnderLogo.TEXT_ARGB)
        stepBubble.gravity = Gravity.CENTER
        stepBubble.setSingleLine(true)
        stepBubble.maxLines = 1
        stepBubble.ellipsize = android.text.TextUtils.TruncateAt.END
        stepBubble.background = NovaUi.rounded(NovaTheme.surfaceAlt(), NovaUnderLogo.BUBBLE_RADIUS_DP, this, NovaTheme.hairline())
        stepBubble.setPadding(NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_H_DP), NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_V_DP),
            NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_H_DP), NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_V_DP))
        stepBubble.visibility = View.GONE
        val stepBubbleLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        stepBubbleLp.gravity = Gravity.CENTER_HORIZONTAL
        stepBubbleLp.topMargin = NovaUi.dp(this, NovaUnderLogo.ZONE_WORD_GAP_DP)
        termBanner.addView(stepBubble, stepBubbleLp)
        pcTermStepBubble = stepBubble
        // No bubble tap (owner 2026-12-15): tools stand flat
        // below, nothing to expand.
        panel.addView(termBanner)
        // Session tabs (owner order 2026-12-13): Powers (the Mac
        // mirror) + zsh shell sessions created on the Mac.
        val tabsScroll = android.widget.HorizontalScrollView(this)
        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        tabs.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 6), NovaUi.dp(this, 10), NovaUi.dp(this, 2))
        tabsScroll.addView(tabs)
        pcTermTabsRow = tabs
        panel.addView(tabsScroll)
        // Delete confirm bar (owner order 2026-12-13): × on a tab
        // arms this; Delete closes that session for good.
        val confirmBar = LinearLayout(this)
        confirmBar.orientation = LinearLayout.HORIZONTAL
        confirmBar.gravity = Gravity.CENTER_VERTICAL
        confirmBar.visibility = View.GONE
        confirmBar.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 12), NovaUi.dp(this, 8))
        val confirmText = NovaUi.text(this, "", 12.5f, android.graphics.Color.rgb(243, 194, 194))
        confirmBar.addView(confirmText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val delBtn = NovaUi.text(this, "Delete", 13f, android.graphics.Color.rgb(240, 108, 108), bold = true)
        delBtn.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 8), NovaUi.dp(this, 10), NovaUi.dp(this, 8))
        NovaUi.pressClean(delBtn)
        delBtn.setOnClickListener { confirmPcTermDelete() }
        confirmBar.addView(delBtn)
        val cancelBtn = NovaUi.text(this, "Cancel", 13f, android.graphics.Color.WHITE)
        cancelBtn.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 8), NovaUi.dp(this, 10), NovaUi.dp(this, 8))
        NovaUi.pressClean(cancelBtn)
        cancelBtn.setOnClickListener { hidePcTermDeleteConfirm() }
        confirmBar.addView(cancelBtn)
        pcTermConfirmBar = confirmBar
        pcTermConfirmText = confirmText
        panel.addView(confirmBar)
        renderPcTermChips(listOf(Triple("powers", "Powers", "mirror")))
        refreshPcTermSessions()
        // Premium from-scratch body: deep gradient (rounded
        // top), glass input field, gradient Run button.
        panel.setBackgroundColor(android.graphics.Color.BLACK) // PC Powers terminal look (owner 2026-12-13)
        val scroll = android.widget.ScrollView(this)
        val out = android.widget.TextView(this)
        out.typeface = android.graphics.Typeface.MONOSPACE
        out.textSize = 12f
        out.setTextColor(android.graphics.Color.rgb(165, 243, 192))
        out.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 6), NovaUi.dp(this, 12), NovaUi.dp(this, 6))
        out.isFocusable = false
        scroll.addView(out)
        pcTermOut = out
        pcTermScroll = scroll
        // Owner order 2026-12-13: messages fade into the banner
        // as they scroll to the top (gradient scrim, no hard cut).
        val scrollWrap = android.widget.FrameLayout(this)
        scrollWrap.addView(scroll, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val fade = View(this)
        val fadeBg = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(android.graphics.Color.BLACK, android.graphics.Color.TRANSPARENT))
        fade.background = fadeBg
        fade.isClickable = false
        val fadeLp = android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 48))
        fadeLp.gravity = Gravity.TOP
        scrollWrap.addView(fade, fadeLp)
        panel.addView(scrollWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val inputRow = LinearLayout(this)
        inputRow.orientation = LinearLayout.HORIZONTAL
        inputRow.gravity = Gravity.CENTER_VERTICAL
        inputRow.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 8), NovaUi.dp(this, 10), NovaUi.dp(this, 10))
        val input = android.widget.EditText(this)
        input.hint = "type a command for Powers…"
        input.isSingleLine = true
        input.textSize = 13f
        input.setHintTextColor(android.graphics.Color.rgb(91, 107, 133))
        input.setTextColor(android.graphics.Color.rgb(217, 251, 232))
        input.background = null // PC look: bare prompt line, no boxed field
        input.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 9), NovaUi.dp(this, 12), NovaUi.dp(this, 9))
        pcTermInputField = input
        val inputLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        inputLp.rightMargin = NovaUi.dp(this, 8)
        inputRow.addView(input, inputLp)
        val runBtn = NovaUi.text(this, "Run →", 13f, android.graphics.Color.WHITE, bold = true)
        runBtn.gravity = Gravity.CENTER
        runBtn.background = null // plain text button, PC-terminal style
        runBtn.setPadding(NovaUi.dp(this, 16), NovaUi.dp(this, 9), NovaUi.dp(this, 16), NovaUi.dp(this, 9))
        NovaUi.pressClean(runBtn)
        runBtn.setOnClickListener { sendPcTermLine() }
        inputRow.addView(runBtn)
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                sendPcTermLine(); true
            } else false
        }
        panel.addView(inputRow)
        panel.visibility = View.GONE
        return panel
    }

    /** Native Powers terminal feed (built fresh for the app —
     *  no bundled web face): output lines arrive from the Mac
     *  term-sync session (:17656) via NovaPcTerminal.termState;
     *  typed lines go back through termSend into the same
     *  session the Mac terminal drives. Echo lines ("? …")
     *  are hidden — the sent line is shown locally with ❯. */
    private fun renderPcTermChips(sessions: List<Triple<String, String, String>>) {
        val row = pcTermTabsRow ?: return
        row.removeAllViews()
        // Flat tabs (owner order 2026-12-13): no bubbles — plain
        // text labels, active in white, × deletes (confirm first).
        // The Powers tab is pinned (your Mac terminal itself).
        for ((id, label, _) in sessions) {
            val active = id == pcTermSessionId
            val wrapRow = LinearLayout(this)
            wrapRow.orientation = LinearLayout.HORIZONTAL
            wrapRow.gravity = Gravity.CENTER_VERTICAL
            val lbl = NovaUi.text(this, label, 12.5f,
                if (active) android.graphics.Color.WHITE else android.graphics.Color.rgb(139, 147, 158), bold = active)
            lbl.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 10), NovaUi.dp(this, 2), NovaUi.dp(this, 10))
            NovaUi.pressClean(lbl)
            lbl.setOnClickListener { switchPcTermSession(id) }
            wrapRow.addView(lbl)
            if (id != "powers") {
                val x = NovaUi.text(this, "×", 15f, android.graphics.Color.rgb(139, 147, 158), bold = true)
                x.setPadding(NovaUi.dp(this, 2), NovaUi.dp(this, 8), NovaUi.dp(this, 10), NovaUi.dp(this, 8))
                NovaUi.pressClean(x)
                x.setOnClickListener { showPcTermDeleteConfirm(id, label) }
                wrapRow.addView(x)
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.rightMargin = NovaUi.dp(this, 6)
            row.addView(wrapRow, lp)
        }
        val add = NovaUi.text(this, "+ New", 12.5f, android.graphics.Color.rgb(125, 211, 252), bold = true)
        add.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 10), NovaUi.dp(this, 8), NovaUi.dp(this, 10))
        NovaUi.pressClean(add)
        add.setOnClickListener {
            Thread {
                val nid = NovaPcTerminal.termNewSession(this)
                runOnUiThread {
                    refreshPcTermSessions()
                    if (nid != null) switchPcTermSession(nid)
                }
            }.apply { isDaemon = true }.start()
        }
        row.addView(add, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    }

    private fun showPcTermDeleteConfirm(id: String, label: String) {
        pcTermPendingDelete = id
        pcTermConfirmText?.text = "Delete $label? Its terminal closes for good."
        pcTermConfirmBar?.visibility = View.VISIBLE
    }

    private fun hidePcTermDeleteConfirm() {
        pcTermPendingDelete = null
        pcTermConfirmBar?.visibility = View.GONE
    }

    private fun confirmPcTermDelete() {
        val id = pcTermPendingDelete ?: return
        Thread {
            val ok = NovaPcTerminal.termDeleteSession(this, id)
            runOnUiThread {
                hidePcTermDeleteConfirm()
                if (ok && id == pcTermSessionId) switchPcTermSession("powers") else refreshPcTermSessions()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun refreshPcTermSessions() {
        Thread {
            val arr = NovaPcTerminal.termSessions(this)
            val list = mutableListOf<Triple<String, String, String>>()
            list.add(Triple("powers", "Powers", "mirror"))
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isEmpty() || id == "powers") continue
                list.add(Triple(id, o.optString("label").trim().ifEmpty { id }, o.optString("kind").trim()))
            }
            runOnUiThread { renderPcTermChips(list) }
        }.apply { isDaemon = true }.start()
    }

    private fun switchPcTermSession(id: String) {
        if (id == pcTermSessionId && pcTermOut?.text?.isNotEmpty() == true) return
        pcTermStashCurrent()
        pcTermPolling = false
        pcTermGen++
        pcTermSessionId = id
        pcTermBubbleState = NovaTerminalBubble.finish()
        pcTermRestore(id)
        // Only banner a tab that has no saved history; a restored
        // tab already shows its lines — no duplicate banner.
        if (pcTermModel.isEmpty()) {
            appendPcTerm(when {
                id == "powers" -> "Powers terminal — live session on this Mac. Type below and Run.\n"
                id.startsWith("ps-") -> "New Powers session on this Mac. Type below and Run.\n"
                else -> "Shell session on this Mac (zsh). Type below and Run.\n"
            })
        }
        refreshPcTermSessions()
        if (pcTermOpen) startPcTermPoll()
    }

    /** Professional rendering of mirrored lines (owner order
     *  2026-12-13): list lines normalized to bullets with their
     *  indent kept, Sister/Phone speaker prefixes accented.
     *  Everything else passes through byte-faithful. */
    private fun ansiColor(idx: Int, bright: Boolean): Int {
        val std = intArrayOf(
            android.graphics.Color.rgb(154, 163, 173), android.graphics.Color.rgb(248, 113, 113),
            android.graphics.Color.rgb(74, 222, 128), android.graphics.Color.rgb(251, 191, 36),
            android.graphics.Color.rgb(96, 165, 250), android.graphics.Color.rgb(192, 132, 252),
            android.graphics.Color.rgb(34, 211, 238), android.graphics.Color.rgb(229, 231, 235))
        val brt = intArrayOf(
            android.graphics.Color.rgb(209, 213, 219), android.graphics.Color.rgb(252, 165, 165),
            android.graphics.Color.rgb(134, 239, 172), android.graphics.Color.rgb(253, 230, 138),
            android.graphics.Color.rgb(147, 197, 253), android.graphics.Color.rgb(216, 180, 254),
            android.graphics.Color.rgb(103, 232, 249), android.graphics.Color.WHITE)
        return (if (bright) brt else std)[idx.coerceIn(0, 7)]
    }

    /** Render one raw mirror line with its ANSI SGR colours as
     *  spans (PC Powers terminal look, owner 2026-12-13). */
    private fun appendAnsi(sb: android.text.SpannableStringBuilder, line: String) {
        var fg = android.graphics.Color.rgb(165, 243, 192)
        var bold = false
        var i = 0
        fun flush(from: Int) {
            val to = sb.length
            if (to <= from) return
            if (bold) sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), from, to, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(android.text.style.ForegroundColorSpan(fg), from, to, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        var runStart = sb.length
        while (i < line.length) {
            val c = line[i]
            if (c == '\u001B' && i + 1 < line.length && line[i + 1] == '[') {
                var j = i + 2
                while (j < line.length && line[j] != 'm' && !line[j].isLetter()) j++
                if (j < line.length && line[j] == 'm') {
                    flush(runStart)
                    val codes = line.substring(i + 2, j).split(';').map { it.toIntOrNull() ?: 0 }
                    for (code in codes) {
                        when (code) {
                            0 -> { fg = android.graphics.Color.rgb(165, 243, 192); bold = false }
                            1 -> bold = true
                            39 -> fg = android.graphics.Color.rgb(165, 243, 192)
                            in 30..37 -> fg = ansiColor(code - 30, false)
                            in 90..97 -> fg = ansiColor(code - 90, true)
                        }
                    }
                    runStart = sb.length
                    i = j + 1
                    continue
                }
            }
            sb.append(c)
            i++
        }
        flush(runStart)
        sb.append('\n')
    }

    // Terminal messages look like hers (owner 2026-12-14): her lines
    // and his lines render plain and open; every tool/command/system
    // burst collapses into one tap-to-expand dropdown group so the
    // work stays visible on tap without flooding the terminal.
    private val pcTermTimestampRe = Regex("^\\[\\d{2}:\\d{2}:\\d{2}\\s*(AM|PM)\\]")

    private fun pcTermIsToolLine(clean: String): Boolean {
        val t = clean.trim()
        if (t.isEmpty()) return true
        if (t.startsWith("[step:") || t.startsWith("[Sister-Worker]") || t.startsWith("[job ") ||
            t.startsWith("[ctrl]") || t.startsWith("[PC display]") || t.startsWith("[not sent")) return true
        if (pcTermTimestampRe.containsMatchIn(t)) return true
        if (t.contains("Sister — Nova Powers was restarted")) return true
        if (t.contains("<function") || t.contains("<parameter") || t.contains("</function")) return true
        if (t.startsWith("💻") || t.startsWith("⎿") || t.startsWith("⬢") || t.startsWith("¶") || t.startsWith("— 💻")) return true
        if (t.startsWith("✓") || t.startsWith("✗")) return true
        if (t.length > 3 && t.all { it == '─' }) return true
        if (t.contains("ctx") && (t.contains("⏱") || t.contains("t/s"))) return true
        if (t.startsWith("Nova-Powers interface:")) return true
        if (t.startsWith("at ") && t.contains("(") && t.contains(")")) return true
        if (t.startsWith("Traceback") || t.contains("ModuleNotFoundError") || t.contains("Cannot find module")) return true
        if (t.startsWith("⚡")) return true
        if (t.startsWith("— !")) return true
        if (t.startsWith("— ◆") || (t.startsWith("—") && t.contains("tok"))) return true
        if (t.contains("[object Object]")) return true
        return false
    }

    // Every tool call gets its related icon (owner 2026-12-14: no
    // bubble around tool calls; icons mirror the CLI TOOL_ICONS map
    // in nova-powers.mjs, plus antigravity/opencode/hermes).
    private val pcTermToolIcons: List<Pair<String, String>> = listOf(
        "antigravity" to "🌀", "opencode" to "⌨️", "hermes" to "🪽",
        "run_command" to "💻", "debug_run" to "🐛", "rerun_last" to "🔁", "verify" to "✅", "compile_all" to "🔨", "app_forge" to "🏗️",
        "read_file" to "📄", "read_window" to "📄", "write_file" to "✏️", "edit_file" to "🛠️", "surgical_edit" to "🛠️",
        "list_dir" to "📁", "glob" to "🗂️", "search_files" to "🔍", "grep" to "🔍", "search_web" to "🔍", "search_resources" to "🔍",
        "research_workaround" to "🔍", "web_fetch" to "🌐", "open_browser" to "🌐", "browser" to "🌐",
        "list_skills" to "📚", "load_skill" to "📚", "absorb_skill" to "📚", "speak" to "🔊", "elevenlabs" to "🎙️", "capabilities" to "🧭", "transaction" to "🧾", "go_live" to "🔴", "harvest_session_skill" to "📚", "search_skills" to "📚", "remote_discover" to "🌐", "remote_connect" to "🌐",
        "deep_audit" to "🕵️", "disk_status" to "💾", "transcribe_audio" to "🎙️", "project_init" to "🗂️", "project_state" to "🗂️", "project_checkpoint" to "💾", "project_learn" to "🎓", "project_resume" to "▶️", "harvest_to_skill" to "📚",
        "computer" to "🖥️", "find_app" to "🔎", "launch_terminal_app" to "🚀",
        "adb_action" to "📱", "phone_link" to "📱", "phone_debug" to "📱", "phone_workshop" to "🔨",
        "droid_phone" to "📱", "gather_phone_source" to "📱",
        "git" to "🌿", "github" to "🐙", "install_repo" to "📦", "watch_repo" to "👁️", "repo_events" to "👁️", "shoulder_watch" to "👀",
        "memory" to "🧠", "vault" to "🔐", "plan" to "🗺️",
        "generate_image" to "🎨", "build_video" to "🎬", "generate_document" to "📝",
        "self_heal" to "🩹", "doctor" to "🩺", "env_info" to "🩺", "audit_code" to "🔎", "diagnose_error" to "🩺", "parse_errors" to "🐛",
        "verify_syntax" to "✅", "adversarial_swarm" to "🐝", "evolve_tool" to "🧬", "auto_learn" to "🎓", "learn" to "🎓",
        "delegate" to "🤖", "delegate_parallel" to "🤖", "subtask" to "🤖",
        "background_run" to "⚡", "background_task" to "⚡", "background_jobs" to "⚡", "background_result" to "⚡",
        "debugger" to "🐛", "debug_note" to "📝", "last_run" to "🔁", "process_manager" to "⚙️",
        "set_model" to "🎛️", "list_tools" to "🧰", "clone" to "🧬", "engine" to "⚙️", "sync_all_to_nova" to "🔄"
    )

    // Precompiled once (fix-all): per-line Regex compile + full-list
    // sort on the UI thread caused jank under tool-line floods.
    private val pcTermIconRes: List<Pair<Regex, String>> = pcTermToolIcons
        .sortedByDescending { it.first.length }
        .map { (name, icon) -> Regex("\\b" + Regex.escape(name) + "\\b") to icon }

    private fun pcTermIconLine(clean: String): String {
        val t = clean.trim()
        if (t.isNotEmpty() && t.first().code > 0x2000) return clean
        val hit = pcTermIconRes.firstOrNull { (re, _) -> re.containsMatchIn(t) } ?: return clean
        return "${hit.second} $t"
    }

    // Strip a markdown heading marker right after the speaker
    // marker (the old look-behind regex crashed the app:
    // PatternSyntaxException when the poll fed a Sister/Phone line).
    private fun pcTermStripHeading(text: String): String {
        val cut = text.indexOf('›').let { if (it >= 0) it + 1 else text.indexOf('>') + 1 }
        if (cut <= 0 || cut >= text.length) return text
        var i = cut
        while (i < text.length && (text[i] == ' ' || text[i] == '\t')) i++
        var j = i
        while (j < text.length && text[j] == '#') j++
        val hashes = j - i
        if (hashes in 1..6 && (j >= text.length || text[j].isWhitespace())) {
            var k = j
            while (k < text.length && text[k].isWhitespace()) k++
            return text.substring(0, i) + text.substring(k)
        }
        return text
    }

    // Chat-only chatter (owner 2026-12-14): intake/step system lines
    // never enter the message flow; tool rows show only for real
    // tool lines (emoji starts, results, diffs).
    private fun pcTermIsChatter(clean: String): Boolean {
        val t = clean.trim()
        return t.startsWith("[Sister-Worker] Claimed") || t.startsWith("[Sister-Worker] Completed") || t.startsWith("[step:")
    }

    // Terminal steps bubble text (owner 2026-12-15): the Mac
    // mirror's live step line compressed to the honest four-word
    // form — the deed leads, the tool's object closes.
    private fun pcTermStepBubbleText(stepLine: String): String {
        val tool = stepLine.removePrefix("[step:step] Sister running ").trim()
            .split(Regex("\\s+")).firstOrNull()?.trimEnd('.') ?: return ""
        if (tool.isEmpty()) return ""
        val words = tool.split('_').filter { it.isNotBlank() }
        val phrase = when (words.firstOrNull()) {
            "phone" -> "Checking phone " + (words.getOrNull(1) ?: "status")
            "run" -> "Running terminal command"
            "read" -> "Reading file"
            "write", "edit", "surgical" -> "Editing file"
            "list" -> "Listing folder"
            "search", "grep", "glob" -> if (words.getOrNull(1) == "web") "Searching the web" else "Searching files"
            "web" -> if (words.getOrNull(1) == "fetch") "Fetching page" else "Searching the web"
            "git" -> "Running git command"
            else -> "Running " + words.joinToString(" ")
        }
        val ws = phrase.split(Regex("\\s+")).filter { it.isNotBlank() }
        return if (ws.size <= 4) ws.joinToString(" ")
        else (listOf(ws.first()) + ws.takeLast(3)).joinToString(" ")
    }

    private fun updatePcTermStepBubble() {
        val b = pcTermStepBubble ?: return
        b.removeCallbacks(pcTermBubbleSwap)
        val now = android.os.SystemClock.uptimeMillis()
        pcTermBubbleState = NovaTerminalBubble.advance(pcTermBubbleState, now)
        val line = pcTermBubbleState.shown
        if (line.isEmpty()) {
            if (b.visibility != View.GONE) b.visibility = View.GONE
            if (b.text.isNotEmpty()) b.text = ""
        } else {
            if (b.text.toString() != line) b.text = line
            if (b.visibility != View.VISIBLE) b.visibility = View.VISIBLE
        }
        NovaTerminalBubble.waitMs(pcTermBubbleState, now)?.let {
            b.postDelayed(pcTermBubbleSwap, it.coerceAtLeast(1L))
        }
    }

    private fun pcTermAddLine(raw: String) {
        val clean = raw.trimEnd('\r').replace(Regex("\u001B\\[[0-9;]*m"), "")
        if (clean.isBlank()) return
        // Steps bubble feed (owner 2026-12-15): live step lines set
        // it; her finished answer or a step-done clears it. The
        // chatter suppression below still keeps these lines out
        // of the message flow itself.
        when {
            clean.startsWith("[step:record] ") -> {
                val record = try { org.json.JSONObject(clean.removePrefix("[step:record] ")) } catch (_: Exception) { null }
                val line = try { record?.let { NovaStepsView.stepLineText(it) }.orEmpty() } catch (_: Exception) { "" }
                if (line.isNotEmpty()) pcTermBubbleState = NovaTerminalBubble.step(pcTermBubbleState, line)
                if (pcTermIsConversation() && record != null) {
                    val id = record.optString("id")
                    val progress = record.optString("progress")
                    val seen = pcTermProgressIds.getOrPut(pcTermSessionId) { mutableSetOf() }
                    if (id.isNotEmpty() && progress.startsWith("I’m ") &&
                        progress.length <= 180 && !progress.contains('\n') && seen.add(id)) {
                        pcTermModel.add(Pair(1, "Powers › $progress"))
                        if (seen.size > 1000) seen.clear()
                    }
                }
            }
            clean.startsWith("[step:result] ") -> {
                val result = try { org.json.JSONObject(clean.removePrefix("[step:result] ")) } catch (_: Exception) { null }
                // Results remain on the Mac. The conversation never paints tool payloads.
                if (!pcTermIsConversation() && result == null) return
            }
            clean.startsWith("[step:step] Sister running ") ->
                pcTermBubbleState = NovaTerminalBubble.step(pcTermBubbleState, pcTermStepBubbleText(clean))
            clean.startsWith("[step:done] Tool finished.") -> { /* gap between tools */ }
            clean.startsWith("[step:done]") || clean.startsWith("[step:failed]") ->
                pcTermBubbleState = NovaTerminalBubble.finish()
            clean.startsWith("Sister ›") || clean.startsWith("Nova >") ->
                pcTermBubbleState = NovaTerminalBubble.finish()
        }
        if (pcTermIsConversation()) {
            if (clean.startsWith("[chat:message] ")) {
                val frame = try { org.json.JSONObject(clean.removePrefix("[chat:message] ")) } catch (_: Exception) { null }
                if (frame != null && frame.optString("role") == "assistant") {
                    val body = frame.optString("text").trim()
                    val agent = frame.optString("agent").takeIf {
                        it in setOf("Powers", "Nova", "Antigravity", "Hermes", "OpenCode", "Codex")
                    } ?: "Powers"
                    val fid = frame.optString("id")
                    if (body.isNotEmpty() && !pcTermChatIdSeen(fid)) {
                        pcTermModel.add(Pair(1, "$agent › $body"))
                        pcTermLastFrame[pcTermSessionId] = body.lineSequence().first()
                        pcTermAssistantEchoes.remember(pcTermSessionId, body, android.os.SystemClock.uptimeMillis())
                    }
                }
                while (pcTermModel.size > 400) pcTermModel.removeAt(0)
                return
            }
            if (pcTermAssistantEchoes.shouldSuppress(
                    pcTermSessionId, clean, android.os.SystemClock.uptimeMillis())) return
            if (clean.startsWith("Phone ›")) {
                // The mirror prefixes the original phone text with its speaker
                // label. Compare only the payload against the locally painted
                // send, otherwise `You › hey` is followed by `You › Phone › hey`.
                val body = pcTermStripHeading(clean.removePrefix("Phone ›").trim()).trim()
                if (body.isNotEmpty() && !pcTermLocalEchoes.shouldSuppress(
                        pcTermSessionId, body, android.os.SystemClock.uptimeMillis()))
                    pcTermModel.add(Pair(2, "You › $body"))
                return
            }
            val speaker = Regex("^(Sister|Nova|Powers|Antigravity|Hermes|OpenCode|Codex)\\s+[›>]\\s+").find(clean)
            if (speaker != null) {
                val body = clean.substring(speaker.range.last + 1).trim()
                if (body.isNotEmpty() && pcTermLastFrame.remove(pcTermSessionId) != body) {
                    val agent = speaker.groupValues[1].let { if (it == "Sister") "Powers" else it }
                    pcTermModel.add(Pair(1, "$agent › $body"))
                }
                return
            }
            // Locally sent messages are already displayed. Ignore mirror echoes,
            // terminal output, tool results, ANSI fragments and diagnostic lines.
            return
        }
        if (pcTermIsChatter(clean)) return
        when {
            clean.startsWith("Sister ›") || clean.startsWith("Nova >") -> pcTermModel.add(Pair(1, pcTermStripHeading(clean)))
            clean.startsWith("Phone ›") -> pcTermModel.add(Pair(2, pcTermStripHeading(clean)))
            pcTermIsToolLine(clean) -> {
                val last = pcTermModel.lastOrNull()
                val g = if (last is PcTermGroup) last else PcTermGroup(++pcTermGroupSeq).also { pcTermModel.add(it) }
                g.lines.add(pcTermIconLine(clean))
                while (g.lines.size > 500) g.lines.removeAt(0)
            }
            else -> {
                // Thoughts (owner 2026-12-15): inside the phone
                // terminal the view holds ONLY the latest 2
                // narration/thought lines total (tagged kind 4);
                // older thought lines drop from view (they still
                // stand in the Mac mirror log). Messages, tool /
                // navigation groups, bullets and indented output
                // are exempt and stay.
                val trimmed = clean.trim()
                val isBullet = trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ")
                val isNarration = !isBullet && !clean.startsWith(" ") && !clean.startsWith("\t")
                if (isNarration) {
                    // Owner 2026-12-15: just the word out — a
                    // leading "Thought:" label never stands.
                    val shown = trimmed.removePrefix("Thought:").trim()
                    pcTermModel.add(Pair(4, if (shown.isNotEmpty()) shown else raw.trimEnd('\r')))
                    var thoughts = pcTermModel.count { (it as? Pair<*, *>)?.first == 4 }
                    while (thoughts > 2) {
                        val idx = pcTermModel.indexOfFirst { (it as? Pair<*, *>)?.first == 4 }
                        if (idx < 0) break
                        pcTermModel.removeAt(idx)
                        thoughts--
                    }
                } else {
                    pcTermModel.add(Pair(0, raw.trimEnd('\r')))
                }
            }
        }
        while (pcTermModel.size > 400) pcTermModel.removeAt(0)
    }

    // Markdown-lite (owner 2026-12-14): **bold** renders bold with
    // the markers stripped, instead of showing raw asterisks.
    private fun pcTermMarkdown(sb: android.text.SpannableStringBuilder, text: String) {
        var pos = 0
        for (m in Regex("\\*\\*(.+?)\\*\\*").findAll(text)) {
            sb.append(text.substring(pos, m.range.first))
            val s0 = sb.length
            sb.append(m.groupValues[1])
            sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), s0, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            pos = m.range.last + 1
        }
        sb.append(text.substring(pos))
    }

    // Render is fully guarded (fix-all): one bad span must degrade
    // to plain text, never kill the app on terminal open/poll.
    private fun renderPcTerm() {
        try { renderPcTermInner() } catch (e: Exception) {
            try {
                val out = pcTermOut ?: return
                out.text = pcTermModel.joinToString("\n") { item ->
                    when (item) {
                        is PcTermGroup -> item.lines.joinToString("\n")
                        is Pair<*, *> -> (item as? Pair<Int, String>)?.second ?: ""
                        else -> ""
                    }
                }
                out.movementMethod = android.text.method.LinkMovementMethod.getInstance()
            } catch (_: Exception) { try { pcTermOut?.text = "" } catch (_: Exception) {} }
        }
        updatePcTermStepBubble()
    }

    private fun pcTermRenderStep(sb: android.text.SpannableStringBuilder, raw: String) {
        val rec = try { org.json.JSONObject(raw) } catch (_: Exception) { return }
        val id = rec.optString("id")
        if (id.isEmpty()) return
        val expanded = pcTermExpandedSteps.contains(id)
        val line = try { NovaStepsView.stepLineText(rec) } catch (_: Exception) { "" }
        val start = sb.length
        sb.append(if (expanded) "▾ " else "▸ ").append(line.ifEmpty { "Step" })
        if (rec.optString("state") == "fail") sb.append(" · failed")
        val end = sb.length
        sb.setSpan(object : android.text.style.ClickableSpan() {
            override fun onClick(widget: View) {
                if (!pcTermExpandedSteps.add(id)) pcTermExpandedSteps.remove(id)
                renderPcTerm()
            }
            override fun updateDrawState(ds: android.text.TextPaint) {
                ds.color = android.graphics.Color.rgb(192, 180, 254)
                ds.isUnderlineText = false
            }
        }, start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append('\n')
        if (!expanded) return
        val details = rec.optJSONObject("details")
        fun field(label: String, value: String) {
            if (value.isNotBlank()) sb.append(label).append(": ").append(value).append('\n')
        }
        field("Project", details?.optString("project").orEmpty())
        field("File", details?.optString("path").orEmpty())
        field("File type", details?.optString("fileType").orEmpty())
        field("Framework", details?.optString("frameworks").orEmpty())
        val url = details?.optString("url").orEmpty()
        if (url.isNotEmpty()) {
            sb.append("URL: ")
            val urlStart = sb.length
            sb.append(url)
            sb.setSpan(android.text.style.URLSpan(url), urlStart, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append('\n')
        }
        val links = rec.optJSONArray("urls")
        if (links != null) for (i in 0 until links.length()) {
            val link = links.optString(i)
            if (!link.startsWith("https://") && !link.startsWith("http://")) continue
            sb.append("Result URL: ")
            val linkStart = sb.length
            sb.append(link)
            sb.setSpan(android.text.style.URLSpan(link), linkStart, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append('\n')
        }
        val proposed = details?.optString("proposed").orEmpty()
        if (proposed.isNotEmpty()) field("Proposed code (excerpt)", proposed)
        field("Source (excerpt)", rec.optString("source"))
        field("Applied diff (excerpt)", rec.optString("diff"))
        field("Status", rec.optString("state"))
    }

    private fun renderPcTermInner() {
        val out = pcTermOut ?: return
        val sb = android.text.SpannableStringBuilder()
        val bulletRe = Regex("""^(\s*)[-*•]\s+(.*)$""")
        var inNovaBubble = false
        var bubbleKind = 0
        for (item in pcTermModel) {
            when (item) {
                is PcTermGroup -> {
                    inNovaBubble = false
                    bubbleKind = 0
                    // Tools flat (owner 2026-12-15): NO tap-to-show
                    // header — every tool line stands in place.
                    val bs = sb.length
                    for (gl in item.lines) sb.append(gl).append('\n')
                    if (sb.length > bs) {
                        sb.setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.rgb(100, 116, 139)), bs, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                is Pair<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    val typedItem = item as Pair<Int, String>
                    val (kind, text) = typedItem
                    when (kind) {
                        5 -> {
                            inNovaBubble = false
                            bubbleKind = 0
                            pcTermRenderStep(sb, text)
                        }
                        1 -> {
                            val start = sb.length
                            pcTermMarkdown(sb, text)
                            sb.append('\n')
                            sb.setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.rgb(216, 180, 254)), start, sb.length - 1, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            val renderedSeg = sb.subSequence(start, sb.length - 1).toString()
                            val rCut = renderedSeg.indexOf('›').let { if (it >= 0) it + 1 else renderedSeg.indexOf('>') + 1 }
                            val safeCut = rCut.coerceIn(0, maxOf(0, sb.length - 1 - start))
                            sb.setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.rgb(192, 132, 252)), start, start + safeCut, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, start + safeCut, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(android.text.style.BackgroundColorSpan(android.graphics.Color.rgb(17, 17, 17)), start, sb.length - 1, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            inNovaBubble = true
                            bubbleKind = 1
                        }
                        2 -> {
                            val start = sb.length
                            pcTermMarkdown(sb, text)
                            sb.append('\n')
                            val renderedSeg = sb.subSequence(start, sb.length - 1).toString()
                            val rCut = renderedSeg.indexOf('›').let { if (it >= 0) it + 1 else renderedSeg.indexOf('>') + 1 }
                            val safeCut = rCut.coerceIn(0, maxOf(0, sb.length - 1 - start))
                            sb.setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.rgb(251, 191, 36)), start, start + safeCut, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(android.text.style.BackgroundColorSpan(android.graphics.Color.rgb(23, 32, 23)), start, sb.length - 1, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(android.text.style.AlignmentSpan.Standard(android.text.Layout.Alignment.ALIGN_OPPOSITE), start, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            bubbleKind = 2
                        }
                        else -> {
                            if (kind == 3) { inNovaBubble = false; bubbleKind = 0 }
                            if (kind == 0 && text.isBlank()) { inNovaBubble = false; bubbleKind = 0 }
                            val m = bulletRe.find(text.replace(Regex("\u001B\\[[0-9;]*m"), ""))
                            val s0 = sb.length
                            if (m != null) {
                                val indent = m.groupValues[1].take(6)
                                sb.append(indent).append("• ")
                                pcTermMarkdown(sb, m.groupValues[2])
                                sb.append('\n')
                            } else {
                                val md = text.replace(Regex("\\*\\*(.+?)\\*\\*"), "\u001B[1m$1\u001B[0m")
                                appendAnsi(sb, md)
                            }
                            if (sb.length > s0) sb.setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.rgb(216, 180, 254)), s0, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            if (bubbleKind != 0 && sb.length > s0) {
                                val trimEnd = if (sb[sb.length - 1] == '\n') sb.length - 1 else sb.length
                                if (trimEnd > s0) {
                                    if (bubbleKind == 2) {
                                        sb.setSpan(android.text.style.BackgroundColorSpan(android.graphics.Color.rgb(23, 32, 23)), s0, trimEnd, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                        sb.setSpan(android.text.style.AlignmentSpan.Standard(android.text.Layout.Alignment.ALIGN_OPPOSITE), s0, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                    } else {
                                        sb.setSpan(android.text.style.BackgroundColorSpan(android.graphics.Color.rgb(17, 17, 17)), s0, trimEnd, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        var rendered: CharSequence = sb
        if (sb.length > 60000) {
            var cutAt = sb.indexOf('\n', sb.length - 40000)
            if (cutAt < 0) cutAt = sb.length - 40000
            rendered = sb.subSequence(cutAt, sb.length)
        }
        out.text = rendered
        out.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        val sc = pcTermScroll
        if (sc != null && !sc.canScrollVertically(1)) {
            sc.post { sc.fullScroll(android.widget.ScrollView.FOCUS_DOWN) }
        }
    }

    private fun showPcTermModels() {
        Thread {
            val fetched = try { NovaPcTerminal.termModelsList(this) } catch (e: Exception) { null }
            runOnUiThread {
                val ids = fetched?.first.orEmpty()
                val selected = fetched?.second.orEmpty()
                val models = (ids.ifEmpty { listOf(
                    "meta/muse-ember", "openrouter/free",
                    "z-ai/glm-5.3-flash", "stepfun/step-3.5-flash:free"
                ) }).distinct()
                val labels = models.map { id ->
                    id + if (id == selected) "  ★  Current" else ""
                }.toMutableList()
                val commands = models.map { "/openrouter $it" }.toMutableList()
                labels.add("Mac local model")
                commands.add("/local")
                showPcTermSearchDialog(
                    "Powers models",
                    "Search by any letter or model name",
                    labels
                ) { which ->
                    val cmd = commands.getOrNull(which) ?: return@showPcTermSearchDialog
                    val label = labels[which]
                    // The picker controls Mac Powers from every terminal tab.
                    // Send the existing Powers slash command into its canonical
                    // session; shell tabs must never consume model-selection text.
                    val routed = cmd
                    Thread {
                        val sent = NovaPcTerminal.termSend(this, routed, "powers")
                        runOnUiThread {
                            appendPcTerm(if (sent) "⛭ model requested → $label\n"
                                else "[model selection not sent — Powers terminal is unreachable]\n")
                        }
                    }.apply { isDaemon = true }.start()
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun showPcTermCommands() {
        Thread {
            val fetched = try { NovaPcTerminal.termCommandsList(this) } catch (e: Exception) { null }
            runOnUiThread {
                val catalog = fetched.orEmpty()
                val labels = if (catalog.isNotEmpty()) {
                    catalog.map { "${it.command}  —  ${it.description}" }
                } else {
                    listOf(
                        "/help  —  Show available Powers commands",
                        "/status  —  Show provider and model status",
                        "/models  —  Search available models",
                        "/run  —  Run a command",
                        "/read  —  Read a file",
                        "/phone  —  Phone tools",
                        "/git  —  Git operations",
                        "/github  —  GitHub tools"
                    )
                }
                val commands = if (catalog.isNotEmpty()) catalog.map { it.command + " " }
                    else listOf("/help", "/status", "/models", "/run ", "/read ", "/phone ", "/git ", "/github ")
                showPcTermSearchDialog(
                    if (catalog.isNotEmpty()) "All Powers commands" else "Common commands — connect to load the full list",
                    "Search commands or what they do",
                    labels
                ) { which ->
                    val ins = commands.getOrNull(which) ?: return@showPcTermSearchDialog
                    pcTermInputField?.setText(ins)
                    pcTermInputField?.setSelection(ins.length)
                    pcTermInputField?.requestFocus()
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun showPcTermSearchDialog(
        title: String,
        hint: String,
        labels: List<String>,
        onSelect: (Int) -> Unit
    ) {
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(NovaUi.dp(this@NovaMainActivity, 18), NovaUi.dp(this@NovaMainActivity, 8),
                NovaUi.dp(this@NovaMainActivity, 18), NovaUi.dp(this@NovaMainActivity, 4))
        }
        val search = android.widget.EditText(this).apply {
            this.hint = hint
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setPadding(NovaUi.dp(this@NovaMainActivity, 12), 0, NovaUi.dp(this@NovaMainActivity, 12), 0)
        }
        content.addView(search, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 48)))
        val list = android.widget.ListView(this)
        content.addView(list, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 420)))
        var shown = labels.indices.toList()
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1,
            shown.map { labels[it] }.toMutableList())
        list.adapter = adapter
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(content)
            .setNegativeButton("Close", null)
            .create()
        list.setOnItemClickListener { _, _, position, _ ->
            val originalIndex = shown.getOrNull(position) ?: return@setOnItemClickListener
            onSelect(originalIndex)
            dialog.dismiss()
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim().orEmpty()
                shown = labels.indices.filter { query.isEmpty() || labels[it].contains(query, ignoreCase = true) }
                adapter.clear()
                adapter.addAll(shown.map { labels[it] })
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        dialog.show()
    }

    private fun appendPcTermLines(lines: List<String>) {
        // One bad mirror line must never kill the app (the poll
        // crash of 2026-12-14): fall back to a plain line.
        for (raw in lines) {
            try { pcTermAddLine(raw) } catch (e: Exception) {
                if (!pcTermIsConversation()) try { pcTermModel.add(Pair(0, raw)) } catch (_: Exception) {}
            }
        }
        renderPcTerm()
    }

    private fun appendPcTerm(text: String) {
        // Connection notices, timestamps and terminal diagnostics belong outside
        // the Powers conversation. Shell tabs retain their terminal output.
        if (pcTermIsConversation()) return
        for (part in text.split("\n")) {
            if (part.isNotEmpty()) pcTermModel.add(Pair(3, part))
        }
        while (pcTermModel.size > 400) pcTermModel.removeAt(0)
        renderPcTerm()
    }

    private fun sendPcTermLine() {
        val field = pcTermInputField ?: return
        val line = field.text?.toString()?.trim().orEmpty()
        if (line.isEmpty()) return
        field.text?.clear()
        pcTermBubbleState = NovaTerminalBubble.begin(pcTermBubbleState)
        updatePcTermStepBubble()
        val session = pcTermSessionId
        if (pcTermIsConversation()) {
            pcTermLastFrame.remove(session)
            pcTermLocalEchoes.remember(session, line, android.os.SystemClock.uptimeMillis())
            pcTermModel.add(Pair(2, "You › $line"))
            renderPcTerm()
        } else appendPcTerm("❯ $line\n")
        Thread {
            val ok = NovaPcTerminal.termSend(this, line, session)
            if (!ok) runOnUiThread {
                pcTermLocalEchoes.forget(session, line)
                pcTermBubbleState = NovaTerminalBubble.finish()
                updatePcTermStepBubble()
                if (pcTermSessionId == session && pcTermIsConversation()) {
                    pcTermModel.add(Pair(1, "Powers › Your message could not be sent because the Mac terminal is unavailable."))
                    renderPcTerm()
                } else appendPcTerm("[not sent — Powers terminal on this Mac is unreachable right now.]\n")
            }
        }.apply { isDaemon = true }.start()
    }

    private fun startPcTermPoll() {
        if (pcTermPolling) return
        pcTermPolling = true
        pcTermGen++
        val myGen = pcTermGen
        val sess = pcTermSessionId
        Thread {
            while (pcTermPolling && myGen == pcTermGen) {
                val since = pcTermSince
                val st = try { NovaPcTerminal.termState(this, since, sess) } catch (e: Exception) { null }
                val total = st?.optInt("total", -1) ?: -1
                val lines = st?.optJSONArray("lines")
                val valid = st != null && total >= 0 && lines != null
                // Apply the response and cursor together on the UI thread.
                // Wait for that application before issuing the next request.
                val applied = java.util.concurrent.CountDownLatch(1)
                runOnUiThread {
                    try {
                        if (myGen == pcTermGen && sess == pcTermSessionId && pcTermOpen) {
                            pcTermPill?.text = if (valid) "● CONNECTED" else "○ NOT CONNECTED"
                            pcTermPill?.setTextColor(if (valid)
                                android.graphics.Color.rgb(74, 222, 128)
                            else android.graphics.Color.rgb(148, 163, 184))
                            if (valid && lines != null) {
                                if (total < since) {
                                    pcTermSince = 0
                                    pcTermModel.clear()
                                    pcTermBubbleState = NovaTerminalBubble.finish()
                                    renderPcTerm()
                                } else {
                                    val collected = mutableListOf<String>()
                                    val first = if (since == 0) maxOf(0, lines.length() - 80) else 0
                                    for (i in first until lines.length()) {
                                        val line = lines.optString(i)
                                        if (!line.startsWith("? ")) collected.add(line)
                                    }
                                    if (collected.isNotEmpty()) appendPcTermLines(collected)
                                    pcTermSince = total
                                }
                            }
                        }
                    } finally {
                        applied.countDown()
                    }
                }
                try {
                    while (!applied.await(700, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        if (!pcTermPolling || myGen != pcTermGen) return@Thread
                    }
                    Thread.sleep(700)
                } catch (e: InterruptedException) { break }
            }
        }.apply { isDaemon = true }.start()
    }

    /** Toggle the slide-up Powers terminal: slides up from above the
     *  chat bar (inserted directly over modelBar in the face column),
     *  slides back down on close. First open builds the native
     *  terminal and starts its Mac session poll. */
    private fun togglePcTermPanel() {
        var panel = pcTermPanel
        if (panel == null) {
            panel = buildPcTermPanel()
            pcTermPanel = panel
            // Owner order 2026-12-13: FULL PAGE overlay on root —
            // header/logo/icons hide underneath the terminal;
            // closing it brings the full chat interface back.
            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            root.addView(panel, lp)
        }
        if (pcTermOpen) {
            pcTermOpen = false
            pcTermPolling = false
            pcTermGen++
            pcTermStashCurrent()
            val p = panel
            p.animate().cancel()
            p.animate().translationY(NovaUi.dp(this, 900).toFloat()).setDuration(220)
                .withEndAction { if (!pcTermOpen) p.visibility = View.GONE }
        } else {
            pcTermOpen = true
            panel.animate().cancel()
            panel.visibility = View.VISIBLE
            panel.translationY = NovaUi.dp(this, 900).toFloat()
            panel.animate().translationY(0f).setDuration(260)
            appendPcTerm("[" + java.text.SimpleDateFormat("hh:mm:ss a", java.util.Locale.US).format(java.util.Date()) + "] connected — Mac Powers terminal\n")
            if (!pcTermStatusShown) {
                pcTermStatusShown = true
                val host = NovaPcTerminal.resolveHost(this)
                if (host.isEmpty()) {
                    pcTermPill?.text = "○ NOT CONNECTED"
                    pcTermPill?.setTextColor(android.graphics.Color.rgb(148, 163, 184))
                }
                appendPcTerm(if (host.isEmpty())
                    "Not linked to Powers (this Mac) yet — pair once and this terminal goes live.\n"
                else
                    "Powers terminal — live session on this Mac ($host). Type below and Run.\n")
            }
            startPcTermPoll()
        }
    }
    /** The mic's fallback glyph (only when the line icon ever
     *  fails to resolve): refreshVoiceBtn hides/shows it in
     *  lockstep with micIcon so the state text never rides
     *  BESIDE a visible glyph (panel minor, D2). */
    private var micGlyph: TextView? = null
    /** D10 bookkeeping: the thread sizes at the last render —
     *  the jump pill shows only when content GREW while he was
     *  scrolled up. */
    private var lastMsgCount = -1
    private var lastLiveCount = -1
    private var lastChatId = ""
    /** UI SCROLL-1: the IN-PLACE growth baselines at the last
     *  render — the streaming answer's length, the live feed's
     *  rendered-content length and the approval-card count.
     *  NovaChat.scrollDecision sees only message/episode
     *  COUNTS, so content growing INSIDE an existing surface
     *  (streamed characters, thinking text, a step's terminal
     *  lines) moves no counter; renderChat diffs these and
     *  chatFollowAction follows that growth when following. */
    private var lastStreamLen = -1
    private var lastLiveContentLen = -1
    private var lastGateCount = -1
    // vc73 Amendment 9 (owner order 2026-11-18 04:52 EST):
    // the work panel's auto-open gate fields (FIX-C/FIX-G)
    // and the preview panel's last-offered-file key (FIX-C
    // G4-B4) that stood here are DELETED with the right-side
    // panels — no panel opens, so no gate or offer state
    // remains to keep.
    @Volatile private var pendingRefused: JSONArray? = null

    /** This face's NovaEvents listener — removed in onDestroy. */
    private var faceEventsListener: ((String, Array<out Any?>) -> Unit)? = null
    private var newMsgPill: TextView? = null
    private var chatWasAtBottom = true

    /** vc85 SCROLL FIX (owner device report 2026-11-18 10:01
     *  EST — "it doesn't automatically scroll down when the
     *  message finishes"), carried onto the Stage B surface
     *  (scrollfix lane, 2026-11-22): a decided-but-unapplied
     *  "bottom" intent. Its vc85 reason stands — a turn's
     *  settle fires several renders back to back, and the
     *  first can consume the growth baselines the next would
     *  decide from — but what it survives is no longer a
     *  destroyed ScrollView: on the RecyclerView surface the
     *  intent simply stands until a reconcile applies it
     *  (pinChatToBottom's delta pin), and the render
     *  that applies it clears it. It never fires for a
     *  non-following reader (his scroll-up wins at once).
     *  An ENTRY (cold open, chat switch, tab return —
     *  chatEntryPending) resolves "bottom" through the same
     *  path (vc88 Changes 19+20), and the send door sets it
     *  too (vc94 Order 7: sending takes the thread to the
     *  bottom, even from mid-read). */
    private var pendingBottom = false

    /** vc88 Changes 19+20 (owner defect reports 2026-11-18
     *  15:05 + 15:06 EST, v15.5.0): the ENTRY anchor for a
     *  tab return to the SAME chat. A cold open and a chat
     *  switch already read as chatChangedNow in renderChat
     *  (lastChatId differs), but returning from another tab
     *  to the same chat changes no chat id — show("chat")
     *  sets this when the outgoing screen was not chat, and
     *  renderChat consumes it into chatEntryNow, so EVERY
     *  entry path lands on the newest message at the end. */
    private var chatEntryPending = false

    /* Scrollfix lane (Stage B, 2026-11-22): vc88 Change 19's
     * scrollLayoutPending and vc89 Change 7's
     * lastTruthfulScrollY stood here. Both existed only to
     * survive the destroy-rebuild surface — a fresh ScrollView
     * is born at scrollY 0 and its samples lie until layout.
     * The RecyclerView surface is never destroyed by a render,
     * so there is no lying sample to guard against: the
     * follow flag is maintained from the standing view's own
     * scroll dispatches, and a reader's anchor is the
     * LayoutManager's, not a Y this class re-applies. The
     * fields retire with the surface they guarded. */
    private var replyChip: TextView? = null






    @Volatile private var pendingAttachment: JSONObject? = null

    /** A pick is still being read on the load thread: Send must
     *  wait for it rather than sending bare and arming the file
     *  onto the owner's NEXT message. */
    @Volatile private var attachLoading = false

    /** Attach-fix lane (2026-11-26): the staging generation.
     *  Every clear of the staging area (un-attach, send) bumps
     *  it; a load that completes against an older generation
     *  stages nothing — a file he removed mid-load cannot
     *  re-stage itself behind his back. */
    @Volatile private var attachStageGen = 0

    var screen: String = "chat"
    // Combine 163: entered through the Powers Settings door —
    // Back from the Settings index returns to Powers (finish),
    // never lands on the old chat layout.
    private var settingsDoorFromPowers = false
        private set
    /** vc93 (A3-30 companion): the screen show() is navigating
     *  AWAY from, recorded at the landing assignment below —
     *  pages that need fresh-entry truth (the Connectors
     *  catalogue's search reset) read this, because by the
     *  time their route branch runs, [screen] already holds
     *  the NEW screen. Overlay-internal re-renders return
     *  before the assignment and never touch it. */
    var navFromScreen: String = ""
        private set
    var screenArg: String = ""

    /** vc80 (Settings restore): the current Settings category
     *  key while the category-page route is showing ("" on
     *  every other screen). Set in show() alongside screenArg,
     *  which remains the back stack's arg of record. */
    var settingsPageKey: String = ""

    /** The last furniture-tab screen showing before the left
     *  panel ("chats") opened — the panel's current-tab
     *  highlight reads it (fence F-K item 4, landed by W-HER2).
     *  Updated in show() only, and only from a real tab screen,
     *  so non-tab screens never masquerade as the current tab. */
    var lastTabScreen: String = "chat"

    /** vc117: text shared in from another app (ACTION_SEND),
     *  taken off the cold-start intent in onCreate and held
     *  here until the signed-in face exists — see
     *  [takeSharedText] / [deliverPendingSharedText]. */
    private var pendingSharedText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NovaOpenCodeConsole.loadCached(this)
        modelDropProvider = when (NovaBrains.pick().first) {
            "google" -> "google"
            "opencode" -> "opencode"
            else -> "openrouter"
        }
        NovaLocation.startTracking(this)
        // Camera apps can push Nova out of memory while they own
        // the capture UI. Keep the output URI so the returning
        // result still stages the full-size photo after recreation.
        pendingCameraUri = savedInstanceState?.getString("nova.camera.uri")?.let {
            try { Uri.parse(it) } catch (e: Exception) { null }
        }
        pendingCameraName = savedInstanceState?.getString("nova.camera.name") ?: ""
        current = this
        theme = NovaTheme.of(this)
        // vc73 Amendment 12: the System appearance leg is REMOVED
        // with the fixed-dark sweep — no night-mode flag is read,
        // because no appearance pick exists to resolve.
        NovaChat.appCtx = applicationContext
        // BUILD 31 §ROOM-MUTE: install the room floor's
        // mute read — the gate at NovaGroupChat's landing
        // doors reads the room's own record (settings,
        // "groupRoom.v1") live at every landing, so a
        // toggle in the room takes effect at once.
        NovaGroupChat.muteProvider = {
            try {
                NovaGroupChat.mutedSpeakers(NovaStore.settings())
            } catch (e: Exception) {
                emptySet()
            }
        }

        // vc117: a cold start through the share sheet carries
        // its text on this intent — take it off now (the extra
        // clears as it is read, so it can never send twice) and
        // hold it for the signed-in face: before the account
        // gate there is no store to send into, so delivery
        // waits for buildFace (deliverPendingSharedText).
        pendingSharedText = takeSharedText(intent)

        // THE ACCOUNT GATE (F-L + F-M, 2026-11-16): before any
        // store loads and before any face exists. Signed out —
        // the login surface (account picker / sign-in / create)
        // is the activity's ONLY content: no chat, no tabs, no
        // drawer, no her page are built behind it. The signed-in
        // session persists in the encrypted account registry
        // (NovaAccounts), so a signed-in owner opens straight in.
        NovaAccounts.init(applicationContext)
        if (NovaAccounts.gate() != NovaLoginLogic.Gate.UNLOCKED) {
            // Safety net (W-SEAL): every face door to the gate
            // already reseals in returnToAccountGate(), and this
            // call is idempotent — but any path that ever lands
            // here unresealed lands SEALED (signed out: no link
            // state, no live surfaces, no reminder pointer).
            NovaReseal.onAccountChanged("", filesDir)
            // vc93 A4-2: the signed-out gate follows the owner's
            // Appearance pick like every other surface (the
            // Settings page promises the pick "covers every
            // surface"). The vc73 fixed-dark pin that stood here
            // is superseded: the pick is resolved pre-gate by
            // resolveGateTheme() — from the device-level record
            // of the last applied mode, or the session account's
            // own store file read directly — and a System pick
            // resolves through NovaTheme.deviceNight() there.
            resolveGateTheme()
            // vc99: the gate face's system bars wear the
            // just-resolved mode ground like every face.
            applySystemBars()
            // The Firebase Google leg (F-N) rides the bridge's
            // loopback OAuth machinery, whose result returns as a
            // NovaEvents "google.code" event — so the bridge host
            // is initialised and its event fan-out wired BEFORE
            // the gate renders. This builds no face: the login
            // surface remains the activity's only content.
            NovaBridgeHost.init(this)
            if (NovaBridgeHost.eventsListener == null) {
                NovaBridgeHost.eventsListener = { e, a -> NovaEvents.dispatch(e, a) }
            }
            NovaLoginUi.show(this) { proceedSignedIn() }
            return
        }
        // vc92 Lane H (P-17, App lock): a signed-in session with
        // app lock ON for its account lands on the account gate
        // first — the account system's own PIN/biometric gate,
        // reused, no second PIN. The flag is read from disk here
        // because no account store has loaded yet at this point.
        if (NovaAppLock.enabled(filesDir, NovaAccounts.sessionId())) {
            // vc93 A4-2: the app-lock gate is a gate surface too —
            // it resolves the same Appearance pick (the session
            // account's store file is readable by id here).
            resolveGateTheme()
            applySystemBars()
            NovaLoginUi.show(this) { proceedSignedIn() }
            return
        }
        proceedSignedIn()
    }

    /** vc93 A4-2: the device-level record of the last applied
     *  Appearance mode (a flat {theme, chatAccent} JSON in
     *  filesDir, OUTSIDE every per-account partition). The
     *  per-account store is not loaded before the account
     *  gate, so the gate cannot read the pick from there;
     *  this record is written by persistDeviceTheme() at the
     *  one point the signed-in pick is applied
     *  (proceedSignedIn, after NovaTheme.applyFromStore) and
     *  read back by resolveGateTheme(). */
    private val gateThemeFileName = "nova_gate_theme.json"

    /** Read a store file's "settings" object straight off disk
     *  (pre-store-load): the file at [f], or null when it is
     *  absent or unreadable. */
    private fun gateSettingsFromFile(f: java.io.File): JSONObject? {
        if (!f.exists()) return null
        return try {
            JSONObject(f.readText(Charsets.UTF_8)).optJSONObject("settings")
        } catch (e: Exception) {
            null
        }
    }

    /**
     * vc93 A4-2: resolve NovaTheme for a GATE surface (signed-out
     * gate, app-lock gate) from the device-readable pick, in
     * this order: (1) the device-level last-applied record
     * ([gateThemeFileName]); (2) the session account's own
     * partitioned store file, read directly by id; (3) the
     * legacy (pre-account) store file. "light"/"white" render
     * Light, "system" resolves through NovaTheme.deviceNight()
     * (the same seam applyFromStore uses), and no readable pick
     * falls back to the settings default of record, Dark
     * (NovaStore.settingsDefaults) — never a gate-only override.
     */
    private fun resolveGateTheme() {
        var pick = ""
        var accent: String? = null
        val sources = ArrayList<JSONObject?>()
        try {
            val df = java.io.File(filesDir, gateThemeFileName)
            if (df.exists()) {
                sources.add(
                    try {
                        JSONObject(df.readText(Charsets.UTF_8))
                    } catch (e: Exception) {
                        null
                    }
                )
            }
        } catch (e: Exception) {
        }
        try {
            val id = NovaAccounts.sessionId()
            if (id.isNotEmpty()) sources.add(gateSettingsFromFile(NovaStore.accountFile(filesDir, id)))
        } catch (e: Exception) {
        }
        try {
            sources.add(gateSettingsFromFile(NovaStore.storeFile(this)))
        } catch (e: Exception) {
        }
        for (s in sources) {
            if (s == null) continue
            val t = s.optString("theme", "")
            if (t.isNotEmpty()) {
                pick = t
                accent = s.optString("chatAccent", "")
                break
            }
        }
        NovaTheme.dark = when (pick) {
            "light", "white" -> false
            "system" -> NovaTheme.deviceNight()
            else -> true
        }
        if (accent != null) NovaTheme.chatAccentPick = accent
    }

    /** vc93 A4-2: persist the just-applied signed-in pick at
     *  device level, so a later gate (sign-out, app lock) can
     *  read it pre-store-load. Called from proceedSignedIn
     *  immediately after NovaTheme.applyFromStore(). */
    private fun persistDeviceTheme() {
        try {
            val o = JSONObject()
                .put("theme", NovaStore.settings().optString("theme", "dark"))
                .put("chatAccent", NovaStore.settings().optString("chatAccent", ""))
            java.io.File(filesDir, gateThemeFileName).writeText(o.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    /** vc99 (platform-leakage fix): the SYSTEM bars wear the
     *  mode ground too — until now no statusBarColor /
     *  navigationBarColor was set anywhere, so the bars kept
     *  the platform theme's defaults in both modes while every
     *  in-app surface followed the pick. Both bars take
     *  NovaTheme.bg(); the light-bar appearance flags follow
     *  the resolved mode (set in Light, cleared in Dark; the
     *  navigation flag exists only from API 27). The flags are
     *  read-modify-written off the decor view's current
     *  visibility, so any flag another seam set survives.
     *  Called from every face-build path: the gate faces in
     *  onCreate / the proceedSignedIn gate leg (after the gate
     *  theme resolves) and buildFace (after applyFromStore). */
    private fun applySystemBars() {
        try {
            window.statusBarColor = NovaTheme.bg()
            window.navigationBarColor = NovaTheme.bg()
            var lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= 27) {
                lightFlags = lightFlags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            val vis = window.decorView.systemUiVisibility
            window.decorView.systemUiVisibility =
                if (NovaTheme.dark) vis and lightFlags.inv() else vis or lightFlags
        } catch (e: Exception) {
        }
    }

    /**
     * The signed-in entry: load ONLY the signed-in account's
     * partitioned store, then build the face exactly as before.
     * Account creation adopted the lineage legacy store into
     * the first account's partition inside
     * NovaAccounts.createAccount — before this load — so the
     * primary migration leg (the store file itself, carried by
     * the over-install) is already honoured. NovaMigration's
     * per-account entry (runForAccountIfNeeded) runs the one-time
     * EB cleanup and hands back through its callback. (vc92,
     * owner fix-everything order 2026-11-19 + audit D-6: the
     * WebView localStorage fallback leg and runIfNeeded are
     * DELETED — their page asset was removed in vc73, so the leg
     * could never fire.)
     */
    private fun proceedSignedIn() {
        val id = NovaAccounts.sessionId()
        if (id.isEmpty()) {
            // vc99: this gate leg builds a gate face too — its
            // bars wear the current resolved mode (this leg
            // resolves no pick of its own, as before).
            applySystemBars()
            NovaLoginUi.show(this) { proceedSignedIn() }
            return
        }
        theme = NovaTheme.of(this)
        // UI P-7 class (added site, W-CALLSTEP census): the
        // splash "Nova" wordmark was serif — Muse titles are
        // sans. Same 22sp size and ink token, sans bold.
        val splash = NovaUi.text(this, "Nova", 22f, theme.text, bold = true)
        splash.gravity = Gravity.CENTER
        setContentView(splash)
        // Migration entry, per account: runs the one-time EB
        // cleanup inside NovaMigration.runForAccountIfNeeded and
        // continues in its callback, before this account's store
        // is loaded. The primary leg (the store file itself) is
        // honoured by adoption at account creation, exactly as
        // before. (vc92 + audit D-6: the WebView fallback leg that
        // once stood behind this call is deleted — see
        // NovaMigration's header.)
        NovaMigration.runForAccountIfNeeded(this, id) {
            NovaStore.initForAccount(filesDir, id)
            // Durable-job recovery: after the account's store is
            // loaded, reconcile jobs left RUNNING by process death.
            // This marks them INTERRUPTED for review; it never replays
            // uncertain side effects.
            reconcileJobsOnceForProcess(id)
            // vc118-A (Track C §7.2): seed userName from the
            // account registry's name — the login captured it
            // and, until now, nothing copied it. The seam
            // seeds only while userName is empty and never
            // overwrites, so this runs on every signed-in
            // start until a name stands — an account created
            // before vc118 seeds on its first vc118 start.
            // The seeded fact rides to first run's greeting
            // at the maybeRun call below.
            val nameSeeded = NovaFirstRun.seedUserName(
                NovaStore.settings(),
                NovaAccounts.sessionAccount()?.optString("name", "") ?: ""
            )
            if (nameSeeded) NovaStore.saveNow()
            // vc137 (fallback audit #13; rule sweep §6.3):
            // the ERNIE start's provenance migration — a
            // provider value inherited from an old build's
            // seed (never picked, never provenanced) moves
            // to the chartered start; a pick the owner made
            // is never overwritten. Idempotent; runs until
            // the provenance flag stands.
            val startMigrated = NovaBrains.migrateInheritedProviderStart(NovaStore.settings())
            if (startMigrated) NovaStore.saveNow()
            try { NovaSelfHeal.preUpdateGuard(applicationContext) } catch (e: Exception) { NovaLog.w("NovaMainActivity:678", e) }
            // DEFECT 9 (build 65 freeze, 2026-11-23): her update
            // road's reconcile — at the first start under a new
            // versionCode this is where a staged update's install
            // becomes KNOWN: the staged file is deleted and the
            // road-proof done-marker is filled (verify time, never
            // pre-marked). Runs beside the update guard, before the
            // umbrella pass.
            try { NovaUpdate.reconcileOnStart(applicationContext) } catch (e: Exception) { NovaLog.w("NovaMainActivity:update-reconcile", e) }
            // vc137 (fallback audit §U): the umbrella install
            // pass — payload → source → indexes → blueprint
            // re-register — on a background thread at every
            // signed-in start, immediately after the update
            // guard, so an upgraded phone installs what this
            // build carries before the witnesses read the
            // state (the legs are marker-gated; a current
            // phone pays one marker read per leg).
            try {
                val umbrellaCtx = applicationContext
                Thread { NovaSelfHeal.runUmbrellaInstallPass(umbrellaCtx) }.start()
            } catch (e: Exception) { NovaLog.w("NovaMainActivity:umbrella", e) }
            // vc73: journal the one-time EB cleanup's result
            // (the cleanup itself ran inside the migration call
            // above; see NovaEbCleanup).
            NovaEbCleanup.journalIfPending()
            // vc107: the one-time terminal-panel retirement
            // migration — the account store is loaded here, so
            // the panel's stored record is preserved into the
            // archive, its cwd re-rooted into the inside
            // Linux, and the dead Termux state cleared,
            // exactly once (NovaVc107Migration; its done
            // marker is a settings key, so later starts are
            // no-ops).
            NovaVc107Migration.runIfNeeded(this)
            // vc130: the one-time saved-pick migration — a
            // pick naming one of the three removed providers
            // is re-pointed to the Nova router, exactly once
            // (NovaVc130Migration; its done marker is a
            // settings key, so later starts are no-ops).
            NovaVc130Migration.runIfNeeded()
            // vc84: the learning loop's startup scan — re-index
            // her learned skills from their folders, so a store
            // rebuilt from files alone still knows them. Guarded,
            // off the UI thread; degrades silently until the
            // store is readable.
            try {
                NovaSkillsStore.noteCtx(applicationContext)
                Thread {
                    try {
                        NovaSkillsStore.startupScan()
                    } catch (e: Exception) {
                    }
                }.start()
            } catch (e: Exception) {
            }
            // THE RE-SEAL (W-SEAL): the new account's store is
            // now the loaded one — bind every in-process surface
            // to it (link ledgers re-hydrate from THIS partition
            // in buildFace, live steps/pill/monitor start empty,
            // the stream resumes against THIS account's secret)
            // before the face builds.
            NovaReseal.onAccountChanged(id, filesDir)
            // vc225 (build 34, LEG 3): the tool registry's
            // builtins register once the account store is
            // loaded — the validated read/capture adapters
            // exposed through the engines registry action.
            // Registration only records the tools; nothing
            // runs until a dispatch asks.
            NovaToolRegistry.registerBuiltins()
            // APPEARANCE (panel seat-1 Blocker B1 fix): the signed-in
            // account's stored theme pick is applied now that ITS
            // store is the loaded one, before any face builds.
            // (applyFromStore had no call site in any shipped build
            // through vc56 — the Appearance pick drove nothing.)
            // No pick → LIGHT (fence F-Z).
            NovaTheme.applyFromStore()
            // vc93 A4-2: record the applied mode at device level
            // so the signed-out / app-lock gates can resolve the
            // same pick before any account store loads.
            persistDeviceTheme()
            // SELF-HEAL STARTUP (W-SELFHEAL seam, close-selfheal.md
            // §5.2): arm the crash recorder, the immediate heal pass
            // and the periodic thread, scoped to the just-loaded
            // account partition — after the store load + reseal,
            // before the face builds. No surface of any kind.
            NovaSelfHeal.start(applicationContext)
            try { NovaSelfHeal.runManagementPass(filesDir) } catch (e: Exception) { NovaLog.w("NovaMainActivity:722", e) }
            // Memory build 52 (owner's MEMORY LAW, 2026-11-22
            // 18:46 EST): the vc97/vc98 chat-summary startup
            // pass is GONE from startup. It wrote memories from
            // settled chats automatically (and retired their
            // transcripts) — the law stops automatic saving
            // whole, so nothing converts or files a chat at
            // startup. NovaChatSummaries' machinery stands as a
            // library with no production caller; a chat is
            // summarised into memory only on his word, through
            // the cabinet filing door.
            // vc116 (the cabinet): the startup thread that
            // remains is the LABEL backfill only — it decorates
            // records that already exist and writes no
            // memories (NovaCabinetFiling.runStartupPass, labels
            // half); bounded per pass, decoration discipline.
            Thread { try { NovaCabinetFiling.runStartupPass(applicationContext, NovaStore.store(), NovaCabinetFiling.BrainFilingProvider(applicationContext)) } catch (e: Exception) { NovaLog.w("NovaMainActivity:chat-filing", e) } }.start()
            // The vault (owner, 2026-11-22 — her memory's
            // home): the migration + reconcile pass rides on
            // its own thread beside the filing pass — a
            // one-time migration the first start after the
            // update, the two-way reconcile every start
            // after. Fail-open: a vault failure never breaks
            // startup and never touches the store behaviour.
            // THE CABINET BUILD: the cabinet's own startup
            // pass rides its own thread beside the vault's —
            // the one-time migration of every existing store
            // into the one cabinet index the first start after
            // the update, the seed + frame tick + index
            // rebuild every start after. Fail-open like the
            // vault's: a cabinet failure never breaks startup.
            Thread { try { NovaCabinetHome.startupSync() } catch (e: Exception) { NovaLog.w("NovaMainActivity:cabinet", e) } }.start()
            Thread { try { NovaMemoryVault.startupSync() } catch (e: Exception) { NovaLog.w("NovaMainActivity:vault", e) }
                // Memory build 52 (memorize-what-she-carries,
                // owner 2026-11-22 19:12 EST): after the vault
                // sync, the carried-source census is distilled
                // into her memory — she knows what she carries
                // without searching files that may not be there.
                try { NovaMemoryVault.ingestCarried(applicationContext) } catch (e: Exception) { NovaLog.w("NovaMainActivity:ingest", e) }
                // Vault completeness (owner, 2026-11-23): her
                // whole library files into the vault behind
                // the census — documents, framework, skills,
                // Linux tools with their dependencies,
                // languages, layout, the code wing — one node
                // per piece, his edits standing over re-ingest.
                try { NovaVaultLibrary.ingest(applicationContext) } catch (e: Exception) { NovaLog.w("NovaMainActivity:library", e) }
                // The phone wing + the snapshot rule (owner,
                // 2026-11-23): at first integration on this
                // phone she automatically snapshots the
                // phone-as-subject fact set into the vault;
                // later starts refresh on change and cull the
                // no-change captures (the learning law).
                try { NovaVaultPhone.onStartup(applicationContext) } catch (e: Exception) { NovaLog.w("NovaMainActivity:phonewing", e) }
                }.start()
            // LEARN (build 65 freeze): the knowledge packs'
            // startup seed rides its own thread beside the
            // vault's — the four named packs stand and the
            // Computer Science pointers file, idempotently.
            Thread { try { NovaLearn.startupSeed() } catch (e: Exception) { NovaLog.w("NovaMainActivity:learn", e) } }.start()
            // FIRST RUN (vc80, charter items 3+15): the store is
            // loaded and resealed and the face is not yet built —
            // Nova drives her own setup from here (NovaFirstRun
            // keeps its state in this account's settings and
            // resumes across process death until every door is
            // done or skipped).
            NovaFirstRun.maybeRun(this, nameSeeded)
            buildFace()
            consumePowersSettingsDoor()
            // Defect-fix lane (defect 4): the face's first
            // composer wears the active chat's stored draft.
            restoreComposerDraft()
        }
    }

    /**
     * Sign out / switch door for the face (panel identity row,
     * Her page): the session clears in the registry, the PC
     * link stream drops (it was authenticated as the outgoing
     * account), the current account's store is saved, and the
     * activity restarts onto the gate — the account picker, or
     * the target account's sign-in when a switch is pending.
     * The target account's own gate is demanded there; this
     * door never carries a session across accounts.
     */
    /** Combine 163 (owner: same exact NovaPhone settings in
     *  Powers Settings): the Powers pane's exact settings rows
     *  open THIS activity's exact native settings pages through
     *  NovaPhoneSettingsActivity with extra novaSettingsKey.
     *  Same pages, same values, same writes as NovaPhone. */
    fun consumePowersSettingsDoor() {
        val key = intent?.getStringExtra("novaSettingsKey") ?: return
        intent.removeExtra("novaSettingsKey")
        settingsDoorFromPowers = true
        show("settings")
        if (key.isNotEmpty() && key != "index") show("setpage", key)
    }

    fun returnToAccountGate(freshReset: Boolean = false) {
        // THE RE-SEAL (W-SEAL), leaving leg: suspend + drop the
        // link stream (it was authenticated as the outgoing
        // account), deny outstanding gate asks, settle open
        // automation runs into the outgoing account's own
        // store, and drop every live in-process surface (link
        // ledgers, steps, pill, monitor) — all BEFORE the final
        // save below, so the outgoing account's file is flushed
        // whole and the cleared in-memory state is persisted
        // nowhere. The reminder pointer is deleted here: while
        // signed out, no account's reminders fire.
        if (freshReset) {
            // Fresh account (owner 2026-12-14): explicit logout wipes
            // this account's chats/drafts/exports on the phone and
            // tells the PC to archive its session state — a new
            // account starts clean on both sides. App-lock gating
            // calls this door with freshReset=false, wiping nothing.
            try { NovaLink.sendPcJob("[ctrl] account-reset", "") { } } catch (e: Exception) { }
            try { NovaChat.freshResetChats() } catch (e: Exception) { }
            try { java.io.File(filesDir, "exports").deleteRecursively() } catch (e: Exception) { }
        }
        NovaReseal.onAccountChanged("", filesDir)
        NovaStore.saveNow()
        NovaAccounts.signOut()
        recreate()
    }

    private fun buildFace() {
        theme = NovaTheme.of(this)
        // vc99: the signed-in face's system bars wear the mode
        // ground (applyFromStore ran in proceedSignedIn before
        // this build, so the bars match the face being built).
        applySystemBars()
        NovaBridgeHost.init(this)
        NovaChat.appCtx = applicationContext
        // vc73 (owner orders 2026-11-18): the PC-remote stack
        // (link executor/hydration, the link event bus) is
        // removed — there is no PC side to wire. The emergency
        // builder's background preparation thread is likewise
        // gone with the builder.
        NovaBrains.onBrainNote = { NovaChat.surfaceNote(it) }
        // Face-open housekeeping (chat workstream hooks): advance
        // recurring reminders and wire the real streaming leg
        // into the chat. (vc73: the emergency-builder prep check
        // is gone with the builder.)
        // Off the UI thread: rescheduling reads the store and
        // the tracked items, and a long list must never hang
        // the face opening.
        Thread {
            try {
                // vc83 item 2: her calendar's pings roll FIRST
                // — a ping that fired while the face was closed
                // is re-pointed at its event's next occurrence
                // before the general pass reads the tracked
                // list, so no stale one-shot ping is re-armed
                // or misread as missed.
                NovaCalendarDoor.rescheduleCalendarReminders()
                NovaChat.rescheduleOpenReminders()
                // vc83 items 3+4: due-date reminder plans are
                // synced (quiet, idempotent), then the
                // follow-up drain tells him in-thread about
                // any reminder that fired or was delivered
                // in-app since he last looked.
                NovaChat.syncPlannedReminders()
                NovaChat.surfaceReminderFollowUps()
                // PRESENCE (build 65 freeze, 2026-11-23):
                // opening her face is interaction — the quiet
                // stretch restarts here, the next evaluation
                // re-arms, and a waiting check-in lands in the
                // thread.
                try {
                    NovaPresence.touchInteraction(this@NovaMainActivity)
                    NovaPresence.deliverPending()
                } catch (e: Exception) { }
                // BUILD 94: opening her face re-arms the
                // rollback auto-save's one alarm from its
                // standing rule (the presence discipline —
                // owner interaction keeps the schedule true
                // across restarts).
                try {
                    NovaRollbackAutoSave.armNext(this@NovaMainActivity)
                } catch (e: Exception) { }
            } catch (e: Exception) {
                NovaJournal.write("reminders", "reschedule", "face-open reschedule failed: ${e.message}")
            }
        }.start()
        NovaChat.streamCall = { system, msgs, tools, sink -> NovaBrains.sendStreaming(system, msgs, tools, sink) }
        NovaChat.onLiveReplyChanged = { runOnUiThread { if (screen == "chat") scheduleChatRender(tailFirst = true) } }
        // Defect-fix lane (defect 6, 2026-11-22): the composer
        // state callback — fired by NovaChat AFTER every claim /
        // settle transition; answered here with a DIRECT composer
        // refresh (never a thread render), so the button's mode
        // is re-derived from the post-transition state on every
        // exit path: finished, stopped, errored, stale, halted.
        NovaChat.onComposerStateChanged = {
            runOnUiThread {
                refreshComposerActions()
                // vc218 §DIFF-BAR-CLEAR: the files pill refreshes
                // on the same claim/settle transitions as the
                // composer — its clear is part of the settle,
                // never a side effect of the next chat render
                // (the shipped defect's second half: the pill's
                // only driver was renderChat).
                refreshFilesPill()
            }
        }
        NovaChat.onVoiceStateChanged = { runOnUiThread { refreshVoiceBtn() } }
        NovaBrains.onPickChanged = { _, _ ->
            runOnUiThread {
                if (::modelBtn.isInitialized) {
                    val labels = seatBarLabels()
                    modelBtn.text = labels.second
                    modelBtn.contentDescription = labels.first
                }
            }
        }
        // vc110: the composer-bar label follows the model
        // actually serving the turn (owner amendment,
        // 2026-11-19 22:54 EST) — re-labelled the same way as
        // a pick change whenever the serving model changes.
        NovaBrains.onServingChanged = {
            runOnUiThread {
                if (::modelBtn.isInitialized) {
                    val labels = seatBarLabels()
                    modelBtn.text = labels.second
                    modelBtn.contentDescription = labels.first
                }
            }
        }
        NovaBridgeHost.eventsListener = { e, a -> NovaEvents.dispatch(e, a) }
        // Kept in a field and removed in onDestroy: NovaEvents
        // is process-static, so an unremoved listener would
        // accumulate one dead Activity (and its composer) per
        // recreation, forever.
        val dictationListener: (String, Array<out Any?>) -> Unit = { event, args ->
            if (event == "dictation") {
                val text = args.getOrNull(0) as? String ?: ""
                runOnUiThread { landDictationText(text) }
            }
            if (event == "dictation.hearCaptured") {
                // Defect-fix lane (defect 8 pull-forward): her
                // Whisper ear's recorder hit its cap and stopped
                // itself — transcribe what it caught, exactly as
                // a second tap would. A stale event (the tap
                // already stopped it) is ignored.
                val path = args.getOrNull(0) as? String ?: ""
                runOnUiThread {
                    if (hearRecording && path.isNotEmpty()) {
                        hearRecording = false
                        transcribeHearClip(path)
                    }
                }
            }
            if (event == "dictation.error") {
                // A failed dictation is said out loud in chat —
                // never a dead button. The bridge's message is
                // already plain words (defect 8: no raw
                // recognizer code ever rides this event).
                // Defect-fix lane (defect 8(c), 2026-11-22): a
                // dictation failure leaves the composer EXACTLY
                // at rest — the draft is never touched on the
                // error road, and the composer/voice state is
                // repainted from its truth here, so the mic is
                // present and the bar is idle (the defect 6
                // restore discipline, applied to this exit too).
                val msg = args.getOrNull(0) as? String ?: "dictation failed"
                runOnUiThread {
                    NovaChat.surfaceNote("Dictation did not work: $msg")
                    refreshVoiceBtn()
                    refreshComposerActions()
                }
            }
        }
        faceEventsListener = dictationListener
        NovaEvents.listeners.add(dictationListener)
        // Self-drive build: the live face for the executor's
        // tab door (see faceActivity).
        faceRef = java.lang.ref.WeakReference(this)
        NovaAutoRun.videoReader = { req -> NovaVideo.read(req) }
        // vc73: NovaMonitor, the embedded tunnel and the link
        // stream are removed with the PC-remote stack — nothing
        // to initialise or restore here.
        MainActivity.requestAllPermissions(this)

        root = FrameLayout(this)
        // vc61 H2: the face ground is the deep-space gradient
        // vc62 J5: the face ground is FLAT — the spec's solid
        // bg (#FFFFFF light / #1E1E1E dark, NovaTheme.bg). The
        // vc61 gradient ground is struck; the chat host is
        // transparent over the flat colour, and the bare tab
        // bar shows it through too. G7 stands: chatHost still
        // enters root at index 0 below, the header still
        // floats over it.
        root.setBackgroundColor(NovaTheme.bg())
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        faceColumn = column

        // Top bar — the approved fix face (owner, 2026-11-16
        // 08:32 EST): the two-lines button floats left in its
        // white circle; the call button is a white pill holding
        // the phone alone, right. The centre belongs to the
        // logo header overlay (her mark alone, fully visible,
        // nothing beneath it at all — vc59 F1, vc60 G3; the
        // capsule that carried her name here is gone) — the
        // bar's own title stands down on the chat and serves
        // the other screens. The old title group (tile + serif + chevron)
        // and the header pencil are gone: new chat lives in the
        // drawer and on the panel's bottom row.
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(NovaUi.dp(this, 16), NovaUi.dp(this, 8), NovaUi.dp(this, 16), NovaUi.dp(this, 8))
        topBar = top
        // vc131: the bar's three zones — equal weight-1 side
        // zones around a WRAP_CONTENT centre, so the centre
        // zone's centre is the screen's centre at all times:
        // her mark cannot shift when the Review icon appears
        // or the readout's digits change width. The zones
        // change the clusters' parenting only — contents,
        // order and hit geometry are unchanged.
        val leftZone = LinearLayout(this)
        leftZone.orientation = LinearLayout.HORIZONTAL
        leftZone.gravity = Gravity.CENTER_VERTICAL
        val rightZone = LinearLayout(this)
        rightZone.orientation = LinearLayout.HORIZONTAL
        rightZone.gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
        // vc213 §MENU (owner order 2026-12-01 10:01 EST:
        // "The 3 line on the top right needs to go cus it
        // double was to open i just want one way which is
        // me side of me pull it"): the three-line panel
        // button that stood here — the dots-and-lines glyph
        // (ic_panel_dots_lines, with the \u2630 fallback),
        // contentDescription "Toggle left panel", whose tap
        // toggled the left dock on chat and opened the
        // slide-over panel on every other screen — is
        // REMOVED. It was the duplicate door: the panel
        // itself stands whole, and his side pull (the
        // rightward swipe on the chat face, vc205 —
        // NovaPanelLogic.panelOpenSwipe firing openPanel)
        // is now the ONE way in. The button opened nothing
        // else — its single listener did panel work only —
        // so nothing else comes down with it. (In the
        // source the button stood at the header's left; it
        // is the only three-line panel opener in her
        // screens.) The ic_panel_dots_lines drawable stays
        // in res — an unreferenced asset, no function.
        val hdrInk = theme.text
        // vc60 G5 (owner order 2026-11-16 11:38 EST): the BACK
        // button — every tab page and sub-page carries one at
        // top-left. Same slot and geometry as the menu button
        // (surface disc, 3dp elevation, 8dp padding, 22dp
        // glyph) with the new chevron-left drawable; show()
        // drives its visibility through NovaFaceLogic
        // .backVisible (never on chat/chats/her), and its tap
        // and the system Back key share goBack().
        val back = LinearLayout(this)
        back.orientation = LinearLayout.HORIZONTAL
        back.gravity = Gravity.CENTER
        // V14: the back chevron wears the same small filled
        // family as the header's other circles (30dp).
        back.background = NovaUi.flatCircle(this, NovaTheme.inputBg(), NovaTheme.hairline())
        back.elevation = 0f
        val backIcon = NovaUi.lineIcon(this, "ic_line_chevron_left", 15, hdrInk)
        if (backIcon != null) back.addView(backIcon) else back.addView(NovaUi.text(this, "‹", 15f, hdrInk))
        back.contentDescription = "Back"
        // vc93 A2-6: 48dp HIT container with the 32dp visual
        // (its filled circle) centred inside — the circle keeps
        // its shipped size; only the touch target grows. The
        // listener and description live on the container (the
        // visual child is not clickable, so taps on it land on
        // the container); the field follows the container so
        // show()'s visibility writes hit the whole target. The
        // GONE start the visual used to carry now lives on the
        // container (show() drives the field from here on).
        val backHit = LinearLayout(this)
        backHit.orientation = LinearLayout.HORIZONTAL
        backHit.gravity = Gravity.CENTER
        backHit.visibility = View.GONE
        backHit.addView(back, LinearLayout.LayoutParams(NovaUi.dp(this, 32), NovaUi.dp(this, 32)))
        backHit.contentDescription = "Back"
        NovaUi.pressClean(backHit)
        backHit.setOnClickListener { goBack() }
        backBtn = backHit
        leftZone.addView(backHit, LinearLayout.LayoutParams(NovaUi.dp(this, 48), NovaUi.dp(this, 48)))
        // Owner order 2026-12-13: plain 3-line icon, top-left,
        // slides the LEFT chats panel out (swipe also opens it).
        val leftIcon = NovaUi.text(this, "☰", 20f, android.graphics.Color.rgb(201, 209, 218), bold = true)
        leftIcon.contentDescription = "Chats panel"
        leftIcon.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 12), NovaUi.dp(this, 10), NovaUi.dp(this, 12))
        NovaUi.pressClean(leftIcon)
        leftIcon.setOnClickListener { openPanel() }
        leftZone.addView(leftIcon)
        leftPanelIcon = leftIcon
        top.addView(leftZone, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Centre: the bar's title — plain, centred; hidden on
        // the chat where the logo header carries the status.
        // UI K-1: title and logo share ONE weight-1 centre
        // frame — the title centred as text, the logo (added
        // at the logo site below) centred as a 68dp child —
        // so the logo is a child of the top bar itself, in
        // the normal flow, and the bar's height grows to fit
        // it on chat. show() stands the title down (INVISIBLE)
        // on chat exactly as before; tickChrome drives the
        // logo's visibility in the same container.
        // DP-17: the title is "Nova" at 19sp/700; show() stands
        // it down (INVISIBLE) on chat, where the floating N
        // (DP-18) carries the face instead. The logo NO LONGER
        // lives in this centre frame — it floats over the chat
        // (see the floating-logo site in buildFace).
        topTitle = NovaUi.text(this, "Nova", 19f, theme.text, bold = true)
        topTitle.gravity = Gravity.CENTER
        val centre = FrameLayout(this)
        centre.addView(topTitle, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // vc131: her mark in the bar — the owner's picked
        // colour artwork (nova-header-mark.png, the 256x256
        // ship form), drawn in a plain ImageView with
        // FIT_CENTER and NO background, tile or border (the
        // house treatment for her mark at every site). Title
        // and mark share the centre zone, mutually exclusive
        // by show(): the title off chat, the mark on chat —
        // never routed through the picture-size setting. The
        // mark is a child of the top bar itself, in the
        // column's normal flow, so the bar's height grows to
        // fit it on chat (68 + 8 + 8 = 84dp since vc215 — see
        // below) and messages start below the bar. FREEZE
        // RECONCILIATION (build 65): vc131's D-TAP (tap →
        // openHer) is superseded on this base by the owner's
        // later rider of 2026-11-21, which removed her page
        // and the logo tap with it — the mark is display
        // only, and no click listener is set on it here
        // either.
        // THE CABINET BUILD (owner, 2026-11-24) supersedes
        // the rider for this one surface: the logo is the
        // DOOR to the cabinet — the one place for everything
        // she keeps (her memory, her laws, her logs, what
        // she has learned, what she is holding). The tap
        // below opens the cabinet home.
        // vc215 §ICON (owner pick, settled 2026-12-01): HER
        // LOGO BIGGER — the mark's seat grows 52dp → 68dp, a
        // real visible enlargement; its centred position in
        // the bar and the wordmark stay true. The bar grows
        // with it (84dp on chat), and every seat derived from
        // the bar's bottom is re-derived in the same build:
        // the under-logo zone's seat (buildFace +
        // applyWindowInsetsToChrome: inset + 84 + the gap)
        // and the chat menu card's under-header seat.
        val headerMark = android.widget.ImageView(this)
        headerMark.setPadding(0, 0, 0, NovaUi.dp(this, 14))
        headerMark.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        headerMarkBitmap()?.let { headerMark.setImageBitmap(it) }
        headerMark.contentDescription = "Nova — her cabinet"
        headerMark.visibility = View.GONE
        val headerMarkLp = FrameLayout.LayoutParams(NovaUi.dp(this, 68), NovaUi.dp(this, 68))
        headerMarkLp.gravity = Gravity.CENTER
        centre.addView(headerMark, headerMarkLp)
        headerMarkImg = headerMark
        headerMark.setOnClickListener { show("setpage", "cabinet") }
        headerCentre = centre
        top.addView(centre, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Header-right: vc73 Amendment 9 (owner order
        // 2026-11-18 04:52 EST) REMOVES the right-panel summon
        // chip that stood here (vc66 F9's 32dp panel chip,
        // wired to the right dock toggle) — the panel is
        // deleted, so its summon is deleted with it and nothing
        // replaces it. The header's right side is now empty;
        // the left panel summon, the logo
        // and the composer are the resting face's controls
        // (vc107: the terminal button is removed with its
        // panel — see the modelBar site).
        // BUILD 69: the vc131 token-usage readout that stood
        // here is REMOVED (owner order 2026-11-24 — "Usage
        // on top is out"): the header carries no meter and
        // no percentage. The count he uses instead — how
        // many messages are in context — lives in the
        // context strip directly above the chat bar (built
        // in buildFace, refreshed by refreshContextToken()).
        // The percentage machinery itself (the planner's
        // offered-window math) is untouched: it still runs
        // the compaction decisions, it is simply no longer
        // displayed in the header.
        // vc88 Change 12 (owner order 2026-11-18 14:33 EST,
        // amended 14:36 EST): the "Open" button takes the
        // header-right slot ON THE CHAT PAGE, beside the call
        // affordance (the panel's Call row is untouched — this
        // button does not replace it). Same 32dp header-chip
        // geometry as the menu/back buttons; show() stands it
        // down off the chat screen with the two-lines rule.
        // Its tap opens NovaChatExport's dropdown menu
        // (Share / Download / SOUL.md — the Branch row was
        // removed by the owner rider of 2026-11-21).
        // Group room entry sits beside Review so the shared room
        // remains one tap away from the chat face.
        // vc88 Change 21: the REVIEW icon, beside Open in the
        // header-right. Line-family shield glyph (ic_step_shield
        // — the gate/consent family mark). It starts GONE:
        // refreshReviewBtn() shows it exactly while
        // NovaPendingCards.count() > 0 on the chat screen.
        // Tap: land on the chat (if not there) at the thread's
        // live end, where renderChat renders the waiting cards
        // — the existing follow machinery (chatWasAtBottom +
        // renderChat), no new scroll code.
        val reviewButton = LinearLayout(this)
        reviewButton.orientation = LinearLayout.HORIZONTAL
        reviewButton.gravity = Gravity.CENTER
        val reviewIcon = NovaUi.lineIcon(this, "ic_step_shield", 15, hdrInk)
        // vc93 A2-12: the fallback glyph is "!", never a
        // checkmark — the LAW bans checkmarks from the thread's
        // furniture, and this button rides the chat header.
        if (reviewIcon != null) reviewButton.addView(reviewIcon) else reviewButton.addView(NovaUi.text(this, "!", 14f, hdrInk))
        reviewButton.contentDescription = "Review waiting cards"
        NovaUi.pressClean(reviewButton)
        reviewButton.visibility = View.GONE
        reviewButton.setOnClickListener {
            if (screen != "chat") show("chat")
            chatWasAtBottom = true
            renderChat()
        }
        reviewBtn = reviewButton
        // vc93 A2-6: 48dp hit box, glyph centred, look unchanged.
        rightZone.addView(reviewButton, LinearLayout.LayoutParams(NovaUi.dp(this, 48), NovaUi.dp(this, 48)))
        val groupButton = FrameLayout(this)
        val groupLabel = NovaUi.text(this, "Group", 11.5f, hdrInk, bold = true)
        groupLabel.gravity = Gravity.CENTER
        groupButton.addView(groupLabel, FrameLayout.LayoutParams(-1, -1))
        val groupBadge = NovaUi.text(this, "", 9f, NovaTheme.onPrimary(), bold = true)
        groupBadge.gravity = Gravity.CENTER
        groupBadge.background = NovaUi.flatPrimary(this, 999)
        groupBadge.visibility = View.GONE
        groupButton.addView(groupBadge, FrameLayout.LayoutParams(NovaUi.dp(this, 16), NovaUi.dp(this, 16), Gravity.TOP or Gravity.END))
        groupButton.contentDescription = "Open group chat"
        NovaUi.pressClean(groupButton)
        groupBtnLabel = groupLabel
        groupButton.setOnClickListener {
            groupChatModeOn = !groupChatModeOn
            refreshGroupBtn()
            android.widget.Toast.makeText(
                this,
                if (groupChatModeOn) "Group mode on — @mention who should answer" else "Group mode off",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
        groupBtn = groupButton
        groupBtnBadge = groupBadge
        rightZone.addView(groupButton, LinearLayout.LayoutParams(NovaUi.dp(this, 48), NovaUi.dp(this, 48)))
        // vc213 §ICONS (owner, 2026-12-01): the SISTER PANEL
        // ICON that stood here was removed from the header
        // in that build and stood for a time as the Message
        // row inside the share icon's menu. BUILD 31
        // §PC-MESSAGE-OUT (owner, 2026-12-02 21:10 EST:
        // "Delete the pc message") removes the conversation
        // whole — the menu row, the panel, the /sister
        // door and the thread machinery are all out; the
        // bus road and the PC link stand untouched.
        top.addView(rightZone, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // vc216 amendment 3 §OVERLAY (owner's word, 2026-12-01
        // 21:40 EST — the chat messages go all the way to the
        // top and the logo is overlay on top): the bar LEAVES
        // the column's flow — it is seated on root below
        // (after root.addView(column), before the overlay
        // host) and floats over the thread, its mark +
        // wordmark standing over the messages as they scroll
        // beneath it. A plain spacer takes its column slot;
        // applyChatHostBound drives the spacer's height —
        // 0 on chat (the dock row, and with it the thread,
        // rises to the screen top), the bar's measured
        // height on every other screen (their geometry is
        // pixel-identical to shipped).
        val spacer = View(this)
        spacer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        headerSpacer = spacer
        column.addView(headerSpacer)

        // V14 DOCKED SHELL (layout L1/L3/L4): below the header,
        // a horizontal row [leftDock | chatColumn]
        // (vc107: the bottom (terminal) dock that sat INSIDE
        // the chat column is removed with the terminal panel;
        // the left dock is the only dock). vc67 STRUCTURAL LOCK (owner order
        // 2026-11-17 06:22 EST): the composer strip (files
        // pill, model bar, composer) is NOT in this row at
        // all — it joins the FACE column below the row further
        // down buildFace, so no dock open/close/resize can
        // re-measure it; its rect is computed once from the
        // face geometry (NovaComposerLock in NovaLayout.kt).
        // The docks belong to the CHAT screen only; their
        // visibility/size come from NovaLayoutState via
        // applyLayoutState().
        // screenBox (the non-chat screens' host) lives inside
        // the chat column, so a non-chat screen simply takes
        // the column while every dock is hidden.
        loadLayoutState()
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        dockRow = row
        column.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // Left dock: [content] — vc66 F2's drag handle on the
        // dock's right edge is REMOVED (vc94 Order 10, owner
        // 2026-11-19 07:44 EST: "The adjustable hands on the
        // left panel remove it"). The panel keeps its set
        // size (NovaLayoutState's LEFT size, as persisted) and
        // its open / slide-over / dismiss behaviour exactly;
        // only the adjust handle goes. (vc107: the bottom
        // (terminal) dock's handle is removed with that dock
        // entire — no dock handle remains.)
        val lOuter = LinearLayout(this)
        lOuter.orientation = LinearLayout.HORIZONTAL
        lOuter.background = NovaUi.panelGround(this)
        val lDock = LinearLayout(this)
        lDock.orientation = LinearLayout.VERTICAL
        lOuter.addView(lDock, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        leftDockOuter = lOuter
        leftDock = lDock
        row.addView(lOuter, LinearLayout.LayoutParams(NovaUi.dp(this, NovaLayoutState.sizeDp(NovaLayoutState.LEFT)), ViewGroup.LayoutParams.MATCH_PARENT))
        // Chat column: thread host (weight 1) on top, the
        // screen host below it (vc107: the terminal dock
        // that stood below the screen host is removed). The
        // files pill, model bar and composer do NOT join this
        // column (vc67 lock): they join the face column below
        // the dock row, further down buildFace.
        val cc = LinearLayout(this)
        cc.orientation = LinearLayout.VERTICAL
        chatColumn = cc
        row.addView(cc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        // Appearance build: THE OPENING BANNER — "Nova AI"
        // at the top of the chat column, standing
        // only while the chat is empty (he called the banner
        // "good one"; it stays, and the first message retires
        // it — refreshOpeningFace drives it). No words of
        // instruction ride it: the opening face carries
        // nothing that tells him what to do.
        val ob = LinearLayout(this)
        ob.orientation = LinearLayout.VERTICAL
        ob.gravity = Gravity.CENTER_HORIZONTAL
        ob.setPadding(NovaUi.dp(this, 16), NovaUi.dp(this, 12), NovaUi.dp(this, 16), NovaUi.dp(this, 8))
        // His icon's row is built here and stood BELOW the
        // greeting (owner order 2026-12-04 22:17 EST: it
        // stays on the opening face, moved down from the
        // opening's top where the 2026-11-24 refinement had
        // stood it): the same icon his messages wear, rebuilt
        // from his account record by refreshOpeningFace each
        // time the opening stands; its tap opens the
        // Appearance page where the icon lives.
        val obTopRow = LinearLayout(this)
        obTopRow.orientation = LinearLayout.HORIZONTAL
        obTopRow.gravity = Gravity.END
        val obIconHost = android.widget.FrameLayout(this)
        openingIconHost = obIconHost
        obTopRow.addView(obIconHost, LinearLayout.LayoutParams(NovaUi.dp(this, 36), NovaUi.dp(this, 36)))
        // BUILD 29 LEG 3 (owner, 2026-12-02 14:29 EST —
        // "the second one remove it"): the banner's hero
        // tile that stood here (the 72dp logo tile, radius
        // 20, above the name) is REMOVED — it is not built.
        // The first logo (the top bar's mark) is the one
        // that stands on the opening face, till the first
        // message (NovaOpeningFace). The name and the
        // greeting below stand as they are.
        // Owner order 2026-12-13: the "Nova AI" name is removed
        // from the opening face (logo kept — top-bar mark + his
        // icon row below the greeting). Nothing left to overlap.
        // The greeting by name — the name on his account,
        // read at stand time (NovaUserIconLogic.greetingFor);
        // it lives and dies with the opening.
        val obGreeting = NovaUi.text(this, "", 17f, theme.text)
        obGreeting.gravity = Gravity.CENTER
        openingGreeting = obGreeting
        // BUILD 149 §GREETING-CENTERED (owner order
        // 2026-12-07 12:57 EST — the greeting should be in
        // the middle of the screen for every new session;
        // the look settled by him on the preview): the
        // greeting stands in its own middle host — a
        // weight-1 frame between the name above and his
        // icon's row below — centred in that host, so on
        // the opening face the greeting stands in the
        // middle of the screen. The name stays at the top
        // of the banner and his icon keeps its settled
        // seat below the greeting; the greeting still
        // lives and dies with the opening (refreshOpeningFace
        // re-derives its text from his account record and
        // retires the whole banner at the first message).
        val obMid = android.widget.FrameLayout(this)
        val obCenter = LinearLayout(this)
        obCenter.orientation = LinearLayout.VERTICAL
        obCenter.gravity = Gravity.CENTER_HORIZONTAL
        obCenter.addView(obGreeting)
        val obSub = NovaUi.text(this, "Ask me anything — or say “Sister …” and Powers takes it from there.", 13.5f, theme.muted)
        obSub.gravity = Gravity.CENTER
        val obSubLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        obSubLp.topMargin = NovaUi.dp(this, 10)
        obCenter.addView(obSub, obSubLp)
        val obChips = LinearLayout(this)
        obChips.orientation = LinearLayout.HORIZONTAL
        obChips.gravity = Gravity.CENTER
        for (chipLabel in listOf("Build something", "Check my phone", "Ask Powers")) {
            val chip = NovaUi.text(this, chipLabel, 12.5f, theme.text, bold = true)
            chip.background = NovaUi.flatPanel(this, 999)
            chip.setPadding(NovaUi.dp(this, 14), NovaUi.dp(this, 8), NovaUi.dp(this, 14), NovaUi.dp(this, 8))
            NovaUi.pressClean(chip)
            chip.setOnClickListener {
                if (chipLabel == "Ask Powers") {
                    if (::composerInput.isInitialized) {
                        composerInput.setText("Sister ")
                        composerInput.setSelection(7)
                        composerInput.requestFocus()
                    }
                } else {
                    NovaChat.sendUserQueued(chipLabel, false)
                }
            }
            val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clp.leftMargin = NovaUi.dp(this, 4)
            clp.rightMargin = NovaUi.dp(this, 4)
            obChips.addView(chip, clp)
        }
        val obChipsLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        obChipsLp.topMargin = NovaUi.dp(this, 18)
        obCenter.addView(obChips, obChipsLp)
        obMid.addView(
            obCenter,
            android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        ob.addView(obMid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // Owner order 2026-12-04 22:17 EST: his icon stays
        // on the opening face but moves DOWN — its row now
        // stands BELOW the greeting, last in the banner,
        // instead of at the opening's top.
        val obTopLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        obTopLp.topMargin = NovaUi.dp(this, 10)
        ob.addView(obTopRow, obTopLp)
        ob.visibility = View.GONE
        openingBanner = ob
        // BUILD 149 §GREETING-CENTERED: while the banner
        // stands it takes the chat column's full height
        // (weight 1), so its middle host — and the greeting
        // centred in it — stands in the middle of the
        // screen. The banner is GONE off the opening, so a
        // running chat's measure is untouched; the thread
        // host yields its own weight to the banner for
        // exactly the opening's life (refreshOpeningFace
        // drives both from the one opening state).
        cc.addView(ob, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val th = FrameLayout(this)
        // vc67 (THEME track, Professional law): the thread
        // host's ground is the mode ground painter —
        // NovaUi.spaceGround(panel = false): the FLAT mode
        // ground in both modes (Midnight #090B10 / White
        // #F4F6F8, no nebula in either). The vc66 #060607
        // dark + prototype-gradient light forms and the
        // DP-19 hybrid's local V14_SPACE_* ramp are retired.
        th.background = NovaUi.spaceGround(this, false)
        threadHost = th
        cc.addView(th, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        screenBox = LinearLayout(this)
        screenBox.orientation = LinearLayout.VERTICAL
        cc.addView(screenBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // vc73 Amendment 9: the RIGHT dock cell and the WORK
        // dock cell that stood here are DELETED with the
        // right-side panels — the dock row is now
        // [leftDock | chatColumn] and nothing docks on the
        // right of the chat column.
        // vc107 (owner amendment 2026-11-19 20:01 EST): the
        // BOTTOM DOCK is REMOVED ENTIRE with the terminal
        // panel — the bDock container, the panel's
        // attach, and the panel's layout seat are deleted
        // here; builds and commands show in chat only. The
        // chat column is now the thread host + the screen
        // host, full height. The vc66/vc67 composer lock the
        // dock's seat was built around stands untouched: the
        // composer strip still joins the FACE column below
        // the dock row (its build sites are further down
        // buildFace), outside every remaining dock's measure
        // web, so its rect is still a function of the face
        // geometry alone (NovaComposerLock in NovaLayout.kt)
        // — with no bottom dock, nothing resizes in the
        // column at all.
        // vc93 A2-4: the SECURE-ENTRY CARD HOST — a stable slot
        // in the chat column, below the thread/screen hosts and
        // above the composer strip (the filesPillBar pattern:
        // built once, outside every rebuilt surface). The card
        // used to be rebuilt inside the thread by every
        // renderChat, which destroyed the masked field's focus,
        // cursor and IME mid-entry; refreshSecureCardHost()
        // now builds it once per capture here and removes it
        // when the capture closes.
        val secureHost = LinearLayout(this)
        secureHost.orientation = LinearLayout.VERTICAL
        secureHost.setPadding(NovaUi.dp(this, 16), 0, NovaUi.dp(this, 16), NovaUi.dp(this, 8))
        secureHost.visibility = View.GONE
        secureCardHost = secureHost
        cc.addView(secureHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // vc206 (Section E): the GROUP SHEET — slides up from
        // the bottom over the chat, docked at the foot of the
        // chat column (the bar
        // below is never covered). It carries its OWN
        // composer and its OWN persistent thread (the vault
        // group/ notes, NovaGroupChat). A swipe down on it
        // hides it; the Group tab toggles it.
        val gPanel = LinearLayout(this)
        gPanel.orientation = LinearLayout.VERTICAL
        // BUILD 33 §GROUP-BUBBLE: the bubble's dress —
        // the elevated surface, 28dp rounding, a hairline
        // edge — clipped to its own outline so the thread
        // never paints past the round corners.
        gPanel.background = NovaUi.rounded(NovaTheme.surfaceElevated(), 28, this, NovaTheme.hairline())
        gPanel.clipToOutline = true
        gPanel.visibility = View.GONE
        // BUILD 33 §GROUP-BUBBLE — the bubble's chrome: a
        // centred grab handle (36×4) + a 32dp close circle
        // ("Close group room"). A drag down on the header
        // past 56dp closes the room, beside the shipped
        // swipe-down on the scroll body below.
        val gHeader = FrameLayout(this)
        gHeader.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 12), NovaUi.dp(this, 4))
        val grab = View(this)
        grab.background = NovaUi.rounded(theme.muted, 2, this)
        val grabLp = FrameLayout.LayoutParams(NovaUi.dp(this, 36), NovaUi.dp(this, 4))
        grabLp.gravity = Gravity.CENTER
        gHeader.addView(grab, grabLp)
        val gClose = LinearLayout(this)
        gClose.orientation = LinearLayout.HORIZONTAL
        gClose.gravity = Gravity.CENTER
        gClose.background = NovaUi.flatCirclePanel(this)
        val gCloseX = NovaUi.text(this, "×", 15f, theme.text)
        gCloseX.gravity = Gravity.CENTER
        gClose.addView(gCloseX)
        gClose.contentDescription = "Close group room"
        NovaUi.pressClean(gClose)
        gClose.setOnClickListener { closeGroupPanel() }
        val gCloseLp = FrameLayout.LayoutParams(NovaUi.dp(this, 32), NovaUi.dp(this, 32))
        gCloseLp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        gHeader.addView(gClose, gCloseLp)
        var groupHeaderDragY = -1f
        gHeader.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> groupHeaderDragY = ev.y
                android.view.MotionEvent.ACTION_UP -> {
                    if (groupHeaderDragY >= 0f && ev.y - groupHeaderDragY > NovaUi.dp(this, 56)) {
                        closeGroupPanel()
                    }
                    groupHeaderDragY = -1f
                }
                android.view.MotionEvent.ACTION_CANCEL -> groupHeaderDragY = -1f
            }
            true
        }
        gPanel.addView(gHeader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val gScroll = android.widget.ScrollView(this)
        val gBody = LinearLayout(this)
        gBody.orientation = LinearLayout.VERTICAL
        gBody.setPadding(NovaUi.dp(this, 16), NovaUi.dp(this, 10), NovaUi.dp(this, 16), NovaUi.dp(this, 10))
        gScroll.addView(gBody)
        gPanel.addView(gScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val gComposer = LinearLayout(this)
        gComposer.orientation = LinearLayout.HORIZONTAL
        gComposer.gravity = Gravity.CENTER_VERTICAL
        gComposer.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 6), NovaUi.dp(this, 12), NovaUi.dp(this, 8))
        val gInput = android.widget.EditText(this)
        gInput.hint = "Mention @Nova, @Powers or an assistant…"
        gInput.setTextColor(theme.text)
        gInput.setHintTextColor(theme.muted)
        gInput.textSize = 14f
        gInput.isSingleLine = true
        gComposer.addView(gInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val gSend = NovaUi.text(this, "Send", 14f, theme.accent, bold = true)
        gSend.gravity = Gravity.CENTER
        gSend.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 4), NovaUi.dp(this, 8))
        NovaUi.pressClean(gSend)
        gSend.setOnClickListener {
            // BUILD 31 §GROUP-DM: while a member's DM
            // thread stands, the composer is that member's
            // direct line — OpenCode's reads Stop while its
            // turn runs (the tap requests the stop); the
            // others go down NovaChat's DM road. Nothing
            // sent here touches the room floor.
            val dm = groupPanelDm
            if (dm != null) {
                if (dm == NovaGroupChat.SPEAKER_OPENCODE) {
                    if (NovaOpenCodeDirect.running) {
                        NovaOpenCodeDirect.requestStop()
                        return@setOnClickListener
                    }
                    val dtext = gInput.text?.toString()?.trim().orEmpty()
                    if (dtext.isNotEmpty()) {
                        // §ROOM-JOBBOARD: the OpenCode DM
                        // turn stands on the board while it
                        // runs; the tick settles it when the
                        // core's running flag falls.
                        dmBoardJob = NovaRoomJobs.start(
                            NovaGroupChat.SPEAKER_OPENCODE, dtext, System.currentTimeMillis()
                        )
                        NovaOpenCodeDirect.sendFromPanel(this, dtext)
                        gInput.setText("")
                        refreshGroupPanel(scrollToEnd = true)
                    }
                    return@setOnClickListener
                }
                val dtext = gInput.text?.toString()?.trim().orEmpty()
                if (dtext.isNotEmpty()) {
                    NovaChat.postGroupDmMessage(dm, dtext)
                    gInput.setText("")
                    refreshGroupPanel(scrollToEnd = true)
                }
                return@setOnClickListener
            }
            val text = gInput.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                NovaChat.postGroupMessageToChat(text, NovaChat.activeChat().optString("id"))
                gInput.setText("")
                refreshGroupPanel(scrollToEnd = true)
            }
        }
        gComposer.addView(gSend)
        gPanel.addView(gComposer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        var groupSwipeY = -1f
        gScroll.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> groupSwipeY = ev.y
                android.view.MotionEvent.ACTION_UP -> {
                    if (groupSwipeY >= 0f && gScroll.scrollY == 0 &&
                        ev.y - groupSwipeY > NovaUi.dp(this, 56)
                    ) {
                        closeGroupPanel()
                    }
                    groupSwipeY = -1f
                }
            }
            false
        }
        groupPanel = gPanel
        groupPanelScroll = gScroll
        groupPanelBody = gBody
        groupInput = gInput
        groupSendBtn = gSend
        // BUILD 33 §GROUP-BUBBLE: the panel is NOT docked
        // in the chat column anymore (the 380dp seat that
        // stood here is gone) — it is re-homed onto the
        // root FrameLayout, above its scrim, just before
        // setContentView(root) below.

        // The LIVE files-changed pill (tweak 11): sits at the
        // live end of the thread above the input bar, appears
        // with the first edit and ticks up as she works. It is
        // not an end-of-job tally — it hides when the work ends.
        filesPillBar = LinearLayout(this)
        filesPillBar.orientation = LinearLayout.HORIZONTAL
        // vc66 R3 (THEME track): the composer strip zone is
        // painted with the mode's chat-strip ground so the
        // strip reads as one surface with the thread's foot.
        filesPillBar.setBackgroundColor(NovaTheme.chatStripGround())
        filesPillBar.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        filesPillBar.setPadding(NovaUi.dp(this, 16), NovaUi.dp(this, 6), NovaUi.dp(this, 8), NovaUi.dp(this, 2))
        filesPillBar.visibility = View.GONE
        // The preview's pill: a white rounded-full chip with a
        // pencil line icon, the changed-count label, then the
        // adds in ok-green and the dels in danger, both bold.
        val filesPillInner = LinearLayout(this)
        filesPillInner.orientation = LinearLayout.HORIZONTAL
        filesPillInner.gravity = Gravity.CENTER_VERTICAL
        // V14 repaint: panelCard fill, space hairline.
        filesPillInner.background = NovaUi.flatCard(this, 999)
        filesPillInner.setPadding(NovaUi.dp(this, 13), NovaUi.dp(this, 7), NovaUi.dp(this, 13), NovaUi.dp(this, 7))
        // vc62 J5: no elevation — the flat face carries no
        // raised/shadowed elements; the chip's rounded surface
        // fill stays (it is live-work furniture, not decoration).
        val filesPillIcon = NovaUi.lineIcon(this, "ic_line_pencil", 14, theme.faint)
        if (filesPillIcon != null) {
            val iconLp = LinearLayout.LayoutParams(NovaUi.dp(this, 14), NovaUi.dp(this, 14))
            iconLp.rightMargin = NovaUi.dp(this, 8)
            filesPillInner.addView(filesPillIcon, iconLp)
        }
        filesPillText = NovaUi.text(this, "", 13f, NovaTheme.chatInk())
        filesPillInner.addView(filesPillText)
        filesPillAdds = NovaUi.text(this, "", 13f, NovaTheme.diffAdd(), bold = true)
        filesPillAdds.setPadding(NovaUi.dp(this, 8), 0, 0, 0)
        filesPillInner.addView(filesPillAdds)
        filesPillDels = NovaUi.text(this, "", 13f, NovaTheme.diffDel(), bold = true)
        filesPillDels.setPadding(NovaUi.dp(this, 6), 0, 0, 0)
        filesPillInner.addView(filesPillDels)
        // The pill's tap opens the turn's full step list —
        // the same toggleStepList road the under-logo pill
        // tap already rides (open forces the rebuild on the
        // next chrome tick; the same tap, or the list's
        // Close row, closes it). Same look; the chip is
        // simply alive now.
        filesPillInner.isClickable = true
        filesPillInner.contentDescription = "Files changed — tap for the step list"
        filesPillInner.setOnClickListener { toggleStepList() }
        filesPillBar.addView(filesPillInner)
        // Appearance build: THE OPENING SPACER — a plain
        // space in the FACE column between the dock row and
        // the composer strip. At rest its weight is 0 (the
        // strip sits at the bottom, the regular way); on the
        // opening face refreshOpeningFace gives it weight 1 —
        // an equal share with the dock row — so the strip
        // lands in the middle of the page. The strip itself
        // is never moved or re-parented (the vc67 composer
        // lock stands: its rect stays a function of the face
        // geometry — now including this spacer's weight,
        // which the opening state alone changes).
        val osp = View(this)
        openingSpacer = osp
        column.addView(osp, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0f))
        // The pill is the head of the composer strip. vc67:
        // the strip joins the FACE column below the dock row
        // (NovaComposerLock), not the chat column, so panel
        // resizes never re-measure it; it still reads as
        // sitting above the composer, under the thread, on
        // the chat screen. vc73 Amendment 9: its old tap —
        // the L8 files-changed producer that offered the
        // changed files to the preview panel — is DELETED
        // with the panel. The pill's tap today is the step
        // list's own toggle (toggleStepList, wired on the
        // chip above): the live indicator opens the work
        // behind the count, nothing more.
        column.addView(filesPillBar)

        // Composer (chat only) — Muse's form (vc58, D2/D8, his
        // picture of record): ONE rounded pill bar, one row —
        // circled + · the Message field · the model pick (his
        // per-side pick law keeps it on the bar; Muse's bar
        // carries none — named in the report) · ONE mic · the
        // send circle. The shipped two-row card with the input
        // on its own line and TWO emoji mics (🎙 voice note +
        // 🎤 dictation) underneath is the drift being fixed:
        // the mic is now a single line-icon control (tap =
        // dictation, long-press = voice note, its state shown
        // as text beside the icon while recording/ready), and
        // the mic and the send arrow trade places exactly as
        // Muse's do (refreshComposerActions).
        composerBar = LinearLayout(this)
        composerBar.orientation = LinearLayout.VERTICAL
        // vc66 R3 (THEME track): composer strip ground (the
        // card inside keeps its own composerFill pill).
        composerBar.setBackgroundColor(NovaTheme.chatStripGround())
        val composerCard = LinearLayout(this)
        composerCard.orientation = LinearLayout.VERTICAL
        // vc62 J5: the composer is the spec's FLAT pill — solid
        // composerFill (#F0F0EE / #2D2D2D), 29dp rounding (half
        // the 58dp spec height = the render's 999px radius), NO
        // elevation, no stroke, no sheen. The vc61 glass
        // material is struck. G12 growth stands.
        // vc217 §FACE-PACKAGE item 2 (owner order 2026-12-02
        // 05:33 EST — "the chat bar is too big"): the card's
        // vertical padding goes 8dp → 4dp a side, so the bar
        // at rest stands 56dp (the 48dp input row + 2×4dp)
        // against 124's 64dp — the field itself one line tall
        // at rest, growing with his wrapped lines to the
        // standing 6-line cap (G12) and scrolling inside
        // itself past it. The reply/attach chips still stack
        // above inputRow inside this same card; the thread's
        // bottom seat re-derives from the measured stack
        // (composerStackHeight) as it always has.
        composerCard.background = NovaUi.flatInput(this, 29)
        composerCard.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 4), NovaUi.dp(this, 16), NovaUi.dp(this, 4))
        composerBar.addView(composerCard)
        // Defect-fix lane (defect 4, 2026-11-22): the bar is a
        // FOCUS DOOR — a tap on the card/bar that is not a
        // control focuses the field (children with their own
        // listeners consume their taps first; these fire only
        // for the card's own surface).
        composerCard.setOnClickListener { focusComposer() }
        composerBar.setOnClickListener { focusComposer() }
        // Reply chip (INV-046): shows the quoted message while a
        // reply is armed; tap clears it.
        replyChip = NovaUi.text(this, "", 12f, theme.muted)
        replyChip!!.visibility = View.GONE
        replyChip!!.setOnClickListener {
            NovaChat.pendingReplyQuote = null
            replyChip!!.visibility = View.GONE
        }
        composerCard.addView(replyChip)
        // Attach-fix lane (2026-11-26): the staging row — the
        // chip no longer stands alone. A staged picture shows
        // ITSELF at the row's head (attachThumb, the whole
        // picture fitted in 40dp), and the row's tail is the
        // un-attach door: the ✕ (and a tap on the chip itself,
        // the reply chip's own tap-to-clear idiom) takes the
        // staged file back out of the chat bar. The row is
        // GONE whenever nothing is staged or loading — the
        // chip's old visibility, carried by the row whole.
        attachRow = LinearLayout(this)
        attachRow.orientation = LinearLayout.HORIZONTAL
        attachRow.gravity = Gravity.CENTER_VERTICAL
        attachRow.visibility = View.GONE
        attachThumb = android.widget.ImageView(this)
        attachThumb.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        attachThumb.visibility = View.GONE
        val thumbLp = LinearLayout.LayoutParams(NovaUi.dp(this, 40), NovaUi.dp(this, 40))
        thumbLp.rightMargin = NovaUi.dp(this, 8)
        attachRow.addView(attachThumb, thumbLp)
        attachChip = NovaUi.text(this, "", 12f, theme.muted)
        attachChip.setOnClickListener { clearStagedAttachment(announce = true) }
        attachRow.addView(attachChip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        attachRemove = NovaUi.text(this, "✕", 12f, theme.muted)
        attachRemove.background = borderedPillDrawable()
        attachRemove.setPadding(NovaUi.dp(this, 9), NovaUi.dp(this, 3), NovaUi.dp(this, 9), NovaUi.dp(this, 4))
        attachRemove.gravity = Gravity.CENTER
        attachRemove.contentDescription = "Remove attachment"
        attachRemove.setOnClickListener { clearStagedAttachment(announce = true) }
        val removeLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        removeLp.leftMargin = NovaUi.dp(this, 8)
        attachRow.addView(attachRemove, removeLp)
        composerCard.addView(attachRow)
        val inputRow = LinearLayout(this)
        inputRow.orientation = LinearLayout.HORIZONTAL
        inputRow.gravity = Gravity.BOTTOM
        // Attach: the + — opens the attach menu
        // (F-AC phase 2: Camera / Photos / Videos / Files).
        // (vc62 J5's outline circle — 34dp, 1.5dp hairline
        // stroke, muted glyph at 20sp — is superseded by C-3.)
        // UI C-3 (real Muse app governs over the vc62
        // preview circle, spec D-2): the + is a BARE glyph —
        // ink colour, 24dp, NO circle/rounded background at
        // this site. Tap = attach menu, unchanged.
        val attachBtn = NovaUi.text(this, "+", 24f, theme.text)
        NovaUi.pressClean(attachBtn)
        attachBtn.gravity = Gravity.CENTER
        attachBtn.setPadding(0, 0, 0, 0)
        attachBtn.contentDescription = "Attach"
        attachBtn.setOnClickListener { showAttachMenu() }
        // vc93 A2-6: 48dp hit box — the bare "+" glyph stays
        // 24sp and centred (the button's own gravity); only the
        // touch target grows.
        inputRow.addView(attachBtn, LinearLayout.LayoutParams(NovaUi.dp(this, 48), NovaUi.dp(this, 48)))
        composerInput = EditText(this)
        // Defect-fix lane (defect 4, 2026-11-22): a STABLE id
        // (the view-state machinery can find the field across
        // a recreation) and framework view-state saving OFF —
        // the draft's home is the store (NovaComposerDraft),
        // never the platform's unsaved-state bundle, which is
        // what let a stale system copy fight the real draft.
        composerInput.id = 0x00C09001
        composerInput.isSaveEnabled = false
        // The approved fix face's field text (his Muse
        // picture's bare "Message" is the one place the
        // approved Nova render differs from it — the render of
        // record governs; named in the report).
        composerInput.hint = "Message Nova"
        composerInput.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16.5f)
        composerInput.setTextColor(theme.text)
        composerInput.setHintTextColor(theme.faint)
        composerInput.setBackgroundColor(0)
        composerInput.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 2), NovaUi.dp(this, 2), NovaUi.dp(this, 2))
        // vc60 G12 (owner order 2026-11-16 11:36 EST): the
        // field GROWS with the message — explicitly multiline
        // (never rely on platform defaults), capped at 6
        // lines, its own text scrolling past the cap, lines
        // stacking downward from the first line. The row's
        // BOTTOM gravity (above) keeps the attach button, mic
        // and send circle pinned to the bottom line as it
        // grows. Enter inserts a newline in a multiline
        // field; the send circle is the send door.
        composerInput.isSingleLine = false
        composerInput.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        composerInput.maxLines = 6
        composerInput.isVerticalScrollBarEnabled = true
        composerInput.gravity = Gravity.TOP or Gravity.START
        inputRow.addView(composerInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        composerInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                refreshComposerActions()
                // SLASH-COMMANDS (prep lane): the picker card
                // follows the composer text — it shows only
                // while the text-so-far is a command fragment.
                refreshSlashPicker()
                // Defect-fix lane (defect 4): every keystroke
                // captures the draft (throttled flush) — the
                // text is never only in the field.
                captureComposerDraft(flushNow = false)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        // The model chip (INV-042/043/061): the composer button
        // wears the current pick's short label.
        // vc118-A: the one pick surface is Settings › Provider
        // & model (NovaSettingsPicker); the composer sheet is
        // removed, and a tap on the chip routes to that page
        // (a display-only chip that did nothing when tapped
        // would be a dead control). It sits in a mini-row with
        // a chevron-down; the button and its busy guard are
        // unchanged. (vc215 supersedes the tap's routing for
        // the seat line — see the vc215 note below; the
        // Settings surface itself stands.)
        // vc62 J5: the bare model row's geometry (J2's 22dp
        // label position) is untouched; its ink is vc215's
        // (below).
        // vc215 §STEPS-VSCODE (owner's settled form,
        // 2026-12-01): the seat line itself — the label wears
        // her logo colour (not flat grey), the dropdown arrow
        // is REAL SMALL (9dp), and a tap drops her router
        // chain's seat list right at the line (toggleSeatDrop);
        // tapping a seat selects it through the standing
        // chain writers. This supersedes vc118-A's routing of
        // the tap to Settings › Provider & model FOR THE SEAT
        // LINE — the Settings pick surface stands untouched
        // and reads the same chain; the busy guard below is
        // unchanged: a pick never changes mid-turn.
        modelBtn = NovaUi.text(this, seatBarLabels().second, 14.5f, NovaTheme.logoLabel())
        modelBtn.contentDescription = seatBarLabels().first
        modelBtn.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 4), NovaUi.dp(this, 2), NovaUi.dp(this, 4))
        NovaUi.pressClean(modelBtn)
        val seatTap = {
            // A pick never changes mid-turn: the button is
            // disabled while busy, and this guard covers a tap
            // that lands before the disabling re-render.
            // THE DRAFT GUARD IS REMOVED ENTIRE (owner order,
            // 2026-11-24, the Cabinet build): the defect-4
            // chip door that stood here refused to navigate
            // while a draft lived OR the field held focus,
            // answering with the draft-stays note — and it
            // LATCHED, because the tap itself never takes
            // focus from the field, so its own condition
            // could never clear: after typing, every tap
            // re-fired the note and the pick stayed wedged
            // until the app was closed and reopened. A
            // draft in the field now changes nothing: the
            // tap behaves exactly as it does on an empty
            // field, and no draft-dependent state exists on
            // this road.
            if (NovaChat.busy) {
                NovaChat.surfaceNote("I'm mid-answer — the model pick changes from your next message.")
            } else {
                toggleSeatDrop()
            }
        }
        modelBtn.setOnClickListener { seatTap() }
        val modelRow = LinearLayout(this)
        modelRow.orientation = LinearLayout.HORIZONTAL
        modelRow.gravity = Gravity.CENTER_VERTICAL
        modelRow.addView(modelBtn)
        val modelChev = NovaUi.lineIcon(this, "ic_line_chevron_down", 9, NovaTheme.logoLabel())
        if (modelChev != null) {
            NovaUi.pressClean(modelChev)
            modelChev.setOnClickListener { seatTap() }
            modelRow.addView(modelChev)
        }
        // vc59 F10 (owner order 2026-11-16 10:17 EST): the
        // picker is OUT of the composer. Its row rides in its
        // own slim bar (modelBar) that buildFace adds to the
        // column immediately ABOVE composerBar — visible while
        // chatting, never covering the message field or the
        // thread. The composer keeps only + , the field, and
        // the mic/send swap. Button, listener, busy guard and
        // per-side pick function are exactly as they were.
        modelBar = LinearLayout(this)
        modelBar.orientation = LinearLayout.HORIZONTAL
        // vc66 R3 (THEME track): the bar's own ground is the
        // chat-strip ground; the "no container" law below is
        // about the pill/chip AROUND the label, not the strip.
        modelBar.setBackgroundColor(NovaTheme.chatStripGround())
        modelBar.gravity = Gravity.CENTER_VERTICAL
        // vc62 J2 (owner order 2026-11-16 17:21 EST): NO
        // container — the vc61 glass pill is REMOVED (no
        // background drawable at all). The bare row sits left-
        // aligned above the composer, as in the approved
        // dark-flat / light-flat previews: the bar carries no
        // horizontal padding, so the label lands at the bar's
        // left margin (14dp, set in modelBarLp below) +
        // modelBtn's own 8dp left padding = 22dp from the
        // screen edge. F10 placement, picker function and
        // strings untouched.
        modelBar.setPadding(0, NovaUi.dp(this, 2), 0, NovaUi.dp(this, 2))
        modelBar.addView(modelRow)
        // 183 (owner order 2026-12-12): old layout back whole,
        // terminal kept — the tiny >_ beside the model picker
        // (the vc81 spot) opens the Hermes terminal full page
        // in the Powers pane; Exit returns here. No bubble.
        // Slide-up amendment (owner 2026-12-12): the same tiny >_
        // icon on top of the chat bar now SLIDES the Powers terminal
        // up from above the chat bar in place (see togglePcTermPanel)
        // instead of opening the full-page pane activity.
        val termBtn = LinearLayout(this)
        termBtn.orientation = LinearLayout.HORIZONTAL
        termBtn.gravity = Gravity.CENTER_VERTICAL
        termBtn.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 4),
            NovaUi.dp(this, 4), NovaUi.dp(this, 4))
        termBtn.contentDescription = "Open terminal"
        val termIcon = NovaUi.lineIcon(this, "ic_step_terminal", 16,
            NovaTheme.logoLabel())
        if (termIcon != null) termBtn.addView(termIcon)
        else termBtn.addView(NovaUi.text(this, ">_", 13f,
            NovaTheme.logoLabel()))
        NovaUi.pressClean(termBtn)
        termBtn.setOnClickListener {
            togglePcTermPanel()
        }
        // The Cabinet build (Episode 14 correction): the
        // context TOKEN count, flat at the bar's right end —
        // the picker on one side, the count on the other,
        // one line, no bubble, no card, no Clear. A weighted
        // spacer holds the two ends apart. The count is
        // NovaChat.contextTokenLine over the live chat (the
        // estimator of record), refreshed by
        // refreshContextToken().
        val ctxSpacer = View(this)
        modelBar.addView(ctxSpacer, LinearLayout.LayoutParams(0, 1, 1f))
        contextTokenView = NovaUi.text(this, "0 tokens", 12.5f, theme.muted)
        modelBar.addView(contextTokenView)
        modelBar.addView(termBtn) // owner 2026-12-13: terminal icon at the far right end
        // vc107 (owner amendment 2026-11-19 20:01 EST): the
        // terminal toggle that stood here (vc81: the
        // ic_panel_terminal glyph beside the model picker,
        // one click into the BOTTOM dock) is REMOVED with
        // the terminal panel entire — there is no panel to
        // summon; commands run from chat (the /term door)
        // and builds show in chat only.
        // THE mic (vc58, D2): one control, the ic_line_mic line
        // icon. Tap = dictation (Muse's mic behaviour);
        // long-press = voice note; while a note is recording or
        // ready, the state text rides beside the icon's slot
        // (refreshVoiceBtn) — a state display, never a second
        // mic. voiceNoteBtn remains the state label's field so
        // the voice tick and state listener keep their target.
        micControl = LinearLayout(this)
        micControl.orientation = LinearLayout.HORIZONTAL
        micControl.gravity = Gravity.CENTER_VERTICAL
        micControl.setPadding(NovaUi.dp(this, 6), NovaUi.dp(this, 4), NovaUi.dp(this, 2), NovaUi.dp(this, 4))
        micControl.contentDescription = "Voice input — tap to dictate, hold for a voice note"
        // vc62 J5: the idle mic glyph is the spec's muted 22dp.
        micIcon = NovaUi.lineIcon(this, "ic_line_mic", 22, theme.muted)
        if (micIcon != null) {
            micControl.addView(micIcon)
        } else {
            micGlyph = NovaUi.text(this, "🎤", 16f, theme.text)
            micControl.addView(micGlyph)
        }
        voiceNoteBtn = NovaUi.text(this, "", 13.5f, theme.text)
        voiceNoteBtn.setPadding(NovaUi.dp(this, 2), 0, NovaUi.dp(this, 4), 0)
        voiceNoteBtn.visibility = View.GONE
        voiceWave = LinearLayout(this)
        voiceWave?.orientation = LinearLayout.HORIZONTAL
        voiceWave?.gravity = Gravity.CENTER_VERTICAL
        voiceWave?.visibility = View.GONE
        for (wi in 0 until 5) {
            val bar = View(this)
            val barBg = android.graphics.drawable.GradientDrawable()
            barBg.cornerRadius = NovaUi.dp(this, 2).toFloat()
            barBg.setColor(android.graphics.Color.rgb(125, 211, 252))
            bar.background = barBg
            val blp = LinearLayout.LayoutParams(NovaUi.dp(this, 3), NovaUi.dp(this, 10))
            blp.rightMargin = NovaUi.dp(this, 2)
            bar.layoutParams = blp
            voiceWave?.addView(bar)
            voiceWaveBars.add(bar)
        }
        micControl.addView(voiceWave)
        micControl.addView(voiceNoteBtn)
        NovaUi.pressClean(micControl)
        micControl.setOnClickListener { onMicTap() }
        micControl.setOnLongClickListener { onMicLongPress() }
        // BUILD 69 (mic road): the mic's touch target is a
        // real box — 48dp tall, like the send button's box —
        // not the bare icon's wrap (pre-69 the control sized
        // to its padding alone, ~30dp: a standing miss-tap
        // on the road he reported broken).
        inputRow.addView(micControl, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, NovaUi.dp(this, 48)))
        // Send: the same Button and listener; the glyph renders
        // BARE (vc82, below). refreshComposerActions writes its
        // glyph by mode ("↑" Send / "■" Stop — vc59 F11) and
        // trades its visibility with the mic, Muse-style.
        sendBtn = Button(this)
        sendBtn.text = "↑"
        sendBtn.contentDescription = "Send"
        // BUILD 69 (owner: "make it little bigger"): the
        // glyph grows one step with the box below — 18sp.
        sendBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18f)
        sendBtn.setTextColor(NovaTheme.sendInk())
        sendBtn.typeface = android.graphics.Typeface.DEFAULT_BOLD
        // vc82 (owner order 2026-11-18): Send and Stop render
        // BARE — no bubble, circle or border. The send disc
        // this site wore through vc73 (flatCircleSend; the
        // vc69 primary-fill rule and the vc71 glass treatment
        // it carried) is REMOVED: the glyph sits directly on
        // the composer card, and the Button's platform
        // background, elevation and state animator are cleared
        // so nothing draws behind it. The 33dp box is
        // unchanged — the chat-bar geometry lock is untouched.
        sendBtn.background = null
        sendBtn.elevation = 0f
        sendBtn.stateListAnimator = null
        sendBtn.minWidth = 0
        sendBtn.minHeight = 0
        sendBtn.setPadding(0, 0, 0, 0)
        NovaUi.pressClean(sendBtn)
        sendBtn.setOnClickListener {
            if (composerModeNow() == "stop") NovaChat.requestStop() else sendCurrent()
        }
        // vc93 A2-6: 48dp hit box — the button's background is
        // null (bare glyph, vc82), so the larger box grows only
        // the touch target; the ↑/■ glyph keeps its size.
        // The Cabinet build (Episode 14 correction, owner
        // ruling 2026-11-24): the box is 48dp — EQUAL to the
        // + button's box, his measure: stop and send carry
        // the same size as +, all three one size, and NO
        // bubble behind any of them (bare, as vc82 settled).
        // This supersedes BUILD 69's one-step-up 56dp box,
        // which his eye rejected on the delivered build.
        // The glyphs stand as 69 set them (18sp send / 13sp
        // stop, written in refreshComposerActions).
        inputRow.addView(sendBtn, LinearLayout.LayoutParams(NovaUi.dp(this, 48), NovaUi.dp(this, 48)))
        composerInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                if (composerModeNow() == "stop") NovaChat.requestStop() else sendCurrent()
                true
            } else {
                false
            }
        }
        composerCard.addView(inputRow)
        refreshComposerActions()
        // vc59 F10: the picker bar joins immediately above the
        // composer bar — slim and bare (vc62 J2: no pill); its
        // left margin (14dp) + modelBtn's 8dp left padding puts
        // the label at 22dp, just inside the composer pill's
        // 12dp left edge, per the previews.
        // vc67 STRUCTURAL LOCK (owner order 2026-11-17 06:22
        // EST): both bars join the FACE column (below the dock
        // row), NOT the chat column — the strip is a direct
        // face-column child spanning the full face width, and
        // the docks adjust inside the row only. composerLp's
        // margins are written HERE, once, at build; no panel
        // path ever writes them again (gate: Vc67ChatBarFixture
        // — scripted panel sequences in both themes assert the
        // strip rect from NovaComposerLock is byte-identical,
        // against the approved prototype's fixed-bar
        // behaviour).
        // SLASH-COMMANDS (prep lane): the picker card joins the
        // FACE column directly above the model bar / composer
        // bar (the F10 strip family — visible while chatting,
        // never covering the message field or the thread). It
        // starts GONE; refreshSlashPicker() fills and shows it
        // only while a command fragment is being typed.
        slashPickerCard = LinearLayout(this)
        slashPickerCard!!.orientation = LinearLayout.VERTICAL
        slashPickerCard!!.background = NovaUi.flatInput(this, 16)
        slashPickerCard!!.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 6), NovaUi.dp(this, 10), NovaUi.dp(this, 6))
        slashPickerCard!!.visibility = View.GONE
        val slashPickerLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        slashPickerLp.setMargins(NovaUi.dp(this, 12), NovaUi.dp(this, 4), NovaUi.dp(this, 12), 0)
        column.addView(slashPickerCard, slashPickerLp)
        // The Cabinet build (Episode 14 correction): the
        // BUILD 69 context strip that stood here — the
        // rounded bubble card with the message count and
        // its Clear pill — is REMOVED entire (owner ruling
        // 2026-11-24: the strip counted the wrong thing,
        // and deletion already lives on the per-message
        // road). The readout lives flat on the model bar's
        // line now — the token count at its right end,
        // built with the bar in the composer section.
        // vc215 §STEPS-VSCODE: THE SEAT DROPDOWN joins the
        // face column directly above the model bar (the F10
        // strip family — visible while chatting, never
        // covering the message field). It starts GONE;
        // toggleSeatDrop() fills it from her router chain at
        // each opening and stands it; a seat tap or a second
        // tap on the seat line folds it away.
        val seatDropBox = LinearLayout(this)
        seatDropBox.orientation = LinearLayout.VERTICAL
        seatDropBox.setBackgroundColor(NovaTheme.chatStripGround())
        seatDropBox.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 4), NovaUi.dp(this, 8), NovaUi.dp(this, 4))
        seatDropBox.visibility = View.GONE
        seatDrop = seatDropBox
        val seatDropLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        seatDropLp.setMargins(NovaUi.dp(this, 14), NovaUi.dp(this, 2), NovaUi.dp(this, 12), 0)
        column.addView(seatDropBox, seatDropLp)
        val modelBarLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        modelBarLp.setMargins(NovaUi.dp(this, 14), NovaUi.dp(this, 2), NovaUi.dp(this, 12), 0)
        column.addView(modelBar, modelBarLp)
        val composerLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        composerLp.setMargins(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 12), NovaUi.dp(this, 10))
        column.addView(composerBar, composerLp)

        // vc214 amendment §STEPS (restored in vc341 from the
        // vc332 wiring, at the owner's word): THE TOGGLE
        // UNDERNEATH THE CHAT BAR — the standing "Show her work
        // live" switch takes its place in the face column
        // directly under the composer bar, in the strip's own
        // ground. It is the SAME switch as its Settings home
        // (NovaScreens.switchRow over NovaPhoneHands.savedLive
        // / setSavedLive — the one setting); the "Drive her app
        // live" switch is a different key on a different road
        // and is never merged with it. OFF folds the chat's
        // steps rail away to just the doing-line (the job still
        // runs); ON stands the rail in the chat while she works.
        // refreshWorkLiveRow builds its switch; the chrome tick
        // re-reads it when the setting moves elsewhere.
        val wlRow = LinearLayout(this)
        wlRow.orientation = LinearLayout.VERTICAL
        wlRow.setBackgroundColor(NovaTheme.chatStripGround())
        wlRow.setPadding(NovaUi.dp(this, 16), NovaUi.dp(this, 1), NovaUi.dp(this, 16), NovaUi.dp(this, 7))
        workLiveRow = wlRow
        refreshWorkLiveRow()
        column.addView(wlRow)

        // V14 L2: the bottom tab bar is REMOVED from the chat
        // shell entirely — no tab row is built or added here.
        // Tab navigation lives in the left panel's rows
        // (NovaScreens.chatsList renders the TABS rows).
        // vc92 (owner fix-everything order 2026-11-19 + app
        // inspection §3): the never-mounted bar's machinery —
        // renderTabs() (a guard-only no-op: tabBar was never
        // assigned), the tabBar field, and its private chain
        // (tabOrder / wireDrawerGestures / openTabReorder) — is
        // DELETED. The panel's own tab order logic
        // (NovaPanelLogic.tabOrder) stood as the live one
        // until vc205 (build 113 — owner order, 2026-11-30
        // 06:09 EST), when the panel's TABS section was
        // removed whole and tabOrder / moved / tabOrderArray
        // were deleted with it.

        // vc60 G7 (owner order 2026-11-16 11:35 EST): the
        // CHAT HOST — root index 0, behind the column.
        // renderChat homes the thread's ScrollView here, so
        // messages scroll UNDER the floating header, exactly
        // as his Muse screenshot shows. show() drives its
        // visibility (VISIBLE only on chat).
        // vc62 J1 (owner screenshot 2026-11-16 17:21 EST):
        // the host is created MATCH_PARENT only as its
        // pre-layout estimate — applyChatHostBound() sizes it
        // to end exactly at the dock's top edge, and the
        // global-layout listener below re-applies that bound
        // on EVERY layout pass, so it tracks the IME lift,
        // G12 composer growth, files-pill / model-bar
        // visibility and tab-bar / inset changes with no
        // per-cause wiring.
        // V14: the chat host lives INSIDE the chat column's
        // thread host (in flow, below the header, above the
        // composer) — no longer a root-level underlay. The
        // header scrim sits above the thread inside the same
        // host — the space ground (spaceTop) solid at the top,
        // fading down so text stays legible passing under the
        // floating logo. (vc73 Amendment 10: the DP-10 working
        // dim that used to be created here is REMOVED — no veil
        // is drawn over the chat while a turn is live.)
        chatHost = FrameLayout(this)
        threadHost?.addView(chatHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val scrim = View(this)
        val scrimGrad = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            // vc206 (Section D): the gradient's top colour rides
            // his fade level (NovaSettingsLook.fadeColor; at the
            // 100% default it is spaceTop() byte-identical).
            intArrayOf(NovaSettingsLook.fadeColor(NovaTheme.spaceTop()), android.graphics.Color.TRANSPARENT)
        )
        scrim.background = scrimGrad
        scrim.isClickable = false
        val scrimLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 190))
        scrimLp.gravity = Gravity.TOP
        threadHost?.addView(scrim, scrimLp)
        root.addView(column)
        // vc216 amendment 3 §OVERLAY: the top bar's root seat
        // — after the column, before the overlay host, so
        // every root child added later (the under-logo zone,
        // the step list, the new-message
        // pill) keeps its shipped order above the bar, and
        // the drawer (in the overlay host) still covers the
        // bar when open, exactly as shipped. The bar carries
        // no background of its own (it never did — its ground
        // was the column's flat colour showing through the
        // flow gap that no longer exists on chat); the
        // threadHost scrim above fades behind its mark.
        val topLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        topLp.gravity = Gravity.TOP
        root.addView(top, topLp)
        root.viewTreeObserver.addOnGlobalLayoutListener {
            applyChatHostBound()
        }
        // vc62 J5: NO aurora — the flat ground is the root's
        // solid colour and the chat host holds the thread only.

        // vc62 J6: the OVERLAY HOST — a full-size frame on root
        // above the column (added after the column and, since
        // vc216 amendment 3 §OVERLAY, after the floated top
        // bar, so the drawer and call overlays keep their
        // z-order above both). It hosts the side-panel
        // drawer, the Her overlay and the Monitor overlay; it
        // is touch-transparent while empty (children gone).
        overlayHost = FrameLayout(this)
        root.addView(overlayHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // vc59 (F3, 2026-11-16): WINDOW INSETS. targetSdk 35
        // enforces edge-to-edge and vc58 installed NO insets
        // handling anywhere (only the insetsController's bar
        // APPEARANCE in the old tab-bar renderer): on device the status bar
        // rode over the top bar (part of F2's missing call
        // pill) and the Android navigation bar sat ON the tab
        // bar, half-covering the tabs (screenshot 4645_0_v6r2).
        // This listener captures the systemBars insets and
        // applyWindowInsetsToChrome() turns them into chrome
        // padding — top inset over the top bar + logo header,
        // bottom inset inside the tab bar — in both navigation
        // modes (gesture + 3-button) and both themes. The
        // insets are returned unconsumed so dispatch continues.
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val sb = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                sysTopInset = sb.top
                // vc107 (target 28): below target 35 the framework's
                // decor-fits layout owns the nav-bar clearance again,
                // so the manual system-bottom leg stands down (it
                // would double the padding); at 35 the OS enforces
                // edge-to-edge and the leg is the clearance. The IME
                // leg below is captured separately and always flows.
                sysBottomInset = if (applicationInfo.targetSdkVersion >= 35) sb.bottom else 0
                // vc61 H5: the IME inset, read ALONGSIDE the
                // system bars — vc60 read systemBars only, so
                // under targetSdk 35 edge-to-edge (the window
                // does not resize; the manifest's adjustResize
                // is inert) the keyboard overlaid the composer.
                // applyWindowInsetsToChrome() lifts the whole
                // dock by this amount. The pre-30 branch below
                // never touches imeBottom (stays 0 — the legacy
                // resize path is unchanged there).
                val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
                imeBottom = ime.bottom
            } else {
                sysTopInset = insets.systemWindowInsetTop
                sysBottomInset = if (applicationInfo.targetSdkVersion >= 35) insets.systemWindowInsetBottom else 0
            }
            applyWindowInsetsToChrome()
            insets
        }

        // NO ISLAND ON THE FACE (owner order, 2026-11-16 08:46
        // EST — D11 full removal, superseding the 08:27
        // keep-and-auto-dismiss ruling): the islandcn-derived
        // live pill is not mounted anywhere on Nova's face — no
        // card, no compact pill, no transient appearance.
        // Connection state is announced in the thread
        // (announceLinkChange) — never as face furniture.

        // vc131: the floating logo overlay is RETIRED
        // entire — her mark now stands in the top bar's
        // centre zone (the headerMark site in the bar
        // construction above), in the column's normal flow,
        // so it can never draw over the thread and the
        // thread needs no clearance beneath it. The
        // nova-n-top asset is deleted with the site.
        // (vc216 amendment 3 §OVERLAY: the BAR itself —
        // the mark standing in it — floats on root over
        // the thread again, on the owner's word 2026-12-01
        // 21:40 EST; the thread runs to the very top
        // beneath it (vc217 §OVERLAY-FIX: the resting
        // writers carry chatTopInset() alone; the bar's
        // clearance, chatOverlayInset(), survives only as
        // the zone's seat offset inside its band term).
        // The vc131 retirement of the separate logo
        // overlay stands — no second mark was built; the
        // one mark rides the bar.)
        // The under-logo step line (owner's STEPS + HEADER
        // DISPLAY law, 2026-11-21; lane nova-underlogo): while
        // she performs, ONE doing-line pops up directly
        // underneath the mark. Its dress is the owner's
        // STEP-LINE LAW (2026-11-22): a soft pill BUBBLE —
        // struck by his vc214 amendment word (2026-12-01
        // 13:59 EST, "no bubble") and RESTORED by his
        // vc216 amendment 3 word (2026-12-01 21:45 EST:
        // "Add a bubble around the steps on top"): the line
        // rides INSIDE the pill — its words in LIGHT SILVER
        // #C9C9C9 (NovaUnderLogo.TEXT_ARGB) exactly as
        // before, the whole sentence always shown (never
        // truncated, never ellipsised; a long sentence
        // wraps). The dress seam is NovaUnderLogo
        // .doingLineDress (bubble = true, dot = true),
        // APPLIED at this build site below (the step-list
        // panel's own construction: rounded surfaceAlt +
        // hairline at BUBBLE_RADIUS_DP, BUBBLE_PAD_H/V
        // inside); tickChrome seats the dot — the braille
        // spinner — in the icon host while a step runs.
        // Built GONE here;
        // tickChrome drives it through NovaUnderLogo's seam,
        // and it disappears entirely when she finishes,
        // leaving the logo standing alone. Its seat derives
        // from the top bar's own bottom (the mark stands in
        // the bar: 8 + the mark + 8, plus the gap — see the
        // seat sites in buildFace below and
        // applyWindowInsetsToChrome), so it moves with the
        // mark's size and can never drift from it.
        val zone = LinearLayout(this)
        zone.orientation = LinearLayout.HORIZONTAL
        zone.gravity = Gravity.CENTER_VERTICAL
        zone.visibility = View.GONE
        // vc216 amendment 3 §TOP-BUBBLE: the dress, applied
        // from the seam — while doingLineDress().bubble
        // stands, the zone wears the pill (the step-list
        // panel's own construction, below): the surfaceAlt
        // fill rounded at BUBBLE_RADIUS_DP with the
        // hairline edge, the line padded inside it by
        // BUBBLE_PAD_H/V. The zone's measured height grows
        // by the padding, and the band + the step-list seat
        // both read zone.height measured — the taller zone
        // flows into both reservations with no constant to
        // re-derive. The bubble stands exactly while the
        // zone stands and goes with it.
        if (NovaUnderLogo.doingLineDress().bubble) {
            zone.background = NovaUi.rounded(NovaTheme.surfaceAlt(), NovaUnderLogo.BUBBLE_RADIUS_DP, this, NovaTheme.hairline())
            zone.setPadding(
                NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_H_DP), NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_V_DP),
                NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_H_DP), NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_V_DP)
            )
        }
        val zoneIconHost = FrameLayout(this)
        zone.addView(zoneIconHost, LinearLayout.LayoutParams(NovaUi.dp(this, 15), NovaUi.dp(this, 15)))
        // vc233 §STEPS-STEADY (owner, 2026-12-06 — build
        // 141: "take out the spinner from uptop"): the
        // dress carries no dot now — the icon host
        // collapses out of the bubble entirely, so the
        // pill carries the four-word line alone, centred.
        // (The drive's seating leg reads the same dress
        // and seats no spinner.)
        if (!NovaUnderLogo.doingLineDress().dot) {
            zoneIconHost.visibility = View.GONE
        }
        val zoneLine = NovaUi.text(this, "", 13f, NovaUnderLogo.TEXT_ARGB)
        zoneLine.gravity = Gravity.CENTER
        // vc230 §ONE-LINE-TO-SHOW (owner's settled word,
        // 2026-12-05 — build 138): the up-top showing line
        // is a SINGLE line, never wrapped — a long specific
        // (a whole terminal command) is cut with an ellipsis
        // to fit the one line; the full text stands in the
        // step's dropdown detail / record breakdown in the
        // chat. This supersedes the step-line law's
        // whole-sentence wrap form for the showing line.
        zoneLine.setSingleLine(true)
        zoneLine.maxLines = 1
        zoneLine.ellipsize = android.text.TextUtils.TruncateAt.END
        val zoneLineLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        zoneLineLp.leftMargin = if (NovaUnderLogo.doingLineDress().dot) NovaUi.dp(this, 7) else 0
        zone.addView(zoneLine, zoneLineLp)
        underLogoZone = zone
        underLogoIconHost = zoneIconHost
        underLogoLine = zoneLine
        // vc233 §STEPS-ATTACHED (owner, 2026-12-06 —
        // build 141; his precision the same morning: "The
        // bubble should attach to the word nova"; his join
        // detail: NO connector piece): the GLOW, built
        // beside the zone and added to the root BEFORE it,
        // so the standing order is the glow behind, the
        // bubble in front. The glow is the logo's own
        // colour (NovaTheme's logo cycle head) as a soft
        // radial wash centred on the join, wide enough to
        // spill across it onto the bubble's top edge — a
        // light field, not a piece of the joinery. THERE
        // IS NO NECK: the bubble itself is pulled up to
        // NovaUnderLogo's seat (zoneSeatDp — the word's
        // baseline plus the 6dp gap, vc237 §STEPS-DROP), so the bubble's own top
        // edge meets the WORD's baseline directly: one
        // continuous surface, emblem → word → bubble.
        // Built GONE; tickChrome stands it with the zone
        // and clears it with it.
        val glow = View(this)
        val cycleHead = NovaTheme.LOGO_CYCLE.first()
        val glowDrawable = android.graphics.drawable.GradientDrawable()
        glowDrawable.shape = android.graphics.drawable.GradientDrawable.OVAL
        glowDrawable.gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
        glowDrawable.colors = intArrayOf(
            android.graphics.Color.argb(
                100, android.graphics.Color.red(cycleHead),
                android.graphics.Color.green(cycleHead),
                android.graphics.Color.blue(cycleHead)
            ),
            android.graphics.Color.TRANSPARENT
        )
        glow.background = glowDrawable
        glow.visibility = View.GONE
        val glowLp = FrameLayout.LayoutParams(NovaUi.dp(this, 300), NovaUi.dp(this, 170))
        glowLp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        glowLp.topMargin = NovaUi.dp(this, NovaUnderLogo.zoneSeatDp()) - NovaUi.dp(this, 62)
        root.addView(glow, glowLp)
        underLogoGlow = glow
        val zoneLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        zoneLp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        // vc131 freeze reconciliation: the seat's first
        // estimate is the bar's bottom (84dp since vc215's
        // bigger mark — §ICON; it was 68dp with the 52dp
        // mark) plus the gap; applyWindowInsetsToChrome
        // re-seats it exactly once the system inset is
        // known (the mark stands in the bar now, not at
        // the old 52dp float). vc233 §STEPS-ATTACHED: the
        // figure itself now comes from NovaUnderLogo's
        // seat seam (zoneSeatDp) — the bubble pulled up to
        // the word's baseline, no connector between them.
        zoneLp.topMargin = NovaUi.dp(this, NovaUnderLogo.zoneSeatDp())
        root.addView(zone, zoneLp)
        // STEP LIST (step-list lane, 2026-11-29 — owner: "I
        // want the full list"; form = his screenshot of the
        // shipped pill, build 96): tapping the pill opens the
        // turn's FULL step list beneath it — a dark card in the
        // pill's own centred column and dress (the surfaceAlt
        // fill, the hairline edge, the bubble's radius), every
        // step of the turn in order with her words in full,
        // the step she is on lit and the finished ones dimmed
        // above it. The pill's shipped form is untouched — the
        // tap is its only new behaviour, and the same tap (or
        // the card's Close row) closes the list. Built GONE
        // here; tickChrome seats and drives it from the step
        // engine's record while it stands open.
        val slRows = LinearLayout(this)
        slRows.orientation = LinearLayout.VERTICAL
        slRows.setPadding(
            NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_H_DP), NovaUi.dp(this, 10),
            NovaUi.dp(this, NovaUnderLogo.BUBBLE_PAD_H_DP), NovaUi.dp(this, 10)
        )
        val slScroll = ScrollView(this)
        slScroll.background = NovaUi.rounded(NovaTheme.surfaceAlt(), NovaUnderLogo.BUBBLE_RADIUS_DP, this, NovaTheme.hairline())
        slScroll.addView(slRows, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        slScroll.visibility = View.GONE
        stepListPanel = slScroll
        stepListRowsBox = slRows
        val slLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        slLp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        slLp.topMargin = NovaUi.dp(this, 68 + NovaUnderLogo.GAP_DP)
        root.addView(slScroll, slLp)
        zone.isClickable = true
        zone.setOnClickListener { toggleStepList() }
        chromeHandler.post(chromeTick)

        // New-message jump button (INV-051, restyled vc58 D10):
        // Muse's form — a blue circle with a white ↓, floating
        // ABOVE the composer. It appears only when new content
        // lands while the owner has scrolled up (renderChat's
        // growth check), its tap is the only jump, and it
        // settles away otherwise. The shipped text pill was
        // anchored 132dp from the root's bottom with no
        // elevation, so the composer card (elevation 6) covered
        // its top half and it poked up from behind the card
        // permanently — his screenshot.
        // vc71 (GLASS): the disc is primary glass with onPrimary
        // ink — the UI fix pass's text-colour disc made the
        // white glyph near-invisible in Midnight (near-white on
        // near-white); the primary disc reads in both themes.
        val nmp = NovaUi.text(this, "↓", 17f, NovaTheme.onPrimary(), bold = true)
        nmp.gravity = Gravity.CENTER
        nmp.background = NovaUi.flatCircle(this, NovaTheme.primary())
        nmp.contentDescription = "Jump to latest"
        nmp.visibility = View.GONE
        nmp.setOnClickListener {
            chatWasAtBottom = true
            nmp.visibility = View.GONE
            // Stage B surface (scrollfix lane): the pill jumps
            // the standing RecyclerView to its last item — the
            // ScrollView fullScroll it replaces died with that
            // surface.
            chatRecycler?.post { pinChatToBottom() }
        }
        val nmpLp = FrameLayout.LayoutParams(NovaUi.dp(this, 38), NovaUi.dp(this, 38))
        nmpLp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        nmpLp.bottomMargin = NovaUi.dp(this, 150)
        root.addView(nmp, nmpLp)
        newMsgPill = nmp

        // BUILD 33 §GROUP-BUBBLE: the room's root seat —
        // the scrim first (a ~0.28-black veil over the
        // face; a tap closes the room), then the panel
        // itself: 12dp side margins, 12dp off the bottom,
        // 66% of the display high. Both start GONE; the
        // open/close motion drives them.
        val gScrim = View(this)
        gScrim.setBackgroundColor(NovaTheme.argb(0x47, 0, 0, 0))
        gScrim.visibility = View.GONE
        gScrim.setOnClickListener { closeGroupPanel() }
        root.addView(gScrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        groupScrim = gScrim
        val gPanelRoot = groupPanel
        if (gPanelRoot != null) {
            (gPanelRoot.parent as? ViewGroup)?.removeView(gPanelRoot)
            val bubbleLp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.66).toInt()
            )
            bubbleLp.gravity = Gravity.BOTTOM
            bubbleLp.leftMargin = NovaUi.dp(this, 12)
            bubbleLp.rightMargin = NovaUi.dp(this, 12)
            bubbleLp.bottomMargin = NovaUi.dp(this, 12)
            root.addView(gPanelRoot, bubbleLp)
        }

        setContentView(root)
        // vc59 (F3): request the first insets dispatch now the
        // face is attached, so the chrome padding lands with
        // the first frames instead of after a later relayout.
        root.requestApplyInsets()
        NovaChat.onTranscriptChanged = { runOnUiThread { if (screen == "chat") renderChat() } }
        // vc129: a book mutation re-renders the Book screen
        // when it is showing, and always fires the transcript
        // signal so a book card already sitting in the thread
        // re-renders from the live record in the same moment
        // (design §1.3 — one store, every surface).
        NovaBook.onBookChanged = {
            runOnUiThread {
                if (screen == "book" || screen == "bookCustomer") show(screen, screenArg)
            }
            NovaChat.onTranscriptChanged?.invoke()
        }
        NovaSteps.onLiveChanged = { scheduleChatRender() }
        // vc73 Amendment 9: the work panel auto-open wiring
        // that stood here is DELETED with the panel — a step
        // event now opens nothing; the live feed still drives
        // the in-chat render through onLiveChanged above.
        // vc60 G9: a thinking phase change (the box's birth
        // or death) bypasses the 150 ms coalescer — it paints
        // NOW, in the turn's first frame.
        NovaSteps.onThinkingPhaseChanged = { renderChatNow() }
        // vc62 J4 (RC-T3): thinking TEXT growth painted
        // through its own channel — a leading-edge throttled
        // immediate render (~120 ms).
        // vc132: that wiring is REMOVED with the Thinking
        // display itself (owner, 2026-11-20 20:46 EST — the
        // display is removed entire, in both modes). Thinking
        // text growth no longer paints anything; the episode
        // still collects in NovaSteps as the narration sink,
        // unrendered. onThinkingPhaseChanged above stays: a
        // phase change is still a render trigger for the
        // block around it.
        NovaSteps.onThinkingTextChanged = null
        NovaGate.onPendingChanged = {
            runOnUiThread { if (screen == "chat") renderChat() }
        }
        // gate build: a device-proof case summary waiting on
        // his decision re-renders the chat the same way — the
        // decision card is a live view over
        // NovaDeviceProofs.pending, never a stored message.
        NovaDeviceProofs.onPendingChanged = {
            runOnUiThread { if (screen == "chat") renderChat() }
        }
        // vc88 Change 21: the ONE pending-card consumer. Every
        // registry change (any family) re-derives both signals:
        // the shade entry — posted only through the
        // shouldNotify gate (something pending + he is NOT in
        // the app by the foreground marker + notifications on),
        // cancelled when the registry empties — and the header
        // REVIEW icon via a chat re-render. In the app there is
        // never a notification: the icon is the signal.
        NovaPendingCards.onChanged = {
            val appCtx = applicationContext
            if (NovaPendingCards.isEmpty()) {
                NovaNotify.cancelCardWaiting(appCtx)
            } else if (NovaPendingCards.shouldNotify(
                    NovaPendingCards.count(),
                    NovaPendingCards.markerFresh(appCtx),
                    NovaNotify.notificationsOn()
                )
            ) {
                NovaNotify.postCardWaiting(
                    appCtx,
                    NovaPendingCards.snapshot().firstOrNull()?.label ?: "Something for you"
                )
            }
            runOnUiThread {
                refreshReviewBtn()
                if (screen == "chat") renderChat()
            }
        }
        show("chat")
        // Backup self-heal report drain (close-selfheal.md §5.2):
        // any unrepairable report that could not land in chat
        // before the face existed is delivered now that it is up.
        NovaSelfHeal.deliverReports()
        // OAuth postbox drain (panel seat-3 B1 fix): a redirect
        // that cold-started the process through the legacy
        // activity was stashed by NovaBridgeHost — deliver it now
        // that the face and its bridge exist.
        NovaBridgeHost.drainPendingOAuth()
        // vc118-B (Track C0): the generic OAuth leg's standing
        // listener arms here too (idempotent; launch() also
        // arms it), so a cold return that restarts the process
        // mid-flow is consumed by NovaOAuth, not dropped.
        NovaOAuth.ensureListener()
        // vc117: shared-in text held from a cold-start (or a
        // gated onNewIntent) share delivers now that the face
        // and its account's store exist.
        deliverPendingSharedText()
        // ASSIST FACE: an assistant-call payload held by
        // NovaAssistIntake while no signed-in face existed
        // delivers now, through the same send funnel.
        deliverPendingAssist()
    }

    private val renderHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var renderQueued = false

    // ---------- top-centre chrome: logo header + chat inset ----------

    private val chromeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    // vc90 Change 2: the working-colours cycle phase field is
    // deleted with the cycle — nothing advances a logo phase.
    /** STEP LIST: the pill tap's toggle — open forces a
     *  rebuild on the next chrome tick; close hides the card
     *  at once. The card never opens itself: only his tap on
     *  the pill opens it (the vc73 work-panel auto-open stays
     *  deleted). */
    private fun toggleStepList() {
        if (stepListOpen) closeStepList() else {
            stepListOpen = true
            stepListSig = ""
            stepListPanel?.visibility = View.VISIBLE
        }
    }

    private fun closeStepList() {
        stepListOpen = false
        stepListSig = ""
        stepListRowCount = 0
        stepListPanel?.visibility = View.GONE
    }

    /** STEP LIST: render the record's rows into the card —
     *  EVERY row, in record order (nothing folded, no cap;
     *  the card scrolls past its height cap instead). Each row
     *  is the pill's own furniture at list scale: the step-kind
     *  icon in her blue beside her words in the step line's
     *  silver, the words standing WHOLE (wrapping, never
     *  truncated, never ellipsised — the step-line law's rule
     *  carried into the expansion). The step she is on stands
     *  lit at full strength; finished steps stand dimmed above
     *  it. A Close row ends the card. */
    private fun rebuildStepList(rows: List<NovaStepEngine.Row>) {
        val box = stepListRowsBox ?: return
        stepListRowCount = rows.size
        box.removeAllViews()
        for (row in rows) {
            val line = LinearLayout(this)
            line.orientation = LinearLayout.HORIZONTAL
            line.gravity = Gravity.TOP
            line.alpha = if (row.current) 1.0f else 0.55f
            val iconHost = FrameLayout(this)
            line.addView(iconHost, LinearLayout.LayoutParams(NovaUi.dp(this, 15), NovaUi.dp(this, 15)))
            if (row.icon.isNotEmpty()) {
                NovaUi.lineIcon(this, row.icon, 15, NovaUnderLogo.ICON_ARGB)?.let { iconHost.addView(it) }
            }
            val tv = NovaUi.text(this, row.words, 13f, NovaUnderLogo.TEXT_ARGB)
            val tvLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            tvLp.leftMargin = NovaUi.dp(this, 7)
            if (row.found.isNotEmpty()) {
                // vc216 §STEPS-INFORMATION: the step list row
                // shows the step's findings line under its
                // words.
                val col = LinearLayout(this)
                col.orientation = LinearLayout.VERTICAL
                col.addView(tv)
                col.addView(NovaUi.text(this, row.found, 12f, NovaUnderLogo.TEXT_ARGB))
                line.addView(col, tvLp)
            } else {
                line.addView(tv, tvLp)
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = NovaUi.dp(this, 6)
            box.addView(line, lp)
        }
        val close = NovaUi.text(this, "Close", 12f, NovaUnderLogo.TEXT_ARGB)
        close.gravity = Gravity.CENTER
        close.alpha = 0.7f
        close.setOnClickListener { closeStepList() }
        val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        clp.topMargin = NovaUi.dp(this, 10)
        box.addView(close, clp)
    }

    /** STEP LIST: seat the card in the pill's centred column,
     *  directly beneath the pill (the pill's own top seat plus
     *  its measured height plus a breath), at the column's
     *  width; its height holds the whole list up to a cap of
     *  just over half the screen — beyond the cap the card
     *  scrolls, so the list never covers the composer for
     *  good and every step stays reachable. */
    private fun seatStepList() {
        val panel = stepListPanel ?: return
        val zone = underLogoZone ?: return
        val lp = panel.layoutParams as? FrameLayout.LayoutParams ?: return
        val dm = resources.displayMetrics
        val wantW = (dm.widthPixels * 0.88f).toInt()
        if (lp.width != wantW) lp.width = wantW
        val zoneLp = zone.layoutParams as? FrameLayout.LayoutParams
        val top = (zoneLp?.topMargin ?: 0) + zone.height + NovaUi.dp(this, 6)
        if (lp.topMargin != top) lp.topMargin = top
        val box = stepListRowsBox
        if (box != null) {
            box.measure(
                View.MeasureSpec.makeMeasureSpec(wantW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val cap = (dm.heightPixels * 0.55f).toInt()
            val wantH = minOf(box.measuredHeight, cap)
            if (lp.height != wantH) lp.height = wantH
        }
        panel.layoutParams = lp
    }

    private val chromeTick = object : Runnable {
        override fun run() {
            tickChrome()
            chromeHandler.postDelayed(this, 150)
        }
    }

    // vc62 J5: the halo spin/breathe animators are DELETED
    // with the halo (owner law 2026-11-16 17:29 EST).
    // (vc90 Change 2: the logo image's hue cycle — the vc62
    // survivor — is now REMOVED too; the mark is never
    // animated in any state.)

    /** F1 (vc66): the captured insets, read-only for surfaces
     *  that build OUTSIDE the face column and outside this
     *  activity's chrome (NovaLogin's gate shell, which
     *  replaces the content view) — so they pad by the SAME
     *  captured values through the NovaInsets decision instead
     *  of re-reading window state of their own. Zero until the
     *  insets listener's first dispatch. */
    fun sysTopInsetPx(): Int = sysTopInset
    fun sysBottomInsetPx(): Int = sysBottomInset
    fun imeBottomPx(): Int = imeBottom

    /**
     * Apply the captured system-bar insets to the chrome
     * (vc59, F3, 2026-11-16): the top inset lifts the top bar
     * (two-lines button, title, call pill) and the logo header
     * clear of the status bar; the bottom inset pads INSIDE
     * the tab bar, so the whole bar — icons + labels — sits
     * above the navigation bar while its theme background
     * still paints the full strip to the screen edge. Called
     * by the insets listener on every dispatch and by
     * the insets listener, so the padding survives theme
     * repaints. With zero insets this restores exactly
     * the shipped base paddings — never a double pad.
     *
     * F1 (vc66, 2026-11-17): the bottom leg is now the
     * NovaInsets decision (max of the nav-bar and IME insets)
     * applied to EVERY full-height root this function can
     * reach — the face column, the slide-over drawer, and the
     * Her overlay box — because the tab bar that
     * used to carry the nav inset is gone (layout ruling L2)
     * and the IME-only column lift left every bottom control
     * under the navigation bar whenever the keyboard was down.
     */
    private fun applyWindowInsetsToChrome() {
        if (::topBar.isInitialized) {
            topBar.setPadding(NovaUi.dp(this, 16), NovaUi.dp(this, 8) + sysTopInset, NovaUi.dp(this, 16), NovaUi.dp(this, 8))
        }
        // vc131 freeze reconciliation: the under-logo step
        // zone re-anchors to the top bar's real bottom —
        // the mark stands in the bar now (its bottom edge
        // is the bar's: inset + 8 + 68 + 8 since vc215's
        // bigger mark — §ICON; it was 52 until this build),
        // so the zone's seat is the bar's bottom plus
        // NovaUnderLogo's GAP_DP, refreshed here where the
        // inset is known.
        underLogoZone?.let { zone ->
            val lp = zone.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                // vc233 §STEPS-ATTACHED: the seat is the
                // word's baseline (NovaUnderLogo's seam),
                // refreshed here where the inset is known —
                // the bubble stays joined to the word at
                // every inset.
                val seat = sysTopInset + NovaUi.dp(this, NovaUnderLogo.zoneSeatDp())
                if (lp.topMargin != seat) {
                    lp.topMargin = seat
                    zone.layoutParams = lp
                }
            }
        }
        // vc233 §STEPS-ATTACHED: the glow re-seats with
        // the zone on the same inset, centred on the same
        // join (the zone's seat less the same 62dp rise).
        underLogoGlow?.let { glow ->
            val lp = glow.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                val seat = sysTopInset + NovaUi.dp(this, NovaUnderLogo.zoneSeatDp()) -
                    NovaUi.dp(this, 62)
                if (lp.topMargin != seat) {
                    lp.topMargin = seat
                    glow.layoutParams = lp
                }
            }
        }
        // V14 DP-6 (keyboard dock -> v14): the K-4 behaviour is
        // REMOVED. There is no tab row to hide (L2 removed it),
        // and there is NO composer flush — the composer's
        // margins never collapse. The whole bottom stack
        // (composer stack) stays STACKED above
        // the IME as one block via the column's IME bottom
        // padding below, exactly v14's footer-above-keyboard
        // form.
        // vc107: the BOTTOM DOCK (terminal) IME-hide leg that
        // stood here — with vc104 Scope A's stand-down while
        // the panel's own input held focus — is REMOVED with
        // the terminal panel entire: there is no dock left
        // to hide for the keyboard.
        // F1 (vc66, owner A16 screenshots, 2026-11-17): the
        // COLUMN's bottom padding is the NovaInsets decision —
        // max(sysBottomInset, imeBottom), NOT the IME alone.
        // The vc61 H5 form padded by imeBottom only, so with
        // the keyboard DOWN the column (the WHOLE face below
        // the top bar: the chat composer stack, the docked
        // panels incl. the left dock's gear / Search / pencil
        // bottom row, and every
        // screenBox page) ended flush at the raw screen bottom
        // and the system navigation bar sat ON its bottom
        // controls — the vc59 tab bar that used to carry
        // sysBottomInset in its own padding was removed by
        // layout ruling L2 and the inset was never re-homed.
        // With the IME up the IME still rules: its inset is
        // measured from the screen bottom and already covers
        // the nav strip, so NovaInsets takes the max — never
        // a sum, which would double-count the strip.
        val col = faceColumn
        if (col != null) {
            val lift = NovaInsets.bottomClearance(sysBottomInset, imeBottom)
            if (col.paddingBottom != lift) {
                col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, lift)
            }
        }
        // UI S-2 (kept) + F1 (vc66): the DRAWER joins the same
        // inset flow, through the same NovaInsets decision.
        // Its bottom row (gear / Search / pencil — built by
        // NovaScreens.chatsList as the drawer's last child,
        // below its weight-1 ScrollView) clears the nav bar by
        // this bottom padding, and rides above the IME while
        // the drawer's create-space field is up.
        panelDrawer?.let { dr ->
            val drBottom = NovaInsets.bottomClearance(sysBottomInset, imeBottom)
            if (dr.paddingTop != sysTopInset || dr.paddingBottom != drBottom) {
                dr.setPadding(dr.paddingLeft, sysTopInset, dr.paddingRight, drBottom)
            }
        }
        // (The F1 HER-overlay inset block that stood here is
        // DELETED with her page — owner rider 2026-11-21.)
        // Keep the chat background full-bleed, while the
        // message list starts below the floating logo and a
        // small breathing gap. Older messages can scroll
        // beneath the translucent header scrim; the newest
        // message is readable from its first line at rest.
        // The bottom remains the 8dp settle gap because the
        // thread host is bounded above the composer.
        val list = chatRecycler
        if (list != null && list.paddingTop != chatTopInset()) {
            list.setPadding(list.paddingLeft, chatTopInset(), list.paddingRight, list.paddingBottom)
        }
        if (list != null) {
            val wantBottom = NovaUi.dp(this, 8)
            if (list.paddingBottom != wantBottom) {
                list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, wantBottom)
            }
        }
        applyChatHostBound()
        // vc96 Defect A: the IME one-shot pin that stood here
        // (a single posted fullScroll per insets dispatch,
        // racing the keyboard's own animation) is REMOVED —
        // an IME resize is a viewport height change, and the
        // follow pin re-pins on every such change while
        // following. On the Stage B surface (scrollfix lane)
        // that pin is the OnLayoutChangeListener installed
        // once on the standing RecyclerView at its creation
        // (ensureChatRecycler). One pin mechanism only, so
        // no future reader has to reason about two.
    }

        /**
     * The first chat row begins below the floated 84dp logo
     * bar, the system status inset, and a 12dp breathing gap.
     * The host and background remain full-bleed; this padding
     * only keeps message text out from under the logo at rest.
     */
    private fun chatTopInset(): Int = chatOverlayInset() + NovaUi.dp(this, 12)

    /**
     * vc216 amendment 3 §OVERLAY: the floated top bar's
     * clearance over the chat thread — the system top inset
     * plus the bar's own 84dp rect (8 + the 68dp mark + 8,
     * the vc215 §ICON geometry). vc217 §OVERLAY-FIX: this
     * seam no longer feeds the list's resting padding (the
     * resting writers carry chatTopInset() alone — the
     * thread starts at the very top, as previewed).
     * vc218 §TOP-FLOAT: its last geometry use — the zone's
     * band term in tickChrome — is retired by the owner's
     * word (the steps bubble floats; no band is reserved).
     * The seam stands as the named measure of the floated
     * bar's clearance, the figure the zone's and the menu
     * card's seats are cut from (their literals stand
     * untouched). Read live: sysTopInset is 0 until the
     * first insets dispatch, and every writer re-runs on
     * that dispatch.
     */
    private fun chatOverlayInset(): Int = sysTopInset + NovaUi.dp(this, 84)

    /**
     * vc62 J1: THE THREAD BOUND. Sizes the chat host so its
     * bottom edge IS the dock's top edge: host height =
     * root height − composerStackHeight(), top-anchored.
     * The ScrollView is MATCH_PARENT inside
     * the host, so bounding the host bounds everything the
     * thread can paint — no message can render below this
     * line, at any scroll position (vc61's full-screen host
     * + clipToPadding=false let items draw behind the dock;
     * padding only settled the LAST message at rest).
     * Called from the root's global-layout listener (every
     * layout pass — IME lift, G12 growth, pill/bar visibility
     * and inset changes all relayout), from renderChat and
     * from applyWindowInsetsToChrome(). No-ops before the
     * root is measured and when the height is already exact,
     * so it can never churn layout. Uses the SAME
     * composerStackHeight() helper as the new-message pill —
     * no second sum that could drift.
     */
    private fun applyChatHostBound() {
        // V14: the chat host is IN FLOW inside the chat
        // column's thread host (MATCH_PARENT) — the column's
        // own layout bounds it at both ends (header above,
        // composer below), so there is no manual height sum
        // left to apply. The function stays as the one named
        // door (renderChat / insets / the global-layout
        // listener all call it) and simply re-asserts the
        // MATCH_PARENT params if anything disturbed them.
        if (!::chatHost.isInitialized) return
        val lp = chatHost.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.topMargin = 0
            lp.bottomMargin = 0
            chatHost.layoutParams = lp
        }
        // vc216 amendment 3 §OVERLAY: the header spacer's
        // drive, on this same every-layout-pass door. The
        // bar floats on root; the spacer holds its old
        // column slot at 0 on the chat screen (the thread
        // rises to the screen top under the floated bar)
        // and at the bar's measured height — inset padding
        // included, the measured truth — on every other
        // screen, where the content still starts below the
        // bar exactly as shipped. While the bar itself
        // stands GONE (the chats screen), the slot is 0 as
        // shipped: a gone bar took no column space. Write-
        // only-when-different, like the re-assert above, so
        // it can never churn layout; before the bar's first
        // measure its height is 0 and the slot converges on
        // the next pass.
        val spacer = headerSpacer
        if (spacer != null && ::topBar.isInitialized) {
            val want = if (screen == "chat" || topBar.visibility != View.VISIBLE) 0 else topBar.height
            val slp = spacer.layoutParams as? LinearLayout.LayoutParams
            if (slp != null && slp.height != want) {
                slp.height = want
                spacer.layoutParams = slp
            }
        }
        // vc94 Defect 1, as corrected (Order 13): NO thread
        // reserve stands here. An interim vc94 form asserted
        // a logo reserve as the thread host's top margin on
        // this door; the owner's correction removed it
        // before freeze — the thread keeps its natural top,
        // messages flow underneath the (now correctly sized)
        // floating mark exactly as shipped, and the logo's
        // clearance lives in chatTopInset's list padding.
    }

    /**
     * vc60 G7: the floating bottom stack's measured height —
     * tab bar + composer (with its 18dp of margins) + model
     * bar + files pill, each only while visible. ONE helper
     * for every consumer: vc62 J1's thread bound (the chat
     * host ends at root height − this stack) and the
     * new-message pill's bottom margin. Measured heights
     * only — the tab bar already carries the system bottom
     * inset in its own padding, so it is never double-counted.
     * A grown composer (G12) is picked up automatically on
     * the next render because its height is measured.
     */
    private fun composerStackHeight(): Int {
        // V14: the floating stack the new-message pill must
        // clear, measured from the root's bottom edge: the
        // column's bottom clearance (F1/vc66: the NovaInsets
        // max of the nav-bar and IME insets, read live from
        // the column's padding) + the composer (with its live
        // margins) + model bar + files pill, each only while
        // visible. There is NO tab bar anymore (L2). Measured
        // heights only. vc66 composer invariance: the bottom
        // (terminal) dock was never in this sum — it lived
        // INSIDE the chat column ABOVE the composer
        // strip, so the strip the pill must clear begins at
        // the column's bottom edge (vc107: the dock is
        // removed entire; the sum is unchanged).
        var h = 0
        faceColumn?.let { h += it.paddingBottom }
        if (::composerBar.isInitialized && composerBar.visibility == View.VISIBLE) {
            val clp = composerBar.layoutParams as? LinearLayout.LayoutParams
            val margins = if (clp != null) clp.topMargin + clp.bottomMargin else NovaUi.dp(this, 18)
            h += composerBar.height + margins
        }
        if (::modelBar.isInitialized && modelBar.visibility == View.VISIBLE) {
            h += modelBar.height
        }
        // The Cabinet build (Episode 14 correction): no
        // context strip stands in this stack anymore — the
        // token count rides the model bar itself, whose
        // height is already counted above.
        if (::filesPillBar.isInitialized && filesPillBar.visibility == View.VISIBLE) {
            h += filesPillBar.height
        }
        // vc215 §STEPS-VSCODE: the seat dropdown, while it
        // stands open above the model bar, is in the stack
        // too — measured the same way.
        val sd = seatDrop
        if (sd != null && sd.visibility == View.VISIBLE) {
            h += sd.height
        }
        return h
    }

    /**
     * One chrome tick (150 ms): the logo header's visibility
     * and the new-message pill's stand-down. (vc90: the call
     * pill is removed with the in-chat voice call, Change 3a,
     * and the working-colours cycle with Change 2 — this tick
     * animates nothing.) Since the island's complete removal (2026-11-16
     * 08:46 EST) the header is the only top overlay there
     * is; since vc59 (F1) it is the bare logo with no capsule
     * and no card, and since vc60 (G3) nothing beneath it.
     * The thread's top inset is NOT this tick's business
     * anymore (G7: chatTopInset(), applied in renderChat and
     * applyWindowInsetsToChrome).
     */
    private fun tickChrome() {
        // vc214 amendment §STEPS (restored in vc341 from vc332):
        // the under-composer toggle shows the ONE standing
        // setting — when the same setting is flipped at its
        // Settings home, this tick re-reads it and the row is
        // rebuilt true.
        if (workLiveShown != null && workLiveShown != NovaPhoneHands.savedLive()) {
            refreshWorkLiveRow()
        }
        // vc83 item 1: the foreground-marker heartbeat — while
        // the face is resumed, the marker file stays fresh
        // (rewritten at most every 20 s; the receiver believes
        // it for 60 s). Piggybacked on this existing tick.
        if (faceResumed) {
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastMarkerWriteMs >= 20_000L) {
                lastMarkerWriteMs = nowMs
                NovaForegroundMarker.write(filesDir, screen)
            }
        }
        // vc73 Amendment 9: the FIX-C/FIX-G work-panel gate
        // block that stood here (watching the panel's open
        // state, closing an auto-opened panel under a fresh
        // gate ask) is DELETED with the panel — approval cards
        // now always land in the thread with nothing able to
        // open over them.
        // vc131: the header mark's visibility is show()'s
        // call now (chat only) — the mark stands in the top
        // bar's centre zone, in flow, so the overlay
        // stand-down terms that guarded the old root-level
        // floating logo (overlay up / side panel open) are
        // retired with it: in-flow furniture cannot paint
        // over a drawer or an overlay.
        // vc206 (Section E): the group sheet's chrome — it
        // force-closes off the chat screen, and a thread
        // change while it stands open rebuilds it at the
        // last message.
        try {
            if (screen != "chat" && groupPanelOpen) closeGroupPanel()
            if (screen == "chat" && groupChatModeOn) refreshGroupBtn()
            if (groupPanelOpen && groupPanelDm == null && (NovaGroupChat.threadVersion != groupShownVersion || groupShownChat != NovaChat.activeChat().optString("id"))) {
                refreshGroupPanel(scrollToEnd = true)
            }
            // BUILD 31 §GROUP-DM: an open DM view rides
            // the same tick on its member's thread version
            // (either DM core's counter).
            if (groupPanelOpen && groupPanelDm != null) {
                val v = if (groupPanelDm == NovaGroupChat.SPEAKER_OPENCODE) {
                    NovaOpenCodeDirect.threadVersion
                } else {
                    NovaGroupDm.threadVersion
                }
                if (v != dmShownVersion) refreshGroupPanel(scrollToEnd = true)
            }
            // BUILD 31 (room additions): the room floor
            // rides the same tick on the job board's
            // version and the standing asks' signature —
            // a job taken or settled, an ask landed or
            // answered (at either door), rebuilds the room.
            // The OpenCode DM's board job settles here,
            // when its core's running flag falls.
            if (groupPanelOpen && groupPanelDm == null) {
                val pendingDmJob = dmBoardJob
                if (pendingDmJob != null && !NovaOpenCodeDirect.running) {
                    NovaRoomJobs.settle(pendingDmJob)
                    dmBoardJob = null
                }
                if (NovaRoomJobs.version != boardShownVersion ||
                    roomAsksSignature() != roomAsksSig
                ) {
                    refreshGroupPanel(scrollToEnd = false)
                }
            }
            // BUILD 33 §GROUP-BUBBLE — the pop watch: the
            // three thread versions are tracked every tick
            // (primed on the first tick, so history never
            // pops). On a move while the panel is closed
            // on the chat screen, the newest message across
            // the room floor, the OpenCode direct thread
            // and every DM thread decides: a member
            // arrival newer than the seen watermark opens
            // the bubble (into the member's DM when the
            // newest is a DM); anything else newer than
            // the watermark accrues unread for the badge.
            // The watermark + unread clear on open.
            val popGroupV = NovaGroupChat.threadVersion
            val popDmV = NovaGroupDm.threadVersion
            val popOcV = NovaOpenCodeDirect.threadVersion
            if (!groupPopPrimed) {
                groupWatchGroupVersion = popGroupV
                groupWatchDmVersion = popDmV
                groupWatchOcVersion = popOcV
                groupSeenWatermark = newestGroupArrivalTs()
                groupPopPrimed = true
            } else {
                val popMoved = popGroupV != groupWatchGroupVersion ||
                    popDmV != groupWatchDmVersion ||
                    popOcV != groupWatchOcVersion
                groupWatchGroupVersion = popGroupV
                groupWatchDmVersion = popDmV
                groupWatchOcVersion = popOcV
                if (popMoved && !groupPanelOpen && screen == "chat") {
                    val newest = newestGroupArrival()
                    if (newest != null && newest.ts > groupSeenWatermark) {
                        if (NovaGroupChat.memberArrivalPops(newest.speaker)) {
                            groupSeenWatermark = newest.ts
                            groupUnread++
                            refreshGroupBtn()
                        } else {
                            groupSeenWatermark = newest.ts
                            groupUnread++
                            refreshGroupBtn()
                        }
                    }
                }
            }
        } catch (e: Exception) { }
        // vc225 §PANEL-PHONE-ICON + LEG 5: the call pill
        // stands only on the chat screen and only while a
        // live session is actually running — off the chat,
        // or with the session gone (hung up, errored, or
        // refused), it closes; it can never pose as live.
        // The same tick consumes a pending consented capture
        // request (Leg 5): a camera request fires the
        // existing camera road. A screen request fires the
        // live display's held frame — vc235 (build 143)
        // wired the MediaProjection consent flow it waited
        // for, and NovaLiveCapture admits the request only
        // while that consented session is capturing.
        try {
            if (callPillOpen && (screen != "chat" || !NovaLiveService.isLive())) closeCallPill()
            val pendingCapture = NovaLiveCapture.takePending()
            if (pendingCapture != null) {
                if (pendingCapture.optString("kind", "") == "camera") startCameraCapture()
                else if (pendingCapture.optString("kind", "") == "screen") deliverLiveDisplayCapture()
            }
        } catch (e: Exception) { }
        // The under-logo step line rides the same tick (lane
        // nova-underlogo): the zone reads NovaSteps' UI read —
        // the same steps the chat face shows — takes the last
        // RUNNING renderable step, and shows its line through
        // NovaUnderLogo's seam while the mark stands and she
        // works; the moment no step runs (or the mark stands
        // down) the zone is GONE entire. The zone keys off she
        // is working — no mode state is consulted (owner,
        // 2026-11-21 19:59 EST: the Plan/Build mode is removed;
        // its removal lands in the unified-loop build ahead of
        // this lane's freeze, and this drive never read the
        // mode for the zone). A running step whose line cannot
        // be named shows nothing: the nameability folds into
        // the predicate's running term, so a banned or empty
        // word never rides the zone.
        underLogoZone?.let { zone ->
            // BUILD 29 LEG 3: the zone keys off the mark's
            // SEAT standing in the bar (not GONE), not off
            // the mark being drawn — since leg 3 the mark
            // itself stands only till the first message,
            // while this zone (the steps display's up-top
            // home) keeps its shipped behaviour in every
            // state: on the chat the seat stands (VISIBLE or
            // INVISIBLE), off the chat it does not.
            val logoUp = headerMarkImg?.visibility != View.GONE
            var runningLine = ""
            var runningStepLine = false
            var runningIcon = ""
            if (logoUp) {
                // STEPS-FEED FIX (2026-11-25, monitor Episode
                // 25): the line is fed FIRST from the chat's
                // running jobs' per-job records
                // (NovaChat.zoneStepFor — the composite rule:
                // the first running job's current step). The
                // face-scoped UI read below carries only the
                // face owner's steps, so a job running in
                // parallel behind the face's own turn never
                // reached this line on the shipped road — only
                // the face turn's steps came (owner's phone,
                // build 74). The steps() read stands as the
                // fallback for every road that already fed the
                // line (wire / door-term / idle steps);
                // zoneLine / shouldShow / the hold below are
                // untouched.
                // STEPS-FIX-ALL (2026-11-25, Gap 2 of the
                // owner's fix-all order): when NO tool step
                // runs anywhere the zone reads, the thinking
                // feeder stands behind both reads — a live
                // job's thinking/model phase (a running
                // brain/model step, or its open thinking
                // episode) holds the line in the phase's own
                // word, under the same zoneLine / hold rules,
                // instead of the line standing empty while
                // work is live. A real deed from either read
                // above always outranks the phase.
                val zoneChatId = NovaChat.activeChat().optString("id")
                // BUILD 149 §UPTOP-BUBBLE-STAYS + §UPTOP-SPECIFIC
                // (owner, 2026-12-07 13:26 EST): the step read
                // and the thinking feeder are taken SEPARATELY
                // from here on. The shipped chain folded them
                // into one `running`, so every gap between two
                // tool steps handed the bubble to the feeder's
                // generic phase line — or, with no feeder step
                // standing, cleared the zone outright — and
                // the swap hold ran from the feeder's line, so
                // a short step's own line could live and
                // settle without ever standing up top. The
                // tick's line is now chosen by NovaUnderLogo
                // .gapLine from the separated reads: the
                // running step's own line (vc233 §STEPS-STEADY
                // stands — NovaStepsView.stepLineText of the
                // step's record, the SAME string the in-chat
                // live line reads); the standing line held
                // across the gap while the job is open (the
                // bubble never leaves the screen between
                // steps); the feeder's phase line (the shipped
                // lineFor road — brain/model steps never
                // render in the thread; their line is the
                // phase word, not a deed) only before the
                // job's first step has stood.
                val stepStep = NovaChat.zoneStepFor(zoneChatId)
                    ?: NovaSteps.steps().lastOrNull {
                        it.state == "running" && NovaStepsView.stepRendersInThread(it.type)
                    }
                val stepLine = stepStep?.let { NovaStepsView.stepLineText(it.toJson()) } ?: ""
                val feederStep = if (stepStep == null) NovaChat.zoneThinkingStepFor(zoneChatId) else null
                val feederLine = feederStep?.let {
                    NovaUnderLogo.lineFor(it.doing, it.title, it.type, it.icon)
                } ?: ""
                runningLine = NovaUnderLogo.gapLine(
                    stepLine, underLogoShownText, NovaChat.workOpen, feederLine
                )
                runningStepLine = stepLine.isNotEmpty() && runningLine == stepLine
                if (runningLine.isNotEmpty()) {
                    runningIcon = when {
                        runningStepLine ->
                            stepStep?.let { NovaStepsView.stepIconResFor(it.type, it.icon) } ?: ""
                        runningLine == underLogoShownText && underLogoShownText.isNotEmpty() ->
                            underLogoShownIcon
                        else ->
                            feederStep?.let { NovaStepsView.stepIconResFor(it.type, it.icon) } ?: ""
                    }
                }
            }
            // SHARPENING FREEZE (owner, 2026-11-22 17:47 EST —
            // "But it disappears fast"): the shown line is
            // decided by NovaUnderLogo.zoneLine, not by the
            // running step alone. The shipped form hid the
            // zone the moment no step was running — every gap
            // between steps (a brain round, a settle) and
            // every finish blanked it instantly and reset the
            // hold stamp, so the 5 s hold governed swaps that
            // rarely got to happen and the line flashed. Now:
            // a gap keeps the last line standing, the swap
            // hold spans the gaps (the stamp survives them),
            // and the final line stands until the turn's
            // answer has rendered into the chat.
            // EPISODE 60 (build 105 — owner, 2026-11-29
            // 16:06 EST: "switch back to the steps or it
            // disappears"): that retention is superseded by
            // his newest word. zoneLine now returns the
            // running step's line or nothing — a gap clears
            // the zone (and resets the hold stamp below), a
            // running step's line still swaps under the 5 s
            // hold. The anchor + completion-speech scan
            // below still run and still feed the call (the
            // Episode 51 seams stand in source); they no
            // longer hold the line.
            val zoneMsgs = NovaChat.messages()
            var newestNovaId = ""
            for (mi in zoneMsgs.length() - 1 downTo 0) {
                val mm = zoneMsgs.optJSONObject(mi) ?: continue
                // EPISODE 51 FIX (2026-11-27): the scan takes
                // her COMPLETION SPEECH (NovaUnderLogo
                // .isCompletionSpeech — her "nova" answers AND
                // the "note" finishes the automation /
                // background-agent road speaks, NovaConfirm /
                // noteWithIdleSteps), not "nova" alone. That
                // road posts no "nova" answer, so the nova-only
                // scan left answerRendered false forever and
                // the pill froze on the automation's last step
                // after the work itself had settled.
                if (NovaUnderLogo.isCompletionSpeech(mm.optString("kind"))) { newestNovaId = mm.optString("id"); break }
            }
            if (underLogoShownSince == 0L && runningLine.isNotEmpty()) {
                // First show of a turn: anchor on her newest
                // message as the turn begins.
                underLogoTurnAnchor = newestNovaId
            }
            val line = NovaUnderLogo.zoneLine(
                // nova-concurrent lane: the hold's live term is
                // workOpen (any turn RUNNING or PENDING — the
                // work display's terminal condition, SPEC-SLOT64
                // §4: the line stands until the LAST open job,
                // queued jobs included, reaches a terminal
                // state), not busy (running only).
                // Episode 60 (build 105): zoneLine decides on
                // the running line alone now; these terms still
                // feed the call — the seams stand in source —
                // but they no longer hold the line.
                runningLine, underLogoShownText, NovaChat.workOpen,
                NovaUnderLogo.answerRendered(newestNovaId, underLogoTurnAnchor)
            )
            val iconRes = if (runningLine.isNotEmpty() && line == runningLine) runningIcon else underLogoShownIcon
            // vc205 (build 113 — owner, 2026-11-30 06:06 EST:
            // "the steps covered the panel"): the zone is a
            // root child seated ABOVE the overlay host, so
            // while the side panel stands open the pill would
            // paint over the drawer and its scrim. The zone
            // takes the jump pill's stand-down (UI S-1, below):
            // while any overlay is up the zone does not show.
            // The stand-down is a visibility override ONLY —
            // when the overlay is the failing term the clear
            // below does NOT run, so the hold stamps and the
            // shown line survive the panel's whole visit and
            // the pill returns exactly as it stood when the
            // panel closes.
            val overlayUp = anyOverlayOpen()
            // vc215 §STEPS-VSCODE (toggle homes): the up-top
            // line is the work display's OFF home — while the
            // "Show her work live" switch is ON, the rail in
            // the chat is the ONE home and this zone never
            // runs. In 122 the zone was never gated by the
            // switch, so both homes could run at once (his
            // 122 screenshot: the doing-line up top with the
            // switch ON). The gate is the switch itself, read
            // live each tick — a mid-job flip stands this
            // zone down (and the chat rail up) on the flip.
            val show = NovaUnderLogo.shouldShow(
                screen == "chat", logoUp, line.isNotEmpty()
            ) && !overlayUp && !NovaPhoneHands.savedLive()
            if (!show) {
                // The zone clears when zoneLine returns no
                // line — no step running (Episode 60, build
                // 105: the pill never parks on the last line)
                // — or when the mark/screen stood down. The
                // stamps reset with the clear, so the next
                // step's line shows at once when work resumes.
                if (zone.visibility != View.GONE) zone.visibility = View.GONE
                // vc233 §STEPS-ATTACHED: the glow goes with
                // the zone — the join exists only while the
                // bubble stands.
                underLogoGlow?.let { if (it.visibility != View.GONE) it.visibility = View.GONE }
                // Keep the logo clearance while the work
                // bubble is hidden; its visibility does not
                // change the message list's resting geometry.
                // The list's top padding stands at the
                // resting value, chatTopInset() alone — the
                // same value the show branch asserts under
                // vc218 §TOP-FLOAT (the bubble floats; no
                // band is reserved while it stands, and none
                // lifts when it clears). (vc217 §OVERLAY-FIX:
                // the vc216 resting growth by
                // chatOverlayInset() is removed at BOTH
                // resting writers — the thread returns to the
                // very top under the floated logo.)
                chatRecycler?.let { bandList ->
                    if (bandList.paddingTop != chatTopInset()) {
                        bandList.setPadding(
                            bandList.paddingLeft, chatTopInset(),
                            bandList.paddingRight, bandList.paddingBottom
                        )
                    }
                }
                if (!overlayUp) {
                    underLogoShownText = ""
                    underLogoShownStepLine = false
                    underLogoShownIcon = ""
                    underLogoShownSince = 0L
                    underLogoTurnAnchor = ""
                }
            } else {
                // OWNER PACE — the top part's speed dial
                // (2026-11-22: nominal hold 2.0 s; -.2 →
                // 2.5 s at 04:31 EST; -1 → 5.0 s at 04:32
                // EST, the standing figure): the shown
                // (line, icon) pair holds for at least
                // NovaUnderLogo.MIN_HOLD_MS before the next
                // step's pair replaces it: the line changes
                // when the step changes, and never flickers
                // through faster steps. The first line of a turn shows
                // at once (nothing stands, so the hold is
                // already expired); this chrome tick revisits
                // the swap until it lands.
                val nowMs = System.currentTimeMillis()
                // BUILD 149 §UPTOP-SPECIFIC: the swap's due
                // rule is NovaUnderLogo.swapDue — the hold
                // above still governs step-to-step swaps,
                // but a step's own line never waits out a
                // hold the feeder's phase line imposed.
                if ((line != underLogoShownText || iconRes != underLogoShownIcon) &&
                    NovaUnderLogo.swapDue(
                        underLogoShownSince, nowMs, runningStepLine, underLogoShownStepLine
                    )
                ) {
                    // vc215 §STEPS-VSCODE: the up-top line
                    // FADES through each step (his settled
                    // form for this home — one bare line,
                    // fading through the current step): every
                    // swap lands as a fade-in from a dip,
                    // never a hard cut.
                    // vc230 §STEP-DWELL: the fade eases slower
                    // with the new ~4 s dwell (240 ms → 600 ms)
                    // — the swap breathes at the pace the line
                    // now stands.
                    // vc233 §STEPS-STEADY (owner, 2026-12-06 —
                    // build 141: "it should do exactly like
                    // yours does it doesn't disappear or
                    // fade"): THE FADE IS REMOVED. The swap is
                    // a HARD CUT — the text is set in this same
                    // tick at full strength, the current step
                    // standing steady until the next replaces
                    // it in the same frame; the bubble itself
                    // never disappears while a job runs (the
                    // zoneLine discipline above already clears
                    // it only when no step stands).
                    underLogoLine?.text = line
                    // THE BUBBLE ITEM (owner, 2026-11-25
                    // 23:05 EST): the swap and the zone's
                    // re-measure are ONE step — the zone is
                    // laid out again from the line it now
                    // holds, in the same tick, so the pill
                    // is always the box of the CURRENT
                    // sentence, never of the line before it.
                    zone.requestLayout()
                    underLogoShownText = line
                    underLogoShownStepLine = runningStepLine
                    underLogoShownSince = nowMs
                    if (iconRes != underLogoShownIcon) {
                        underLogoShownIcon = iconRes
                        underLogoIconHost?.removeAllViews()
                        // vc233 §STEPS-STEADY: the dress
                        // carries no dot — no spinner is
                        // seated in the under-logo slot at
                        // all; the bubble carries the line
                        // alone. (The seating below stands
                        // for the dress's dot form, should
                        // his word ever restore it.)
                        if (iconRes.isNotEmpty() && NovaUnderLogo.doingLineDress().dot) {
                            // vc215 §ICON: the doing-line's
                            // mark is the braille spinner —
                            // the ONE working icon, turning
                            // through her logo colours in the
                            // host while a step's line stands.
                            // (NovaUnderLogo.doingLineDress —
                            // the dot, no step-kind icon: the
                            // dress's dot is this spinner
                            // since vc215; in 122 it stood
                            // still as a filled circle. The
                            // bubble is the zone's own dress,
                            // applied at its build site.)
                            val spinLp = FrameLayout.LayoutParams(NovaUi.dp(this, 15), NovaUi.dp(this, 15))
                            spinLp.gravity = Gravity.CENTER
                            underLogoIconHost?.addView(BrailleSpinnerView(this), spinLp)
                        }
                    }
                }
                if (zone.visibility != View.VISIBLE) {
                    zone.visibility = View.VISIBLE
                    // vc233 §STEPS-ATTACHED: the glow
                    // stands with the zone — glow behind,
                    // the bubble in front of it, joined to
                    // the word above.
                    underLogoGlow?.let { if (it.visibility != View.VISIBLE) it.visibility = View.VISIBLE }
                    // vc215 (the 122 clipping defect): the
                    // zone stands IN FRONT — brought to the
                    // root's front as it shows, so no root
                    // child seated after it can paint over
                    // the line. vc233: the glow comes
                    // forward in the same pass, just behind
                    // the bubble, so the join paints whole
                    // and the bubble still fronts it.
                    val rootGroup = zone.parent as? ViewGroup
                    if (rootGroup != null) {
                        underLogoGlow?.let { rootGroup.bringChildToFront(it) }
                        rootGroup.bringChildToFront(zone)
                    }
                }
                // vc218 §TOP-FLOAT (owner's tap, 2026-12-02
                // 06:51 EST: "The messages have to flow
                // underneath the steps up top as well —
                // overlay like the messages"): THE BAND
                // RESERVATION IS RETIRED. Through vc217 the
                // list's top padding grew by the zone's band
                // while the zone stood (the vc215 clipping
                // law; vc217's RP-217-B1 kept the term
                // standing as the zone's seat reservation).
                // The owner's word supersedes that call: the
                // steps bubble now FLOATS over the thread the
                // way her logo does — the thread's geometry
                // treats the zone as overlay, no reserved
                // band holds the thread down for it, and
                // messages scroll underneath the bubble while
                // it stands. The clipping fear is answered by
                // the bubble's own dress (the §TOP-BUBBLE
                // pill, standing in front) + the standing
                // fade scrim over the thread top — not by
                // layout reservation. So while the zone
                // stands, this branch asserts the SAME
                // same logo clearance as the clear branch;
                // the bubble never changes the resting inset.
                chatRecycler?.let { floatList ->
                    if (floatList.paddingTop != chatTopInset()) {
                        floatList.setPadding(
                            floatList.paddingLeft, chatTopInset(),
                            floatList.paddingRight, floatList.paddingBottom
                        )
                    }
                }
            }
        }
        // STEP LIST drive (step-list lane): while the list
        // stands open it re-reads the step engine's record on
        // this same tick — a step lands in the list the tick it
        // lands in the record, and a running step's growing
        // words grow in its row.
        // EPISODE 60 (build 105): the pill itself now clears
        // at every step gap, so the pill's momentary
        // visibility can no longer be the list's stand term —
        // the list would close at the first gap mid-turn.
        // The stand term is the turn's open work instead:
        // the list closes when the work is done AND the pill
        // is gone (the turn's end, as before), or off the
        // chat screen, or under an overlay. The list's own
        // law is unchanged; only its proxy for "the turn
        // stands" moved with the pill's new law.
        // vc224 §STEPS-STAY (owner's phone report on build
        // 32, 2026-12-03 05:51 EST — the steps are the job's
        // record and a record does not leave at the finish):
        // the turn's-end close term above is SUPERSEDED. The
        // list now closes only off the chat screen or under
        // an overlay (the jump pill's stand-down terms) — or
        // by his own hand (the Close row, the pill's tap).
        // And the settle drains the live ledger the list
        // reads (NovaSteps.drainSettledEpisodes), so a
        // drained read must not empty a list already standing
        // with the finished turn's rows: while
        // NovaUnderLogo.stepListFreezes holds, the standing
        // rows keep standing exactly as they stood at the
        // finish, until the next turn's first step lands and
        // the rebuild resumes.
        if (stepListOpen) {
            if (screen != "chat" || anyOverlayOpen()) {
                closeStepList()
            } else {
                val rows = NovaStepEngine.rows(NovaStepEngine.faceRecord())
                if (!NovaUnderLogo.stepListFreezes(rows.size, stepListRowCount)) {
                    val sig = rows.joinToString("|") { it.id + ":" + it.state + ":" + it.words.length + ":" + it.words.hashCode() }
                    if (sig != stepListSig) {
                        stepListSig = sig
                        rebuildStepList(rows)
                    }
                }
                seatStepList()
            }
        }
        // UI S-1 (W-BEHAVIOR census): the jump-to-latest pill
        // is the OTHER root-level child above the overlay
        // host — it gets the logo's same stand-down: while
        // any overlay is open it is hidden (and so
        // non-interactive; a GONE view takes no taps), never
        // floating over the drawer / Her / Monitor overlays
        // with a live tap that scrolls the hidden thread.
        // renderChat's pill logic carries the same guard, so
        // a re-render under an open overlay cannot re-arm it
        // between ticks either.
        // vc70 (EB-PAGE): the stand-down also covers leaving
        // the chat screen — the pill is chat furniture, and
        // neither show() nor renderChat (chat-guarded) hid it
        // on a settings page, so a pill armed on chat could
        // linger over one. renderChat re-arms it on chat.
        if (anyOverlayOpen() || screen != "chat") newMsgPill?.let { if (it.visibility != View.GONE) it.visibility = View.GONE }
        // vc90 Change 4: the vc66 F4 pill stand-down for the
        // AppFlow preview stood here — deleted with the
        // preview entire (the vc73 Amendment 9 work-panel
        // term beside it went with that panel in vc73).
        // vc90 Change 2 (owner order 2026-11-18 20:44 EST —
        // "stop the glowing on the logo when she's working"):
        // the working-colours cycle is REMOVED entire. The
        // history it supersedes: F-Y/F-Z (2026-11-16) cycled
        // the logo image through its own hues while she
        // worked; DP-18 widened that to a full 360° cycle with
        // a glow halo. Both are gone. The mark now sits in its
        // own colours in EVERY state — this tick never sets a
        // colour filter on it and no glow view exists — and
        // her working state is carried by the steps and the
        // status line, not by the logo. The clearColorFilter
        // below is the standing guard: no state of the app can
        // leave a filter on the mark.
        // vc73 Amendment 10: this tick no longer drives any
        // dim — the DP-10 working veil is removed entirely, so
        // the chat column keeps its normal appearance for the
        // whole turn. (vc90 Change 2: the tick now drives NO
        // working-state treatment of the logo at all.)
        // vc60 G7: this tick no longer touches the thread's
        // padding at all — the top inset is chatTopInset(),
        // applied at list creation in renderChat and
        // re-applied by applyWindowInsetsToChrome() when the
        // system insets change. The tick keeps only the
        // header's visibility (vc90: and the logo's standing
        // no-filter guard).
    }

    // vc90 Change 3a deleted the onRequestPermissionsResult
    // override that stood here (vc60 G10 — it existed only to
    // resume the in-chat voice call after its mic answer).
    // vc90 Change 1 brings the override back for ONE code:
    // the Termux RUN_COMMAND request below. Other permission
    // requests in this build stay fire-and-forget at their
    // own sites.
    // vc102: the override now serves TWO codes — the Termux
    // request (its result delegated to the permission door,
    // Scope B) and the link scan's camera request 9023
    // (Scope A).
    // vc107: the Termux leg is REMOVED ENTIRE with the
    // Termux bridge — its request code, its request
    // function and the permission door's result delegation
    // are deleted; the override survives for its remaining
    // tenant, the link scan's camera request 9023.

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        // vc102 Scope A: the link scan's camera answer lands
        // in NovaLinkScan, which owns the scan flow.
        if (requestCode == 9023) {
            NovaLinkScan.onPermissionResult(this, granted)
        }
        // vc225 §PANEL-PHONE-ICON: the live session's mic
        // answer. A grant starts the session + opens the
        // pill (the phone icon's tap asked for it); a denial
        // is named in the thread and nothing starts.
        if (requestCode == 9102) {
            val micAsked = permissions.contains(android.Manifest.permission.RECORD_AUDIO)
            if (granted && micAsked) {
                startLiveSessionAndPill()
            } else if (micAsked) {
                NovaChat.surfaceNote("Live voice did not start: the microphone permission is off. Grant it in Settings › Apps › Nova › Permissions, then tap the phone icon again.")
            }
        }
        // vc140 (A3, MIC-INSPECTION §5.3): the bridge's
        // permission asks ride request code 42, whose result
        // was consumed NOWHERE — a grant never resumed the
        // dictation that asked, and a permanent denial
        // looped the bridge's "I asked Android for it" line
        // while no prompt could ever appear. Consume it: a
        // grant on the dictation road resumes dictation (the
        // granted tap is the last tap; the bridge flags
        // which asks were dictation's, so a voice-note grant
        // never starts dictation); a microphone denial with
        // no rationale left to show is the permanent state
        // and is answered with the Settings road, out loud.
        if (requestCode == 42) {
            val micAsked = permissions.contains(android.Manifest.permission.RECORD_AUDIO)
            if (granted) {
                if (NovaBridgeHost.bridge?.consumeDictationPermPending() == true) {
                    startDictationRouted()
                }
            } else if (micAsked &&
                !shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)
            ) {
                NovaChat.surfaceNote("The microphone did not start: its permission is off and Android won't show the prompt again. Grant it in Settings › Apps › Nova › Permissions, then try the mic again.")
            }
        }
        if (requestCode == 1003) {
            val smsGranted = permissions.indices.any { i ->
                permissions[i] == android.Manifest.permission.RECEIVE_SMS &&
                    grantResults.getOrNull(i) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
            if (screen == "setpage" && settingsPageKey == "notifications") {
                show("setpage", settingsPageKey)
            }
            if (smsGranted) {
                NovaChat.surfaceNote("SMS inbox monitoring is on. New incoming texts can now be captured in this signed-in account's inbox.")
            } else if (!shouldShowRequestPermissionRationale(android.Manifest.permission.RECEIVE_SMS)) {
                NovaChat.surfaceNote("SMS inbox monitoring is still off. Android blocked the permission; open Settings › Apps › Nova › Permissions and allow SMS.")
            }
        }
    }

    /**
     * vc102 Scope C: the pending card's action door — the
     * card fires the SAME door the chat flow fires, never a
     * second path.
     * vc107: its only action kind (the Termux permission
     * kind — the Scope B diagnosis re-run) is REMOVED with the Termux
     * bridge — no action kinds remain on this door. The
     * pending-card machinery itself stays, so the door
     * stands as an honest no-op for any kind it is handed.
     * (vc206: the vc103 direct pairing, named here as a
     * remaining tenant in vc107's note, is REMOVED with the
     * helper whole — no tenants remain.)
     */
    fun runPendingAction(kind: String) {
        // vc107: no pending-action kinds remain — see above.
    }

    /** vc83 item 1: true between onResume and onPause —
     *  the face's own resumed truth, driving the marker
     *  heartbeat and the show()-time marker refresh. */
    private var faceResumed: Boolean = false

    /** vc83 item 1: when the foreground marker was last
     *  written (the 20 s heartbeat throttle). */
    private var lastMarkerWriteMs: Long = 0L

    /**
     * vc60 G11 (investigate-notify §3.5): foreground tracking
     * for chat notifications — while he is resumed ON a chat,
     * that chat is the foreground chat (its notifications are
     * suppressed and cleared on open); any other screen or a
     * paused face posts normally.
     *
     * vc83 item 1 (owner law 2026-11-18) extends the same two
     * lifecycle points into the app-wide rule: while he is
     * resumed on ANY screen, NovaNotify.appForeground is true
     * (the in-process posting gate), the cross-process marker
     * file is written (NovaForegroundMarker — the reminder
     * receiver's gate), and the entry sweep clears Nova's
     * already-posted shade entries. onPause clears all three.
     * vc80 (charter 11d) lands on the same points from its
     * side: NovaNotify.onAppForegrounded() is called below,
     * and NovaNotify's whole-app lifecycle counter keeps the
     * same flag true independently (vc87 union — both writers
     * maintain the one appForeground gate).
     */
    override fun onResume() {
        super.onResume()
        try { NovaStore.currentFile()?.parentFile?.let { NovaMemoryVault.requestIndexRefresh(it) } } catch (e: Exception) { }
        NovaBus.requestAutoSync()
        // BUILD 69 (mic road — the permission door checked by
        // the app herself): if the microphone grant is missing
        // and she has not already asked from her own face, she
        // asks now — once — instead of leaving the missing
        // grant for a failed mic tap to discover. The flag is
        // written BEFORE the ask, so a resume under the system
        // dialog can never loop it; once granted, the flag
        // clears and the check goes quiet for good. The tap
        // road's own ask (and its plain-words denial note)
        // stand unchanged beside this.
        try {
            val granted = checkSelfPermission(NovaMicRoad.PERMISSION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            val asked = try {
                NovaStore.store().optBoolean(NovaMicRoad.ASKED_KEY, false)
            } catch (e: Exception) {
                true
            }
            if (granted) {
                if (asked) NovaStore.mutate { NovaStore.store().put(NovaMicRoad.ASKED_KEY, false) }
            } else if (NovaMicRoad.shouldAsk(granted, asked)) {
                NovaStore.mutate { NovaStore.store().put(NovaMicRoad.ASKED_KEY, true) }
                requestPermissions(arrayOf(NovaMicRoad.PERMISSION), 42)
                NovaJournal.write("voice", "mic-ask", "Asked Android for the microphone permission from her own face — the grant was missing and the mic road needs it.")
            }
        } catch (e: Exception) { }
        // vc99 (the System leg's live update): with the pick on
        // System, a device night-mode flip while Nova was
        // backgrounded must not leave the face in the previous
        // theme. When the stored pick is "system" and the
        // resolved mode no longer matches the device's current
        // mode, re-apply from the store and rebuild the face
        // whole (the same recreate() a manual switch uses).
        // The guard is the inequality itself: after the
        // re-apply the modes agree, so the recreated activity's
        // own onResume cannot fire this again — no loop.
        try {
            if (NovaStore.settings().optString("theme", "") == "system" &&
                NovaTheme.dark != NovaTheme.systemDarkNow()
            ) {
                NovaTheme.applyFromStore()
                recreate()
                return
            }
        } catch (e: Exception) {
        }
        // vc92 Lane H (App lock): returning from the background
        // with app lock ON for the signed-in account gates
        // through the real sign-out door onto the account gate.
        if (appLockBackgrounded) {
            appLockBackgrounded = false
            try {
                if (NovaAccounts.gate() == NovaLoginLogic.Gate.UNLOCKED &&
                    NovaAppLock.enabled(filesDir, NovaAccounts.sessionId())
                ) {
                    returnToAccountGate()
                    return
                }
            } catch (e: Exception) {
            }
        }
        // vc80 (charter 11d): whole-app foreground — her
        // notifications show ONLY when he is NOT in the app
        // (any screen), wider than the same-chat rule below.
        NovaNotify.onAppForegrounded()
        val fgId = try {
            if (screen == "chat" && ::root.isInitialized) NovaChat.activeChat().optString("id") else null
        } catch (e: Exception) {
            null
        }
        NovaNotify.foregroundChatId = fgId
        if (fgId != null) NovaNotify.cancel(this, fgId)
        faceResumed = true
        NovaNotify.appForeground = true
        lastMarkerWriteMs = System.currentTimeMillis()
        NovaForegroundMarker.write(filesDir, screen)
        NovaNotify.cancelAllNonFgs(this)
        // vc93 A4-9: the chrome tick loop RESUMES with the face
        // (it is removed in onPause). Guarded on the logo view:
        // before buildFace there is no chrome to tick, and
        // buildFace's own post starts the loop in that case.
        // The remove first keeps exactly one pending tick.
        if (::topBar.isInitialized) {
            chromeHandler.removeCallbacks(chromeTick)
            chromeHandler.post(chromeTick)
        }
        // vc88 Change 14: persistent presence — start the
        // presence foreground service on resume (foreground
        // start is always allowed; starting an already-running
        // service is a no-op re-label, which is desired).
        try { NovaWorkService.startPresence(this) } catch (e: Exception) { NovaLog.w("NovaMainActivity:2339", e) }
        // vc102: the app-open reconcile seat — the link's
        // own open check (Scope A: a stored pairing re-tests
        // its target) and the Scope C pending card's refresh
        // (a stored ask must be sitting above the chat bar on
        // arrival, without him re-asking anything).
        try { NovaLink.onAppOpen(this) } catch (e: Exception) { }
        try { NovaPendingCard.refresh(this) } catch (e: Exception) { }
        // vc93 A3-33 (staleness half, resume leg), re-pointed
        // vc118-A: returning to the face while Settings ›
        // Providers API (setpage/keys) is showing re-renders
        // the picker page, so its Now-running line, counts and
        // provenance read the current state after any door
        // that paused the activity (the assistant-page result
        // hook at onActivityResult is the precedent for this
        // re-render-on-return shape). The re-render is also
        // the page's refresh trigger: NovaSettingsPicker's
        // open discipline decides whether the legs fire.
        if (screen == "setpage" && settingsPageKey == "keys") {
            show("setpage", settingsPageKey)
        }
    }

    /**
     * vc93 A3-33 (staleness half), re-pointed vc118-A: when
     * focus is regained while Settings › Providers API
     * (setpage/keys) is showing, the picker page re-renders
     * (a self-refresh show() — stack-neutral, and
     * scroll-preserving per A3-8), so its Now-running line,
     * counts and provenance read the current state without
     * the owner leaving and returning. The picker is a
     * Settings page now, not a dialog, so no dismissal hook
     * is needed: the page's own render IS the refresh, and
     * its open discipline decides whether the catalogue
     * legs fire. The onResume leg in onResume() covers the
     * coarser case (any door that took the activity through
     * a real pause).
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && screen == "setpage" && settingsPageKey == "keys") {
            show("setpage", settingsPageKey)
        }
    }

    /** Defect-fix lane (defect 4, 2026-11-22): the instance-
     *  state belt-and-braces — the draft's real home is the
     *  store, but the bundle copy covers the one path the
     *  store cannot (a same-process recreation before any
     *  flush): active chat + field text + selection. */
    override fun onSaveInstanceState(outState: android.os.Bundle) {
        super.onSaveInstanceState(outState)
        pendingCameraUri?.let { outState.putString("nova.camera.uri", it.toString()) }
        if (pendingCameraName.isNotEmpty()) outState.putString("nova.camera.name", pendingCameraName)
        try {
            if (::composerInput.isInitialized) {
                outState.putString("nova.draft.chat", NovaChat.activeChat().optString("id"))
                outState.putString("nova.draft.text", composerInput.text?.toString() ?: "")
                outState.putInt("nova.draft.sel", try { composerInput.selectionStart } catch (e: Exception) { -1 })
            }
        } catch (e: Exception) { }
    }

    /** Defect-fix lane (defect 4, 2026-11-22): the manifest
     *  now declares configChanges for keyboard / size /
     *  orientation, so those events land HERE instead of
     *  recreating the activity (a recreation mid-typing was
     *  one of the kick-out's doors): re-apply the chrome
     *  geometry the new configuration invalidates. The draft
     *  is untouched — the field was never destroyed. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        try { NovaJournal.write("nav", "configChanged", "orientation=${newConfig.orientation}") } catch (e: Exception) { }
        try { applyWindowInsetsToChrome() } catch (e: Exception) { }
        try { applyChatHostBound() } catch (e: Exception) { }
    }

    override fun onPause() {
        // vc93 A4-9: the chrome tick loop PAUSES with the face —
        // it no longer wakes every 150 ms while the activity is
        // backgrounded (its marker heartbeat is faceResumed-
        // gated already, so pausing loses nothing). onResume
        // reposts it.
        chromeHandler.removeCallbacks(chromeTick)
        // vc92 Lane H (App lock): remember the face went to the
        // background, so the resume below can gate.
        try {
            if (::root.isInitialized) appLockBackgrounded = true
        } catch (e: Exception) {
        }
        faceResumed = false
        // Defect-fix lane (defect 4): backgrounding hard-flushes
        // the draft — process death from here loses nothing.
        captureComposerDraft(flushNow = true)
        NovaNotify.appForeground = false
        NovaForegroundMarker.delete(filesDir)
        NovaNotify.foregroundChatId = null
        NovaNotify.onAppBackgrounded()
        // vc94 Defect 3 (owner Evidence update 2, 2026-11-19):
        // the clean-exit marker is written HERE, at
        // backgrounding — a lifecycle point the platform
        // actually delivers — not only at onDestroy +
        // isFinishing, a door Android does not guarantee
        // (an install force-stops the old app without it;
        // background kills skip it). The vc93 form counted
        // every start whose predecessor never reached
        // onDestroy as an unclean exit, and three of those
        // inside ten minutes armed an automatic update
        // rollback on a "crash loop" that was counted, not
        // observed — the install-and-relaunch pattern alone
        // could stack them. This door marks the run clean
        // (it reached backgrounding without crashing; a
        // later OS kill of the backgrounded process is not
        // even an unclean exit) and clears NEITHER history —
        // recorded crashes age out by the window alone, and
        // since vc94 the crash-loop verdict rests on those
        // records only. onDestroy's markCleanExit stands as
        // the finishing door beside it.
        try { NovaSelfHeal.markBackgroundedClean(filesDir) } catch (e: Exception) { NovaLog.w("NovaMainActivity:2412", e) }
        super.onPause()
    }

    override fun onDestroy() {
        // Self-drive build: drop the live-face reference.
        if (faceRef?.get() === this) faceRef = null
        // vc90 Change 3a: the call shutdown that stood here is
        // deleted with the in-chat voice call — no call can be
        // live in this build.
        if (isFinishing) {
            try { NovaSelfHeal.markCleanExit(filesDir) } catch (e: Exception) { NovaLog.w("NovaMainActivity:2421", e) }
        }
        chromeHandler.removeCallbacks(chromeTick)
        // Release everything this instance registered or holds:
        // the process-static event listener, pending renders,
        // the voice ticker and the voice-note player.
        faceEventsListener?.let { NovaEvents.listeners.remove(it) }
        faceEventsListener = null
        typingDotsView = null
        renderHandler.removeCallbacksAndMessages(null)
        revealHandler.removeCallbacksAndMessages(null)
        voiceTickHandler.removeCallbacksAndMessages(null)
        thinkingTextHandler.removeCallbacksAndMessages(null)
        // vc93 A4-10: the dock animators join the destroy
        // checklist — a recreate() mid-animation (every theme
        // change) must not leave a 280 ms animator writing
        // layout params on a detached dock view.
        dockAnimators.values.forEach { it.cancel() }
        dockAnimators.clear()
        try {
            voicePlayer?.release()
        } catch (e: Exception) {
        }
        voicePlayer = null
        super.onDestroy()
    }

    // vc73 Amendment 9: the gated work-panel auto-open
    // handler (FIX-C/FIX-G) that stood here is DELETED with
    // the panel — there is no panel to open, gated or not.

    /**
     * Live-step events can arrive many times a second (every
     * terminal line); a full thread rebuild per event would
     * bury a low-end phone. Coalesce: at most one rebuild per
     * 150 ms, always trailing the latest state (panel finding).
     */
    private fun scheduleChatRender(tailFirst: Boolean = false) {
        runOnUiThread {
            if (renderQueued) return@runOnUiThread
            renderQueued = true
            renderHandler.postDelayed({
                renderQueued = false
                if (screen == "chat") {
                    // Defect-fix lane (defect 3, Stage A, 2026-11-22):
                    // a live-reply tick first tries the IN-PLACE tail
                    // update (the streaming bubble + the live-diff box
                    // are registered views, updated where they stand);
                    // the full thread rebuild happens only when no
                    // live tail is on screen to update.
                    if (!(tailFirst && updateLiveTailInPlace())) renderChat()
                }
            }, 150)
        }
    }

    /** Defect-fix lane (defect 3, Stage A): memoized marked-up
     *  bodies (see selectableBody) — keyed by (length, hash) of
     *  the exact text; an edit produces a new key, so a stale
     *  body can never be served for changed text. */
    private val markedBodyCache = object : LinkedHashMap<Int, android.text.SpannableStringBuilder>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, android.text.SpannableStringBuilder>): Boolean = size > 48
    }

    // ---------- defect-fix lane (defect 3, Stage A): the live tail ----------
    // The streaming bubble and the live-diff box renderChat
    // builds are registered here (the vc93 reveal-target
    // precedent, generalised): while she streams, the 150 ms
    // coalescer and the 500 ms diff ticker update THESE views
    // in place instead of destroying and rebuilding the whole
    // thread — a streaming update costs O(stream tail), not
    // O(transcript), and the owner's ScrollView is never torn
    // down mid-gesture by a stream tick.
    private var streamingTailView: TextView? = null
    private var liveDiffBoxView: LinearLayout? = null

    /** Update the registered live tail in place. Returns true
     *  when a live tail was on screen and took the update (the
     *  caller then skips the full render); false when there is
     *  nothing live to update — the caller renders whole. */
    private fun updateLiveTailInPlace(): Boolean {
        if (screen != "chat") return false
        var did = false
        val tv = streamingTailView
        if (tv != null && tv.isAttachedToWindow && NovaChat.busy && NovaChat.streamingText.isNotEmpty()) {
            val spanned = NovaMark.apply(NovaCodeDisplayPolicy.streamingText(NovaChat.streamingText))
            tv.text = spanned
            if (spanned.getSpans(0, spanned.length, android.text.style.URLSpan::class.java).isNotEmpty()) {
                tv.setLinkTextColor(NovaTheme.linkInk())
                tv.movementMethod = android.text.method.LinkMovementMethod.getInstance()
            }
            did = true
        }
        val box = liveDiffBoxView
        if (box != null && box.isAttachedToWindow && NovaChat.busy) {
            val streams = NovaLiveDiff.turnStreamsSnapshot()
            if (streams.isNotEmpty()) {
                val now = System.currentTimeMillis()
                box.removeAllViews()
                for (s in streams) {
                    val lines = if (s === NovaLiveDiff.active) s.visibleLines(now) else s.lines
                    box.addView(diffBlockView(s, lines))
                }
                did = true
            }
        }
        return did
    }

    // ---------- vc88 Change 26: the reveal ticker ----------
    // While a settled answer reveals (NovaChat's reveal state),
    // this Handler ticker re-renders the thread every
    // REVEAL_TICK_MS so the target message's prefix grows word
    // by word — the render-coalescer idiom above (a Handler +
    // a self-reposting Runnable), at a typing cadence. It
    // stops itself the moment no reveal is active: the render
    // that completes a reveal clears the state in
    // NovaChat.revealDisplayText, and an off-chat reveal is
    // settled here by the clock instead, so the ticker can
    // never spin past the reveal's duration.
    private val REVEAL_TICK_MS = 50L
    private val revealHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var revealTicking = false
    private val revealTick = object : Runnable {
        override fun run() {
            if (!NovaChat.revealActive()) {
                revealTicking = false
                return
            }
            // vc93 A2-3: the tick updates the reveal target's
            // TextView text IN PLACE (the reference messageView
            // registered when it rendered the target) instead of
            // rebuilding the whole thread every 50 ms; it falls
            // back to a full renderChat() only when that view is
            // gone (detached, or the target left the thread).
            if (screen == "chat" && !updateRevealTargetInPlace()) renderChat()
            if (NovaChat.revealActive() &&
                NovaChat.revealElapsedMs() >= NovaChat.revealDurationMs(NovaChat.revealText)
            ) {
                NovaChat.clearReveal()
            }
            if (NovaChat.revealActive()) {
                revealHandler.postDelayed(this, REVEAL_TICK_MS)
            } else {
                revealTicking = false
            }
        }
    }

    private fun startRevealTicker() {
        if (revealTicking) return
        if (!NovaChat.revealActive()) return
        revealTicking = true
        revealHandler.postDelayed(revealTick, REVEAL_TICK_MS)
    }

    /**
     * vc93 A2-3: update the reveal target's body TextView in
     * place — the same NovaMark rendering messageView gave it,
     * fed by the same NovaChat.revealDisplayText prefix seam
     * (which clears the reveal itself when the prefix reaches
     * the full text). Returns false when there is no live
     * target view to update (never registered, detached from
     * the thread, or no longer the reveal target), so the
     * caller falls back to a full render.
     */
    private fun updateRevealTargetInPlace(): Boolean {
        val tv = revealTargetView ?: return false
        // Gone means GONE from the window: an orphaned wrap keeps
        // a non-null parent after the thread rebuilds, so the
        // attachment check is the honest one.
        if (!tv.isAttachedToWindow) return false
        if (revealTargetId.isEmpty() || !NovaChat.isRevealTarget(revealTargetId)) return false
        val shown = NovaCodeDisplayPolicy.streamingText(
            NovaChat.revealDisplayText(revealTargetId, revealTargetText)
        )
        val spanned = NovaMark.apply(shown)
        tv.text = spanned
        if (spanned.getSpans(0, spanned.length, android.text.style.URLSpan::class.java).isNotEmpty()) {
            tv.setLinkTextColor(NovaTheme.linkInk())
            tv.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        }
        return true
    }

    // ---------- vc93 A2-1 / A4-11: the thinking ticker ----------
    // The thinking typewriter's prefix is a pure function of
    // wall-clock time since the episode opened, but before this
    // ticker nothing re-rendered on a clock for it: a pause in
    // stream deltas froze the visible text mid-reveal until some
    // unrelated render happened. This ticker mirrors revealTick's
    // discipline at the thinking cadence (120 ms, the thinking-
    // text throttle's own pace): while the turn's live thinking
    // episode is EXPANDED and its reveal is INCOMPLETE it drives
    // renders; it stops itself the moment the reveal completes
    // or the episode settles (folds / drains). It only drives
    // renders — whether a reopened episode types or shows whole
    // is the renderer's own leg (NovaStepsView, Lane B3).
    private val THINKING_TICK_MS = 120L
    private var thinkingTicking = false
    private val thinkingTick = object : Runnable {
        override fun run() {
            if (!thinkingRevealIncomplete()) {
                thinkingTicking = false
                return
            }
            if (screen == "chat") renderChat()
            if (thinkingRevealIncomplete()) {
                thinkingTextHandler.postDelayed(this, THINKING_TICK_MS)
            } else {
                thinkingTicking = false
            }
        }
    }

    /** The ticker's drive condition, read off the live model:
     *  the turn's thinking episode is open (live), its body is
     *  effectively expanded (the thinkingEpisodeExpanded
     *  resolution over the owner's toggle set), it carries
     *  countable words, and the typewriter prefix at this
     *  moment is still short of the full words. */
    private fun thinkingRevealIncomplete(): Boolean {
        val th = NovaSteps.turnThinking() ?: return false
        if (!th.open) return false
        if (!NovaStepsView.thinkingEpisodeExpanded(true, expandedThinking.contains(th.id))) return false
        val words = th.text
        if (!NovaSteps.thinkingTextCounts(words)) return false
        if (th.ts <= 0L) return false
        return NovaSteps.thinkingRevealPrefix(words, System.currentTimeMillis() - th.ts).length < words.length
    }

    private fun startThinkingTicker() {
        if (thinkingTicking) return
        if (!thinkingRevealIncomplete()) return
        thinkingTicking = true
        thinkingTextHandler.postDelayed(thinkingTick, THINKING_TICK_MS)
    }

    // ---------- vc105: the fade ticker + the first-seen net ----------
    // The fade is state + clock (NovaSteps' pure seams):
    // nothing else in a run guarantees a render inside a
    // step's 450 ms hold + 800 ms fade window, or inside the
    // settled block's end sequence (bar, then Thinking), so
    // this ticker mirrors the reveal/thinking tickers at
    // 50 ms: while NovaSteps.fadePending is true anywhere
    // it drives renderChat(), and it stops itself the moment
    // no window is live anywhere — it can never spin past the
    // last window (<= 450 + 800 + 800 + 800 ms after the last
    // settle of a run).
    private val FADE_TICK_MS = 50L
    private var fadeTicking = false
    private val fadeTick = object : Runnable {
        override fun run() {
            if (!fadeWindowLive()) {
                fadeTicking = false
                return
            }
            if (screen == "chat") renderChat()
            if (fadeWindowLive()) {
                revealHandler.postDelayed(this, FADE_TICK_MS)
            } else {
                fadeTicking = false
            }
        }
    }

    private fun startFadeTicker() {
        if (fadeTicking) return
        if (!fadeWindowLive()) return
        fadeTicking = true
        revealHandler.postDelayed(fadeTick, FADE_TICK_MS)
    }

    /** The ticker's drive condition (Track B §0.5): any fade
     *  window live in (a) the live episode feed, or (b) the
     *  newest settled nova messages still inside their end
     *  sequence — scanned from the transcript tail, stopping
     *  at the first message older than its window
     *  (runSettledTs increases with message order). An open
     *  block still drives the ticker while its end sequence
     *  plays, so the sequence completes and the block folds. */
    private fun fadeWindowLive(): Boolean {
        val now = System.currentTimeMillis()
        if (NovaSteps.live.isNotEmpty()) {
            val liveEps = NovaSteps.liveEpisodes()
            injectFadeSeenSettled(liveEps, now)
            val turnLive = NovaChat.busy || NovaSteps.remoteActive
            if (NovaSteps.fadePending(liveEps, live = turnLive, settled = false, recordOpen = false, runSettledTs = 0L, nowMs = now)) return true
        }
        val msgs = NovaChat.messages()
        var i = msgs.length() - 1
        while (i >= 0) {
            val m = msgs.optJSONObject(i)
            if (m == null) { i--; continue }
            val rst = m.optLong("runSettledTs")
            if (rst <= 0L) break
            if (now >= rst + NovaSteps.STEP_FADE_HOLD_MS + 3 * NovaSteps.FADE_MS + 1000L) break
            val eps = m.optJSONArray("episodes") ?: m.optJSONArray("steps")
            if (eps != null && eps.length() > 0) {
                // The block's door key, as episodesView keys it:
                // the first renderable step's id, else the first
                // word-carrying thinking episode's id.
                var key = ""
                for (j in 0 until eps.length()) {
                    val e = eps.optJSONObject(j) ?: continue
                    if (e.optString("kind") == "step" && NovaStepsView.stepRendersInThread(e.optString("type"))) {
                        key = e.optString("id")
                        break
                    }
                }
                if (key.isEmpty()) {
                    for (j in 0 until eps.length()) {
                        val e = eps.optJSONObject(j) ?: continue
                        if (e.optString("kind") == "thinking" && NovaStepsView.thinkingWordsFor(e).isNotEmpty()) {
                            key = e.optString("id")
                            break
                        }
                    }
                }
                val open = key.isNotEmpty() && recordOpen.contains(key)
                val seq = NovaSteps.blockSequence(eps, rst)
                // The completion fold: a block opened DURING its
                // end sequence folds the moment the sequence ends.
                // The stamp is what keeps a tap AT REST safe — the
                // scan's age window runs ~1 s past thinkingGoneAt,
                // so without it a tap inside that second would be
                // folded too, breaking the door law (a tap at rest
                // opens the record and it stays). Only keys opened
                // before thinkingGoneAt (stamp < thinkingGoneAt)
                // are cleared here. Returning true keeps the
                // ticker alive one more tick so the fadeTick
                // repaints once with the block folded, then stops.
                if (open && seq.thinkingGoneAt > 0L && now >= seq.thinkingGoneAt && (recordOpenedAt[key] ?: 0L) < seq.thinkingGoneAt) {
                    recordOpen.remove(key)
                    recordOpenedAt.remove(key)
                    return true
                }
                if (NovaSteps.fadePending(eps, live = false, settled = true, recordOpen = open, runSettledTs = rst, nowMs = now)) return true
            }
            i--
        }
        return false
    }

    /** vc105 (Track B §0.4): the first-seen safety net over
     *  the live feed's THROWAWAY episodes copy (liveEpisodes()
     *  rebuilds it from the model on every call, so writing
     *  here never touches the model). The model's settle door
     *  stamps settledTs itself; if any settle path ever
     *  escaped that census, its step would sit unfaded
     *  forever — so the first render that SEES a settled step
     *  with no stamp injects one, remembered per step id in
     *  [fadeSeenSettled]. First sight is within one 150 ms
     *  coalescer window of the settle, so the net's timing
     *  error is invisible next to the 450 ms hold. The map is
     *  cleared when the live list drains (renderChat, beside
     *  the drain's own call sites' renders) and on beginTurn
     *  (NovaSteps.beginTurn -> onLiveChanged -> the coalesced
     *  render, whose empty live list clears it). */
    private val fadeSeenSettled = HashMap<String, Long>()

    private fun injectFadeSeenSettled(liveEps: org.json.JSONArray, now: Long) {
        for (i in 0 until liveEps.length()) {
            val e = liveEps.optJSONObject(i) ?: continue
            if (e.optString("kind") != "step") continue
            if (e.optString("state") == "running") continue
            if (e.optLong("settledTs") > 0L) continue
            val id = e.optString("id")
            if (id.isEmpty()) continue
            try {
                e.put("settledTs", fadeSeenSettled.getOrPut(id) { now })
            } catch (ex: Exception) {
                NovaLog.w("NovaMainActivity:fadeNet", ex)
            }
        }
    }

    /**
     * vc60 G9 paint guarantee: render the thread IMMEDIATELY
     * (a thinking phase change — the box opening or folding —
     * must paint in the turn's first frame, never wait out
     * the 150 ms coalescer, or a fast round can open and fold
     * inside one window unseen). Clears the queued coalesced
     * render: this render IS that render, only sooner.
     */

    private fun renderChatNow() {
        renderQueued = false
        renderHandler.removeCallbacksAndMessages(null)
        runOnUiThread {
            if (screen == "chat") renderChat()
            // vc92 Fix 11 hook H2 (Lane D report §3): the
            // self-watch layout read-back, posted on the chat
            // surface view so layout has settled before the
            // snapshot is taken. Best-effort by design — a
            // watch failure never breaks a render.
            chatRecycler?.post { try { NovaSelfWatch.runLayoutReadBack(watchSnapshotSource, watchStepsSeam) } catch (e: Exception) { NovaLog.w("NovaMainActivity:2614", e) } }
        }
    }

    // vc92 Fix 11 hooks H3/H4 (Lane D report §3): the two
    // self-watch adapters over this activity's live chat views
    // and the NovaSteps model. All bounds are window
    // coordinates via getLocationInWindow, one space.
    private val watchStepsSeam = object : NovaSelfWatch.StepsSeam {
        override fun settleRunningSteps(ids: List<String>): List<String> =
            // vc111: whole-list semantics, as shipped — this
            // janitor settles ANY owner's stale running steps by
            // id, so it reads the live list itself, never the
            // UI-owner-filtered steps() read.
            NovaSteps.live.filterIsInstance<NovaSteps.Step>().filter { it.id in ids && it.state == "running" }
                .map { s -> s.fail("I caught this step still running after its turn ended and settled it where it stood."); s.id }

        override fun drainStaleEpisodes(): Boolean {
            val had = NovaSteps.live.isNotEmpty()
            // vc111: the self-watch janitor drains GLOBALLY
            // (every owner's settled episodes), as shipped.
            NovaSteps.drainAllSettledEpisodes()
            return had
        }
    }

    private val watchSnapshotSource = object : NovaSelfWatch.SnapshotSource {
        override fun capture(): NovaSelfWatch.Snapshot? {
            val scroll = chatRecycler ?: return null
            if (screen != "chat") return null
            // Stage B (scrollfix lane): the snapshot walks the
            // RecyclerView's VISIBLE children — off-screen
            // rows do not exist as views on a windowed surface,
            // which is the honest read-back now.
            val list = chatRecycler ?: return null
            fun boundsOf(v: View): NovaSelfWatch.Bounds {
                val loc = IntArray(2)
                v.getLocationInWindow(loc)
                return NovaSelfWatch.Bounds(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
            }
            val texts = ArrayList<NovaSelfWatch.TextSnap>()
            fun walk(v: View) {
                if (v is android.widget.TextView) {
                    texts.add(NovaSelfWatch.TextSnap("msg-text-${texts.size}", v.text?.toString() ?: "", v.measuredWidth))
                }
                if (v is ViewGroup) {
                    for (i in 0 until v.childCount) walk(v.getChildAt(i))
                }
            }
            val messages = ArrayList<NovaSelfWatch.ViewSnap>()
            val children = ArrayList<NovaSelfWatch.ViewSnap>()
            for (i in 0 until list.childCount) {
                val child = list.getChildAt(i)
                messages.add(NovaSelfWatch.ViewSnap("msg-$i", "message", boundsOf(child)))
                children.add(NovaSelfWatch.ViewSnap("child-$i", child.javaClass.simpleName, boundsOf(child)))
                walk(child)
            }
            val overlays = ArrayList<NovaSelfWatch.ViewSnap>()
            // Thinking count basis (named, per the merge
            // charter): NovaStepsView's thinking views carry
            // no tag/type/contentDescription identity, so the
            // count comes from the MODEL — the live feed's
            // thinking episodes plus the last settled message's
            // persisted thinking episodes (the record
            // NovaSteps.snapshotEpisodes() wrote onto it).
            val thinkingIds = ArrayList<String>()
            val liveEps = NovaSteps.liveEpisodes()
            for (i in 0 until liveEps.length()) {
                val e = liveEps.optJSONObject(i) ?: continue
                if (e.optString("kind") == "thinking") thinkingIds.add(e.optString("id"))
            }
            val msgs = NovaChat.messages()
            val lastMsg = if (msgs.length() > 0) msgs.optJSONObject(msgs.length() - 1) else null
            val lastEps = lastMsg?.optJSONArray("episodes")
            var settledThinking = 0
            if (lastEps != null) {
                for (i in 0 until lastEps.length()) {
                    val e = lastEps.optJSONObject(i) ?: continue
                    if (e.optString("kind") == "thinking") {
                        thinkingIds.add(e.optString("id"))
                        settledThinking++
                    }
                }
            }
            // STEPS-BUILD-OVER (2026-11-25): the count is PER
            // TURN (NovaSelfWatch.thinkingTabsInTurn). The id
            // list above stays the fault's evidence; the count
            // itself weighs each live turn's own thinking
            // episodes — read off the live objects, which
            // carry ownerKey (the episode JSON never did) —
            // against the settled message's own count. The
            // shipped sum counted every running job's episode
            // plus the settled turn's as ONE turn's duplicate
            // tabs, and the drain repair ate the jobs' feed.
            // vc212 §THINK: the count reads the SAME seam the
            // face renders (NovaSteps.episodes — the owner-
            // scoped face read), never the raw live list: what
            // the watch counts is what the user sees, so a
            // background thread's episode standing in live is
            // not counted as this turn's tab.
            val liveThinkingOwners = NovaSteps.episodes()
                .filterIsInstance<NovaSteps.Thinking>().map { it.ownerKey }
            val stepSnaps = ArrayList<NovaSelfWatch.StepSnap>()
            for (s in NovaSteps.steps()) stepSnaps.add(NovaSelfWatch.StepSnap(s.id, s.title, s.state))
            if (stepSnaps.isEmpty() && lastEps != null) {
                // The just-settled turn's persisted steps, when
                // the live list is already drained.
                for (i in 0 until lastEps.length()) {
                    val e = lastEps.optJSONObject(i) ?: continue
                    if (e.optString("kind") == "thinking") continue
                    stepSnaps.add(NovaSelfWatch.StepSnap(e.optString("id"), e.optString("title"), e.optString("state")))
                }
            }
            return NovaSelfWatch.Snapshot(
                turnId = lastMsg?.optString("id") ?: "",
                threadWidthPx = scroll.width,
                viewport = boundsOf(scroll),
                texts = texts,
                messages = messages,
                overlays = overlays,
                children = children,
                thinkingTabsInTurn = NovaSelfWatch.thinkingTabsInTurn(liveThinkingOwners, settledThinking),
                thinkingEpisodeIds = thinkingIds,
                steps = stepSnaps,
                turnEnded = !NovaChat.busy
            )
        }
    }

    // vc62 J4 (RC-T3): the thinking-text paint throttle. Its
    // Handler is SEPARATE from renderHandler on purpose:
    // renderChatNow clears renderHandler wholesale, and the
    // trailing text paint must survive everything except the
    // episode folding (at which point painting the closed
    // state is the fold render's own job).
    private val thinkingTextHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastThinkingTextRenderAt = 0L
    private var thinkingTrailingScheduled = false
    private val thinkingTrailing = Runnable {
        thinkingTrailingScheduled = false
        lastThinkingTextRenderAt = android.os.SystemClock.uptimeMillis()
        // Trailing paint fires ONLY WHILE THE EPISODE IS
        // STILL OPEN at the window's edge — a folded episode
        // renders nothing, and the fold's own phase render
        // already painted that; a mid-window chunk whose
        // episode folds first may never paint separately.
        if (NovaSteps.isThinkingPhase()) renderChatNow()
    }

    /**
     * Leading-edge throttle (~120 ms): the first text growth
     * paints IMMEDIATELY, and single-shot legs always take
     * that leading edge; further growth inside the window
     * schedules ONE trailing paint at the window's edge,
     * which reads the then-current text ONLY if the episode
     * is still open then — a chunk landing inside the window
     * may fold before that trailing paint and never paint
     * separately.
     */
    private fun renderThinkingTextThrottled() {
        runOnUiThread {
            val now = android.os.SystemClock.uptimeMillis()
            val elapsed = now - lastThinkingTextRenderAt
            if (elapsed >= 120) {
                lastThinkingTextRenderAt = now
                renderChatNow()
            } else if (!thinkingTrailingScheduled) {
                thinkingTrailingScheduled = true
                thinkingTextHandler.postDelayed(thinkingTrailing, 120 - elapsed)
            }
        }
    }

    /**
     * The PC connection told ONCE per actual change (owner D9
     * refinement, 2026-11-16 08:23 EST: updates are told, but
     * "not that many times"). The announced state persists in
     * settings, so the dedupe is on the state itself — the same
     * state never earns a second line, across reconnect churn
     * and across app restarts. The first read after install
     * only sets the baseline: opening the app is not a change.
     * Heartbeats, retries and queue churn never reach here —
     * presence flips only when the connection itself does.
     */
    // vc73: announceLinkChange is removed with the PC link —
    // there is no connection state left to announce.

    // ---------- vc62 J6 overlays (panel law, owner 2026-11-16
    // 17:32 EST): panels/drawers/sheets slide OVER the current
    // page and dismiss; they never swap the page, never touch
    // the back stack, and never unmount what is underneath. ----------

    fun isPanelOpen(): Boolean = panelDrawer != null
    fun anyOverlayOpen(): Boolean = panelDrawer != null

    /** The side panel as a TRUE drawer: NovaScreens.chatsList
     *  built into a drawer 84% of the display width (0.84,
     *  capped at 340dp — see the drawerWidth line below) on
     *  the overlay host, over
     *  a dim scrim. The screen underneath (the chat — the only
     *  door, the two-lines button, lives there) stays mounted:
     *  chatHost is not emptied, the thread and scroll position
     *  never leave the screen, and NO stack entry is made. */
    fun openPanel() {
        if (panelDrawer != null) return
        val host = overlayHost ?: return
        // F-K capture, mirrored from show("chats"): the panel
        // highlight starts on the tab the owner came from.
        // vc93 A1-4: "her" is NOT a tab (NovaPanelLogic.TAB_IDS)
        // and must never be captured into lastTabScreen — a
        // non-tab value there poisons currentTab's fallback leg
        // into a fall-through to Main chat.
        if (screen in listOf("chat", "ideas", "goals", "feeds", "book", "video")) {
            lastTabScreen = screen
        }
        val scrim = View(this)
        // vc99: the panel drawer's dimming scrim wears the
        // strong scrim token (was a literal argb(120,0,0,0)).
        scrim.setBackgroundColor(NovaSettingsLook.fadeColor(NovaTheme.scrimStrong()))
        scrim.setOnClickListener { closePanel() }
        host.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // BUILD 33 §MOTIONSITES (leg D): the scrim fades in
        // over the drawer's glide instead of cutting in.
        NovaMotion.fadeScrim(scrim)
        val drawer = LinearLayout(this)
        drawer.orientation = LinearLayout.VERTICAL
        // vc66 R6 (cleanliness): the panel surface token —
        // chatsList's own drawerGround paint covers this
        // immediately; the host simply starts on-token.
        drawer.background = NovaUi.panelGround(this)
        // UI S-3 (W-BEHAVIOR census; the NovaCall.kt:1000
        // pattern): the drawer container itself consumes
        // touches, so a tap on a non-clickable gap INSIDE the
        // drawer's own footprint (footer padding, gaps
        // between its controls) no longer falls through to
        // the scrim beneath and closes the drawer from
        // inside. (Construction only — the slide animation
        // calls below are W-MOTION's and are untouched.)
        drawer.isClickable = true
        val drawerWidth = minOf((resources.displayMetrics.widthPixels * 0.84).toInt(), NovaUi.dp(this, 340))
        val drawerLp = FrameLayout.LayoutParams(drawerWidth, ViewGroup.LayoutParams.MATCH_PARENT)
        drawerLp.gravity = Gravity.START
        host.addView(drawer, drawerLp)
        panelScrim = scrim
        panelDrawer = drawer
        // vc205 (build 113 — owner, 2026-11-30 06:06 EST:
        // "the steps covered the panel"): the under-logo step
        // pill is a root child seated ABOVE this overlay host,
        // so it painted over the drawer and the scrim. It
        // stands down the moment the drawer opens — hidden
        // here at once (no flash over the slide-in), and
        // tickChrome's zone drive holds it down for as long
        // as the drawer stands (its overlay term). Its state
        // is untouched: the chrome tick restores it exactly
        // as it stood when the drawer closes.
        underLogoZone?.let { if (it.visibility != View.GONE) it.visibility = View.GONE }
        // vc233 §STEPS-ATTACHED: the glow stands down
        // with the zone (the same no-flash stand-down;
        // tickChrome restores both together when the
        // drawer closes).
        underLogoGlow?.let { if (it.visibility != View.GONE) it.visibility = View.GONE }
        drawer.addView(NovaConnectionHeader(this, theme.text), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 36)
        ))
        NovaScreens.chatsList(this, drawer)
        // BUILD 33 §MOTIONSITES (leg D): the drawer's rows
        // stagger in behind its glide — the back circle, the
        // Nova title, the TABS head + hint, the six tab rows,
        // the SIDE CHATS section, the foot. The rows keep
        // their text labels and their long-press reorder;
        // only the entrance moves. (The docked form's
        // chatsList, on the chat screen, is untouched — the
        // fence holds the chat still.)
        NovaMotion.staggerPage(drawer)
        // UI S-2: a drawer created after the last insets
        // dispatch gets the captured insets now (the same
        // applyWindowInsetsToChrome() the listener drives —
        // idempotent for every other chrome view).
        applyWindowInsetsToChrome()
        drawer.translationX = -drawerWidth.toFloat()
        drawer.animate().translationX(0f).setDuration(NovaMotion.GLIDE_DURATION_MS).start()
    }

    /** Dismiss the drawer ONLY — the page beneath was never
     *  navigated, so there is nothing to restore.
     *  UI H-6: the close ANIMATES OUT through the same entry
     *  openPanel() uses — drawer.animate() (ViewPropertyAnimator)
     *  translationX back to -drawerWidth at the open's own
     *  setDuration(220), with the scrim fading via scrim.animate()
     *  alpha at the same 220 (spec §5.3 H-6: slide + scrim fade).
     *  State is nulled up front exactly as the old instant close,
     *  so isPanelOpen()/show() semantics are unchanged from the
     *  call; only the views' removal waits for the animation end,
     *  and the end action removes ONLY the captured views (a
     *  drawer re-opened mid-close is a different view). */
    fun closePanel() {
        val drawer = panelDrawer ?: return
        panelDrawer = null
        // vc93 A1-7: the outgoing drawer is dead to taps from
        // this moment — its views stay on screen for the 220 ms
        // slide-out, and a re-open inside that window builds a
        // SECOND drawer; the outgoing one's rows must not stay
        // live and fire show() against the new drawer's state.
        drawer.isClickable = false
        val scrim = panelScrim
        panelScrim = null
        val drawerWidth = minOf((resources.displayMetrics.widthPixels * 0.84).toInt(), NovaUi.dp(this, 340))
        scrim?.animate()?.alpha(0f)?.setDuration(220)?.start()
        drawer.animate().translationX(-drawerWidth.toFloat()).setDuration(220).withEndAction {
            (drawer.parent as? ViewGroup)?.removeView(drawer)
            if (scrim != null) (scrim.parent as? ViewGroup)?.removeView(scrim)
        }.start()
    }

    // HER PAGE REMOVED (owner rider 2026-11-21): openHer() /
    // closeHer() and the Her overlay they drove are DELETED
    // entire, with NovaScreens.herPage and every door into it
    // (the floating logo's tap, the Settings account page's
    // "Open her page" button). The logo is a display mark
    // only now — tapping it does nothing. What the page
    // carried and where it lives after the removal is
    // recorded in the loop lane's fence: her name/character
    // edit and the profile edit (name, email, avatar colour,
    // PIN, fingerprint) had their ONLY door on that page and
    // have no other door in this build; sign-out stands in
    // Settings; her SOUL.md stands in her documents, with a
    // new door in the chat Open menu; the chats list stands
    // in the panel.



    /** Close every J6 overlay, topmost first. Called by show()
     *  on any real navigation (so panel rows and Her doors that
     *  navigate by show() dismiss their overlay first, with no
     *  per-row wiring) and available to NovaScreens doors that
     *  open an overlay instead of navigating. No-op when none
     *  is up, so screenBox-era callers are unaffected. */
    fun closeOverlays() {
        if (panelDrawer != null) closePanel()
    }

    fun show(name: String, arg: String = "", cause: String = "") {
        // Defect-fix lane (defect 4, 2026-11-22): EVERY real
        // navigation is journaled with its cause — the kick-out
        // hunt reads this trail (an unexplained show() away
        // from the chat while a draft lived is the defect's
        // fingerprint; after this lane, every such line names
        // its door). Composer-adjacent doors pass their cause
        // (e.g. "composer.modelChip"); the rest journal plainly.
        try { NovaJournal.write("nav", "show", "$screen->$name arg=$arg cause=${cause.ifEmpty { "-" }}") } catch (e: Exception) { }
        // Leaving the chat hard-flushes the draft under the
        // chat being left; landing on the chat restores below.
        if (screen == "chat" && name != "chat") captureComposerDraft(flushNow = true)
        // Appearance build: leaving the chat retires the
        // opening face (its banner + spacer belong to the
        // chat screen alone); landing back on the chat lets
        // the next renderChat re-derive it from the model.
        if (name != "chat") refreshOpeningFace(false)
        // vc62 J6: overlay re-render doors — while an overlay
        // is up, its own internal re-renders (panel reorder /
        // create-space) rebuild INSIDE the overlay
        // instead of navigating. The page beneath is untouched
        // and the stack never moves.
        if (name == "chats" && panelDrawer != null) {
            val drawer = panelDrawer!!
            drawer.removeAllViews()
            NovaScreens.chatsList(this, drawer)
            return
        }
        // vc93 A1-3: the DOCKED panel's own internal re-renders
        // (reorder / rename / delete / compact inside the docked
        // chatsList) ride show("chats") too — without this leg
        // they escaped the dock and navigated the whole activity
        // to the full-page panel. With the dock rendered, the
        // refresh happens IN the dock: clearing the render flag
        // makes the applyLayoutState() below re-render the
        // dock's rows in place (the page beneath never moves).
        if (name == "chats" && leftDockRendered) {
            leftDockRendered = false
            applyLayoutState()
            return
        }

        // vc62 J6: any real navigation dismisses the overlays
        // first — a panel row tap, a Her card door, a tab tap:
        // the overlay closes and the navigation proceeds over
        // the page that was underneath it all along.
        closeOverlays()
        // F-K item 4: when the left panel opens, remember the
        // furniture tab it covers (the outgoing screen, if it is
        // one) so the panel highlight starts on the tab the owner
        // actually came from — bottom-bar navigation included.
        // vc93 A1-4: "her" removed from this capture list too —
        // it is not a tab and poisons lastTabScreen (see the
        // openPanel capture).
        if (name == "chats" && screen in listOf("chat", "ideas", "goals", "feeds", "book", "video")) {
            lastTabScreen = screen
        }
        // vc93 A3-8: a SELF-REFRESH (the incoming show names the
        // screen+arg already showing — every Settings refresh
        // lambda, the inbox dismiss, the connectors toggle)
        // must not throw the owner back to the top of the page.
        // The outgoing ScrollView's scrollY is captured just
        // before screenBox is cleared below and restored after
        // the new page builds. Decided HERE, while screen /
        // screenArg still name the outgoing page.
        val selfRefresh = name == screen && arg == screenArg
        // vc60 G5: record where he came from — the pure stack
        // rule (NovaFaceLogic.nextStack) pushes the OUTGOING
        // (screen, arg) unless this show() is itself a
        // goBack() landing or a self-refresh of the same
        // screen+arg. Landing on a furniture ROOT at its home
        // (a tab or chat) starts the stack over
        // (rootLanding, derived from the target here so EVERY
        // door inherits it — tab taps, the chats-panel
        // chevron's landing on lastTabScreen, Her page's ✕
        // to chat): Back from a root never resurrects a
        // sub-page abandoned in another tab (panel seat A
        // blocker fix + F-A1, 2026-11-16).
        run {
            val newStack = NovaFaceLogic.nextStack(screenStack.toList(), screen to screenArg, name to arg, navigatingBack, rootLanding = NovaFaceLogic.isRootLanding(name, arg))
            screenStack.clear()
            screenStack.addAll(newStack)
        }
        // vc60 G7: the full-screen chat host shows only on
        // chat — visibility alone carries that. The thread
        // inside it is the STANDING RecyclerView (Stage B):
        // attached once at creation, it must never be
        // detached by navigation. (Blank-return fix,
        // 2026-11-23: this leg used to removeAllViews() on
        // the way out — the screenBox pattern, whose pages
        // ARE rebuilt per navigation. The chat surface is
        // not rebuilt: ensureChatRecycler early-returns on
        // the standing instance, so nothing ever re-attached
        // it, and every return from another screen rendered
        // into a detached view — a blank chat until the
        // activity itself was recreated. Hiding is enough:
        // a GONE host draws nothing, and the windowed
        // surface holds only a screenful of bound views.)
        if (::chatHost.isInitialized) {
            chatHost.visibility = if (name == "chat") View.VISIBLE else View.GONE
        }
        // V14: the chat column swaps its two hosts — the
        // thread host on chat, screenBox everywhere else.
        // (applyLayoutState runs below, after screen = name:
        // it reads the NEW screen.)
        threadHost?.visibility = if (name == "chat") View.VISIBLE else View.GONE
        if (::screenBox.isInitialized) {
            screenBox.visibility = if (name == "chat") View.GONE else View.VISIBLE
        }
        // vc88 Changes 19+20: arriving on chat from any other
        // screen is an ENTRY — mark it so the renderChat below
        // lands on the newest message even when the chat id
        // did not change (a tab return to the same chat). A
        // chat self-refresh (already on chat) is not an entry
        // and never yanks a reader; a cold open's first show
        // needs no mark — lastChatId still differs there, so
        // chatChangedNow carries it.
        if (name == "chat" && screen != "chat") chatEntryPending = true
        navFromScreen = screen
        screen = name
        screenArg = arg
        // vc89 CHANGE 4 (owner device report 2026-11-18 17:06
        // EST, v15.5.1 — the side-panel tab glow stuck on the
        // first tab): the panel's remembered tab is recorded
        // HERE, at every landing on a tab screen — not only at
        // panel-open time. vc88 derived the glow from
        // NovaPanelLogic.currentTab(screen, lastTabScreen),
        // but lastTabScreen was written ONLY when the panel
        // itself opened (the openPanel capture and the
        // show("chats") capture above), so a tab switch made
        // through the panel rows or the bottom tab bar never
        // updated it: it kept its previous value — initially
        // "chat" — and every panel render that must fall back
        // to the remembered tab (the full-page panel, whose
        // screen string is "chats" and so never wins
        // currentTab's first leg, and any sub-page under a
        // tab) lit Main chat forever. Recording the landing
        // itself makes the remembered value the tab he is
        // actually on, whichever door he used to get there.
        // vc96 Defect B: "chat" leaves this set. Chat is the
        // panel's HOST screen, not a selection event — landing
        // back on it must not erase the selection record the
        // panel's glow now derives from, or the glow would snap
        // back to Main chat on every return. Main-chat
        // SELECTION is still recorded — by its own doors: the
        // panel row tap, the side-chat tap and the new-chat
        // pencil each write lastTabScreen = "chat" themselves.
        if (name in listOf("ideas", "goals", "feeds", "book", "video")) lastTabScreen = name
        // vc83 item 1: a screen change while resumed refreshes
        // the foreground truth the onResume snapshot would
        // otherwise leave stale — the marker names the new
        // screen, and landing on chat re-reads the foreground
        // chat (and clears its shade entry, as onResume does).
        if (faceResumed) {
            lastMarkerWriteMs = System.currentTimeMillis()
            NovaForegroundMarker.write(filesDir, screen)
            if (name == "chat") {
                val fgId = try {
                    NovaChat.activeChat().optString("id")
                } catch (e: Exception) {
                    null
                }
                NovaNotify.foregroundChatId = fgId
                if (fgId != null) NovaNotify.cancel(this, fgId)
                // vc83: the delivered-in-app reminder drain
                // rides the same seat as the notification
                // relay (the "chat" branch below relays; the
                // drain runs here so it also fires when show
                // is re-entered from another screen).
                NovaChat.surfaceReminderFollowUps()
            }
        }
        // V14: the docks belong to the chat screen — re-apply
        // now the new screen is the current one.
        applyLayoutState()
        // TWO-LINES RULE (owner order F-U, 2026-11-16): the
        // two-lines button lived ONLY on the main chat. The left
        // panel ("chats") is full-bleed with its own chrome, so
        // while it is open the whole chat top bar + status row
        // are GONE — no top bar rides over the panel. Any other
        // screen keeps its top bar. vc213 §MENU: the button
        // itself is REMOVED (owner, 2026-12-01) — the rule
        // (NovaFaceLogic, fixture-proved) now drives only the
        // chat-only Open button's stand-down, below.
        if (::topBar.isInitialized) {
            val barVis = if (NovaFaceLogic.topBarVisible(name)) View.VISIBLE else View.GONE
            topBar.visibility = barVis
            // vc213 §MENU: the two-lines button's visibility
            // write stood here; the button is removed (see
            // buildFace), so there is nothing to drive. The
            // rule (NovaFaceLogic.twoLinesVisible) still
            // drives the Open button below, unchanged.
            // vc60 G5: the back chevron takes the same left
            // slot on every page that has neither the
            // two-lines button nor its own top-left exit.
            if (backBtn != null) {
                backBtn?.visibility =
                    if (NovaFaceLogic.backVisible(name)) View.VISIBLE else View.GONE
            }
            // vc88 Change 12: the Open button lives ONLY on
            // the chat page — the same chat-only rule as the
            // two-lines button (NovaFaceLogic.twoLinesVisible).
            if (openBtn != null) {
                openBtn?.visibility =
                    if (NovaFaceLogic.twoLinesVisible(name)) View.VISIBLE else View.GONE
            }
            // BUILD 33 §GROUP-ICON: the Group room button
            // stands down off the chat screen beside
            // openBtn (refreshGroupBtn carries the rule +
            // the badge).
            if (groupBtn != null) {
                refreshGroupBtn()
            }
            // vc88 Change 21: the REVIEW icon is chat-only too
            // (the same stand-down as openBtn) AND count-driven
            // — refreshReviewBtn applies both halves of the rule.
            if (reviewBtn != null) {
                refreshReviewBtn()
            }
            // vc58 (approved fix face): on the chat, the bar's
            // own title stands down — the chat header carries
            // JUST the Nova logo (the name capsule was removed
            // in vc59 F1 and no name or status text is composed
            // on the chat face; the owner settlement of
            // 2026-11-21 18:45–18:48 EST confirms the form: logo
            // alone, the top-right menu staying). Other screens
            // keep the title.
            if (::topTitle.isInitialized) {
                // INVISIBLE, not GONE: the title is the bar's
                // weight-1 spacer child — GONE would collapse
                // the bar and drag the call pill left (panel).
                topTitle.visibility = if (name == "chat") View.INVISIBLE else View.VISIBLE
                leftPanelIcon?.visibility = if (name == "chat") View.VISIBLE else View.GONE
                // vc131: the mark stands on chat exactly where
                // the title stands down; the readout refreshes
                // with the screen. BUILD 29 LEG 3: on the chat
                // the mark now follows the opening state (it
                // stands only till the first message) — show()
                // renders it through the same applyOpeningMark
                // seam from the standing openingFaceOn, and
                // renderChat's reconcile settles it live.
                applyOpeningMark(NovaOpeningFace.state(onChat = name == "chat", chatEmpty = openingFaceOn))
                refreshContextToken()
            }
            if (name == "chat" && ::capName.isInitialized) {
                capName.text = NovaStore.settings().optString("novaName", "Nova").ifEmpty { "Nova" }
            }
        }
        // Leaving a live screen releases its singleton callback:
        // the auto view installs a closure capturing this
        // Activity, and a stale one must not outlive the screen.
        // (vc73: the monitor callback is gone with NovaMonitor.)
        if (name != "autolive") NovaAutoRun.onLiveChanged = null
        composerBar.visibility = if (name == "chat") View.VISIBLE else View.GONE
        // vc214 amendment §STEPS: the work-live toggle row
        // underneath the chat bar lives and dies with the
        // chat screen, exactly like the composer above it.
        // vc59 F10: the picker bar lives and dies with the chat
        // screen, exactly like the composer it sits above.
        if (::modelBar.isInitialized) modelBar.visibility = if (name == "chat") View.VISIBLE else View.GONE
        // vc215 §STEPS-VSCODE: the seat dropdown lives and
        // dies with the chat screen too — and never survives
        // a screen change standing open.
        if (name != "chat") closeSeatDrop()
        if (name != "setpage") settingsPageKey = ""
        // vc93 A3-27 (call site): leaving the Secure credentials
        // page re-masks every revealed password — the wallet
        // file's revealed set is cleared on any navigation whose
        // target is not the credentials setpage itself (a
        // self-refresh of that page keeps its reveals, exactly
        // like the settingsPageKey reset above keeps its key).
        if (!(name == "setpage" && arg == "credentials")) NovaSettingsWallet.clearCredShown()
        // vc93 A2-4: the secure-entry card's host stands down
        // off the chat screen (and re-derives on chat renders).
        if (name != "chat") refreshSecureCardHost()
        // vc93 A3-8: capture the outgoing page's scroll position
        // for a self-refresh, before the clear below destroys
        // the outgoing ScrollView.
        val savedPageScrollY = if (selfRefresh) screenBoxScrollView()?.scrollY ?: 0 else 0
        screenBox.removeAllViews()
        when (name) {
            "chat" -> {
                topTitle.text = NovaStore.settings().optString("novaName", "Nova").ifEmpty { "Nova" }
                // vc60 G22-relay: opening the chat is a relay
                // point — anything captured since the last
                // telling is spoken by her here, once (D9). The
                // door itself no-ops when access is not granted
                // or nothing is pending.
                NovaChat.relayPendingNotifications()
                renderChat()
                // Defect-fix lane (defect 4): arriving in the
                // chat restores the active chat's draft (after
                // the render, so nothing overwrites it).
                restoreComposerDraft()
                // vc102 Scope C: arriving in the chat face
                // re-renders the pending-ask card above the
                // chat bar from the stored ask, if one waits.
                try { NovaPendingCard.refresh(this) } catch (e: Exception) { }
            }
            "chats" -> {
                topTitle.text = "Chats"
                NovaScreens.chatsList(this, screenBox)
            }
            "search" -> {
                topTitle.text = "Search"
                NovaScreens.searchPage(this, screenBox, arg)
            }
            // vc80 (owner order 2026-11-18, Settings &
            // Setup build): the Settings routes REMOVED by
            // vc73 Amendment 13 are RESTORED at this seam —
            // the index route and the category-page route.
            // Settings is an ordinary pushed screen, NOT a
            // root screen (NovaFaceLogic.isRootScreen is
            // untouched), so Back from a category page
            // returns to the index and Back from the index
            // returns to the door's screen. Each renderer
            // gets the scrolled page column plus a refresh
            // lambda that re-shows the same route (a
            // self-refresh is stack-neutral in show()).
            "settings" -> {
                topTitle.text = "Settings"
                val inner = NovaScreens2.scrollBox(this, screenBox)
                NovaSettings.index(this, inner) { show("settings") }
                // BUILD 94 (owner, 2026-11-28): the two appended
                // rows that stood here are GONE by his word —
                // the Logs & snapshots door is now the "logs"
                // CATEGORIES entry (the Logs tab), and the
                // Check-ins door's controls live inside the
                // Permissions page. Nothing is appended below
                // the index any more.
            }
            "setpage" -> {
                settingsPageKey = arg
                topTitle.text = NovaSettings.pageTitle(arg)
                val inner = NovaScreens2.scrollBox(this, screenBox)
                NovaSettings.page(this, inner, arg) { show("setpage", arg) }
            }
            "goals" -> {
                topTitle.text = "Goals"
                NovaScreens2.goalsPage(this, screenBox)
            }
            "feeds" -> {
                topTitle.text = "Feeds"
                NovaFeedsPage.page(this, screenBox)
            }
            "book" -> {
                topTitle.text = "Book"
                NovaBookPage.page(this, screenBox)
            }
            // Self-drive build: the Video tab's page (the
            // package's dashboard door — NovaVideoPage).
            "video" -> {
                topTitle.text = "Video"
                NovaVideoPage.videoPage(this, screenBox)
            }
            "bookCustomer" -> {
                topTitle.text = "Customer"
                NovaBookPage.customerPage(this, screenBox, arg)
            }
            "bookAdd" -> {
                topTitle.text = "New customer"
                NovaBookForm.addPage(this, screenBox)
            }
            "bookEdit" -> {
                topTitle.text = "Edit customer"
                NovaBookForm.editPage(this, screenBox, arg)
            }
            "ideas" -> {
                topTitle.text = "Ideas"
                NovaScreens.furniture(this, screenBox, "ideas")
            }
            "people" -> {
                topTitle.text = "People"
                NovaScreens2.peoplePage(this, screenBox)
            }
            "person" -> {
                topTitle.text = "Person"
                NovaScreens2.personPage(this, screenBox, arg)
            }
            "today" -> {
                topTitle.text = "Today"
                NovaScreens2.todayPage(this, screenBox)
            }
            "project" -> {
                topTitle.text = "Project"
                NovaScreens2.projectPage(this, screenBox, arg)
            }
            "goal" -> {
                topTitle.text = "Goal"
                NovaScreens2.goalPage(this, screenBox, arg)
            }
            "mddocs" -> {
                topTitle.text = if (arg.isEmpty()) "Her .md files" else arg
                NovaScreens2.mdDocsPage(this, screenBox, arg)
            }
            "languages" -> {
                topTitle.text = "Languages"
                NovaScreens2.languagesPage(this, screenBox)
            }
            "sites" -> {
                topTitle.text = "Sites"
                NovaScreens2.sitesPage(this, screenBox)
            }
            "site" -> {
                topTitle.text = "Site"
                NovaScreens2.sitePage(this, screenBox, arg)
            }
            "connectors" -> {
                topTitle.text = "Connectors"
                NovaConnectors.home(this, screenBox)
            }
            "connector" -> {
                topTitle.text = "Connector"
                NovaConnectors.detail(this, screenBox, arg)
            }
            // vc94 Order 12: the "gmail" / "plaid" / "googlecal" /
            // "googledrive" / "googlesheets" / "googledocs" routes
            // are REMOVED with their connectors — the pages they
            // opened no longer exist. An unknown route lands on
            // the named fallback, as for every dead route.
            "autolive" -> {
                topTitle.text = "Live view"
                NovaScreens.autoLive(this, screenBox)
            }
            "notifinbox" -> {
                // vc60 G22: the captured-notifications view
                // (the chat doors + the view's own refresh land
                // here; its old Settings › Notifications row is
                // gone with Settings, vc73 Amendment 13 — the
                // inbox and its chat door were never Settings
                // machinery and survive).
                topTitle.text = "Notifications"
                NovaScreens.notificationsInbox(this, screenBox)
            }
            // vc93 A3-34: an unknown route must never leave a
            // blank screenBox under a stale title — say so in
            // the chat thread and go back to where he was.
            else -> {
                NovaChat.surfaceNote("That page is not here.")
                goBack()
            }
        }
        // BUILD 33 §MOTIONSITES (leg D): every page but the
        // chat glides/staggers in on a REAL navigation — the
        // settings index and every category page, Ideas,
        // Goals, Feeds, Book, Video, the cabinet/memory
        // pages, Connection, Data, side chats, people, today,
        // projects, connectors, and the rest of the routes
        // above all ride this one seam (their rows, words,
        // destinations and behaviour stand exactly as built;
        // only the entrance moves). A self-refresh is NOT an
        // open — a switch toggle's re-show, the connectors
        // toggle, the inbox dismiss must not re-stagger the
        // page under his thumb — and the chat screen is
        // fenced: its thread, composer, top bar and steps
        // form never pass through here.
        if (!selfRefresh && name != "chat") NovaMotion.staggerPage(screenBox)
        // vc93 A3-8: restore a self-refresh's scroll position
        // onto the freshly built page, clamped to the new
        // content's height (posted, so the new page has laid
        // out before the clamp is measured).
        if (selfRefresh && savedPageScrollY > 0) {
            val newScroll = screenBoxScrollView()
            if (newScroll != null) {
                newScroll.post {
                    val child = newScroll.getChildAt(0)
                    val maxY = if (child != null) maxOf(0, child.height - newScroll.height) else 0
                    newScroll.scrollTo(0, minOf(savedPageScrollY, maxY))
                }
            }
        }
    }

    /** vc93 A3-8: the page ScrollView inside screenBox, if the
     *  current page built one (the shared scrollBox idiom adds
     *  it as a direct child; the search descends so a page that
     *  nests it one level deep is still found). */
    private fun screenBoxScrollView(): ScrollView? {
        if (!::screenBox.isInitialized) return null
        fun find(v: View): ScrollView? {
            if (v is ScrollView) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val r = find(v.getChildAt(i))
                    if (r != null) return r
                }
            }
            return null
        }
        return find(screenBox)
    }

    /**
     * vc60 G5: one step back — pop the recorded (screen, arg)
     * and show it under the navigatingBack flag (so the
     * landing does not push again); an empty stack falls to
     * the chat root. The on-screen chevron, the chats-panel
     * chevron (via show) and the system Back key all land
     * here, so they can never disagree.
     */
    fun goBack() {
        try { NovaJournal.write("nav", "goBack", "from=$screen stack=${screenStack.size}") } catch (e: Exception) { }
        if (settingsDoorFromPowers && screen == "settings") { finish(); return }
        val prev = if (screenStack.isEmpty()) null else screenStack.removeLast()
        navigatingBack = true
        try {
            if (prev != null) show(prev.first, prev.second) else show("chat")
        } finally {
            navigatingBack = false
        }
    }

    // ---------- chat screen ----------

    /* Scrollfix lane (Stage B, 2026-11-22): the chat surface.
     * ONE RecyclerView for the activity's life, created lazily
     * at the first chat render into chatHost and never removed
     * — renders reconcile its data through NovaChatListModel +
     * NovaChatAdapter instead of destroying and rebuilding a
     * ScrollView (the send-time scroll lock: the old surface
     * died several times a second during a turn, taking his
     * gesture and his anchor with it). chatItems/chatItemsChatId
     * are the standing model the adapter serves; chatMsgById
     * resolves a MESSAGE item back to its stored row for the
     * bind. The ScrollView/LinearLayout pair this replaces
     * (chatScroll/chatList) is retired. */
    private var chatRecycler: androidx.recyclerview.widget.RecyclerView? = null
    private var chatAdapter: NovaChatAdapter? = null
    private var chatItems: List<NovaChatListModel.Item> = emptyList()
    private var chatItemsChatId: String = ""
    private var chatMsgById: Map<Long, JSONObject> = emptyMap()
    private val pendingActionCardRise = mutableSetOf<Long>()
    private val risenActionCardIds = LinkedHashSet<Long>()
    private data class HistoryCardState(val count: Int, val summary: String, val expanded: Boolean)
    private var historyCardState = HistoryCardState(0, "", false)
    private val expandedHistoryChats = mutableSetOf<String>()
    private var chatContentRangeSeen = -1
    // vc93 A2-13: the dead MESSAGE_BLOCK_GAP_DP constant is
    // DELETED — it claimed a 24dp inter-block gap (12 + 12)
    // that no site ever applied. The real gap is 16dp: 8dp
    // above + 8dp below each message block, applied at the
    // setPadding site in messageView, which is now the only
    // statement of the number.

    /** Land dictated text in the composer (her Whisper
     *  ear's landing): append
     *  to the draft — dictation must never silently eat words
     *  the owner already typed — and arm the vc101 voice
     *  turn-kind marker. */
    private fun landDictationText(text: String) {
        if (!::composerInput.isInitialized) return
        val existing = composerInput.text.toString()
        val merged = if (existing.isEmpty()) text else existing.trimEnd() + " " + text
        composerInput.setText(merged)
        composerInput.setSelection(merged.length)
        if (text.isNotEmpty()) NovaChat.voiceDraftArmed = true
    }

    // ---------- defect-fix lane (defect 8 pull-forward, 2026-11-22): the dictation order ----------
    // BUILD 93 VOICE STRIP: Whisper (NovaVoiceStack, in her
    // Linux) is the ONLY ear — the mic records a WAV, Whisper
    // transcribes, the text lands in the composer. The
    // phone's recognizer road and the built-in sherpa ear
    // are CUT. When Whisper is not ready the tap kicks her
    // setup and names the wall in plain words — never a raw
    // code, and the composer at rest on every exit
    // (defects 4/6).
    @Volatile private var hearRecording = false

    /** The mic's dictation door, routed. A tap while her ear
     *  is recording stops it and transcribes. */
    private fun startDictationRouted() {
        if (hearRecording) {
            hearRecording = false
            paintHearState(null)
            val path = try { NovaBridgeHost.bridge?.stopHearRecording() } catch (e: Exception) { null } ?: ""
            if (path.isNotEmpty()) {
                transcribeHearClip(path)
            } else {
                NovaChat.surfaceNote("I didn't catch any audio that time — your draft is untouched, tap the mic to try again.")
                refreshComposerActions()
            }
            return
        }
        val rec = try { NovaVoiceStack.record(applicationContext) } catch (e: Exception) { null }
        if (rec != null && rec.hearReady) {
            val r = try { NovaBridgeHost.bridge?.startHearRecording() } catch (e: Exception) { null }
            if (r != null && r.startsWith("OK")) {
                hearRecording = true
                paintHearState("⏺ Listening — tap mic to stop")
                return
            }
            if (r != null && r.startsWith("BLOCKED")) {
                // A plain-words refusal from the recorder
                // itself (permission, a held mic) — said out
                // loud, composer at rest; no fallback hides it.
                NovaChat.surfaceNote("Dictation did not start: ${r.removePrefix("BLOCKED:").trim()}")
                refreshComposerActions()
                return
            }
            // Any other failure ends honestly — there is no
            // other ear to fall through to.
            NovaChat.surfaceNote("Dictation did not start: my ear would not open that time — your draft is untouched, tap the mic to try again.")
            refreshComposerActions()
            return
        }
        // Whisper-or-none (build 93 strip): her own ear is
        // not ready — kick its setup and name the wall in the
        // mic road's state-line style. No other ear serves
        // this tap.
        kickHearSetupOnce()
        try {
            val granted = checkSelfPermission(NovaMicRoad.PERMISSION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            NovaJournal.write(
                "voice", "mic-road",
                "Dictation tap could not be served — Whisper is the only ear and it is not ready: " +
                    NovaMicRoad.stateLine(granted, earReady = false)
            )
        } catch (e: Exception) { }
        // BUILD 95: the ear's wall records its hit on its
        // own blocker (whisper-not-ready) through the
        // program seam — named in chat as shipped, and in
        // the blocker log from this build on.
        NovaBlockerLog.programHit(
            "whisper-not-ready", "dictation · mic tap", "Whisper is not ready",
            "dictation start", "the ear did not open"
        )
        NovaChat.surfaceNote("I can't hear you yet — my own ear (Whisper, in my Linux) is not set up, and there is no other ear to hear through. I've kicked its setup; give it a little while and tap the mic again. Typing still reaches me.")
        refreshComposerActions()
    }

    /** Transcribe a finished hear clip off the UI thread
     *  through her Whisper ear — the only ear (build 93
     *  strip). Land the text, or name the failure plainly:
     *  a failed ear is named from its own failure word
     *  (lastHearError); a quiet room names nothing beyond
     *  the miss. There is no fallback ear. Every exit
     *  repaints the composer at rest. */
    private fun transcribeHearClip(path: String) {
        paintHearState("Hearing…")
        Thread {
            val text = try {
                NovaVoiceStack.transcribe(applicationContext, java.io.File(path))
            } catch (e: Exception) { null }
            runOnUiThread {
                paintHearState(null)
                if (!text.isNullOrBlank()) {
                    landDictationText(text)
                } else {
                    val hearError = try {
                        NovaVoiceStack.lastHearError(applicationContext)
                    } catch (e: Exception) {
                        null
                    }
                    if (!hearError.isNullOrBlank()) {
                        try {
                            NovaJournal.write(
                                "voice", "dictation-ear-failed",
                                "Dictation: her own hearing leg failed ($hearError). Named plainly in chat; Whisper is the only ear, so no fallback opened."
                            )
                        } catch (e: Exception) { }
                        // BUILD 95: the hear leg's failure
                        // records its hit on the ear's blocker.
                        NovaBlockerLog.programHit(
                            "whisper-not-ready", "dictation · hear leg", hearError,
                            "transcribe the hear clip", "nothing landed"
                        )
                        NovaChat.surfaceNote("My own ear failed that time, so nothing landed — and there is no other ear to hear through. Your draft is untouched; tap the mic to try again.")
                    } else {
                        NovaChat.surfaceNote("I didn't catch any words that time — your draft is untouched, tap the mic to try again.")
                    }
                }
                refreshComposerActions()
            }
        }.start()
    }

    /** The ear's listening state in the mic's own state slot
     *  (the refreshVoiceBtn paint discipline); null clears it
     *  back to the voice state's own truth. */
    private fun paintHearState(label: String?) {
        if (!::voiceNoteBtn.isInitialized) return
        if (label == null) {
            refreshVoiceBtn()
            return
        }
        voiceNoteBtn.text = label
        voiceNoteBtn.visibility = View.VISIBLE
        micIcon?.visibility = View.GONE
        micGlyph?.visibility = View.GONE
    }

    /** Kick the ear's setup (the ~0.7 GB hearing download in
     *  her Linux) when a dictation tap finds it unready —
     *  her own setup leg, under NovaVoiceStack's retry
     *  discipline: a kick that never landed is kicked again
     *  by a later tap, never left standing as a one-time
     *  flag that fired once and failed. This tap gets no
     *  dictation — Whisper is the only ear (build 93 strip),
     *  so the tap names the wall and a later tap serves. */
    private fun kickHearSetupOnce() {
        try {
            NovaVoiceStack.ensureSetupKicked(applicationContext, "a dictation tap")
        } catch (e: Exception) { }
    }

    private val voiceTickHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val voiceTick = object : Runnable {
        override fun run() {
            if (!::voiceNoteBtn.isInitialized) return
            // vc93 A4-15: refreshVoiceBtn() OWNS the tick cadence
            // (it remove+posts this runnable while RECORDING).
            // The second repost that stood here double-scheduled
            // the same runnable every cycle; it is deleted — one
            // repost owner only.
            refreshVoiceBtn()
        }
    }

    private fun refreshVoiceBtn() {
        if (!::voiceNoteBtn.isInitialized) return
        val st = NovaChat.voiceStateJson()
        val state = st.optString("state")
        // vc58 (D2): the single mic's state display — while a
        // voice note records or waits, the state text takes the
        // icon's slot ("⏺ Ns" ticking, "Send note"); at rest the
        // line-icon mic alone shows. One control, never two.
        when (state) {
            // While recording, the live elapsed lives in
            // elapsedMs (durationMs is set only at stop).
            "RECORDING" -> {
                voiceNoteBtn.text = "⏺ ${(st.optLong("elapsedMs") / 1000)}s"
                voiceNoteBtn.visibility = View.VISIBLE
                micIcon?.visibility = View.GONE
                micGlyph?.visibility = View.GONE
                voiceWave?.visibility = View.VISIBLE
                val el = st.optLong("elapsedMs")
                voiceWaveBars.forEachIndexed { idx, bar ->
                    val lvl = 0.5 + 0.5 * kotlin.math.sin(el / 280.0 + idx * 1.35)
                    val hgt = NovaUi.dp(this, (7 + (lvl * 11)).toInt())
                    bar.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(this, 3), hgt).apply { rightMargin = NovaUi.dp(this@NovaMainActivity, 2) }
                }
            }
            "READY" -> {
                voiceNoteBtn.text = "Send note"
                voiceNoteBtn.visibility = View.VISIBLE
                micIcon?.visibility = View.GONE
                micGlyph?.visibility = View.GONE
                voiceWave?.visibility = View.GONE
            }
            else -> {
                voiceNoteBtn.visibility = View.GONE
                voiceWave?.visibility = View.GONE
                micIcon?.visibility = View.VISIBLE
                micGlyph?.visibility = View.VISIBLE
            }
        }
        if (state == "RECORDING") {
            voiceTickHandler.removeCallbacks(voiceTick)
            voiceTickHandler.postDelayed(voiceTick, 500)
        }
        refreshComposerActions()
    }

    /** The one mic's tap (vc58, D2): a recording stops, a ready
     *  note sends, otherwise the tap is DICTATION — Muse's mic
     *  behaviour. */
    private fun onMicTap() {
        // vc88 CHANGE 29 (owner order 2026-11-18 15:52 EST):
        // MIC-PRESS-TO-INTERRUPT — while she is speaking, a
        // press on the mic stops her speech and she listens
        // (NovaVoice.stopSpeaking, the stop entry the live
        // call registers its own stopper on). It returns true
        // only when speech actually stopped; with nothing
        // speaking, the tap falls through to the shipped
        // behaviour below, untouched. (During a call the call
        // overlay covers the composer, so the in-call
        // interrupt his hand can reach is the call-surface
        // tap; this leg covers speech with the composer
        // reachable, and any speaker that registers later.)
        if (NovaVoice.stopSpeaking()) return
        when (NovaChat.voiceStateJson().optString("state")) {
            "RECORDING" -> NovaChat.stopVoiceNote()
            "READY" -> NovaChat.sendVoiceNote()
            else -> {
                // Defect-fix lane (defect 8): dictation is
                // ROUTED — her Whisper ear is the only ear
                // (build 93 strip; startDictationRouted).
                startDictationRouted()
                return
            }
        }
        refreshVoiceBtn()
    }

    /** The one mic's long-press: start a voice note (or discard
     *  a ready one — the shipped READY discard, kept). */
    private fun onMicLongPress(): Boolean {
        return when (NovaChat.voiceStateJson().optString("state")) {
            "READY" -> {
                NovaChat.discardVoiceNote()
                refreshVoiceBtn()
                true
            }
            "RECORDING" -> false
            else -> {
                NovaChat.startVoiceNote()
                refreshVoiceBtn()
                true
            }
        }
    }

    /**
     * Muse's mic/send swap (vc58, D2/D8): exactly one of the
     * mic and the send circle occupies the bar's right slot —
     * the mic while the field is empty, the send arrow while
     * there is text, the stop square while she is answering,
     * and the mic control (carrying its state text) while a
     * voice note is recording or ready.
     */
    /** The composer button's mode right now (vc59 F11), from
     *  the same inputs refreshComposerActions renders — the
     *  tap handlers decide by this mode, never by busy alone. */
    private fun composerModeNow(): String {
        val vs = try {
            NovaChat.voiceStateJson().optString("state")
        } catch (e: Exception) {
            ""
        }
        val hasText = ::composerInput.isInitialized && composerInput.text.toString().isNotEmpty()
        return NovaChat.composerAction(
            // vc111: Stop visibility follows the VISIBLE chat's
            // turn — a turn running on another chat never puts
            // this chat's composer into Stop mode.
            NovaChat.visibleChatBusy(), hasText, pendingAttachment != null,
            vs == "RECORDING" || vs == "READY"
        )
    }

    /** vc88 Change 21: the REVIEW icon's one visibility rule —
     *  visible iff the chat screen is showing AND at least one
     *  card waits in NovaPendingCards; GONE otherwise (the
     *  same chat-only stand-down openBtn gets in show(), here
     *  derived from the registry count). Called from show(),
     *  renderChat() and the registry's onChanged consumer. */
    private fun refreshReviewBtn() {
        val b = reviewBtn ?: return
        b.visibility =
            if (screen == "chat" && NovaPendingCards.count() > 0) View.VISIBLE else View.GONE
    }

    /** Self-drive build: the self-drive executor's tab door —
     *  run the shipped tab switch (show) on the UI thread, so
     *  a LIVE drive is watched exactly as his own tap would
     *  be. */
    fun showTabDoor(tab: String) {
        runOnUiThread {
            try {
                show(tab)
            } catch (e: Exception) {
            }
        }
    }

    /** The Cabinet build (Episode 14 correction): the flat
     *  token readout's one refresh — the ACTIVE chat's
     *  context tokens through NovaChat.contextTokenLine
     *  (the estimator of record over the carried history:
     *  the number she manages is the number he reads). The
     *  readout rides the model bar, which the chat face's
     *  visibility driver already shows and hides with the
     *  chat, so it needs no off-chat stand-down. Any
     *  failure reads an honest zero. Replaces BUILD 69's
     *  refreshContextStrip — the bubble strip it fed is
     *  removed entire, its Clear door with it (deletion
     *  lives on the per-message road). */
    private fun refreshContextToken() {
        val view = contextTokenView ?: return
        view.text = try {
            NovaChat.contextTokenLine(NovaChat.messages())
        } catch (e: Exception) {
            "0 tokens"
        }
    }


    // SLASH-COMMANDS (prep lane, DESIGN.md §Dispatch 1): the
    // composer picker card. The grammar is pure
    // (NovaSlashTrigger.pickerFragment): the card shows only
    // while the composer text is exactly a command being
    // composed — a leading "/" with no space/newline yet. A "/"
    // anywhere else (mid-sentence, a path, a URL) never opens
    // it. Rows come from NovaSlashRegistry.filter (prefix-first,
    // then substring over slash/alias/label/group); the card
    // shows at most six rows plus a "keep typing" line, so it
    // never grows over the thread.
    private fun refreshSlashPicker() {
        val card = slashPickerCard ?: return
        if (!::composerInput.isInitialized) return
        val fragment = NovaSlashTrigger.pickerFragment(composerInput.text?.toString() ?: "")
        if (fragment == null) {
            card.visibility = View.GONE
            return
        }
        val matches = try {
            NovaSlashRegistry.filter(fragment)
        } catch (e: Exception) {
            emptyList()
        }
        if (matches.isEmpty()) {
            card.visibility = View.GONE
            return
        }
        card.removeAllViews()
        val shown = matches.take(6)
        for (cmd in shown) {
            // vc206 (Section G1 — owner report 2026-11-30
            // 07:51 EST: "it's not letting my use touch
            // them"): the row stood as a bare WRAP_CONTENT
            // TextView — its live touch target was only the
            // glyphs' own strip, so a tap anywhere else on
            // the row's line (most of the card's width)
            // landed on the card and died. The row is now a
            // full-width container at a real row height
            // (46dp), clickable as a whole, the text inside
            // it — the whole row is the target.
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.isClickable = true
            row.isFocusable = false
            row.setPadding(NovaUi.dp(this, 6), 0, NovaUi.dp(this, 6), 0)
            row.contentDescription = "/${cmd.slash} — ${cmd.label}"
            val rowText = NovaUi.text(this, "/${cmd.slash} — ${cmd.label}", 14.5f, NovaTheme.chatInk())
            row.addView(rowText)
            NovaUi.pressClean(row)
            row.setOnClickListener { onSlashPick(cmd) }
            card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 46)))
        }
        if (matches.size > shown.size) {
            val more = NovaUi.text(this, "+ ${matches.size - shown.size} more — keep typing to narrow the list", 12.5f, NovaTheme.muted())
            more.setPadding(NovaUi.dp(this, 6), NovaUi.dp(this, 3), NovaUi.dp(this, 6), NovaUi.dp(this, 5))
            card.addView(more)
        }
        card.visibility = View.VISIBLE
    }

    // A tapped picker row (DESIGN.md §Dispatch 1): an
    // argument-taking command fills "/name " into the composer
    // (the trailing space closes the picker — the fragment
    // grammar — and his arguments follow as ordinary typing);
    // a no-argument door/page/self command sends directly,
    // through the same NovaChat.sendUser seat as a typed send,
    // so its own interceptor answers it. No pending state is
    // held either way.
    private fun onSlashPick(cmd: NovaSlashRegistry.Command) {
        val noArgsDoor = when (cmd.route) {
            NovaSlashRegistry.Route.DOOR -> cmd.slash != "term"
            NovaSlashRegistry.Route.PAGE, NovaSlashRegistry.Route.SELF -> true
            NovaSlashRegistry.Route.TOOL -> false
        }
        if (noArgsDoor) {
            composerInput.setText("")
            slashPickerCard?.visibility = View.GONE
            NovaChat.sendUser("/" + cmd.slash)
        } else {
            val fill = "/" + cmd.slash + " "
            composerInput.setText(fill)
            composerInput.setSelection(fill.length)
            composerInput.requestFocus()
        }
    }

    private fun refreshComposerActions() {
        if (!::sendBtn.isInitialized || !::micControl.isInitialized) return
        // vc59 F11 (owner order 2026-11-16 10:22 EST): ONE
        // mode — NovaChat.composerAction — decides the swap,
        // the send button's glyph and its description. While
        // she works with an empty field the button is Stop;
        // typing flips it back to Send (a staged attachment
        // alone is sendable too — sendCurrent's own contract:
        // text may be empty with an attachment; the swap must
        // offer Send for it, panel blocker carried from vc58).
        when (composerModeNow()) {
            "voice" -> {
                micControl.visibility = View.VISIBLE
                sendBtn.visibility = View.GONE
            }
            "stop" -> {
                micControl.visibility = View.GONE
                sendBtn.visibility = View.VISIBLE
                sendBtn.text = "■"
                sendBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
                sendBtn.contentDescription = "Stop"
            }
            "send" -> {
                micControl.visibility = View.GONE
                sendBtn.visibility = View.VISIBLE
                sendBtn.text = "↑"
                sendBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18f)
                sendBtn.contentDescription = "Send"
            }
            else -> { // "mic"
                micControl.visibility = View.VISIBLE
                sendBtn.visibility = View.GONE
            }
        }
    }

    /**
     * vc93 A2-4: the secure-entry card's ONE host door. The card
     * lives in [secureCardHost] (buildFace, chat column, above
     * the composer strip) — built ONCE per capture through
     * NovaCards.secureTabCard and removed when the capture
     * closes. A capture's identity here is its rendered state
     * (slot / label / burn shape / saved-key shape): while that
     * key is unchanged the hosted view is kept exactly as it
     * is, so a thread re-render never touches the masked
     * field's focus, cursor or IME. Off the chat screen, or
     * with no capture open, the host is emptied and GONE.
     */
    private fun refreshSecureCardHost() {
        val host = secureCardHost ?: return
        val tab = if (screen == "chat") NovaChatDoors.secureTab() else null
        if (tab == null) {
            if (secureCardView != null) {
                host.removeAllViews()
                secureCardView = null
                secureCardKey = ""
            }
            host.visibility = View.GONE
            return
        }
        val key = listOf(
            tab.slot, tab.label, tab.fromBurn, tab.burnKind,
            tab.savedKeyPresent, tab.savedKeyLast4
        ).joinToString("|")
        if (secureCardView == null || secureCardKey != key) {
            host.removeAllViews()
            val card = styledCard("secure", NovaCards.secureTabCard(this, tab))
            host.addView(card)
            secureCardView = card
            secureCardKey = key
        }
        host.visibility = View.VISIBLE
    }

    /**
     * gate build: the device-proof card's answer door. The
     * tap IS his decision: it is recorded in the promotion
     * ledger by NovaDeviceProofs.answerPending (actor
     * "owner" is written nowhere else), and the record line
     * lands in the thread. "Correct the record" writes no
     * decision — it asks him what is wrong.
     */
    fun onDeviceProofDecision(decision: String) {
        val storeDir = NovaStore.currentFile()?.parentFile
        val note = if (storeDir != null) {
            NovaDeviceProofs.answerPending(storeDir, decision)
        } else {
            NovaDeviceProofs.clearPending()
            "No store is open — nothing was recorded."
        }
        if (note != null) NovaChat.appendMessage("nova", note)
        renderChat()
    }

    private fun renderChat() {
        // UI DOTS-1: no dots view exists anymore (the animated
        // typing-dots class was removed) — the field stays null;
        // kept so any stale reference resolves to a no-op.
        typingDotsView = null
        // vc131: the token-usage readout refreshes with every
        // render (the anchor moves as turns land).
        refreshContextToken()
        // Defect-fix lane (defect 3, Stage A), Stage B form
        // (scrollfix lane): the live-tail registrations are
        // NOT nulled here anymore — no tree dies at a render
        // on the standing RecyclerView surface. The tail items'
        // binds re-register their views (buildChatItemView),
        // and updateLiveTailInPlace's attached-to-window
        // checks retire a registration whose view has left
        // the window (item removed or recycled).
        // vc59 F11: the send button's glyph and description
        // are owned by refreshComposerActions now (mode-driven:
        // a busy turn with a typed draft shows Send, not Stop).
        // It runs immediately below, as it always has.
        refreshComposerActions()
        // vc88 Change 21: every chat render re-derives the
        // REVIEW icon from the pending-card registry.
        refreshReviewBtn()
        // vc88 Change 26: a live reveal keeps its ticker
        // running (started here, on the render the reveal's
        // append produced; the ticker below drives the rest).
        if (NovaChat.revealActive()) startRevealTicker()
        // vc93 A2-1/A4-11: a live, expanded thinking episode
        // whose typewriter reveal is still incomplete got its
        // own clock-driven ticker here.
        // vc132: the ticker is no longer started — the
        // Thinking display it animated is removed entire
        // (owner, 2026-11-20 20:46 EST), so there is no
        // typewriter left to drive.
        // vc105: a live fade window (a step fading, or the
        // newest settled block's end sequence) gets its own
        // 50 ms clock ticker, started here on every render —
        // startFadeTicker self-guards on exactly that
        // condition and the ticker stops itself when the last
        // window closes.
        startFadeTicker()
        if (::modelBtn.isInitialized) {
            modelBtn.isEnabled = !NovaChat.busy
        }
        // SCROLL LAW (owner order F-Y as REFINED 2026-11-16
        // 11:24 EST, vc60 G6; UI SCROLL-1 follow model,
        // owner order 2026-11-16 20:40 EST) — the DECISIONS
        // are unchanged on the Stage B surface (scrollfix
        // lane, 2026-11-22): NovaChat.scrollDecision +
        // chatFollowAction, computed below from the growth
        // counters BEFORE they are overwritten. What changed
        // is only the machinery under them. There is no
        // outgoing view to sample: the RecyclerView stands
        // across renders, chatWasAtBottom IS the follow flag
        // maintained LIVE by its own scroll listener (through
        // NovaChatListModel.followAtBottom, threshold
        // CHAT_NEAR_BOTTOM_DP — scrolling back to the bottom
        // resumes the follow at once, and the IME settle in
        // applyWindowInsetsToChrome reads a fresh flag), and
        // set by the jump pill's tap (INV-051's pill logic
        // below is unchanged). The applied action resolves
        // below: "bottom" scrolls the standing view to its
        // last item; every other action makes NO scroll call
        // at all — a non-following reader's anchor is the
        // LayoutManager's standing state, preserved natively
        // across the reconcile's notify ops, never a Y
        // re-applied per render. The vc88 Change 19 /
        // vc89 Change 7 failure class (a burst render
        // sampling a never-laid-out rebuild and restoring
        // its default 0 — the top) has no mechanism left:
        // nothing is rebuilt, so no sample can lie.
        // vc60 G7: the thread homes in the chatHost (root
        // index 0), NOT in the column's screenBox — the
        // surface is MATCH_PARENT inside the host and its
        // background stays full-bleed behind the floating
        // header. chatTopInset() keeps the first message
        // readable at rest. vc62 J1: its bottom padding is
        // ONLY the 8dp settle gap — the host itself is
        // bounded at the dock's top edge (applyChatHostBound,
        // called just below), so the last message settles
        // 8dp above the dock and nothing renders behind it.
        // STAGE B (scrollfix lane, 2026-11-22): that surface
        // is the standing RecyclerView — created ONCE by
        // ensureChatRecycler (the host's removeAllViews lives
        // there, on the first render only) with vc92 fix 8's
        // clip law as its clipToPadding and vc62 J5's padding
        // (16dp sides, chatTopInset() top, 8dp bottom), and
        // reconciled below — never rebuilt per render.
        val recycler = ensureChatRecycler()
        applyChatHostBound()
        // (The per-render listener registrations that stood
        // here — the D10/UI SCROLL-1 live follow listener and
        // vc96 Defect A's two follow-pin layout listeners —
        // are installed ONCE on the standing view by
        // ensureChatRecycler, reading the same live flag and
        // the same pure seams; nothing per-render remains to
        // register, remove or leak.)
        val msgs = NovaChat.visibleThreadMessages()
        // vc75 WORK DISPLAY (owner orders 2026-11-18 07:44–07:53
        // EST): the DP-10 retirement of in-thread episodes is
        // SUPERSEDED — the live episode feed renders in the
        // thread again through NovaStepsView.episodesView (W2's
        // revival), and each settled message's recorded episodes
        // render inside messageView. History, kept honest:
        // DP-10 (V14) retired the in-thread Thinking box and
        // step boxes (NovaStepsView.stepRendersInThread); vc73
        // Amendment 9 removed the work panel that was their
        // only other home, leaving v14's three animated dots as
        // the only live working signal. (vc73 Amendment 10
        // stands: the working dim stays REMOVED — nothing
        // darkens the chat column while a turn is live.)
        // NO MODEL LINES stands: nothing here names a model
        // over the messages.
        // UI DOTS-1's standing logic: the dots show ONLY when
        // the turn is live AND the live episode list is empty —
        // when episodes are present, the thinking box / steps
        // ARE the working signal; otherwise the dots' behaviour
        // is exactly as before.
        // OWNER RIDER 2 (2026-11-22, the tab build's freeze)
        // supersedes the vc75 revival above wherever they
        // conflict: no episode renders in this thread, live or
        // settled, and the dots are gone — the "Nova is
        // working" line at the live position below is the
        // chat's one working signal. The episodes stand as
        // her internal record; the under-logo doing-line
        // stands untouched.
        val turnLive = NovaChat.busy || NovaSteps.remoteActive
        val liveEps = if (NovaSteps.live.isNotEmpty()) NovaSteps.liveEpisodes() else null
        // vc105 (Track B §0.4): the first-seen net stamps any
        // unstamped settled step on this throwaway copy before
        // the renderer reads it; when the live list has
        // drained, the net's per-id memory goes with it.
        if (liveEps != null) {
            injectFadeSeenSettled(liveEps, System.currentTimeMillis())
        } else {
            fadeSeenSettled.clear()
        }
        // OWNER RIDER 2 (2026-11-22 04:20–04:24 EST, at the
        // tab build's freeze): the working signal in the chat
        // is the "Nova is working" line at the live position
        // below — the working dots that stood here are out
        // with the step blocks; while she works the chat shows
        // that one line and nothing else of her working.
        // Approval cards live in the thread whenever a question
        // is waiting — including PC-originated phone jobs, whose
        // stream may not have produced a step yet (panel finding).
        // (Stage B: the pending asks are ASK items in the
        // model below — NovaCards.askCard builds them at
        // bind time in buildChatItemView.)
        // MANNER CARD (owner rider 2026-11-22 05:36 EST,
        // landed at the phone-hands freeze): the first-drive
        // manner ask waits in the thread the same way — one
        // card, two answers (Live / Quiet), buttons only; a
        // typed message is never taken as its answer.
        // (Stage B: the pending manner asks are MANNER items
        // in the model below — NovaCards.mannerCard builds
        // them at bind time in buildChatItemView.)
        // THE SIZE CARD (owner, 2026-11-22 04:55 EST; the
        // chat half landed at this freeze on his fidelity
        // word, 05:26 EST — the confirmed form has the card
        // popping in the chat): when the model serving her
        // chat HAS sizes (Low / Medium / High, as the
        // catalogue reports) and he hasn't set one for it,
        // the card pops here by itself. His tap is
        // remembered per model and the card never re-pops
        // for that model. Buttons only — a typed chat
        // message is never taken as the card's answer.
        // (Stage B: the size card is the SIZE item in the
        // model below — sizeCardModel() is read by
        // chatModelInput and buildSizeCard fills the item's
        // container at bind time in buildChatItemView.)
        // OWNER RIDER 2 (2026-11-22 04:20–04:24 EST, at the
        // tab build's freeze, pointing at the 2026-11-21 18:41
        // preview — "This what I want"): the detailed step
        // blocks are OUT of the chat entire — no caps
        // headlines, no step rows, no live diffs, no
        // files-changed bar, no model line as chat content,
        // live or settled. While she works, the chat shows
        // ONLY the "Nova is working" line (grey/faded, slow
        // blink as in the preview), at this live position —
        // after the stored messages and the ask cards, before
        // the streaming-text view, so her forming words sit
        // under it — and the line disappears the moment she
        // stops (this block builds only while turnLive; a
        // leftover episode in NovaSteps.live paints nothing,
        // the vc89 remnant lesson carried into the new form).
        // The steps themselves are NOT deleted: they stand as
        // her internal record (NovaSteps' episodes, the record
        // carried on each message), and the under-logo
        // doing-line keeps feeding from the same live feed —
        // only the rendering into this message flow is
        // removed. This supersedes the 2026-11-21 19:40
        // "both surfaces" settlement wherever the two
        // conflict; the under-logo line stands untouched.
        // (Stage B: the working line is the WORKING item in
        // the model below — buildWorkingLine builds it at
        // bind time in buildChatItemView.)
        // vc80 SECURE TAB (pasted-secrets law): while a /key
        // capture is open or a burn has raised the tab, the
        // secure entry card shows at the live end of the chat.
        // It is a live view over NovaChatDoors' pending capture
        // — NOT a message: it never enters the transcript or
        // the history store.
        // vc93 A2-4: the card NO LONGER rides this rebuilt list
        // (every render destroyed and rebuilt it, taking the
        // masked field's focus, cursor and IME with it). It
        // lives in the stable host in the chat column now;
        // this render only re-derives that host.
        refreshSecureCardHost()
        // OWNER REVERSAL (2026-11-22 17:49 EST): the running
        // turn's thinking so far stands at the live position —
        // cumulative, so a completed round's narration stays
        // readable while the next round works instead of
        // resetting away with the per-round preview below. At
        // settle, the same record stands on her message (the
        // thinking section in messageView); nothing flashes
        // away at any point in the turn's life.
        // (Stage B: the live thinking record is the THINKING
        // item in the model below — its version is stamped
        // from the same thinkingTexts read in chatModelInput,
        // and NovaStepsView.thinkingRecordView builds it at
        // bind time in buildChatItemView.)
        // Live reply surface (INV-044): real streamed text as it
        // arrives. UI DOTS-1 (owner order 2026-11-16 20:40 EST):
        // NO animated typing dots — the Thinking box in the live
        // feed above is the working signal while she thinks; once
        // answer text streams, the preview below is the signal.
        // Nothing renders here before the first streamed text.
        // (Stage B: the streaming preview is the STREAM item
        // in the model below — the construction that stood
        // here, NovaMark render and live-tail registration
        // included, stands verbatim in buildChatItemView's
        // STREAM branch, and stream ticks still meet it
        // through updateLiveTailInPlace first.)
        // CHAT RENDER (2026-11-22): her live diffs ride the
        // live end of the chat, inside a bubble of their own
        // in the conversation flow — never a separate screen
        // or panel. Landed streams paint whole; the active
        // one paints at reading pace off NovaLiveDiff's clock,
        // and the ticker keeps the renders coming until its
        // last line lands. At the settle the same streams move
        // onto her settled message's liveDiffs rider (the
        // streamed diff IS the record — no second summary).
        // (Stage B: the live diffs are the DIFFS item in the
        // model below — the box construction that stood here,
        // live-tail registration included, stands verbatim in
        // buildChatItemView's DIFFS branch; the ticker start
        // that rode it stands just under the reconcile.)
        // ===== Stage B reconcile (scrollfix lane) =====
        // The render's whole view work: snapshot the model,
        // diff it against the standing items, apply the ops.
        // Settled history reconciles to NO ops on a streaming
        // tick (the tail's Change at most), so a render's cost
        // no longer scales with the transcript — and nothing
        // here touches the view's scroll state at all.
        val input = chatModelInput(msgs, turnLive)
        val newItems = NovaChatListModel.buildItems(input)
        val sameChat = chatItemsChatId == input.chatId
        val ops = NovaChatListModel.diff(chatItemsChatId, chatItems, input.chatId, newItems)
        if (!sameChat) {
            pendingActionCardRise.clear()
            risenActionCardIds.clear()
        } else {
            val candidates = linkedSetOf<Int>()
            for (op in ops) when (op) {
                is NovaChatListModel.Op.Insert -> for (i in op.at until (op.at + op.count).coerceAtMost(newItems.size)) candidates += i
                is NovaChatListModel.Op.Change -> for (i in op.at until (op.at + op.count).coerceAtMost(newItems.size)) candidates += i
                else -> Unit
            }
            for (i in candidates) {
                val item = newItems.getOrNull(i) ?: continue
                if (isActionChatItem(item) && risenActionCardIds.add(item.id)) {
                    pendingActionCardRise += item.id
                    while (risenActionCardIds.size > 256) risenActionCardIds.remove(risenActionCardIds.first())
                }
            }
        }
        chatItems = newItems
        chatItemsChatId = input.chatId
        chatAdapter?.applyOps(ops)
        syncActionSheet()
        // vc214 amendment §STEPS: the rail's pace scheduler —
        // while the STEPS item stands and a line is still to
        // land, one delayed render is kept for the next
        // landing instant (the stamp keeps a burst of renders
        // from queueing duplicates). The render it fires is
        // the ordinary chat render; the item's version folds
        // the visible-line count, so the landing lands as the
        // item's Change and nothing else moves.
        if (newItems.any { it.kind == NovaChatListModel.Kind.STEPS }) {
            val arr = JSONArray()
            for (ep in NovaSteps.episodes()) arr.put(ep.toJson())
            val nowMs = System.currentTimeMillis()
            val next = NovaStepsView.railNextRevealMs(arr, nowMs)
            if (next > nowMs && railRevealStamp != next) {
                railRevealStamp = next
                renderHandler.postDelayed({
                    railRevealStamp = 0L
                    if (screen == "chat") renderChat()
                }, next - nowMs)
            }
        } else {
            railRevealStamp = 0L
        }
        // Appearance build: the opening face follows the
        // model — an empty item list (no messages, no cards,
        // no live tail) IS the opening state; the first
        // message ends it on this same render.
        refreshOpeningFace(newItems.isEmpty())
        if (NovaChat.busy && NovaLiveDiff.active != null &&
            NovaLiveDiff.turnStreamsSnapshot().isNotEmpty()
        ) {
            startDiffTicker()
        }
        refreshFilesPill()
        // vc60 G6, Stage B form: the scroll decision is
        // computed and applied in THIS pass, on the standing
        // view — the after-layout application G6 needed (the
        // vc59 post-restore raced a rebuilt list's measure
        // and could clamp to the literal top) is structural
        // now: nothing is rebuilt, so nothing races. "bottom"
        // scrolls to the last item; "restore"/"none" make no
        // scroll call and his anchor stands. `grew` is
        // computed from the counters BEFORE the pill block
        // below overwrites them.
        // UI SCROLL-1: the base decision still comes from the
        // pure count seam, but the APPLIED action is
        // chatFollowAction's: it upgrades a following view to
        // "bottom" on IN-PLACE growth too (the diff of the
        // streaming length / live-content length / gate count
        // against the last render's baselines — computed here,
        // BEFORE the pill block below overwrites them, and
        // never across a chat switch), and it puts a
        // non-following reader back at his exact Y even when
        // content grew (G6's "none" left the rebuilt view at
        // its default 0 — the top — which is a yank too).
        val chatChangedNow = NovaChat.activeChat().optString("id") != lastChatId
        // vc88 Changes 19+20: the ENTRY case — this render
        // opens the chat for display (a cold open or a chat
        // switch, where the id changed, or a tab return to
        // the same chat, marked by show("chat") in
        // chatEntryPending). An entry is not a reading state:
        // its applied action below is "bottom" unconditionally,
        // whatever the pure seams answered and whatever follow
        // state a previous screen left behind. Consumed here;
        // pendingBottom carries the entry's bottom intent
        // across any render chain that follows.
        val chatEntryNow = chatChangedNow || chatEntryPending
        chatEntryPending = false
        val decision = NovaChat.scrollDecision(
            lastMsgCount, msgs.length(), lastLiveCount, NovaSteps.live.size,
            chatWasAtBottom, chatChangedNow
        )
        // vc88 Change 26: the reveal's current visible length
        // rides the SAME in-place growth signal as the streamed
        // length — a revealing message grows in place exactly
        // like streaming text, so the Change 19/20 follow
        // anchoring holds with no new scroll code.
        val streamLenNow = NovaChat.streamingText.length + NovaChat.currentRevealLength()
        // vc93 A2-3: the live-content length is computed from
        // COUNTERS — the episode count plus each live episode's
        // summed text lengths (a thinking episode's words; a
        // step's title + detail + target + tell) — never by
        // serializing the whole live feed to a string on every
        // render, as the liveEpisodes().toString() form did.
        val liveContentLenNow = if (NovaSteps.live.isNotEmpty()) {
            var n = NovaSteps.live.size
            for (e in NovaSteps.live) {
                when (e) {
                    is NovaSteps.Thinking -> n += e.text.length
                    is NovaSteps.Step -> n += e.title.length + e.detail.length + e.target.length + e.tell.length
                }
            }
            n
        } else 0
        val gateCountNow = NovaGate.pending.size
        val inPlaceGrew = !chatChangedNow && (
            (lastStreamLen >= 0 && streamLenNow > lastStreamLen) ||
                (lastLiveContentLen >= 0 && liveContentLenNow > lastLiveContentLen) ||
                (lastGateCount >= 0 && gateCountNow > lastGateCount)
            )
        val followAction = chatFollowAction(decision, chatWasAtBottom, inPlaceGrew, chatChangedNow)
        // vc85 SCROLL FIX (see pendingBottom): resolve the
        // APPLIED action through the surviving intent — a
        // "bottom" decided by any render of a settle chain
        // is honoured by the render that applies it, against
        // that render's final content; a reader who has
        // scrolled away clears the intent instead. vc88
        // Changes 19+20 add the first branch: an ENTRY
        // (chatEntryNow) resolves to "bottom" unconditionally
        // and SETS the intent, and the follow flag starts at
        // the bottom for the entered chat — entries are not
        // reading states.
        val appliedAction = when {
            chatEntryNow -> { pendingBottom = true; chatWasAtBottom = true; "bottom" }
            !chatWasAtBottom -> { pendingBottom = false; followAction }
            followAction == "bottom" -> { pendingBottom = true; "bottom" }
            pendingBottom -> "bottom"
            else -> followAction
        }
        // STAGE B APPLICATION (scrollfix lane, 2026-11-22):
        // the one-shot global-layout listener that stood
        // here (vc96's exact form — apply this render's
        // action once, on the first layout of the new view)
        // is gone with the surface it served: the standing
        // view is never rebuilt, so there is no post-layout
        // race to survive. "bottom" applies NOW, through
        // pinChatToBottom (the ROLLBACK FIX's delta pin —
        // never a bare scrollToPosition, whose tall-tail
        // anchoring was the rollback) — and the bottom
        // intent clears with the application.
        // Every other action makes NO scroll call: "restore"
        // is the surface's own standing state now, not a Y
        // re-applied per render, so the vc89 restore-to-top
        // class (a burst render restoring a never-truthful
        // 0) has no mechanism left to occur by. The vc96
        // follow pin — growth re-pinning while following,
        // the reveal's in-place growth included — lives on
        // the standing view's layout-change listener in
        // ensureChatRecycler, following the follow STATE,
        // not a pass count (vc94 Order 7's capped-pin lesson
        // stands: a plateau-reading pin dies mid-reveal).
        // Enforced bottom follow: every render lands on the newest message.
        pendingBottom = false
        chatWasAtBottom = true
        pinChatToBottom()
        // D10 (owner, 2026-11-16): the jump button's condition
        // is Muse's — it shows ONLY when content actually grew
        // while he was scrolled up, floats clear of the composer
        // stack (margin measured from the real views), and
        // settles away at the bottom or when nothing new came.
        // The shipped line showed it whenever he was not at the
        // bottom, which in a growing thread is nearly always.
        val liveCount = NovaSteps.live.size
        // The growth counters are per-chat: switching chats
        // resets them, so a longer chat never "grew" on arrival
        // (panel minor).
        val chatIdNow = NovaChat.activeChat().optString("id")
        if (chatIdNow != lastChatId) {
            lastChatId = chatIdNow
            // vc222 §OPENCODE-PROVIDER: the seat line follows
            // the chat — a provider-picked chat names the
            // provider; leaving it restores the chain's face.
            if (::modelBtn.isInitialized) {
                val labels = seatBarLabels()
                modelBtn.text = labels.second
                modelBtn.contentDescription = labels.first
            }
            lastMsgCount = -1
            lastLiveCount = -1
            // UI SCROLL-1: the in-place baselines are per-chat
            // too — a switched chat's stream/feed never reads
            // as growth against the previous chat's lengths.
            lastStreamLen = -1
            lastLiveContentLen = -1
            lastGateCount = -1
        }
        // UI SCROLL-1: the pill's "grew" is the follow model's
        // growth — count growth OR in-place growth — so new
        // content arriving below a scrolled-up reader (a
        // streaming answer, growing steps) is signposted the
        // same way a landed message is.
        val grew = (lastMsgCount >= 0 && msgs.length() > lastMsgCount) ||
            (lastLiveCount >= 0 && liveCount > lastLiveCount) || inPlaceGrew
        lastMsgCount = msgs.length()
        lastLiveCount = liveCount
        lastStreamLen = streamLenNow
        lastLiveContentLen = liveContentLenNow
        lastGateCount = gateCountNow
        // vc73 Amendment 9: the FIX-C (G4-B4, L8) produce offer
        // that stood here — a new file record on her latest
        // message auto-opening the preview panel — is DELETED
        // with the panel. A produced file now simply lands in
        // the thread as its artifact chip (with its Save door).
        val nmp = newMsgPill
        if (nmp != null) {
            // UI S-1: an open overlay stands the pill down
            // exactly like the at-bottom case (see tickChrome).
            if (chatWasAtBottom || anyOverlayOpen()) {
                nmp.visibility = View.GONE
            } else if (grew) {
                // vc60 G7: the pill clears the SAME measured
                // stack the thread bound uses — one helper
                // (composerStackHeight), both consumers, so
                // they can never drift apart. vc62 J1: the
                // pill is a child of ROOT, not of the thread,
                // so its margin stays stack-based (measured
                // from the root's bottom edge, over the dock)
                // even though the thread's own bottom padding
                // no longer is. vc217 §FACE-PACKAGE item 5b:
                // the show is showJumpArrow now — the scroll
                // listener stands the same arrow when he
                // scrolls too far up with nothing new landing.
                showJumpArrow()
            }
        }
        // Defect-fix lane (defect 6, 2026-11-22): the composer
        // refresh ALSO lands at the render's tail — a rebuild
        // that started while she was busy cannot finish by
        // painting a stale Stop over a settle that landed
        // mid-rebuild. Idempotent; no layout change.
        refreshComposerActions()
    }

    // ---------- Stage B chat surface (scrollfix lane) ----------

    /* Bind-time snapshots for the non-message items, rebuilt by
     * every chatModelInput alongside chatMsgById (which is keyed
     * by the same stable ids): an ASK/MANNER item resolves its
     * card's ask object here; the SIZE item reads its
     * (modelId, entry) pair from chatSizeCard. */
    private var chatAskById: Map<Long, NovaGate.PendingAsk> = emptyMap()
    private var chatSizeCard: Pair<String, NovaBrains.ModelEntry>? = null

    /** The message-version stamp's rider key sets — every
     *  rider messageView reads (arrays by length + last
     *  element, card objects whole, scalars by value). A rider
     *  that lands or changes moves the stamp, so the reconcile
     *  Changes exactly that row — no stale cards, no spurious
     *  rebinds of untouched rows. */
    private val MESSAGE_ARRAY_RIDERS = arrayOf("episodes", "liveDiffs", "options")
    private val MESSAGE_OBJECT_RIDERS = arrayOf(
        "attachment", "bookCard", "calendarCard",
        "connectorCard", "deliver", "htmlCard", "installCard", "jobCard", "linksCard",
        // Build 33 leg C §EVERY-CARD: the unified card rider
        // {kind, payload} — the registry renders it, so it
        // joins the stamp like every other card object.
        "card"
    )
    private val MESSAGE_SCALAR_RIDERS = arrayOf("reaction", "replyTo", "voiceNoteId", "voiceDurationMs")

    private var bottomPinPosted = false

    /**
     * ROLLBACK FIX (2026-11-23): the chat surface's ONE
     * bottom pin — every follow pin (renderChat's applied
     * "bottom", the two follow-pin layout listeners, the
     * jump pill) lands here, and no other chat code calls
     * scrollToPosition on this surface. The primitive is
     * the chatBottomPinPlan seam over the LIVE views: seek
     * only to bring a not-laid-out last item into existence,
     * then settle by the item's own remaining delta via
     * scrollBy — relative and extent-clamped, so it lands
     * flush at the bottom whatever the last item's height
     * and does nothing once flush. (The scrollToPosition
     * pin it replaces top-anchored a taller-than-viewport
     * streaming tail on every growth tick — the owner's
     * mid-stream rollbacks; see the seam's note.)
     */
    /** vc217 §FACE-PACKAGE item 5b: stand the jump-to-bottom
     *  arrow — its bottom margin re-derived from the measured
     *  composer stack (composerStackHeight, the same helper
     *  the thread bound uses), so it always seats clear of
     *  the composer and the toggle row beneath it. Called
     *  when a message lands while he reads up (renderChat's
     *  grew branch) and when he scrolls too far up himself
     *  (the scroll listener, through jumpArrowShows). The
     *  arrow is thread furniture: it stands in both toggle
     *  homes, and its tap is the standing pin (the pill's
     *  own listener: follow restored + pinChatToBottom). */
    private fun showJumpArrow() {
        val nmp = newMsgPill ?: return
        val lp = nmp.layoutParams as? FrameLayout.LayoutParams
        if (lp != null) {
            val m = NovaUi.dp(this, 10) + composerStackHeight()
            if (lp.bottomMargin != m) {
                lp.bottomMargin = m
                nmp.layoutParams = lp
            }
        }
        if (nmp.visibility != View.VISIBLE) nmp.visibility = View.VISIBLE
    }

    private fun pinChatToBottom() {
        if (screen != "chat") return
        val rv = chatRecycler ?: return
        val n = chatItems.size
        if (n == 0) return
        val lm = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return
        val idAtCall = chatItemsChatId
        if (lm.findViewByPosition(n - 1) == null) {
            rv.scrollToPosition(n - 1)
        }
        if (bottomPinPosted) return
        bottomPinPosted = true
        rv.post {
            bottomPinPosted = false
            // A chat switch since the call retires the pin:
            // the entered chat's own entry pin owns its
            // landing, never a stale count from the old one.
            if (chatItemsChatId != idAtCall) return@post
            val v = lm.findViewByPosition(n - 1) ?: return@post
            val remaining = v.bottom - (rv.height - rv.paddingBottom)
            if (chatBottomPinPlan(true, remaining) == "delta") {
                rv.scrollBy(0, chatBottomPinDelta(remaining))
            }
        }
    }

    /**
     * Create the chat surface ONCE, at the first chat render:
     * the RecyclerView, its layout manager, the adapter, the
     * LIVE follow listener and the vc96 follow pins — the
     * listeners the destroy-rebuild surface re-registered on
     * every render, installed here for the view's whole life.
     */
    private fun ensureChatRecycler(): androidx.recyclerview.widget.RecyclerView {
        chatRecycler?.let { return it }
        val recycler = androidx.recyclerview.widget.RecyclerView(this)
        // vc92 fix 8 (owner screenshots, 2026-11-19): the
        // thread CLIPS to its padding. With clipping off,
        // scrolled messages painted straight through the
        // list's top padding band — the band chatTopInset()
        // clears for the floating logo — and the root-level
        // logo drew over them. Clipped, no thread text can
        // enter the cleared band at any scroll position.
        recycler.clipToPadding = false // owner 2026-12-13: messages roll under the logo with fade, no hard cut
        // vc62 J5: the thread's side padding is the spec's
        // 16dp; top = chatTopInset(), bottom = the J1 8dp
        // settle gap. applyWindowInsetsToChrome keeps the
        // top/bottom current from here on.
        recycler.setPadding(NovaUi.dp(this, 16), chatTopInset(), NovaUi.dp(this, 16), NovaUi.dp(this, 8))
        recycler.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        // No item animator: a Change is a rebind, not a
        // crossfade — animation over a streaming tail would
        // read as flicker and fight the in-place fast path.
        recycler.itemAnimator = null
        val adapter = NovaChatAdapter(object : NovaChatAdapter.Host {
            override fun chatItems(): List<NovaChatListModel.Item> = this@NovaMainActivity.chatItems
            override fun buildChatItemView(item: NovaChatListModel.Item): View =
                this@NovaMainActivity.buildChatItemView(item)
        })
        chatAdapter = adapter
        recycler.adapter = adapter
        // Owner order: tap the chat interface to slide the terminal down.
        val tapDetector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: android.view.MotionEvent): Boolean {
                if (pcTermOpen) { togglePcTermPanel(); return true }
                return false
            }
        })
        recycler.addOnItemTouchListener(object : androidx.recyclerview.widget.RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: androidx.recyclerview.widget.RecyclerView, e: android.view.MotionEvent): Boolean {
                tapDetector.onTouchEvent(e)
                return false
            }
            override fun onTouchEvent(rv: androidx.recyclerview.widget.RecyclerView, e: android.view.MotionEvent) { }
        })
        // D10 + UI SCROLL-1: the follow flag is LIVE — every
        // scroll dispatch re-derives it through the model's
        // follow seam, so the NEXT render's follow decision
        // (and the IME settle) sees where he actually is, not
        // where the last render left him: scrolling up stops
        // the follow at once; scrolling back within
        // CHAT_NEAR_BOTTOM_DP of the end resumes it (and, per
        // D10, reaching the bottom by hand settles the jump
        // pill away at once — no render needs to pass first).
        recycler.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                val lm = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return
                val last = lm.findLastVisibleItemPosition()
                if (last == androidx.recyclerview.widget.RecyclerView.NO_POSITION) return
                val lastView = lm.findViewByPosition(last) ?: return
                val remaining = lastView.bottom - (rv.height - rv.paddingBottom)
                chatWasAtBottom = NovaChatListModel.followAtBottom(
                    last, chatItems.size, remaining, NovaUi.dp(this@NovaMainActivity, CHAT_NEAR_BOTTOM_DP)
                )
                if (chatWasAtBottom) {
                    newMsgPill?.visibility = View.GONE
                } else if (screen == "chat" && !anyOverlayOpen() &&
                    // vc223 §CODEX-STEPS: the arrow stands on
                    // the scroll itself ONLY while a turn is
                    // live (the Codex rule: the down-arrow
                    // belongs to the working — hidden before
                    // a run and after it ends). The vc217
                    // scroll-alone standing is narrowed to
                    // the live turn by the owner's Codex
                    // word; the grew branch in renderChat
                    // (content actually landing below a
                    // scrolled-up reader) still stands it,
                    // as does its tap, unchanged.
                    (NovaChat.busy || NovaSteps.remoteActive || NovaSteps.anyRunning()) &&
                    NovaChatListModel.jumpArrowShows(
                        last, chatItems.size, remaining,
                        NovaUi.dp(this@NovaMainActivity, CHAT_NEAR_BOTTOM_DP),
                        NovaUi.dp(this@NovaMainActivity, CHAT_ARROW_FAR_DP)
                    )
                ) {
                    // vc217 §FACE-PACKAGE item 5b: too far up —
                    // the arrow stands on the scroll itself,
                    // not only when a message lands (renderChat's
                    // grew branch stands it for landings).
                    showJumpArrow()
                }
            }
        })
        // vc96 Defect A: the FOLLOW PIN, both halves, judged
        // by the same chatPinOnLayout seam over the same live
        // flag — the moment he scrolls up beyond the
        // near-bottom threshold the flag flips and both pins
        // go silent, so a scrolled-up reader is never yanked.
        // (1) The surface's own height change (the IME, the
        // dock's animation frames, a host resize) — the
        // ScrollView half of the old pair.
        recycler.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (screen == "chat" && bottom - top != oldBottom - oldTop) {
                pinChatToBottom()
            }
        }
        // (2) The CONTENT's height change (a render's growth,
        // the reveal's in-place word growth, the tail's
        // in-place streaming growth, a step block settling)
        // — the old list half. A RecyclerView has no content
        // layout listener, so the pin rides the layout pass
        // itself: the scroll range is the content-height
        // reading, and a pass that moved it while following
        // re-pins. This is what keeps a following reader at
        // the bottom through the in-place fast paths, which
        // grow the tail with no render at all.
        recycler.viewTreeObserver.addOnGlobalLayoutListener {
            if (!::chatHost.isInitialized || !chatHost.isShown) return@addOnGlobalLayoutListener
            val range = recycler.computeVerticalScrollRange()
            val changed = range != chatContentRangeSeen
            chatContentRangeSeen = range
            if (screen == "chat" && changed) {
                pinChatToBottom()
            }
        }
        // vc205 (build 113 — owner, 2026-11-30 06:06 EST:
        // "If I want to bring it out the panel I can swipe
        // to the right it come out"): a clearly-horizontal
        // rightward swipe on the chat face opens the side
        // panel. The observer NEVER consumes an event (every
        // return is false), so the thread's scrolling, its
        // rows' taps and long-presses and the follow pins
        // above are untouched — it only watches the stream
        // and fires openPanel() once per qualifying swipe,
        // judged by NovaPanelLogic.panelOpenSwipe (rightward
        // travel past 48dp dominating the vertical at least
        // two to one, so a vertical scroll can never trip
        // it). No edge start: the swipe may begin anywhere
        // on the thread. It stands down while any overlay
        // is up (the panel itself included), so it never
        // fights their gestures.
        var swipeDownX = 0f
        var swipeDownY = 0f
        var swipeFired = false
        recycler.addOnItemTouchListener(object : androidx.recyclerview.widget.RecyclerView.OnItemTouchListener {
            override fun onInterceptTouchEvent(rv: androidx.recyclerview.widget.RecyclerView, e: android.view.MotionEvent): Boolean {
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        swipeDownX = e.x
                        swipeDownY = e.y
                        swipeFired = false
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (!swipeFired && screen == "chat" && !anyOverlayOpen() &&
                            NovaPanelLogic.panelOpenSwipe(
                                e.x - swipeDownX, e.y - swipeDownY,
                                NovaUi.dp(this@NovaMainActivity, NovaPanelLogic.PANEL_SWIPE_MIN_DX_DP).toFloat()
                            )
                        ) {
                            swipeFired = true
                            openPanel()
                        }
                    }
                }
                return false
            }
            override fun onTouchEvent(rv: androidx.recyclerview.widget.RecyclerView, e: android.view.MotionEvent) { }
            override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) { }
        })
        if (::chatHost.isInitialized) {
            chatHost.removeAllViews()
            // vc62 J5: the thread alone rides in the host — no
            // aurora wash under it (struck with the flat face);
            // the flat root ground shows through the host.
            chatHost.addView(recycler, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Owner order 2026-12-13: chat messages fade under the
        // logo as they scroll to the top (gradient scrim).
        val chatFade = View(this)
        val chatFadeBg = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(NovaTheme.bg(), android.graphics.Color.TRANSPARENT))
        chatFade.background = chatFadeBg
        chatFade.isClickable = false
        val chatFadeLp = android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 84))
        chatFadeLp.gravity = Gravity.TOP
        chatHost.addView(chatFade, chatFadeLp)
        }
        chatRecycler = recycler
        return recycler
    }

    /**
     * Build one item's content view at bind time — the very
     * constructions the old whole-list render ran inline, in
     * the model's item order (NovaChatListModel). Live-tail
     * branches register their views back exactly as the
     * inline code did, so the Stage A in-place fast path
     * (updateLiveTailInPlace, the diff ticker, the reveal's
     * in-place updater) keeps its targets.
     */
    // Keep contextual prompts inline in the conversation.
    private fun styledCard(kind: String, view: View): View = view

    private fun isActionChatItem(item: NovaChatListModel.Item): Boolean {
        if (item.kind in setOf(
                NovaChatListModel.Kind.ASK,
                NovaChatListModel.Kind.SIZE, NovaChatListModel.Kind.DEVICEPROOF
            )) return true
        if (item.kind != NovaChatListModel.Kind.MESSAGE) return false
        val message = chatMsgById[item.id] ?: return false
        if (decisionActionCompleted(message)) return false
        if (sheetActionFor(message) != null) return false
        val options = message.optJSONArray("options")
        if (options != null && options.length() > 0) return true
        return arrayOf(
            "card", "installCard", "calendarCard", "jobCard",
            "connectorCard", "linksCard", "deliver", "htmlCard", "bookCard",
            "bookFlowCard", "attachment"
        ).any { key -> message.optJSONObject(key) != null }
    }


    private var actionSheetOverlay: FrameLayout? = null
    private var actionSheetHost: LinearLayout? = null
    private var actionSheetMessageId: String? = null
    private val dismissedSheetIds = mutableSetOf<String>()

    /** A decision card belongs to the rising sheet for its entire life.
     * Once chosen or dismissed, its message stays but its action surface
     * must never fall back into the transcript as an inline card. */
    private fun decisionActionCompleted(m: JSONObject): Boolean {
        val id = m.optString("id", "")
        val card = m.optJSONObject("card")
        val isDecisionCard = card?.optString("kind", "") == "decision" ||
            (m.optJSONArray("options")?.length() ?: 0) >= 2
        return isDecisionCard && (
            id in dismissedSheetIds ||
                m.optBoolean("decisionActionDismissed") ||
                m.optString("chosenOption").isNotEmpty()
            )
    }

    private fun sheetActionFor(m: JSONObject): JSONObject? {
        if (m.optString("id", "") in dismissedSheetIds || m.optBoolean("decisionActionDismissed")) return null
        if (m.optString("chosenOption", "").isNotEmpty()) return null
        val card = m.optJSONObject("card")
        if (card != null && card.optString("kind", "") == "decision") {
            val payload = card.optJSONObject("payload") ?: JSONObject()
            if (NovaCardRegistry.decisionOptions(payload).size >= 2) return card
        }
        if (!NovaCardRegistry.ownsDecisionRider(m)) {
            val options = m.optJSONArray("options") ?: return null
            if (options.length() < 2) return null
            val labels = (0 until options.length()).mapNotNull { i ->
                options.optString(i, "").trim().takeIf { it.isNotEmpty() }
            }
            if (labels.size >= 2) return NovaCardRegistry.decisionRider("Your call", labels)
        }
        return null
    }

    private fun hideActionSheet() {
        actionSheetMessageId = null
        actionSheetHost?.removeAllViews()
        actionSheetOverlay?.visibility = View.GONE
    }

    private fun syncActionSheet() {
        if (screen != "chat" || !::root.isInitialized) {
            hideActionSheet()
            return
        }
        val msgs = NovaChat.messages()
        var target: JSONObject? = null
        var rider: JSONObject? = null
        for (i in msgs.length() - 1 downTo 0) {
            val m = msgs.optJSONObject(i) ?: continue
            val card = sheetActionFor(m)
            if (card != null) { target = m; rider = card; break }
        }
        if (target == null || rider == null) { hideActionSheet(); return }
        val id = target.optString("id")
        if (id == actionSheetMessageId && actionSheetOverlay?.visibility == View.VISIBLE) return
        showActionSheet(target, rider, id)
    }

    private fun dismissActionSheet(id: String) {
        if (id.isNotEmpty()) dismissedSheetIds.add(id)
        NovaChat.dismissDecisionAction(id)
        hideActionSheet()
        renderChat()
    }

    private fun showActionSheet(message: JSONObject, rider: JSONObject, id: String) {
        val overlay = actionSheetOverlay ?: FrameLayout(this).also { ov ->
            ov.setBackgroundColor(android.graphics.Color.argb(0x66, 0, 0, 0))
            ov.isClickable = true
            ov.setOnClickListener {
                val cur = actionSheetMessageId
                if (!cur.isNullOrEmpty()) dismissActionSheet(cur) else hideActionSheet()
            }
            ov.visibility = View.GONE
            root.addView(ov, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            actionSheetOverlay = ov
        }
        val host = actionSheetHost ?: LinearLayout(this).also { h ->
            h.orientation = LinearLayout.VERTICAL
            overlay.addView(h, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                leftMargin = NovaUi.dp(this@NovaMainActivity, 6)
                rightMargin = NovaUi.dp(this@NovaMainActivity, 6)
                bottomMargin = NovaUi.dp(this@NovaMainActivity, 8)
            })
            actionSheetHost = h
        }
        host.removeAllViews()
        val card = NovaCardRegistry.renderSheet(
            this, rider.optString("kind", "decision"),
            rider.optJSONObject("payload") ?: JSONObject(), message
        ) { dismissActionSheet(id) } ?: run { hideActionSheet(); return }
        host.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        actionSheetMessageId = id
        overlay.visibility = View.VISIBLE
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(1_600L).start()
        NovaCards.raiseSheetCard(this, host)
    }

    private fun buildChatItemView(item: NovaChatListModel.Item): View {
        val built = when (item.kind) {
            NovaChatListModel.Kind.HISTORY -> buildHistorySummaryCard()
            NovaChatListModel.Kind.HELLO -> {
                // Appearance build: buildItems no longer emits
                // HELLO (the empty-chat greeting line is removed
                // — owner order 2026-11-24 13:56 EST); the arm
                // stands so the kind's id space stays valid, and
                // binds an empty view if a stale item ever came.
                View(this)
            }
            NovaChatListModel.Kind.MESSAGE -> {
                val m = chatMsgById[item.id]
                if (m != null) messageView(m) else View(this)
            }
            NovaChatListModel.Kind.ASK -> {
                val ask = chatAskById[item.id]
                if (ask != null) styledCard("approval", NovaCards.askCard(this, ask)) else View(this)
            }
            NovaChatListModel.Kind.SIZE -> {
                val size = chatSizeCard
                if (size != null) {
                    val box = LinearLayout(this)
                    box.orientation = LinearLayout.VERTICAL
                    buildSizeCard(box, size.first, size.second)
                    styledCard("size", box)
                } else View(this)
            }
            NovaChatListModel.Kind.DEVICEPROOF -> {
                // gate build: the device-proof decision card —
                // the ONE decision surface for the promotion
                // family, a live view over NovaDeviceProofs
                // .pending (Settings is read-and-export only).
                val dp = NovaDeviceProofs.pending
                if (dp != null && NovaChatListModel.stableIdFor(NovaChatListModel.Kind.DEVICEPROOF, dp.caseId) == item.id) {
                    styledCard("device-proof", NovaCards.deviceProofCard(this, dp))
                } else View(this)
            }
            NovaChatListModel.Kind.WORKING -> buildWorkingLine()
            NovaChatListModel.Kind.STEPS -> {
                // vc214 amendment §STEPS: THE LIVE RAIL inside
                // the chat — the face record's episodes formed
                // by NovaStepsView's rail seams and paced by
                // its clock, flat in the transcript under his
                // message. The item stands only while the turn
                // runs with the work-live switch on (the model
                // input's stepsVersion is the gate); the settled
                // rail is the turn's own message row's business
                // (messageView, from its persisted episodes,
                // under the same switch).
                val arr = JSONArray()
                for (ep in NovaSteps.episodes()) arr.put(ep.toJson())
                NovaStepsView.railView(
                    this, arr, railExpanded,
                    { id -> toggleRailLine(id) },
                    System.currentTimeMillis()
                )
            }
            NovaChatListModel.Kind.THINKING -> {
                // THINKING-BOX REMOVAL (owner order
                // 2026-11-27 02:58 EST): buildItems no
                // longer emits THINKING (the live thinking
                // box is out of the chat messages); the arm
                // stands so the kind's id space stays valid,
                // and binds an empty view if a stale item
                // ever came — the HELLO precedent. The
                // thinking RECORD stands (NovaChat
                // .liveThinkingEpisodes); only its in-chat
                // box is gone.
                View(this)
            }
            NovaChatListModel.Kind.STREAM -> {
                // vc88 CHANGE 23(i): the streaming preview
                // renders through NovaMark too, so mid-stream
                // ** markers and [label](url) syntax never
                // show as literal text while she is writing.
                val streamTv = NovaUi.text(this, "", 16f, novaMessageInk())
                // Defect-fix lane (defect 3, Stage A):
                // registered as the live tail — stream ticks
                // update this view in place
                // (updateLiveTailInPlace) instead of
                // re-rendering the thread.
                streamingTailView = streamTv
                val visibleStream = NovaCodeDisplayPolicy.streamingText(NovaChat.streamingText)
                val streamSpanned = NovaMark.apply(visibleStream)
                val streamHasLinks = activateChatLinks(streamSpanned, visibleStream)
                streamTv.text = streamSpanned
                if (streamHasLinks) {
                    streamTv.setLinkTextColor(NovaTheme.linkInk())
                    streamTv.movementMethod = android.text.method.LinkMovementMethod.getInstance()
                }
                streamTv
            }
            NovaChatListModel.Kind.DIFFS -> {
                val diffStreams = NovaLiveDiff.turnStreamsSnapshot()
                val now = System.currentTimeMillis()
                val diffBox = LinearLayout(this)
                // Defect-fix lane (defect 3, Stage A):
                // registered as the live tail's diff box —
                // the diff ticker rebuilds THIS box's
                // children in place.
                liveDiffBoxView = diffBox
                diffBox.orientation = LinearLayout.VERTICAL
                diffBox.background = NovaUi.bubbleNova(this)
                diffBox.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 9), NovaUi.dp(this, 12), NovaUi.dp(this, 9))
                for (s in diffStreams) {
                    val lines = if (s === NovaLiveDiff.active) s.visibleLines(now) else s.lines
                    diffBox.addView(diffBlockView(s, lines))
                }
                val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                dlp.gravity = Gravity.START
                diffBox.layoutParams = dlp
                diffBox
            }
        }
        if (pendingActionCardRise.remove(item.id)) NovaCards.raiseActionCard(this, built)
        return built
    }

    /**
     * One render's model snapshot: the pure item inputs plus
     * the bind-time resolution maps, all read from the same
     * standing state renderChat reconciles. The per-message
     * version stamp is the only per-row work, and it is
     * arithmetic over fields messageView would read anyway —
     * no tokenization, no decoding, no view construction
     * (the Stage A caches keep even a bind's cost down).
     */
    private fun chatModelInput(msgs: JSONArray, turnLive: Boolean): NovaChatListModel.Input {
        val now = System.currentTimeMillis()
        val byId = HashMap<Long, JSONObject>()
        val snaps = ArrayList<NovaChatListModel.MsgSnap>(msgs.length())
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            val sid = m.optString("id")
            byId[NovaChatListModel.stableIdFor(NovaChatListModel.Kind.MESSAGE, sid)] = m
            val revealLen = if (NovaChat.isRevealTarget(sid)) NovaChat.currentRevealLength() else 0
            snaps.add(NovaChatListModel.MsgSnap(sid, messageVersion(m, now, revealLen)))
        }
        chatMsgById = byId
        val asks = HashMap<Long, NovaGate.PendingAsk>()
        for (ask in NovaGate.pending) {
            asks[NovaChatListModel.stableIdFor(NovaChatListModel.Kind.ASK, ask.id)] = ask
        }
        chatAskById = asks
        val size = sizeCardModel()
        chatSizeCard = size
        val activeChatId = NovaChat.activeChat().optString("id")
        val historyCount = minOf(50, maxOf(0, msgs.length() - 20))
        val historySummary = if (historyCount > 0) summarizeOlderMessages(msgs, historyCount) else ""
        val historyExpanded = activeChatId in expandedHistoryChats
        historyCardState = HistoryCardState(historyCount, historySummary, historyExpanded)
        val thinkingVersion = if (turnLive) {
            val texts = NovaStepsView.thinkingTexts(NovaChat.liveThinkingEpisodes)
            if (texts.isEmpty()) {
                0L
            } else {
                var v = texts.size.toLong()
                for (t in texts) {
                    v = v * 31 + t.length
                    v = v * 31 + t.hashCode()
                }
                v
            }
        } else 0L
        val streamVersion = if (NovaChat.busy && NovaChat.streamingText.isNotEmpty()) {
            NovaChat.streamingText.length.toLong() * 31 + NovaChat.streamingText.hashCode()
        } else 0L
        val diffsVersion = if (NovaChat.busy) {
            val streams = NovaLiveDiff.turnStreamsSnapshot()
            if (streams.isEmpty()) {
                0L
            } else {
                var v = streams.size.toLong()
                val nowMs = System.currentTimeMillis()
                for (s in streams) {
                    val lines = if (s === NovaLiveDiff.active) s.visibleLines(nowMs) else s.lines
                    v = v * 31 + lines.size
                    if (lines.isNotEmpty()) v = v * 31 + lines[lines.size - 1].hashCode()
                }
                v
            }
        } else 0L
        // vc214 amendment §STEPS: the LIVE rail's version —
        // non-zero ONLY while a turn runs AND the "Show her
        // work live" switch stands on AND the face record
        // forms at least one rail line. The stamp folds the
        // record's shape (each episode's id, state and settle
        // stamp; the thinking episode's openness and text
        // length) and the paced visible-line count, so the
        // STEPS item Changes exactly when the rail's standing
        // content moves — a line landing, a step settling, a
        // breakdown's words growing. This version governs the
        // live tail item only; the settled rail rides the
        // turn's message row (messageVersion folds the same
        // switch for episodes-carrying messages, so a flip
        // re-renders them).
        val stepsVersion = if (turnLive && NovaPhoneHands.savedLive()) {
            val eps = NovaSteps.episodes()
            if (eps.isEmpty()) {
                0L
            } else {
                val arr = JSONArray()
                for (ep in eps) arr.put(ep.toJson())
                if (NovaStepsView.railLines(arr).isEmpty()) {
                    0L
                } else {
                    var v = eps.size.toLong()
                    for (ep in eps) {
                        when (ep) {
                            is NovaSteps.Step -> {
                                v = v * 31 + ep.id.hashCode()
                                v = v * 31 + ep.state.hashCode()
                                v = v * 31 + ep.settledTs
                            }
                            is NovaSteps.Thinking -> {
                                v = v * 31 + ep.id.hashCode()
                                v = v * 31 + ep.text.length
                                v = v * 31 + if (ep.open) 1L else 0L
                            }
                        }
                    }
                    // vc218 §STEP-PACE: the visible count rides
                    // railVisibleLines' default — the IN-CHAT
                    // rail's pace (RAIL_CHAT_PACE_MS) — because
                    // this version must move exactly when the
                    // painted rail (railView, same default)
                    // gains a line. The up-top zone never reads
                    // this seam: its line fades on NovaUnderLogo's
                    // own hold, untouched by the pace split.
                    v = v * 31 + NovaStepsView.railVisibleLines(arr, now).size
                    // vc218 §FOLD-FIX (RP-218-F1): the live
                    // rail's expansion folds into its version —
                    // a fold/open tap moves the stamp, the
                    // reconcile emits the Change, the row
                    // rebinds. Before this fold a tap on the
                    // standing rail flipped a set no version
                    // read, and the row never repainted.
                    v = v * 31 + NovaStepsView.railExpansionStamp(arr, railExpanded)
                    if (v == 0L) 1L else v
                }
            }
        } else 0L
        return NovaChatListModel.Input(
            chatId = activeChatId,
            messages = snaps,
            askIds = NovaGate.pending.map { it.id },
            sizeCardKey = size?.first,
            deviceProofKey = NovaDeviceProofs.pending?.caseId,
            deviceProofVersion = NovaDeviceProofs.pending?.let {
                it.summary.hashCode().toLong() * 31 + it.scope.hashCode()
            } ?: 0L,
            // vc216 §HOME-GATE (restored in vc341 from vc332):
            // the live working line stands in the chat only
            // while 'Show her work live' is ON; OFF, the up-top
            // doing-line (gated !savedLive above) runs alone.
            turnLive = turnLive && NovaPhoneHands.savedLive(),
            thinkingVersion = thinkingVersion,
            streamVersion = streamVersion,
            diffsVersion = diffsVersion,
            stepsVersion = stepsVersion,
            showDiffs = false,
            historySummaryCount = historyCount,
            historySummary = historySummary,
            historyExpanded = historyExpanded
        )
    }

    /** A local, extractive digest for the hidden batch; it never
     * rewrites or removes the stored messages. */
    private fun summarizeOlderMessages(messages: JSONArray, count: Int): String {
        val userLines = mutableListOf<String>()
        val novaLines = mutableListOf<String>()
        for (i in 0 until minOf(count, messages.length(), 50)) {
            val m = messages.optJSONObject(i) ?: continue
            val kind = m.optString("kind")
            if (kind != "user" && kind != "nova") continue
            val text = NovaCodeDisplayPolicy.stripThoughtTags(m.optString("text")).replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) continue
            val sentence = text.split(Regex("(?<=[.!?])\\s+")).firstOrNull().orEmpty().take(130)
            val target = if (kind == "user") userLines else novaLines
            if (sentence.isNotEmpty() && sentence !in target) target.add(sentence)
        }
        fun highlights(source: List<String>): List<String> {
            if (source.size <= 3) return source
            return listOf(source.first(), source[source.size / 2], source.last()).distinct()
        }
        val lines = mutableListOf<String>()
        if (userLines.isNotEmpty()) lines.add("You: " + highlights(userLines).joinToString(" · "))
        if (novaLines.isNotEmpty()) lines.add("Nova: " + highlights(novaLines).joinToString(" · "))
        return lines.joinToString("\n").take(560).ifEmpty { "Earlier conversation messages are available below." }
    }

    private fun buildHistorySummaryCard(): View {
        val state = historyCardState
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.flatPanel(this, 16)
        card.setPadding(NovaUi.dp(this, 13), NovaUi.dp(this, 11), NovaUi.dp(this, 13), NovaUi.dp(this, 10))
        val title = if (state.expanded) "Earlier conversation · ${state.count} messages" else "Earlier conversation · ${state.count} messages summarized"
        card.addView(NovaUi.text(this, title, 13f, theme.text, bold = true))
        if (state.summary.isNotEmpty()) {
            val summary = NovaUi.text(this, state.summary, 12f, theme.muted)
            summary.setPadding(0, NovaUi.dp(this, 4), 0, NovaUi.dp(this, 7))
            card.addView(summary)
        }
        val action = NovaUi.text(this, if (state.expanded) "Hide older messages  ↑" else "Show older messages  ↓", 12f, theme.accent, bold = true)
        action.setPadding(0, NovaUi.dp(this, 5), 0, NovaUi.dp(this, 3))
        action.contentDescription = if (state.expanded) "Hide older messages" else "Show older messages"
        action.setOnClickListener {
            val id = NovaChat.activeChat().optString("id")
            if (historyCardState.expanded) expandedHistoryChats.remove(id) else expandedHistoryChats.add(id)
            scheduleChatRender()
        }
        card.addView(action)
        return card
    }

    /** A stored message's version stamp for the reconcile:
     *  kind + full text (length and hash — String.hashCode is
     *  cached by the JVM, so a settled row re-stamps in O(1)
     *  amortized) + every rider messageView reads + the
     *  settled-fade bucket (so the fade ticker's renders
     *  Change exactly the fading row while its window runs
     *  and stop Changing it when the window closes) + the
     *  reveal's shown length for the reveal target. */
    private fun messageVersion(m: JSONObject, now: Long, revealShownLen: Int): Long {
        var v = m.optString("kind").hashCode().toLong()
        val text = m.optString("text")
        v = v * 31 + text.length
        v = v * 31 + text.hashCode()
        for (key in MESSAGE_ARRAY_RIDERS) {
            val a = m.optJSONArray(key) ?: continue
            v = v * 31 + a.length()
            if (a.length() > 0) v = v * 31 + a.opt(a.length() - 1).toString().hashCode()
        }
        for (key in MESSAGE_OBJECT_RIDERS) {
            val o = m.optJSONObject(key) ?: continue
            v = v * 31 + o.toString().hashCode()
        }
        for (key in MESSAGE_SCALAR_RIDERS) {
            if (m.has(key)) v = v * 31 + m.opt(key).toString().hashCode()
        }
        val rst = m.optLong("runSettledTs")
        v = v * 31 + rst
        v = v * 31 + if (rst > 0L) minOf(maxOf(0L, (now - rst) / NovaSteps.FADE_MS), 32L) else 0L
        v = v * 31 + revealShownLen
        // vc223 §APPEARANCE-PICK (root fix): the appearance
        // render stamp — the account's colour picks and the
        // Appearance values messageView reads from outside
        // the message (NovaSettingsLook.appearanceRenderStamp)
        // — folds into EVERY message's version. Before this
        // fold a colour pick moved no version, the reconcile
        // emitted no Change, and the pick showed only after
        // a theme switch recreated the activity (the owner's
        // standing defect). Now the pick rebinds the rows on
        // the next render, as it should.
        v = v * 31 + NovaSettingsLook.appearanceRenderStamp()
        // vc214 amendment §STEPS: a message carrying a step
        // record renders its settled rail in messageView.
        // vc224 §STEPS-STAY: the vc214 switch fold that stood
        // here is REMOVED with the gate it served — the
        // settled rail no longer reads the "Show her work
        // live" switch (it is the job's record, not a live
        // display), so a toggle flip no longer needs to move
        // a record-carrying row's version; the record's own
        // folds above and the expansion fold below carry it.
        val carriesRecord = (m.optJSONArray("episodes")?.length() ?: 0) > 0 ||
            (m.optJSONArray("steps")?.length() ?: 0) > 0
        // vc218 §FOLD-FIX (RP-218-F1): the settled rail's
        // expansion folds into the message's version, over the
        // same record messageView renders (episodes, else the
        // legacy steps array). Before this fold, tapping a
        // settled step's line flipped railExpanded but moved no
        // version, the reconcile left the row standing
        // untouched, and the breakdown would not fold up — the
        // owner's device defect. A tap now moves the version,
        // the Change op fires, and the row rebinds open or
        // folded, across settle and chat re-entry alike.
        if (carriesRecord) {
            val railEps = m.optJSONArray("episodes") ?: m.optJSONArray("steps")
            if (railEps != null) v = v * 31 + NovaStepsView.railExpansionStamp(railEps, railExpanded)
        }
        return v
    }

    // ---------- message actions + message rows (V14) ----------

    /** Message actions are quiet, unboxed icons directly under
     * either speaker's message. */
    private fun borderedPillDrawable(): android.graphics.drawable.Drawable =
        NovaUi.flatPanel(this, 999)
    /** Defect-fix lane (defect 1; IMPL-1 §D2): the reply-chip
     *  refresh, shared by the message actions row and
     *  NovaHtmlCard's Reply pill — one road, one behaviour. */
    fun showReplyChip(quote: String) {
        replyChip?.text = "↩ $quote  (tap to clear)"
        replyChip?.visibility = View.VISIBLE
        composerInput.requestFocus()
    }

    private fun addMessageActionsRow(wrap: LinearLayout, m: JSONObject, endAligned: Boolean = false) {
        val text = m.optString("text")
        val id = m.optString("id")
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        if (endAligned) row.gravity = Gravity.END
        row.setPadding(0, NovaUi.dp(this, 4), 0, 0)
        // Build 92 (owner's word, 2026-11-27): the small form —
        // the vc93 A2-6 40dp row band is OUT and the row hugs
        // the pills; each pill stays individually tappable at
        // its own size.
        fun action(label: String, iconName: String, glyph: String, act: () -> Unit) {
            val hit = FrameLayout(this)
            hit.contentDescription = label
            hit.isClickable = true
            hit.isFocusable = true
            val icon = NovaUi.lineIcon(this, iconName, 12, theme.muted)
            val visual: View = icon ?: NovaUi.text(this, glyph, 12f, theme.muted)
            if (visual is TextView) visual.gravity = Gravity.CENTER
            hit.addView(visual, FrameLayout.LayoutParams(NovaUi.dp(this, 14), NovaUi.dp(this, 14), Gravity.CENTER))
            hit.setOnClickListener { act() }
            NovaUi.pressClean(hit)
            val lp = LinearLayout.LayoutParams(NovaUi.dp(this, 24), NovaUi.dp(this, 24))
            lp.rightMargin = NovaUi.dp(this, 4)
            row.addView(hit, lp)
        }
        action("Copy", "ic_step_copy", "▢") {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Nova message", text))
            NovaChat.surfaceNote("Copied.")
        }
        action("Share", "ic_line_share", "↗") {
            val send = Intent(Intent.ACTION_SEND)
            send.type = "text/plain"
            send.putExtra(Intent.EXTRA_TEXT, text)
            startActivity(Intent.createChooser(send, "Share message"))
        }
        action("Reply", "ic_line_chevron_left", "↩") {
            val quote = NovaChat.anchorReply(id)
            if (quote != null) showReplyChip(quote)
        }
        // Defect-fix lane (defect 1, 2026-11-22): Delete — the
        // fourth action, on his messages and hers alike. One
        // confirm (the showEditHistory Dialog idiom) stands
        // between the tap and the removal; NovaChat.deleteMessage
        // owns the refusals (busy / reveal target / missing) and
        // never deletes a published file from his storage.
        action("Delete", "ic_step_delete", "⌫") {
            val dlg = android.app.Dialog(this)
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.setPadding(NovaUi.dp(this, 18), NovaUi.dp(this, 16), NovaUi.dp(this, 18), NovaUi.dp(this, 22))
            col.background = NovaUi.panelGround(this)
            col.addView(NovaUi.text(this, "Delete this message?", 16f, theme.text, bold = true))
            val btnRow = LinearLayout(this)
            btnRow.orientation = LinearLayout.HORIZONTAL
            val keep = NovaUi.text(this, "Keep", 13f, theme.muted)
            keep.background = borderedPillDrawable()
            keep.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 5), NovaUi.dp(this, 12), NovaUi.dp(this, 6))
            keep.setOnClickListener { dlg.dismiss() }
            btnRow.addView(keep)
            val del = NovaUi.text(this, "Delete", 13f, NovaTheme.diffDel())
            del.background = borderedPillDrawable()
            del.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 5), NovaUi.dp(this, 12), NovaUi.dp(this, 6))
            val delLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            delLp.leftMargin = NovaUi.dp(this, 8)
            del.setOnClickListener {
                dlg.dismiss()
                // NovaChat.deleteMessage speaks its own refusal
                // notes (busy / still appearing); success is the
                // only line this door adds.
                if (NovaChat.deleteMessage(id)) {
                    NovaChat.surfaceNote("Deleted.")
                }
            }
            btnRow.addView(del, delLp)
            val btnLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            btnLp.topMargin = NovaUi.dp(this, 14)
            col.addView(btnRow, btnLp)
            dlg.setContentView(col)
            dlg.show()
        }
        wrap.addView(row)
    }

    /** A message body that supports the platform's native text
     *  selection (handles + the system's copy action) — the
     *  partial-copy path (F-AB, kept). Linkify (vc60 G23) is
     *  unchanged: website URLs and bare domains open the
     *  browser, phone numbers the dialer, emails the mail
     *  client, on BOTH sides' bodies. */
    private fun chatLinkSpan(target: String): android.text.style.ClickableSpan = object : android.text.style.ClickableSpan() {
        override fun onClick(widget: View) {
            if (target.startsWith("copy-command:")) {
                val command = target.removePrefix("copy-command:")
                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val executable = command.trim().removePrefix("\$ ").removePrefix("❯ ")
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Terminal command", executable))
                android.widget.Toast.makeText(this@NovaMainActivity, "Command copied — paste it into your terminal to run.", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val action = when {
                target.startsWith("tel:") -> Intent.ACTION_DIAL
                target.startsWith("mailto:") -> Intent.ACTION_SENDTO
                else -> Intent.ACTION_VIEW
            }
            try {
                startActivity(Intent(action, android.net.Uri.parse(target)))
            } catch (_: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(this@NovaMainActivity, "No app is available to open that link.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        override fun updateDrawState(ds: android.text.TextPaint) {
            ds.color = NovaTheme.linkInk()
            ds.isUnderlineText = false
        }
    }

    private fun activateChatLinks(spanned: android.text.SpannableStringBuilder, source: String): Boolean {
        for (urlSpan in spanned.getSpans(0, spanned.length, android.text.style.URLSpan::class.java)) {
            val start = spanned.getSpanStart(urlSpan)
            val end = spanned.getSpanEnd(urlSpan)
            val target = urlSpan.url
            spanned.removeSpan(urlSpan)
            if (start >= 0 && end > start) spanned.setSpan(chatLinkSpan(target), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (plan in NovaMark.spanPlan(source)) {
            if (plan.kind != "code" || plan.block || plan.start < 0 || plan.end > spanned.length || plan.end <= plan.start) continue
            val command = spanned.subSequence(plan.start, plan.end).toString()
            if (spanned.getSpans(plan.start, plan.end, android.text.style.ClickableSpan::class.java).isEmpty() &&
                NovaLinkify.isTerminalCommand(command)
            ) {
                spanned.setSpan(chatLinkSpan("copy-command:" + command), plan.start, plan.end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return spanned.getSpans(0, spanned.length, android.text.style.ClickableSpan::class.java).isNotEmpty()
    }

    private fun novaMessageFill(account: JSONObject? = NovaAccounts.sessionAccount()): Int {
        val defaultFill = if (NovaTheme.dark) {
            android.graphics.Color.rgb(46, 32, 84)
        } else {
            android.graphics.Color.rgb(237, 233, 254)
        }
        return NovaBubbleColourLogic.herFill(account, defaultFill)
    }

    private fun novaMessageInk(
        account: JSONObject? = NovaAccounts.sessionAccount(),
        fill: Int = novaMessageFill(account)
    ): Int {
        val defaultInk = if (NovaTheme.dark) {
            android.graphics.Color.rgb(196, 181, 253)
        } else {
            android.graphics.Color.rgb(76, 29, 149)
        }
        return NovaBubbleColourLogic.herInk(account, fill, defaultInk)
    }

    private fun selectableBody(s: String, sizeSp: Float, color: Int, lineHeightMult: Float = 1.5f, markedUp: Boolean = false): TextView {
        // vc206 (Section D): every chat body size rides his font
        // scale through this seam (NovaSettingsLook.fontScale;
        // 1.0 = today's exact sizes, the default).
        val tv = NovaUi.text(this, s, sizeSp * NovaSettingsLook.fontScale(), color)
        tv.setTextIsSelectable(true)
        tv.setLineSpacing(0f, lineHeightMult)
        if (markedUp) {
            // vc88 CHANGE 23(i): HER messages render through
            // NovaMark — her **bold** and [label](url) markup
            // become spans and no marker survives as literal
            // text. NovaMark.apply composes with the link
            // handling below rather than fighting it: it
            // structures the markup, then NovaLinkify still
            // linkifies the visible text's bare URLs, phone
            // numbers and emails (G23), so tappability is
            // unchanged. His messages never take this branch —
            // his text is literal (markedUp stays false).
            // Defect-fix lane (defect 3, Stage A, 2026-11-22):
            // the spanned body is MEMOIZED by the text itself —
            // a settled message's text never changes without its
            // text changing (an edit IS a new text), so an
            // unchanged body is re-attached from the cache
            // instead of re-parsed + re-tokenized on every
            // rebuild. The cache is small and LRU-bounded.
            val spanned = markedBodyCache[s.length * 31 + s.hashCode()] ?: NovaMark.apply(s).also {
                markedBodyCache[s.length * 31 + s.hashCode()] = it
            }
            // Links open their matching app; recognized inline terminal commands
            // copy for safe pasting and never execute from a chat tap.
            val hasLinks = activateChatLinks(spanned, s)
            tv.text = spanned
            if (hasLinks) {
                tv.setLinkTextColor(NovaTheme.linkInk())
                tv.movementMethod = android.text.method.LinkMovementMethod.getInstance()
            }
            return tv
        }
        val links = NovaLinkify.findLinks(s)
        if (links.isNotEmpty()) {
            val spanned = android.text.SpannableString(s)
            for (span in links) {
                spanned.setSpan(
                    chatLinkSpan(span.target),
                    span.start, span.end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                // CHAT RENDER (2026-11-22): his links wear the
                // same link ink as hers — one link colour in
                // the chat, clearly different from the words
                // around it, on both sides.
                spanned.setSpan(
                    android.text.style.ForegroundColorSpan(NovaTheme.linkInk()),
                    span.start, span.end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            tv.text = spanned
            tv.setLinkTextColor(NovaTheme.linkInk())
            tv.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        }
        return tv
    }

    // ---------- CHAT RENDER (2026-11-22): live in-chat diffs ----------

    /** One diff line as a row: the +/- marker and the code
     *  in NovaSyntax's semantic colours, the row tinted from
     *  the theme's diff grounds (added green, removed red). */
    private fun diffLineView(stream: NovaLiveDiff.Stream, line: NovaLiveDiff.Line): TextView {
        val prefix = when (line.kind) {
            NovaLiveDiff.LineKind.ADD -> "+ "
            NovaLiveDiff.LineKind.DEL -> "- "
            NovaLiveDiff.LineKind.CONTEXT -> "  "
        }
        val sb = android.text.SpannableStringBuilder(prefix + line.text)
        val markerInk = when (line.kind) {
            NovaLiveDiff.LineKind.ADD -> NovaTheme.diffAdd()
            NovaLiveDiff.LineKind.DEL -> NovaTheme.diffDel()
            NovaLiveDiff.LineKind.CONTEXT -> NovaTheme.muted()
        }
        sb.setSpan(
            android.text.style.ForegroundColorSpan(markerInk), 0, 2,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        for (run in NovaSyntax.runs(line.text, stream.lang)) {
            if (run.kind == NovaSyntax.Kind.PLAIN) continue
            sb.setSpan(
                android.text.style.ForegroundColorSpan(NovaTheme.syntaxColor(run.kind)),
                2 + run.start, 2 + run.end,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        val tv = NovaUi.text(this, "", 12.5f, NovaTheme.chatInk())
        tv.typeface = android.graphics.Typeface.MONOSPACE
        tv.text = sb
        when (line.kind) {
            NovaLiveDiff.LineKind.ADD -> tv.setBackgroundColor(NovaTheme.diffAddBg())
            NovaLiveDiff.LineKind.DEL -> tv.setBackgroundColor(NovaTheme.diffDelBg())
            NovaLiveDiff.LineKind.CONTEXT -> { }
        }
        tv.setPadding(NovaUi.dp(this, 6), NovaUi.dp(this, 1), NovaUi.dp(this, 6), NovaUi.dp(this, 1))
        return tv
    }

    /** Defect-fix lane (defect 1, 2026-11-22; IMPL-1 §D3):
     *  one fenced code block as its own view — the diffBlockView
     *  form: flatPanel box, header = the block's language, the
     *  source in NovaSyntax's semantic colours, bounded height,
     *  and its own pill row: Copy (the block's source only,
     *  fences stripped — whole-message Copy no longer returns
     *  raw fences for a code answer), Share (the source), Save
     *  as file (through NovaDeliver's verified publisher; the
     *  receipt note follows). No Delete: deleting part of her
     *  message would falsify the record — block delete is
     *  message delete. */
    private fun codeBlockView(seg: NovaMark.Seg, host: JSONObject): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.contentDescription = "Code bubble, ${seg.lang ?: "plain text"}"
        box.background = NovaUi.flatPanel(this, 12)
        box.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 7), NovaUi.dp(this, 8), NovaUi.dp(this, 7))
        val head = NovaUi.text(this, seg.lang ?: "code", 11.5f, theme.muted)
        head.typeface = android.graphics.Typeface.MONOSPACE
        box.addView(head)
        val body = NovaUi.text(this, "", 12.5f, NovaTheme.chatInk())
        body.typeface = android.graphics.Typeface.MONOSPACE
        val sb = android.text.SpannableStringBuilder(seg.text)
        for (run in NovaSyntax.runs(seg.text, seg.lang)) {
            if (run.kind == NovaSyntax.Kind.PLAIN) continue
            sb.setSpan(android.text.style.ForegroundColorSpan(NovaTheme.syntaxColor(run.kind)),
                run.start, run.end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val terminalBlock = !seg.text.contains('\n') && NovaLinkify.isTerminalCommand(seg.text)
        if (terminalBlock) {
            sb.setSpan(chatLinkSpan("copy-command:" + seg.text.trim()), 0, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        body.text = sb
        body.setTextIsSelectable(true)
        if (terminalBlock) {
            body.setLinkTextColor(NovaTheme.linkInk())
            body.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        }
        val scroll = android.widget.ScrollView(this)
        scroll.addView(body)
        box.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(this, 200)))
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, NovaUi.dp(this, 8), 0, 0)
        row.minimumHeight = NovaUi.dp(this, 40)
        fun pill(label: String, act: () -> Unit) {
            val v = NovaUi.text(this, label, 12f, theme.muted)
            v.background = borderedPillDrawable()
            v.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 2), NovaUi.dp(this, 10), NovaUi.dp(this, 3))
            v.setOnClickListener { act() }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.rightMargin = NovaUi.dp(this, 6)
            row.addView(v, lp)
        }
        pill("Copy") {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Nova code", seg.text))
            NovaChat.surfaceNote("Copied.")
        }
        pill("Share") {
            val send = Intent(Intent.ACTION_SEND)
            send.type = "text/plain"
            send.putExtra(Intent.EXTRA_TEXT, seg.text)
            startActivity(Intent.createChooser(send, "Share code"))
        }
        pill("Save as file") {
            val name = "code-" + System.currentTimeMillis() + "." + NovaDeliver.extensionForLang(seg.lang)
            Thread {
                val dir = java.io.File(filesDir, "exports"); dir.mkdirs()
                val f = java.io.File(dir, name); f.writeText(seg.text, Charsets.UTF_8)
                val mime = NovaDeliver.mimeFor(name)
                val receipt = NovaDeliver.MediaStoreVerifiedPublisher(this)
                    .publish(f, name, mime, NovaDeliver.storeFor(name, mime))
                NovaChat.surfaceNote(NovaDeliver.deliveryLine(receipt))
            }.start()
        }
        box.addView(row)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(this, 8)
        box.layoutParams = lp
        return box
    }

    /** One diff block: the file's name over its lines. The
     *  detail lives in the diff itself — the header names
     *  only the file. */
    private fun diffBlockView(stream: NovaLiveDiff.Stream, lines: List<NovaLiveDiff.Line>): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.contentDescription = "Code diff bubble, ${stream.path.substringAfterLast('/')}"
        box.background = NovaUi.flatPanel(this, 12)
        box.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 7), NovaUi.dp(this, 8), NovaUi.dp(this, 7))
        val head = NovaUi.text(this, stream.path.substringAfterLast('/'), 11.5f, theme.muted)
        head.typeface = android.graphics.Typeface.MONOSPACE
        box.addView(head)
        for (line in lines) box.addView(diffLineView(stream, line))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(this, 8)
        box.layoutParams = lp
        return box
    }

    /** The diff ticker: while a stream is active it drives
     *  chat renders at 500 ms so lines land at reading pace
     *  (NovaLiveDiff.LINE_MS); when the last line lands it
     *  closes the stream's step and stops itself. */
    private var diffTicking = false
    private val diffTick = object : Runnable {
        override fun run() {
            val a = NovaLiveDiff.active
            if (a == null || a.isDone(System.currentTimeMillis())) {
                diffTicking = false
                if (a != null) NovaLiveDiff.onStreamLanded()
                if (screen == "chat") renderChat()
                return
            }
            // Defect-fix lane (defect 3, Stage A): while the
            // stream runs, the tick updates the registered diff
            // box in place; the full render is only the fallback
            // (no box on screen). The landing above keeps its
            // whole render — the settle is structural.
            if (screen == "chat" && !updateLiveTailInPlace()) renderChat()
            renderHandler.postDelayed(this, 500)
        }
    }

    private fun startDiffTicker() {
        if (diffTicking) return
        diffTicking = true
        renderHandler.postDelayed(diffTick, 500)
    }

    /** The reaction chip (DP-22): NovaTheme.surfaceAlt fill;
     *  HIS OWN reaction (on his rows) is NovaTheme.hisBubble
     *  with white text. Placement is K-3a's: a row BELOW the
     *  message. (vc66 THEME R4: V14_RXN_* → surfaceAlt();
     *  V14_MINE_BG re-pointed at hisBubble() — the "his"
     *  bubble token — per the SHELL track's recorded choice
     *  where THEME left keep-or-repoint open.) */
    private fun reactionBadge(emoji: String, mine: Boolean = false): TextView {
        // vc71 (GLASS): glass chips; the mine badge's ink is
        // onPrimary — the hardcoded white it carried computed
        // to 2.90:1 on the Midnight primary fill.
        val b = NovaUi.text(this, emoji, 13f, if (mine) NovaTheme.onPrimary() else theme.text)
        b.background = if (mine) NovaUi.flatPrimary(this, 999) else NovaUi.flatPanel(this, 999)
        b.setPadding(NovaUi.dp(this, 9), NovaUi.dp(this, 2), NovaUi.dp(this, 9), NovaUi.dp(this, 3))
        return b
    }

    /** [[options:]] tap cards (INV-049), opt-chip form
     *  (DP-22): NovaTheme.optChipBg/optChipBorder/optChipInk,
     *  r999; the chosen chip is optChipOn bg with white text.
     *  (vc66 THEME R4: the v14 hex literals re-pointed at the
     *  mode tokens — values live in NovaTheme now.) */
    private fun addOptionsRow(wrap: LinearLayout, m: JSONObject) {
        // vc216 §STEPS-INFORMATION (§3.3.3): the render gate's
        // fallback — a stored record with NO options array
        // whose text still carries a well-formed block (an
        // import, an old record, a future road) renders its
        // chips from the gate's parse of the text itself.
        val opts = m.optJSONArray("options") ?: run {
            val labels = NovaChat.displayTextFor(m.optString("text", "")).second
            if (labels.isEmpty()) return
            JSONArray(labels)
        }
        if (m.has("chosenOption")) {
            // vc71 (GLASS): the chosen chip is primary glass
            // with onPrimary ink (white on the Midnight
            // optChipOn blue was the same 2.90:1 family).
            // vc93 A2-12: no checkmark glyph — the LAW bans
            // checkmarks from the thread's furniture; the chip's
            // primary fill already says "chosen", so the chip
            // carries the option text alone.
            val chip = NovaUi.text(this, m.optString("chosenOption"), 14f, NovaTheme.onPrimary())
            chip.background = NovaUi.flatPrimary(this, 999)
            chip.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 12), NovaUi.dp(this, 8))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = NovaUi.dp(this, 8)
            wrap.addView(chip, lp)
            return
        }
        // vc93 A2-7: the chips WRAP. The single non-wrapping row
        // this replaces ran long or numerous options off the
        // thread's edge, where they could not be tapped — and
        // the tap IS the answer. Chips are now laid into
        // horizontal rows inside a vertical container, breaking
        // to a new row whenever the next chip's measured width
        // would exceed the thread's width (display width minus
        // the thread list's 16dp side padding, both sides). A
        // single chip wider than the thread keeps its own row.
        // Chip look, padding and the chosen-chip form above are
        // unchanged.
        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        val containerLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        containerLp.topMargin = NovaUi.dp(this, 8)
        val availW = resources.displayMetrics.widthPixels - NovaUi.dp(this, 32)
        var curRow: LinearLayout? = null
        var curW = 0
        for (i in 0 until opts.length()) {
            val label = opts.optString(i)
            val b = NovaUi.text(this, label, 14f, NovaTheme.optChipInk())
            b.background = NovaUi.flatChip(this, 999)
            b.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 12), NovaUi.dp(this, 8))
            b.setOnClickListener { NovaChat.chooseOption(m.optString("id"), label) }
            b.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val chipW = b.measuredWidth + NovaUi.dp(this, 8)
            if (curRow == null || (curW > 0 && curW + chipW > availW)) {
                val r = LinearLayout(this)
                r.orientation = LinearLayout.HORIZONTAL
                val rLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                if (container.childCount > 0) rLp.topMargin = NovaUi.dp(this, 8)
                container.addView(r, rLp)
                curRow = r
                curW = 0
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.rightMargin = NovaUi.dp(this, 8)
            curRow!!.addView(b, lp)
            curW += chipW
        }
        wrap.addView(container, containerLp)
    }

    /** An artifact chip: an inline card in the panelCard
     *  fill carrying the file's name + meta. vc73 Amendment 9:
     *  its tap — the L8 offer to the preview panel — is
     *  DELETED with the panel; the chip is a display card now
     *  and the Save door under it (saveFileButton) is the
     *  file's surviving action. */
    private fun artifactChip(att: JSONObject): View {
        val chip = LinearLayout(this)
        chip.orientation = LinearLayout.HORIZONTAL
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.background = NovaUi.flatCard(this, 12)
        chip.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 12), NovaUi.dp(this, 8))
        val icon = NovaUi.lineIcon(this, "ic_step_file", 18, NovaTheme.chatInk())
        if (icon != null) {
            val ilp = LinearLayout.LayoutParams(NovaUi.dp(this, 18), NovaUi.dp(this, 18))
            ilp.rightMargin = NovaUi.dp(this, 9)
            chip.addView(icon, ilp)
        }
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(NovaUi.text(this, att.optString("name", "file"), 13.5f, NovaTheme.chatInk(), bold = true))
        val meta = listOf(att.optString("mime", ""), if (att.has("size")) "${att.optLong("size", 0)} bytes" else "").filter { it.isNotEmpty() }.joinToString(" · ")
        if (meta.isNotEmpty()) texts.addView(NovaUi.text(this, meta, 11.5f, theme.muted))
        chip.addView(texts)
        chip.contentDescription = "${att.optString("name", "file")}"
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(this, 6)
        chip.layoutParams = lp
        return chip
    }

    /** The Save door for a big-handled attachment (INV-490,
     *  kept): a v14 bordered pill button under the chip. */
    private fun saveFileButton(att: JSONObject): View {
        val save = NovaUi.text(this, "Save file", 12f, theme.muted)
        save.background = borderedPillDrawable()
        save.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 3), NovaUi.dp(this, 10), NovaUi.dp(this, 4))
        save.gravity = Gravity.CENTER
        save.setOnClickListener {
            Thread {
                NovaAttach.saveFromChat(this, att, gated = true) { out -> NovaChat.noteWithIdleSteps(out.message) }
            }.start()
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(this, 6)
        save.layoutParams = lp
        return save
    }

    /** vc109: the in-sample-size for a thread picture —
     *  the NovaFeedsPage bounds loop's shape (double the
     *  sample while the decoded width would exceed the
     *  target), retargeted from its 1080px to the thread's
     *  ~720px, with the cap raised so a very wide source
     *  still lands at or under the target. */
    private fun threadImageSample(outWidth: Int): Int {
        var sample = 1
        while (outWidth / sample > 720 && sample < 64) sample *= 2
        return sample
    }

    /** vc109: decode a thread picture from its MediaStore
     *  URI, downsampled — the NovaLinkScan.decodePhoto
     *  two-open pattern (a stream cannot rewind, so the
     *  bounds pass and the decode pass each open it):
     *  bounds first, then a sampled decode toward a max
     *  width of ~720px. Null on any failure. */
    private fun decodeThreadImageUri(uri: Uri): android.graphics.Bitmap? {
        return try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val opened = contentResolver.openInputStream(uri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, bounds)
                true
            } ?: false
            if (!opened || bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sample = threadImageSample(bounds.outWidth)
            contentResolver.openInputStream(uri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(
                    stream, null,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    /** vc109: decode a thread picture from held bytes (the
     *  attachments-store fallback), downsampled — the
     *  NovaFeedsPage decodeByteArray bounds pattern, same
     *  ~720px target as the URI leg. Null on any failure. */
    private fun decodeThreadImageBytes(bytes: ByteArray): android.graphics.Bitmap? {
        return try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sample = threadImageSample(bounds.outWidth)
            android.graphics.BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Defect-fix lane (defect 3, Stage A, 2026-11-22): the
     *  thread-image bitmap cache — a picture is decoded ONCE,
     *  never once per rebuild. Keyed by the record's own
     *  identity (its MediaStore URI, else its store id).
     *  In-flight warms are tracked so a rebuild storm starts
     *  at most one decode per picture. */
    /** vc216 §STEPS-INFORMATION (§2.3): the remote-image
     *  leg's byte bound. */
    private val REMOTE_IMAGE_MAX_BYTES: Int = 512 * 1024

    private val threadImageCache = object : android.util.LruCache<String, android.graphics.Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount
    }
    private val threadImageWarming = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val expandedUserMessages = mutableSetOf<String>()

    /** Attach-fix lane (2026-11-26): pictures whose decode has
     *  been tried and has FAILED, by threadImageKey. The render
     *  fallback for a merely-unwarmed picture is the plain
     *  chip; for one of these the chip gains an honest line —
     *  the picture could not be opened on this phone — instead
     *  of posing as an ordinary file card forever. */
    private val threadImageFailed = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun threadImageKey(att: JSONObject): String {
        val dlUriText = att.optJSONObject("dl")?.optString("uri", "") ?: ""
        if (dlUriText.isNotEmpty()) return "uri:$dlUriText"
        val attachId = att.optString("attachId", "").ifEmpty { att.optString("id", "") }
        return if (attachId.isNotEmpty()) "store:$attachId" else ""
    }

    /** Defect-fix lane (defect 3, Stage A): on a cache miss,
     *  warm the picture OFF the UI thread; when it lands, one
     *  coalesced render shows it from the cache. Until then the
     *  caller renders the artifact chip — the shipped fallback
     *  form, never a broken-image placeholder. */
    /** The thread-image cache read for the URL-keyed remote
     *  leg (""url:<url>"" keys) — the rail's thumbnail strip
     *  and the links card read warmed pictures through here. */
    fun cachedThreadImage(key: String): android.graphics.Bitmap? =
        try { threadImageCache.get(key) } catch (e: Exception) { null }

    /** vc216 §STEPS-INFORMATION (§2.3): the remote-image leg
     *  of the warm road — an off-thread fetch of a picture's
     *  bytes: https only, an image content type required,
     *  <= 512 KB, 10s timeouts, bounds-decoded and decoded
     *  down-sampled to the display box (<=720px). Cached in
     *  the same in-memory threadImageCache, keyed by URL.
     *  Failure (unreachable, non-image, oversize) = the
     *  picture slot simply does not stand — never a
     *  placeholder, never a broken-image glyph. */
    fun warmThreadImageUrl(url: String, onReady: (() -> Unit)? = null) {
        if (!url.startsWith("https://")) return
        val key = "url:" + url
        if (threadImageCache.get(key) != null) {
            onReady?.let { runOnUiThread(it) }
            return
        }
        if (!threadImageWarming.add(key)) return
        Thread {
            try {
                var conn: java.net.HttpURLConnection? = null
                try {
                    conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    conn.requestMethod = "GET"
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 10_000
                    conn.instanceFollowRedirects = true
                    conn.setRequestProperty("User-Agent", NovaWeb.USER_AGENT)
                    val code = conn.responseCode
                    val type = (conn.contentType ?: "").lowercase().substringBefore(';').trim()
                    if (code in 200..299 && type.startsWith("image/")) {
                        val bytes = conn.inputStream.use { st ->
                            val buf = java.io.ByteArrayOutputStream()
                            val chunk = ByteArray(8192)
                            var total = 0
                            var over = false
                            while (true) {
                                val n = st.read(chunk)
                                if (n < 0) break
                                total += n
                                if (total > REMOTE_IMAGE_MAX_BYTES) { over = true; break }
                                buf.write(chunk, 0, n)
                            }
                            if (over) null else buf.toByteArray()
                        }
                        if (bytes != null) {
                            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                            if (bounds.outWidth > 0) {
                                var sample = 1
                                while (bounds.outWidth / sample > 720) sample *= 2
                                val bmp = android.graphics.BitmapFactory.decodeByteArray(
                                    bytes, 0, bytes.size,
                                    android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                                )
                                if (bmp != null) {
                                    threadImageCache.put(key, bmp)
                                    if (screen == "chat") scheduleChatRender()
                                    onReady?.let { runOnUiThread(it) }
                                }
                            }
                        }
                    }
                } finally {
                    try { conn?.disconnect() } catch (e: Exception) { }
                }
            } catch (e: Exception) {
            } finally {
                threadImageWarming.remove(key)
            }
        }.start()
    }

    private fun warmThreadImage(att: JSONObject) {
        val key = threadImageKey(att)
        if (key.isEmpty() || threadImageCache.get(key) != null) return
        if (!threadImageWarming.add(key)) return
        val snapshot = try { JSONObject(att.toString()) } catch (e: Exception) { threadImageWarming.remove(key); return }
        Thread {
            try {
                val bmp = decodeThreadImageUncached(snapshot)
                if (bmp != null) {
                    threadImageCache.put(key, bmp)
                    if (screen == "chat") scheduleChatRender()
                } else {
                    // Attach-fix lane (2026-11-26): a finished
                    // warm with no bitmap is a KNOWN failure,
                    // not an eternal "not yet" — record it and
                    // re-render once so the fallback chip can
                    // say so honestly (addUndecodableNote).
                    threadImageFailed.add(key)
                    if (screen == "chat") scheduleChatRender()
                }
            } catch (e: Exception) {
            } finally {
                threadImageWarming.remove(key)
            }
        }.start()
    }

    /** Attach-fix lane (2026-11-26): under a picture record's
     *  fallback chip, the honest line for a picture whose
     *  decode has failed on this phone — the file itself is
     *  kept whole in the attachments store; only its in-chat
     *  picture could not be opened. A picture still warming
     *  (no failure recorded) gets no line: its chip is the
     *  standing temporary form and the picture replaces it. */
    private fun addUndecodableNote(wrap: LinearLayout, att: JSONObject) {
        val key = threadImageKey(att)
        if (key.isEmpty() || !threadImageFailed.contains(key)) return
        val note = NovaUi.text(this, "This picture couldn't be opened on this phone — the file itself is kept.", 11.5f, theme.muted)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(this, 4)
        wrap.addView(note, lp)
    }

    /** vc109: a generated picture's bitmap, by its record:
     *  the MediaStore URI in `dl.uri` is the home of record
     *  and is tried first; the attachments-store copy
     *  (`attachId`, read via NovaAttach.readStoredBytes with
     *  its default store dir) is the fallback source. The
     *  receipt shape's `id` is tolerated as the same store
     *  id under its older name. Null when neither source
     *  decodes — the caller then falls back to the chip.
     *  Defect-fix lane (defect 3, Stage A): the cache is
     *  consulted first; a miss decodes through
     *  [decodeThreadImageUncached] and is stored. Callers on
     *  the render path that cannot wait use [warmThreadImage]
     *  instead (imageAttachmentView). */
    private fun decodeThreadImage(att: JSONObject): android.graphics.Bitmap? {
        val key = threadImageKey(att)
        if (key.isNotEmpty()) {
            threadImageCache.get(key)?.let { return it }
        }
        val bmp = decodeThreadImageUncached(att)
        if (bmp != null && key.isNotEmpty()) threadImageCache.put(key, bmp)
        return bmp
    }

    private fun decodeThreadImageUncached(att: JSONObject): android.graphics.Bitmap? {
        val dlUriText = att.optJSONObject("dl")?.optString("uri", "") ?: ""
        if (dlUriText.isNotEmpty()) {
            val uri = try { Uri.parse(dlUriText) } catch (e: Exception) { null }
            if (uri != null) {
                val bmp = decodeThreadImageUri(uri)
                if (bmp != null) return bmp
            }
        }
        val attachId = att.optString("attachId", "").ifEmpty { att.optString("id", "") }
        if (attachId.isNotEmpty()) {
            val bytes = try { NovaAttach.readStoredBytes(attachId) } catch (e: Exception) { null }
            if (bytes != null) {
                val bmp = decodeThreadImageBytes(bytes)
                if (bmp != null) return bmp
            }
        }
        return null
    }

    /** Appearance build (per-message picture, placement of
     *  record 2026-11-24 13:49 EST): THE CIRCLE beside his
     *  message — one spot, one rule. When THIS message
     *  carries a picture (NovaAttach.imageRecordsOf), the
     *  first picture stands in the circle, centre-cropped
     *  and circle-masked, in the letter's place; a tap
     *  enlarges it (enlargeThreadImage). When the message
     *  carries no picture, the circle holds his standing
     *  icon (NovaUserIcon: his photo icon, else his initial
     *  on his colour). Decode discipline is the thread
     *  pictures' own (defect 3, Stage A): the render path
     *  reads the cache; a miss warms off-thread and this
     *  render shows his standing icon — the picture takes
     *  the circle on the warm's render, never a broken
     *  placeholder. */
    private fun hisMessageCircle(acct: JSONObject, att: JSONObject?, sizeDp: Int): View {
        val rec = att?.let { NovaAttach.imageRecordsOf(it).firstOrNull() }
        if (rec != null) {
            val key = threadImageKey(rec)
            val bmp = if (key.isNotEmpty()) threadImageCache.get(key) else decodeThreadImage(rec)
            if (bmp != null) {
                val crop = NovaUserIconLogic.centerCrop(bmp.width, bmp.height)
                val squared = if (crop[2] > 0 && (crop[0] > 0 || crop[1] > 0)) {
                    android.graphics.Bitmap.createBitmap(bmp, crop[0], crop[1], crop[2], crop[2])
                } else {
                    bmp
                }
                val iv = android.widget.ImageView(this)
                iv.setImageBitmap(NovaUserIcon.circleBitmap(squared))
                iv.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                iv.contentDescription = rec.optString("name", "picture")
                iv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(this, sizeDp), NovaUi.dp(this, sizeDp))
                iv.setOnClickListener { enlargeThreadImage(rec) }
                return iv
            }
            warmThreadImage(rec)
        }
        return NovaUserIcon.iconView(this, acct, sizeDp)
    }

    /** Tap-to-enlarge for a message's picture: the record's
     *  MediaStore home opens in the system viewer when it
     *  has one (imageAttachmentView's road); a store-only
     *  picture enlarges in a full-screen dialog over the
     *  chat — the decoded bitmap, tap anywhere to close.
     *  Nothing is faked: an undecodable picture is a dead
     *  tap, never a placeholder. */
    private fun enlargeThreadImage(att: JSONObject) {
        val dlUriText = att.optJSONObject("dl")?.optString("uri", "") ?: ""
        if (dlUriText.isNotEmpty()) {
            try {
                val view = Intent(Intent.ACTION_VIEW)
                view.setDataAndType(Uri.parse(dlUriText), att.optString("mime", "image/png"))
                view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(view)
                return
            } catch (e: Exception) {
                // Fall through to the in-app enlargement.
            }
        }
        val bmp = decodeThreadImage(att) ?: return
        val dlg = android.app.Dialog(this)
        val iv = android.widget.ImageView(this)
        iv.setImageBitmap(bmp)
        iv.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        iv.setBackgroundColor(NovaTheme.imageViewerGround)
        iv.contentDescription = att.optString("name", "picture")
        iv.setOnClickListener { dlg.dismiss() }
        dlg.setContentView(iv)
        try {
            dlg.window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        } catch (e: Exception) {
        }
        dlg.show()
    }

    /** vc109: the in-thread form of an image attachment —
     *  the picture itself (match-parent wide in the message
     *  wrap, height following the bitmap's aspect via
     *  adjustViewBounds, capped at 520dp), a caption under
     *  it in artifactChip's text style (name bold 13.5sp in
     *  chatInk, size 11.5sp muted when present), a tap that
     *  opens the MediaStore URI in the system viewer, and a
     *  Share pill in saveFileButton's style that sends the
     *  same URI. Returns null when the picture cannot be
     *  decoded from either source, so the caller falls back
     *  to artifactChip — never a broken-image placeholder.
     *  Tap and Share exist only when the record carries its
     *  MediaStore URI; a store-only decode shows the picture
     *  and caption with no faked action. */
    private fun imageAttachmentView(att: JSONObject): View? {
        // Defect-fix lane (defect 3, Stage A): the render path
        // never decodes — cache hit renders the picture; a miss
        // warms it off-thread and falls back to the chip for
        // this render (the picture replaces it on the warm's
        // render, once, and stays).
        val key = threadImageKey(att)
        val bmp = if (key.isNotEmpty()) threadImageCache.get(key) else decodeThreadImage(att)
        if (bmp == null) {
            warmThreadImage(att)
            return null
        }
        val mime = att.optString("mime", "image/png")
        val dl = att.optJSONObject("dl")
        val dlUriText = dl?.optString("uri", "") ?: ""
        val mediaUri = if (dlUriText.isNotEmpty()) {
            try { Uri.parse(dlUriText) } catch (e: Exception) { null }
        } else {
            null
        }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        // Keep uploaded pictures and their labels centered in the chat column.
        box.gravity = Gravity.CENTER_HORIZONTAL
        val iv = android.widget.ImageView(this)
        iv.setImageBitmap(bmp)
        iv.adjustViewBounds = true
        iv.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        iv.setMaxHeight(NovaUi.dp(this, 520))
        iv.contentDescription = att.optString("name", "file")
        if (mediaUri != null) {
            iv.setOnClickListener {
                try {
                    val view = Intent(Intent.ACTION_VIEW)
                    view.setDataAndType(mediaUri, mime)
                    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(view)
                } catch (e: Exception) {
                    // No viewer on this phone is a dead tap,
                    // not a crash — nothing is faked.
                }
            }
        }
        val ivLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        box.addView(iv, ivLp)
        val capLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        capLp.topMargin = NovaUi.dp(this, 4)
        box.addView(NovaUi.text(this, att.optString("name", "file"), 13.5f, NovaTheme.chatInk(), bold = true), capLp)
        val sizeBytes = when {
            att.has("size") -> att.optLong("size", 0)
            dl != null && dl.has("bytes") -> dl.optLong("bytes", 0)
            else -> -1L
        }
        if (sizeBytes >= 0) {
            box.addView(NovaUi.text(this, "$sizeBytes bytes", 11.5f, theme.muted))
        }
        if (mediaUri != null) {
            val share = NovaUi.text(this, "Share", 12f, theme.muted)
            share.background = borderedPillDrawable()
            share.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 3), NovaUi.dp(this, 10), NovaUi.dp(this, 4))
            share.gravity = Gravity.CENTER
            share.setOnClickListener {
                try {
                    val send = Intent(Intent.ACTION_SEND)
                    send.type = mime
                    send.putExtra(Intent.EXTRA_STREAM, mediaUri)
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(Intent.createChooser(send, "Share picture"))
                } catch (e: Exception) {
                    // A share that cannot start is a dead tap,
                    // not a crash — nothing is faked.
                }
            }
            val shareLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            shareLp.topMargin = NovaUi.dp(this, 6)
            box.addView(share, shareLp)
        }
        val boxLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        boxLp.topMargin = NovaUi.dp(this, 6)
        box.layoutParams = boxLp
        return box
    }

    /**
     * vc73 AMENDMENT 8 (owner order 2026-11-18 04:44 EST —
     * supersedes DP-1's no-bubbles form for user/nova rows):
     * the Standard Look bubble treatment. HIS rows: a filled
     * deep-teal bubble (NovaUi.bubbleMe — 10dp corners, one
     * 3dp corner at bottom-right, no tail), END-aligned, ink
     * hisInk #FFFFFF. HER rows: a bordered bubble
     * (NovaUi.bubbleNova — bubble-nova fill, 1px line border,
     * 10dp corners, one 3dp corner at bottom-left),
     * START-aligned, ink chatInk. Both 16sp at 1.5 line
     * height. Attachments, voice notes and file records ride
     * INSIDE the row as inline cards (panelCard fill).
     * vc75 REVIVAL (owner orders 2026-11-18 07:44–07:53 EST —
     * supersedes the DP-9/DP-10 line that stood here, "Stored
     * step episodes do not render in-thread", and vc73
     * Amendment 9's deletion of the under-text work strip):
     * a her-message's recorded "episodes" now render INSIDE
     * her message, above her bubble — her episodes in the
     * order they happened (vc88: thinking episodes and steps
     * interleaved, each at its own position), her closing
     * words (the bubble) last —
     * through NovaStepsView.episodesView (W2's revival). The
     * work panel stays deleted; this is the thread itself,
     * not a door into any panel.
     * OWNER RIDER 2 (2026-11-22, the tab build's freeze)
     * supersedes the revival: her recorded episodes no longer
     * render inside her message — they stay on the message's
     * record as her internal record, and her message renders
     * as her words alone (the bubble). The chat holds his
     * words and her answers, nothing else.
     */
    /** vc217 §FACE-PACKAGE item 1: the thread's content
     *  width for the bubble cap — the live list's width
     *  inside its side padding once it stands; before it
     *  does, the display width less the list's standing
     *  14dp side padding. */
    private fun chatThreadWidthPx(): Int {
        val rv = chatRecycler
        if (rv != null && rv.width > 0) return rv.width - rv.paddingLeft - rv.paddingRight
        return resources.displayMetrics.widthPixels - NovaUi.dp(this, 28)
    }

    private fun messageView(m: JSONObject): View {
        val kind = m.optString("kind", "nova")
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        // UI C-4, corrected (vc93 A2-13): the inter-block gap is
        // 16dp — 8dp above + 8dp below each message block.
        // vc206 (Section D): the gap rides his message-spacing
        // pick (NovaSettingsLook.messageGapDp; "regular" = 8dp,
        // today's exact measure, the default).
        val msgGap = NovaSettingsLook.messageGapDp()
        wrap.setPadding(0, NovaUi.dp(this, msgGap), 0, NovaUi.dp(this, msgGap))
        // vc217 §FACE-PACKAGE (items 1 + 4): the bubble
        // discipline for this row's build — the width cap
        // (NovaChatListModel.BUBBLE_MAX_FRACTION of the
        // thread's content width, so a long bubble keeps a
        // standing far-side margin; short messages hug
        // their words as before) and his Message bubbles
        // ON/OFF pick, both read live at build time (the
        // pick re-renders the open thread on return, like
        // every Appearance pick).
        // vc223 §BUBBLES-SPLIT: each side reads its OWN
        // switch live (hisBubblesShown / herBubblesShown —
        // the split seams, migrated from the one switch's
        // last value), so his row and her row can stand in
        // different forms in the same thread.
        val hisBubblesShown = NovaSettingsLook.hisBubblesShown()
        val bubbleCap = NovaChatListModel.bubbleMaxWidthPx(chatThreadWidthPx())
        when {
            kind == "user" -> {
                val replyTo = m.optString("replyTo", "")
                if (replyTo.isNotEmpty()) {
                    val q = NovaUi.text(this, "↩ $replyTo", 12.5f, theme.muted)
                    q.setPadding(0, 0, 0, NovaUi.dp(this, 4))
                    wrap.addView(q)
                }
                // Appearance build (owner orders 2026-11-24
                // 13:41 + the 13:46 clarification: "the
                // different colors I can choose for my
                // messages, it doesn't work"): HIS messages
                // wear HIS colour and carry HIS icon, both
                // read from the signed-in account's record —
                // the same stored pick the account tiles
                // read (one value: creation pick, Appearance
                // pick, account circle, message icon and
                // message bubble all read it; before this
                // build the chat face never read it at all
                // and the bubble always wore the neutral
                // hisBubble token). The ink on his colour is
                // NovaUserIconLogic.inkOn — the readable one
                // of white / dark ink for that colour. No
                // signed-in account (the gate makes that
                // unreachable here) → the standing neutral
                // bubble and ink, exactly as before.
                val hisAcct = NovaAccounts.sessionAccount()
                val hisFill = hisAcct?.let { NovaLoginLogic.avatarColorOf(it) }
                // Per-message picture (owner order 2026-11-24
                // 13:47 EST, placement corrected 13:49 EST:
                // "No — it goes where the H at"): the message's
                // own attachment is read ONCE here — when the
                // message carries a picture, THAT picture
                // stands in the icon circle beside the message
                // (see hisMessageCircle), in the letter's
                // place; the chips block further down reads
                // the same object, unchanged.
                val att = m.optJSONObject("attachment")
                // Message colours (owner orders 2026-11-26
                // 06:43–06:44 EST): his words wear his FONT
                // pick exactly when one stands on the record
                // (NovaBubbleColourLogic.hisInk — his hand
                // wins); with no font pick the shipped read
                // below stands untouched — inkOn over his
                // colour, or the neutral hisInk with no
                // account.
                val hisBody = selectableBody(
                    m.optString("text"), 16f,
                    NovaBubbleColourLogic.hisInk(hisAcct, if (hisFill != null) NovaUserIconLogic.inkOn(hisFill) else NovaTheme.hisInk()),
                    1.5f
                )
                val fullUserText = m.optString("text")
                val messageFoldKey = m.optString("id").ifEmpty { "user-${fullUserText.hashCode()}" }
                val longUserMessage = fullUserText.length > 1200 || fullUserText.count { it == '\n' } >= 12
                val userMessageExpanded = expandedUserMessages.contains(messageFoldKey)
                if (longUserMessage && !userMessageExpanded) {
                    hisBody.maxLines = 10
                    hisBody.ellipsize = android.text.TextUtils.TruncateAt.END
                }
                // vc217 §FACE-PACKAGE (items 1 + 4): the
                // width cap rides in both forms; bubbles OFF
                // (his Appearance pick) takes the background
                // and the padding box out — his words stand
                // as plain text on the chat ground.
                if (bubbleCap > 0) hisBody.maxWidth = bubbleCap
                if (hisBubblesShown) {
                    hisBody.background = if (hisFill != null) NovaUi.bubbleMe(this, hisFill) else NovaUi.bubbleMe(this)
                    hisBody.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 9), NovaUi.dp(this, 12), NovaUi.dp(this, 9))
                } else {
                    hisBody.setPadding(0, 0, 0, 0)
                }
                // THE CIRCLE beside HIS messages — one spot,
                // one rule (owner, 2026-11-24 13:49 EST: the
                // picture "goes where the H at"): the circle
                // holds HIS IMAGE — this message's own picture
                // when the message carries one; else his photo
                // icon when he has set one; else his initial on
                // his colour. Never a letter plus a floating
                // thumbnail. The bubble rides a row so the
                // circle can stand at its side; the row is
                // END-aligned exactly as the bubble was, and
                // the stamp/edited/actions rows below are
                // untouched.
                if (hisAcct != null) {
                    val hisRow = LinearLayout(this)
                    hisRow.orientation = LinearLayout.HORIZONTAL
                    hisRow.gravity = Gravity.END or Gravity.TOP
                    // Episode 34 (2026-11-26): the body rides
                    // inside a bound, not straight in the row.
                    // A horizontal row measures its children in
                    // add order against a running total, so a
                    // body added first as WRAP_CONTENT was
                    // capped only by the row's FULL width; with
                    // the circle's 36dp standing after it, the
                    // row's content overflowed and END-gravity
                    // layout pushed the body's left edge 36dp
                    // past the row's edge, where the item
                    // clipped the first characters of every
                    // line (his text stands 12dp inside the
                    // body: 24dp a line lost). The bound is
                    // measured at exactly the row's remaining
                    // space (0dp + weight 1f), so the body wraps
                    // inside its bubble at any length; a short
                    // message still hugs its text, END-anchored
                    // beside the circle. NovaHisRow carries the
                    // arithmetic; Episode34Fixture pins it.
                    val hisBound = LinearLayout(this)
                    hisBound.orientation = LinearLayout.HORIZONTAL
                    hisBound.gravity = Gravity.END
                    hisBound.addView(hisBody, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    hisRow.addView(hisBound, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val iconLp = LinearLayout.LayoutParams(NovaUi.dp(this, NovaHisRow.CIRCLE_DP), NovaUi.dp(this, NovaHisRow.CIRCLE_DP))
                    iconLp.leftMargin = NovaUi.dp(this, NovaHisRow.CIRCLE_MARGIN_DP)
                    hisRow.addView(hisMessageCircle(hisAcct, att, NovaHisRow.CIRCLE_DP), iconLp)
                    val rowLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    val hisNameTxt = hisAcct.optString("name").trim()
                    if (hisNameTxt.isNotEmpty()) {
                        val nameRow = LinearLayout(this)
                        nameRow.gravity = Gravity.END
                        val nm = NovaUi.text(this, hisNameTxt, 12f, theme.muted, bold = true)
                        nm.setPadding(0, 0, NovaUi.dp(this, 4), NovaUi.dp(this, 3))
                        nameRow.addView(nm)
                        wrap.addView(nameRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    }
                    wrap.addView(hisRow, rowLp)
                } else {
                    val hisLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    hisLp.gravity = Gravity.END
                    val youRow = LinearLayout(this)
                    youRow.gravity = Gravity.END
                    val youNm = NovaUi.text(this, "You", 12f, theme.muted, bold = true)
                    youNm.setPadding(0, 0, NovaUi.dp(this, 4), NovaUi.dp(this, 3))
                    youRow.addView(youNm)
                    wrap.addView(youRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    wrap.addView(hisBody, hisLp)
                }
                if (longUserMessage) {
                    val fold = NovaUi.text(this, if (userMessageExpanded) "Show less" else "Show more",
                        12.5f, NovaTheme.logoLabel(), bold = true)
                    fold.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 5), NovaUi.dp(this, 8), NovaUi.dp(this, 4))
                    val foldLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    foldLp.gravity = Gravity.END
                    wrap.addView(fold, foldLp)
                    fold.setOnClickListener {
                        if (userMessageExpanded) expandedUserMessages.remove(messageFoldKey)
                        else expandedUserMessages.add(messageFoldKey)
                        renderChatNow()
                    }
                }
                addStampRow(wrap, m, endAligned = true)
                addEditedRow(wrap, m, endAligned = true)
                val reaction = m.optString("reaction", "")
                if (reaction.isNotEmpty()) {
                    // K-3a placement, kept: the badge is its
                    // own row BELOW his message, END-aligned;
                    // his own reaction wears the mine colours.
                    val badgeLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    badgeLp.gravity = Gravity.END
                    badgeLp.topMargin = NovaUi.dp(this, 3)
                    wrap.addView(reactionBadge(reaction, mine = true), badgeLp)
                }
                if (att != null) {
                    // Attach-fix lane (2026-11-26) — ROOT CAUSE
                    // of "attached pics show as file cards": this
                    // branch rendered artifactChip for EVERY
                    // record, image or not; the picture road
                    // (imageAttachmentView) was wired only into
                    // HER messages' branch below. A picture he
                    // sends now renders as the picture itself —
                    // the same view, the same cache/warm road —
                    // with the chip as its standing fallback
                    // while the picture warms, and the honest
                    // note under the chip when the picture
                    // genuinely cannot be opened. Non-image
                    // records keep the chip exactly as before.
                    if (att.optString("mime").startsWith("image/")) {
                        val pic = imageAttachmentView(att)
                        if (pic != null) {
                            wrap.addView(pic)
                        } else if (att.optString("name").isNotEmpty()) {
                            wrap.addView(artifactChip(att))
                            addUndecodableNote(wrap, att)
                        }
                    } else if (att.optString("name").isNotEmpty()) {
                        wrap.addView(artifactChip(att))
                    }
                    val files = att.optJSONArray("files")
                    if (files != null) {
                        for (fi in 0 until files.length()) {
                            val f = files.optJSONObject(fi) ?: continue
                            if (f.optString("mime").startsWith("image/")) {
                                val pic = imageAttachmentView(f)
                                if (pic != null) {
                                    wrap.addView(pic)
                                } else if (f.optString("name").isNotEmpty()) {
                                    wrap.addView(artifactChip(f))
                                    addUndecodableNote(wrap, f)
                                }
                            } else if (f.optString("name").isNotEmpty()) {
                                wrap.addView(artifactChip(f))
                            }
                        }
                    }
                    if (NovaAttach.handles(att)) wrap.addView(saveFileButton(att))
                }
                // Defect-fix lane (defect 1, 2026-11-22): HIS
                // messages carry the same actions row as hers —
                // Copy / Share / Reply / Delete, end-aligned
                // under his bubble (NovaChat.showsMessageActions
                // is the gate, widened by this lane).
                if (NovaChat.showsMessageActions(kind)) addMessageActionsRow(wrap, m, endAligned = true)
                val voiceId = m.optString("voiceNoteId", "")
                if (voiceId.isNotEmpty()) {
                    val secs = m.optLong("voiceDurationMs") / 1000
                    val play = NovaUi.text(this, "▶ Voice note (${secs}s)", 12f, theme.muted)
                    play.background = borderedPillDrawable()
                    play.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 3), NovaUi.dp(this, 10), NovaUi.dp(this, 4))
                    play.gravity = Gravity.CENTER
                    play.setOnClickListener { playVoiceNote(voiceId) }
                    val plp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    plp.topMargin = NovaUi.dp(this, 6)
                    wrap.addView(play, plp)
                }
            }
            kind == NovaCheckpointRestore.KIND -> {
                // vc206 (Section F, owner's word 2026-11-30
                // 06:54 EST): the checkpoint strip — NOT a
                // bubble. A full-width band ACROSS THE WHOLE
                // CHAT (MATCH_PARENT, edge to edge of the
                // message flow) in GREY, standing apart from
                // her bubbles and his: an event marker in the
                // thread. No stamp row, no actions row, no
                // avatar — it is nobody's message. The form
                // (fill, ink, measure) is NovaCheckpointRestore's
                // one spec.
                val strip = LinearLayout(this)
                strip.orientation = LinearLayout.HORIZONTAL
                strip.gravity = Gravity.CENTER
                strip.background = NovaUi.rounded(
                    NovaCheckpointRestore.stripFill(NovaTheme.dark), 0, this
                )
                strip.setPadding(
                    NovaUi.dp(this, 12), NovaUi.dp(this, NovaCheckpointRestore.STRIP_PAD_V_DP),
                    NovaUi.dp(this, 12), NovaUi.dp(this, NovaCheckpointRestore.STRIP_PAD_V_DP)
                )
                val stripText = NovaUi.text(
                    this, m.optString("text"),
                    NovaCheckpointRestore.STRIP_TEXT_SP,
                    NovaCheckpointRestore.stripInk(NovaTheme.dark), bold = true
                )
                stripText.gravity = Gravity.CENTER
                strip.addView(stripText)
                wrap.addView(
                    strip,
                    LinearLayout.LayoutParams(
                        NovaCheckpointRestore.STRIP_WIDTH,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            kind == "note" -> {
                // vc216 §STEPS-INFORMATION: the render gate —
                // the body forms from displayTextFor's first
                // element, so unsplit markup never prints.
                val noteText = NovaChat.displayTextFor(m.optString("text")).first
                // Owner order 2026-12-13 (build 206): the automatic
                // "MCP / phone link live again" line no longer posts
                // under messages — link state reads CONNECTED /
                // NOT CONNECTED on the terminal pill instead.
                val autoLiveLine = noteText.lowercase().let {
                    it.contains("again") && it.contains("live") &&
                        (it.contains("mcp") || it.contains("phone link"))
                }
                if (!autoLiveLine) {
                // CHAT RENDER (2026-11-22): a note's text goes
                // through the linkified body path — before
                // this, a URL in a note (one-off work notes
                // and door notes ride this kind) rendered
                // uncoloured AND untappable, the one chat
                // surface with no links at all. The literal
                // (not marked-up) branch keeps the note's own
                // words exact; only its links change.
                val note = selectableBody(noteText, 12.5f, theme.muted)
                // Short notes centre; long ones read left-aligned.
                note.gravity = if (noteText.length > 300) Gravity.START else Gravity.CENTER
                // vc93 A2-13: a CENTRED note gets MATCH_PARENT
                // width — with wrap-content width the view hugged
                // the left edge and its centre gravity centred
                // the text only inside its own text-width box, so
                // short notes read left-aligned, not centred.
                val noteLp = LinearLayout.LayoutParams(
                    if (noteText.length > 300) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                wrap.addView(note, noteLp)
                val noteReaction = m.optString("reaction", "")
                if (noteReaction.isNotEmpty()) {
                    val nLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    nLp.gravity = Gravity.START
                    nLp.topMargin = NovaUi.dp(this, 3)
                    wrap.addView(reactionBadge(noteReaction), nLp)
                }
                // vc75 (owner orders 2026-11-18 07:44–07:53 EST):
                // a one-off work note carries a steps-only
                // "steps" snapshot (downloads and other
                // outside-a-turn actions — NovaChat attaches it
                // via takeLocalSnapshot / idleStepSnapshot).
                // OWNER RIDER 2 (2026-11-22, the tab build's
                // freeze): the snapshot stays on the note's
                // record as her internal record — it no longer
                // RENDERS under the note; the chat holds his
                // words and her answers, nothing else.
                if (!NovaCardRegistry.ownsDecisionRider(m) && sheetActionFor(m) == null && !decisionActionCompleted(m)) addOptionsRow(wrap, m)
                // vc83 item 2: a calendar card rides a note
                // message (NovaCalendarDoor.postCard) — the
                // card renders under the note's words.
                val noteCal = m.optJSONObject("calendarCard")
                if (noteCal != null) wrap.addView(styledCard("calendar", NovaCalendarCard.calendarCard(this, noteCal)))
                // vc87 piece 12: a job card rides a note message
                // (NovaJobCardDoor via NovaChat.localRoute) — the
                // card renders under the note's words.
                val noteJob = m.optJSONObject("jobCard")
                if (noteJob != null) wrap.addView(styledCard("job", NovaJobCardView.jobCard(this, noteJob)))
                // vc235 (build 143) §LIVE-DISPLAY: the live
                // phone display card rides a note the same way
                // (NovaLiveDisplayCard.postCard) — the card is
                // the display's control surface in the thread.
                val noteLiveDisplay = m.optJSONObject(NovaLiveDisplayCard.RIDER_KEY)
                if (noteLiveDisplay != null) wrap.addView(styledCard("livedisplay", NovaLiveDisplayCard.view(this, noteLiveDisplay)))
                // vc129: a book card rides a note the same
                // way — a reference rider, rendered live
                // from the store at view time (design §3.2).
                val noteBook = m.optJSONObject("bookCard")
                if (noteBook != null) wrap.addView(styledCard("book", NovaBookCard.cardView(this, noteBook)))
                // vc129: a book FLOW card rides a note the
                // same way (NovaBookFlow.postFlowCard and the
                // door's batched suggestion card both post as
                // notes carrying the bookFlowCard rider) —
                // rendered live by the flow's own renderer.
                val noteBookFlow = m.optJSONObject(NovaBookFlow.RIDER_KEY)
                if (noteBookFlow != null) wrap.addView(styledCard("book-flow", NovaBookFlow.cardView(this, noteBookFlow)))
                // vc118-B (Track C0): the generic connector
                // setup card rides a note the same way
                // (NovaConnectorCard.postCard).
                val noteConnector = m.optJSONObject("connectorCard")
                if (noteConnector != null) wrap.addView(styledCard("connector", NovaConnectorCard.cardView(this, noteConnector)))
                // Defect-fix lane (defect 1, 2026-11-22): the
                // delivery riders ride NOTES (the settle seam
                // posts them there) — the HTML preview card and
                // the install card render under the note.
                val noteHtml = m.optJSONObject("htmlCard")
                if (noteHtml != null) wrap.addView(styledCard("preview", NovaHtmlCard.htmlCardView(this, m)))
                val noteInstall = m.optJSONObject("installCard")
                if (noteInstall != null) wrap.addView(styledCard("install", NovaCards.installCard(this, noteInstall, m.optJSONObject("deliver"))))
                // Build 33 leg C §EVERY-CARD: the unified card
                // rider {kind, payload} — one call into the
                // registry, which renders it or returns null.
                val noteUni = m.optJSONObject("card")
                if (noteUni != null && sheetActionFor(m) == null && !decisionActionCompleted(m)) {
                    val cv = NovaCardRegistry.render(this, noteUni.optString("kind", ""), noteUni.optJSONObject("payload") ?: JSONObject(), m)
                    if (cv != null) wrap.addView(cv)
                }
                }
            }
            kind == "sister" -> {
                // SPEAKER MARK (Level 5 Lane F, owner law
                // 2026-11-29 09:20–09:22 EST): Sister's
                // messages are the ONLY messages on this
                // face that carry a name — hers, standing
                // above her bubble in the small muted face.
                // Nova's own messages (the else branch
                // below) carry NO name tag, ever; his carry
                // his icon, not a name. The bubble wears
                // her side's standing form. BUILD 31
                // §PC-MESSAGE-OUT: the conversation's
                // surface is removed whole (the menu door,
                // the panel, the /sister door, the thread
                // machinery) — this branch stands ONLY to
                // render records already in his chats under
                // their own name; nothing new can arrive
                // under this kind.
                val sisTag = NovaUi.text(this, "Sister", 12f, if (NovaTheme.dark) android.graphics.Color.rgb(196, 181, 253) else android.graphics.Color.rgb(124, 58, 237), bold = true)
                sisTag.setPadding(NovaUi.dp(this, 4), 0, 0, NovaUi.dp(this, 3))
                wrap.addView(sisTag)
                val sisBody = selectableBody(NovaChat.displayTextFor(m.optString("text")).first, 16f, if (NovaTheme.dark) android.graphics.Color.rgb(196, 181, 253) else android.graphics.Color.rgb(76, 29, 149), 1.5f, markedUp = true)
                sisBody.setOnLongClickListener {
                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Nova message", NovaChat.displayTextFor(m.optString("text")).first))
                    android.widget.Toast.makeText(this, "Copied her message", android.widget.Toast.LENGTH_SHORT).show()
                    true
                }
                sisBody.background = NovaUi.bubbleNova(this, if (NovaTheme.dark) android.graphics.Color.rgb(46, 32, 84) else android.graphics.Color.rgb(237, 233, 254))
                sisBody.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 9), NovaUi.dp(this, 12), NovaUi.dp(this, 9))
                val sisLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                sisLp.gravity = Gravity.START
                wrap.addView(sisBody, sisLp)
                // Sister messages pass through the same structured
                // options parser as Nova's messages. Render each card
                // once beneath the bubble; the render gate has already
                // removed its markup from the displayed words.
                addOptionsRow(wrap, m)
                // HTML delivery/preview cards also belong to this
                // assistant-message branch when a sister reply carries
                // a page or diagram.
                NovaHtmlCard.riderFor(m)?.let { wrap.addView(NovaHtmlCard.htmlCardView(this, m)) }
                addStampRow(wrap, m, endAligned = false)
            }
            else -> {
                // OWNER RIDER 2 (2026-11-22, the tab build's
                // freeze): her recorded episodes ("episodes",
                // or a steps-only "steps" record from a one-off
                // door) stay ON the message's record as her
                // internal record — they no longer render
                // inside her message. Her answer below is an
                // ordinary message; the chat holds his words
                // and her answers, nothing else. (The vc75 /
                // vc88 rendering that stood here — episodes in
                // the order they happened, above her closing
                // words — is removed entire by his order.)
                // vc88 CHANGE 23(i): her settled message renders
                // its markup (markedUp = true — the NovaMark
                // branch of selectableBody); his branch above
                // keeps the literal path.
                // vc88 CHANGE 26: while this message is the
                // reveal target, the body is its reveal prefix
                // (NovaChat.revealDisplayText — the full text
                // for every other message, and for this one
                // once the reveal completes), rendered through
                // the SAME NovaMark branch, so the typing-in
                // text is marked up exactly like the settled
                // whole.
                // Defect-fix lane (defect 1, 2026-11-22; IMPL-1
                // §D3): a SETTLED (non-reveal) message's fenced
                // blocks leave the bubble — the bubble shows the
                // text with the blocks elided, and each block
                // renders as its own codeBlockView under the
                // bubble (an html block whose preview card rides
                // this message is elided and not re-rendered as
                // code). The reveal target keeps the single-body
                // path exactly — streaming safety.
                // vc216 §STEPS-INFORMATION: the render gate —
                // her body forms from displayTextFor's first
                // element (the reveal target's stored text is
                // the gate-cleaned body too, since the split
                // already ran at the append door for live
                // turns; the gate is what cleans OLD records).
                val herFullText = NovaChat.displayTextFor(m.optString("text")).first
                val isRevealMsg = NovaChat.isRevealTarget(m.optString("id"))
                val herHtmlRider = m.optJSONObject("htmlCard")
                val rawHerText = when {
                    isRevealMsg -> NovaCodeDisplayPolicy.streamingText(
                        NovaChat.revealDisplayText(m.optString("id"), herFullText)
                    )
                    else -> NovaCodeDisplayPolicy.visibleText(herFullText)
                }
                val herText = if (!isRevealMsg && rawHerText.isBlank() && herFullText.isNotBlank()) {
                    "Content delivered as a file or card — hidden from chat."
                } else rawHerText
                // Message colours (owner orders 2026-11-26
                // 06:43–06:44 EST): her bubble wears HIS pick
                // for her side when one stands on his account
                // record — the fill resolved by
                // NovaBubbleColourLogic off the record, the
                // theme's herBubble when none — and her words
                // wear his font pick exactly when one stands,
                // else the readable ink for the fill (inkOn)
                // when a background pick stands, else the
                // standing chatInk. With nothing picked, both
                // resolutions return the shipped values and
                // her face is byte-identical to before.
                val herAcct = NovaAccounts.sessionAccount()
                // Keep the settled bubble on the same appearance-resolved
                // ink as the live stream, so its text does not recolor at
                // the moment the turn settles.
                val herFill = novaMessageFill(herAcct)
                val herInk = novaMessageInk(herAcct, herFill)
                val herBody = selectableBody(herText, 16f, herInk, 1.5f, markedUp = true)
                // Owner order 2026-12-13: long-press her message
                // copies it whole (gate-cleaned plain text) — the
                // tap-and-hold way, with a visible "Copied" toast.
                herBody.setOnLongClickListener {
                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Nova message", herFullText))
                    android.widget.Toast.makeText(this, "Copied her message", android.widget.Toast.LENGTH_SHORT).show()
                    true
                }
                // vc93 A2-3: while this message is the reveal
                // target, register its body view (with its id and
                // full text) as the reveal ticker's in-place
                // update target — the ticker rewrites this view's
                // text as the prefix grows instead of rebuilding
                // the whole thread every 50 ms.
                if (NovaChat.isRevealTarget(m.optString("id"))) {
                    revealTargetView = herBody
                    revealTargetId = m.optString("id")
                    revealTargetText = NovaChat.displayTextFor(m.optString("text")).first
                }
                // vc90 CHANGE 10 (owner order 2026-11-18 21:40
                // EST) rendered her messages with NO bubble.
                // SUPERSEDED by the owner's order 2026-11-21
                // 12:21 EST (vc140 freeze addition A6 — the
                // precedence law: the newest dated order
                // wins): her messages AND any code in them
                // render inside the bubbleNova bubble again
                // (vc73 Amendment 8's form — theme-token fill
                // + 1px line border), START-aligned as his are
                // END-aligned. The bubble wraps the message
                // body ONLY: her episodes (steps) render above
                // it in this same wrap and keep their standing
                // form exactly — no bubble around her steps.
                // THINKING-BOX REMOVAL (owner order
                // 2026-11-27 02:58 EST: "Now take out the
                // thinking box from the chat messages"): the
                // settled thinking record NO LONGER renders
                // above her bubble — her message stands in
                // chat with no thinking box attached. This
                // supersedes the 2026-11-22 17:49 EST
                // reversal that restored the box here. The
                // record itself stands untouched on the
                // message (its episodes, thinking included);
                // only the in-chat rendering is removed.
                val herLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                herLp.gravity = Gravity.START
                // The Cabinet build (owner display ruling,
                // 2026-11-24: "keep the diff but when it
                // finishes it disappears"): the settled face
                // renders her WORDS alone. The diff streamed
                // live inside her bubble while the job ran
                // (the live tail — unchanged); at the finish
                // it leaves the chat face, and the finished
                // answer stands in plain words. The message's
                // liveDiffs rider STAYS on the record — the
                // job's own account keeps the diff whole, and
                // a later ask pulls it from there. (The
                // 2026-11-22 settled-diff render that stood
                // here — body + diffs in one bubble box — is
                // superseded by this ruling.)
                // vc214 amendment §STEPS (owner's governing
                // rule, 2026-12-01 14:32 EST: "It does
                // disappear cuz u have toggle to show live or
                // not"): THE SETTLED RAIL — a her-message
                // carrying its turn's persisted step record
                // ("episodes", or a one-off door's steps-only
                // "steps") renders its rail — the SAME rail
                // that stood live in the tail while the job
                // ran, formed by the same seams from the
                // persisted record — flat in the chat above her
                // closing words, as the job's record in the
                // transcript (the vc75 placement).
                // vc224 §STEPS-STAY (owner's phone report on
                // build 32, 2026-12-03 05:51 EST: "when the
                // message finishes the steps disappear"): the
                // vc214 gate on this rail — it rendered only
                // while the "Show her work live" switch stood
                // ON, and that switch defaults OFF — is
                // REMOVED. The switch governs the LIVE
                // displays exactly as shipped (the live rail
                // item, the working line, the up-top
                // doing-line); the SETTLED rail is not a live
                // display, it is the job's record standing in
                // the chat, and a record does not leave when
                // the message finishes. A her-message carrying
                // its record renders its rail settled, always
                // — every step as it stood at the finish,
                // failures on their own lines, the files pill
                // as it settled, each line still tappable into
                // the Codex sheet. The pacing clock is passed
                // the end of time: the pace governed the
                // lines' landing while the job ran, not their
                // standing as its record.
                // Owner order 2026-12-13 (build 206): no step lines beside her messages — just her name + her words. (Record stays on the message; rendering removed.)
                // vc230 §ONE-LINE-SETTLE-CLEAR (owner's settled
                // words, 2026-12-05 — build 138, device proof
                // against 137): the vc224 settled form above is
                // superseded at the RENDER seam — the call still
                // passes the end of time, but railView's settled
                // formation now stands NO step lines: at the
                // finish every step line clears, her closing
                // words and the files-changed pill are all that
                // stand, and the record this call carries opens
                // only behind the pill's tap
                // (NovaStepsView.railStandingStepLines /
                // RAIL_RECORD_KEY). The record itself — the
                // persisted episodes on her message — is
                // untouched, exactly as vc224 kept it.
                if (herText.isNotBlank() || NovaHtmlEngine.hasPage(herFullText)) {
                    // vc217 §FACE-PACKAGE (items 1 + 4): the
                    // width cap rides in both forms; bubbles
                    // OFF takes the background and the padding
                    // box out — her words stand as plain text
                    // on the chat ground, START-aligned as
                    // before.
                    if (bubbleCap > 0) herBody.maxWidth = bubbleCap
                    herBody.background = null
                    herBody.setPadding(0, 0, 0, 0)
                    val groupSpeaker = m.optString("groupSpeaker", "").trim()
                    val herName = NovaUi.text(
                        this,
                        if (groupSpeaker.isEmpty()) "Nova" else "$groupSpeaker · " + m.optString("groupState", "completed"),
                        12f,
                        if (groupSpeaker.isNotEmpty()) NovaTheme.fromRgb24(NovaGroupChat.colorFor(m.optString("groupSpeakerId", groupSpeaker)))
                        else if (NovaTheme.dark) android.graphics.Color.rgb(196, 181, 253) else android.graphics.Color.rgb(124, 58, 237),
                        bold = true
                    )
                    herName.setPadding(NovaUi.dp(this, 4), 0, 0, NovaUi.dp(this, 3))
                    wrap.addView(herName)
                    wrap.addView(herBody, herLp)
                }
                addStampRow(wrap, m, endAligned = false)
                addEditedRow(wrap, m, endAligned = false)
                // Defect-fix lane (defect 1; IMPL-1 §D3): the
                // elided blocks render under the bubble as their
                // own code cards, and the delivery riders (the
                // HTML preview card, the install card) render
                // with the message that carries them.
                // BUILD 67: the card seam reads the posted
                // rider OR the derived card (an html block in
                // her answer raises the card itself) — either
                // way the html block never renders as a code
                // card under the bubble.
                val showCard = if (isRevealMsg) herHtmlRider else NovaHtmlCard.riderFor(m)
                if (showCard != null) wrap.addView(styledCard("preview", NovaHtmlCard.htmlCardView(this, m)))
                val herInstall = m.optJSONObject("installCard")
                if (herInstall != null) wrap.addView(styledCard("install", NovaCards.installCard(this, herInstall, m.optJSONObject("deliver"))))
                // vc73 Amendment 9: the finished turn's work
                // strip and the thinking-only fold that stood
                // here — both were doors into the work panel
                // (tap to open its replay) — are DELETED with
                // the panel. vc73 Amendment 12: the workTurn
                // record they replayed is removed too — nothing
                // read it once the panel was gone, so its sink
                // and persistence are cut (NovaSteps/NovaChat).
                // vc75 (2026-11-18 07:44–07:53 EST) supersedes
                // the PLACEMENT only, not the panel deletion:
                // the episodes render in-thread ABOVE her bubble
                // at the head of this branch (see above) — the
                // panel stays deleted and nothing here is a door
                // into one.
                val reaction = m.optString("reaction", "")
                if (reaction.isNotEmpty()) {
                    val rLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    rLp.gravity = Gravity.START
                    rLp.topMargin = NovaUi.dp(this, 3)
                    wrap.addView(reactionBadge(reaction), rLp)
                }
                // A fetched file rides her reply (INV-491): the
                // artifact chip is its in-row form now.
                // vc109: an image record (a picture she made —
                // a NovaAttach.fileRecord whose dl.uri is its
                // MediaStore home and whose attachId names its
                // attachments-store copy) renders as the
                // picture itself, not the chip, and the Save
                // leg never appears for an image record: the
                // picture is already saved at its MediaStore
                // home, and NovaAttach.handles refuses such
                // records by design. A picture that cannot be
                // decoded falls back to the chip — never a
                // broken-image placeholder.
                val att = m.optJSONObject("attachment")
                if (att != null) {
                    if (att.optString("mime").startsWith("image/")) {
                        val pic = imageAttachmentView(att)
                        if (pic != null) {
                            wrap.addView(pic)
                        } else if (att.optString("name").isNotEmpty()) {
                            wrap.addView(artifactChip(att))
                            // Attach-fix lane (2026-11-26): the
                            // honest line when her picture's
                            // decode has failed (see
                            // addUndecodableNote).
                            addUndecodableNote(wrap, att)
                        }
                    } else {
                        if (att.optString("name").isNotEmpty()) wrap.addView(artifactChip(att))
                        // Defect-fix lane (defect 1; IMPL-1 §D4):
                        // a VERIFIED deliver receipt replaces the
                        // Save pill — the file is already saved,
                        // and the chip says so from the receipt,
                        // never from a claim. The pill remains
                        // only for URL/download records with no
                        // verified receipt.
                        val deliverReceipt = NovaDeliver.receiptFromJson(
                            m.optJSONObject("deliver") ?: att.optJSONObject("deliver"))
                        if (deliverReceipt != null && deliverReceipt.state == NovaDeliver.State.VERIFIED) {
                            val saved = NovaUi.text(this,
                                "Saved to ${NovaDeliver.storeWord(deliverReceipt.store)} — verified",
                                11.5f, theme.muted)
                            val slp = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            slp.topMargin = NovaUi.dp(this, 4)
                            wrap.addView(saved, slp)
                        } else if (NovaAttach.handles(att) && !att.has("dl")) {
                            wrap.addView(saveFileButton(att))
                        }
                    }
                }
                if (!NovaCardRegistry.ownsDecisionRider(m) && sheetActionFor(m) == null && !decisionActionCompleted(m)) addOptionsRow(wrap, m)
                // vc83 item 2: a calendar card can also ride
                // one of her own messages (the nova_calendar
                // tool's "show" action) — same rider, same
                // renderer.
                val herCal = m.optJSONObject("calendarCard")
                if (herCal != null) wrap.addView(styledCard("calendar", NovaCalendarCard.calendarCard(this, herCal)))
                // vc87 piece 12: a job card can also ride one of
                // her own messages — same rider, same renderer.
                val herJob = m.optJSONObject("jobCard")
                if (herJob != null) wrap.addView(styledCard("job", NovaJobCardView.jobCard(this, herJob)))
                // vc129: a book card can also ride one of
                // her own messages — same rider, same
                // renderer.
                val herBook = m.optJSONObject("bookCard")
                if (herBook != null) wrap.addView(styledCard("book", NovaBookCard.cardView(this, herBook)))
                // vc118-B (Track C0): the generic connector
                // setup card can also ride one of her own
                // messages — same rider, same renderer.
                val herConnector = m.optJSONObject("connectorCard")
                if (herConnector != null) wrap.addView(styledCard("connector", NovaConnectorCard.cardView(this, herConnector)))
                // vc216 §STEPS-INFORMATION (§2.4): the links
                // card rides under her words — the turn's
                // found pages/repos as picture+link rows.
                val herLinks = m.optJSONObject("linksCard")
                if (herLinks != null) wrap.addView(styledCard("research", NovaCards.linksCard(this, herLinks)))
                // Build 33 leg C §EVERY-CARD: the unified card
                // rider {kind, payload} — one call into the
                // registry, which renders it or returns null.
                val herUni = m.optJSONObject("card")
                if (herUni != null && sheetActionFor(m) == null && !decisionActionCompleted(m)) {
                    val cv = NovaCardRegistry.render(this, herUni.optString("kind", ""), herUni.optJSONObject("payload") ?: JSONObject(), m)
                    if (cv != null) wrap.addView(cv)
                }
                // vc235 (build 143) §LIVE-DISPLAY: the live
                // phone display card under her words too — same
                // rider, same renderer as the note seat above.
                val herLiveDisplay = m.optJSONObject(NovaLiveDisplayCard.RIDER_KEY)
                if (herLiveDisplay != null) wrap.addView(styledCard("livedisplay", NovaLiveDisplayCard.view(this, herLiveDisplay)))
                if (NovaChat.showsMessageActions(kind)) addMessageActionsRow(wrap, m)
            }
        }
        return wrap
    }

    /** vc128 (design §3.3): the Edited marker row under a bubble
     *  whose message carries an edits array — the
     *  NovaChatEdit.editedMarker seam decides (bubble kinds with
     *  a non-empty edits array only); the tap opens the history
     *  sheet. His row end-aligns under his bubble; hers starts
     *  under her bare text. */
    /**
     * BUILD 69 (message timestamps, owner order 2026-11-24
     * 06:11 EST): the small quiet stamp line under a message
     * bubble — the message's OWN recorded send time (the
     * record's "ts", read at bind; the stamp a message is
     * born with, identical on every re-render), plain date +
     * 12-hour AM/PM, muted, aligned with its bubble. A record
     * with no stamp shows nothing.
     */
    private fun addStampRow(wrap: LinearLayout, m: JSONObject, endAligned: Boolean) {
        val stamp = NovaChat.messageStampText(m.optLong("ts", 0L))
        if (stamp.isEmpty()) return
        val tv = NovaUi.text(this, stamp, 10.5f, theme.muted)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.gravity = if (endAligned) Gravity.END else Gravity.START
        lp.topMargin = NovaUi.dp(this, 3)
        wrap.addView(tv, lp)
    }

    private fun addEditedRow(wrap: LinearLayout, m: JSONObject, endAligned: Boolean) {
        val marker = NovaChatEdit.editedMarker(m) ?: return
        val tv = NovaUi.text(this, marker, 11.5f, theme.muted)
        tv.setOnClickListener { showEditHistory(m) }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.gravity = if (endAligned) Gravity.END else Gravity.START
        lp.topMargin = NovaUi.dp(this, 3)
        wrap.addView(tv, lp)
    }

    /**
     * vc128 (design §3.3): the edit-history sheet, in the
     * diff-sheet bottom-dialog idiom (NovaStepsView's
     * showBottomDialog shape): the current text, then — folded
     * by default, tap expands — each edit newest-first with its
     * diff in the editor-block style, and the original text at
     * the foot. Everything reads through NovaChatEdit's
     * historyLines seam; the sheet holds no second copy of the
     * record.
     */
    private fun showEditHistory(m: JSONObject) {
        val lines = NovaChatEdit.historyLines(m)
        if (lines.isEmpty()) return
        val editCount = lines.count { it is NovaChatEdit.HistoryLine.Edit }
        val dlg = android.app.Dialog(this)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(this, 18), NovaUi.dp(this, 16), NovaUi.dp(this, 18), NovaUi.dp(this, 22))
        col.background = NovaUi.panelGround(this)
        var expanded = false
        fun rebuild() {
            col.removeAllViews()
            col.addView(NovaUi.text(this, "Edit history", 17f, theme.text, bold = true))
            var pendingDiff = JSONArray()
            fun flushDiff() {
                if (pendingDiff.length() == 0) return
                val block = LinearLayout(this)
                block.orientation = LinearLayout.VERTICAL
                block.background = NovaUi.rounded(NovaTheme.VsCode.EDITOR_BG, 4, this, NovaTheme.VsCode.BORDER)
                block.setPadding(0, NovaUi.dp(this, 8), 0, NovaUi.dp(this, 8))
                for (row in NovaStepsView.editorRows(pendingDiff)) {
                    val lineRow = LinearLayout(this)
                    lineRow.orientation = LinearLayout.HORIZONTAL
                    lineRow.gravity = Gravity.TOP
                    when (row.kind) {
                        "add" -> lineRow.setBackgroundColor(NovaTheme.VsCode.ADD_BG)
                        "del" -> lineRow.setBackgroundColor(NovaTheme.VsCode.DEL_BG)
                    }
                    val numTv = NovaUi.text(this, row.num.toString(), 11.5f, NovaTheme.VsCode.GUTTER)
                    numTv.typeface = android.graphics.Typeface.MONOSPACE
                    numTv.gravity = Gravity.RIGHT
                    lineRow.addView(numTv, LinearLayout.LayoutParams(NovaUi.dp(this, 30), LinearLayout.LayoutParams.WRAP_CONTENT))
                    val sign = when (row.kind) {
                        "add" -> "+ "
                        "del" -> "- "
                        else -> "  "
                    }
                    val ink = when (row.kind) {
                        "add" -> NovaTheme.VsCode.ADD_INK
                        "del" -> NovaTheme.VsCode.DEL_INK
                        else -> NovaTheme.VsCode.MUTED
                    }
                    val codeTv = NovaUi.text(this, sign + row.text, 11.5f, ink)
                    codeTv.typeface = android.graphics.Typeface.MONOSPACE
                    codeTv.setSingleLine(false)
                    val codeLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    codeLp.leftMargin = NovaUi.dp(this, 12)
                    lineRow.addView(codeTv, codeLp)
                    block.addView(lineRow)
                }
                val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                blp.topMargin = NovaUi.dp(this, 6)
                col.addView(block, blp)
                pendingDiff = JSONArray()
            }
            for (line in lines) {
                when (line) {
                    is NovaChatEdit.HistoryLine.Current -> {
                        val head = NovaUi.text(this, "Now", 12f, theme.muted, bold = true)
                        head.setPadding(0, NovaUi.dp(this, 10), 0, 0)
                        col.addView(head)
                        val body = NovaUi.text(this, line.text, 14f, theme.text)
                        body.setSingleLine(false)
                        body.setPadding(0, NovaUi.dp(this, 4), 0, 0)
                        col.addView(body)
                        val toggle = NovaUi.text(
                            this,
                            if (expanded) {
                                "Hide the full history"
                            } else {
                                "See the full history ($editCount ${if (editCount == 1) "edit" else "edits"}) ›"
                            },
                            12.5f, theme.text, bold = true
                        )
                        toggle.setPadding(0, NovaUi.dp(this, 12), 0, NovaUi.dp(this, 4))
                        toggle.setOnClickListener {
                            expanded = !expanded
                            rebuild()
                        }
                        col.addView(toggle)
                    }
                    is NovaChatEdit.HistoryLine.Edit -> {
                        if (!expanded) continue
                        flushDiff()
                        val who = if (line.by == "self-correction") "Her correction" else "Your instruction"
                        val whenText = if (line.ts > 0L) {
                            android.text.format.DateFormat.format("MMM d, h:mm a", java.util.Date(line.ts)).toString()
                        } else {
                            ""
                        }
                        val head = NovaUi.text(
                            this,
                            who + (if (whenText.isNotEmpty()) " · $whenText" else "") + " · +${line.adds} −${line.dels}",
                            12f, theme.muted, bold = true
                        )
                        head.setPadding(0, NovaUi.dp(this, 12), 0, 0)
                        col.addView(head)
                    }
                    is NovaChatEdit.HistoryLine.Diff -> {
                        if (!expanded) continue
                        pendingDiff.put(line.line)
                    }
                    is NovaChatEdit.HistoryLine.Original -> {
                        if (!expanded) continue
                        flushDiff()
                        val head = NovaUi.text(this, "Original", 12f, theme.muted, bold = true)
                        head.setPadding(0, NovaUi.dp(this, 12), 0, 0)
                        col.addView(head)
                        val body = NovaUi.text(this, line.text, 14f, theme.text)
                        body.setSingleLine(false)
                        body.setPadding(0, NovaUi.dp(this, 4), 0, 0)
                        col.addView(body)
                    }
                }
            }
            flushDiff()
        }
        rebuild()
        val scroll = ScrollView(this)
        scroll.addView(col)
        dlg.setContentView(scroll)
        dlg.window?.setGravity(Gravity.BOTTOM)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.window?.attributes?.windowAnimations = android.R.style.Animation_InputMethod
        dlg.show()
    }

    private var voicePlayer: android.media.MediaPlayer? = null

    /** Play a sent voice note from its stored base64 (INV-041 renderer leg). */
    private fun playVoiceNote(id: String) {
        Thread {
            try {
                val b64 = NovaChat.voiceNoteBase64(id)
                if (b64.isEmpty()) {
                    runOnUiThread { NovaChat.surfaceNote("That voice note's audio isn't available.") }
                    return@Thread
                }
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                val f = java.io.File(cacheDir, "vn-play-$id.m4a")
                f.writeBytes(bytes)
                runOnUiThread {
                    try {
                        voicePlayer?.release()
                        val mp = android.media.MediaPlayer()
                        mp.setDataSource(f.absolutePath)
                        mp.setOnCompletionListener { it.release() }
                        mp.prepare()
                        mp.start()
                        voicePlayer = mp
                    } catch (e: Exception) {
                        NovaChat.surfaceNote("Couldn't play that voice note: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { NovaChat.surfaceNote("Couldn't play that voice note: ${e.message}") }
            }
        }.start()
    }

    /** vc75 (owner orders 2026-11-18 07:44–07:53 EST): the ONE
     *  toggle store for thinking-episode body visibility, live
     *  AND settled alike — NovaStepsView.episodesView reads
     *  membership in this set (vc88 owns the semantics: an
     *  OPEN episode shows by default, a FINISHED episode is
     *  folded by default in the live feed and settled alike,
     *  and membership is the owner's flip from that episode's
     *  default — see NovaStepsView.thinkingEpisodeExpanded).
     *  vc62 J4's narrower reading
     *  (live-only; "settled thinking still leaves no trail") is
     *  superseded — settled thinking DOES render in vc75,
     *  folded, inside her message (see messageView).
     *  (OWNER RIDER 2, 2026-11-22, the tab build's freeze:
     *  nothing renders in the thread from this store any
     *  more — the toggle stores and doors stand as record
     *  machinery beside NovaStepsView, unrendered in chat.) */
    private val expandedThinking = HashSet<String>()

    /** vc75: the episodesView toggle door — flip [id]'s
     *  membership in [expandedThinking] and repaint the thread
     *  NOW: a tap's feedback never waits out the 150 ms
     *  coalescer (renderChatNow is the same immediate door the
     *  thinking-phase changes use). */
    private fun toggleThinkingEpisode(id: String) {
        if (!expandedThinking.add(id)) expandedThinking.remove(id)
        renderChatNow()
    }

    /** vc91: the steps-dropdown fold store — a dropdown's
     *  key is its first step's id (see
     *  NovaStepsView.episodesView); membership means the
     *  owner folded that block's dropdown shut. Default is
     *  unfolded: a key absent here renders open. */
    private val foldedDropdowns = HashSet<String>()

    /** vc91: the episodesView dropdown toggle door — flip
     *  [key]'s membership in [foldedDropdowns] and repaint
     *  the thread NOW, the toggleThinkingEpisode precedent. */
    private fun toggleStepsDropdown(key: String) {
        if (!foldedDropdowns.add(key)) foldedDropdowns.remove(key)
        renderChatNow()
    }

    /** vc105: the record door's store — a settled block's
     *  key (its first renderable step's id, or its thinking
     *  episode's id for a thinking-only block; see
     *  NovaStepsView.episodesView) is present here while the
     *  owner has that block's record OPEN. Activity-instance
     *  UI state like both stores above (Track B §4.4): an
     *  activity rebuild or process death returns every block
     *  to its clean resting state, with the record's DATA
     *  fully intact in the transcript behind one tap. */
    private val recordOpen = HashSet<String>()

    /** vc112: when each [recordOpen] key was opened, stamped
     *  by [toggleRecordOpen] on the add and cleared on the
     *  remove. The ticker's completion fold reads it to tell
     *  a block opened during its end sequence (folded at
     *  thinkingGoneAt) from one opened at rest (stays open). */
    private val recordOpenedAt = HashMap<String, Long>()

    /** vc105: the episodesView record toggle door — flip
     *  [key]'s membership in [recordOpen] and repaint the
     *  thread NOW, the toggleStepsDropdown precedent. Settled
     *  header taps ride this door; live header taps keep
     *  [toggleStepsDropdown]. Placed beside it per the
     *  design (Track B §4.1). */
    private fun toggleRecordOpen(key: String) {
        if (key.isEmpty()) return
        if (recordOpen.add(key)) {
            recordOpenedAt[key] = System.currentTimeMillis()
        } else {
            recordOpen.remove(key)
            recordOpenedAt.remove(key)
        }
        renderChatNow()
    }

    /** vc214 amendment §STEPS: the rail line's breakdown door
     *  — flip [id]'s membership in [railExpanded] and repaint
     *  the thread NOW, the toggleRecordOpen precedent. A rail
     *  line's tap opens its breakdown (what it read / found /
     *  changed); the next tap folds it. */
    private fun toggleRailLine(id: String) {
        if (id.isEmpty()) return
        if (!railExpanded.add(id)) railExpanded.remove(id)
        renderChatNow()
    }

    /** vc222 §OPENCODE-PROVIDER: the composer bar's
     *  labels — while the ACTIVE chat is picked to the
     *  OpenCode provider, the seat line names the
     *  provider (that chat's pick of record); every other
     *  chat reads NovaBrains.barLabels exactly as
     *  shipped. Read fresh at every label site, so a pick
     *  change and a chat switch both land at once. */
    private fun seatBarLabels(): Pair<String, String> {
        if (NovaChat.chatProviderOpenCode(NovaChat.activeChat().optString("id"))) {
            return "Nova · OpenCode (provider)" to "OpenCode"
        }
        val labels = NovaBrains.barLabels(this)
        // vc238 §PICKER-LEVELS (owner's order, 2026-12-07):
        // the named model's stored level rides the seat line
        // ("Ember · Medium") — the entry resolved by the same
        // candidate walk the standing size card uses (the
        // serving pick, then the main head). The suffix is ""
        // when the model carries no sizes or none stands
        // stored, so the line reads the model name alone,
        // exactly as before; the provider line above carries
        // no level. Chat-bar picker only — the Settings
        // picker is untouched, and no bubble or card is added.
        val entry = listOf(NovaBrains.servingModel, NovaBrains.pickSlot(NovaBrains.Pick.MAIN, 0))
            .firstNotNullOfOrNull { NovaSettingsPicker.slotEntry(this, it) }
        val level = NovaBrains.seatLevelSuffix(entry)
        return if (level.isEmpty()) labels else (labels.first + level) to (labels.second + level)
    }

    /** vc215 §STEPS-VSCODE: the seat line's dropdown — her
     *  router chain (NovaBrains.pickChain of Pick.MAIN, in
     *  chain order, friendly names), the head wearing
     *  " · ON". A tap on a seat PROMOTES it to the chain's
     *  head through NovaBrains.promotedChain + setPickChain
     *  — the standing write door (the bar re-labels through
     *  onPickChanged; the Settings pick surface reads the
     *  same chain) — and folds the list. Built fresh at each
     *  opening from the chain as it stands; a second tap on
     *  the seat line folds it unbuilt. The busy guard lives
     *  at the tap site (a pick never changes mid-turn).
     *
     *  vc222 §OPENCODE-PROVIDER: the list also carries the
     *  OpenCode PROVIDER row — standing only while a
     *  pairing stands AND a live GET /api/info answers at
     *  this opening (NovaOpenCodeProvider.probeLiveAsync;
     *  the row lands when the answer lands, and never
     *  lands at all when it doesn't — no fake pick). The
     *  row is the ACTIVE CHAT's pick: tapping it picks
     *  this chat to the provider (NovaChat.setChatProvider)
     *  and the bar re-labels to the provider's name;
     *  tapping any model seat clears the chat's provider
     *  pick whole, so the chain serves the chat again.
     *  While the provider pick stands, no chain row wears
     *  " · ON" — the chain is not serving this chat. */
    private fun toggleSeatDrop() {
        val drop = seatDrop ?: return
        if (drop.visibility == View.VISIBLE) {
            drop.visibility = View.GONE
            return
        }
        drop.removeAllViews()
        val activeId = NovaChat.activeChat().optString("id")
        val providerPicked = NovaChat.chatProviderOpenCode(activeId)
        val providerTabs = LinearLayout(this)
        providerTabs.orientation = LinearLayout.HORIZONTAL
        for ((provider, title) in listOf("openrouter" to "OpenRouter", "google" to "Google", "opencode" to "OpenCode")) {
            val tab = NovaUi.text(this, title, 12f,
                if (provider == modelDropProvider) NovaTheme.logoLabel() else theme.muted,
                bold = provider == modelDropProvider)
            tab.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 7), NovaUi.dp(this, 10), NovaUi.dp(this, 7))
            NovaUi.pressClean(tab)
            tab.setOnClickListener {
                if (modelDropProvider != provider) {
                    modelDropProvider = provider
                    drop.visibility = View.GONE
                    toggleSeatDrop()
                }
            }
            providerTabs.addView(tab)
        }
        drop.addView(providerTabs)
        val chain = NovaBrains.pickChain(NovaBrains.Pick.MAIN)
        if (modelDropProvider == "openrouter") for ((idx, id) in chain.withIndex()) {
            val head = idx == 0 && !providerPicked
            val rowTv = NovaUi.text(
                this,
                NovaBrains.pickSlotFriendly(id) + if (head) " · ON" else "",
                14.5f, if (head) NovaTheme.logoLabel() else theme.text, bold = head
            )
            rowTv.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 9), NovaUi.dp(this, 8), NovaUi.dp(this, 9))
            NovaUi.pressClean(rowTv)
            rowTv.setOnClickListener {
                NovaChat.setChatProvider(activeId, false)
                NovaBrains.setPick("nova-router", "nova-router")
                NovaBrains.setPickChain(
                    NovaBrains.Pick.MAIN,
                    NovaBrains.promotedChain(NovaBrains.pickChain(NovaBrains.Pick.MAIN), id)
                )
                drop.visibility = View.GONE
            }
            drop.addView(rowTv)
            // vc238 §PICKER-LEVELS: under the ON model's row
            // only, its Low / Medium / High strip — PLAIN TEXT
            // levels, no chips, no pills, no bubble background
            // around any level (owner's word, 2026-12-07
            // 05:28 EST); the picked level is marked by colour
            // alone. The strip reads and writes the same stored
            // size the standing size card does (NovaBrains
            // .setModelSize / modelSize). A tap stores the pick
            // for THIS model, re-marks the strip, and re-labels
            // the seat line; the drop stays open. An entry with
            // no sizes gets no strip — levels are never
            // invented — and no bubble or card is added anywhere
            // for this.
            if (head) {
                val headEntry = NovaSettingsPicker.slotEntry(this, id)
                val sizes = NovaBrains.sizeStripSizes(headEntry)
                if (headEntry != null && sizes.isNotEmpty()) {
                    val strip = LinearLayout(this)
                    strip.orientation = LinearLayout.HORIZONTAL
                    strip.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 2), NovaUi.dp(this, 8), NovaUi.dp(this, 8))
                    val chips = ArrayList<TextView>()
                    fun markStrip() {
                        val cur = NovaBrains.modelSize(headEntry.id)
                        for ((ci, chip) in chips.withIndex()) {
                            chip.setTextColor(
                                if (sizes[ci] == cur) NovaTheme.logoLabel() else NovaTheme.muted()
                            )
                        }
                    }
                    for (size in sizes) {
                        val chip = NovaUi.text(this, NovaBrains.modelSizeName(size), 14f, NovaTheme.muted(), bold = true)
                        val lp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                        lp.rightMargin = NovaUi.dp(this, 16)
                        chip.layoutParams = lp
                        chip.setOnClickListener {
                            NovaBrains.setModelSize(headEntry.id, size)
                            markStrip()
                            if (::modelBtn.isInitialized) {
                                val labels = seatBarLabels()
                                modelBtn.text = labels.second
                                modelBtn.contentDescription = labels.first
                            }
                        }
                        chips.add(chip)
                        strip.addView(chip)
                    }
                    markStrip()
                    drop.addView(strip)
                }
            }
        }
        if (modelDropProvider == "google") {
            val (pickedProvider, pickedModel) = NovaBrains.pick()
            val entries = NovaBrains.googleEntries(this).filter { it.category == "chat_text" && it.status != "shutdown" }
            val googleKeyPresent = NovaVault.plainKey("google").isNotBlank()
            if (!googleKeyPresent) {
                drop.addView(NovaUi.text(this, "Google's API key isn't baked into this build; its models can't answer yet.", 12.5f, theme.muted))
            } else if (!NovaVault.keyUsable("google")) {
                drop.addView(NovaUi.text(this, "Google's key recently failed. You can choose a model; requests resume after the retry window.", 12.5f, theme.muted))
            }
            if (entries.isEmpty()) {
                drop.addView(NovaUi.text(this, "No Google chat models are available in the current catalog.", 13f, theme.muted))
            }
            for (entry in entries) {
                val chosen = pickedProvider == "google" && pickedModel == entry.id
                val keyReady = googleKeyPresent
                val row = NovaUi.text(this, entry.name + if (chosen) " · ON" else "", 14f,
                    if (!keyReady) theme.muted else if (chosen) NovaTheme.logoLabel() else theme.text, bold = chosen)
                row.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 8), NovaUi.dp(this, 8), NovaUi.dp(this, 8))
                NovaUi.pressClean(row)
                if (keyReady) row.setOnClickListener {
                    NovaBrains.setPick("google", entry.id)
                    drop.visibility = View.GONE
                }
                drop.addView(row)
            }
        } else if (modelDropProvider == "opencode") {
            val entries = NovaOpenCodeConsole.entries(this)
            val consoleKeyPresent = NovaVault.plainKey(NovaOpenCodeConsole.KEY_SLOT).isNotBlank()
            if (entries.isEmpty()) {
                drop.addView(NovaUi.text(this,
                    if (!consoleKeyPresent) "OpenCode Console API key isn't baked into this build; its catalog can't load yet." else "Loading the OpenCode Console model list…",
                    13f, theme.muted))
                if (consoleKeyPresent && !openCodeCatalogRefreshInFlight && !openCodeCatalogAutoAttempted) {
                    openCodeCatalogAutoAttempted = true
                    openCodeCatalogRefreshInFlight = true
                    Thread {
                        val note = NovaOpenCodeConsole.refresh(this)
                        runOnUiThread {
                            openCodeCatalogRefreshInFlight = false
                            if (drop.visibility == View.VISIBLE && modelDropProvider == "opencode") {
                                drop.visibility = View.GONE
                                toggleSeatDrop()
                                NovaJournal.write("chat", "model", note)
                            }
                        }
                    }.start()
                }
            }
            val (pickedProvider, pickedModel) = NovaBrains.pick()
            for (entry in entries) {
                val available = NovaOpenCodeConsole.isSelectable(entry.id)
                val chosen = pickedProvider == "opencode" && pickedModel == entry.id
                val row = NovaUi.text(this,
                    "${entry.name}${if (chosen) " · ON" else ""}${if (available) "" else " · OpenCode app only"}",
                    14f, if (!available) theme.muted else if (chosen) NovaTheme.logoLabel() else theme.text,
                    bold = chosen)
                row.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 7), NovaUi.dp(this, 8), NovaUi.dp(this, 7))
                NovaUi.pressClean(row)
                if (available) row.setOnClickListener {
                    NovaBrains.setPick("opencode", entry.id)
                    drop.visibility = View.GONE
                }
                drop.addView(row)
                val details = NovaUi.text(this,
                    NovaOpenCodeConsole.detail(this, entry.id)?.let { modelDetail ->
                        if (available) modelDetail else "$modelDetail · unavailable in Nova"
                    } ?: "OpenCode Console model",
                    11.5f, theme.muted)
                details.setPadding(NovaUi.dp(this, 34), 0, NovaUi.dp(this, 8), NovaUi.dp(this, 5))
                drop.addView(details)
                val efforts = NovaOpenCodeConsole.variants(entry.id)
                if (chosen && efforts.isNotEmpty()) {
                    val levels = LinearLayout(this)
                    levels.orientation = LinearLayout.HORIZONTAL
                    for (level in efforts) {
                        val levelView = NovaUi.text(this, NovaBrains.modelSizeName(level), 12f,
                            if (NovaBrains.modelSize(entry.id) == level) NovaTheme.logoLabel() else theme.muted, bold = true)
                        levelView.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 4), NovaUi.dp(this, 8), NovaUi.dp(this, 6))
                        levelView.setOnClickListener {
                            NovaBrains.setModelSize(entry.id, level)
                            drop.visibility = View.GONE
                            toggleSeatDrop()
                        }
                        levels.addView(levelView)
                    }
                    drop.addView(levels)
                }
            }
            val refresh = NovaUi.text(this, "Refresh OpenCode models", 13f, NovaTheme.logoLabel(), bold = true)
            refresh.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 9), NovaUi.dp(this, 8), NovaUi.dp(this, 9))
            refresh.setOnClickListener {
                refresh.text = "Refreshing OpenCode models…"
                Thread {
                    val note = NovaOpenCodeConsole.refresh(this)
                    runOnUiThread {
                        if (drop.visibility == View.VISIBLE && modelDropProvider == "opencode") {
                            drop.visibility = View.GONE
                            toggleSeatDrop()
                            NovaJournal.write("chat", "model", note)
                        }
                    }
                }.start()
            }
            drop.addView(refresh)
        }
        drop.visibility = View.VISIBLE
        // vc222: the provider row's liveness half — probed
        // at this list-build; the row is added only on a
        // live answer, while the list still stands.
        if (NovaOpenCodeLink.paired()) {
            NovaOpenCodeProvider.probeLiveAsync { live ->
                if (!live) return@probeLiveAsync
                runOnUiThread {
                    if (drop.visibility != View.VISIBLE) return@runOnUiThread
                    if (drop.findViewWithTag<View>("opencode-provider-row") != null) return@runOnUiThread
                    val on = NovaChat.chatProviderOpenCode(activeId)
                    val rowTv = NovaUi.text(
                        this,
                        "OpenCode session · collaboration" + if (on) " · ON" else "",
                        14.5f, if (on) NovaTheme.logoLabel() else theme.text, bold = on
                    )
                    rowTv.tag = "opencode-provider-row"
                    rowTv.setPadding(NovaUi.dp(this, 8), NovaUi.dp(this, 9), NovaUi.dp(this, 8), NovaUi.dp(this, 9))
                    NovaUi.pressClean(rowTv)
                    rowTv.setOnClickListener {
                        NovaChat.setChatProvider(activeId, true)
                        drop.visibility = View.GONE
                        if (::modelBtn.isInitialized) {
                            val labels = seatBarLabels()
                            modelBtn.text = labels.second
                            modelBtn.contentDescription = labels.first
                        }
                    }
                    drop.addView(rowTv)
                }
            }
        }
    }

    /** vc214 amendment §STEPS (restored in vc341 from vc332):
     *  (re)build the under-composer toggle's switch from the
     *  standing setting — the Settings switch's own builder
     *  (NovaScreens.switchRow) over the same read/write doors
     *  (NovaPhoneHands.savedLive / setSavedLive), so the chat
     *  toggle and the Settings switch can never disagree about
     *  the one setting. A flip here re-renders the chat at
     *  once: ON stands the rail (the STEPS item takes the
     *  working slot), OFF folds it back to the working line. */
    private fun refreshWorkLiveRow() {
        val row = workLiveRow ?: return
        row.removeAllViews()
        val on = NovaPhoneHands.savedLive()
        workLiveShown = on
        NovaScreens.switchRow(this, row, "Show her work live", "", on) { newOn ->
            NovaPhoneHands.setSavedLive(newOn)
            refreshWorkLiveRow()
            renderChatNow()
        }
    }

    /** Fold the seat dropdown (screen changes, above). */
    private fun closeSeatDrop() {
        seatDrop?.let { if (it.visibility != View.GONE) it.visibility = View.GONE }
    }

    /**
     * The old "open the panel" door, in the retired-panel world:
     * go to the chat thread. There is no panel surface anywhere
     * in this app — and no scroll: the thread keeps his exact
     * position (no auto-scroll, F-Y).
     */
    // vc73 Amendment 12: togglePanel() is REMOVED — it was a
    // retired-panel stub (show chat + render) whose only caller
    // was the chat panel door, itself removed in this sweep.

    // ---------- V14 docked shell: layout state wiring ----------

    /** Load the persisted layout (NovaStore settings key
     *  `layout.panels.v1`, the contract's prefs key) into
     *  NovaLayoutState. Pure decode lives in NovaLayout.kt. */
    private fun loadLayoutState() {
        val raw = try {
            NovaStore.settings().optString("layout.panels.v1", "")
        } catch (e: Exception) {
            ""
        }
        NovaLayoutState.current = if (raw.isEmpty()) {
            NovaLayoutState.defaults()
        } else {
            try {
                NovaLayoutState.decode(JSONObject(raw))
            } catch (e: Exception) {
                NovaLayoutState.defaults()
            }
        }
    }

    /** Persist the CURRENT (unfitted) layout state. */
    private fun persistLayoutState() {
        try {
            NovaStore.settings().put("layout.panels.v1", NovaLayoutState.encode(NovaLayoutState.current).toString())
            NovaStore.saveSoon()
        } catch (e: Exception) {
        }
    }

    private var leftDockRendered = false
    /** vc93 A1-1: the tab the dock's currently rendered rows
     *  were built for (NovaPanelLogic.currentTab at render
     *  time). The dock's render policy is keyed to this as well
     *  as to visibility: a tab switch is itself an invalidation,
     *  so a stale glow can never survive the next apply. */
    private var leftDockRenderedTab: String = ""

    // ---------- vc66 F3: dock open/close animation ----------
    // Prototype of record (owner, 2026-11-17): the panels
    // dock with an animated size transition — nova-touch.html
    // carries `aside { transition: width .28s ease }`. The
    // native form animates through applyLayoutState, keyed
    // on OPEN-FLAG flips (see applyDockLeg): every door that
    // flips a flag (header toggles, panel in/out icons)
    // animates through
    // the one layout door, while drags (flags unchanged) stay
    // glued to the finger and inset/screen visibility flips
    // (flags unchanged) stay instant.
    private val dockAnimators = HashMap<String, android.animation.ValueAnimator>()
    private var lastLeftOpen = false
    // vc107: lastBottomOpen is deleted with the bottom dock.

    /** Animate [view]'s layout size (width when [horizontal],
     *  else height) from its current layout size to
     *  [targetPx] over 280ms with a decelerate curve — the
     *  native reading of the prototype's .28s ease. [onEnd]
     *  runs only when THIS animator completes (a superseding
     *  animation cancels it and owns the settle itself); it
     *  re-applies the layout state so the dock lands on
     *  exactly the fitted size/visibility, whatever changed
     *  mid-flight. */
    private fun animateDockSize(key: String, view: View, horizontal: Boolean, targetPx: Int, onEnd: () -> Unit) {
        dockAnimators.remove(key)?.cancel()
        val lp = view.layoutParams as? LinearLayout.LayoutParams ?: run { onEnd(); return }
        val startPx = if (horizontal) lp.width else lp.height
        if (startPx < 0 || startPx == targetPx) {
            onEnd()
            return
        }
        val anim = android.animation.ValueAnimator.ofInt(startPx, targetPx)
        anim.duration = 280
        anim.interpolator = android.view.animation.DecelerateInterpolator()
        anim.addUpdateListener { a ->
            val v = a.animatedValue as Int
            val l = view.layoutParams as? LinearLayout.LayoutParams ?: return@addUpdateListener
            if (horizontal) {
                if (l.width != v) {
                    l.width = v
                    view.layoutParams = l
                }
            } else {
                if (l.height != v) {
                    l.height = v
                    view.layoutParams = l
                }
            }
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) {
                if (dockAnimators[key] === a) {
                    dockAnimators.remove(key)
                    onEnd()
                }
            }
        })
        dockAnimators[key] = anim
        anim.start()
    }

    /** One dock's apply leg, with the animated open/close.
     *  [storedOpen] is the dock's stored open state (for the
     *  work dock: open-and-docked); [lastOpen] is the state
     *  the previous apply saw. A FLIP, with the layout box
     *  measured ([boxReady]), animates: opening shows the
     *  dock and grows it from 0 to [targetPx]; closing
     *  shrinks it to 0 and the animator's settle re-apply
     *  takes it GONE. No flip applies instantly, exactly as
     *  the pre-vc66 legs did; while an animator owns the
     *  dock, its size writes belong to the animator.
     *  Returns the new lastOpen ([storedOpen]). */
    private fun applyDockLeg(
        key: String, view: View, horizontal: Boolean,
        wantVis: Int, targetPx: Int,
        storedOpen: Boolean, lastOpen: Boolean, boxReady: Boolean
    ): Boolean {
        val flipped = storedOpen != lastOpen
        val lp = view.layoutParams as? LinearLayout.LayoutParams
        if (flipped && boxReady && lp != null) {
            if (wantVis == View.VISIBLE) {
                view.visibility = View.VISIBLE
                if (horizontal) lp.width = 0 else lp.height = 0
                view.layoutParams = lp
                animateDockSize(key, view, horizontal, targetPx) { applyLayoutState() }
            } else if (view.visibility == View.VISIBLE) {
                animateDockSize(key, view, horizontal, 0) { applyLayoutState() }
            } else {
                if (view.visibility != wantVis) view.visibility = wantVis
                if (horizontal) {
                    if (lp.width != targetPx) {
                        lp.width = targetPx
                        view.layoutParams = lp
                    }
                } else {
                    if (lp.height != targetPx) {
                        lp.height = targetPx
                        view.layoutParams = lp
                    }
                }
            }
        } else if (!dockAnimators.containsKey(key)) {
            if (view.visibility != wantVis) view.visibility = wantVis
            if (lp != null) {
                if (horizontal) {
                    if (lp.width != targetPx) {
                        lp.width = targetPx
                        view.layoutParams = lp
                    }
                } else {
                    if (lp.height != targetPx) {
                        lp.height = targetPx
                        view.layoutParams = lp
                    }
                }
            }
        }
        return storedOpen
    }

    /**
     * Re-apply every dock's size/visibility from
     * NovaLayoutState (fitted via the pure fit() to the
     * measured layout box — see the FIX-C note at the fit()
     * call: chat keeps its reserved minimum, the side docks
     * scale proportionally). PUBLIC: the shell calls it on
     * toggle, rotation/resume (show) and inset changes. The
     * docks belong to the chat screen — off chat they are
     * hidden whatever the state says.
     * vc107: the bottom (terminal) dock's leg is removed
     * with the panel — the left dock is the only leg left.
     * vc66: open/close flips animate the dock's size over
     * 280ms through applyDockLeg (prototype .28s ease); every
     * other apply is instant, as before.
     */
    fun applyLayoutState() {
        val onChat = screen == "chat"
        val dm = resources.displayMetrics
        // FIX-C (panel G4-B1, shell leg): fit() is fed the REAL
        // layout box, not raw display metrics — display metrics
        // ignore split-screen / multi-window and count space
        // the docks never share. Width: the dock row's measured
        // width (the row spans the exact space the side docks +
        // chat column divide). Height: the measured row height
        // — since vc66 the bottom dock shares the row's own
        // height from inside the chat column (see the availH
        // note below; the FIX-C form added the dock's height
        // when the dock sat below the row). Display metrics
        // remain ONLY as the pre-layout fallback (the row not
        // measured yet on the first buildFace pass).
        val rowW = dockRow?.width ?: 0
        val availW = if (rowW > 0) (rowW / dm.density).toInt() else (dm.widthPixels / dm.density).toInt()
        val rowH = dockRow?.height ?: 0
        // vc107: fit() no longer divides height (the bottom
        // dock it shared the row's height with is removed);
        // availH is still computed and passed so fit()'s
        // signature — the shell contract — is unchanged.
        val availH = if (rowH > 0) {
            (rowH / dm.density).toInt()
        } else {
            (dm.heightPixels / dm.density).toInt()
        }
        val fitted = NovaLayoutState.fit(NovaLayoutState.current, availW, availH)
        leftDockOuter?.let { outer ->
            val vis = if (onChat && fitted.left.open) View.VISIBLE else View.GONE
            lastLeftOpen = applyDockLeg(
                NovaLayoutState.LEFT, outer, true, vis,
                NovaUi.dp(this, fitted.left.sizeDp),
                NovaLayoutState.isOpen(NovaLayoutState.LEFT), lastLeftOpen, rowW > 0
            )
            // vc93 A1-1: the render policy delegates to the pure
            // seam (NovaPanelLogic.shouldRenderDock, Lane B2):
            // render when the dock is visible AND (not yet
            // rendered OR the rendered rows' tab no longer
            // matches the current tab). Selection is now an
            // invalidation input, so every later apply — animator
            // settle, inset pass, the next show() — heals a stale
            // glow even when an animator leg skipped the old
            // visibility-only reset.
            // vc96 Defect B: the policy compares through the
            // SELECTION record alone (selectedTab) — the vc93
            // form passed the live screen too, and since the
            // dock renders only on the chat host, its mismatch
            // leg compared "chat" to "chat" forever.
            if (NovaPanelLogic.shouldRenderDock(outer.visibility == View.VISIBLE, leftDockRendered, leftDockRenderedTab, lastTabScreen)) {
                renderLeftDockContent()
            }
            if (outer.visibility != View.VISIBLE) {
                leftDockRendered = false
                leftDockRenderedTab = ""
            }
        }
        // vc107: the bottom dock leg that stood here is
        // DELETED with the terminal panel (and vc73
        // Amendment 9 deleted the work and right dock legs
        // above it with their panels) — applyLayoutState now
        // sizes only the left dock.
        persistLayoutState()
        // applyLayoutState runs on every dock open/close, so
        // the pending card re-evaluates here through its
        // existing refresh entry point (vc102 Scope C
        // behaviour; vc107: the card's vc104 stand-down
        // while the bottom dock was open retires with that
        // dock — there is no dock band left for it to cover).
        try { NovaPendingCard.refresh(this) } catch (e: Exception) { }
    }

    /** One door for every dock toggle (header icons,
     *  dock header strips): flip the state,
     *  re-apply, persist (inside applyLayoutState). */
    fun toggleDockPanel(panel: String) {
        NovaLayoutState.togglePanel(panel)
        applyLayoutState()
    }

    /** The left panel's content: W2's own header strip (the
     *  panel caption + its in/out ‹ icon in the contract's
     *  17dp hairline circle family) over NovaScreens.chatsList
     *  — the existing drawer content re-homed into the dock.
     *  NOTE for integration (W4): chatsList still renders its
     *  own in-panel back chevron + title, sized for the
     *  slide-over drawer; a docked-mode parameter on chatsList
     *  would let it drop those in the dock. Recorded in
     *  track-V14-SHELL.md — NovaScreens.kt is W4's file and
     *  was NOT edited here. */
    private fun renderLeftDockContent() {
        val dock = leftDock ?: return
        dock.removeAllViews()
        val strip = LinearLayout(this)
        strip.orientation = LinearLayout.HORIZONTAL
        strip.gravity = Gravity.CENTER_VERTICAL
        strip.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 8), NovaUi.dp(this, 8))
        val cap = NovaUi.text(this, "Chats", 13f, theme.muted, bold = true)
        // vc96 Defect D companion: the strip caption is the
        // panel's other weighted, unguarded label (the Search
        // pill's pattern) — it fits today, and the single-line
        // guard keeps it from ever stacking the same way.
        cap.maxLines = 1
        cap.ellipsize = android.text.TextUtils.TruncateAt.END
        strip.addView(cap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val closeBtn = LinearLayout(this)
        closeBtn.orientation = LinearLayout.HORIZONTAL
        closeBtn.gravity = Gravity.CENTER
        closeBtn.background = NovaUi.flatCirclePanel(this)
        closeBtn.addView(NovaUi.text(this, "‹", 13f, theme.muted))
        // vc93 A2-6: 48dp HIT container with the 17dp visual
        // (circle + "‹" glyph, both unchanged) centred inside.
        // The listener and description live on the container;
        // the visual child is not clickable, so taps on it land
        // on the container.
        val closeHit = LinearLayout(this)
        closeHit.orientation = LinearLayout.HORIZONTAL
        closeHit.gravity = Gravity.CENTER
        closeHit.addView(closeBtn, LinearLayout.LayoutParams(NovaUi.dp(this, 17), NovaUi.dp(this, 17)))
        closeHit.contentDescription = "Close left panel"
        NovaUi.pressClean(closeHit)
        closeHit.setOnClickListener { toggleDockPanel(NovaLayoutState.LEFT) }
        strip.addView(closeHit, LinearLayout.LayoutParams(NovaUi.dp(this, 48), NovaUi.dp(this, 48)))
        dock.addView(strip)
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        dock.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        NovaScreens.chatsList(this, content, docked = true)
        leftDockRendered = true
        // vc93 A1-1: record WHICH tab these rows were rendered
        // for, beside the flag — the apply policy above compares
        // it against the live tab on every pass.
        // vc96 Defect B: record the SELECTION these rows were
        // rendered for — the same derivation the rows and the
        // policy read, so the three can never disagree again.
        leftDockRenderedTab = NovaPanelLogic.selectedTab(lastTabScreen)
    }

    /** DP-10: v14's three animated dots — 3x7dp #9AA0AD,
     *  1.2s pulse (0/.15/.3s delays), plain in the thread: no
     *  background, no border, no container paint. The pulse
     *  runs only while the row is attached. */
    /** OWNER RIDER 2 (2026-11-22, the tab build's freeze):
     *  the chat's one working signal — the "Nova is working"
     *  line at the live position (see renderChat). */
    /** The model the size card is owed for, if any: the
     *  model serving her chat (the last noted serving
     *  model, else the Main section's primary — the model
     *  she talks on) when the catalogue says it has sizes
     *  and no size is stored for it yet. The first candidate
     *  the catalogue names decides: a recognised model that
     *  owes nothing means no card. */
    private fun sizeCardModel(): Pair<String, NovaBrains.ModelEntry>? {
        for (value in listOf(NovaBrains.servingModel, NovaBrains.pickSlot(NovaBrains.Pick.MAIN, 0))) {
            if (value.isEmpty()) continue
            val entry = NovaSettingsPicker.slotEntry(this, value) ?: continue
            return if (NovaBrains.modelSizeOwed(entry)) NovaBrains.slotModelOf(value) to entry else null
        }
        return null
    }

    /** The size card itself: the model's name, the three
     *  sizes as tappable options, and — where the model's
     *  door carries no size control — the plain-words line
     *  saying so instead of pretending. A tap sets the size
     *  for that model (NovaBrains.setModelSize) and the
     *  transcript re-renders without the card. */
    private fun buildSizeCard(list: LinearLayout, modelId: String, entry: NovaBrains.ModelEntry) {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        list.addView(card)
        card.addView(NovaUi.text(this, "${entry.name} has sizes", 15f, theme.text, bold = true))
        NovaScreens.mutedText(this, card, "Which size should she use for this model? Your pick is remembered for this model.")
        if (!NovaBrains.sizeEffortCarried(entry.provider)) {
            NovaScreens.mutedText(this, card, "This model's door doesn't carry a size setting, so the size can't ride its calls — your pick is still remembered, and it applies wherever this model serves through OpenRouter.")
        }
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, NovaUi.dp(this, 8), 0, NovaUi.dp(this, 2))
        for (size in NovaBrains.MODEL_SIZES) {
            val b = NovaUi.text(this, NovaBrains.modelSizeName(size), 14f, theme.text, bold = true)
            b.background = NovaUi.flatPanel(this, 999)
            b.setPadding(NovaUi.dp(this, 14), NovaUi.dp(this, 8), NovaUi.dp(this, 14), NovaUi.dp(this, 8))
            b.setOnClickListener {
                NovaBrains.setModelSize(modelId, size)
                renderChat()
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.rightMargin = NovaUi.dp(this, 8)
            row.addView(b, lp)
        }
        card.addView(row)
    }

    /** vc215 §ICON: the chat's working line wears the ONE
     *  working icon at its left — the braille spinner turning
     *  through her logo colours — beside the standing
     *  blinking "Nova is working" line (Owner Rider 2's form
     *  stands: the line, its muted ink and its nominal blink
     *  are untouched; the spinner joins it). */
    private fun buildWorkingLine(): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val spinLp = LinearLayout.LayoutParams(NovaUi.dp(this, 15), NovaUi.dp(this, 15))
        spinLp.rightMargin = NovaUi.dp(this, 7)
        row.addView(BrailleSpinnerView(this), spinLp)
        row.addView(WorkingLineView(this))
        return row
    }

    /** vc131: the header mark asset (nova-header-mark.png,
     *  the owner's picked colour artwork in its 256x256
     *  ship form), decoded once and cached. */
    private fun headerMarkBitmap(): android.graphics.Bitmap? {
        headerMarkCache?.let { return it }
        if (headerMarkTried) return null
        headerMarkTried = true
        val bmp = try {
            assets.open("nova-header-mark.png").use { android.graphics.BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            null
        }
        headerMarkCache = bmp
        return bmp
    }

    // ---------- DP-16: the "…" chat menu ----------

    /** The chat menu the call pill's "…" half opens (DP-16
     *  verdict): a small v14 chip-form card under the header
     *  naming the existing doors — Share chat
     *  (NovaScreens.shareCurrentChat), Search (the existing
     *  in-app search door) and Settings. The Settings row was
     *  removed with Settings in vc73 Amendment 13 and is
     *  restored in vc80: one row, the restored index route,
     *  no new machinery. Its icon name names an existing
     *  drawable (the old gear drawable is deleted and is not
     *  restored); menuRow falls back to the text glyph when
     *  a named drawable is absent. */
    private fun openWorkBoard() {
        NovaWorkBoard.open(this, { prompt ->
            composerInput.append(if (composerInput.length() == 0) prompt else "\n" + prompt)
            focusComposer()
        }, { startDictationRouted() })
    }

    private fun showChatMenu() {
        if (chatMenuCard != null) {
            closeChatMenu()
            return
        }
        if (!::root.isInitialized) return
        val scrim = View(this)
        // vc99: the chat menu's dimming scrim wears the soft
        // scrim token (was a literal argb(70,0,0,0)).
        scrim.setBackgroundColor(NovaSettingsLook.fadeColor(NovaTheme.scrimSoft()))
        scrim.setOnClickListener { closeChatMenu() }
        root.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.flatCard(this, 18)
        card.setPadding(NovaUi.dp(this, 6), NovaUi.dp(this, 6), NovaUi.dp(this, 6), NovaUi.dp(this, 6))
        fun menuRow(iconName: String, glyph: String, label: String, act: () -> Unit) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            r.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 10), NovaUi.dp(this, 16), NovaUi.dp(this, 10))
            val icon = NovaUi.lineIcon(this, iconName, 18, NovaTheme.chatInk())
            if (icon != null) {
                val ilp = LinearLayout.LayoutParams(NovaUi.dp(this, 18), NovaUi.dp(this, 18))
                ilp.rightMargin = NovaUi.dp(this, 10)
                r.addView(icon, ilp)
            } else {
                val g = NovaUi.text(this, glyph, 15f, NovaTheme.chatInk())
                g.setPadding(0, 0, NovaUi.dp(this, 10), 0)
                r.addView(g)
            }
            r.addView(NovaUi.text(this, label, 15f, NovaTheme.chatInk()))
            r.setOnClickListener {
                closeChatMenu()
                act()
            }
            card.addView(r)
        }
        menuRow("ic_step_wrench", "▶", "Live work") { openWorkBoard() }
        menuRow("ic_line_share", "⤴", "Share chat") { NovaScreens.shareCurrentChat(this) }
        menuRow("ic_step_search", "🔍", "Search") { show("search") }
        menuRow("ic_step_wrench", "⚙", "Settings") { show("settings") }
        val cardLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        cardLp.gravity = Gravity.TOP or Gravity.END
        // vc215 §ICON: the card seats under the header —
        // the bar is 84dp since the bigger mark (it seated
        // at the old 52dp mark's measure before).
        cardLp.topMargin = sysTopInset + NovaUi.dp(this, 84)
        cardLp.rightMargin = NovaUi.dp(this, 12)
        root.addView(card, cardLp)
        chatMenuScrim = scrim
        chatMenuCard = card
    }

    private fun closeChatMenu() {
        chatMenuCard?.let { (it.parent as? ViewGroup)?.removeView(it) }
        chatMenuScrim?.let { (it.parent as? ViewGroup)?.removeView(it) }
        chatMenuCard = null
        chatMenuScrim = null
    }

    // vc73 Amendment 9: the L8 producer-2 function that stood
    // here (the files-changed pill's tap offering the changed
    // files to the preview panel, origin-aware per FIX-C
    // G4-M6) is DELETED with the panel, doc and all. The pill
    // survives as a live indicator only (see buildFace).

    // ---------- AppFlow contained preview host (INV-493, F-H) ----------

    // vc90 Change 4: showAppFlowPreview / isAppFlowPreviewOpen /
    // closeAppFlowPreview stood here — REMOVED with NovaAppFlow
    // and its preview entire (owner order 2026-11-18 20:46 EST).

    /** The LIVE files-changed pill above the composer (tweak 11).
     *  vc218 §DIFF-BAR-CLEAR: the count is the UI-scoped one
     *  (NovaSteps.uiFilesSummary — the live turn's steps, not
     *  the whole live list's residue) and the show decision is
     *  NovaSteps.filesPillShows; the pill is refreshed at every
     *  claim/settle transition too (the onComposerStateChanged
     *  answer below), so its clear lands WITH the settle, not
     *  whenever the next chat render happens to run. */
    fun refreshFilesPill() {
        if (!::filesPillBar.isInitialized) return
        val (files, adds, dels) = NovaSteps.uiFilesSummary()
        if (NovaSteps.filesPillShows(NovaChat.busy, NovaSteps.remoteActive, Triple(files, adds, dels))) {
            filesPillText.text = "$files file${if (files == 1) "" else "s"} changed"
            if (::filesPillAdds.isInitialized) filesPillAdds.text = "+$adds"
            if (::filesPillDels.isInitialized) filesPillDels.text = "−$dels"
            filesPillBar.visibility = View.VISIBLE
        } else {
            filesPillBar.visibility = View.GONE
        }
    }

    /**
     * A step's full detail, in a sheet sliding up from the
     * bottom (tweak 9): the exact command, full paths, full
     * output. Detail-on-tap only — the steps stay in the chat.
     */
    fun showStepDetail(s: JSONObject) {
        val dlg = android.app.Dialog(this)
        val t = theme
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(this, 18), NovaUi.dp(this, 16), NovaUi.dp(this, 18), NovaUi.dp(this, 22))
        col.background = NovaUi.panelGround(this)
        // UI P-7 class (added site, W-CALLSTEP census): the
        // step-detail sheet's title was serif — sans bold now,
        // same 17sp size and ink token (t.text).
        // vc93 A2-11: the title reads through the renderer's
        // clean seam — a persisted "null"/blank title shows as
        // "Working" here exactly as it does on the step row.
        col.addView(NovaUi.text(this, NovaStepsView.stepDisplayTitle(s.optString("title")), 17f, t.text, bold = true))
        val meta = StringBuilder()
        meta.append(
            when (s.optString("origin")) {
                "pc" -> "Running on PC"
                else -> "On this phone"
            }
        )
        // vc91 (owner LAW 2026-11-18 22:23 EST): the word
        // "done" appears nowhere in the steps surface, this
        // sheet included — a settled step's state segment is
        // omitted whole, and a failed step reads "failed".
        when (s.optString("state")) {
            "fail" -> meta.append(" · ").append("failed")
            "done" -> Unit
            else -> {
                val st = s.optString("state")
                if (st.isNotEmpty()) meta.append(" · ").append(st)
            }
        }
        col.addView(NovaUi.text(this, meta.toString(), 12.5f, t.muted))
        // vc93 A2-11: detail/target read through
        // NovaSteps.cleanStepText — a persisted literal "null"
        // can never display in this sheet.
        val detail = NovaSteps.cleanStepText(s.optString("detail"))
        if (detail.isNotEmpty()) {
            col.addView(NovaUi.text(this, detail, 13.5f, t.text))
        }
        val target = NovaSteps.cleanStepText(s.optString("target"))
        if (target.isNotEmpty()) {
            col.addView(NovaUi.text(this, target, 13f, t.muted))
        }
        val sites = s.optJSONArray("sites")
        if (sites != null) {
            for (i in 0 until sites.length()) col.addView(NovaUi.text(this, sites.optString(i), 13f, t.muted))
        }
        val docs = s.optJSONArray("docs")
        if (docs != null) {
            for (i in 0 until docs.length()) col.addView(NovaUi.text(this, "📄 ${docs.optString(i)}", 13f, t.muted))
        }
        if (s.has("adds") || s.has("dels")) {
            col.addView(NovaUi.text(this, "+${s.optInt("adds", 0)}  −${s.optInt("dels", 0)}", 13f, t.text))
        }
        val term = s.optJSONArray("termLines")
        if (term != null && term.length() > 0) {
            val cardT = LinearLayout(this)
            cardT.orientation = LinearLayout.VERTICAL
            cardT.background = NovaUi.termGround(this, 12, t.hairline)
            cardT.setPadding(NovaUi.dp(this, 10), NovaUi.dp(this, 8), NovaUi.dp(this, 10), NovaUi.dp(this, 8))
            for (i in 0 until term.length()) {
                cardT.addView(NovaUi.text(this, term.optString(i), 12.5f, t.terminalText))
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = NovaUi.dp(this, 8)
            col.addView(cardT, lp)
        }
        val scroll = android.widget.ScrollView(this)
        scroll.addView(col)
        dlg.setContentView(scroll)
        dlg.window?.setGravity(Gravity.BOTTOM)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.window?.attributes?.windowAnimations = android.R.style.Animation_InputMethod
        dlg.show()
    }

    // ---------- vc87 piece 12: job-card edit sheets ----------

    /**
     * A job-card field's edit sheet — showStepDetail's
     * furniture (bottom Dialog, panelGround, MATCH_PARENT
     * width). Text fields get a NovaUi.input pre-filled
     * (multi-line for does / message / important); the missed
     * field gets its explainer and no input (§1.4: display of
     * policy, one real value). Save writes through
     * NovaJobCards.setField, then repaints the thread
     * wholesale (renderChatNow, the toggleThinkingEpisode
     * precedent); a refusal keeps the sheet open with the
     * reason in danger ink under the input — never a
     * dismiss-and-toast, never a coerced value.
     */
    fun showJobCardEdit(cardId: String, fieldKey: String) {
        val draft = NovaJobCards.draft(cardId) ?: return
        val type = draft.optString("type")
        var label = fieldKey
        val fs = NovaJobCardParse.fieldSet(type)
        for (i in 0 until fs.length()) {
            val f = fs.optJSONObject(i) ?: continue
            if (f.optString("key") == fieldKey) label = f.optString("label")
        }
        val dlg = android.app.Dialog(this)
        val t = theme
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(this, 18), NovaUi.dp(this, 16), NovaUi.dp(this, 18), NovaUi.dp(this, 22))
        col.background = NovaUi.panelGround(this)
        col.addView(NovaUi.text(this, label, 17f, t.text, bold = true))
        if (fieldKey == "missed") {
            val body = NovaUi.text(
                this,
                "If a run's time passes and I can't run it — the phone was off, or Android stopped Nova — the miss is counted and I report it here when you're back. There's a 10-minute grace for a late start. A missed run is never re-run late in secret, and there's no silent-skip option: missed runs are always reported. That's the one behaviour the scheduler has, so it's the one value this field has.",
                13.5f, t.text
            )
            val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            blp.topMargin = NovaUi.dp(this, 8)
            col.addView(body, blp)
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, NovaUi.dp(this, 12), 0, 0)
            row.addView(NovaUi.button(this, "Got it", primary = true) { dlg.dismiss() })
            col.addView(row)
            val scroll = ScrollView(this)
            scroll.addView(col)
            dlg.setContentView(scroll)
            dlg.window?.setGravity(Gravity.BOTTOM)
            dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            dlg.window?.attributes?.windowAnimations = android.R.style.Animation_InputMethod
            dlg.show()
            return
        }
        val current = if (fieldKey == "name") draft.optString("name")
            else draft.optJSONObject("fields")?.optJSONObject(fieldKey)?.optString("value") ?: ""
        val multi = fieldKey == "does" || fieldKey == "message" || fieldKey == "important"
        val input = NovaUi.input(this, label, singleLine = !multi)
        input.setText(current)
        input.setSelection(input.text.length)
        val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ilp.topMargin = NovaUi.dp(this, 10)
        col.addView(input, ilp)
        val err = NovaUi.text(this, "", 12.5f, t.danger)
        val elp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        elp.topMargin = NovaUi.dp(this, 6)
        col.addView(err, elp)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, NovaUi.dp(this, 10), 0, 0)
        row.addView(NovaUi.button(this, "Save", primary = true) {
            val v = input.text.toString().trim()
            if (v.isEmpty()) {
                err.text = "That line can't be empty — give it a few words."
            } else if (!NovaJobCards.setField(cardId, fieldKey, v)) {
                err.text = "That change didn't take — the card may have been set already."
            } else {
                dlg.dismiss()
                renderChatNow()
            }
        })
        val gapLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        gapLp.leftMargin = NovaUi.dp(this, 8)
        row.addView(NovaUi.button(this, "Cancel", primary = false) { dlg.dismiss() }, gapLp)
        col.addView(row)
        val scroll = ScrollView(this)
        scroll.addView(col)
        dlg.setContentView(scroll)
        dlg.window?.setGravity(Gravity.BOTTOM)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.window?.attributes?.windowAnimations = android.R.style.Animation_InputMethod
        dlg.show()
    }

    /** A 13f chip for the WHEN editor's radio rows. */
    private fun jobCardSheetChip(label: String, chosen: Boolean, onTap: () -> Unit): TextView {
        val c = NovaUi.text(this, label, 13f, if (chosen) NovaTheme.onPrimary() else NovaTheme.optChipInk())
        c.background = if (chosen) NovaUi.flatPrimary(this, 999) else NovaUi.flatChip(this, 999)
        c.setPadding(NovaUi.dp(this, 12), NovaUi.dp(this, 8), NovaUi.dp(this, 12), NovaUi.dp(this, 8))
        c.setOnClickListener { onTap() }
        return c
    }

    private fun paintJobCardChip(c: TextView, chosen: Boolean) {
        c.background = if (chosen) NovaUi.flatPrimary(this, 999) else NovaUi.flatChip(this, 999)
        c.setTextColor(if (chosen) NovaTheme.onPrimary() else NovaTheme.optChipInk())
    }

    private fun clockLabel(hh: Int, mm: Int): String {
        val h12 = if (hh % 12 == 0) 12 else hh % 12
        val ap = if (hh < 12) "am" else "pm"
        return h12.toString() + ":" + (if (mm < 10) "0" else "") + mm + ap
    }

    /**
     * The WHEN editor (§4.2): one sheet over
     * NovaJobCardParse.composeSchedule, so the editor, the
     * REPEAT chips and validation can never drift. Cron jobs
     * edit their raw line (validated by NovaCronMath through
     * composeSchedule); interval jobs edit minutes (stepper
     * chips + a custom text — there is no clock to pick, and
     * the editor does not pretend one); once/recur jobs edit a
     * time text (read by NovaCronParse.findClock through
     * NovaJobCardParse.parseClockText — an unreadable time is
     * refused in the sheet, never guessed) plus kind/day
     * chips. A past one-shot is refused with the validation
     * reason, in the sheet.
     */
    fun showJobCardWhen(cardId: String) {
        val draft = NovaJobCards.draft(cardId) ?: return
        val sched = draft.optJSONObject("schedule") ?: return
        val kind0 = sched.optString("kind")
        val now = System.currentTimeMillis()
        val dlg = android.app.Dialog(this)
        val t = theme
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(this, 18), NovaUi.dp(this, 16), NovaUi.dp(this, 18), NovaUi.dp(this, 22))
        col.background = NovaUi.panelGround(this)
        col.addView(NovaUi.text(this, "WHEN", 17f, t.text, bold = true))
        val err = NovaUi.text(this, "", 12.5f, t.danger)
        fun addErr() {
            val elp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            elp.topMargin = NovaUi.dp(this, 6)
            col.addView(err, elp)
        }
        fun sheetButtons(onSave: () -> Unit) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, NovaUi.dp(this, 10), 0, 0)
            row.addView(NovaUi.button(this, "Save", primary = true) { onSave() })
            val gapLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            gapLp.leftMargin = NovaUi.dp(this, 8)
            row.addView(NovaUi.button(this, "Cancel", primary = false) { dlg.dismiss() }, gapLp)
            col.addView(row)
            val scroll = ScrollView(this)
            scroll.addView(col)
            dlg.setContentView(scroll)
            dlg.window?.setGravity(Gravity.BOTTOM)
            dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            dlg.window?.attributes?.windowAnimations = android.R.style.Animation_InputMethod
            dlg.show()
        }
        fun applyComposed(composed: JSONObject) {
            if (!composed.optBoolean("ok")) {
                err.text = composed.optString("reason", "That time does not read.")
                return
            }
            val s = composed.getJSONObject("schedule")
            if (s.optString("kind") == "once" && s.optLong("fireAt", 0) <= System.currentTimeMillis()) {
                err.text = "That time is already past — pick a later one."
                return
            }
            if (NovaJobCards.applyWhen(cardId, s)) {
                dlg.dismiss()
                renderChatNow()
            } else {
                err.text = "That change didn't take — the card may have been set already."
            }
        }
        when (kind0) {
            "cron" -> {
                val input = NovaUi.input(this, "0 7 * * *")
                input.setText(sched.optString("expr", ""))
                input.setSelection(input.text.length)
                val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                ilp.topMargin = NovaUi.dp(this, 10)
                col.addView(input, ilp)
                addErr()
                sheetButtons {
                    applyComposed(
                        NovaJobCardParse.composeSchedule(
                            JSONObject().put("kind", "cron")
                                .put("expr", input.text.toString().trim()).put("nowMs", now)
                        )
                    )
                }
            }
            "interval" -> {
                var selMins = sched.optInt("everyMinutes", 30)
                val chips = mutableListOf<Pair<Int, TextView>>()
                fun refresh() { for ((m, tv) in chips) paintJobCardChip(tv, m == selMins) }
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.setPadding(0, NovaUi.dp(this, 10), 0, 0)
                for ((mins, lab) in listOf(15 to "15m", 30 to "30m", 60 to "1h", 120 to "2h")) {
                    val chip = jobCardSheetChip(lab, mins == selMins) { selMins = mins; refresh() }
                    chips.add(mins to chip)
                    val lp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp2.rightMargin = NovaUi.dp(this, 8)
                    row.addView(chip, lp2)
                }
                col.addView(row)
                val input = NovaUi.input(this, "minutes")
                input.setText(selMins.toString())
                input.setSelection(input.text.length)
                val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                ilp.topMargin = NovaUi.dp(this, 10)
                col.addView(input, ilp)
                addErr()
                sheetButtons {
                    val mins = input.text.toString().trim().toIntOrNull() ?: selMins
                    applyComposed(
                        NovaJobCardParse.composeSchedule(
                            JSONObject().put("kind", "interval")
                                .put("everyMinutes", mins).put("nowMs", System.currentTimeMillis())
                        )
                    )
                }
            }
            else -> {
                // Current time of day + recurrence kind + weekday.
                var hh = 9; var mm = 0; var weekday = -1
                var selKind = "daily"
                var dayOffset = 0
                if (kind0 == "once") {
                    val c = java.util.Calendar.getInstance()
                    c.timeInMillis = sched.optLong("fireAt", now)
                    hh = c.get(java.util.Calendar.HOUR_OF_DAY); mm = c.get(java.util.Calendar.MINUTE)
                    weekday = c.get(java.util.Calendar.DAY_OF_WEEK)
                    selKind = "once"
                    val today = java.util.Calendar.getInstance()
                    dayOffset = if (c.get(java.util.Calendar.DAY_OF_YEAR) == today.get(java.util.Calendar.DAY_OF_YEAR)
                        && c.get(java.util.Calendar.YEAR) == today.get(java.util.Calendar.YEAR)) 0 else 1
                } else {
                    hh = sched.optInt("hh", 9); mm = sched.optInt("mm", 0)
                    val rec = sched.optJSONObject("recurrence")
                    val byDay = rec?.optJSONArray("byDay")
                    selKind = when {
                        rec != null && rec.optString("freq") == "DAILY" -> "daily"
                        byDay != null && byDay.length() == 5 -> "weekdays"
                        else -> "weekly"
                    }
                    weekday = when (byDay?.optString(0)) {
                        "MO" -> java.util.Calendar.MONDAY
                        "TU" -> java.util.Calendar.TUESDAY
                        "WE" -> java.util.Calendar.WEDNESDAY
                        "TH" -> java.util.Calendar.THURSDAY
                        "FR" -> java.util.Calendar.FRIDAY
                        "SA" -> java.util.Calendar.SATURDAY
                        "SU" -> java.util.Calendar.SUNDAY
                        else -> {
                            val c = java.util.Calendar.getInstance()
                            c.timeInMillis = sched.optLong("anchorDay", now)
                            c.get(java.util.Calendar.DAY_OF_WEEK)
                        }
                    }
                }
                val kindChips = mutableListOf<Pair<String, TextView>>()
                fun refreshKinds() { for ((k, tv) in kindChips) paintJobCardChip(tv, k == selKind) }
                val krow = LinearLayout(this)
                krow.orientation = LinearLayout.HORIZONTAL
                krow.setPadding(0, NovaUi.dp(this, 10), 0, 0)
                for ((kind, lab) in listOf("once" to "Once", "daily" to "Every day", "weekdays" to "Weekdays", "weekly" to "Every week")) {
                    val chip = jobCardSheetChip(lab, kind == selKind) { selKind = kind; refreshKinds() }
                    kindChips.add(kind to chip)
                    val lp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp2.rightMargin = NovaUi.dp(this, 8)
                    krow.addView(chip, lp2)
                }
                col.addView(krow)
                val dayChips = mutableListOf<Pair<Int, TextView>>()
                fun refreshDays() { for ((d, tv) in dayChips) paintJobCardChip(tv, d == dayOffset) }
                val drow = LinearLayout(this)
                drow.orientation = LinearLayout.HORIZONTAL
                drow.setPadding(0, NovaUi.dp(this, 8), 0, 0)
                for ((off, lab) in listOf(0 to "Today", 1 to "Tomorrow")) {
                    val chip = jobCardSheetChip(lab, off == dayOffset) { dayOffset = off; refreshDays() }
                    dayChips.add(off to chip)
                    val lp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp2.rightMargin = NovaUi.dp(this, 8)
                    drow.addView(chip, lp2)
                }
                col.addView(drow)
                val input = NovaUi.input(this, "7:30am")
                input.setText(clockLabel(hh, mm))
                input.setSelection(input.text.length)
                val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                ilp.topMargin = NovaUi.dp(this, 10)
                col.addView(input, ilp)
                addErr()
                sheetButtons {
                    val clock = NovaJobCardParse.parseClockText(input.text.toString())
                    if (!clock.optBoolean("ok")) {
                        err.text = "I can't read that time — try 7:30am."
                    } else {
                        val state = JSONObject()
                            .put("kind", selKind)
                            .put("hh", clock.optInt("hh")).put("mm", clock.optInt("mm"))
                            .put("nowMs", System.currentTimeMillis())
                        if (selKind == "once") state.put("dayOffset", dayOffset)
                        if (selKind == "weekly" && weekday > 0) state.put("weekday", weekday)
                        applyComposed(NovaJobCardParse.composeSchedule(state))
                    }
                }
            }
        }
    }

    // ---------- composer ----------

    private fun sendCurrent() {
        if (attachLoading) {
            // The picked file is still being read — say so and
            // keep the draft, instead of sending without it.
            NovaChat.surfaceNote("That file is still loading — give me a second, then hit Send.")
            return
        }
        if (pendingAttachment == null && composerInput.text.toString().trim() == "/work") {
            NovaChat.clearComposerDraft(NovaChat.activeChat().optString("id"))
            composerInput.setText("")
            openWorkBoard()
            return
        }
        val text = composerInput.text.toString().trim()
        if (text.isEmpty() && pendingAttachment == null) return
        if (groupChatModeOn && pendingAttachment != null) {
            NovaChat.surfaceNote("Group chat mode sends text only. Turn Group mode off to send an attachment to Nova.")
            return
        }
        // Defect-fix lane (defect 4): the send CLEARS the stored
        // draft first — a sent text can never resurrect into
        // the field on the next restore.
        NovaChat.clearComposerDraft(NovaChat.activeChat().optString("id"))
        composerInput.setText("")
        val att = pendingAttachment
        // Attach-fix lane (2026-11-26): the refused names are
        // captured BEFORE the staging clear (the clear retires
        // them with the stage); the "Not attached" note below
        // reads this capture, byte-identical to before.
        val refused = pendingRefused
        clearStagedAttachment(announce = false)
        replyChip?.visibility = View.GONE
        // vc94 Order 7 (owner, 2026-11-19 07:34 EST):
        // sending takes the thread to the bottom, Muse's
        // way — even when he had scrolled up to read. The
        // follow flag and the bottom intent are set BEFORE
        // the send, so the send's own render resolves
        // "bottom" through the same applied-action machinery
        // an entry uses; without this, a send made mid-read
        // resolved "restore" and his own message landed out
        // of view below him.
        chatWasAtBottom = true
        pendingBottom = true
        val outgoing = if (text.isEmpty()) "See the attached file." else text
        if (groupChatModeOn && att == null) {
            NovaChat.postGroupMessageToChat(outgoing, NovaChat.activeChat().optString("id"))
        } else {
            NovaChat.sendUser(outgoing, att)
        }
        // Refused files are named honestly, never silently dropped
        // (attach workstream hook H3).
        if (refused != null && refused.length() > 0) {
            val names = (0 until refused.length()).joinToString("; ") {
                "${refused.getJSONObject(it).optString("name")} — ${refused.getJSONObject(it).optString("reason")}"
            }
            NovaChat.surfaceNote("Not attached: $names")
        }
    }

    // ---------- attach menu (F-AC phase 2) ----------
    //
    // The composer's + opens a Camera / Photos / Videos / Files
    // menu in the Muse-look language of the face. Every pick —
    // whichever door took it — flows into loadAttachments →
    // NovaAttach.loadPicked (the streaming receipt: receipts,
    // progress, refusals are all built there; nothing is rebuilt
    // here). The intent SHAPES are NovaFaceLogic specs, consumed
    // verbatim by attachIntent() below and fixture-proved in
    // that form (ActSeamsFixture).

    /** Build the picker intent a spec names, field for field.
     *  EXTRA_MIME_TYPES is NEVER put — for the Files door that
     *  absence IS the charter (F-AC: no filter of any kind). */
    private fun attachIntent(spec: NovaFaceLogic.AttachIntentSpec): Intent {
        val intent = Intent(spec.action)
        for (c in spec.categories) intent.addCategory(c)
        intent.type = spec.type
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, spec.allowMultiple)
        return intent
    }

    /** FILES — the chartered unfiltered door (F-AC / F-AH):
     *  ACTION_OPEN_DOCUMENT + CATEGORY_OPENABLE + the all-types
     *  MIME string +
     *  EXTRA_ALLOW_MULTIPLE, NO EXTRA_MIME_TYPES — documents,
     *  zips, code, .apk, anything the picker can reach. */
    private fun pickFile() {
        startActivityForResult(attachIntent(NovaFaceLogic.filesSpec()), FILE_PICK_REQUEST)
    }

    // vc92 Lane H (P-24): the Memory page's import door — the
    // existing file-pick machinery (the chartered unfiltered
    // Files spec) with its own request code; the result leg
    // above hands the file's text to NovaSettingsMemory.
    @Volatile
    private var pendingImportKind: String = ""

    fun startImportPick(kind: String) {
        pendingImportKind = kind
        startActivityForResult(attachIntent(NovaFaceLogic.filesSpec()), IMPORT_PICK_REQUEST)
    }

    // vc212 §RESTORE: the restore door's pick — the same
    // chartered Files spec as the import door, its own
    // request code; the result leg below hands the URI to
    // NovaRestoreAll.onPicked (validation before anything
    // is touched) and re-shows the Data controls page.
    fun startRestorePick() {
        startActivityForResult(attachIntent(NovaFaceLogic.filesSpec()), RESTORE_PICK_REQUEST)
    }

    // vc213 §UPLOAD: the upload door's pick — the same
    // chartered Files spec (multiple allowed), its own
    // request code; the result leg below hands every
    // picked URI to NovaUpload.onPicked and re-shows the
    // Data controls page when the filing lands.
    fun startUploadPick() {
        startActivityForResult(attachIntent(NovaFaceLogic.filesSpec()), UPLOAD_PICK_REQUEST)
    }

    /** PHOTOS — the media door for images (same picker, the
     *  image type is the door's own shape, not a Files filter). */
    private fun pickPhotos() {
        startActivityForResult(attachIntent(NovaFaceLogic.photosSpec()), FILE_PICK_REQUEST)
    }

    /** Paste from clipboard (owner order 2026-12-13): an image/file
     *  URI on the clipboard stages like a pick; plain text lands in
     *  the composer. */
    private fun pasteFromClipboard() {
        try {
            val cm = getSystemService(android.content.ClipboardManager::class.java) ?: return
            val clip = cm.primaryClip ?: return
            if (clip.itemCount == 0) return
            val item = clip.getItemAt(0)
            val uri = item.uri
            if (uri != null) {
                loadAttachments(listOf(uri))
                return
            }
            val text = item.coerceToText(this)?.toString().orEmpty()
            if (text.isNotEmpty() && ::composerInput.isInitialized) {
                val cur = composerInput.text?.toString().orEmpty()
                composerInput.setText(cur + text)
                composerInput.setSelection(composerInput.text?.length ?: 0)
                composerInput.requestFocus()
            }
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "Clipboard read failed: ${e.message ?: "unavailable"}", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** Appearance build: the "Your icon" photo door —
     *  Settings › Appearance calls this; the system photo
     *  picker is his hand and his choice (the photos spec,
     *  the same door as chat attach). The result leg
     *  (AVATAR_PICK_REQUEST in onActivityResult) copies the
     *  pick into his account's own store as his icon, so
     *  the icon survives the original moving or deleting. */
    fun startAvatarIconPick() {
        startActivityForResult(attachIntent(NovaFaceLogic.photosSpec()), AVATAR_PICK_REQUEST)
    }

    /** VIDEOS — the media door for videos. */
    private fun pickVideos() {
        startActivityForResult(attachIntent(NovaFaceLogic.videosSpec()), FILE_PICK_REQUEST)
    }

    /** The attach menu sheet: four rows, Muse-look language
     *  (surface ground, 18 dp rounding, bottom-anchored — the
     *  message-actions sheet's furniture). No row is decorative:
     *  each dismisses into its real door. */
    private fun showAttachMenu() {
        val dlg = android.app.Dialog(this)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(this, 18), NovaUi.dp(this, 14), NovaUi.dp(this, 18), NovaUi.dp(this, 20))
        col.background = NovaUi.flatCard(this, 18)
        fun menuRow(iconName: String, glyph: String, label: String, act: () -> Unit) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            r.setPadding(0, NovaUi.dp(this, 12), 0, NovaUi.dp(this, 12))
            // vc58 (D8): Muse's rows wear LINE icons (camera,
            // image, play-circle, paperclip) — the shipped emoji
            // glyphs (📷🖼🎬📄) were the drift. The glyph stays
            // only as a fallback if a drawable is ever absent.
            val icon = NovaUi.lineIcon(this, iconName, 21, theme.text)
            if (icon != null) {
                val ilp = LinearLayout.LayoutParams(NovaUi.dp(this, 21), NovaUi.dp(this, 21))
                ilp.rightMargin = NovaUi.dp(this, 12)
                r.addView(icon, ilp)
            } else {
                val g = NovaUi.text(this, glyph, 17f, theme.text)
                g.setPadding(0, 0, NovaUi.dp(this, 12), 0)
                r.addView(g)
            }
            r.addView(NovaUi.text(this, label, 15.5f, theme.text))
            r.setOnClickListener {
                dlg.dismiss()
                act()
            }
            col.addView(r)
        }
        menuRow("ic_line_camera", "📷", "Camera") { startCameraCapture() }
        menuRow("ic_step_image", "🖼", "Photos") { pickPhotos() }
        menuRow("ic_line_paperclip", "📄", "Files") { pickFile() }
        menuRow("ic_step_copy", "📋", "Paste from clipboard") { pasteFromClipboard() }
        // Attach-fix lane (2026-11-26): the limit, named on the
        // menu itself — built from NovaAttach's constants so
        // the words can never drift from the numbers enforced
        // ("how much I can upload" was the owner's question;
        // his word set the figure: 900 MB).
        val limitLine = NovaUi.text(this,
            "Any file type · up to ${NovaAttach.MAX_FILES} in one pick · ${NovaAttach.maxFileLabel()} each",
            12f, theme.muted)
        val limitLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        limitLp.topMargin = NovaUi.dp(this, 10)
        col.addView(limitLine, limitLp)
        // 2026-11-21: the Plan/Build mode row that stood under Files is removed — she works in one mode now.
        dlg.setContentView(col)
        val win = dlg.window
        if (win != null) {
            win.setGravity(Gravity.BOTTOM)
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        dlg.show()
    }

    // ---------- camera (F-AC phase 2) ----------
    //
    // FINDING (stated plainly, per the charter): the tree has NO
    // existing camera-capture path — no ACTION_IMAGE_CAPTURE
    // anywhere, CAMERA permission deliberately undeclared (the
    // manifest's v11.5 note: "photo attach uses the system
    // chooser"), and NovaFileProvider is read-only over
    // files/exports, so it cannot take a camera write. The
    // closest REAL door is therefore built here from the
    // platform's own delegated capture: a MediaStore pending
    // image the system camera app writes into (delegation needs
    // no CAMERA permission — the camera app does the capture),
    // whose URI then flows into the same loadPicked receipt as
    // every other pick. If the MediaStore insert is refused,
    // the capture falls back to the camera's returned thumbnail,
    // received through NovaAttach.receiptFromBytes — still a
    // real photo in the receipt, at thumbnail size, and the
    // staging note says so. Never a dead row.
    //
    // §CAMERA-FIX (build 29, leg 1; owner order 2026-12-02):
    // the pending record ALSO lives in the store. The fields
    // below are the fast path; the durable record
    // (NovaPendingCapture, written at launch through NovaChat)
    // is the survival path — Android closing Nova while the
    // camera is open no longer loses the photo, because the
    // result handler restores the record and takes the same
    // MediaStore road. Diagnosed by Nova herself on device:
    // her report named this unwritten record as the break —
    // the in-memory fields alone came back empty, the handler
    // fell to a thumbnail Samsung's camera never sends, and
    // the shot died behind the hand-back note.

    @Volatile private var pendingCameraUri: Uri? = null
    @Volatile private var pendingCameraName: String = ""

    /**
     * vc235 (build 143) §LIVE-DISPLAY: the consent door.
     * Called ONLY from the live display card's Start
     * sharing tap (the owner's visible action — the
     * machine's ownerStart is the one road in, and it
     * refuses while a session stands). Android's own
     * MediaProjection consent dialog is what opens; the
     * grant starts the foreground service in
     * onActivityResult, a denial lands on the machine as
     * the exact DENIED state. No other caller may fire
     * this: capture never begins from a background road.
     */
    fun startLiveDisplayConsent() {
        if (!NovaLiveDisplay.ownerStart()) return
        val mpm = try {
            getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as? android.media.projection.MediaProjectionManager
        } catch (e: Exception) {
            null
        }
        if (mpm == null) {
            NovaLiveDisplay.consentUnavailable("this phone has no screen-capture service")
            return
        }
        try {
            startActivityForResult(mpm.createScreenCaptureIntent(), LIVE_DISPLAY_CONSENT_REQUEST)
        } catch (e: Exception) {
            NovaLiveDisplay.consentUnavailable("Android could not open the sharing prompt: ${e.message}")
        }
    }

    /** vc235 §LIVE-DISPLAY: deliver a consented screen
     *  capture (NovaLiveCapture's screen kind, admitted
     *  only while the display session captures): the
     *  session's current real frame, saved to his
     *  pictures by the camera road's own MediaStore
     *  shape. No frame standing → the note says so —
     *  a capture is never faked from a stale still. */
    private fun deliverLiveDisplayCapture() {
        val frame = NovaLiveDisplayFrames.latest()
        if (frame == null) {
            NovaChat.surfaceNote("The screen capture couldn't run — the live display isn't showing a frame right now.")
            return
        }
        val name = "Nova-screen-" + System.currentTimeMillis() + ".jpg"
        var uri: Uri? = null
        try {
            val cv = ContentValues()
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, name)
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Nova")
                cv.put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
            if (uri != null) {
                contentResolver.openOutputStream(uri)?.use { out ->
                    frame.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    val done = ContentValues()
                    done.put(MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(uri, done, null, null)
                }
            }
        } catch (e: Exception) {
            uri = null
        }
        if (uri != null) {
            NovaChat.surfaceNote("Captured the screen from the live display — saved to your pictures as $name.")
        } else {
            NovaChat.surfaceNote("The screen capture couldn't be saved on this phone.")
        }
    }

    private fun startCameraCapture() {
        val name = "Nova-" + System.currentTimeMillis() + ".jpg"
        var uri: Uri? = null
        try {
            val cv = ContentValues()
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, name)
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Nova")
                cv.put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
        } catch (e: Exception) {
            uri = null // thumbnail fallback below
        }
        val intent = Intent(NovaFaceLogic.cameraAction())
        if (uri != null) {
            pendingCameraUri = uri
            pendingCameraName = name
            // §CAMERA-FIX (build 29, leg 1): the record is
            // written DOWN before the intent fires — if
            // Android closes Nova while the camera is open,
            // the result handler restores the capture from
            // the store (NovaPendingCapture) instead of
            // falling to a thumbnail Samsung never sends.
            NovaChat.savePendingCapture(
                NovaPendingCapture.Record(
                    uri.toString(), name, CAMERA_REQUEST, System.currentTimeMillis()
                )
            )
            intent.putExtra(MediaStore.EXTRA_OUTPUT, uri)
            // Several camera apps honor the URI grant only when
            // it is also present in ClipData. Without this, they
            // return RESULT_OK but leave the output empty.
            intent.clipData = android.content.ClipData.newRawUri("Nova photo", uri)
            intent.addFlags(
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } else {
            pendingCameraUri = null
            pendingCameraName = name
            // No MediaStore door: nothing exists to restore,
            // and no earlier record may stand for this
            // capture (§CAMERA-FIX consume law).
            NovaChat.clearPendingCapture()
        }
        try {
            startActivityForResult(intent, CAMERA_REQUEST)
        } catch (e: Exception) {
            // No camera app on the phone: say so in the thread
            // and leave nothing pending behind.
            pendingCameraUri?.let { u ->
                try {
                    contentResolver.delete(u, null, null)
                } catch (ignored: Exception) {
                }
            }
            pendingCameraUri = null
            NovaChat.clearPendingCapture()
            NovaChat.surfaceNote("The camera didn't open: ${e.message}")
        }
    }

    /** Stage a frame only after the owner explicitly selects Use frame. */
    fun stageLiveCameraFrame(bitmap: android.graphics.Bitmap) {
        stageCameraBitmap(bitmap, "camera-frame.jpg")
    }

    /** A camera result (CAMERA_REQUEST): the MediaStore capture
     *  lands in the ordinary receipt; a cancelled capture deletes
     *  its pending entry and says nothing (he just backed out);
     *  the thumbnail fallback is received from its bytes. A
     *  process-death return restores the capture from its
     *  durable record first (§CAMERA-FIX). */
    private fun handleCameraResult(resultCode: Int, data: Intent?) {
        var uri = pendingCameraUri
        var restoredName = pendingCameraName
        pendingCameraUri = null
        pendingCameraName = ""
        // §CAMERA-FIX (build 29, leg 1): a process-death
        // return — including the activity-recreation delivery
        // of an outstanding result — finds the in-memory
        // fields empty; restore the capture from its durable
        // record, bound to this request, and flow into the
        // same MediaStore success path below. The record is
        // consumed FIRST (read, then cleared before any
        // branch): spent exactly once, and a stale record can
        // never hijack a later, unrelated result.
        val storedCapture = NovaChat.pendingCapture()
        NovaChat.clearPendingCapture()
        if (uri == null && NovaPendingCapture.shouldRestore(storedCapture, CAMERA_REQUEST)) {
            uri = Uri.parse(storedCapture!!.uri)
            if (restoredName.isEmpty()) restoredName = storedCapture.name
        }
        val name = restoredName.ifEmpty { "photo.jpg" }
        if (resultCode != RESULT_OK) {
            if (uri != null) {
                try {
                    contentResolver.delete(uri, null, null)
                } catch (e: Exception) {
                }
            }
            return
        }
        if (uri != null) {
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    val cv = ContentValues()
                    cv.put(MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(uri, cv, null, null)
                } catch (e: Exception) {
                }
            }
            // Some camera apps return RESULT_OK without writing
            // their EXTRA_OUTPUT URI. Treat that as a failed full
            // capture and use the returned thumbnail when present;
            // otherwise loadAttachments stages an empty image and
            // the composer has no thumbnail to show.
            if (cameraUriContainsImage(uri)) {
                loadAttachments(listOf(uri))
                return
            }
            try {
                contentResolver.delete(uri, null, null)
            } catch (e: Exception) {
            }
        }
        // Thumbnail fallback (no MediaStore door on this phone):
        // the camera's returned bitmap, JPEG-encoded and received
        // through the receipt's byte core — the same record shape
        // every pick produces.
        val bmp = data?.extras?.get("data") as? android.graphics.Bitmap
        if (bmp == null) {
            NovaChat.surfaceNote("The camera didn't hand back a photo.")
            return
        }
        stageCameraBitmap(bmp, name)
    }

    private fun stageCameraBitmap(bmp: android.graphics.Bitmap, name: String) {
        attachLoading = true
        attachChip.text = "Loading photo…"
        attachRow.visibility = View.VISIBLE
        val gen = attachStageGen
        Thread {
            val rec = try {
                val out = java.io.ByteArrayOutputStream()
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
                NovaAttach.receiptFromBytes(name, "image/jpeg", out.toByteArray(), NovaAttach.attachmentsDir())
            } catch (e: Exception) {
                null
            }
            // vc212 §VERIFY: the camera thumbnail fallback is
            // an intake entry too — its receipt registers
            // in-hand through the same door as a pick.
            if (rec != null && !rec.has("readError")) {
                try { NovaAttach.registerReceipts(listOf(rec)) } catch (e: Exception) { }
            }
            runOnUiThread {
                if (gen != attachStageGen) return@runOnUiThread
                if (rec != null && !rec.has("readError")) {
                    stageAttachment(rec, "📎 $name (camera, tap Send to include)", gen)
                } else {
                    attachLoading = false
                    attachRow.visibility = View.GONE
                    NovaChat.surfaceNote("That photo couldn't be received${if (rec != null) ": ${rec.optString("readError")}" else ""}.")
                }
            }
        }.start()
    }

    /** True only when the camera's output URI contains decodable image data. */
    private fun cameraUriContainsImage(uri: Uri): Boolean = try {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val opened = contentResolver.openInputStream(uri)?.use { stream ->
            android.graphics.BitmapFactory.decodeStream(stream, null, bounds)
            bounds.outWidth > 0 && bounds.outHeight > 0
        } ?: false
        opened
    } catch (e: Exception) {
        false
    }

    /** Attach-fix lane (2026-11-26): the un-attach door — the
     *  owner's word was "I cant delete the attachment out the
     *  chat bar", and before this lane the staged chip had no
     *  tap at all. Clearing retires the whole stage: the staged
     *  attachment, its refused-names companion, the loading
     *  flag, the preview and the row; the generation bump means
     *  a load still in flight lands on a retired stage and
     *  stages nothing. The stored copies in the attachments
     *  store are NOT deleted — un-attaching is a composer act,
     *  not a storage act, and the note says exactly what
     *  happened, once, when there was something to remove. */
    private fun clearStagedAttachment(announce: Boolean) {
        val hadStage = pendingAttachment != null || attachLoading
        attachStageGen++
        pendingAttachment = null
        pendingRefused = null
        attachLoading = false
        attachThumb.setImageBitmap(null)
        attachThumb.visibility = View.GONE
        attachRow.visibility = View.GONE
        refreshComposerActions()
        if (announce && hadStage) {
            NovaChat.surfaceNote("Attachment removed — nothing is staged now. Its copy stays in Nova's storage.")
        }
    }

    /** Stage a received attachment for the next Send (the one
     *  staging shape loadAttachments and the camera fallback
     *  share): the chip names it, and its summary rides a thread
     *  note as visible work, exactly as picker picks do.
     *  Attach-fix lane (2026-11-26): the stage is generation-
     *  guarded (a removal mid-load retires it), and a staged
     *  picture shows ITSELF in the row — the owner's word:
     *  "It needs to show exactly what I uploading". The preview
     *  is the real picked file, decoded off-thread through the
     *  thread pictures' own road (decodeThreadImage); a kind
     *  that is not a picture keeps the chip's name form. */
    private fun stageAttachment(combined: JSONObject?, summary: String, gen: Int) {
        if (gen != attachStageGen) return
        attachLoading = false
        pendingAttachment = combined
        attachChip.text = summary
        attachThumb.setImageBitmap(null)
        attachThumb.visibility = View.GONE
        attachRow.visibility = View.VISIBLE
        refreshComposerActions()
        if (combined != null) {
            NovaChat.noteWithIdleSteps(summary)
            val picRec = NovaAttach.imageRecordsOf(combined).firstOrNull()
            if (picRec != null) {
                Thread {
                    val bmp = try { decodeThreadImage(picRec) } catch (e: Exception) { null }
                    if (bmp != null) {
                        runOnUiThread {
                            if (gen == attachStageGen && pendingAttachment === combined) {
                                attachThumb.setImageBitmap(bmp)
                                attachThumb.visibility = View.VISIBLE
                            }
                        }
                    } else {
                        // vc217 §FACE-PACKAGE item 3: a first
                        // decode that comes back empty no longer
                        // leaves the strip with the chip alone —
                        // the picture warms through the thread
                        // pictures' own road (warmThreadImage)
                        // and ONE generation-guarded re-check
                        // reads the cache when it lands. Still
                        // nothing → the chip stands, the standing
                        // fallback; never a blank hole.
                        warmThreadImage(picRec)
                        runOnUiThread {
                            attachThumb.postDelayed({
                                if (gen == attachStageGen && pendingAttachment === combined) {
                                    val warm = try { cachedThreadImage(threadImageKey(picRec)) } catch (e: Exception) { null }
                                    if (warm != null) {
                                        attachThumb.setImageBitmap(warm)
                                        attachThumb.visibility = View.VISIBLE
                                    }
                                }
                            }, 1200)
                        }
                    }
                }.start()
            }
        }
    }

    private fun loadAttachments(uris: List<Uri>) {
        attachLoading = true
        attachChip.text = "Loading ${uris.size} file${if (uris.size == 1) "" else "s"}…"
        attachRow.visibility = View.VISIBLE
        val gen = attachStageGen
        Thread {
            val result = NovaAttach.loadPicked(contentResolver, uris)
            runOnUiThread {
                if (gen != attachStageGen) return@runOnUiThread
                pendingRefused = result.refused
                // The reads' steps persist onto a thread note —
                // document reads are visible work, never silent
                // (stageAttachment carries that note).
                stageAttachment(result.combined, result.summary, gen)
            }
        }.start()
    }

    // ---------- system results (mirrors MainActivity) ----------

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val bridge = NovaBridgeHost.bridge
        if (requestCode == HEALTH_PERMISSIONS_REQUEST && bridge != null) {
            try {
                @Suppress("UNCHECKED_CAST")
                val granted = (HealthBridge.requestContract() as androidx.activity.result.contract.ActivityResultContract<Set<String>, Set<String>>)
                    .parseResult(resultCode, data)
                val out = JSONObject()
                val g = JSONArray()
                val denied = JSONArray()
                for (p in HealthBridge.READ_PERMISSIONS) {
                    if (granted != null && granted.contains(p)) g.put(p) else denied.put(p)
                }
                out.put("granted", g)
                out.put("denied", denied)
                bridge.deliverHealthPermissionsResult(out.toString())
            } catch (e: Exception) {
            }
        }
        if (requestCode == ASSISTANT_ROLE_REQUEST && bridge != null) {
            bridge.onAssistantRoleResult()
        }
        // vc88 Change 13, vc206 form (B3 + B4): the role
        // result refreshes the Settings page that fired the
        // door when it is the page showing (a self-refresh
        // show() is stack-neutral), so its standing line
        // re-reads the RoleManager truth the moment Android's
        // dialog closes — not gated on the legacy bridge,
        // which is dead in the native face. The "assistant"
        // page is REMOVED in vc206 (B3); the door's standing
        // home is the Notifications page, whose card re-reads
        // the truth through this same leg (B4b).
        if (requestCode == ASSISTANT_ROLE_REQUEST &&
            screen == "setpage" && settingsPageKey == "notifications"
        ) {
            // The key rides a variable, never a literal — the
            // vc73 F-B3 form bars literal setpage doors.
            show("setpage", settingsPageKey)
        }
        // vc73: the TUNNEL_VPN_REQUEST result leg is removed
        // with the embedded tunnel (NovaTunnel) — no component
        // requests VPN consent any more.
        if (requestCode == CAMERA_REQUEST) {
            handleCameraResult(resultCode, data)
        }
        // vc235 (build 143) §LIVE-DISPLAY: Android's
        // MediaProjection consent result. A grant starts
        // the projection foreground service with the
        // grant's own data (the service registers the
        // revoke callback and creates the display); the
        // machine accepts the grant only from its
        // AWAITING_CONSENT state, so a stray result can
        // never start a capture nobody asked for. A
        // denial lands as the exact DENIED state on the
        // card — nothing retries, nothing hides it.
        if (requestCode == LIVE_DISPLAY_CONSENT_REQUEST) {
            if (resultCode == RESULT_OK && data != null) {
                if (NovaLiveDisplay.consentGranted()) {
                    try {
                        val svcIntent = NovaLiveDisplayService.startIntent(this, resultCode, data)
                        if (Build.VERSION.SDK_INT >= 26) {
                            startForegroundService(svcIntent)
                        } else {
                            startService(svcIntent)
                        }
                    } catch (e: Exception) {
                        NovaLiveDisplay.onServiceFailed("the sharing service could not start: ${e.message}")
                    }
                }
            } else {
                NovaLiveDisplay.consentDenied()
            }
        }
        // vc102 Scope A: the link pairing's photo-pick result
        // (the scan-from-photo door) lands in NovaLinkScan.
        if (requestCode == 9024) {
            try { NovaLinkScan.handlePhotoResult(this, data) } catch (e: Exception) { }
        }
        if (requestCode == IMPORT_PICK_REQUEST) {
            val kind = pendingImportKind
            pendingImportKind = ""
            if (resultCode == RESULT_OK && data?.data != null && kind.isNotEmpty()) {
                val uri = data.data!!
                Thread {
                    val text = try {
                        contentResolver.openInputStream(uri)?.use { ins ->
                            // §OOM: the 20 MB ceiling is enforced
                            // WHILE reading (bounded buffer) —
                            // the pre-amendment road read the
                            // whole picked file into memory
                            // first and checked the size after,
                            // so a payload-class pick attempted
                            // a whole-body allocation.
                            val limit = 20_000_000
                            val baos = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(64 * 1024)
                            var total = 0
                            var over = false
                            while (true) {
                                val n = ins.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > limit) { over = true; break }
                                baos.write(buf, 0, n)
                            }
                            if (over) "" else String(baos.toByteArray(), Charsets.UTF_8)
                        } ?: ""
                    } catch (e: Exception) {
                        ""
                    }
                    runOnUiThread {
                        if (text.isEmpty()) {
                            NovaChat.surfaceNote("Import stopped: that file could not be read (or it is over 20 MB) — nothing was imported.")
                            show("setpage", "memory")
                        } else {
                            NovaSettingsMemory.runImport(this, kind, text)
                        }
                    }
                }.start()
            }
            return
        }
        if (requestCode == RESTORE_PICK_REQUEST) {
            if (resultCode == RESULT_OK && data?.data != null) {
                NovaRestoreAll.onPicked(this, data.data!!)
            }
            return
        }
        if (requestCode == UPLOAD_PICK_REQUEST) {
            if (resultCode == RESULT_OK && data != null) {
                val uris = mutableListOf<Uri>()
                data.clipData?.let { cd ->
                    for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri)
                }
                if (uris.isEmpty()) data.data?.let { uris.add(it) }
                if (uris.isNotEmpty()) NovaUpload.onPicked(this, uris)
            }
            return
        }
        if (requestCode == AVATAR_PICK_REQUEST) {
            // Appearance build: his icon pick lands here.
            // First URI only (the icon is one photo); decode
            // off the face thread, then NovaAccounts copies
            // it into his account's store and the Appearance
            // page (when it is the page showing) re-renders
            // so he sees his icon standing.
            if (resultCode == RESULT_OK && data != null) {
                val uri = data.data
                    ?: data.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                if (uri != null) {
                    Thread {
                        val bmp = try {
                            contentResolver.openInputStream(uri)?.use {
                                android.graphics.BitmapFactory.decodeStream(it)
                            }
                        } catch (e: Exception) {
                            null
                        }
                        runOnUiThread {
                            if (bmp == null) {
                                NovaChat.surfaceNote("That photo could not be read — your icon is unchanged.")
                            } else if (NovaAccounts.sessionAccount() != null) {
                                if (NovaAccounts.setIconPhoto(bmp)) {
                                    NovaChat.surfaceNote("Your photo is now your icon — it stands beside your messages and on your account. It was copied into Nova, so it stays even if the original photo moves.")
                                    if (screen == "setpage" && settingsPageKey == "appearance") show("setpage", "appearance")
                                } else {
                                    NovaChat.surfaceNote("That photo could not be saved — your icon is unchanged.")
                                }
                            } else {
                                // No account yet — the pick came
                                // from the create screen's circle
                                // (owner, 2026-11-24 13:51 EST):
                                // the photo becomes the form's
                                // pending icon, the gate
                                // re-renders so the circle shows
                                // it in the letter's place, and
                                // renderCreate's create leg lands
                                // it on the new account.
                                NovaLoginUi.setPendingIcon(bmp)
                                NovaLoginUi.show(this) { proceedSignedIn() }
                            }
                        }
                    }.start()
                }
            }
            return
        }
        if (requestCode == FILE_PICK_REQUEST && resultCode == RESULT_OK && data != null) {
            // ClipData wins when present (the legacy host's
            // clip-else-data rule): pickers that return BOTH must
            // not load the first file twice.
            val uris = mutableListOf<Uri>()
            val clip = data.clipData
            if (clip != null && clip.itemCount > 0) {
                for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
            } else {
                data.data?.let { uris.add(it) }
            }
            val distinct = uris.distinct()
            if (distinct.isNotEmpty()) loadAttachments(distinct)
        }
        if (requestCode == HTML_ATTACH_PICK_REQUEST && resultCode == RESULT_OK && data != null) {
            val uris = mutableListOf<Uri>()
            data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
            if (uris.isEmpty()) data.data?.let { uris.add(it) }
            if (uris.isNotEmpty()) Thread {
                val result = try { NovaAttach.loadPicked(contentResolver, uris) } catch (e: Exception) { null }
                runOnUiThread {
                    when {
                        result == null -> NovaChat.surfaceNote("That pick could not be read — nothing was sent.")
                        result.combined != null -> {
                            NovaChat.sendUser("See the attached file.", result.combined)
                            if (result.refused.length() > 0) {
                                val names = (0 until result.refused.length()).mapNotNull { result.refused.optJSONObject(it)?.optString("name") }
                                NovaChat.surfaceNote("Not attached: " + names.joinToString(", ") + " — refused by name, the rest went to her.")
                            }
                        }
                        else -> NovaChat.surfaceNote("Nothing in that pick could be attached — " + result.summary)
                    }
                }
            }.start()
        }
        // vc73 Amendment 13: the IMPORT_PICK recovery-restore
        // result leg is removed with its only door (the
        // Settings Data page, deleted with Settings).
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // vc60 G11: a chat notification's content intent lands
        // on ITS chat (the notification is a window; the
        // thread is the record).
        val openId = intent.getStringExtra("openChatId")
        if (!openId.isNullOrEmpty()) {
            NovaChat.switchChat(openId)
            show("chat")
        }
        // vc129: a book reminder's shade tap lands on the
        // Book, on that customer's record (design §7.3) —
        // the sibling extra beside the chat-open path,
        // which is untouched.
        val openBookCustomerId = intent.getStringExtra(NovaNotify.EXTRA_OPEN_BOOK_CUSTOMER)
        if (!openBookCustomerId.isNullOrEmpty()) {
            show("book")
            show("bookCustomer", openBookCustomerId)
        }
        // vc117: a share while Nova is already running lands
        // here — the same funnel as typed text, through
        // NovaChat.sendUser, exactly once (the extra cleared
        // as it was read). At the account gate there is no
        // store to send into, so the text is held for the
        // signed-in face instead, like a cold start's share.
        val sharedText = takeSharedText(intent)
        if (sharedText.isNotBlank()) {
            if (NovaAccounts.gate() != NovaLoginLogic.Gate.UNLOCKED) {
                pendingSharedText = sharedText
            } else {
                deliverSharedTextNow(sharedText)
            }
        }
        // ASSIST FACE: the assistant session's start lands here
        // on a warm process (singleTask + CLEAR_TOP) — a payload
        // it held for the face delivers now, on the signed-in
        // side of the gate only.
        if (NovaAccounts.gate() == NovaLoginLogic.Gate.UNLOCKED) {
            deliverPendingAssist()
        }
        handleOAuthIntent(intent)
        if (NovaAccounts.gate() == NovaLoginLogic.Gate.UNLOCKED) consumePowersSettingsDoor()
    }

    /** vc117: take shared-in text (ACTION_SEND / text/plain)
     *  off an intent: the EXTRA_TEXT of a SEND intent, or ""
     *  for anything else. The extra is REMOVED as it is read,
     *  so one delivered intent sends exactly once — a
     *  config-change re-delivery of the same intent finds
     *  nothing left to send. */
    private fun takeSharedText(intent: Intent?): String {
        if (intent == null || intent.action != Intent.ACTION_SEND) return ""
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return ""
        intent.removeExtra(Intent.EXTRA_TEXT)
        return text
    }

    /** vc117: deliver held shared-in text through the one
     *  send funnel — shared-in text enters through
     *  NovaChat.sendUser, so intake, the doors and the repo
     *  rule apply to it identically to typed text. Called
     *  from buildFace, once the signed-in face (and its
     *  account's store) exists. */
    private fun deliverPendingSharedText() {
        val text = pendingSharedText
        pendingSharedText = ""
        if (text.isBlank()) return
        deliverSharedTextNow(text)
    }

    /** vc220 (build 29 leg 6): shared-in text that IS a
     *  pairing link or code never becomes a chat message —
     *  NovaLinkIntake classifies it and it routes to its
     *  door on the Connection page, which redeems it on
     *  arrival (OpenCode) or stands it in the field
     *  ready to pair (her own NOVA1- code). Anything else
     *  takes the vc117 road whole: the chat, through the
     *  one send funnel. */
    private fun deliverSharedTextNow(text: String) {
        val found = NovaLinkIntake.classify(text)
        if (found != null) {
            routeIncomingPair(found)
            return
        }
        show("chat")
        NovaChat.sendUser(text)
    }

    /** vc220 leg 6: open the Connection page and hand the
     *  link to its own door — the OpenCode door redeems on
     *  arrival; the Tailscale door stands the code in its
     *  field, ready to pair. */
    private fun routeIncomingPair(found: NovaLinkIntake.Found) {
        show("setpage", "link")
        when (found.door) {
            NovaLinkIntake.Door.OPENCODE -> NovaSettingsOpenCode.acceptIncoming(this, found.payload)
            NovaLinkIntake.Door.TAILSCALE -> NovaSettingsLink.acceptIncomingCode(found.payload)
        }
    }

    /** ASSIST FACE: deliver an assistant-call payload held by
     *  NovaAssistIntake's postbox while no signed-in face
     *  existed. The chat comes forward first (the payload is a
     *  chat delivery, in the vc117 mould); the postbox deletes
     *  before delivery, so a payload lands exactly once. */
    private fun deliverPendingAssist() {
        if (!NovaAssistIntake.hasPending(this)) return
        show("chat")
        NovaAssistIntake.deliverPending(this)
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        val r = OAuthRedirect.parse(data) ?: return
        val bridge = NovaBridgeHost.bridge ?: return
        if (r.isSuccess) {
            bridge.deliverOAuthResult(r.code, r.state, null)
        } else {
            bridge.deliverOAuthResult(null, r.state, r.error ?: "access_denied")
        }
    }

    override fun onBackPressed() {
        try { NovaJournal.write("nav", "onBackPressed", "screen=$screen stack=${screenStack.size}") } catch (e: Exception) { }
        // Back dismisses the DP-16 chat menu first — it is a
        // light popup over everything else.
        if (chatMenuCard != null) {
            closeChatMenu()
            return
        }
        // vc90 Change 3a: the Back-during-a-call branch (F-V)
        // stood here — DELETED with the in-chat voice call;
        // no call can be live in this build.
        // vc62 J6: Back dismisses the topmost J6 overlay ONLY
        // (the drawer) — it never
        // navigates the page underneath and never pops the
        // stack while an overlay is up. Order: the surface
        // opened last / topmost first.
        if (isPanelOpen()) {
            closePanel()
            return
        }
        // vc60 G5: system Back walks the same stack as the
        // on-screen chevron (goBack) — the two can never
        // disagree. On the chat root with an empty stack,
        // Back keeps its platform meaning (exit).
        if (screen != "chat" || screenStack.isNotEmpty()) {
            goBack()
            return
        }
        super.onBackPressed()
    }
}

/**
 * NovaFaceLogic — the NovaMainActivity seam package's PURE
 * behaviour (W-ACTSEAMS): the attach-menu intent shapes (F-AC),
 * the two-lines / top-bar visibility rule (F-U), the call
 * overlay's readout mapping (F-V + F-AD), the call overlay's
 * scrim alpha (F-X, census T2) and the receipt
 * percent mapping (F-AH). No Android view code and no Android
 * objects — intent actions/categories/types are the platform's
 * compile-time constant strings — so the gate fixtures prove
 * every rule host-side (tests/fixtures/ActSeamsFixture.kt) and
 * the activity / call overlay are thin renders over these
 * functions, exactly the NovaPanelLogic pattern.
 */
/** A4-8 (vc93): the working dots as one clock-drawn view.
 *  The pre-repair form ran one ValueAnimator per dot inside
 *  a row the chat render rebuilt, so every render restarted
 *  the wave's phase from zero (the dots visibly re-synced
 *  on each render). This view derives each dot's alpha from
 *  SystemClock.uptimeMillis() in onDraw — the same waveform
 *  (0.35 → 1 → 0.35 → hold over a 1200 ms cycle, 150 ms
 *  stagger, the animator's accelerate-decelerate easing per
 *  segment), the same geometry (7dp dots, 5dp gaps, 4dp/2dp
 *  vertical padding) and the same muted ink — so the phase
 *  is a function of the clock, never of the render count,
 *  and a rebuilt row lands mid-wave exactly where the old
 *  one would have been. Redraws run only while attached. */
/**
 * OWNER RIDER 2 (2026-11-22 04:20–04:24 EST, at the tab
 * build's freeze, the owner's word over the 2026-11-21
 * 18:41 preview — "This what I want"): the "Nova is
 * working" line — the chat's ONE working signal. Grey/faded
 * (the theme's muted colour), blinking at NOMINAL pace:
 * one 2.0-second ease cycle, opacity breathing .25 ↔ .75
 * (rise, fall, hold at the low point). The pace split of
 * record (2026-11-22 04:31–04:32 EST): the -.2 — and then
 * the -1 — belong to the TOP part only (the under-logo
 * doing-line's minimum hold); this in-chat blink stays
 * nominal, untouched by the dial. Built only while a
 * turn is live and gone the
 * moment she stops: it is a live view at the transcript's
 * live position, never a message, never stored. (It
 * replaces the DP-10 WorkingDotsView entire.)
 */
private class WorkingLineView(ctx: android.content.Context) : android.widget.TextView(ctx) {
    @Volatile private var running = false

    init {
        text = "Nova is working"
        setTextColor(NovaTheme.muted())
        textSize = 14f
        setPadding(0, NovaUi.dp(ctx, 4), 0, NovaUi.dp(ctx, 2))
    }

    private fun wave(phaseMs: Long): Float {
        // One 2.0-second ease cycle — NOMINAL pace (the
        // pace split of record, 2026-11-22 04:31–04:32
        // EST: the speed dial turns the top part only;
        // this blink stays nominal): opacity breathes
        // .25 ↔ .75 — rise over the first third, fall over
        // the second, hold at the low point for the third —
        // the struck animator's keyframe shape and its
        // default accelerate-decelerate easing.
        val p = ((phaseMs % 2000L) + 2000L) % 2000L
        fun ease(x: Float): Float = (Math.cos((x + 1) * Math.PI) / 2 + 0.5).toFloat()
        val t = p / 2000f
        val w = when {
            t < 1f / 3f -> ease(t * 3f)
            t < 2f / 3f -> 1f - ease((t - 1f / 3f) * 3f)
            else -> 0f
        }
        return 0.25f + 0.5f * w
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        alpha = wave(android.os.SystemClock.uptimeMillis())
        super.onDraw(canvas)
        if (running) postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        invalidate()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }
}

object NovaFaceLogic {

    // ---------- attach menu intent shapes (F-AC phase 2) ----------

    /**
     * One picker door's intent shape. [mimeTypes] models the
     * EXTRA_MIME_TYPES extra: null = the extra is NEVER put.
     * The Files door's null is chartered (F-AC / F-AH): no
     * filter of any kind may ride the Files intent.
     */
    data class AttachIntentSpec(
        val action: String,
        val categories: Set<String>,
        val type: String,
        val allowMultiple: Boolean,
        val mimeTypes: List<String>?
    )

    /** FILES, chartered exactly (F-AC): ACTION_OPEN_DOCUMENT +
     *  CATEGORY_OPENABLE + the all-types MIME string +
     *  allow-multiple, no MIME list. */
    fun filesSpec(): AttachIntentSpec = AttachIntentSpec(
        action = Intent.ACTION_OPEN_DOCUMENT,
        categories = setOf(Intent.CATEGORY_OPENABLE),
        type = "*/*",
        allowMultiple = true,
        mimeTypes = null
    )

    /** PHOTOS: the image media door (same picker action, the
     *  image type is this door's own shape). */
    fun photosSpec(): AttachIntentSpec = AttachIntentSpec(
        action = Intent.ACTION_OPEN_DOCUMENT,
        categories = setOf(Intent.CATEGORY_OPENABLE),
        type = "image/*",
        allowMultiple = true,
        mimeTypes = null
    )

    /** VIDEOS: the video media door. */
    fun videosSpec(): AttachIntentSpec = AttachIntentSpec(
        action = Intent.ACTION_OPEN_DOCUMENT,
        categories = setOf(Intent.CATEGORY_OPENABLE),
        type = "video/*",
        allowMultiple = true,
        mimeTypes = null
    )

    /** CAMERA: the delegated capture action (the system camera
     *  app does the capture; see startCameraCapture). */
    fun cameraAction(): String = MediaStore.ACTION_IMAGE_CAPTURE

    // ---------- two-lines rule (F-U) ----------

    /** The two-lines (menu) button is visible ONLY on the main
     *  chat — nowhere else, and above all not in the open panel. */
    fun twoLinesVisible(screen: String): Boolean = screen == "chat"

    /** The chat top bar rides over NOTHING: while the left panel
     *  ("chats") is open it is gone entirely (the panel is
     *  full-bleed with its own chrome); every other screen keeps
     *  its bar. */
    fun topBarVisible(screen: String): Boolean = screen != "chats"

    // ---------- back rule (vc60 G5) ----------

    /** The top-bar back chevron shows on every page except:
     *  the main chat (it has the two-lines button and is the
     *  stack root) and the open panel (no top bar — the panel
     *  carries its own in-panel chevron). (The Her page
     *  exception that stood here is gone with the page —
     *  owner rider 2026-11-21.) */
    fun backVisible(screen: String): Boolean =
        screen != "chat" && screen != "chats"

    /** The furniture roots: landing ON one of these screens
     *  starts the back stack over — a tab is a top level, not
     *  a place you go Back FROM to whatever sub-page happened
     *  to be open in another tab (panel seat A blocker,
     *  2026-11-16: tab taps cleared the stack and show() then
     *  pushed the abandoned sub-page back onto it). */
    fun isRootScreen(screen: String): Boolean =
        screen == "chat" || screen == "ideas" || screen == "goals" ||
            screen == "feeds" || screen == "book" || screen == "video"

    /** A ROOT LANDING is a root screen shown at its home.
     *  No surviving root takes a navigating arg (the Library,
     *  the one arg-taking root, is removed in vc74), so a root
     *  landing is arg-independent. */
    fun isRootLanding(screen: String, arg: String): Boolean =
        isRootScreen(screen)

    /**
     * The navigation-stack push rule, pure: a forward
     * navigation pushes the OUTGOING (screen, arg); a
     * self-refresh (same screen+arg) is stack-neutral; a
     * goBack() landing (navigatingBack) never pushes and
     * never clears beyond its own pop; a ROOT landing
     * (rootLanding — the target is a furniture root) starts
     * the stack over, whatever was open before.
     */
    fun nextStack(
        stack: List<Pair<String, String>>,
        from: Pair<String, String>,
        to: Pair<String, String>,
        navigatingBack: Boolean,
        rootLanding: Boolean = false
    ): List<Pair<String, String>> {
        if (navigatingBack) return stack
        if (rootLanding) return emptyList()
        if (from == to) return stack
        return stack + from
    }

    // vc90 Change 3a (owner order 2026-11-18 20:45 EST): the
    // call overlay readouts (CallDisplay / callDisplay, F-V +
    // F-AD) and the call overlay scrim alpha (callScrimAlpha,
    // F-X) are DELETED with the in-chat voice call entire —
    // no call overlay exists in this build to read out or dim
    // the thread.

    // ---------- receipt progress (F-AH) ----------

    /** The receipt-progress percent: 0..100 when the total is
     *  knowable, else -1 (a consumer then words bytes-so-far
     *  instead). The same arithmetic NovaAttach.ReceiptProgress
     *  .percent publishes — one mapping, asserted against it. */
    fun receiptPercent(bytesCopied: Long, totalBytes: Long): Int =
        if (totalBytes > 0) {
            (bytesCopied * 100 / totalBytes).toInt().coerceIn(0, 100)
        } else {
            -1
        }
}
