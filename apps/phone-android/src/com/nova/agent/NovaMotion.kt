package com.nova.agent

import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ScrollView
import android.widget.SeekBar
import java.util.Collections
import java.util.WeakHashMap

/**
 * Build 33, leg D — MOTIONSITES: the one shared motion
 * token module for every page except the main chat. Every
 * page's treatment comes from these tokens — no per-page
 * magic numbers. Motion and feel ONLY: the same rows,
 * words, destinations and behaviour, gliding/staggering/
 * springing in instead of cutting.
 *
 * The family, in one place:
 *  - ENTER 300 ms from 0.96 scale / transparent, on the
 *    spring (OvershootInterpolator) — the card entrance
 *    Leg C pinned; [NovaCardMotion]'s constants delegate
 *    here with the SAME values (its appliers stay local:
 *    CardsFixture pins the spring's use in that file).
 *  - GLIDE 220 ms, FADE 180 ms, both on the ease
 *    (DecelerateInterpolator) — content changes, the
 *    drawer slide, the scrim fade, page entrances.
 *  - STAGGER 40 ms per child, capped at 320 ms — rows
 *    and cards land one after another, never all at once.
 *  - PRESS 0.97 — a press eases the row down and springs
 *    it back; the house pressClean still owns the
 *    focus-highlight / detach channels underneath.
 *  - RISE 26 px — sheets and dialogs rise from below
 *    while they fade in.
 *
 * Entrance motion fires ONLY on a real open. [staggerIn]
 * remembers, per container instance, that it already
 * staggered — a re-render of the SAME container never
 * replays. Callers that build a fresh container per
 * navigation (NovaMainActivity.show) pair this with their
 * own self-refresh gate so a switch toggle's re-show is
 * not an open either. [staggerChildren] is the unguarded
 * twin for opens whose container outlives its children
 * (the group room body, rebuilt per refresh): the OPEN
 * call site — never a refresh — drives it.
 */
object NovaMotion {

    /** Spring entrance: 300 ms, from 0.96 scale. */
    const val ENTER_DURATION_MS = 300L
    const val ENTER_SCALE_FROM = 0.96f

    /** Content glide / fade on change, drawer slide, scrim fade. */
    const val GLIDE_DURATION_MS = 220L
    const val FADE_DURATION_MS = 180L

    /** Stagger: 40 ms per child, capped at 320 ms. */
    const val STAGGER_STEP_MS = 40L
    const val STAGGER_MAX_MS = 320L

    /** Press ease: a pressed row scales to 0.97, springs back. */
    const val PRESS_SCALE = 0.97f

    /** Glide rise in pixels (the house idiom's raw-px step). */
    const val GLIDE_RISE_PX = 8f

    /** Sheet / dialog rise in pixels. */
    const val SHEET_RISE_PX = 26f

    /** The spring every entrance rides. */
    fun spring(): OvershootInterpolator = OvershootInterpolator()

    /** The ease every glide and fade rides. */
    fun ease(): DecelerateInterpolator = DecelerateInterpolator()

    // ---------- pure seams (fixture-pinned, no Android) ----------

    /** A child's entrance delay: 40 ms per index, capped. */
    fun staggerDelayMs(index: Int): Long =
        minOf(index.coerceAtLeast(0) * STAGGER_STEP_MS, STAGGER_MAX_MS)

    // ---------- the guarded entrance ----------

    /** Containers that already took their entrance once. */
    private val staggered: MutableSet<ViewGroup> =
        Collections.newSetFromMap(WeakHashMap<ViewGroup, Boolean>())

    /**
     * Stagger a container's children in — each child glides
     * up from transparent with its stagger delay. Returns
     * false (and animates nothing) when this container
     * already took its entrance, so a re-render never
     * replays it.
     */
    fun staggerIn(container: ViewGroup): Boolean {
        if (!staggered.add(container)) return false
        staggerChildren(container)
        return true
    }

    /**
     * The unguarded twin: stagger [container]'s children
     * now, whatever stood before. For opens whose container
     * outlives its children — call it ONLY from the open
     * call site, never from a refresh.
     */
    fun staggerChildren(container: ViewGroup) {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i) ?: continue
            child.alpha = 0f
            child.translationY = GLIDE_RISE_PX + 4f
            child.animate()
                .alpha(1f).translationY(0f)
                .setDuration(GLIDE_DURATION_MS)
                .setStartDelay(staggerDelayMs(i))
                .setInterpolator(ease())
                .start()
            springPress(child)
        }
    }

    /**
     * Stagger a page's content column: a page built on the
     * shared scrollBox idiom carries ONE ScrollView child —
     * the column is the ScrollView's first child; a page
     * that lays its children straight into the box IS its
     * own column. The chat screen never passes through here.
     */
    fun staggerPage(screenBox: ViewGroup): Boolean {
        val column = contentColumn(screenBox) ?: return false
        return staggerIn(column)
    }

    /** The column [staggerPage] staggers: pure shape, testable. */
    fun contentColumn(screenBox: ViewGroup): ViewGroup? {
        if (screenBox.childCount == 1) {
            val only = screenBox.getChildAt(0)
            if (only is ScrollView) {
                val inner = only.getChildAt(0)
                if (inner is ViewGroup) return inner
            }
        }
        return screenBox
    }

    // ---------- single-view treatments ----------

    /** The spring entrance every card root takes (Leg C's). */
    fun springEntrance(v: View) {
        v.scaleX = ENTER_SCALE_FROM
        v.scaleY = ENTER_SCALE_FROM
        v.alpha = 0f
        v.animate()
            .scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(ENTER_DURATION_MS)
            .setInterpolator(spring())
            .start()
    }

    /** A content change glides + fades in place. */
    fun glideChange(v: View) {
        v.alpha = 0f
        v.translationY = GLIDE_RISE_PX
        v.animate()
            .alpha(1f).translationY(0f)
            .setDuration(GLIDE_DURATION_MS)
            .setInterpolator(ease())
            .start()
    }

    /** A page child glides in: alpha + a short rise, eased. */
    fun glideIn(v: View) {
        v.alpha = 0f
        v.translationY = GLIDE_RISE_PX
        v.animate()
            .alpha(1f).translationY(0f)
            .setDuration(GLIDE_DURATION_MS)
            .setInterpolator(ease())
            .start()
    }

    /** A sheet / dialog / face rises from below while fading in. */
    fun riseIn(v: View) {
        v.alpha = 0f
        v.translationY = SHEET_RISE_PX
        v.animate()
            .alpha(1f).translationY(0f)
            .setDuration(GLIDE_DURATION_MS)
            .setInterpolator(ease())
            .start()
    }

    /** A scrim fades in over the drawer glide. */
    fun fadeScrim(v: View) {
        v.alpha = 0f
        v.animate()
            .alpha(1f)
            .setDuration(GLIDE_DURATION_MS)
            .setInterpolator(ease())
            .start()
    }

    /**
     * Press ease: a press scales the view to [PRESS_SCALE]
     * and springs it back on release. The listener returns
     * false, so clicks and long-presses (the drawer's
     * reorder) keep working exactly as before; the house
     * pressClean still owns the focus / detach channels.
     */
    fun springPress(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(PRESS_SCALE).scaleY(PRESS_SCALE)
                        .setDuration(120L).setInterpolator(ease()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(GLIDE_DURATION_MS).setInterpolator(spring()).start()
                }
            }
            false
        }
    }

    /** A switch's spring: a small scale pulse on the toggle. */
    fun springToggle(v: View) {
        v.scaleX = 0.96f
        v.scaleY = 0.96f
        v.animate()
            .scaleX(1f).scaleY(1f)
            .setDuration(GLIDE_DURATION_MS)
            .setInterpolator(spring())
            .start()
    }

    /**
     * A slider glides: its fill sweeps from [from] to [to]
     * over the glide, eased. Programmatic progress only —
     * no user drag is ever driven, and the value label rides
     * the same onProgressChanged it always did.
     */
    fun glideSlider(bar: SeekBar, from: Int, to: Int) {
        if (from == to) {
            bar.progress = to
            return
        }
        val anim = ValueAnimator.ofInt(from, to)
        anim.duration = GLIDE_DURATION_MS
        anim.interpolator = ease()
        anim.addUpdateListener { bar.progress = it.animatedValue as Int }
        anim.start()
    }
}
